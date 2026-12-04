package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.components.IosPrimaryButton
import com.example.ui.components.IosWifiHeroEmblem
import com.example.ui.theme.IosColors

@Composable
fun OnboardingScreen(
  permissionDenied: Boolean,
  permanentlyDenied: Boolean,
  onRequestPermission: () -> Unit,
  onOpenAppSettings: () -> Unit,
) {
  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(IosColors.Background)
        .statusBarsPadding()
        .navigationBarsPadding()
        .padding(horizontal = 24.dp, vertical = 24.dp),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      Spacer(modifier = Modifier.weight(1f))

      IosWifiHeroEmblem(tint = IosColors.Blue, size = 84.dp)

      Spacer(modifier = Modifier.height(28.dp))

      Text(
        text = stringResource(R.string.onboarding_title),
        style = MaterialTheme.typography.displayLarge,
        color = IosColors.TextPrimary,
        textAlign = TextAlign.Center,
      )

      Spacer(modifier = Modifier.height(12.dp))

      Text(
        text =
          if (permissionDenied) stringResource(R.string.onboarding_denied_hint)
          else stringResource(R.string.onboarding_subtitle),
        style = MaterialTheme.typography.bodyLarge,
        color = IosColors.TextSecondary,
        textAlign = TextAlign.Center,
      )

      Spacer(modifier = Modifier.weight(1f))

      IosPrimaryButton(
        text =
          if (permanentlyDenied) stringResource(R.string.onboarding_open_settings)
          else stringResource(R.string.onboarding_button),
        onClick = {
          if (permanentlyDenied) onOpenAppSettings() else onRequestPermission()
        },
        testTag = "onboarding_allow_button",
      )

      Spacer(modifier = Modifier.height(12.dp))
    }
  }
}
