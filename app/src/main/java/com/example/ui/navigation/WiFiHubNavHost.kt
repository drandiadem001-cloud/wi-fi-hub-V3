package com.example.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.flow.SharedFlow
import com.example.domain.model.AppLanguage
import com.example.domain.model.AppScreen
import com.example.domain.model.ConnectState
import com.example.domain.model.HiddenConnectionRoute
import com.example.domain.model.HotspotSecurityType
import com.example.domain.model.RemoteGatePhase
import com.example.domain.model.WiFiNetwork
import com.example.ui.components.iosBlurBackdrop
import com.example.ui.screens.ConnectSheetOverlay
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.NetworkDetailScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.RemoteControlGateScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.theme.IosColors
import com.example.ui.viewmodel.WiFiHubUiState

private val IosEaseOut = CubicBezierEasing(0.28f, 0.11f, 0.22f, 1.0f)

@Composable
fun WiFiHubNavHost(
  uiState: WiFiHubUiState,
  currentScreen: AppScreen,
  pendingPasswordPrompt: SharedFlow<WiFiNetwork>,
  permissionDenied: Boolean,
  permanentlyDenied: Boolean,
  onNavigate: (AppScreen) -> Unit,
  onRequestPermission: () -> Unit,
  onOpenAppSettings: () -> Unit,
  onEnableWifi: () -> Unit,
  onSelectLanguage: (AppLanguage) -> Unit,
  onConnect: (WiFiNetwork, String) -> Unit,
  onConnectSavedOrPrompt: (WiFiNetwork, () -> Unit) -> Unit,
  onCancelConnect: () -> Unit,
  onClearConnectError: () -> Unit,
  onRenameNetwork: (String, String) -> Unit,
  onChangeIdentity: (String) -> Unit,
  onForgetNetwork: (String) -> Unit,
  onToggleAdBlocker: (Boolean) -> Unit,
  onToggleHideWifiIcon: (Boolean) -> Unit,
  onSelectHiddenConnectionRoute: (HiddenConnectionRoute) -> Unit,
  onToggleHotspot: (Boolean, String, HotspotSecurityType, String) -> Unit,
  onSaveHotspotConfig: (String, HotspotSecurityType, String) -> Unit,
  onClearHotspotError: () -> Unit,
  onSubmitAccessKey: (String) -> Unit,
  onRetryControlSync: () -> Unit,
  onOpenUpdateUrl: (String) -> Unit,
  onCloseApp: () -> Unit,
) {
  var selectedSheetSsid by rememberSaveable { mutableStateOf<String?>(null) }
  var cachedSheetNetwork by remember { mutableStateOf<WiFiNetwork?>(null) }

  val rcState = uiState.remoteControlState

  // Never render any app content on EXIT_TASK (off / banned / integrity / action=exit)
  if (rcState.phase == RemoteGatePhase.EXIT_TASK) {
    selectedSheetSsid = null
    cachedSheetNetwork = null
    Box(modifier = Modifier.fillMaxSize().background(IosColors.Background))
    return
  }

  // Neutral splash on launch until initial animation completes and first verified decision arrives
  if (!uiState.splashCompleted || rcState.phase == RemoteGatePhase.CHECKING) {
    SplashScreen()
    return
  }

  // Fail-closed gate: deny > key gate > forced update > content
  if (!rcState.isContentAllowed) {
    selectedSheetSsid = null
    cachedSheetNetwork = null
    RemoteControlGateScreen(
      controlState = rcState,
      onRetrySync = onRetryControlSync,
      onSubmitAccessKey = onSubmitAccessKey,
      onOpenUpdateUrl = onOpenUpdateUrl,
      onCloseApp = onCloseApp,
    )
    return
  }

  val selectedNetworkForSheet =
    selectedSheetSsid?.let { ssid ->
      val live =
        uiState.nearbyNetworks.firstOrNull { it.ssid == ssid }
          ?: uiState.connectedNetwork?.takeIf { it.ssid == ssid }
      if (live != null) {
        cachedSheetNetwork = live
        live
      } else {
        cachedSheetNetwork?.takeIf { it.ssid == ssid }
      }
    }

  val latestCurrentScreen by rememberUpdatedState(currentScreen)
  LaunchedEffect(pendingPasswordPrompt) {
    pendingPasswordPrompt.collect { net ->
      onClearConnectError()
      cachedSheetNetwork = net
      selectedSheetSsid = net.ssid
      if (latestCurrentScreen != AppScreen.Home) {
        onNavigate(AppScreen.Home)
      }
    }
  }

  val failedState = uiState.connectState as? ConnectState.Failed
  LaunchedEffect(failedState) {
    if (failedState != null && selectedSheetSsid == null) {
      val failedNet =
        uiState.nearbyNetworks.firstOrNull { it.ssid == failedState.ssid }
          ?: uiState.connectedNetwork?.takeIf { it.ssid == failedState.ssid }
          ?: cachedSheetNetwork?.takeIf { it.ssid == failedState.ssid }
      if (failedNet != null) {
        cachedSheetNetwork = failedNet
        selectedSheetSsid = failedNet.ssid
        if (latestCurrentScreen != AppScreen.Home) {
          onNavigate(AppScreen.Home)
        }
      }
    }
  }

  var prevConnectState by remember { mutableStateOf<ConnectState>(uiState.connectState) }
  LaunchedEffect(uiState.connectState, uiState.connectedNetwork?.ssid) {
    val wasConnectingSsid = (prevConnectState as? ConnectState.Connecting)?.ssid
    prevConnectState = uiState.connectState
    val connectedSsid = uiState.connectedNetwork?.ssid
    if (
      selectedSheetSsid != null &&
        wasConnectingSsid == selectedSheetSsid &&
        connectedSsid == selectedSheetSsid &&
        uiState.connectState is ConnectState.Idle
    ) {
      selectedSheetSsid = null
      cachedSheetNetwork = null
    }
  }

  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val dirSign = if (isRtl) -1 else 1

  Box(modifier = Modifier.fillMaxSize()) {
    AnimatedContent(
      targetState = currentScreen,
      modifier =
        Modifier.fillMaxSize().iosBlurBackdrop(
          enabled = selectedNetworkForSheet != null,
          radius = 16f,
        ),
      transitionSpec = {
        val isForward =
          when {
            initialState is AppScreen.Onboarding && targetState is AppScreen.Home -> true
            initialState is AppScreen.Home && targetState !is AppScreen.Home -> true
            else -> false
          }

        if (isForward) {
          ContentTransform(
            targetContentEnter =
              slideInHorizontally(
                animationSpec = tween(350, easing = IosEaseOut),
                initialOffsetX = { fullWidth -> dirSign * fullWidth },
              ) + fadeIn(animationSpec = tween(350, easing = IosEaseOut), initialAlpha = 0.92f),
            initialContentExit =
              slideOutHorizontally(
                animationSpec = tween(350, easing = IosEaseOut),
                targetOffsetX = { fullWidth -> -dirSign * (fullWidth * 0.28f).toInt() },
              ) + fadeOut(animationSpec = tween(350, easing = IosEaseOut), targetAlpha = 0.85f),
            targetContentZIndex = 1f,
          )
        } else {
          ContentTransform(
            targetContentEnter =
              slideInHorizontally(
                animationSpec = tween(350, easing = IosEaseOut),
                initialOffsetX = { fullWidth -> -dirSign * (fullWidth * 0.28f).toInt() },
              ) + fadeIn(animationSpec = tween(350, easing = IosEaseOut), initialAlpha = 0.85f),
            initialContentExit =
              slideOutHorizontally(
                animationSpec = tween(350, easing = IosEaseOut),
                targetOffsetX = { fullWidth -> dirSign * fullWidth },
              ) + fadeOut(animationSpec = tween(350, easing = IosEaseOut), targetAlpha = 0.92f),
            targetContentZIndex = 0f,
          )
        }
      },
      label = "iosScreenTransition",
    ) { screen ->
      when (screen) {
        AppScreen.Onboarding -> {
          OnboardingScreen(
            permissionDenied = permissionDenied,
            permanentlyDenied = permanentlyDenied,
            onRequestPermission = onRequestPermission,
            onOpenAppSettings = onOpenAppSettings,
          )
        }
        AppScreen.Home -> {
          HomeScreen(
            uiState = uiState,
            onSelectLanguage = onSelectLanguage,
            onOpenSettings = { onNavigate(AppScreen.Settings) },
            onEnableWifi = onEnableWifi,
            onRequestScanPermission = onRequestPermission,
            onConnectedNetworkClick = { net -> onNavigate(AppScreen.NetworkDetail(net.ssid)) },
            onNearbyNetworkClick = { net ->
              if (!net.isSecured) {
                onConnect(net, "")
              } else if (net.isSaved) {
                onClearConnectError()
                cachedSheetNetwork = net
                onConnectSavedOrPrompt(net) {
                  selectedSheetSsid = net.ssid
                }
              } else {
                onClearConnectError()
                cachedSheetNetwork = net
                selectedSheetSsid = net.ssid
              }
            },
          )
        }
        is AppScreen.NetworkDetail -> {
          val matching =
            uiState.connectedNetwork?.takeIf { it.ssid == screen.ssid }
              ?: uiState.nearbyNetworks.firstOrNull { it.ssid == screen.ssid }
          NetworkDetailScreen(
            network = matching,
            fallbackSsid = screen.ssid,
            identityChangedSuccess = uiState.identityChangedSuccess,
            onBack = { onNavigate(AppScreen.Home) },
            onRename = onRenameNetwork,
            onChangeIdentity = onChangeIdentity,
            onForget = { ssid ->
              onForgetNetwork(ssid)
              onNavigate(AppScreen.Home)
            },
          )
        }
        AppScreen.Settings -> {
          SettingsScreen(
            adBlockerEnabled = uiState.adBlockerEnabled,
            hideWifiStatusIcon = uiState.hideWifiStatusIcon,
            hiddenConnectionRoute = uiState.hiddenConnectionRoute,
            dnsSignalStatus = uiState.dnsSignalStatus,
            vpnTunnelActive = uiState.vpnTunnelActive,
            language = uiState.language,
            hotspotState = uiState.hotspotState,
            onBack = { onNavigate(AppScreen.Home) },
            onToggleAdBlocker = onToggleAdBlocker,
            onToggleHideWifiIcon = onToggleHideWifiIcon,
            onSelectHiddenConnectionRoute = onSelectHiddenConnectionRoute,
            onSelectLanguage = onSelectLanguage,
            onToggleHotspot = onToggleHotspot,
            onSaveHotspotConfig = onSaveHotspotConfig,
            onClearHotspotError = onClearHotspotError,
          )
        }
      }
    }

    ConnectSheetOverlay(
      network = selectedNetworkForSheet,
      connectState = uiState.connectState,
      onConnect = onConnect,
      onDismiss = {
        onCancelConnect()
        onClearConnectError()
        selectedSheetSsid = null
        cachedSheetNetwork = null
      },
      onPasswordEdited = onClearConnectError,
    )
  }
}
