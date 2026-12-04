package com.example.data.repository

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import com.example.data.local.SavedNetworkDao
import com.example.data.local.SavedNetworkEntity
import com.example.data.wifi.ConnectedSnapshot
import com.example.data.wifi.ConnectionManager
import com.example.data.wifi.WifiEventsFlow
import com.example.domain.model.AccessPointCandidate
import com.example.domain.model.ConnectState
import com.example.domain.model.SecurityType
import com.example.domain.model.WiFiBand
import com.example.domain.model.WiFiNetwork
import com.example.util.PermissionHelper
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WiFiRepository(
  private val context: Context,
  private val savedNetworkDao: SavedNetworkDao,
  private val connectionManager: ConnectionManager,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val wifiManager =
    context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
  private val connectivityManager =
    context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
  private val scanExecutor = Executors.newSingleThreadExecutor()

  private val _isWifiEnabled = MutableStateFlow(wifiManager.isWifiEnabled)
  val isWifiEnabled: StateFlow<Boolean> = _isWifiEnabled.asStateFlow()

  private val _hasScanPermission = MutableStateFlow(PermissionHelper.hasScanPermissions(context))
  val hasScanPermission: StateFlow<Boolean> = _hasScanPermission.asStateFlow()

  private data class CachedScanEntry(val result: ScanResult, val lastSeenMs: Long)

  private val scanCache = ConcurrentHashMap<String, CachedScanEntry>()
  private val _cachedScans = MutableStateFlow<List<ScanResult>>(emptyList())

  private val _systemConnectedSnapshot =
    MutableStateFlow(
      WifiEventsFlow.seedCurrentConnectedSnapshot(connectivityManager, wifiManager)
    )

  /**
   * Single source of truth for the active connected snapshot:
   * ConnectionManager's app-owned connection first, then system TRANSPORT_WIFI fallback.
   */
  private val effectiveConnectedSnapshot: StateFlow<ConnectedSnapshot?> =
    combine(connectionManager.activeConnectedSnapshot, _systemConnectedSnapshot) {
        appOwned,
        systemSnapshot ->
        appOwned ?: systemSnapshot
      }
      .distinctUntilChanged()
      .stateIn(scope, SharingStarted.Eagerly, connectionManager.activeConnectedSnapshot.value ?: _systemConnectedSnapshot.value)

  val connectState: StateFlow<ConnectState> = connectionManager.connectState

  private val savedNetworksFlow = savedNetworkDao.observeAll()

  private var periodicScanJob: Job? = null
  private var connectedCollectorJob: Job? = null
  private var activeNetworkDropJob: Job? = null
  private var monitorsRegistered = false
  @Volatile private var lastScanTriggerMs = 0L

  val connectedNetwork: StateFlow<WiFiNetwork?> =
    combine(effectiveConnectedSnapshot, _cachedScans, savedNetworksFlow, _isWifiEnabled) {
        connected,
        scans,
        saved,
        wifiOn ->
        if (!wifiOn || connected == null) return@combine null
        val savedEntity = findSavedEntity(saved, connected.bssid, connected.ssid)
        val matchingScans = scans.filter { extractSsid(it) == connected.ssid }
        val bestScan =
          matchingScans.firstOrNull {
            connected.bssid.isNotBlank() && it.BSSID.equals(connected.bssid, ignoreCase = true)
          } ?: matchingScans.maxByOrNull { it.level }
        val security =
          bestScan?.let { parseSecurity(it.capabilities) }
            ?: connected.securityType
            ?: savedEntity?.securityName?.let { runCatching { SecurityType.valueOf(it) }.getOrNull() }
            ?: SecurityType.UNKNOWN
        val freq =
          if (connected.frequencyMhz > 0) connected.frequencyMhz
          else (bestScan?.frequency ?: 2412)
        val rssi = if (connected.rssi in -120..0) connected.rssi else (bestScan?.level ?: -65)
        WiFiNetwork(
          ssid = connected.ssid,
          bssid = connected.bssid.ifBlank { bestScan?.BSSID.orEmpty() },
          customName = savedEntity?.customName,
          rssi = rssi,
          signalLevel = rssiToLevel(rssi),
          frequencyMhz = freq,
          band = WiFiBand.fromFrequencyMhz(freq),
          security = security,
          isConnected = true,
          isSaved = savedEntity != null,
          isHidden = savedEntity?.isHidden ?: false,
          candidates =
            matchingScans.map { sr ->
              AccessPointCandidate(
                bssid = sr.BSSID.orEmpty(),
                rssi = sr.level,
                frequencyMhz = sr.frequency,
                band = WiFiBand.fromFrequencyMhz(sr.frequency),
              )
            },
        )
      }
      .distinctUntilChanged()
      .stateIn(scope, SharingStarted.WhileSubscribed(5_000L), null)

  val nearbyNetworks: StateFlow<List<WiFiNetwork>> =
    combine(_cachedScans, connectedNetwork, savedNetworksFlow, _isWifiEnabled) {
        scans,
        connected,
        saved,
        wifiOn ->
        if (!wifiOn) return@combine emptyList()
        val grouped = scans.groupBy { extractSsid(it) }

        grouped.entries
          .mapNotNull { (ssid, results) ->
            if (ssid.isBlank()) return@mapNotNull null
            if (connected != null && ssid == connected.ssid) return@mapNotNull null
            if (
              connected != null &&
                connected.bssid.isNotBlank() &&
                results.any { it.BSSID.equals(connected.bssid, ignoreCase = true) }
            ) {
              return@mapNotNull null
            }

            val best =
              results.maxWithOrNull(
                compareBy<ScanResult> { it.level }
                  .thenBy { WiFiBand.fromFrequencyMhz(it.frequency).rank }
              ) ?: return@mapNotNull null
            val bssid = best.BSSID.orEmpty()
            val savedEntity = findSavedEntity(saved, bssid, ssid)
            WiFiNetwork(
              ssid = ssid,
              bssid = bssid,
              customName = savedEntity?.customName,
              rssi = best.level,
              signalLevel = rssiToLevel(best.level),
              frequencyMhz = best.frequency,
              band = WiFiBand.fromFrequencyMhz(best.frequency),
              security = parseSecurity(best.capabilities),
              isConnected = false,
              isSaved = savedEntity != null,
              isHidden = savedEntity?.isHidden ?: false,
              candidates =
                results.map { sr ->
                  AccessPointCandidate(
                    bssid = sr.BSSID.orEmpty(),
                    rssi = sr.level,
                    frequencyMhz = sr.frequency,
                    band = WiFiBand.fromFrequencyMhz(sr.frequency),
                  )
                },
            )
          }
          .distinctBy { it.ssid }
          .sortedWith(
            compareByDescending<WiFiNetwork> { it.rssi }
              .thenByDescending { it.band.rank }
              .thenBy { it.displayName.lowercase() }
          )
      }
      .distinctUntilChanged()
      .stateIn(scope, SharingStarted.WhileSubscribed(5_000L), emptyList())

  private val wifiStateReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) {
        when (intent?.action) {
          WifiManager.WIFI_STATE_CHANGED_ACTION -> {
            val state =
              intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
            when (state) {
              WifiManager.WIFI_STATE_DISABLED,
              WifiManager.WIFI_STATE_DISABLING -> {
                _isWifiEnabled.value = false
                scanCache.clear()
                _cachedScans.value = emptyList()
                _systemConnectedSnapshot.value = null
                lastScanTriggerMs = 0L
                connectionManager.onWifiTurnedOff()
              }
              WifiManager.WIFI_STATE_ENABLED -> {
                _isWifiEnabled.value = true
                lastScanTriggerMs = 0L
                _systemConnectedSnapshot.value =
                  WifiEventsFlow.seedCurrentConnectedSnapshot(connectivityManager, wifiManager)
                connectionManager.onWifiTurnedOn()
                triggerScan()
              }
              else -> {
                val enabled = wifiManager.isWifiEnabled
                _isWifiEnabled.value = enabled
                if (!enabled) {
                  scanCache.clear()
                  _cachedScans.value = emptyList()
                  _systemConnectedSnapshot.value = null
                  lastScanTriggerMs = 0L
                  connectionManager.onWifiTurnedOff()
                }
              }
            }
          }
          WifiManager.SCAN_RESULTS_AVAILABLE_ACTION -> {
            refreshScanResults()
          }
        }
      }
    }

  private var scanResultsCallback: Any? = null

  fun startMonitoring() {
    refreshPermissionState()
    _isWifiEnabled.value = wifiManager.isWifiEnabled

    if (!monitorsRegistered) {
      monitorsRegistered = true
      val filter =
        IntentFilter().apply {
          addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
          addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.registerReceiver(wifiStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
      } else {
        context.registerReceiver(wifiStateReceiver, filter)
      }

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val cb =
          object : WifiManager.ScanResultsCallback() {
            override fun onScanResultsAvailable() {
              refreshScanResults()
            }
          }
        scanResultsCallback = cb
        try {
          wifiManager.registerScanResultsCallback(scanExecutor, cb)
        } catch (_: SecurityException) {
        }
      }

      connectedCollectorJob =
        scope.launch {
          WifiEventsFlow.connectedNetworkFlow(connectivityManager, wifiManager, scope).collect {
            snapshot ->
            _systemConnectedSnapshot.value = snapshot
            if (snapshot == null) {
              connectionManager.verifyActiveConnectionHealth()
            }
          }
        }

      activeNetworkDropJob =
        scope.launch {
          var prevWasConnected = false
          connectionManager.activeNetwork.collect { net ->
            if (prevWasConnected && net == null && wifiManager.isWifiEnabled) {
              refreshScanResults()
            }
            prevWasConnected = net != null
          }
        }
    }

    refreshScanResults()
    startPeriodicScanning()
  }

  fun stopMonitoring() {
    periodicScanJob?.cancel()
    periodicScanJob = null
    connectionManager.cancelExplicitly()
    connectedCollectorJob?.cancel()
    connectedCollectorJob = null
    activeNetworkDropJob?.cancel()
    activeNetworkDropJob = null
    if (monitorsRegistered) {
      monitorsRegistered = false
      runCatching { context.unregisterReceiver(wifiStateReceiver) }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val cb = scanResultsCallback as? WifiManager.ScanResultsCallback
        if (cb != null) {
          runCatching { wifiManager.unregisterScanResultsCallback(cb) }
        }
        scanResultsCallback = null
      }
    }
  }

  fun refreshPermissionState() {
    val granted = PermissionHelper.hasScanPermissions(context)
    _hasScanPermission.value = granted
    if (granted) {
      if (_systemConnectedSnapshot.value == null) {
        _systemConnectedSnapshot.value =
          WifiEventsFlow.seedCurrentConnectedSnapshot(connectivityManager, wifiManager)
      }
      refreshScanResults()
      triggerScan()
    }
  }

  fun triggerScan() {
    if (!PermissionHelper.hasScanPermissions(context) || !wifiManager.isWifiEnabled) return
    val now = System.currentTimeMillis()
    if (now - lastScanTriggerMs < 10_000L) {
      refreshScanResults()
      return
    }
    lastScanTriggerMs = now
    scope.launch {
      try {
        @Suppress("DEPRECATION") wifiManager.startScan()
      } catch (_: SecurityException) {
      }
      refreshScanResults()
    }
  }

  private fun startPeriodicScanning() {
    if (periodicScanJob != null) return
    periodicScanJob =
      scope.launch {
        while (isActive) {
          val wifiOn = wifiManager.isWifiEnabled
          _isWifiEnabled.value = wifiOn
          connectionManager.verifyActiveConnectionHealth()
          val hasLiveSystemWifi =
            wifiOn && WifiEventsFlow.findLiveWifiNetwork(connectivityManager) != null
          if (!hasLiveSystemWifi) {
            if (_systemConnectedSnapshot.value != null) {
              _systemConnectedSnapshot.value = null
            }
            connectionManager.verifyActiveConnectionHealth()
          } else {
            val liveSystemSnapshot =
              WifiEventsFlow.seedCurrentConnectedSnapshot(connectivityManager, wifiManager)
            if (liveSystemSnapshot == null) {
              _systemConnectedSnapshot.value = null
              connectionManager.verifyActiveConnectionHealth()
            } else if (_systemConnectedSnapshot.value != liveSystemSnapshot) {
              _systemConnectedSnapshot.value = liveSystemSnapshot
            }
          }
          if (wifiOn && PermissionHelper.hasScanPermissions(context)) {
            val now = System.currentTimeMillis()
            if (now - lastScanTriggerMs >= 15_000L) {
              lastScanTriggerMs = now
              try {
                @Suppress("DEPRECATION") wifiManager.startScan()
              } catch (_: SecurityException) {
              }
            }
            refreshScanResults()
          }
          delay(2_500L)
        }
      }
  }

  @SuppressLint("MissingPermission")
  private fun refreshScanResults() {
    if (!PermissionHelper.hasScanPermissions(context)) return
    val results =
      try {
        wifiManager.scanResults.orEmpty()
      } catch (_: SecurityException) {
        emptyList()
      }

    val now = System.currentTimeMillis()
    if (results.isNotEmpty()) {
      for (sr in results) {
        val bssidKey = sr.BSSID?.lowercase()?.takeIf { it.isNotBlank() } ?: continue
        scanCache[bssidKey] = CachedScanEntry(sr, now)
      }
    }

    val iter = scanCache.entries.iterator()
    while (iter.hasNext()) {
      if (now - iter.next().value.lastSeenMs > 95_000L) {
        iter.remove()
      }
    }

    _cachedScans.value = scanCache.values.map { it.result }

    if (
      wifiManager.isWifiEnabled &&
        connectionManager.activeNetwork.value == null &&
        _systemConnectedSnapshot.value == null
    ) {
      val visible =
        scanCache.values
          .mapNotNull { entry ->
            val sr = entry.result
            val ssid = extractSsid(sr)
            if (ssid.isBlank()) return@mapNotNull null
            WiFiNetwork(
              ssid = ssid,
              bssid = sr.BSSID.orEmpty(),
              customName = null,
              rssi = sr.level,
              signalLevel = rssiToLevel(sr.level),
              frequencyMhz = sr.frequency,
              band = WiFiBand.fromFrequencyMhz(sr.frequency),
              security = parseSecurity(sr.capabilities),
              isConnected = false,
              isSaved = false,
            )
          }
          .distinctBy { it.ssid }
      connectionManager.maybeAutoReconnectForVisibleNetworks(visible)
    }
  }

  fun clearConnectError() {
    connectionManager.clearError()
  }

  fun cancelConnectionAttempt() {
    connectionManager.cancelExplicitly()
  }

  fun connectToNetwork(network: WiFiNetwork, password: String) {
    connectionManager.startConnect(network, password)
  }

  suspend fun connectWithSavedIfAvailable(network: WiFiNetwork): Boolean =
    withContext(Dispatchers.IO) { connectionManager.connectWithSavedIfAvailable(network) }

  suspend fun renameNetwork(ssid: String, newName: String) {
    withContext(Dispatchers.IO) {
      val trimmed = newName.trim().takeIf { it.isNotEmpty() }
      val existing = savedNetworkDao.getBySsid(ssid)
      if (existing != null) {
        savedNetworkDao.updateCustomName(ssid, trimmed)
      } else {
        val current = connectedNetwork.value
        savedNetworkDao.upsert(
          SavedNetworkEntity(
            ssid = ssid,
            bssid = current?.bssid.orEmpty(),
            customName = trimmed,
            securityName = (current?.security ?: SecurityType.UNKNOWN).name,
            bandLabel = (current?.band ?: WiFiBand.BAND_5_GHZ).label,
            lastConnectedAt = System.currentTimeMillis(),
            encryptedPassword = null,
            isHidden = current?.isHidden ?: false,
          )
        )
      }
    }
  }

  suspend fun changeIdentity(ssid: String) {
    withContext(Dispatchers.IO) { connectionManager.rotateIdentityAndReconnect(ssid) }
  }

  suspend fun forgetNetwork(ssid: String) {
    withContext(Dispatchers.IO) { connectionManager.forgetNetwork(ssid) }
  }

  private fun findSavedEntity(
    saved: List<SavedNetworkEntity>,
    bssid: String,
    ssid: String,
  ): SavedNetworkEntity? {
    if (bssid.isNotBlank()) {
      saved.firstOrNull { it.bssid.equals(bssid, ignoreCase = true) }?.let { return it }
    }
    return saved.firstOrNull { it.ssid == ssid }
  }

  @Suppress("DEPRECATION")
  private fun extractSsid(scanResult: ScanResult): String {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val modern = scanResult.wifiSsid?.toString()?.removeSurrounding("\"")
      if (!modern.isNullOrBlank()) return modern
    }
    return scanResult.SSID.orEmpty().removeSurrounding("\"")
  }

  companion object {
    fun rssiToLevel(rssi: Int): Int =
      when {
        rssi >= -55 -> 3
        rssi >= -67 -> 2
        rssi >= -78 -> 1
        else -> 0
      }

    private val WPA1_TOKEN_REGEX = Regex("\\[WPA-(?!2)")

    fun parseSecurity(capabilities: String): SecurityType {
      val trimmed = capabilities.trim()
      if (trimmed.isEmpty()) return SecurityType.UNKNOWN
      val upper = trimmed.uppercase()

      val hasEap = "EAP" in upper || "802.1X" in upper || "SUITE_B" in upper
      if (hasEap) {
        return if ("SUITE_B" in upper || "EAP_WPA3" in upper || "WPA3" in upper) {
          SecurityType.WPA3_ENTERPRISE
        } else {
          SecurityType.ENTERPRISE
        }
      }

      val hasSae = "SAE" in upper
      val hasPsk = "PSK" in upper
      val hasWpa1 = WPA1_TOKEN_REGEX.containsMatchIn(upper)
      val hasWpa2OrRsn = "[WPA2" in upper || "WPA2-" in upper || "[RSN" in upper || "RSN-" in upper

      if (hasSae && (hasPsk || hasWpa1)) return SecurityType.WPA2_WPA3
      if (hasSae) return SecurityType.WPA3
      if (hasWpa1 && hasWpa2OrRsn) return SecurityType.WPA_WPA2
      if (hasWpa2OrRsn) return SecurityType.WPA2
      if (hasWpa1) return SecurityType.WPA
      if (hasPsk) return SecurityType.WPA2
      if ("WEP" in upper) return SecurityType.WEP
      if ("OWE" in upper) return SecurityType.OWE

      return SecurityType.OPEN
    }
  }
}
