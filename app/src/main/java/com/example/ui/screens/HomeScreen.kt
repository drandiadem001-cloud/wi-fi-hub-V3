package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.AppLanguage
import com.example.domain.model.ConnectState
import com.example.domain.model.HiddenConnectionRoute
import com.example.domain.model.SecurityType
import com.example.domain.model.WiFiNetwork
import com.example.ui.components.FrostedTopBarContainer
import com.example.ui.components.IosChevronIcon
import com.example.ui.components.IosDivider
import com.example.ui.components.IosGroupedCard
import com.example.ui.components.IosPrimaryButton
import com.example.ui.components.IosSegmentedLanguageControl
import com.example.ui.components.IosSettingsGearIcon
import com.example.ui.components.IosWifiSignalIcon
import com.example.ui.theme.IosColors
import com.example.ui.viewmodel.WiFiHubUiState
import com.example.util.HapticHelper

@Composable
fun HomeScreen(
  uiState: WiFiHubUiState,
  onSelectLanguage: (AppLanguage) -> Unit,
  onOpenSettings: () -> Unit,
  onEnableWifi: () -> Unit,
  onRequestScanPermission: () -> Unit,
  onConnectedNetworkClick: (WiFiNetwork) -> Unit,
  onNearbyNetworkClick: (WiFiNetwork) -> Unit,
) {
  val listState = rememberLazyListState()
  val view = LocalView.current

  val isCollapsed by remember {
    derivedStateOf {
      listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 70
    }
  }

  val largeTitleAlpha by remember {
    derivedStateOf {
      if (listState.firstVisibleItemIndex > 0) 0f
      else (1f - (listState.firstVisibleItemScrollOffset / 80f)).coerceIn(0f, 1f)
    }
  }

  Box(modifier = Modifier.fillMaxSize().background(IosColors.Background)) {
    LazyColumn(
      state = listState,
      modifier = Modifier.fillMaxSize().navigationBarsPadding(),
      contentPadding = PaddingValues(top = 96.dp, bottom = 32.dp, start = 16.dp, end = 16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      // Large Collapsing Title + Live DNS / VPN Signal Pill
      item(key = "large_title") {
        val isNormalFontScale = LocalDensity.current.fontScale <= 1.05f
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .widthIn(max = 600.dp)
              .then(
                if (isNormalFontScale) Modifier.height(64.dp)
                else Modifier.defaultMinSize(minHeight = 64.dp)
              )
              .padding(top = 6.dp, bottom = 12.dp)
              .graphicsLayer { alpha = largeTitleAlpha },
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = stringResource(R.string.home_title),
            style = MaterialTheme.typography.displayLarge,
            color = IosColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          ActiveSignalStatusPill(uiState = uiState)
        }
      }

      // Wi-Fi Off Prompt
      if (!uiState.isWifiEnabled) {
        item(key = "wifi_off_card") {
          IosGroupedCard(modifier = Modifier.padding(bottom = 16.dp)) {
            Column(
              modifier = Modifier.padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Text(
                text = stringResource(R.string.wifi_off_title),
                style = MaterialTheme.typography.headlineSmall,
                color = IosColors.TextPrimary,
              )
              IosPrimaryButton(
                text = stringResource(R.string.wifi_off_action),
                onClick = onEnableWifi,
                testTag = "enable_wifi_button",
              )
            }
          }
        }
      } else if (!uiState.hasScanPermission) {
        item(key = "permission_card") {
          IosGroupedCard(modifier = Modifier.padding(bottom = 16.dp)) {
            Column(
              modifier = Modifier.padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Text(
                text = stringResource(R.string.permission_needed_title),
                style = MaterialTheme.typography.headlineSmall,
                color = IosColors.TextPrimary,
              )
              IosPrimaryButton(
                text = stringResource(R.string.permission_needed_action),
                onClick = onRequestScanPermission,
                testTag = "grant_scan_permission_button",
              )
            }
          }
        }
      } else {
        // Connected Network Blue Highlighted Card
        val connected = uiState.connectedNetwork
        if (connected != null) {
          item(key = "connected_${connected.ssid}") {
            ConnectedNetworkCard(
              network = connected,
              onClick = {
                HapticHelper.lightTap(view)
                onConnectedNetworkClick(connected)
              },
              modifier = Modifier.padding(bottom = 18.dp).animateItem(),
            )
          }
        }

        // Nearby Networks Sorted List (smoothly reordering)
        if (uiState.nearbyNetworks.isEmpty()) {
          item(key = "empty_networks") {
            IosGroupedCard {
              Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = stringResource(R.string.no_networks_found),
                  style = MaterialTheme.typography.bodyLarge,
                  color = IosColors.TextSecondary,
                  textAlign = TextAlign.Center,
                )
              }
            }
          }
        } else {
          val totalNearby = uiState.nearbyNetworks.size
          itemsIndexed(
            items = uiState.nearbyNetworks,
            key = { _, item -> item.ssid },
          ) { index, network ->
            val isFirst = index == 0
            val isLast = index == totalNearby - 1
            val isConnecting =
              uiState.connectState is ConnectState.Connecting &&
                uiState.connectState.ssid == network.ssid

            NearbyNetworkRow(
              network = network,
              isFirst = isFirst,
              isLast = isLast,
              isConnecting = isConnecting,
              onClick = {
                HapticHelper.lightTap(view)
                onNearbyNetworkClick(network)
              },
              modifier = Modifier.animateItem(),
            )
          }
        }
      }
    }

    // Blurred Top Bar
    FrostedTopBarContainer(
      showBottomDivider = isCollapsed,
      modifier = Modifier.align(Alignment.TopCenter),
    ) {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .statusBarsPadding()
            .height(52.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IosSegmentedLanguageControl(
          selectedLanguage = uiState.language,
          onSelectLanguage = onSelectLanguage,
        )

        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
          androidx.compose.animation.AnimatedVisibility(
            visible = isCollapsed,
            enter = fadeIn(),
            exit = fadeOut(),
          ) {
            Text(
              text = stringResource(R.string.home_title),
              style = MaterialTheme.typography.headlineSmall,
              color = IosColors.TextPrimary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }

        Box(
          modifier =
            Modifier.size(48.dp)
              .clip(RoundedCornerShape(24.dp))
              .testTag("settings_button")
              .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
              ) {
                HapticHelper.lightTap(view)
                onOpenSettings()
              },
          contentAlignment = Alignment.Center,
        ) {
          IosSettingsGearIcon(
            color = IosColors.Blue,
            contentDescription = stringResource(R.string.cd_settings),
            size = 22.dp,
          )
        }
      }
    }
  }
}

