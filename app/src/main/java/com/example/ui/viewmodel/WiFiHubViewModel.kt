package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.example.WiFiHubApplication
import com.example.domain.model.AppLanguage
import com.example.domain.model.AppScreen
import com.example.domain.model.ConnectState
import com.example.domain.model.DnsSignalStatus
import com.example.domain.model.HiddenConnectionRoute
import com.example.domain.model.HotspotSecurityType
import com.example.domain.model.HotspotState
import com.example.domain.model.RemoteControlState
import com.example.domain.model.WiFiNetwork
import com.example.service.NetworkBalancerService
import com.example.util.PermissionHelper
import com.example.vpn.HubVpnService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class WiFiHubUiState(
  val startupReady: Boolean = false,
  val splashCompleted: Boolean = false,
  val startDestination: AppScreen = AppScreen.Home,
  val onboardingCompleted: Boolean = false,
  val hasScanPermission: Boolean = false,
  val isWifiEnabled: Boolean = true,
  val connectedNetwork: WiFiNetwork? = null,
  val nearbyNetworks: List<WiFiNetwork> = emptyList(),
  val connectState: ConnectState = ConnectState.Idle,
  val adBlockerEnabled: Boolean = false,
  val hideWifiStatusIcon: Boolean = false,
  val hiddenConnectionRoute: HiddenConnectionRoute = HiddenConnectionRoute.NONE,
  val dnsSignalStatus: DnsSignalStatus = DnsSignalStatus(),
  val vpnTunnelActive: Boolean = false,
  val language: AppLanguage = AppLanguage.ENGLISH,
  val identityChangedSuccess: Boolean = false,
  val hotspotState: HotspotState = HotspotState(),
  val remoteControlState: RemoteControlState = RemoteControlState(),
)

