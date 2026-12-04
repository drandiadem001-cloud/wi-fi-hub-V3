package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.RemoteControlState
import com.example.domain.model.RemoteDenialReason
import com.example.domain.model.RemoteGatePhase
import com.example.domain.model.UnreachableCause
import com.example.ui.components.IosFrostedButton
import com.example.ui.components.IosGroupedCard
import com.example.ui.components.IosPrimaryButton
import com.example.ui.theme.IosColors

@Composable
fun RemoteControlGateScreen(
  controlState: RemoteControlState,
  onRetrySync: () -> Unit,
  onSubmitAccessKey: (String) -> Unit,
  onOpenUpdateUrl: (String) -> Unit,
  onCloseApp: () -> Unit,
) {
  BackHandler(enabled = true) {
    // Fail-closed gate: back press never bypasses remote control protection.
  }

  var accessKeyInput by rememberSaveable { mutableStateOf("") }

  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(IosColors.Background)
        .statusBarsPadding()
        .navigationBarsPadding()
        .imePadding()
        .padding(horizontal = 24.dp),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
      val badgeTint =
        when (controlState.phase) {
          RemoteGatePhase.KEY_GATE,
          RemoteGatePhase.FORCED_UPDATE,
          RemoteGatePhase.CHECKING,
          RemoteGatePhase.ALLOWED,
          RemoteGatePhase.OFFLINE_ALLOWED -> IosColors.Blue
          RemoteGatePhase.OWNER_LOCKED,
          RemoteGatePhase.UNREACHABLE,
          RemoteGatePhase.EXIT_TASK -> IosColors.Destructive
        }

      RemoteGateEmblem(tint = badgeTint)

      IosGroupedCard {
        Column(
          modifier = Modifier.fillMaxWidth().padding(20.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          when (controlState.phase) {
            RemoteGatePhase.FORCED_UPDATE -> {
              Text(
                text = stringResource(R.string.gate_update_title),
                style = MaterialTheme.typography.headlineMedium,
                color = IosColors.TextPrimary,
                textAlign = TextAlign.Center,
              )
              Text(
                text = stringResource(R.string.gate_update_default),
                style = MaterialTheme.typography.bodyMedium,
                color = IosColors.TextSecondary,
                textAlign = TextAlign.Center,
              )
              val buttonLabel =
                controlState.updateInfo?.buttonLabel?.takeIf { it.isNotBlank() }
                  ?: stringResource(R.string.gate_update_fallback_button)
              val updateUrl = controlState.updateInfo?.url.orEmpty()
              Spacer(modifier = Modifier.height(4.dp))
              IosPrimaryButton(
                text = buttonLabel,
                enabled = updateUrl.isNotBlank(),
                onClick = { onOpenUpdateUrl(updateUrl) },
                testTag = "gate_update_button",
              )
            }

            RemoteGatePhase.KEY_GATE -> {
              Text(
                text = stringResource(R.string.gate_key_title),
                style = MaterialTheme.typography.headlineMedium,
                color = IosColors.TextPrimary,
                textAlign = TextAlign.Center,
              )
              Text(
                text = stringResource(R.string.gate_key_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = IosColors.TextSecondary,
                textAlign = TextAlign.Center,
              )
              Spacer(modifier = Modifier.height(4.dp))
              Box(
                modifier =
                  Modifier.fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(IosColors.Background)
                    .border(
                      width = 0.8.dp,
                      color =
                        if (controlState.keyErrorReason != null) IosColors.Destructive
                        else IosColors.Divider,
                      shape = RoundedCornerShape(12.dp),
                    )
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
              ) {
                if (accessKeyInput.isEmpty()) {
                  Text(
                    text = stringResource(R.string.gate_key_placeholder),
                    style = MaterialTheme.typography.bodyLarge,
                    color = IosColors.TextSecondary,
                  )
                }
                BasicTextField(
                  value = accessKeyInput,
                  onValueChange = { accessKeyInput = it },
                  enabled = !controlState.isKeySubmitting,
                  singleLine = true,
                  textStyle = MaterialTheme.typography.bodyLarge.copy(color = IosColors.TextPrimary),
                  keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                  cursorBrush = SolidColor(IosColors.Blue),
                  modifier = Modifier.fillMaxWidth().testTag("gate_access_key_input"),
                )
              }

              val keyErrText =
                when (controlState.keyErrorReason ?: controlState.reason) {
                  RemoteDenialReason.KEY_EXPIRED -> stringResource(R.string.gate_key_expired)
                  RemoteDenialReason.KEY_DISABLED -> stringResource(R.string.gate_key_disabled)
                  RemoteDenialReason.KEY_FULL -> stringResource(R.string.gate_key_full)
                  RemoteDenialReason.REPLAY -> stringResource(R.string.gate_key_replay)
                  RemoteDenialReason.KEY_INVALID -> stringResource(R.string.gate_key_invalid)
                  else -> null
                }
              if (keyErrText != null) {
                Text(
                  text = keyErrText,
                  style = MaterialTheme.typography.bodySmall,
                  color = IosColors.Destructive,
                  textAlign = TextAlign.Center,
                )
              }

              IosPrimaryButton(
                text = stringResource(R.string.gate_key_action),
                enabled = accessKeyInput.trim().isNotEmpty() && !controlState.isKeySubmitting,
                isLoading = controlState.isKeySubmitting,
                onClick = { onSubmitAccessKey(accessKeyInput.trim()) },
                testTag = "gate_verify_key_button",
              )
            }

            RemoteGatePhase.OWNER_LOCKED -> {
              val isSigErr = controlState.reason == RemoteDenialReason.SIGNATURE_INVALID
              val isReplayErr = controlState.reason == RemoteDenialReason.REPLAY
              val title =
                when {
                  isSigErr -> stringResource(R.string.gate_integrity_title)
                  isReplayErr -> stringResource(R.string.gate_replay_title)
                  else -> stringResource(R.string.gate_locked_title)
                }
              val body =
                when {
                  isSigErr -> stringResource(R.string.gate_signature_invalid_body)
                  isReplayErr -> stringResource(R.string.gate_key_replay)
                  else -> stringResource(R.string.gate_locked_body)
                }
              Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = IosColors.TextPrimary,
                textAlign = TextAlign.Center,
              )
              Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = IosColors.TextSecondary,
                textAlign = TextAlign.Center,
              )
              Spacer(modifier = Modifier.height(4.dp))
              IosPrimaryButton(
                text = stringResource(R.string.gate_retry_action),
                enabled = !controlState.isSyncing,
                isLoading = controlState.isSyncing,
                onClick = onRetrySync,
                testTag = "gate_retry_button",
              )
            }

            RemoteGatePhase.UNREACHABLE -> {
              val body =
                when (controlState.unreachableCause) {
                  UnreachableCause.CLOCK_SKEW -> stringResource(R.string.gate_clock_skew_body)
                  UnreachableCause.ENDPOINT_NOT_FOUND ->
                    stringResource(R.string.gate_server_unpublished_body)
                  UnreachableCause.BAD_REQUEST -> stringResource(R.string.gate_bad_request_body)
                  UnreachableCause.SERVER_ERROR -> stringResource(R.string.gate_server_error_body)
                  UnreachableCause.INVALID_RESPONSE ->
                    stringResource(R.string.gate_invalid_response_body)
                  UnreachableCause.LEASE_EXPIRED ->
                    stringResource(R.string.gate_lease_expired_body)
                  UnreachableCause.NETWORK_OFFLINE,
                  null -> stringResource(R.string.gate_network_body)
                }
              Text(
                text = stringResource(R.string.gate_network_title),
                style = MaterialTheme.typography.headlineMedium,
                color = IosColors.TextPrimary,
                textAlign = TextAlign.Center,
              )
              Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = IosColors.TextSecondary,
                textAlign = TextAlign.Center,
              )
              Spacer(modifier = Modifier.height(4.dp))
              IosPrimaryButton(
                text = stringResource(R.string.gate_retry_action),
                enabled = !controlState.isSyncing,
                isLoading = controlState.isSyncing,
                onClick = onRetrySync,
                testTag = "gate_retry_button",
              )
              IosFrostedButton(
                text = stringResource(R.string.gate_close_app_action),
                textColor = IosColors.Destructive,
                onClick = onCloseApp,
                testTag = "gate_close_app_button",
              )
            }

            RemoteGatePhase.CHECKING,
            RemoteGatePhase.ALLOWED,
            RemoteGatePhase.OFFLINE_ALLOWED,
            RemoteGatePhase.EXIT_TASK -> {
              Text(
                text = stringResource(R.string.gate_disabled_title),
                style = MaterialTheme.typography.headlineMedium,
                color = IosColors.TextPrimary,
                textAlign = TextAlign.Center,
              )
              Text(
                text = stringResource(R.string.gate_disabled_body),
                style = MaterialTheme.typography.bodyMedium,
                color = IosColors.TextSecondary,
                textAlign = TextAlign.Center,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun RemoteGateEmblem(tint: Color) {
  Canvas(modifier = Modifier.size(72.dp)) {
    val w = size.width
    val h = size.height
    drawCircle(
      color = tint.copy(alpha = 0.12f),
      radius = w * 0.5f,
      center = Offset(w / 2f, h / 2f),
    )
    val shield =
      Path().apply {
        moveTo(w * 0.50f, h * 0.22f)
        lineTo(w * 0.74f, h * 0.31f)
        lineTo(w * 0.72f, h * 0.55f)
        cubicTo(w * 0.70f, h * 0.69f, w * 0.58f, h * 0.77f, w * 0.50f, h * 0.81f)
        cubicTo(w * 0.42f, h * 0.77f, w * 0.30f, h * 0.69f, w * 0.28f, h * 0.55f)
        lineTo(w * 0.26f, h * 0.31f)
        close()
      }
    drawPath(
      path = shield,
      color = tint,
      style = Stroke(width = w * 0.06f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawCircle(color = tint, radius = w * 0.055f, center = Offset(w / 2f, h * 0.52f))
  }
}
