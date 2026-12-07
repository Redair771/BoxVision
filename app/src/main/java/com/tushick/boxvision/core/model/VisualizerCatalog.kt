package com.tushick.boxvision.core.model

object VisualizerCatalog {
  val themes: List<VisualizerThemeSpec> = listOf(
    VisualizerThemeSpec("01", "Retro Amber VU", ThemeCategory.RETRO_ANALOG, "#FFB000", "Dual analog needle meters, warm tungsten backlight, crimson peak LEDs", "retro_amber_vu"),
    VisualizerThemeSpec("02", "VFD Cyber Deck", ThemeCategory.EQ_RTA, "#00E5FF", "Segmented vacuum fluorescent 32-band analyzer with crisp peak-hold caps", "vfd_cyber_deck"),
    VisualizerThemeSpec("03", "Neon Synthwave", ThemeCategory.RETRO_ANALOG, "#FF2E93", "Outrun laser perspective grid and bass-pulsing sunset horizon", "neon_synthwave"),
    VisualizerThemeSpec("04", "Phosphor Oscilloscope", ThemeCategory.SCOPE_FX, "#10E88A", "Dual-trace green CRT oscilloscope beam with phosphor persistence", "phosphor_oscilloscope"),
    VisualizerThemeSpec("05", "Clean Studio Glass", ThemeCategory.SCOPE_FX, "#E2ECF8", "Minimalist studio reference ribbon and precision stereo balance bar", "clean_studio_glass"),
    VisualizerThemeSpec("06", "Plasma Bass Matrix", ThemeCategory.SCOPE_FX, "#B84DFF", "Multi-octave interference plasma driven by sub-bass energy and transients", "plasma_bass_matrix"),
    VisualizerThemeSpec("07", "Cassette Reel Deck", ThemeCategory.RETRO_ANALOG, "#FF9233", "Twin rotating tape hubs, tension ribbon, and bias level meter", "cassette_reel_deck"),
    VisualizerThemeSpec("08", "Liquid Ferrofluid", ThemeCategory.SCOPE_FX, "#56CCF2", "Metallic ferrofluid surface rippling with harmonic magnetic spikes", "liquid_ferrofluid"),
    VisualizerThemeSpec("09", "8-Bit Arcade EQ", ThemeCategory.EQ_RTA, "#FFD600", "Crisp pixel-quantized retro arcade blocks with rainbow tier drops", "arcade_eq"),
    VisualizerThemeSpec("10", "Circular Radial Halo", ThemeCategory.SCOPE_FX, "#00FFA3", "Polar 360-degree spectrum spikes orbiting an expanding sub-bass core", "circular_radial_halo"),
    VisualizerThemeSpec("11", "Matrix Telemetry", ThemeCategory.SCOPE_FX, "#39FF14", "Cascading digital telemetry columns gated by high-frequency hats & air", "matrix_telemetry"),
    VisualizerThemeSpec("12", "Analog Saturation", ThemeCategory.RETRO_ANALOG, "#FF6E40", "Warm tube-drive harmonic spectrum with subtle tape hiss and glow", "analog_saturation"),
    VisualizerThemeSpec("13", "Pro 31-Band RTA", ThemeCategory.EQ_RTA, "#38BDF8", "Calibrated dB grid, 31-band RTA bars, envelope spline, falling peak caps", "pro_31_band_rta"),
    VisualizerThemeSpec("14", "Mirrored Horizon EQ", ThemeCategory.EQ_RTA, "#00F0FF", "Bidirectional neon OLED spectrum mirrored above/below a glowing horizon", "mirrored_horizon_eq"),
    VisualizerThemeSpec("15", "Hi-Fi Glass Reflection", ThemeCategory.EQ_RTA, "#10E88A", "Brushed-obsidian rack analyzer with tri-color LEDs and mirror reflection", "hifi_glass_reflection"),
    VisualizerThemeSpec("16", "Stereo Twin-Deck EQ", ThemeCategory.EQ_RTA, "#00E5FF", "Independent Left/Right stereo spectrum channels with stereo peak caps", "stereo_twin_deck_eq"),
    VisualizerThemeSpec("17", "Dot-Matrix LED Pill EQ", ThemeCategory.EQ_RTA, "#34F5B5", "Minimalist OLED circular LED dot columns with bevels and peak-hold halos", "dot_matrix_led_eq"),
    VisualizerThemeSpec("18", "3D Perspective Prism EQ", ThemeCategory.EQ_RTA, "#A855F7", "Vanishing-point 3D studio floor grid with beveled EQ prism columns", "perspective_prism_eq")
  )

  fun findById(id: String): VisualizerThemeSpec =
    themes.firstOrNull { it.id == id } ?: themes[1]

  fun themeIndexZeroBased(id: String): Int =
    themes.indexOfFirst { it.id == id }.coerceAtLeast(0)
}
