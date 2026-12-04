package com.example.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.local.KeystoreCryptoHelper
import com.example.domain.model.AppLanguage
import com.example.domain.model.HiddenConnectionRoute
import com.example.domain.model.HotspotSecurityType
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "wifi_hub_settings")

class SettingsDataStore(private val context: Context) {

  private object Keys {
    val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
    val AD_BLOCKER_ENABLED = booleanPreferencesKey("ad_blocker_enabled")
    val HIDE_WIFI_STATUS_ICON = booleanPreferencesKey("hide_wifi_status_icon")
    val HIDDEN_CONNECTION_ROUTE = stringPreferencesKey("hidden_connection_route")
    val VPN_CONSENT_REQUESTED = booleanPreferencesKey("vpn_consent_requested")
    val LANGUAGE_CODE = stringPreferencesKey("language_code")
    val FASTEST_DNS = stringPreferencesKey("fastest_dns")
    val DEVICE_IDENTITY_TOKEN = stringPreferencesKey("device_identity_token")
    val TUNNEL_VIRTUAL_OCTET = intPreferencesKey("tunnel_virtual_octet")
    val HOTSPOT_SSID = stringPreferencesKey("hotspot_ssid")
    val HOTSPOT_SECURITY_TYPE = stringPreferencesKey("hotspot_security_type")
    val HOTSPOT_ENCRYPTED_PASSWORD = stringPreferencesKey("hotspot_encrypted_password")

    // Remote Control Protocol 2 (stable random device_id + Keystore-encrypted access_key only; never cache allowed)
    val REMOTE_DEVICE_ID = stringPreferencesKey("rc_device_id")
    val REMOTE_ENCRYPTED_ACCESS_KEY = stringPreferencesKey("rc_encrypted_access_key")
  }

  private val defaultLanguageCode: String
    get() =
      if (Locale.getDefault().language == "ar") AppLanguage.ARABIC.code else AppLanguage.ENGLISH.code

  val onboardingCompleted: Flow<Boolean> =
    context.settingsDataStore.data.map { prefs -> prefs[Keys.ONBOARDING_COMPLETED] ?: false }

  val adBlockerEnabled: Flow<Boolean> =
    context.settingsDataStore.data.map { prefs -> prefs[Keys.AD_BLOCKER_ENABLED] ?: false }

  val hideWifiStatusIcon: Flow<Boolean> =
    context.settingsDataStore.data.map { prefs -> prefs[Keys.HIDE_WIFI_STATUS_ICON] ?: false }

  val hiddenConnectionRoute: Flow<HiddenConnectionRoute> =
    context.settingsDataStore.data.map { prefs ->
      HiddenConnectionRoute.fromName(prefs[Keys.HIDDEN_CONNECTION_ROUTE])
    }

  val vpnConsentRequested: Flow<Boolean> =
    context.settingsDataStore.data.map { prefs -> prefs[Keys.VPN_CONSENT_REQUESTED] ?: false }

  val language: Flow<AppLanguage> =
    context.settingsDataStore.data.map { prefs ->
      AppLanguage.fromCode(prefs[Keys.LANGUAGE_CODE] ?: defaultLanguageCode)
    }

  val fastestDns: Flow<String> =
    context.settingsDataStore.data.map { prefs -> prefs[Keys.FASTEST_DNS] ?: "1.1.1.1" }

  val tunnelVirtualOctet: Flow<Int> =
    context.settingsDataStore.data.map { prefs -> prefs[Keys.TUNNEL_VIRTUAL_OCTET] ?: 10 }

  val hotspotSsid: Flow<String> =
    context.settingsDataStore.data.map { prefs ->
      prefs[Keys.HOTSPOT_SSID]?.takeIf { it.isNotBlank() } ?: DEFAULT_HOTSPOT_SSID
    }

  val hotspotSecurityType: Flow<HotspotSecurityType> =
    context.settingsDataStore.data.map { prefs ->
      HotspotSecurityType.fromName(prefs[Keys.HOTSPOT_SECURITY_TYPE])
    }

