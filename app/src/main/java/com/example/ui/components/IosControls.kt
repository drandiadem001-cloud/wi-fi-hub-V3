package com.example.ui.components

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.AppLanguage
import com.example.ui.theme.IosColors
import com.example.util.HapticHelper

@Composable
fun Modifier.iosBlurBackdrop(enabled: Boolean, radius: Float = 24f): Modifier {
  return if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    this.graphicsLayer {
      renderEffect =
        RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP).asComposeRenderEffect()
    }
  } else {
    this
  }
}

@Composable
fun IosGroupedCard(
  modifier: Modifier = Modifier,
  backgroundColor: Color = IosColors.Card,
  content: @Composable ColumnScope.() -> Unit,
) {
  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .widthIn(max = 600.dp)
        .clip(RoundedCornerShape(16.dp))
        .background(backgroundColor),
    content = content,
  )
}

@Composable
fun IosDivider(startIndent: Dp = 16.dp) {
  HorizontalDivider(
    modifier = Modifier.padding(start = startIndent),
    thickness = 0.5.dp,
    color = IosColors.Divider,
  )
}

@Composable
fun IosPrimaryButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  isLoading: Boolean = false,
  enabled: Boolean = true,
  testTag: String? = null,
) {
  val view = LocalView.current
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by
    animateFloatAsState(
      targetValue = if (isPressed && enabled && !isLoading) 0.97f else 1f,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "primaryBtnScale",
    )

  Box(
    modifier =
      modifier
        .fillMaxWidth()
        .height(50.dp)
        .graphicsLayer {
          scaleX = scale
          scaleY = scale
        }
        .clip(RoundedCornerShape(14.dp))
        .background(if (enabled) IosColors.Blue else IosColors.Blue.copy(alpha = 0.45f))
        .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
        .clickable(
          interactionSource = interactionSource,
          indication = null,
          enabled = enabled && !isLoading,
        ) {
          HapticHelper.lightTap(view)
          onClick()
        },
    contentAlignment = Alignment.Center,
  ) {
    if (isLoading) {
      CircularProgressIndicator(
        modifier = Modifier.size(22.dp),
        color = Color.White,
        strokeWidth = 2.4.dp,
      )
    } else {
      Text(
        text = text,
        style = MaterialTheme.typography.headlineSmall,
        color = Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
fun IosFrostedButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  textColor: Color = IosColors.Blue,
  enabled: Boolean = true,
  testTag: String? = null,
) {
  val view = LocalView.current
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by
    animateFloatAsState(
      targetValue = if (isPressed && enabled) 0.97f else 1f,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "frostedBtnScale",
    )
  val shape = RoundedCornerShape(14.dp)

  Box(
    modifier =
      modifier
        .fillMaxWidth()
        .height(50.dp)
        .graphicsLayer {
          scaleX = scale
          scaleY = scale
        }
        .shadow(
          elevation = 4.dp,
          shape = shape,
          ambientColor = Color.Black.copy(alpha = 0.08f),
          spotColor = Color.Black.copy(alpha = 0.08f),
        )
        .clip(shape)
        .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
        .clickable(
          interactionSource = interactionSource,
          indication = null,
          enabled = enabled,
        ) {
          HapticHelper.lightTap(view)
          onClick()
        },
    contentAlignment = Alignment.Center,
  ) {
    // Blurred translucent glass backing layer so foreground text stays crisp
    Box(
      modifier =
        Modifier.matchParentSize()
          .iosBlurBackdrop(enabled = true, radius = 18f)
          .background(IosColors.FrostedWhite)
          .border(1.dp, IosColors.FrostedBorder, shape)
    )
    Text(
      text = text,
      style = MaterialTheme.typography.headlineSmall,
      color = textColor,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
fun IosSwitch(
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  testTag: String? = null,
) {
  val view = LocalView.current
  val trackColor by
    animateColorAsState(
      targetValue = if (checked) IosColors.Success else IosColors.SwitchOffTrack,
      animationSpec = spring(stiffness = Spring.StiffnessMedium),
      label = "switchTrack",
    )
  val thumbOffset by
    animateDpAsState(
      targetValue = if (checked) 22.dp else 2.dp,
      animationSpec =
        spring(
          dampingRatio = Spring.DampingRatioNoBouncy,
          stiffness = Spring.StiffnessMediumLow,
        ),
      label = "switchThumb",
    )

  Box(
    modifier =
      modifier
        .size(width = 51.dp, height = 48.dp)
        .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
        .clickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
        ) {
          HapticHelper.lightTap(view)
          onCheckedChange(!checked)
        },
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier =
        Modifier.width(51.dp)
          .height(31.dp)
          .clip(RoundedCornerShape(16.dp))
          .background(trackColor),
      contentAlignment = Alignment.CenterStart,
    ) {
      Box(
        modifier =
          Modifier.offset(x = thumbOffset)
            .size(27.dp)
            .shadow(2.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.22f))
            .clip(CircleShape)
            .background(Color.White)
      )
    }
  }
}

@Composable
fun IosSegmentedLanguageControl(
  selectedLanguage: AppLanguage,
  onSelectLanguage: (AppLanguage) -> Unit,
  modifier: Modifier = Modifier,
) {
  val view = LocalView.current
  val outerShape = RoundedCornerShape(12.dp)
  val pillShape = RoundedCornerShape(10.dp)

  Box(
    modifier =
      modifier
        .height(36.dp)
        .clip(outerShape)
        .background(Color(0x14767680))
        .border(0.8.dp, IosColors.FrostedBorder, outerShape)
        .padding(2.dp)
  ) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(2.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      LanguageSegmentItem(
        label = stringResource(R.string.lang_en),
        selected = selectedLanguage == AppLanguage.ENGLISH,
        shape = pillShape,
        testTag = "lang_segment_en",
        onClick = {
          if (selectedLanguage != AppLanguage.ENGLISH) {
            HapticHelper.lightTap(view)
            onSelectLanguage(AppLanguage.ENGLISH)
          }
        },
      )
      LanguageSegmentItem(
        label = stringResource(R.string.lang_ar),
        selected = selectedLanguage == AppLanguage.ARABIC,
        shape = pillShape,
        testTag = "lang_segment_ar",
        onClick = {
          if (selectedLanguage != AppLanguage.ARABIC) {
            HapticHelper.lightTap(view)
            onSelectLanguage(AppLanguage.ARABIC)
          }
        },
      )
    }
  }
}

@Composable
private fun LanguageSegmentItem(
  label: String,
  selected: Boolean,
  shape: RoundedCornerShape,
  testTag: String,
  onClick: () -> Unit,
) {
  val bg by
    animateColorAsState(
      targetValue = if (selected) Color.White else Color.Transparent,
      animationSpec = spring(stiffness = Spring.StiffnessMedium),
      label = "segmentBg",
    )
  Box(
    modifier =
      Modifier.height(32.dp)
        .clip(shape)
        .then(
          if (selected) {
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
        .padding(horizontal = 12.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style =
        MaterialTheme.typography.labelMedium.copy(
          fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        ),
      color = if (selected) IosColors.TextPrimary else IosColors.TextSecondary,
      maxLines = 1,
    )
  }
}

@Composable
fun FrostedTopBarContainer(
  modifier: Modifier = Modifier,
  showBottomDivider: Boolean = true,
  content: @Composable BoxScope.() -> Unit,
) {
  Box(modifier = modifier.fillMaxWidth()) {
    Box(
      modifier =
        Modifier.matchParentSize()
          .iosBlurBackdrop(enabled = true, radius = 26f)
          .background(IosColors.TopBarGlass)
    )
    Box(modifier = Modifier.fillMaxWidth(), content = content)
    if (showBottomDivider) {
      HorizontalDivider(
        modifier = Modifier.align(Alignment.BottomCenter),
        thickness = 0.5.dp,
        color = IosColors.Divider,
      )
    }
  }
}
