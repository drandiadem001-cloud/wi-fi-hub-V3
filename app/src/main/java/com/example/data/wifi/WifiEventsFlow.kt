package com.example.data.wifi

import android.annotation.SuppressLint
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.SupplicantState
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.example.domain.model.SecurityType
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

data class ConnectedSnapshot(
  val ssid: String,
  val bssid: String,
  val rssi: Int,
  val frequencyMhz: Int,
  val securityType: SecurityType? = null,
)

object WifiEventsFlow {

  /**
   * Observes system/active TRANSPORT_WIFI callbacks across all live Wi-Fi networks
   * (independent of VPN activeNetwork override), preventing false disconnects during roaming
   * and preventing stale connected state when Wi-Fi is actually gone.
   */
  @SuppressLint("MissingPermission")
  fun connectedNetworkFlow(
    connectivityManager: ConnectivityManager,
    wifiManager: WifiManager,
    scope: CoroutineScope,
  ): Flow<ConnectedSnapshot?> = callbackFlow {
    val liveWifiNetworks = ConcurrentHashMap<Network, NetworkCapabilities?>()
    var lastSnapshot: ConnectedSnapshot? =
      seedCurrentConnectedSnapshot(connectivityManager, wifiManager)
    trySend(lastSnapshot)

    var clearJob: Job? = null

    fun buildSnapshotFrom(caps: NetworkCapabilities?, allowFallbackLast: Boolean): ConnectedSnapshot? {
      if (!wifiManager.isWifiEnabled) return null
      val info = extractWifiInfo(caps, wifiManager)
      if (!isWifiInfoConnected(info)) return null
      val validBssid =
        info?.bssid?.takeIf {
          it.isNotBlank() && it != "02:00:00:00:00:00" && it != "00:00:00:00:00:00"
        }
      val ssid = cleanSsid(info?.ssid)
      val resolvedSec = mapWifiInfoSecurityType(info) ?: lastSnapshot?.securityType
      return when {
        ssid != null ->
          ConnectedSnapshot(
            ssid = ssid,
            bssid = validBssid.orEmpty(),
            rssi = info?.rssi?.takeIf { it in -120..0 } ?: (lastSnapshot?.rssi ?: -65),
            frequencyMhz = info?.frequency?.takeIf { it > 0 } ?: (lastSnapshot?.frequencyMhz ?: 2412),
            securityType = resolvedSec,
          )
        allowFallbackLast && lastSnapshot != null ->
          lastSnapshot!!.copy(
            bssid = validBssid ?: lastSnapshot!!.bssid,
            rssi = info?.rssi?.takeIf { it in -120..0 } ?: lastSnapshot!!.rssi,
            frequencyMhz = info?.frequency?.takeIf { it > 0 } ?: lastSnapshot!!.frequencyMhz,
            securityType = resolvedSec,
          )
        else -> null
      }
    }

    fun handleWifiUpdate(network: Network, caps: NetworkCapabilities?) {
      clearJob?.cancel()
      clearJob = null

      if (!wifiManager.isWifiEnabled) {
        liveWifiNetworks.clear()
        lastSnapshot = null
        trySend(null)
        return
      }

      if (caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
        return
      }

      liveWifiNetworks[network] = caps
      val next = buildSnapshotFrom(caps, allowFallbackLast = true)
      if (next != null) {
        lastSnapshot = next
        trySend(next)
      }
    }

    val handleOnLost: (Network) -> Unit = { lostNetwork ->
      liveWifiNetworks.remove(lostNetwork)
      clearJob?.cancel()

      if (!wifiManager.isWifiEnabled) {
        liveWifiNetworks.clear()
        lastSnapshot = null
        trySend(null)
      } else {
        val remaining = liveWifiNetworks.entries.firstOrNull()
        if (remaining != null) {
          val next = buildSnapshotFrom(remaining.value, allowFallbackLast = false)
          if (next != null) {
            lastSnapshot = next
            trySend(next)
          } else {
            liveWifiNetworks.clear()
            lastSnapshot = null
            trySend(null)
          }
        } else {
          clearJob =
            scope.launch(Dispatchers.IO) {
              delay(250L)
              val verifiedLive = findLiveWifiNetwork(connectivityManager)
              val verifiedSnap =
                verifiedLive?.let { buildSnapshotFrom(it.second, allowFallbackLast = false) }
              if (verifiedLive != null && verifiedSnap != null && wifiManager.isWifiEnabled) {
                liveWifiNetworks[verifiedLive.first] = verifiedLive.second
                lastSnapshot = verifiedSnap
                trySend(verifiedSnap)
              } else {
                lastSnapshot = null
                trySend(null)
              }
            }
        }
      }
    }

    val request =
      NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()

    val callback =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
          override fun onAvailable(network: Network) {
            handleWifiUpdate(network, connectivityManager.getNetworkCapabilities(network))
          }

          override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            handleWifiUpdate(network, caps)
          }

