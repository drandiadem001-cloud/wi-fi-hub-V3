package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.ConnectErrorType
import com.example.domain.model.ConnectState
import com.example.domain.model.WiFiNetwork
import com.example.ui.components.IosEyeIcon
import com.example.ui.components.IosFrostedButton
import com.example.ui.components.IosPrimaryButton
import com.example.ui.components.iosBlurBackdrop
import com.example.ui.theme.IosColors
import com.example.util.HapticHelper

@Composable
fun ConnectSheetOverlay(
  network: WiFiNetwork?,
  connectState: ConnectState,
  onConnect: (WiFiNetwork, String) -> Unit,
  onDismiss: () -> Unit,
  onPasswordEdited: () -> Unit,
) {
  val visible = network != null
  val isConnecting =
    network != null && connectState is ConnectState.Connecting && connectState.ssid == network.ssid

  if (visible) {
    BackHandler(onBack = onDismiss)
  }

  Box(modifier = Modifier.fillMaxSize()) {
    AnimatedVisibility(
      visible = visible,
      enter = fadeIn(),
      exit = fadeOut(),
    ) {
      Box(
        modifier =
          Modifier.fillMaxSize()
            .background(IosColors.Scrim)
            .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null,
              enabled = !isConnecting,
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
          animationSpec =
            spring(
              dampingRatio = 0.86f,
              stiffness = Spring.StiffnessMediumLow,
            ),
        ),
      exit = slideOutVertically(targetOffsetY = { it }),
    ) {
      if (network != null) {
        ConnectSheetContent(
          network = network,
          connectState = connectState,
          onConnect = onConnect,
          onCancel = onDismiss,
          onPasswordEdited = onPasswordEdited,
        )
      }
    }
  }
}

@Composable
private fun ConnectSheetContent(
  network: WiFiNetwork,
  connectState: ConnectState,
  onConnect: (WiFiNetwork, String) -> Unit,
  onCancel: () -> Unit,
  onPasswordEdited: () -> Unit,
) {
  val view = LocalView.current
  var password by remember(network.ssid) { mutableStateOf("") }
  var passwordVisible by remember(network.ssid) { mutableStateOf(false) }

  val isConnecting = connectState is ConnectState.Connecting && connectState.ssid == network.ssid
  val errorType =
    (connectState as? ConnectState.Failed)?.takeIf { it.ssid == network.ssid }?.errorType

  val sheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)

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
        text = network.displayName,
        style = MaterialTheme.typography.headlineSmall,
        color = IosColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(modifier = Modifier.height(4.dp))
      Text(
        text = securityLabel(network.security),
        style = MaterialTheme.typography.bodySmall,
        color = IosColors.TextSecondary,
      )

      Spacer(modifier = Modifier.height(20.dp))

      Row(
        modifier =
          Modifier.fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .border(
              width = 0.8.dp,
              color = if (errorType != null) IosColors.Destructive else IosColors.Divider,
              shape = RoundedCornerShape(12.dp),
            )
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
          if (password.isEmpty()) {
            Text(
              text = stringResource(R.string.password_placeholder),
              style = MaterialTheme.typography.bodyLarge,
              color = IosColors.TextSecondary,
            )
          }
          BasicTextField(
            value = password,
            onValueChange = {
              password = it
              if (errorType != null) onPasswordEdited()
            },
            enabled = !isConnecting,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = IosColors.TextPrimary),
            visualTransformation =
              if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions =
              KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
              ),
            keyboardActions =
              KeyboardActions(
                onDone = {
                  if (!isConnecting) onConnect(network, password)
                }
              ),
            cursorBrush = SolidColor(IosColors.Blue),
            modifier = Modifier.fillMaxWidth().testTag("password_input"),
          )
        }

        Box(
          modifier =
            Modifier.size(48.dp)
              .clip(RoundedCornerShape(10.dp))
              .testTag("toggle_password_visibility")
              .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
              ) {
                HapticHelper.lightTap(view)
                passwordVisible = !passwordVisible
              },
          contentAlignment = Alignment.Center,
        ) {
          IosEyeIcon(
            visible = passwordVisible,
            color = IosColors.TextSecondary,
            contentDescription = stringResource(R.string.cd_toggle_password),
            size = 20.dp,
          )
        }
      }

      if (errorType != null) {
        Spacer(modifier = Modifier.height(8.dp))
        val errText =
          when (errorType) {
            ConnectErrorType.PASSWORD_REQUIRED -> stringResource(R.string.error_password_required)
            ConnectErrorType.FAILED -> stringResource(R.string.error_connect_failed)
          }
        Text(
          text = errText,
          style = MaterialTheme.typography.bodySmall,
          color = IosColors.Destructive,
          modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        )
      }

      Spacer(modifier = Modifier.height(20.dp))

      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        IosPrimaryButton(
          text = stringResource(R.string.action_connect),
          onClick = { onConnect(network, password) },
          isLoading = isConnecting,
          testTag = "connect_submit_button",
        )
        IosFrostedButton(
          text = stringResource(R.string.action_cancel),
          onClick = onCancel,
          testTag = "connect_cancel_button",
        )
      }

      Spacer(modifier = Modifier.height(6.dp))
    }
  }
}
