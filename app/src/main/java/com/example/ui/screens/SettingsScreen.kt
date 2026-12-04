package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.AppLanguage
import com.example.domain.model.DnsSignalStatus
import com.example.domain.model.HiddenConnectionRoute
import com.example.domain.model.HotspotErrorType
import com.example.domain.model.HotspotSecurityType
import com.example.domain.model.HotspotState
import com.example.ui.components.FrostedTopBarContainer
import com.example.ui.components.IosBackChevronIcon
import com.example.ui.components.IosDivider
import com.example.ui.components.IosEyeIcon
import com.example.ui.components.IosGroupedCard
import com.example.ui.components.IosPrimaryButton
import com.example.ui.components.IosSegmentedLanguageControl
import com.example.ui.components.IosSwitch
import com.example.ui.theme.IosColors
import com.example.util.HapticHelper

@Composable
fun SettingsScreen(
  adBlockerEnabled: Boolean,
  hideWifiStatusIcon: Boolean,
  hiddenConnectionRoute: HiddenConnectionRoute,
  dnsSignalStatus: DnsSignalStatus,
  vpnTunnelActive: Boolean,
  language: AppLanguage,
  hotspotState: HotspotState,
  onBack: () -> Unit,
  onToggleAdBlocker: (Boolean) -> Unit,
  onToggleHideWifiIcon: (Boolean) -> Unit,
  onSelectHiddenConnectionRoute: (HiddenConnectionRoute) -> Unit,
  onSelectLanguage: (AppLanguage) -> Unit,
  onToggleHotspot: (Boolean, String, HotspotSecurityType, String) -> Unit,
  onSaveHotspotConfig: (String, HotspotSecurityType, String) -> Unit,
  onClearHotspotError: () -> Unit,
) {
  val view = LocalView.current
  BackHandler(onBack = onBack)

  var hotspotSsidInput by remember { mutableStateOf(hotspotState.ssid) }
  var hotspotSecurityInput by remember { mutableStateOf(hotspotState.securityType) }
  var hotspotPasswordInput by remember { mutableStateOf(hotspotState.password) }
  var hotspotPasswordVisible by remember { mutableStateOf(false) }

  LaunchedEffect(hotspotState.ssid, hotspotState.securityType, hotspotState.password) {
    hotspotSsidInput = hotspotState.ssid
    hotspotSecurityInput = hotspotState.securityType
    hotspotPasswordInput = hotspotState.password
  }

  Column(
    modifier =
      Modifier.fillMaxSize()
        .background(IosColors.Background)
        .navigationBarsPadding()
        .imePadding(),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    FrostedTopBarContainer(showBottomDivider = true) {
      Box(
        modifier =
          Modifier.fillMaxWidth()
            .statusBarsPadding()
            .height(52.dp)
            .padding(horizontal = 8.dp),
      ) {
        Row(
          modifier =
            Modifier.align(Alignment.CenterStart)
              .height(48.dp)
              .clip(RoundedCornerShape(12.dp))
              .testTag("settings_back_button")
              .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
              ) {
                HapticHelper.lightTap(view)
                onBack()
              }
              .padding(horizontal = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IosBackChevronIcon(
            color = IosColors.Blue,
            contentDescription = stringResource(R.string.cd_back),
            size = 20.dp,
          )
          Spacer(modifier = Modifier.width(2.dp))
          Text(
            text = stringResource(R.string.home_title),
            style = MaterialTheme.typography.bodyLarge,
            color = IosColors.Blue,
          )
        }

        Text(
          text = stringResource(R.string.settings_title),
          style = MaterialTheme.typography.headlineSmall,
          color = IosColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.align(Alignment.Center),
        )
      }
    }

    Column(
      modifier =
        Modifier.fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 22.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      // Main Settings Card
      IosGroupedCard {
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .height(54.dp)
              .padding(horizontal = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = stringResource(R.string.setting_ad_blocker),
            style = MaterialTheme.typography.bodyLarge,
            color = IosColors.TextPrimary,
            modifier = Modifier.weight(1f),
          )
          IosSwitch(
            checked = adBlockerEnabled,
            onCheckedChange = onToggleAdBlocker,
            testTag = "ad_blocker_switch",
          )
        }

        IosDivider(startIndent = 16.dp)

        Row(
          modifier =
            Modifier.fillMaxWidth()
              .height(54.dp)
              .padding(horizontal = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = stringResource(R.string.setting_hide_wifi_icon),
            style = MaterialTheme.typography.bodyLarge,
            color = IosColors.TextPrimary,
            modifier = Modifier.weight(1f),
          )
          IosSwitch(
            checked = hideWifiStatusIcon,
            onCheckedChange = onToggleHideWifiIcon,
            testTag = "hide_wifi_icon_switch",
          )
        }

        AnimatedVisibility(visible = hideWifiStatusIcon) {
          Column(modifier = Modifier.fillMaxWidth()) {
            IosDivider(startIndent = 32.dp)

            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .defaultMinSize(minHeight = 54.dp)
                  .background(IosColors.Background.copy(alpha = 0.45f))
                  .padding(start = 28.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = stringResource(R.string.setting_hidden_vpn_signal),
                  style = MaterialTheme.typography.bodyMedium,
                  color = IosColors.TextPrimary,
                )
                AnimatedVisibility(visible = hiddenConnectionRoute == HiddenConnectionRoute.VPN) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 2.dp),
                  ) {
                    Box(
                      modifier =
                        Modifier.size(7.dp)
                          .clip(CircleShape)
                          .background(if (vpnTunnelActive) IosColors.Success else IosColors.Blue)
                    )
                    Text(
                      text =
                        stringResource(
                          if (vpnTunnelActive) R.string.setting_hidden_vpn_active
                          else R.string.setting_hidden_vpn_starting
                        ),
                      style = MaterialTheme.typography.bodySmall,
                      color = if (vpnTunnelActive) IosColors.Success else IosColors.Blue,
                      modifier = Modifier.testTag("hidden_vpn_status_text"),
                    )
                  }
                }
              }
              IosSwitch(
                checked = hiddenConnectionRoute == HiddenConnectionRoute.VPN,
                onCheckedChange = { enable ->
                  onSelectHiddenConnectionRoute(
                    if (enable) HiddenConnectionRoute.VPN else HiddenConnectionRoute.NONE
                  )
                },
                testTag = "hide_wifi_vpn_switch",
              )
            }

            IosDivider(startIndent = 32.dp)

            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .defaultMinSize(minHeight = 54.dp)
                  .background(IosColors.Background.copy(alpha = 0.45f))
                  .padding(start = 28.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = stringResource(R.string.setting_hidden_dns_signal),
                  style = MaterialTheme.typography.bodyMedium,
                  color = IosColors.TextPrimary,
                )
                AnimatedVisibility(visible = hiddenConnectionRoute == HiddenConnectionRoute.DNS) {
                  val dnsActive = dnsSignalStatus.isActive
                  val dnsLabel =
                    if (dnsSignalStatus.latencyMs > 0L) {
                      stringResource(
                        R.string.setting_hidden_dns_active_fmt,
                        dnsSignalStatus.serverIp,
                        dnsSignalStatus.latencyMs,
                      )
                    } else {
                      stringResource(
                        R.string.setting_hidden_dns_active_local,
                        dnsSignalStatus.serverIp,
                      )
                    }
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 2.dp),
                  ) {
                    Box(
                      modifier =
                        Modifier.size(7.dp)
                          .clip(CircleShape)
                          .background(if (dnsActive) IosColors.Success else IosColors.Blue)
                    )
                    Text(
                      text = dnsLabel,
                      style = MaterialTheme.typography.bodySmall,
                      color = if (dnsActive) IosColors.Success else IosColors.Blue,
                      modifier = Modifier.testTag("hidden_dns_status_text"),
                    )
                  }
                }
              }
              IosSwitch(
                checked = hiddenConnectionRoute == HiddenConnectionRoute.DNS,
                onCheckedChange = { enable ->
                  onSelectHiddenConnectionRoute(
                    if (enable) HiddenConnectionRoute.DNS else HiddenConnectionRoute.NONE
                  )
                },
                testTag = "hide_wifi_dns_switch",
              )
            }
          }
        }

        IosDivider(startIndent = 16.dp)

        Row(
          modifier =
            Modifier.fillMaxWidth()
              .height(56.dp)
              .padding(horizontal = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = stringResource(R.string.setting_language),
            style = MaterialTheme.typography.bodyLarge,
            color = IosColors.TextPrimary,
            modifier = Modifier.weight(1f),
          )
          IosSegmentedLanguageControl(
            selectedLanguage = language,
            onSelectLanguage = onSelectLanguage,
          )
        }
      }

      Spacer(modifier = Modifier.height(24.dp))

      // Hotspot Sharing Section Header
      Box(
        modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp).padding(horizontal = 12.dp, vertical = 6.dp)
      ) {
        Text(
          text = stringResource(R.string.hotspot_section_title),
          style = MaterialTheme.typography.labelMedium,
          color = IosColors.TextSecondary,
        )
      }

      // Hotspot Sharing Card
      IosGroupedCard {
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .height(56.dp)
              .padding(horizontal = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.hotspot_toggle_label),
              style = MaterialTheme.typography.bodyLarge,
              color = IosColors.TextPrimary,
            )
            if (hotspotState.isActive) {
              Text(
                text = stringResource(R.string.hotspot_status_active),
                style = MaterialTheme.typography.bodySmall,
                color = IosColors.Success,
              )
            }
          }

          if (hotspotState.isStarting) {
            CircularProgressIndicator(
              modifier = Modifier.size(20.dp),
              color = IosColors.Blue,
              strokeWidth = 2.dp,
            )
            Spacer(modifier = Modifier.width(12.dp))
          }

          IosSwitch(
            checked = hotspotState.isActive,
            onCheckedChange = { enable ->
              onClearHotspotError()
              onToggleHotspot(
                enable,
                hotspotSsidInput,
                hotspotSecurityInput,
                hotspotPasswordInput,
              )
            },
            testTag = "hotspot_switch",
          )
        }

        AnimatedVisibility(visible = hotspotState.isActive && !hotspotState.activeSsid.isNullOrBlank()) {
          Column {
            IosDivider(startIndent = 16.dp)
            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .background(IosColors.Blue.copy(alpha = 0.08f))
                  .padding(horizontal = 16.dp, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                  text = hotspotState.activeSsid.orEmpty(),
                  style = MaterialTheme.typography.headlineSmall,
                  color = IosColors.Blue,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                val secDetail =
                  if (
                    hotspotState.activeSecurityType == HotspotSecurityType.OPEN ||
                      hotspotState.activePassword.isNullOrEmpty()
                  ) {
                    stringResource(R.string.hotspot_security_open)
                  } else {
                    "${stringResource(R.string.hotspot_security_password)}: ${hotspotState.activePassword}"
                  }
                Text(
                  text = secDetail,
                  style = MaterialTheme.typography.bodySmall,
                  color = IosColors.TextPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }

        IosDivider(startIndent = 16.dp)

        // Hotspot Name
        Column(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = stringResource(R.string.hotspot_name_label),
            style = MaterialTheme.typography.bodySmall,
            color = IosColors.TextSecondary,
          )
          Box(
            modifier =
              Modifier.fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(IosColors.Background)
                .border(
                  width = 0.8.dp,
                  color =
                    if (hotspotState.errorType == HotspotErrorType.SSID_REQUIRED) IosColors.Destructive
                    else IosColors.Divider,
                  shape = RoundedCornerShape(12.dp),
                )
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart,
          ) {
            if (hotspotSsidInput.isEmpty()) {
              Text(
                text = stringResource(R.string.hotspot_name_placeholder),
                style = MaterialTheme.typography.bodyLarge,
                color = IosColors.TextSecondary,
              )
            }
            BasicTextField(
              value = hotspotSsidInput,
              onValueChange = {
                hotspotSsidInput = it
                onClearHotspotError()
              },
              singleLine = true,
              textStyle = MaterialTheme.typography.bodyLarge.copy(color = IosColors.TextPrimary),
              keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
              cursorBrush = SolidColor(IosColors.Blue),
              modifier = Modifier.fillMaxWidth().testTag("hotspot_ssid_input"),
            )
          }
        }

        IosDivider(startIndent = 16.dp)

        // Security Type (2 options ONLY: No Password / Password)
        Column(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            text = stringResource(R.string.hotspot_security_label),
            style = MaterialTheme.typography.bodySmall,
            color = IosColors.TextSecondary,
          )
          HotspotSecuritySegmentedControl(
            selected = hotspotSecurityInput,
            onSelect = { selected ->
              hotspotSecurityInput = selected
              onClearHotspotError()
            },
          )
        }

        // Custom Password Input (shown when Password security selected)
        AnimatedVisibility(visible = hotspotSecurityInput == HotspotSecurityType.PASSWORD) {
          Column(modifier = Modifier.fillMaxWidth()) {
            IosDivider(startIndent = 16.dp)
            Column(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                text = stringResource(R.string.hotspot_password_label),
                style = MaterialTheme.typography.bodySmall,
                color = IosColors.TextSecondary,
              )
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(IosColors.Background)
                    .border(
                      width = 0.8.dp,
                      color =
                        if (hotspotState.errorType == HotspotErrorType.PASSWORD_TOO_SHORT) {
                          IosColors.Destructive
                        } else {
                          IosColors.Divider
                        },
                      shape = RoundedCornerShape(12.dp),
                    )
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                  if (hotspotPasswordInput.isEmpty()) {
                    Text(
                      text = stringResource(R.string.hotspot_password_placeholder),
                      style = MaterialTheme.typography.bodyLarge,
                      color = IosColors.TextSecondary,
                    )
                  }
                  BasicTextField(
                    value = hotspotPasswordInput,
                    onValueChange = {
                      hotspotPasswordInput = it
                      onClearHotspotError()
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = IosColors.TextPrimary),
                    visualTransformation =
                      if (hotspotPasswordVisible) {
                        VisualTransformation.None
                      } else {
                        PasswordVisualTransformation()
                      },
                    keyboardOptions =
                      KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                      ),
                    cursorBrush = SolidColor(IosColors.Blue),
                    modifier = Modifier.fillMaxWidth().testTag("hotspot_password_input"),
                  )
                }

                Box(
                  modifier =
                    Modifier.size(48.dp)
                      .clip(RoundedCornerShape(10.dp))
                      .testTag("hotspot_toggle_password_visibility")
                      .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                      ) {
                        HapticHelper.lightTap(view)
                        hotspotPasswordVisible = !hotspotPasswordVisible
                      },
                  contentAlignment = Alignment.Center,
                ) {
                  IosEyeIcon(
                    visible = hotspotPasswordVisible,
                    color = IosColors.TextSecondary,
                    contentDescription = stringResource(R.string.cd_toggle_password),
                    size = 20.dp,
                  )
                }
              }
            }
          }
        }

        // Error Banner (if any)
        val errMsg =
          when (hotspotState.errorType) {
            HotspotErrorType.SSID_REQUIRED -> stringResource(R.string.hotspot_error_ssid)
            HotspotErrorType.PASSWORD_TOO_SHORT -> stringResource(R.string.hotspot_error_password)
            HotspotErrorType.PERMISSION_REQUIRED -> stringResource(R.string.hotspot_error_permission)
            HotspotErrorType.INCOMPATIBLE_MODE -> stringResource(R.string.hotspot_error_incompatible)
            HotspotErrorType.TETHERING_DISALLOWED -> stringResource(R.string.hotspot_error_disallowed)
            HotspotErrorType.OPEN_REQUIRES_PASSWORD -> stringResource(R.string.hotspot_error_open_unsupported)
            HotspotErrorType.FAILED -> stringResource(R.string.hotspot_error_failed)
            null -> null
          }
        if (errMsg != null) {
          Text(
            text = errMsg,
            style = MaterialTheme.typography.bodySmall,
            color = IosColors.Destructive,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
          )
        }

        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
          IosPrimaryButton(
            text =
              if (hotspotState.configSavedNotice) {
                stringResource(R.string.hotspot_saved_notice)
              } else {
                stringResource(R.string.hotspot_save_action)
              },
            onClick = {
              onSaveHotspotConfig(hotspotSsidInput, hotspotSecurityInput, hotspotPasswordInput)
            },
            testTag = "hotspot_save_button",
          )
        }
      }

      Spacer(modifier = Modifier.height(28.dp))
    }
  }
}