  val hotspotPassword: Flow<String> =
    context.settingsDataStore.data.map { prefs ->
      val enc = prefs[Keys.HOTSPOT_ENCRYPTED_PASSWORD]
      if (enc.isNullOrBlank()) {
        DEFAULT_HOTSPOT_PASSWORD
      } else {
        KeystoreCryptoHelper.decrypt(enc) ?: DEFAULT_HOTSPOT_PASSWORD
      }
    }

  suspend fun setOnboardingCompleted(completed: Boolean) {
    context.settingsDataStore.edit { it[Keys.ONBOARDING_COMPLETED] = completed }
  }

  suspend fun setAdBlockerEnabled(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.AD_BLOCKER_ENABLED] = enabled }
  }

  suspend fun setHideWifiStatusIcon(hidden: Boolean) {
    context.settingsDataStore.edit { it[Keys.HIDE_WIFI_STATUS_ICON] = hidden }
  }

  suspend fun setHiddenConnectionRoute(route: HiddenConnectionRoute) {
    context.settingsDataStore.edit { it[Keys.HIDDEN_CONNECTION_ROUTE] = route.name }
  }

  suspend fun setVpnConsentRequested(requested: Boolean) {
    context.settingsDataStore.edit { it[Keys.VPN_CONSENT_REQUESTED] = requested }
  }

  suspend fun setLanguage(language: AppLanguage) {
    context.settingsDataStore.edit { it[Keys.LANGUAGE_CODE] = language.code }
  }

  suspend fun setFastestDns(dns: String) {
    context.settingsDataStore.edit { it[Keys.FASTEST_DNS] = dns }
  }

  suspend fun saveHotspotConfig(
    ssid: String,
    securityType: HotspotSecurityType,
    password: String,
  ) {
    val cleanSsid = ssid.trim().ifEmpty { DEFAULT_HOTSPOT_SSID }
    val encrypted =
      if (password.isNotEmpty()) KeystoreCryptoHelper.encrypt(password).orEmpty() else ""
    context.settingsDataStore.edit { prefs ->
      prefs[Keys.HOTSPOT_SSID] = cleanSsid
      prefs[Keys.HOTSPOT_SECURITY_TYPE] = securityType.name
      prefs[Keys.HOTSPOT_ENCRYPTED_PASSWORD] = encrypted
    }
  }

  suspend fun getOrCreateRemoteDeviceId(): String {
    val existing = context.settingsDataStore.data.first()[Keys.REMOTE_DEVICE_ID]?.trim()
    if (!existing.isNullOrBlank()) return existing

    val created = UUID.randomUUID().toString()
    context.settingsDataStore.edit { prefs ->
      prefs[Keys.REMOTE_DEVICE_ID] = created
    }
    return created
  }

  suspend fun getRemoteAccessKey(): String? {
    val encrypted = context.settingsDataStore.data.first()[Keys.REMOTE_ENCRYPTED_ACCESS_KEY]
    if (encrypted.isNullOrBlank()) return null
    return KeystoreCryptoHelper.decrypt(encrypted)?.takeIf { it.isNotBlank() }
  }

  suspend fun saveRemoteAccessKey(key: String?) {
    val clean = key?.trim().orEmpty()
    context.settingsDataStore.edit { prefs ->
      if (clean.isEmpty()) {
        prefs.remove(Keys.REMOTE_ENCRYPTED_ACCESS_KEY)
      } else {
        val encrypted = KeystoreCryptoHelper.encrypt(clean).orEmpty()
        if (encrypted.isNotEmpty()) {
          prefs[Keys.REMOTE_ENCRYPTED_ACCESS_KEY] = encrypted
        }
      }
    }
  }

  suspend fun rotateIdentity(): Pair<String, Int> {
    val newToken = "wh-${UUID.randomUUID().toString().take(8)}"
    val currentOctet = tunnelVirtualOctet.first()
    val nextOctet = ((currentOctet + (7..43).random()) % 220) + 15
    context.settingsDataStore.edit { prefs ->
      prefs[Keys.DEVICE_IDENTITY_TOKEN] = newToken
      prefs[Keys.TUNNEL_VIRTUAL_OCTET] = nextOctet
    }
    return newToken to nextOctet
  }

  companion object {
    const val DEFAULT_HOTSPOT_SSID = "Wi-Fi Hub"
    const val DEFAULT_HOTSPOT_PASSWORD = "WiFiHub123"
  }
}
