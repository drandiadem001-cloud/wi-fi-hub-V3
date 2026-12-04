package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.WiFiNetwork
import com.example.ui.components.FrostedTopBarContainer
import com.example.ui.components.IosBackChevronIcon
import com.example.ui.components.IosCheckmarkIcon
import com.example.ui.components.IosChevronIcon
import com.example.ui.components.IosDivider
import com.example.ui.components.IosFrostedButton
import com.example.ui.components.IosGroupedCard
import com.example.ui.components.IosPrimaryButton
import com.example.ui.components.iosBlurBackdrop
import com.example.ui.theme.IosColors
import com.example.util.HapticHelper

@Composable
fun NetworkDetailScreen(
  network: WiFiNetwork?,
  fallbackSsid: String,
  identityChangedSuccess: Boolean,
  onBack: () -> Unit,
  onRename: (String, String) -> Unit,
  onChangeIdentity: (String) -> Unit,
  onForget: (String) -> Unit,
) {
  val view = LocalView.current
  var showRenameSheet by remember { mutableStateOf(false) }
  val titleText = network?.displayName ?: fallbackSsid
  val targetSsid = network?.ssid ?: fallbackSsid

  LaunchedEffect(identityChangedSuccess) {
    if (identityChangedSuccess) {
      HapticHelper.success(view)
    }
  }

  BackHandler {
    if (showRenameSheet) {
      showRenameSheet = false
    } else {
      onBack()
    }
  }

  Box(modifier = Modifier.fillMaxSize().background(IosColors.Background)) {
    Column(
      modifier =
        Modifier.fillMaxSize()
          .iosBlurBackdrop(enabled = showRenameSheet, radius = 16f)
          .navigationBarsPadding(),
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
                .testTag("network_back_button")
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
            text = titleText,
            style = MaterialTheme.typography.headlineSmall,
            color = IosColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
              Modifier.align(Alignment.Center).padding(horizontal = 96.dp),
          )
        }
      }

      Spacer(modifier = Modifier.height(24.dp))

      Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), contentAlignment = Alignment.TopCenter) {
        IosGroupedCard {
          // 1. Rename Network
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .height(52.dp)
                .testTag("rename_network_row")
                .clickable {
                  HapticHelper.lightTap(view)
                  showRenameSheet = true
                }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = stringResource(R.string.action_rename_network),
              style = MaterialTheme.typography.bodyLarge,
              color = IosColors.TextPrimary,
              modifier = Modifier.weight(1f),
            )
            IosChevronIcon(
              color = IosColors.TextSecondary.copy(alpha = 0.65f),
              size = 14.dp,
            )
          }

          IosDivider(startIndent = 16.dp)

          // 2. Change Identity (instant execution, brief success state only)
          val identityColor by
            animateColorAsState(
              targetValue = if (identityChangedSuccess) IosColors.Success else IosColors.Blue,
              animationSpec = spring(stiffness = Spring.StiffnessMedium),
              label = "identityColor",
            )
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .height(52.dp)
                .testTag("change_identity_button")
                .clickable {
                  HapticHelper.lightTap(view)
                  onChangeIdentity(targetSsid)
                }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text =
                if (identityChangedSuccess) stringResource(R.string.action_identity_changed)
                else stringResource(R.string.action_change_identity),
              style = MaterialTheme.typography.bodyLarge,
              color = identityColor,
              modifier = Modifier.weight(1f),
            )
            AnimatedVisibility(
              visible = identityChangedSuccess,
              enter = fadeIn(),
              exit = fadeOut(),
            ) {
              IosCheckmarkIcon(
                color = IosColors.Success,
                contentDescription = stringResource(R.string.action_identity_changed),
                size = 18.dp,
              )
            }
          }

          IosDivider(startIndent = 16.dp)

          // 3. Forget / Delete Network
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .height(52.dp)
                .testTag("forget_network_button")
                .clickable {
                  HapticHelper.lightTap(view)
                  onForget(targetSsid)
                }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = stringResource(R.string.action_forget_network),
              style = MaterialTheme.typography.bodyLarge,
              color = IosColors.Destructive,
            )
          }
        }
      }
    }

    RenameNetworkSheetOverlay(
      visible = showRenameSheet,
      initialName = titleText,
      onSave = { newName ->
        onRename(targetSsid, newName)
        showRenameSheet = false
      },
      onDismiss = { showRenameSheet = false },
    )
  }
}

@Composable
private fun RenameNetworkSheetOverlay(
  visible: Boolean,
  initialName: String,
  onSave: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var nameInput by remember(visible, initialName) { mutableStateOf(initialName) }
  val sheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)

  Box(modifier = Modifier.fillMaxSize()) {
    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
      Box(
        modifier =
          Modifier.fillMaxSize()
            .background(IosColors.Scrim)
            .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null,
              onClick = onDismiss,
            )
      )
    }

    AnimatedVisibility(
      visible = visible,
      modifier = Modifier.align(Alignment.BottomCenter),
      enter =
        slideInVertically(
          initialOffsetY = { it },
          animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
        ),
      exit = slideOutVertically(targetOffsetY = { it }),
    ) {
      Box(
        modifier =
          Modifier.fillMaxWidth()
            .widthIn(max = 560.dp)
            .imePadding()
            .clip(sheetShape)
            .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null,
              onClick = {},
            )
      ) {
        Box(
          modifier =
            Modifier.matchParentSize()
              .iosBlurBackdrop(enabled = true, radius = 26f)
              .background(Color(0xE8F7F7FA))
              .border(1.dp, IosColors.FrostedBorder, sheetShape)
        )

        Column(
          modifier =
            Modifier.fillMaxWidth()
              .navigationBarsPadding()
              .padding(horizontal = 20.dp, vertical = 16.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Box(
            modifier =
              Modifier.width(36.dp)
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0x383C3C43))
          )

          Spacer(modifier = Modifier.height(16.dp))

          Text(
            text = stringResource(R.string.rename_sheet_title),
            style = MaterialTheme.typography.headlineSmall,
            color = IosColors.TextPrimary,
          )

          Spacer(modifier = Modifier.height(18.dp))

          Box(
            modifier =
              Modifier.fillMaxWidth()
                .height(50.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White)
                .border(0.8.dp, IosColors.Divider, RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart,
          ) {
            if (nameInput.isEmpty()) {
              Text(
                text = stringResource(R.string.rename_placeholder),
                style = MaterialTheme.typography.bodyLarge,
                color = IosColors.TextSecondary,
              )
            }
            BasicTextField(
              value = nameInput,
              onValueChange = { nameInput = it },
              singleLine = true,
              textStyle = MaterialTheme.typography.bodyLarge.copy(color = IosColors.TextPrimary),
              keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
              keyboardActions = KeyboardActions(onDone = { onSave(nameInput) }),
              cursorBrush = SolidColor(IosColors.Blue),
              modifier = Modifier.fillMaxWidth().testTag("rename_input"),
            )
          }

          Spacer(modifier = Modifier.height(20.dp))

          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IosPrimaryButton(
              text = stringResource(R.string.action_save),
              onClick = { onSave(nameInput) },
              testTag = "rename_save_button",
            )
            IosFrostedButton(
              text = stringResource(R.string.action_cancel),
              onClick = onDismiss,
              testTag = "rename_cancel_button",
            )
          }

          Spacer(modifier = Modifier.height(6.dp))
        }
      }
    }
  }
}