          override fun onLost(network: Network) {
            handleOnLost(network)
          }
        }
      } else {
        object : ConnectivityManager.NetworkCallback() {
          override fun onAvailable(network: Network) {
            handleWifiUpdate(network, connectivityManager.getNetworkCapabilities(network))
          }

          override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            handleWifiUpdate(network, caps)
          }

          override fun onLost(network: Network) {
            handleOnLost(network)
          }
        }
      }

    connectivityManager.registerNetworkCallback(request, callback)
    awaitClose {
      clearJob?.cancel()
      try {
        connectivityManager.unregisterNetworkCallback(callback)
      } catch (_: Exception) {
      }
    }
  }

  @SuppressLint("MissingPermission")
  fun seedCurrentConnectedSnapshot(
    connectivityManager: ConnectivityManager,
    wifiManager: WifiManager,
  ): ConnectedSnapshot? {
    if (!wifiManager.isWifiEnabled) return null
    val (_, caps) = findLiveWifiNetwork(connectivityManager) ?: return null
    val info = extractWifiInfo(caps, wifiManager) ?: return null
    if (!isWifiInfoConnected(info)) return null
    val ssid = cleanSsid(info.ssid) ?: return null
    return ConnectedSnapshot(
      ssid = ssid,
      bssid = info.bssid.orEmpty(),
      rssi = info.rssi,
      frequencyMhz = info.frequency,
      securityType = mapWifiInfoSecurityType(info),
    )
  }

  fun isWifiInfoConnected(info: WifiInfo?): Boolean {
    if (info == null) return false
    val supplicant = info.supplicantState
    if (
      supplicant != SupplicantState.COMPLETED &&
        supplicant != SupplicantState.ASSOCIATED &&
        supplicant != SupplicantState.FOUR_WAY_HANDSHAKE &&
        supplicant != SupplicantState.GROUP_HANDSHAKE
    ) {
      return false
    }
    @Suppress("DEPRECATION")
    if (info.networkId == -1 && cleanSsid(info.ssid) == null) return false
    return true
  }

  fun findLiveWifiNetwork(
    connectivityManager: ConnectivityManager
  ): Pair<Network, NetworkCapabilities>? {
    val active = connectivityManager.activeNetwork
    if (active != null) {
      val activeCaps = connectivityManager.getNetworkCapabilities(active)
      if (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
        return active to activeCaps
      }
    }
    @Suppress("DEPRECATION")
    val networks = connectivityManager.allNetworks
    for (net in networks) {
      val caps = connectivityManager.getNetworkCapabilities(net) ?: continue
      if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
        return net to caps
      }
    }
    return null
  }

  fun extractWifiInfo(caps: NetworkCapabilities?, wifiManager: WifiManager): WifiInfo? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val transport = caps?.transportInfo as? WifiInfo
      if (transport != null) return transport
    }
    @Suppress("DEPRECATION")
    val legacy = wifiManager.connectionInfo
    return if (isWifiInfoConnected(legacy)) legacy else null
  }

  fun cleanSsid(rawSsid: String?): String? {
    val clean = rawSsid?.removeSurrounding("\"")?.trim() ?: return null
    if (clean.isEmpty() || clean.equals("<unknown ssid>", ignoreCase = true)) return null
    return clean
  }

  fun mapWifiInfoSecurityType(info: WifiInfo?): SecurityType? {
    if (info == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    return when (info.currentSecurityType) {
      WifiInfo.SECURITY_TYPE_OPEN -> SecurityType.OPEN
      WifiInfo.SECURITY_TYPE_OWE -> SecurityType.OWE
      WifiInfo.SECURITY_TYPE_WEP -> SecurityType.WEP
      WifiInfo.SECURITY_TYPE_PSK -> SecurityType.WPA2
      WifiInfo.SECURITY_TYPE_SAE -> SecurityType.WPA3
      WifiInfo.SECURITY_TYPE_EAP -> SecurityType.ENTERPRISE
      WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE,
      WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT -> SecurityType.WPA3_ENTERPRISE
      else -> null
    }
  }
}
