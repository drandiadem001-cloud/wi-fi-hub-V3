package com.example.data.wifi

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import androidx.core.content.ContextCompat
import com.example.data.local.KeystoreCryptoHelper
import com.example.data.local.SavedNetworkDao
import com.example.data.local.SavedNetworkEntity
import com.example.data.preferences.SettingsDataStore
import com.example.domain.model.ConnectErrorType
import com.example.domain.model.ConnectResult
import com.example.domain.model.ConnectState
import com.example.domain.model.HiddenConnectionRoute
import com.example.domain.model.SecurityType
import com.example.domain.model.WiFiBand
import com.example.domain.model.WiFiNetwork
import com.example.service.NetworkBalancerService
import com.example.vpn.HubVpnService
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Application-owned singleton managing Wi-Fi connections in two selectable modes:
 * - Hide Wi-Fi Icon = true: app-exclusive WifiNetworkSpecifier (status bar Wi-Fi icon hidden)
 * - Hide Wi-Fi Icon = false: system WifiNetworkSuggestion (status bar Wi-Fi icon shown normally)
 */
class ConnectionManager(
  private val appContext: Context,
  private val savedNetworkDao: SavedNetworkDao,
  private val settingsDataStore: SettingsDataStore,
) {
  private enum class ActiveConnectionMode {
    NONE,
    SPECIFIER_HIDDEN,
    SUGGESTION_VISIBLE,
  }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val connectivityManager =
    appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
  private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

  private val callbackThread = HandlerThread("WiFiHubNetworkCallback").apply { start() }
  private val callbackHandler = Handler(callbackThread.looper)

  private val requestMutex = Mutex()

  private val _activeNetwork = MutableStateFlow<Network?>(null)
  val activeNetwork: StateFlow<Network?> = _activeNetwork.asStateFlow()

  private val _activeConnectedSnapshot = MutableStateFlow<ConnectedSnapshot?>(null)
  val activeConnectedSnapshot: StateFlow<ConnectedSnapshot?> =
    _activeConnectedSnapshot.asStateFlow()

  private val _connectState = MutableStateFlow<ConnectState>(ConnectState.Idle)
  val connectState: StateFlow<ConnectState> = _connectState.asStateFlow()

  private val _pendingPasswordPrompt = MutableSharedFlow<WiFiNetwork>(extraBufferCapacity = 1)
  val pendingPasswordPrompt: SharedFlow<WiFiNetwork> = _pendingPasswordPrompt.asSharedFlow()

  @Volatile private var activeMode: ActiveConnectionMode = ActiveConnectionMode.NONE
  @Volatile private var activeCallback: ConnectivityManager.NetworkCallback? = null
  @Volatile private var activeDeferred: CompletableDeferred<ConnectResult>? = null
  @Volatile private var activeConnectJob: Job? = null
  @Volatile private var activeRequestSsid: String? = null
  @Volatile private var onLostDebounceJob: Job? = null
  @Volatile private var autoReconnectJob: Job? = null
  @Volatile private var autoReconnectSuppressed = false
  @Volatile private var isSwitchingMode = false
  private val perSsidCooldownUntilMs = ConcurrentHashMap<String, Long>()

  fun clearError() {
    if (_connectState.value is ConnectState.Failed) {
      _connectState.value = ConnectState.Idle
    }
  }

  fun startConnect(network: WiFiNetwork, password: String) {
    if (network.isSecured && password.isEmpty()) {
      _connectState.value = ConnectState.Failed(network.ssid, ConnectErrorType.PASSWORD_REQUIRED)
      return
    }

    autoReconnectSuppressed = false
    perSsidCooldownUntilMs.clear()
    launchConnect(network, password, persistPassword = true, fromAutoReconnect = false)
  }

  suspend fun connectWithSavedIfAvailable(network: WiFiNetwork): Boolean {
    if (!network.isSecured) {
      startConnect(network, "")
      return true
    }
    val saved = savedNetworkDao.getBySsid(network.ssid) ?: return false
    val decryptedPassword = KeystoreCryptoHelper.decrypt(saved.encryptedPassword).orEmpty()
    if (decryptedPassword.isEmpty()) return false
    autoReconnectSuppressed = false
    perSsidCooldownUntilMs.clear()
    launchConnect(
      network = network,
      password = decryptedPassword,
      persistPassword = false,
      fromAutoReconnect = false,
    )
    return true
  }

  suspend fun onHideWifiIconModeChanged(hidden: Boolean) {
    if (!hidden) {
      NetworkBalancerService.hideDnsStatusBarNotification(appContext)
    }
    val snapshot =
      _activeConnectedSnapshot.value
        ?: WifiEventsFlow.seedCurrentConnectedSnapshot(connectivityManager, wifiManager)
    val targetSsid = snapshot?.ssid ?: activeRequestSsid
    val previousMode = activeMode

    if (targetSsid == null || !wifiManager.isWifiEnabled) {
      if (!hidden && previousMode == ActiveConnectionMode.SPECIFIER_HIDDEN) {
        tearDownForModeSwitch()
      }
      return
    }

    if (hidden && previousMode == ActiveConnectionMode.SPECIFIER_HIDDEN && _activeNetwork.value != null) {
      return
    }
    if (!hidden && previousMode == ActiveConnectionMode.SUGGESTION_VISIBLE && _activeNetwork.value != null) {
      return
    }

    val saved = savedNetworkDao.getBySsid(targetSsid)
    val security =
      saved?.securityName?.let { runCatching { SecurityType.valueOf(it) }.getOrNull() }
        ?: snapshot?.securityType
        ?: SecurityType.UNKNOWN
    val decryptedPassword =
      saved?.let { KeystoreCryptoHelper.decrypt(it.encryptedPassword).orEmpty() }.orEmpty()
    val requiresPassword = security != SecurityType.OPEN && security != SecurityType.OWE

    val freqMhz = snapshot?.frequencyMhz ?: 5180
    val target =
      WiFiNetwork(
        ssid = saved?.ssid ?: targetSsid,
        bssid = saved?.bssid ?: snapshot?.bssid.orEmpty(),
        customName = saved?.customName,
        rssi = snapshot?.rssi ?: -65,
        signalLevel = 2,
        frequencyMhz = freqMhz,
        band = WiFiBand.fromFrequencyMhz(freqMhz),
        security = security,
        isConnected = false,
        isSaved = saved != null,
        isHidden = saved?.isHidden ?: false,
      )

    if (requiresPassword && decryptedPassword.isEmpty()) {
      if (hidden) {
        _pendingPasswordPrompt.tryEmit(target)
      } else if (previousMode == ActiveConnectionMode.SPECIFIER_HIDDEN) {
        tearDownForModeSwitch()
      }
      return
    }

    isSwitchingMode = true
    try {
      if (!hidden || previousMode == ActiveConnectionMode.SPECIFIER_HIDDEN) {
        tearDownForModeSwitch()
        delay(400L)
        if (!wifiManager.isWifiEnabled) return
      }

      autoReconnectSuppressed = false
      perSsidCooldownUntilMs.clear()
      launchConnect(
        network = target,
        password = decryptedPassword,
        persistPassword = false,
        fromAutoReconnect = false,
      )
    } finally {
      isSwitchingMode = false
    }
  }

  private suspend fun isVpnFeatureEnabled(): Boolean {
    return settingsDataStore.adBlockerEnabled.first() ||
      (settingsDataStore.hideWifiStatusIcon.first() &&
        settingsDataStore.hiddenConnectionRoute.first() == HiddenConnectionRoute.VPN)
  }

  suspend fun onHiddenConnectionRouteChanged(route: HiddenConnectionRoute) {
    val activeNet = _activeNetwork.value ?: findActiveSystemWifiNetwork()
    when (route) {
      HiddenConnectionRoute.VPN -> {
        NetworkBalancerService.hideDnsStatusBarNotification(appContext)
        if (activeNet != null && settingsDataStore.hideWifiStatusIcon.first()) {
          HubVpnService.start(appContext, activeNet)
        }
      }
      HiddenConnectionRoute.DNS -> {
        if (!settingsDataStore.adBlockerEnabled.first()) {
          HubVpnService.stop(appContext)
        }
        val currentDns = settingsDataStore.fastestDns.first()
        NetworkBalancerService.setDnsSignalEnabled(true, currentDns)
        if (activeNet != null) {
          try {
            connectivityManager.bindProcessToNetwork(activeNet)
          } catch (_: Exception) {
          }
        }
        NetworkBalancerService.refreshDnsNow(appContext)
      }
      HiddenConnectionRoute.NONE -> {
        NetworkBalancerService.hideDnsStatusBarNotification(appContext)
        if (!settingsDataStore.adBlockerEnabled.first()) {
          HubVpnService.stop(appContext)
        }
      }
    }
    if (settingsDataStore.hideWifiStatusIcon.first() && activeMode != ActiveConnectionMode.SPECIFIER_HIDDEN) {
      onHideWifiIconModeChanged(true)
    }
  }

  private suspend fun tearDownForModeSwitch() {
    autoReconnectJob?.cancel()
    activeDeferred?.complete(ConnectResult.Cancelled)
    activeConnectJob?.cancel(CancellationException("Connection mode changed"))
    activeConnectJob = null
    activeRequestSsid = null
    onLostDebounceJob?.cancel()
    onLostDebounceJob = null
    unregisterActiveCallbackLocked()
    clearProcessBinding()
    removeAppSuggestionsSafely()
    activeMode = ActiveConnectionMode.NONE
    _activeNetwork.value = null
    _activeConnectedSnapshot.value = null
    _connectState.value = ConnectState.Idle
    NetworkBalancerService.stop(appContext)
    if (!isVpnFeatureEnabled()) {
      HubVpnService.stop(appContext)
    } else {
      HubVpnService.updateUnderlyingNetwork(appContext, null)
    }
  }

  private fun launchConnect(
    network: WiFiNetwork,
    password: String,
    persistPassword: Boolean,
    fromAutoReconnect: Boolean,
  ) {
    activeDeferred?.complete(ConnectResult.Cancelled)
    activeConnectJob?.cancel(CancellationException("Replaced by new connect request"))
    _connectState.value = ConnectState.Connecting(network.ssid)
    lateinit var launchedJob: Job
    launchedJob =
      scope.launch {
        val result = connectInternal(network, password, persistPassword = persistPassword)
        if (activeConnectJob !== launchedJob) return@launch
        when (result) {
          is ConnectResult.Success -> {
            perSsidCooldownUntilMs.remove(network.ssid)
            _connectState.value = ConnectState.Idle
          }
          ConnectResult.Failed -> {
            if (fromAutoReconnect) {
              perSsidCooldownUntilMs[network.ssid] = System.currentTimeMillis() + 10_000L
              _connectState.value = ConnectState.Idle
            } else {
              _connectState.value = ConnectState.Failed(network.ssid, ConnectErrorType.FAILED)
            }
          }
          ConnectResult.Cancelled -> {
            _connectState.value = ConnectState.Idle
          }
        }
      }
    activeConnectJob = launchedJob
  }

  fun cancelExplicitly() {
    autoReconnectSuppressed = true
    autoReconnectJob?.cancel()
    activeDeferred?.complete(ConnectResult.Cancelled)
    activeConnectJob?.cancel(CancellationException("User cancelled"))
    activeConnectJob = null
    activeRequestSsid = null
    unregisterActiveCallbackLocked()
    if (activeMode == ActiveConnectionMode.SUGGESTION_VISIBLE) {
      removeAppSuggestionsSafely()
      activeMode = ActiveConnectionMode.NONE
    }
    _connectState.value = ConnectState.Idle
  }

  fun onWifiTurnedOff() {
    autoReconnectSuppressed = false
    perSsidCooldownUntilMs.clear()
    autoReconnectJob?.cancel()
    autoReconnectJob = null
    onLostDebounceJob?.cancel()
    onLostDebounceJob = null
    activeDeferred?.complete(ConnectResult.Cancelled)
    activeConnectJob?.cancel(CancellationException("Wi-Fi turned off"))
    activeConnectJob = null
    activeRequestSsid = null
    unregisterActiveCallbackLocked()
    activeMode = ActiveConnectionMode.NONE
    _activeNetwork.value = null
    _activeConnectedSnapshot.value = null
    _connectState.value = ConnectState.Idle
    clearProcessBinding()
    NetworkBalancerService.stop(appContext)
    HubVpnService.stop(appContext)
  }

  fun onWifiTurnedOn() {
    autoReconnectSuppressed = false
    perSsidCooldownUntilMs.clear()
  }

  fun maybeAutoReconnectForVisibleNetworks(visibleNetworks: List<WiFiNetwork>) {
    if (!wifiManager.isWifiEnabled || autoReconnectSuppressed || isSwitchingMode) return
    if (
      _activeNetwork.value != null ||
        activeCallback != null ||
        activeConnectJob?.isActive == true ||
        findActiveSystemWifiNetwork() != null
    ) {
      return
    }
    if (visibleNetworks.isEmpty() || autoReconnectJob?.isActive == true) return

    autoReconnectJob =
      scope.launch {
        delay(350L)
        if (!wifiManager.isWifiEnabled || autoReconnectSuppressed) return@launch
        if (
          _activeNetwork.value != null ||
            activeCallback != null ||
            activeConnectJob?.isActive == true ||
            findActiveSystemWifiNetwork() != null
        ) {
          return@launch
        }
        val savedList = savedNetworkDao.getAll()
        if (savedList.isEmpty()) return@launch

        val now = System.currentTimeMillis()
        val visibleBySsid = visibleNetworks.associateBy { it.ssid }
        val rankedCandidates =
          savedList
            .mapNotNull { entity ->
              val live = visibleBySsid[entity.ssid] ?: return@mapNotNull null
              val cooldownUntil = perSsidCooldownUntilMs[entity.ssid] ?: 0L
              if (cooldownUntil > now) return@mapNotNull null
              entity to live
            }
            .sortedByDescending { (_, live) -> live.rssi }

        for ((entity, liveNetwork) in rankedCandidates) {
          val security =
            runCatching { SecurityType.valueOf(entity.securityName) }.getOrDefault(liveNetwork.security)
          val password = KeystoreCryptoHelper.decrypt(entity.encryptedPassword).orEmpty()
          if (security != SecurityType.OPEN && security != SecurityType.OWE && password.isEmpty()) continue

          val target =
            liveNetwork.copy(
              customName = entity.customName ?: liveNetwork.customName,
              isSaved = true,
              isHidden = entity.isHidden,
            )
          launchConnect(
            network = target,
            password = password,
            persistPassword = false,
            fromAutoReconnect = true,
          )
          break
        }
      }
  }

  suspend fun rotateIdentityAndReconnect(ssid: String) {
    settingsDataStore.rotateIdentity()
    if (isVpnFeatureEnabled()) {
      HubVpnService.rotateIdentity(appContext)
    }

    val saved = savedNetworkDao.getBySsid(ssid) ?: return
    val decryptedPassword = KeystoreCryptoHelper.decrypt(saved.encryptedPassword).orEmpty()
    val security =
      runCatching { SecurityType.valueOf(saved.securityName) }.getOrDefault(SecurityType.UNKNOWN)
    if (security != SecurityType.OPEN && security != SecurityType.OWE && decryptedPassword.isEmpty()) return

    val network =
      WiFiNetwork(
        ssid = saved.ssid,
        bssid = "",
        customName = saved.customName,
        rssi = _activeConnectedSnapshot.value?.rssi ?: -65,
        signalLevel = 2,
        frequencyMhz = _activeConnectedSnapshot.value?.frequencyMhz ?: 5180,
        band = WiFiBand.BAND_5_GHZ,
        security = security,
        isConnected = true,
        isSaved = true,
        isHidden = saved.isHidden,
      )
    connectInternal(network, decryptedPassword, persistPassword = false)
  }

  suspend fun forgetNetwork(ssid: String) {
    autoReconnectSuppressed = false
    perSsidCooldownUntilMs.remove(ssid)
    autoReconnectJob?.cancel()
    if (activeRequestSsid == ssid || _activeConnectedSnapshot.value?.ssid == ssid) {
      activeDeferred?.complete(ConnectResult.Cancelled)
      activeConnectJob?.cancel(CancellationException("Network forgotten"))
      activeConnectJob = null
      activeRequestSsid = null
      onLostDebounceJob?.cancel()
      unregisterActiveCallbackLocked()
      removeAppSuggestionsSafely()
      activeMode = ActiveConnectionMode.NONE
      _activeNetwork.value = null
      _activeConnectedSnapshot.value = null
      _connectState.value = ConnectState.Idle
      clearProcessBinding()
      NetworkBalancerService.stop(appContext)
      if (!isVpnFeatureEnabled()) {
        HubVpnService.stop(appContext)
      } else {
        HubVpnService.updateUnderlyingNetwork(appContext, null)
      }
    }
    savedNetworkDao.deleteBySsid(ssid)
  }

  private suspend fun connectInternal(
    network: WiFiNetwork,
    password: String,
    persistPassword: Boolean,
  ): ConnectResult {
    return requestMutex.withLock {
      onLostDebounceJob?.cancel()
      onLostDebounceJob = null

      if (!wifiManager.isWifiEnabled) {
        return@withLock ConnectResult.Failed
      }

      val hideIcon = settingsDataStore.hideWifiStatusIcon.first()
      activeDeferred?.complete(ConnectResult.Cancelled)

      if (hideIcon) {
        val deferredSuggestionCallback =
          if (activeMode == ActiveConnectionMode.SUGGESTION_VISIBLE) {
            val cb = activeCallback
            activeCallback = null
            cb
          } else {
            val hadPrevious = activeCallback != null || _activeNetwork.value != null
            unregisterActiveCallbackLocked()
            _activeNetwork.value = null
            _activeConnectedSnapshot.value = null
            clearProcessBinding()
            if (hadPrevious) delay(400L)
            null
          }
        connectWithSpecifierHidden(
          network = network,
          password = password,
          persistPassword = persistPassword,
          deferredSuggestionCallback = deferredSuggestionCallback,
        )
      } else {
        val hadPrevious = activeCallback != null || _activeNetwork.value != null
        unregisterActiveCallbackLocked()
        _activeNetwork.value = null
        _activeConnectedSnapshot.value = null
        clearProcessBinding()
        if (hadPrevious) delay(350L)
        connectWithSuggestionVisible(network, password, persistPassword)
      }
    }
  }

  private suspend fun connectWithSpecifierHidden(
    network: WiFiNetwork,
    password: String,
    persistPassword: Boolean,
    deferredSuggestionCallback: ConnectivityManager.NetworkCallback? = null,
  ): ConnectResult {
    if (!wifiManager.isWifiEnabled) {
      deferredSuggestionCallback?.let {
        activeCallback = it
        activeMode = ActiveConnectionMode.SUGGESTION_VISIBLE
      }
      return ConnectResult.Failed
    }
    activeMode = ActiveConnectionMode.SPECIFIER_HIDDEN
    val deferred = CompletableDeferred<ConnectResult>()
    activeDeferred = deferred
    activeRequestSsid = network.ssid

    val request =
      try {
        val specifierBuilder = WifiNetworkSpecifier.Builder().setSsid(network.ssid)
        if (network.isHidden) {
          specifierBuilder.setIsHiddenSsid(true)
        }
        when (network.security) {
          SecurityType.WPA3 -> specifierBuilder.setWpa3Passphrase(password)
          SecurityType.OWE -> specifierBuilder.setIsEnhancedOpen(true)
          SecurityType.OPEN -> Unit
          SecurityType.WPA,
          SecurityType.WPA2,
          SecurityType.WPA_WPA2,
          SecurityType.WPA2_WPA3,
          SecurityType.WEP,
          SecurityType.ENTERPRISE,
          SecurityType.WPA3_ENTERPRISE,
          SecurityType.UNKNOWN -> {
            if (password.isNotEmpty()) {
              specifierBuilder.setWpa2Passphrase(password)
            }
          }
        }

        NetworkRequest.Builder()
          .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
          .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
          .setNetworkSpecifier(specifierBuilder.build())
          .build()
      } catch (t: Throwable) {
        deferredSuggestionCallback?.let {
          activeCallback = it
          activeMode = ActiveConnectionMode.SUGGESTION_VISIBLE
        } ?: run {
          activeRequestSsid = null
          activeMode = ActiveConnectionMode.NONE
        }
        return ConnectResultMapper.mapThrowable(t)
      }

    val callback =
      buildSpecifierNetworkCallback(
        target = network,
        password = password,
        persistPassword = persistPassword,
        deferred = deferred,
        deferredSuggestionCallback = deferredSuggestionCallback,
      )
    activeCallback = callback

    try {
      connectivityManager.requestNetwork(request, callback, callbackHandler, 60_000)
    } catch (t: Throwable) {
      if (activeCallback === callback) {
        activeCallback = null
      }
      deferredSuggestionCallback?.let {
        activeCallback = it
        activeMode = ActiveConnectionMode.SUGGESTION_VISIBLE
      } ?: run {
        activeRequestSsid = null
        activeMode = ActiveConnectionMode.NONE
      }
      return ConnectResultMapper.mapThrowable(t)
    }

    return try {
      deferred.await()
    } catch (t: Throwable) {
      ConnectResultMapper.mapThrowable(t)
    }
  }

  @SuppressLint("MissingPermission")
  private suspend fun connectWithSuggestionVisible(
    network: WiFiNetwork,
    password: String,
    persistPassword: Boolean,
  ): ConnectResult {
    if (!wifiManager.isWifiEnabled) return ConnectResult.Failed
    activeMode = ActiveConnectionMode.SUGGESTION_VISIBLE
    val deferred = CompletableDeferred<ConnectResult>()
    activeDeferred = deferred
    activeRequestSsid = network.ssid

    val suggestion =
      try {
        val builder = WifiNetworkSuggestion.Builder().setSsid(network.ssid).setPriority(100)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          builder.setCredentialSharedWithUser(false)
        }
        if (network.isHidden) {
          builder.setIsHiddenSsid(true)
        }
        when (network.security) {
          SecurityType.WPA3 -> builder.setWpa3Passphrase(password)
          SecurityType.OWE -> builder.setIsEnhancedOpen(true)
          SecurityType.OPEN -> Unit
          SecurityType.WPA,
          SecurityType.WPA2,
          SecurityType.WPA_WPA2,
          SecurityType.WPA2_WPA3,
          SecurityType.WEP,
          SecurityType.ENTERPRISE,
          SecurityType.WPA3_ENTERPRISE,
          SecurityType.UNKNOWN -> {
            if (password.isNotEmpty()) {
              builder.setWpa2Passphrase(password)
            }
          }
        }
        builder.build()
      } catch (t: Throwable) {
        activeRequestSsid = null
        activeMode = ActiveConnectionMode.NONE
        return ConnectResultMapper.mapThrowable(t)
      }

    removeAppSuggestionsSafely()
    var status =
      try {
        wifiManager.addNetworkSuggestions(listOf(suggestion))
      } catch (t: Throwable) {
        activeRequestSsid = null
        activeMode = ActiveConnectionMode.NONE
        return ConnectResultMapper.mapThrowable(t)
      }

    if (status == WifiManager.STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_DUPLICATE) {
      removeAppSuggestionsSafely()
      delay(150L)
      status =
        try {
          wifiManager.addNetworkSuggestions(listOf(suggestion))
        } catch (_: Throwable) {
          WifiManager.STATUS_NETWORK_SUGGESTIONS_ERROR_INTERNAL
        }
    }

    if (status != WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS) {
      activeRequestSsid = null
      activeMode = ActiveConnectionMode.NONE
      return ConnectResult.Failed
    }

    val monitorRequest =
      NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()

    val callback = buildSuggestionMonitorCallback(network, password, persistPassword, deferred)
    activeCallback = callback

    val authReceiver =
      @Suppress("DEPRECATION")
      object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
          when (intent?.action) {
            WifiManager.SUPPLICANT_STATE_CHANGED_ACTION -> {
              val errorCode = intent.getIntExtra(WifiManager.EXTRA_SUPPLICANT_ERROR, -1)
              if (errorCode == WifiManager.ERROR_AUTHENTICATING && !deferred.isCompleted) {
                deferred.complete(ConnectResult.Failed)
              }
            }
            WifiManager.ACTION_WIFI_NETWORK_SUGGESTION_POST_CONNECTION -> {
              val connectedSuggestion =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                  intent.getParcelableExtra(
                    WifiManager.EXTRA_NETWORK_SUGGESTION,
                    WifiNetworkSuggestion::class.java,
                  )
                } else {
                  intent.getParcelableExtra(WifiManager.EXTRA_NETWORK_SUGGESTION)
                }
              val sugSsid =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                  connectedSuggestion?.ssid
                } else {
                  null
                }
              if ((sugSsid == null || sugSsid == network.ssid) && !deferred.isCompleted) {
                findActiveSystemWifiNetwork()?.let { activeNet ->
                  val caps = connectivityManager.getNetworkCapabilities(activeNet)
                  completeSuggestionConnected(network, activeNet, caps, password, persistPassword, deferred)
                }
              }
            }
          }
        }
      }

    @Suppress("DEPRECATION")
    val filter =
      IntentFilter().apply {
        addAction(WifiManager.SUPPLICANT_STATE_CHANGED_ACTION)
        addAction(WifiManager.ACTION_WIFI_NETWORK_SUGGESTION_POST_CONNECTION)
      }
    ContextCompat.registerReceiver(appContext, authReceiver, filter, ContextCompat.RECEIVER_EXPORTED)

    try {
      connectivityManager.registerNetworkCallback(monitorRequest, callback, callbackHandler)
    } catch (t: Throwable) {
      unregisterReceiverSafely(authReceiver)
      if (activeCallback === callback) activeCallback = null
      activeRequestSsid = null
      activeMode = ActiveConnectionMode.NONE
      return ConnectResultMapper.mapThrowable(t)
    }

    // Check immediately if already connected to target SSID on system Wi-Fi
    findActiveSystemWifiNetwork(targetSsid = network.ssid)?.let { activeNet ->
      val caps = connectivityManager.getNetworkCapabilities(activeNet)
      if (matchesTargetNetwork(network, caps)) {
        completeSuggestionConnected(network, activeNet, caps, password, persistPassword, deferred)
      }
    }

    if (!deferred.isCompleted) {
      try {
        @Suppress("DEPRECATION") wifiManager.startScan()
      } catch (_: SecurityException) {
      }
    }

    val result =
      try {
        withTimeoutOrNull(25_000L) { deferred.await() } ?: ConnectResult.Failed
      } catch (t: Throwable) {
        ConnectResultMapper.mapThrowable(t)
      } finally {
        unregisterReceiverSafely(authReceiver)
      }

    if (result !is ConnectResult.Success) {
      if (activeCallback === callback) {
        unregisterActiveCallbackLocked()
      }
      if (result == ConnectResult.Failed) {
        removeAppSuggestionsSafely()
      }
      activeRequestSsid = null
      activeMode = ActiveConnectionMode.NONE
    }
    return result
  }

  private fun matchesTargetNetwork(target: WiFiNetwork, caps: NetworkCapabilities?): Boolean {
    val info = WifiEventsFlow.extractWifiInfo(caps, wifiManager) ?: return false
    val curSsid = WifiEventsFlow.cleanSsid(info.ssid)
    if (curSsid == target.ssid) return true
    val curBssid = info.bssid?.takeIf { isValidMac(it) } ?: return false
    return isValidMac(target.bssid) && curBssid.equals(target.bssid, ignoreCase = true)
  }

  private fun completeSuggestionConnected(
    target: WiFiNetwork,
    net: Network,
    caps: NetworkCapabilities?,
    password: String,
    persistPassword: Boolean,
    deferred: CompletableDeferred<ConnectResult>,
  ) {
    onLostDebounceJob?.cancel()
    onLostDebounceJob = null
    updateConnectedSnapshot(target, net, caps)
    onConnectionEstablished(target, net, caps, password, persistPassword)
    deferred.complete(ConnectResult.Success(net))
  }

  private fun buildSuggestionMonitorCallback(
    target: WiFiNetwork,
    password: String,
    persistPassword: Boolean,
    deferred: CompletableDeferred<ConnectResult>,
  ): ConnectivityManager.NetworkCallback {
    val handleUpdate: (Network, NetworkCapabilities?) -> Unit = { net, caps ->
      val info = WifiEventsFlow.extractWifiInfo(caps, wifiManager)
      val ssid = WifiEventsFlow.cleanSsid(info?.ssid)
      val matched = matchesTargetNetwork(target, caps)
      if (!deferred.isCompleted) {
        if (matched) {
          completeSuggestionConnected(target, net, caps, password, persistPassword, deferred)
        }
      } else if (
        matched || (_activeNetwork.value == net && ssid == null)
      ) {
        // Handle seamless handoffs/roaming onto a new Network object for the same target SSID
        onLostDebounceJob?.cancel()
        onLostDebounceJob = null
        updateConnectedSnapshot(target, net, caps)
      }
    }

    val handleLost: (Network) -> Unit = { net ->
      if (deferred.isCompleted && _activeNetwork.value == net) {
        scheduleOnLostClear(net)
      }
    }

    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
        override fun onAvailable(net: Network) {
          handleUpdate(net, connectivityManager.getNetworkCapabilities(net))
        }

        override fun onCapabilitiesChanged(net: Network, caps: NetworkCapabilities) {
          handleUpdate(net, caps)
        }

        override fun onLost(net: Network) = handleLost(net)
      }
    } else {
      object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(net: Network) {
          handleUpdate(net, connectivityManager.getNetworkCapabilities(net))
        }

        override fun onCapabilitiesChanged(net: Network, caps: NetworkCapabilities) {
          handleUpdate(net, caps)
        }

        override fun onLost(net: Network) = handleLost(net)
      }
    }
  }

  private fun buildSpecifierNetworkCallback(
    target: WiFiNetwork,
    password: String,
    persistPassword: Boolean,
    deferred: CompletableDeferred<ConnectResult>,
    deferredSuggestionCallback: ConnectivityManager.NetworkCallback? = null,
  ): ConnectivityManager.NetworkCallback {
    var suggestionCleaned = false
    val handleAvailable: (Network) -> Unit = { net ->
      onLostDebounceJob?.cancel()
      onLostDebounceJob = null
      if (!suggestionCleaned) {
        suggestionCleaned = true
        deferredSuggestionCallback?.let { oldCb ->
          try {
            connectivityManager.unregisterNetworkCallback(oldCb)
          } catch (_: Exception) {
          }
        }
        removeAppSuggestionsSafely()
      }
      try {
        connectivityManager.bindProcessToNetwork(net)
      } catch (_: Exception) {
      }
      val caps = connectivityManager.getNetworkCapabilities(net)
      updateConnectedSnapshot(target, net, caps)
      onConnectionEstablished(target, net, caps, password, persistPassword)
      deferred.complete(ConnectResultMapper.map(SpecifierRawEvent.Available(net)))
    }

    val handleUnavailable: (ConnectivityManager.NetworkCallback) -> Unit = { cb ->
      if (!deferred.isCompleted) {
        if (activeCallback === cb) {
          unregisterActiveCallbackLocked()
        }
        deferredSuggestionCallback?.let { oldCb ->
          activeCallback = oldCb
          activeMode = ActiveConnectionMode.SUGGESTION_VISIBLE
        } ?: run {
          activeRequestSsid = null
          activeMode = ActiveConnectionMode.NONE
        }
        deferred.complete(ConnectResultMapper.map(SpecifierRawEvent.Unavailable))
      }
    }

    val handleLost: (ConnectivityManager.NetworkCallback, Network) -> Unit = { cb, net ->
      if (!deferred.isCompleted) {
        if (activeCallback === cb) {
          unregisterActiveCallbackLocked()
        }
        deferredSuggestionCallback?.let { oldCb ->
          activeCallback = oldCb
          activeMode = ActiveConnectionMode.SUGGESTION_VISIBLE
        } ?: run {
          activeRequestSsid = null
          activeMode = ActiveConnectionMode.NONE
        }
        deferred.complete(ConnectResultMapper.map(SpecifierRawEvent.LostDuringConnect))
      } else if (_activeNetwork.value == net) {
        scheduleOnLostClear(net)
      }
    }

    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
        override fun onAvailable(net: Network) = handleAvailable(net)

        override fun onCapabilitiesChanged(net: Network, caps: NetworkCapabilities) {
          onLostDebounceJob?.cancel()
          onLostDebounceJob = null
          if (_activeNetwork.value != net) {
            try {
              connectivityManager.bindProcessToNetwork(net)
            } catch (_: Exception) {
            }
          }
          updateConnectedSnapshot(target, net, caps)
        }

        override fun onUnavailable() = handleUnavailable(this)

        override fun onLost(net: Network) = handleLost(this, net)
      }
    } else {
      object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(net: Network) = handleAvailable(net)

        override fun onCapabilitiesChanged(net: Network, caps: NetworkCapabilities) {
          onLostDebounceJob?.cancel()
          onLostDebounceJob = null
          if (_activeNetwork.value != net) {
            try {
              connectivityManager.bindProcessToNetwork(net)
            } catch (_: Exception) {
            }
          }
          updateConnectedSnapshot(target, net, caps)
        }

        override fun onUnavailable() = handleUnavailable(this)

        override fun onLost(net: Network) = handleLost(this, net)
      }
    }
  }

  private fun updateConnectedSnapshot(target: WiFiNetwork, net: Network, caps: NetworkCapabilities?) {
    val info = WifiEventsFlow.extractWifiInfo(caps, wifiManager)
    val ssid = WifiEventsFlow.cleanSsid(info?.ssid) ?: target.ssid
    val prev = _activeConnectedSnapshot.value
    val liveBssid = info?.bssid?.takeIf { isValidMac(it) }
    val fallbackBssid = target.bssid.takeIf { isValidMac(it) } ?: prev?.bssid.orEmpty()
    val next =
      ConnectedSnapshot(
        ssid = ssid,
        bssid = liveBssid ?: fallbackBssid,
        rssi = info?.rssi?.takeIf { it in -120..0 } ?: target.rssi,
        frequencyMhz = info?.frequency?.takeIf { it > 0 } ?: target.frequencyMhz,
        securityType = WifiEventsFlow.mapWifiInfoSecurityType(info) ?: target.security,
      )
    _activeConnectedSnapshot.value = next
    _activeNetwork.value = net
    HubVpnService.updateUnderlyingNetwork(appContext, net)
  }

  private fun onConnectionEstablished(
    target: WiFiNetwork,
    network: Network,
    caps: NetworkCapabilities?,
    password: String,
    persistPassword: Boolean,
  ) {
    scope.launch {
      val info: WifiInfo? = WifiEventsFlow.extractWifiInfo(caps, wifiManager)
      val existing = savedNetworkDao.getBySsid(target.ssid)
      val encryptedPw =
        if (persistPassword && target.isSecured) {
          KeystoreCryptoHelper.encrypt(password) ?: existing?.encryptedPassword
        } else {
          existing?.encryptedPassword
        }

      val resolvedBssid =
        info?.bssid?.takeIf { isValidMac(it) }
          ?: target.bssid.takeIf { isValidMac(it) }
          ?: existing?.bssid.orEmpty()

      savedNetworkDao.upsert(
        SavedNetworkEntity(
          ssid = target.ssid,
          bssid = resolvedBssid,
          customName = existing?.customName ?: target.customName,
          securityName = target.security.name,
          bandLabel = target.band.label,
          lastConnectedAt = System.currentTimeMillis(),
          encryptedPassword = encryptedPw,
          isHidden = target.isHidden,
        )
      )

      if (
        settingsDataStore.hideWifiStatusIcon.first() &&
          settingsDataStore.hiddenConnectionRoute.first() == HiddenConnectionRoute.DNS
      ) {
        val currentDns = settingsDataStore.fastestDns.first()
        NetworkBalancerService.setDnsSignalEnabled(true, currentDns)
        NetworkBalancerService.refreshDnsNow(appContext)
      } else {
        NetworkBalancerService.ensureStarted(appContext)
      }

      if (isVpnFeatureEnabled() && VpnService.prepare(appContext) == null) {
        HubVpnService.start(appContext, network)
      } else if (!isVpnFeatureEnabled()) {
        HubVpnService.stop(appContext)
      }
    }
  }

  private fun scheduleOnLostClear(lostNetwork: Network) {
    onLostDebounceJob?.cancel()
    onLostDebounceJob =
      scope.launch {
        if (wifiManager.isWifiEnabled) {
          delay(1200L)
        }
        if (_activeNetwork.value == lostNetwork) {
          val stillAliveCaps = connectivityManager.getNetworkCapabilities(lostNetwork)
          if (
            wifiManager.isWifiEnabled &&
              stillAliveCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
          ) {
            return@launch
          }

          if (wifiManager.isWifiEnabled && activeMode == ActiveConnectionMode.SUGGESTION_VISIBLE) {
            val replacement = findActiveSystemWifiNetwork(targetSsid = activeRequestSsid)
            if (replacement != null) {
              _activeNetwork.value = replacement
              HubVpnService.updateUnderlyingNetwork(appContext, replacement)
              return@launch
            }
          }

          clearActiveConnectionStateLocked()
        }
      }
  }

  suspend fun verifyActiveConnectionHealth() {
    val activeNet = _activeNetwork.value ?: return
    if (!wifiManager.isWifiEnabled) {
      clearActiveConnectionStateLocked()
      return
    }
    val caps = connectivityManager.getNetworkCapabilities(activeNet)
    if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
      return
    }
    if (activeMode == ActiveConnectionMode.SUGGESTION_VISIBLE) {
      val replacement = findActiveSystemWifiNetwork(targetSsid = activeRequestSsid)
      if (replacement != null) {
        _activeNetwork.value = replacement
        HubVpnService.updateUnderlyingNetwork(appContext, replacement)
        return
      }
    }
    if (onLostDebounceJob?.isActive != true) {
      clearActiveConnectionStateLocked()
    }
  }

  private suspend fun clearActiveConnectionStateLocked() {
    unregisterActiveCallbackLocked()
    activeRequestSsid = null
    activeMode = ActiveConnectionMode.NONE
    _activeNetwork.value = null
    _activeConnectedSnapshot.value = null
    clearProcessBinding()
    NetworkBalancerService.stop(appContext)
    if (!wifiManager.isWifiEnabled || !isVpnFeatureEnabled()) {
      HubVpnService.stop(appContext)
    } else {
      HubVpnService.updateUnderlyingNetwork(appContext, null)
    }
  }

  private fun findActiveSystemWifiNetwork(targetSsid: String? = null): Network? {
    val active = connectivityManager.activeNetwork
    if (active != null) {
      val activeCaps = connectivityManager.getNetworkCapabilities(active)
      if (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
        if (targetSsid == null) return active
        val info = WifiEventsFlow.extractWifiInfo(activeCaps, wifiManager)
        if (WifiEventsFlow.cleanSsid(info?.ssid) == targetSsid) return active
      }
    }
    @Suppress("DEPRECATION")
    val networks = connectivityManager.allNetworks
    var fallbackWifi: Network? = null
    for (net in networks) {
      val caps = connectivityManager.getNetworkCapabilities(net) ?: continue
      if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
      if (targetSsid == null) return net
      val info = WifiEventsFlow.extractWifiInfo(caps, wifiManager)
      if (WifiEventsFlow.cleanSsid(info?.ssid) == targetSsid) return net
      if (fallbackWifi == null) fallbackWifi = net
    }
    return if (targetSsid == null) fallbackWifi else null
  }

  private fun removeAppSuggestionsSafely() {
    try {
      wifiManager.removeNetworkSuggestions(emptyList())
    } catch (_: Exception) {
    }
  }

  private fun unregisterReceiverSafely(receiver: BroadcastReceiver) {
    try {
      appContext.unregisterReceiver(receiver)
    } catch (_: Exception) {
    }
  }

  private fun clearProcessBinding() {
    try {
      connectivityManager.bindProcessToNetwork(null)
    } catch (_: Exception) {
    }
  }

  private fun unregisterActiveCallbackLocked() {
    val cb = activeCallback ?: return
    activeCallback = null
    try {
      connectivityManager.unregisterNetworkCallback(cb)
    } catch (_: Exception) {
    }
  }

  private fun isValidMac(bssid: String?): Boolean {
    if (bssid.isNullOrBlank()) return false
    return bssid != "02:00:00:00:00:00" && bssid != "00:00:00:00:00:00"
  }
}
