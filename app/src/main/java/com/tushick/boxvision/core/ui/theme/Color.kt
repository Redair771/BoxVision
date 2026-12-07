package com.tushick.boxvision.core.ui.theme

import androidx.compose.ui.graphics.Color

object BoxVisionColors {
  val ObsidianBg = Color(0xFF0B0D11)
  val SlateSurface = Color(0xFF151922)
  val GraphiteElevated = Color(0xFF1E2433)
  val HairlineBorder = Color(0xFF2B3346)

  val TextPrimary = Color(0xFFF3F6FC)
  val TextSecondary = Color(0xFFA2AEC4)
  val TextMuted = Color(0xFF6B7892)

  val CyanAccent = Color(0xFF00E5FF)
  val AmberAccent = Color(0xFFFFB000)
  val VioletAccent = Color(0xFFB84DFF)
  val LimeAccent = Color(0xFF10E88A)
  val WarmAnalogAccent = Color(0xFFFF6E40)

  val SuccessGreen = Color(0xFF10E88A)
  val WarningAmber = Color(0xFFFFB000)
  val ErrorCrimson = Color(0xFFFF3B5C)
}

fun parseColorSafe(hex: String, fallback: Color = BoxVisionColors.CyanAccent): Color {
  return runCatching {
    Color(android.graphics.Color.parseColor(hex))
  }.getOrDefault(fallback)
}
