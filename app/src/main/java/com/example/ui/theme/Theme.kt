package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.example.domain.model.AppLanguage

private val IosLightColorScheme =
  lightColorScheme(
    primary = IosColors.Blue,
    onPrimary = Color.White,
    background = IosColors.Background,
    onBackground = IosColors.TextPrimary,
    surface = IosColors.Card,
    onSurface = IosColors.TextPrimary,
    surfaceVariant = IosColors.Background,
    onSurfaceVariant = IosColors.TextSecondary,
    error = IosColors.Destructive,
    outline = IosColors.Divider,
  )

@Composable
fun WiFiHubTheme(language: AppLanguage, content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = IosLightColorScheme,
    typography = createIosTypography(language),
    content = content,
  )
}