@Composable
private fun ActiveSignalStatusPill(uiState: WiFiHubUiState) {
  if (!uiState.hideWifiStatusIcon || uiState.hiddenConnectionRoute == HiddenConnectionRoute.NONE) {
    return
  }
  val isVpn = uiState.hiddenConnectionRoute == HiddenConnectionRoute.VPN
  val isReady = if (isVpn) uiState.vpnTunnelActive else uiState.dnsSignalStatus.isActive
  val dotColor = if (isReady) IosColors.Success else IosColors.Blue
  val label =
    if (isVpn) {
      stringResource(R.string.signal_pill_vpn)
    } else if (uiState.dnsSignalStatus.latencyMs > 0L) {
      stringResource(
        R.string.signal_pill_dns_ms_fmt,
        uiState.dnsSignalStatus.serverIp,
        uiState.dnsSignalStatus.latencyMs,
      )
    } else {
      stringResource(R.string.signal_pill_dns_fmt, uiState.dnsSignalStatus.serverIp)
    }

  Row(
    modifier =
      Modifier.clip(RoundedCornerShape(14.dp))
        .background(IosColors.Card)
        .padding(horizontal = 10.dp, vertical = 6.dp)
        .testTag("active_signal_pill"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
      color = IosColors.TextPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun ConnectedNetworkCard(
  network: WiFiNetwork,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by
    animateFloatAsState(
      targetValue = if (isPressed) 0.97f else 1f,
      animationSpec = spring(),
      label = "connectedScale",
    )

  val isNormalFontScale = LocalDensity.current.fontScale <= 1.05f

  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .widthIn(max = 600.dp)
        .graphicsLayer {
          scaleX = scale
          scaleY = scale
        }
        .clip(RoundedCornerShape(16.dp))
        .background(IosColors.Blue)
        .testTag("connected_network_card")
        .clickable(
          interactionSource = interactionSource,
          indication = null,
          onClick = onClick,
        )
        .then(
          if (isNormalFontScale) Modifier.height(68.dp).padding(horizontal = 16.dp)
          else Modifier.defaultMinSize(minHeight = 68.dp).padding(horizontal = 16.dp, vertical = 12.dp)
        ),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = network.displayName,
        style = MaterialTheme.typography.headlineSmall,
        color = Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = securityLabel(network.security),
        style = MaterialTheme.typography.bodySmall,
        color = Color.White.copy(alpha = 0.8f),
        maxLines = 1,
      )
    }

    Spacer(modifier = Modifier.width(12.dp))

    IosWifiSignalIcon(
      signalLevel = network.signalLevel,
      color = Color.White,
      contentDescription = stringResource(R.string.cd_signal_strength),
      size = 20.dp,
    )

    Spacer(modifier = Modifier.width(10.dp))

    IosChevronIcon(
      color = Color.White.copy(alpha = 0.85f),
      contentDescription = stringResource(R.string.cd_open_details),
      size = 14.dp,
    )
  }
}

