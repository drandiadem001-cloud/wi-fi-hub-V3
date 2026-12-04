package com.example.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.IosColors
import kotlinx.coroutines.launch

@Composable
fun SplashScreen(modifier: Modifier = Modifier) {
  val iconScale = remember { Animatable(0.76f) }
  val iconAlpha = remember { Animatable(0f) }
  val waveProgress = remember { Animatable(0f) }
  val pulseProgress = remember { Animatable(0f) }
  val titleAlpha = remember { Animatable(0f) }
  val titleOffsetY = remember { Animatable(22f) }

  LaunchedEffect(Unit) {
    launch {
      iconAlpha.animateTo(1f, animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing))
    }
    launch {
      iconScale.animateTo(
        targetValue = 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
      )
    }
    launch {
      waveProgress.animateTo(1f, animationSpec = tween(durationMillis = 900, easing = FastOutSlowInEasing))
    }
    launch {
      pulseProgress.animateTo(1f, animationSpec = tween(durationMillis = 1_150, easing = FastOutSlowInEasing))
    }
    launch {
      titleAlpha.animateTo(1f, animationSpec = tween(durationMillis = 480, delayMillis = 180, easing = FastOutSlowInEasing))
    }
    launch {
      titleOffsetY.animateTo(0f, animationSpec = tween(durationMillis = 480, delayMillis = 180, easing = FastOutSlowInEasing))
    }
  }

  Box(
    modifier = modifier.fillMaxSize().background(IosColors.Background),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      Box(
        modifier =
          Modifier.size(136.dp).graphicsLayer {
            alpha = iconAlpha.value
            scaleX = iconScale.value
            scaleY = iconScale.value
          },
        contentAlignment = Alignment.Center,
      ) {
        val pulse = pulseProgress.value
        val wave = waveProgress.value
        Canvas(modifier = Modifier.fillMaxSize()) {
          val w = size.width
          val h = size.height
          val cx = w / 2f
          val cy = h / 2f

          // Subtle expanding ring behind the emblem
          val ringAlpha = (1f - pulse).coerceIn(0f, 1f) * 0.22f
          val ringRadius = (w * 0.34f) + (w * 0.16f * pulse)
          drawCircle(
            color = IosColors.Blue.copy(alpha = ringAlpha),
            radius = ringRadius,
            center = Offset(cx, cy),
            style = Stroke(width = 3.dp.toPx()),
          )

          // Rounded square iOS-style tile
          val tileSize = w * 0.68f
          val tileLeft = (w - tileSize) / 2f
          val tileTop = (h - tileSize) / 2f
          val corner = tileSize * 0.24f
          drawRoundRect(
            brush =
              Brush.linearGradient(
                colors = listOf(Color(0xFF0A84FF), Color(0xFF0062CC)),
                start = Offset(tileLeft, tileTop),
                end = Offset(tileLeft + tileSize, tileTop + tileSize),
              ),
            topLeft = Offset(tileLeft, tileTop),
            size = Size(tileSize, tileSize),
            cornerRadius = CornerRadius(corner, corner),
          )

          // Animated Wi-Fi Hub arcs inside tile
          val dotCenterY = tileTop + tileSize * 0.72f
          val strokeW = tileSize * 0.072f
          drawCircle(
            color = Color.White,
            radius = tileSize * 0.052f,
            center = Offset(cx, dotCenterY),
          )

          val arcRadii = listOf(tileSize * 0.17f, tileSize * 0.29f, tileSize * 0.41f)
          arcRadii.forEachIndexed { idx, radius ->
            val threshold = idx * 0.22f
            val localAlpha = ((wave - threshold) / 0.34f).coerceIn(0.22f, 1f)
            drawArc(
              color = Color.White.copy(alpha = localAlpha),
              startAngle = 225f,
              sweepAngle = 90f,
              useCenter = false,
              topLeft = Offset(cx - radius, dotCenterY - radius),
              size = Size(radius * 2f, radius * 2f),
              style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(14.dp))

      Text(
        text = stringResource(R.string.app_name),
        style = MaterialTheme.typography.displayLarge.copy(fontWeight = FontWeight.Bold),
        color = IosColors.TextPrimary,
        modifier =
          Modifier.graphicsLayer {
            alpha = titleAlpha.value
            translationY = titleOffsetY.value
          },
      )
    }
  }
}