class WiFiHubViewModel(
  application: Application,
  private val savedStateHandle: SavedStateHandle,
) : AndroidViewModel(application) {

  private val container = (application as WiFiHubApplication).container
  private val wiFiRepository = container.wiFiRepository
  private val settingsDataStore = container.settingsDataStore
  private val connectionManager = container.connectionManager
  private val hotspotManager = container.hotspotManager
  private val remoteControlManager = container.remoteControlManager

  private val _identityChangedSuccess = MutableStateFlow(false)
  private val _startupReady = MutableStateFlow(false)
  val startupReady: StateFlow<Boolean> = _startupReady.asStateFlow()

  private val _splashCompleted =
    MutableStateFlow(savedStateHandle.get<Boolean>(KEY_SPLASH_COMPLETED) == true)

  private val _startDestination =
    MutableStateFlow(restoreScreen(savedStateHandle.get<String>(KEY_START_ROUTE), null))
  private val _currentScreen =
    MutableStateFlow(
      restoreScreen(
        savedStateHandle.get<String>(KEY_CURRENT_ROUTE),
        savedStateHandle.get<String>(KEY_DETAIL_SSID),
      )
    )
  val currentScreen: StateFlow<AppScreen> = _currentScreen.asStateFlow()
  val pendingPasswordPrompt = connectionManager.pendingPasswordPrompt

  val uiState: StateFlow<WiFiHubUiState> =
    combine(
        _startupReady,
        _splashCompleted,
        _startDestination,
        settingsDataStore.onboardingCompleted,
        wiFiRepository.hasScanPermission,
        wiFiRepository.isWifiEnabled,
        wiFiRepository.connectedNetwork,
        wiFiRepository.nearbyNetworks,
        wiFiRepository.connectState,
        settingsDataStore.adBlockerEnabled,
        settingsDataStore.hideWifiStatusIcon,
        settingsDataStore.hiddenConnectionRoute,
        NetworkBalancerService.dnsSignalStatus,
        HubVpnService.tunnelActive,
        settingsDataStore.language,
        _identityChangedSuccess,
        hotspotManager.state,
        remoteControlManager.state,
      ) { values ->
        @Suppress("UNCHECKED_CAST")
        WiFiHubUiState(
          startupReady = values[0] as Boolean,
          splashCompleted = values[1] as Boolean,
          startDestination = values[2] as AppScreen,
          onboardingCompleted = values[3] as Boolean,
          hasScanPermission = values[4] as Boolean,
          isWifiEnabled = values[5] as Boolean,
          connectedNetwork = values[6] as WiFiNetwork?,
          nearbyNetworks = values[7] as List<WiFiNetwork>,
          connectState = values[8] as ConnectState,
          adBlockerEnabled = values[9] as Boolean,
          hideWifiStatusIcon = values[10] as Boolean,
          hiddenConnectionRoute = values[11] as HiddenConnectionRoute,
          dnsSignalStatus = values[12] as DnsSignalStatus,
          vpnTunnelActive = values[13] as Boolean,
          language = values[14] as AppLanguage,
          identityChangedSuccess = values[15] as Boolean,
          hotspotState = values[16] as HotspotState,
          remoteControlState = values[17] as RemoteControlState,
        )
      }
      .distinctUntilChanged()
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = WiFiHubUiState(),
      )

  init {
    viewModelScope.launch {
      val existingStartRoute = savedStateHandle.get<String>(KEY_START_ROUTE)
      val permissionGranted = PermissionHelper.hasScanPermissions(application)
      val onboardingDone = settingsDataStore.onboardingCompleted.first()

      if (existingStartRoute == null) {
        val chosenStart =
          if (permissionGranted || onboardingDone) {
            if (permissionGranted && !onboardingDone) {
              settingsDataStore.setOnboardingCompleted(true)
            }
            AppScreen.Home
          } else {
            AppScreen.Onboarding
          }
        val routeKey = routeKeyFor(chosenStart)
        savedStateHandle[KEY_START_ROUTE] = routeKey
        _startDestination.value = chosenStart
        if (savedStateHandle.get<String>(KEY_CURRENT_ROUTE) == null) {
          savedStateHandle[KEY_CURRENT_ROUTE] = routeKey
          _currentScreen.value = chosenStart
        }
      } else {
        val restoredStart = restoreScreen(existingStartRoute, null)
        _startDestination.value = restoredStart
        val curRoute = savedStateHandle.get<String>(KEY_CURRENT_ROUTE)
        if (curRoute == null) {
          savedStateHandle[KEY_CURRENT_ROUTE] = existingStartRoute
          _currentScreen.value = restoredStart
        } else {
          _currentScreen.value =
            restoreScreen(curRoute, savedStateHandle.get<String>(KEY_DETAIL_SSID))
        }
      }

      remoteControlManager.start()
      savedStateHandle[KEY_SPLASH_COMPLETED] = true
      _splashCompleted.value = true
      // Release system splash window so neutral Compose SplashScreen renders while verifying
      _startupReady.value = true
    }
  }

  fun recordUserInteraction() {
    remoteControlManager.recordUserInteraction()
  }

  fun navigateTo(screen: AppScreen) {
    if (!remoteControlManager.state.value.isContentAllowed) return
    val routeKey = routeKeyFor(screen)
    savedStateHandle[KEY_CURRENT_ROUTE] = routeKey
    if (screen is AppScreen.NetworkDetail) {
      savedStateHandle[KEY_DETAIL_SSID] = screen.ssid
    }
    _currentScreen.value = screen
  }

  fun onPermissionUpdated() {
    wiFiRepository.refreshPermissionState()
  }

  fun onResumeCheck() {
    remoteControlManager.onForegroundResume()
    if (remoteControlManager.state.value.isContentAllowed) {
      wiFiRepository.refreshPermissionState()
      wiFiRepository.triggerScan()
    }
  }

  fun onPauseCheck() {
    remoteControlManager.onBackgroundPause()
  }

  fun completeOnboarding() {
    viewModelScope.launch {
      settingsDataStore.setOnboardingCompleted(true)
      wiFiRepository.refreshPermissionState()
      savedStateHandle[KEY_START_ROUTE] = ROUTE_HOME
      _startDestination.value = AppScreen.Home
      navigateTo(AppScreen.Home)
    }
  }

  fun setLanguage(language: AppLanguage) {
    viewModelScope.launch { settingsDataStore.setLanguage(language) }
  }

  fun connectToNetwork(network: WiFiNetwork, password: String) {
    if (!remoteControlManager.state.value.isContentAllowed) return
    wiFiRepository.connectToNetwork(network, password)
  }

  fun connectWithSavedOrPrompt(network: WiFiNetwork, onPromptPassword: () -> Unit) {
    if (!remoteControlManager.state.value.isContentAllowed) return
    viewModelScope.launch {
      val startedWithSaved = wiFiRepository.connectWithSavedIfAvailable(network)
      if (!startedWithSaved) {
        onPromptPassword()
      }
    }
  }

  fun cancelConnection() {
    wiFiRepository.cancelConnectionAttempt()
  }

  fun clearConnectError() {
    wiFiRepository.clearConnectError()
  }

  fun renameNetwork(ssid: String, newName: String) {
    if (!remoteControlManager.state.value.isContentAllowed) return
    viewModelScope.launch { wiFiRepository.renameNetwork(ssid, newName) }
  }

  fun changeIdentity(ssid: String) {
    if (!remoteControlManager.state.value.isContentAllowed) return
    viewModelScope.launch {
      wiFiRepository.changeIdentity(ssid)
      _identityChangedSuccess.value = true
      delay(1_800L)
      _identityChangedSuccess.value = false
    }
  }

  fun forgetNetwork(ssid: String, onComplete: () -> Unit) {
    if (!remoteControlManager.state.value.isContentAllowed) return
    viewModelScope.launch {
      wiFiRepository.forgetNetwork(ssid)
      onComplete()
    }
  }

  fun setAdBlockerEnabled(enabled: Boolean) {
    if (enabled && !remoteControlManager.state.value.isContentAllowed) return
    viewModelScope.launch {
      settingsDataStore.setAdBlockerEnabled(enabled)
      val appContext = getApplication<Application>()
      val hiddenVpnActive =
        settingsDataStore.hideWifiStatusIcon.first() &&
          settingsDataStore.hiddenConnectionRoute.first() == HiddenConnectionRoute.VPN
      if (enabled) {
        HubVpnService.start(appContext, connectionManager.activeNetwork.value)
      } else if (!hiddenVpnActive) {
        HubVpnService.stop(appContext)
      }
    }
  }

  fun setHideWifiStatusIcon(hidden: Boolean) {
    if (hidden && !remoteControlManager.state.value.isContentAllowed) return
    viewModelScope.launch {
      settingsDataStore.setHideWifiStatusIcon(hidden)
      if (!hidden) {
        settingsDataStore.setHiddenConnectionRoute(HiddenConnectionRoute.NONE)
        if (!settingsDataStore.adBlockerEnabled.first()) {
          HubVpnService.stop(getApplication<Application>())
        }
      }
      connectionManager.onHideWifiIconModeChanged(hidden)
    }
  }

  fun setHiddenConnectionRoute(route: HiddenConnectionRoute) {
    if (route != HiddenConnectionRoute.NONE && !remoteControlManager.state.value.isContentAllowed) {
      return
    }
    viewModelScope.launch {
      settingsDataStore.setHiddenConnectionRoute(route)
      connectionManager.onHiddenConnectionRouteChanged(route)
    }
  }

  fun toggleHotspotWithConfig(
    enable: Boolean,
    ssid: String,
    securityType: HotspotSecurityType,
    password: String,
  ) {
    if (enable && !remoteControlManager.state.value.isContentAllowed) return
    hotspotManager.toggleHotspotWithConfig(enable, ssid, securityType, password)
  }

  fun saveHotspotConfig(ssid: String, securityType: HotspotSecurityType, password: String) {
    if (!remoteControlManager.state.value.isContentAllowed) return
    hotspotManager.saveAndApplyConfig(ssid, securityType, password)
  }

  fun clearHotspotError() {
    hotspotManager.clearError()
  }

  fun submitAccessKey(key: String) {
    remoteControlManager.submitAccessKey(key)
  }

  fun retryControlSync() {
    remoteControlManager.retryNow()
  }

  fun onVpnConsentGranted(enableAdBlocker: Boolean, enableHiddenVpn: Boolean) {
    if (!remoteControlManager.state.value.isContentAllowed) return
    viewModelScope.launch {
      val appContext = getApplication<Application>()
      if (enableAdBlocker) {
        settingsDataStore.setAdBlockerEnabled(true)
        HubVpnService.start(appContext, connectionManager.activeNetwork.value)
      }
      if (enableHiddenVpn) {
        settingsDataStore.setHiddenConnectionRoute(HiddenConnectionRoute.VPN)
        connectionManager.onHiddenConnectionRouteChanged(HiddenConnectionRoute.VPN)
      }
    }
  }

  fun onVpnConsentDeclined(fromAdBlockerToggle: Boolean, fromHiddenVpnToggle: Boolean) {
    viewModelScope.launch {
      if (fromAdBlockerToggle) {
        settingsDataStore.setAdBlockerEnabled(false)
      }
      if (fromHiddenVpnToggle && settingsDataStore.hiddenConnectionRoute.first() == HiddenConnectionRoute.VPN) {
        settingsDataStore.setHiddenConnectionRoute(HiddenConnectionRoute.NONE)
      }
    }
  }

  private fun routeKeyFor(screen: AppScreen): String =
    when (screen) {
      AppScreen.Onboarding -> ROUTE_ONBOARDING
      AppScreen.Home -> ROUTE_HOME
      AppScreen.Settings -> ROUTE_SETTINGS
      is AppScreen.NetworkDetail -> ROUTE_DETAIL
    }

  private fun restoreScreen(routeKey: String?, detailSsid: String?): AppScreen =
    when (routeKey) {
      ROUTE_ONBOARDING -> AppScreen.Onboarding
      ROUTE_SETTINGS -> AppScreen.Settings
      ROUTE_DETAIL -> AppScreen.NetworkDetail(detailSsid.orEmpty())
      else -> AppScreen.Home
    }

  companion object {
    private const val KEY_START_ROUTE = "start_route"
    private const val KEY_CURRENT_ROUTE = "current_route"
    private const val KEY_DETAIL_SSID = "detail_ssid"
    private const val KEY_SPLASH_COMPLETED = "splash_completed"

    private const val ROUTE_ONBOARDING = "onboarding"
    private const val ROUTE_HOME = "home"
    private const val ROUTE_SETTINGS = "settings"
    private const val ROUTE_DETAIL = "detail"
  }
}