@Composable
private fun HotspotSecuritySegmentedControl(
  selected: HotspotSecurityType,
  onSelect: (HotspotSecurityType) -> Unit,
) {
  val view = LocalView.current
  val outerShape = RoundedCornerShape(12.dp)
  val pillShape = RoundedCornerShape(10.dp)

  Box(
    modifier =
      Modifier.fillMaxWidth()
        .height(40.dp)
        .clip(outerShape)
        .background(Color(0x14767680))
        .border(0.8.dp, IosColors.FrostedBorder, outerShape)
        .padding(3.dp)
  ) {
    Row(
      modifier = Modifier.fillMaxSize(),
      horizontalArrangement = Arrangement.spacedBy(3.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      HotspotSecuritySegmentItem(
        label = stringResource(R.string.hotspot_security_open),
        isSelected = selected == HotspotSecurityType.OPEN,
        shape = pillShape,
        testTag = "hotspot_security_open_option",
        modifier = Modifier.weight(1f),
        onClick = {
          if (selected != HotspotSecurityType.OPEN) {
            HapticHelper.lightTap(view)
            onSelect(HotspotSecurityType.OPEN)
          }
        },
      )
      HotspotSecuritySegmentItem(
        label = stringResource(R.string.hotspot_security_password),
        isSelected = selected == HotspotSecurityType.PASSWORD,
        shape = pillShape,
        testTag = "hotspot_security_password_option",
        modifier = Modifier.weight(1f),
        onClick = {
          if (selected != HotspotSecurityType.PASSWORD) {
            HapticHelper.lightTap(view)
            onSelect(HotspotSecurityType.PASSWORD)
          }
        },
      )
    }
  }
}

@Composable
private fun HotspotSecuritySegmentItem(
  label: String,
  isSelected: Boolean,
  shape: RoundedCornerShape,
  testTag: String,
  modifier: Modifier = Modifier,
  onClick: () -> Unit,
) {
  val bg by
    animateColorAsState(
      targetValue = if (isSelected) Color.White else Color.Transparent,
      animationSpec = spring(stiffness = Spring.StiffnessMedium),
      label = "hotspotSegBg",
    )
  Box(
    modifier =
      modifier
        .height(34.dp)
        .clip(shape)
        .then(
          if (isSelected) {
            Modifier.shadow(1.5.dp, shape, ambientColor = Color.Black.copy(alpha = 0.08f))
          } else {
            Modifier
          }
        )
        .background(bg)
        .testTag(testTag)
        .clickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = onClick,
        )
        .padding(horizontal = 8.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style =
        MaterialTheme.typography.labelMedium.copy(
          fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
        ),
      color = if (isSelected) IosColors.TextPrimary else IosColors.TextSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
