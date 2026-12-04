package com.example.domain.model

enum class HotspotSecurityType {
  OPEN,
  PASSWORD,
  ;

  companion object {
    fun fromName(name: String?): HotspotSecurityType =
      entries.firstOrNull { it.name == name } ?: PASSWORD
  }
}

enum class HotspotErrorType {
  PERMISSION_REQUIRED,
  PASSWORD_TOO_SHORT,
  SSID_REQUIRED,
  INCOMPATIBLE_MODE,
  TETHERING_DISALLOWED,
  OPEN_REQUIRES_PASSWORD,
  FAILED,
}

data class HotspotState(
  val isActive: Boolean = false,
  val isStarting: Boolean = false,
  val ssid: String = "Wi-Fi Hub",
  val securityType: HotspotSecurityType = HotspotSecurityType.PASSWORD,
  val password: String = "WiFiHub123",
  val activeSsid: String? = null,
  val activeSecurityType: HotspotSecurityType = HotspotSecurityType.PASSWORD,
  val activePassword: String? = null,
  val errorType: HotspotErrorType? = null,
  val configSavedNotice: Boolean = false,
)
