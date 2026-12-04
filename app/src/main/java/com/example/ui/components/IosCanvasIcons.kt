package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun IosWifiSignalIcon(
  signalLevel: Int,
  color: Color,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  size: Dp = 20.dp,
) {
  Canvas(
    modifier =
      modifier.size(size).let { m ->
        if (contentDescription != null) m.semantics { this.contentDescription = contentDescription }
        else m
      }
  ) {
    val w = this.size.width
    val h = this.size.height
    val cx = w / 2f
    val cy = h * 0.78f
    val strokeWidth = w * 0.105f

    // Center dot
    drawCircle(
      color = color,
      radius = w * 0.085f,
      center = Offset(cx, cy),
    )

    val radii = listOf(w * 0.24f, w * 0.42f, w * 0.60f)
    radii.forEachIndexed { index, r ->
      val active = (index + 1) <= signalLevel.coerceIn(0, 3)
      val arcColor = if (active) color else color.copy(alpha = 0.25f)
      drawArc(
        color = arcColor,
        startAngle = 225f,
        sweepAngle = 90f,
        useCenter = false,
        topLeft = Offset(cx - r, cy - r),
        size = Size(r * 2f, r * 2f),
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
      )
    }
  }
}

@Composable
fun IosWifiHeroEmblem(
  tint: Color,
  modifier: Modifier = Modifier,
  size: Dp = 76.dp,
) {
  Canvas(modifier = modifier.size(size)) {
    val w = this.size.width
    val h = this.size.height
    drawCircle(
      color = tint.copy(alpha = 0.12f),
      radius = w * 0.5f,
      center = Offset(w / 2f, h / 2f),
    )
    val cx = w / 2f
    val cy = h * 0.67f
    val strokeWidth = w * 0.068f
    drawCircle(color = tint, radius = w * 0.055f, center = Offset(cx, cy))
    val radii = listOf(w * 0.16f, w * 0.27f, w * 0.38f)
    radii.forEach { r ->
      drawArc(
        color = tint,
        startAngle = 225f,
        sweepAngle = 90f,
        useCenter = false,
        topLeft = Offset(cx - r, cy - r),
        size = Size(r * 2f, r * 2f),
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
      )
    }
  }
}

@Composable
fun IosChevronIcon(
  color: Color,
  contentDescription: String? = null,
  modifier: Modifier = Modifier,
  size: Dp = 14.dp,
) {
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  Canvas(
    modifier =
      modifier.size(size).let { m ->
        if (contentDescription != null) m.semantics { this.contentDescription = contentDescription }
        else m
      }
  ) {
    val w = this.size.width
    val h = this.size.height
    val path =
      Path().apply {
        if (!isRtl) {
          moveTo(w * 0.32f, h * 0.18f)
          lineTo(w * 0.68f, h * 0.50f)
          lineTo(w * 0.32f, h * 0.82f)
        } else {
          moveTo(w * 0.68f, h * 0.18f)
          lineTo(w * 0.32f, h * 0.50f)
          lineTo(w * 0.68f, h * 0.82f)
        }
      }
    drawPath(
      path = path,
      color = color,
      style = Stroke(width = w * 0.14f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
  }
}

@Composable
fun IosBackChevronIcon(
  color: Color,
  contentDescription: String? = null,
  modifier: Modifier = Modifier,
  size: Dp = 20.dp,
) {
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  Canvas(
    modifier =
      modifier.size(size).let { m ->
        if (contentDescription != null) m.semantics { this.contentDescription = contentDescription }
        else m
      }
  ) {
    val w = this.size.width
    val h = this.size.height
    val path =
      Path().apply {
        if (!isRtl) {
          moveTo(w * 0.66f, h * 0.16f)
          lineTo(w * 0.30f, h * 0.50f)
          lineTo(w * 0.66f, h * 0.84f)
        } else {
          moveTo(w * 0.34f, h * 0.16f)
          lineTo(w * 0.70f, h * 0.50f)
          lineTo(w * 0.34f, h * 0.84f)
        }
      }
    drawPath(
      path = path,
      color = color,
      style = Stroke(width = w * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
  }
}

@Composable
fun IosSettingsGearIcon(
  color: Color,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  size: Dp = 22.dp,
) {
  Canvas(
    modifier =
      modifier.size(size).let { m ->
        if (contentDescription != null) m.semantics { this.contentDescription = contentDescription }
        else m
      }
  ) {
    val w = this.size.width
    val h = this.size.height
    val cx = w / 2f
    val cy = h / 2f
    val outerR = w * 0.41f
    val innerRingR = w * 0.30f
    val coreR = w * 0.13f

    // 8 crisp gear teeth
    for (i in 0 until 8) {
      val angleRad = (i * 45.0) * PI / 180.0
      val x1 = cx + (innerRingR * 0.85f * cos(angleRad)).toFloat()
      val y1 = cy + (innerRingR * 0.85f * sin(angleRad)).toFloat()
      val x2 = cx + (outerR * cos(angleRad)).toFloat()
      val y2 = cy + (outerR * sin(angleRad)).toFloat()
      drawLine(
        color = color,
        start = Offset(x1, y1),
        end = Offset(x2, y2),
        strokeWidth = w * 0.14f,
        cap = StrokeCap.Round,
      )
    }
    drawCircle(
      color = color,
      radius = innerRingR,
      center = Offset(cx, cy),
      style = Stroke(width = w * 0.095f),
    )
    drawCircle(
      color = color,
      radius = coreR,
      center = Offset(cx, cy),
      style = Stroke(width = w * 0.08f),
    )
  }
}

@Composable
fun IosEyeIcon(
  visible: Boolean,
  color: Color,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  size: Dp = 20.dp,
) {
  Canvas(
    modifier =
      modifier.size(size).let { m ->
        if (contentDescription != null) m.semantics { this.contentDescription = contentDescription }
        else m
      }
  ) {
    val w = this.size.width
    val h = this.size.height
    val eyePath =
      Path().apply {
        moveTo(w * 0.08f, h * 0.5f)
        cubicTo(w * 0.26f, h * 0.22f, w * 0.74f, h * 0.22f, w * 0.92f, h * 0.5f)
        cubicTo(w * 0.74f, h * 0.78f, w * 0.26f, h * 0.78f, w * 0.08f, h * 0.5f)
      }
    drawPath(
      path = eyePath,
      color = color,
      style = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawCircle(
      color = color,
      radius = w * 0.13f,
      center = Offset(w * 0.5f, h * 0.5f),
      style = Stroke(width = w * 0.085f),
    )
    if (!visible) {
      drawLine(
        color = color,
        start = Offset(w * 0.16f, h * 0.84f),
        end = Offset(w * 0.84f, h * 0.16f),
        strokeWidth = w * 0.095f,
        cap = StrokeCap.Round,
      )
    }
  }
}

@Composable
fun IosCheckmarkIcon(
  color: Color,
  contentDescription: String? = null,
  modifier: Modifier = Modifier,
  size: Dp = 18.dp,
) {
  Canvas(
    modifier =
      modifier.size(size).let { m ->
        if (contentDescription != null) m.semantics { this.contentDescription = contentDescription }
        else m
      }
  ) {
    val w = this.size.width
    val h = this.size.height
    val path =
      Path().apply {
        moveTo(w * 0.18f, h * 0.52f)
        lineTo(w * 0.42f, h * 0.76f)
        lineTo(w * 0.84f, h * 0.26f)
      }
    drawPath(
      path = path,
      color = color,
      style = Stroke(width = w * 0.13f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
  }
}
