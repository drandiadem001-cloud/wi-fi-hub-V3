package com.example

import android.app.Application
import android.content.Context
import com.example.data.control.RemoteControlManager
import com.example.data.local.KeystoreCryptoHelper
import com.example.data.local.WiFiHubDatabase
import com.example.data.preferences.SettingsDataStore
import com.example.data.repository.WiFiRepository
import com.example.data.wifi.ConnectionManager
import com.example.data.wifi.HotspotManager
import com.example.service.NetworkBalancerService
import com.example.vpn.BlocklistRepository
import com.example.vpn.HubVpnService

class AppContainer(context: Context) {
  private val appContext = context.applicationContext
  private val database = WiFiHubDatabase.getInstance(appContext)
  val settingsDataStore = SettingsDataStore(appContext)
  val blocklistRepository = BlocklistRepository(appContext)
  val connectionManager =
    ConnectionManager(
      appContext = appContext,
      savedNetworkDao = database.savedNetworkDao(),
      settingsDataStore = settingsDataStore,
    )
  val hotspotManager =
    HotspotManager(
      appContext = appContext,
      settingsDataStore = settingsDataStore,
    )
  val wiFiRepository =
    WiFiRepository(
      context = appContext,
      savedNetworkDao = database.savedNetworkDao(),
      connectionManager = connectionManager,
    )
  val remoteControlManager =
    RemoteControlManager(
      appContext = appContext,
      settingsDataStore = settingsDataStore,
      onAllowSensitiveWork = { wiFiRepository.startMonitoring() },
      onStopSensitiveWork = {
        wiFiRepository.stopMonitoring()
        HubVpnService.stop(appContext)
        NetworkBalancerService.stop(appContext)
        hotspotManager.toggleHotspot(false)
        settingsDataStore.setAdBlockerEnabled(false)
        settingsDataStore.setHiddenConnectionRoute(com.example.domain.model.HiddenConnectionRoute.NONE)
      },
    )
}

class WiFiHubApplication : Application() {
  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    KeystoreCryptoHelper.init(this)
    container = AppContainer(this)
    container.remoteControlManager.start()
  }
}
