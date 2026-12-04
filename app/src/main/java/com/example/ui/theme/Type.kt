package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.domain.model.AppLanguage

val InterFontFamily = FontFamily(Font(R.font.inter, FontWeight.Normal))

private val CompactPlatformStyle = PlatformTextStyle(includeFontPadding = false)
private val CompactLineHeightStyle =
  LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.Both,
  )

@Suppress("UNUSED_PARAMETER")
fun createIosTypography(language: AppLanguage): Typography {
  val family = InterFontFamily
  return Typography(
    displayLarge =
      TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 41.sp,
        letterSpacing = (-0.4).sp,
        platformStyle = CompactPlatformStyle,
        lineHeightStyle = CompactLineHeightStyle,
      ),
    headlineMedium =
      TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.25).sp,
        platformStyle = CompactPlatformStyle,
        lineHeightStyle = CompactLineHeightStyle,
      ),
    headlineSmall =
      TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.2).sp,
        platformStyle = CompactPlatformStyle,
        lineHeightStyle = CompactLineHeightStyle,
      ),
    bodyLarge =
      TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Normal,
        fontSize = 17.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.1).sp,
        platformStyle = CompactPlatformStyle,
        lineHeightStyle = CompactLineHeightStyle,
      ),
    bodyMedium =
      TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        platformStyle = CompactPlatformStyle,
        lineHeightStyle = CompactLineHeightStyle,
      ),
    labelMedium =
      TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        platformStyle = CompactPlatformStyle,
        lineHeightStyle = CompactLineHeightStyle,
      ),
    bodySmall =
      TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        platformStyle = CompactPlatformStyle,
        lineHeightStyle = CompactLineHeightStyle,
      ),
  )
}
