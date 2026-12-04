package com.example.data.wifi

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import androidx.core.content.ContextCompat
import com.example.data.preferences.SettingsDataStore
import com.example.domain.model.HotspotErrorType
import com.example.domain.model.HotspotSecurityType
import com.example.domain.model.HotspotState
import com.example.util.PermissionHelper
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

class HotspotManager(
  private val appContext: Context,
  private val settingsDataStore: SettingsDataStore,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
  private val wifiP2pManager =
    appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
  private val p2pThread = HandlerThread("WiFiHubHotspotP2p").apply { start() }
  private val p2pHandler = Handler(p2pThread.looper)
  private val mutex = Mutex()

  private val _state = MutableStateFlow(HotspotState())
  val state: StateFlow<HotspotState> = _state.asStateFlow()

  @Volatile private var p2pChannel: WifiP2pManager.Channel? = null
  @Volatile private var receiverRegistered = false
  @Volatile private var intentionalActive = false

  private val p2pStateReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) {
        when (intent?.action) {
          WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
            val p2pState =
              intent.getIntExtra(
                WifiP2pManager.EXTRA_WIFI_STATE,
                WifiP2pManager.WIFI_P2P_STATE_DISABLED,
              )
            if (p2pState != WifiP2pManager.WIFI_P2P_STATE_ENABLED && intentionalActive) {
              intentionalActive = false
              _state.value =
                _state.value.copy(
                  isActive = false,
                  isStarting = false,
                  activeSsid = null,
                  activePassword = null,
                )
            }
          }
          WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
            if (!intentionalActive) return
            val group =
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_GROUP, WifiP2pGroup::class.java)
              } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_GROUP)
              }
            if (group != null && group.isGroupOwner) {
              val groupName = group.networkName?.takeIf { it.isNotBlank() }
              val groupPass = group.passphrase?.takeIf { it.isNotBlank() }
              if (groupName != null) {
                _state.value =
                  _state.value.copy(
                    isActive = true,
                    isStarting = false,
                    activeSsid = groupName,
                    activeSecurityType = HotspotSecurityType.PASSWORD,
                    activePassword = groupPass ?: _state.value.password,
                    errorType = null,
                  )
              }
            }
          }
        }
      }
    }

  init {
    scope.launch {
      val ssid = settingsDataStore.hotspotSsid.first()
      val security = settingsDataStore.hotspotSecurityType.first()
      val password = settingsDataStore.hotspotPassword.first()
      _state.value =
        _state.value.copy(
          ssid = ssid,
          securityType = security,
          password = password,
        )
    }
  }

  fun clearError() {
    if (_state.value.errorType != null) {
      _state.value = _state.value.copy(errorType = null)
    }
  }

  fun toggleHotspot(enable: Boolean) {
    scope.launch {
      if (enable) {
        startHotspotLocked()
      } else {
        stopHotspotLocked()
      }
    }
  }

  fun toggleHotspotWithConfig(
    enable: Boolean,
    ssid: String,
    securityType: HotspotSecurityType,
    password: String,
  ) {
    scope.launch {
      if (!enable) {
        stopHotspotLocked()
        return@launch
      }
      val trimmedSsid = ssid.trim()
      val validationError = validateConfig(trimmedSsid, securityType, password)
      if (validationError != null) {
        _state.value =
          _state.value.copy(
            isActive = false,
            isStarting = false,
            errorType = validationError,
          )
        return@launch
      }
      settingsDataStore.saveHotspotConfig(trimmedSsid, securityType, password)
      _state.value =
        _state.value.copy(
          ssid = trimmedSsid,
          securityType = securityType,
          password = password,
          errorType = null,
        )
      startHotspotLocked()
    }
  }

  fun saveAndApplyConfig(
    ssid: String,
    securityType: HotspotSecurityType,
    password: String,
  ) {
    scope.launch {
      val trimmedSsid = ssid.trim()
      val validationError = validateConfig(trimmedSsid, securityType, password)
      if (validationError != null) {
        _state.value = _state.value.copy(errorType = validationError, configSavedNotice = false)
        return@launch
      }

      settingsDataStore.saveHotspotConfig(trimmedSsid, securityType, password)
      val wasActive = _state.value.isActive || _state.value.isStarting
      _state.value =
        _state.value.copy(
          ssid = trimmedSsid,
          securityType = securityType,
          password = password,
          errorType = null,
          configSavedNotice = true,
        )

      if (wasActive) {
        stopHotspotLocked()
        delay(350L)
        startHotspotLocked()
      }

      delay(1_800L)
      if (_state.value.configSavedNotice) {
        _state.value = _state.value.copy(configSavedNotice = false)
      }
    }
  }

  @SuppressLint("MissingPermission")
  private suspend fun startHotspotLocked() {
    mutex.withLock {
      if (_state.value.isActive || _state.value.isStarting) return

      if (!PermissionHelper.hasHotspotPermissions(appContext)) {
        _state.value =
          _state.value.copy(
            isActive = false,
            isStarting = false,
            errorType = HotspotErrorType.PERMISSION_REQUIRED,
          )
        return
      }

      val currentSsid = _state.value.ssid.trim()
      val currentSecurity = _state.value.securityType
      val currentPassword = _state.value.password
      val validationError = validateConfig(currentSsid, currentSecurity, currentPassword)
      if (validationError != null) {
        _state.value =
          _state.value.copy(
            isActive = false,
            isStarting = false,
            errorType = validationError,
          )
        return
      }

      if (currentSecurity == HotspotSecurityType.OPEN) {
        _state.value =
          _state.value.copy(
            isActive = false,
            isStarting = false,
            errorType = HotspotErrorType.OPEN_REQUIRES_PASSWORD,
          )
        return
      }

      val p2p = wifiP2pManager
      if (p2p == null || !wifiManager.isWifiEnabled) {
        _state.value =
          _state.value.copy(
            isActive = false,
            isStarting = false,
            errorType = HotspotErrorType.FAILED,
          )
        return
      }

      val channel = ensureChannel(p2p)
      if (channel == null) {
        _state.value =
          _state.value.copy(
            isActive = false,
            isStarting = false,
            errorType = HotspotErrorType.FAILED,
          )
        return
      }

      ensureReceiverRegistered()
      _state.value = _state.value.copy(isStarting = true, errorType = null)

      // Clear any previous lingering P2P group before starting with exact user credentials.
      awaitRemoveGroup(p2p, channel)
      delay(220L)

      val broadcastSsid = formatP2pNetworkName(currentSsid)
      val p2pConfig =
        try {
          WifiP2pConfig.Builder()
            .setNetworkName(broadcastSsid)
            .setPassphrase(currentPassword)
            .enablePersistentMode(false)
            .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
            .build()
        } catch (_: Throwable) {
          _state.value =
            _state.value.copy(
              isActive = false,
              isStarting = false,
              errorType = HotspotErrorType.FAILED,
            )
          return
        }

      val createOutcome = awaitCreateGroup(p2p, channel, p2pConfig)
      if (!createOutcome.success) {
        intentionalActive = false
        val mappedError =
          when (createOutcome.reason) {
            WifiP2pManager.BUSY -> HotspotErrorType.INCOMPATIBLE_MODE
            WifiP2pManager.P2P_UNSUPPORTED -> HotspotErrorType.TETHERING_DISALLOWED
            else -> HotspotErrorType.FAILED
          }
        _state.value =
          _state.value.copy(
            isActive = false,
            isStarting = false,
            activeSsid = null,
            activePassword = null,
            errorType = mappedError,
          )
        return
      }

      intentionalActive = true
      val group = pollGroupInfo(p2p, channel)
      val liveSsid = group?.networkName?.takeIf { it.isNotBlank() } ?: broadcastSsid
      val livePass = group?.passphrase?.takeIf { it.isNotBlank() } ?: currentPassword

      _state.value =
        _state.value.copy(
          isActive = true,
          isStarting = false,
          activeSsid = liveSsid,
          activeSecurityType = HotspotSecurityType.PASSWORD,
          activePassword = livePass,
          errorType = null,
        )
    }
  }

  @SuppressLint("MissingPermission")
  private suspend fun stopHotspotLocked() {
    mutex.withLock {
      intentionalActive = false
      val p2p = wifiP2pManager
      val channel = p2pChannel ?: p2p?.let { ensureChannel(it) }
      if (p2p != null && channel != null) {
        awaitRemoveGroup(p2p, channel)
      }
      _state.value =
        _state.value.copy(
          isActive = false,
          isStarting = false,
          activeSsid = null,
          activePassword = null,
        )
    }
  }

  private fun ensureChannel(p2p: WifiP2pManager): WifiP2pManager.Channel? {
    p2pChannel?.let { return it }
    val created =
      runCatching {
          p2p.initialize(appContext, p2pHandler.looper) {
            p2pChannel = null
          }
        }
        .getOrNull()
    p2pChannel = created
    return created
  }

  private fun ensureReceiverRegistered() {
    if (receiverRegistered) return
    receiverRegistered = true
    val filter =
      IntentFilter().apply {
        addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
      }
    runCatching {
      ContextCompat.registerReceiver(appContext, p2pStateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }
  }

  private data class ActionOutcome(val success: Boolean, val reason: Int = -1)

  @SuppressLint("MissingPermission")
  private suspend fun awaitCreateGroup(
    p2p: WifiP2pManager,
    channel: WifiP2pManager.Channel,
    config: WifiP2pConfig,
  ): ActionOutcome =
    withTimeoutOrNull(8_000L) {
      suspendCancellableCoroutine { cont ->
        try {
          p2p.createGroup(
            channel,
            config,
            object : WifiP2pManager.ActionListener {
              override fun onSuccess() {
                if (cont.isActive) cont.resume(ActionOutcome(true))
              }

              override fun onFailure(reason: Int) {
                if (cont.isActive) cont.resume(ActionOutcome(false, reason))
              }
            },
          )
        } catch (_: Throwable) {
          if (cont.isActive) cont.resume(ActionOutcome(false, WifiP2pManager.ERROR))
        }
      }
    } ?: ActionOutcome(false, WifiP2pManager.ERROR)

  @SuppressLint("MissingPermission")
  private suspend fun awaitRemoveGroup(
    p2p: WifiP2pManager,
    channel: WifiP2pManager.Channel,
  ) {
    withTimeoutOrNull(1_200L) {
      suspendCancellableCoroutine<Unit> { cont ->
        try {
          p2p.removeGroup(
            channel,
            object : WifiP2pManager.ActionListener {
              override fun onSuccess() {
                if (cont.isActive) cont.resume(Unit)
              }

              override fun onFailure(reason: Int) {
                if (cont.isActive) cont.resume(Unit)
              }
            },
          )
        } catch (_: Throwable) {
          if (cont.isActive) cont.resume(Unit)
        }
      }
    }
  }

  @SuppressLint("MissingPermission")
  private suspend fun pollGroupInfo(
    p2p: WifiP2pManager,
    channel: WifiP2pManager.Channel,
  ): WifiP2pGroup? {
    repeat(6) { attempt ->
      val group =
        withTimeoutOrNull(600L) {
          suspendCancellableCoroutine<WifiP2pGroup?> { cont ->
            try {
              p2p.requestGroupInfo(channel) { info ->
                if (cont.isActive) cont.resume(info)
              }
            } catch (_: Throwable) {
              if (cont.isActive) cont.resume(null)
            }
          }
        }
      if (group != null && !group.networkName.isNullOrBlank()) {
        return group
      }
      if (attempt < 5) delay(180L)
    }
    return null
  }

  companion object {
    private const val P2P_PREFIX = "DIRECT-WH-"
    private val P2P_VALID_REGEX = Regex("^DIRECT-[A-Za-z0-9]{2}-.+")

    fun formatP2pNetworkName(userSsid: String): String {
      val clean = userSsid.trim().ifEmpty { "Wi-Fi Hub" }
      val rawCandidate =
        if (P2P_VALID_REGEX.matches(clean)) {
          clean
        } else {
          "$P2P_PREFIX$clean"
        }
      return truncateUtf8ToBytes(rawCandidate, maxBytes = 32)
    }

    private fun truncateUtf8ToBytes(input: String, maxBytes: Int): String {
      val fullBytes = input.toByteArray(Charsets.UTF_8)
      if (fullBytes.size <= maxBytes) return input
      val sb = StringBuilder()
      var used = 0
      for (ch in input) {
        val charBytes = ch.toString().toByteArray(Charsets.UTF_8).size
        if (used + charBytes > maxBytes) break
        sb.append(ch)
        used += charBytes
      }
      return sb.toString()
    }

    fun validateConfig(
      ssid: String,
      securityType: HotspotSecurityType,
      password: String,
    ): HotspotErrorType? {
      val cleanSsid = ssid.trim()
      val utf8Bytes = cleanSsid.toByteArray(Charsets.UTF_8).size
      if (cleanSsid.isEmpty() || utf8Bytes > 32) {
        return HotspotErrorType.SSID_REQUIRED
      }
      if (securityType == HotspotSecurityType.PASSWORD && password.length !in 8..63) {
        return HotspotErrorType.PASSWORD_TOO_SHORT
      }
      return null
    }
  }
}
