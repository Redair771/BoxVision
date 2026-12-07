package com.tushick.boxvision.core.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.tushick.boxvision.core.model.StudioAccentPreset

val BoxVisionShapes = Shapes(
  small = RoundedCornerShape(8.dp),
  medium = RoundedCornerShape(12.dp),
  large = RoundedCornerShape(16.dp),
  extraLarge = RoundedCornerShape(22.dp)
)

@Composable
fun BoxVisionTheme(
  accentPreset: StudioAccentPreset = StudioAccentPreset.ELECTRIC_CYAN,
  content: @Composable () -> Unit
) {
  val accentColor = when (accentPreset) {
    StudioAccentPreset.ELECTRIC_CYAN -> BoxVisionColors.CyanAccent
    StudioAccentPreset.TUNGSTEN_AMBER -> BoxVisionColors.AmberAccent
    StudioAccentPreset.SYNTH_VIOLET -> BoxVisionColors.VioletAccent
    StudioAccentPreset.TELEMETRY_LIME -> BoxVisionColors.LimeAccent
    StudioAccentPreset.WARM_ANALOG -> BoxVisionColors.WarmAnalogAccent
  }

  val colorScheme = darkColorScheme(
    primary = accentColor,
    onPrimary = Color(0xFF061018),
    primaryContainer = accentColor.copy(alpha = 0.18f),
    onPrimaryContainer = accentColor,
    secondary = BoxVisionColors.AmberAccent,
    onSecondary = Color(0xFF1A1000),
    secondaryContainer = BoxVisionColors.GraphiteElevated,
    onSecondaryContainer = BoxVisionColors.TextPrimary,
    tertiary = BoxVisionColors.LimeAccent,
    background = BoxVisionColors.ObsidianBg,
    onBackground = BoxVisionColors.TextPrimary,
    surface = BoxVisionColors.SlateSurface,
    onSurface = BoxVisionColors.TextPrimary,
    surfaceVariant = BoxVisionColors.GraphiteElevated,
    onSurfaceVariant = BoxVisionColors.TextSecondary,
    outline = BoxVisionColors.HairlineBorder,
    outlineVariant = BoxVisionColors.HairlineBorder.copy(alpha = 0.6f),
    error = BoxVisionColors.ErrorCrimson,
    onError = Color.White
  )

  MaterialTheme(
    colorScheme = colorScheme,
    typography = BoxVisionTypography,
    shapes = BoxVisionShapes,
    content = content
  )
}