@Composable
private fun NearbyNetworkRow(
  network: WiFiNetwork,
  isFirst: Boolean,
  isLast: Boolean,
  isConnecting: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val shape =
    RoundedCornerShape(
      topStart = if (isFirst) 16.dp else 0.dp,
      topEnd = if (isFirst) 16.dp else 0.dp,
      bottomStart = if (isLast) 16.dp else 0.dp,
      bottomEnd = if (isLast) 16.dp else 0.dp,
    )

  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .widthIn(max = 600.dp)
        .clip(shape)
        .background(IosColors.Card)
        .testTag("nearby_network_row_${network.ssid}")
        .clickable(onClick = onClick)
  ) {
    val isNormalFontScale = LocalDensity.current.fontScale <= 1.05f
    Row(
      modifier =
        Modifier.fillMaxWidth()
          .then(
            if (isNormalFontScale) Modifier.height(64.dp).padding(horizontal = 16.dp)
            else Modifier.defaultMinSize(minHeight = 64.dp).padding(horizontal = 16.dp, vertical = 11.dp)
          ),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = network.displayName,
          style = MaterialTheme.typography.bodyLarge,
          color = IosColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(2.dp))
        val subtitle =
          if (network.isSaved) {
            "${securityLabel(network.security)} · ${stringResource(R.string.saved_label)}"
          } else {
            securityLabel(network.security)
          }
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = IosColors.TextSecondary,
          maxLines = 1,
        )
      }

      if (isConnecting) {
        CircularProgressIndicator(
          modifier = Modifier.size(18.dp),
          color = IosColors.Blue,
          strokeWidth = 2.dp,
        )
        Spacer(modifier = Modifier.width(12.dp))
      }

      IosWifiSignalIcon(
        signalLevel = network.signalLevel,
        color = IosColors.TextPrimary,
        contentDescription = stringResource(R.string.cd_signal_strength),
        size = 20.dp,
      )

      Spacer(modifier = Modifier.width(10.dp))

      IosChevronIcon(
        color = IosColors.TextSecondary.copy(alpha = 0.65f),
        contentDescription = null,
        size = 14.dp,
      )
    }

    if (!isLast) {
      IosDivider(startIndent = 16.dp)
    }
  }
}

@Composable
fun securityLabel(security: SecurityType): String =
  when (security) {
    SecurityType.OPEN -> stringResource(R.string.security_open)
    SecurityType.OWE -> stringResource(R.string.security_owe)
    SecurityType.WEP -> stringResource(R.string.security_wep)
    SecurityType.WPA -> stringResource(R.string.security_wpa)
    SecurityType.WPA2 -> stringResource(R.string.security_wpa2)
    SecurityType.WPA_WPA2 -> stringResource(R.string.security_wpa_wpa2)
    SecurityType.WPA2_WPA3 -> stringResource(R.string.security_wpa2_wpa3)
    SecurityType.WPA3 -> stringResource(R.string.security_wpa3)
    SecurityType.ENTERPRISE -> stringResource(R.string.security_enterprise)
    SecurityType.WPA3_ENTERPRISE -> stringResource(R.string.security_wpa3_enterprise)
    SecurityType.UNKNOWN -> stringResource(R.string.security_unknown)
  }
