package com.example.domain.model

enum class SecurityType {
  OPEN,
  OWE,
  WEP,
  WPA,
  WPA2,
  WPA_WPA2,
  WPA2_WPA3,
  WPA3,
  ENTERPRISE,
  WPA3_ENTERPRISE,
  UNKNOWN,
}

enum class WiFiBand(val rank: Int, val label: String) {
  BAND_2_4_GHZ(1, "2.4 GHz"),
  BAND_5_GHZ(2, "5 GHz"),
  BAND_6_GHZ(3, "6 GHz"),
  ;

  companion object {
    fun fromFrequencyMhz(freq: Int): WiFiBand =
      when {
        freq >= 5925 -> BAND_6_GHZ
        freq >= 4900 -> BAND_5_GHZ
        else -> BAND_2_4_GHZ
      }
  }
}

data class AccessPointCandidate(
  val bssid: String,
  val rssi: Int,
  val frequencyMhz: Int,
  val band: WiFiBand,
)

data class WiFiNetwork(
  val ssid: String,
  val bssid: String,
  val customName: String?,
  val rssi: Int,
  val signalLevel: Int, // 0..3 active arcs
  val frequencyMhz: Int,
  val band: WiFiBand,
  val security: SecurityType,
  val isConnected: Boolean,
  val isSaved: Boolean,
  val isHidden: Boolean = false,
  val candidates: List<AccessPointCandidate> = emptyList(),
) {
  val displayName: String
    get() = customName?.takeIf { it.isNotBlank() } ?: ssid

  val isSecured: Boolean
    get() = security != SecurityType.OPEN && security != SecurityType.OWE
}

enum class ConnectErrorType {
  PASSWORD_REQUIRED,
  FAILED,
}

sealed interface ConnectState {
  data object Idle : ConnectState

  data class Connecting(val ssid: String) : ConnectState

  data class Failed(val ssid: String, val errorType: ConnectErrorType) : ConnectState
}

enum class AppLanguage(val code: String) {
  ENGLISH("en"),
  ARABIC("ar"),
  ;

  companion object {
    fun fromCode(code: String?): AppLanguage =
      entries.firstOrNull { it.code == code } ?: ENGLISH
  }
}

sealed interface AppScreen {
  data object Onboarding : AppScreen

  data object Home : AppScreen

  data class NetworkDetail(val ssid: String) : AppScreen

  data object Settings : AppScreen
}

enum class HiddenConnectionRoute {
  NONE,
  VPN,
  DNS,
  ;

  companion object {
    fun fromName(raw: String?): HiddenConnectionRoute =
      entries.firstOrNull { it.name == raw } ?: NONE
  }
}
