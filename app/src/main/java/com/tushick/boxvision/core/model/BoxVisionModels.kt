package com.tushick.boxvision.core.model

import kotlin.math.abs

const val PROJECT_SCHEMA_VERSION = 2
const val PRESET_SCHEMA_VERSION = 1
const val NORMALIZED_SPACE_MAX = 1000f
const val MAX_EXTRA_PINS_PER_TYPE = 4

enum class DeviceProfile(val displayName: String) {
  STEREO_BOOMBOX("Stereo Boombox"),
  MONO_SPEAKER("Mono Speaker"),
  CASSETTE_DECK("Cassette Deck"),
  HIFI_SYSTEM("Hi-Fi System"),
  CUSTOM("Custom Hardware")
}

enum class PinGeometryKind {
  QUAD,
  CIRCLE,
  ANCHOR
}

enum class PinCategory(val label: String) {
  DISPLAY("Display"),
  HARDWARE("Hardware"),
  FX("FX")
}

enum class PinType(
  val id: String,
  val displayName: String,
  val geometryKind: PinGeometryKind,
  val category: PinCategory,
  val allowPrimaryDelete: Boolean,
  val maxExtraCount: Int = MAX_EXTRA_PINS_PER_TYPE,
  val description: String
) {
  SCREEN(
    id = "screen",
    displayName = "Screen",
    geometryKind = PinGeometryKind.QUAD,
    category = PinCategory.DISPLAY,
    allowPrimaryDelete = false,
    description = "4-corner perspective main visualizer screen"
  ),
  SPEAKER(
    id = "speaker",
    displayName = "Speaker",
    geometryKind = PinGeometryKind.CIRCLE,
    category = PinCategory.HARDWARE,
    allowPrimaryDelete = false,
    description = "Circular speaker cone with sub-bass warp & light rings"
  ),
  WAVE_DISPLAY(
    id = "wave_display",
    displayName = "Wave Display",
    geometryKind = PinGeometryKind.QUAD,
    category = PinCategory.DISPLAY,
    allowPrimaryDelete = true,
    description = "Dedicated 36-band animated waveform window"
  ),
  EQ_METER(
    id = "eq_meter",
    displayName = "EQ Meter",
    geometryKind = PinGeometryKind.QUAD,
    category = PinCategory.DISPLAY,
    allowPrimaryDelete = true,
    description = "Segmented bar-graph EQ level meter"
  ),
  LR_RMS(
    id = "lr_rms",
    displayName = "L/R RMS",
    geometryKind = PinGeometryKind.QUAD,
    category = PinCategory.DISPLAY,
    allowPrimaryDelete = true,
    description = "Stereo Left/Right RMS ballistic bar meter"
  ),
  LR_PEAK(
    id = "lr_peak",
    displayName = "L/R Peak",
    geometryKind = PinGeometryKind.QUAD,
    category = PinCategory.DISPLAY,
    allowPrimaryDelete = true,
    description = "Stereo Left/Right peak-hold meter with falling caps"
  ),
  PROGRESS(
    id = "progress",
    displayName = "Progress",
    geometryKind = PinGeometryKind.QUAD,
    category = PinCategory.DISPLAY,
    allowPrimaryDelete = true,
    description = "Slim playback progress & timestamp strip"
  ),
  NOTES(
    id = "notes",
    displayName = "Notes",
    geometryKind = PinGeometryKind.CIRCLE,
    category = PinCategory.FX,
    allowPrimaryDelete = true,
    description = "Transient-spawned vector music note emitter"
  ),
  REEL(
    id = "reel",
    displayName = "Reel",
    geometryKind = PinGeometryKind.ANCHOR,
    category = PinCategory.HARDWARE,
    allowPrimaryDelete = true,
    description = "Cassette tape hub rotation anchor"
  ),
  VU_METER(
    id = "vu_meter",
    displayName = "VU Meter",
    geometryKind = PinGeometryKind.ANCHOR,
    category = PinCategory.HARDWARE,
    allowPrimaryDelete = true,
    description = "Physical analog VU needle pivot anchor"
  ),
  POWER_LED(
    id = "power_led",
    displayName = "Power LED",
    geometryKind = PinGeometryKind.ANCHOR,
    category = PinCategory.HARDWARE,
    allowPrimaryDelete = true,
    description = "Beat/power-reactive chassis indicator LED"
  ),
  TRACK_TITLE(
    id = "track_title",
    displayName = "Track Title",
    geometryKind = PinGeometryKind.QUAD,
    category = PinCategory.DISPLAY,
    allowPrimaryDelete = true,
    description = "Floating or plated perspective song title overlay"
  ),
  ARTIST(
    id = "artist",
    displayName = "Artist",
    geometryKind = PinGeometryKind.QUAD,
    category = PinCategory.DISPLAY,
    allowPrimaryDelete = true,
    description = "Floating or plated perspective artist & album overlay"
  ),
  METADATA_CARD(
    id = "metadata_card",
    displayName = "Track Metadata",
    geometryKind = PinGeometryKind.QUAD,
    category = PinCategory.DISPLAY,
    allowPrimaryDelete = true,
    description = "Combined perspective title, artist & album overlay"
  );

  val isMetadataPin: Boolean
    get() = this == TRACK_TITLE || this == ARTIST || this == METADATA_CARD

  companion object {
    fun fromId(id: String): PinType? = entries.firstOrNull { it.id == id }
  }
}

data class NormalizedPoint(val x: Float, val y: Float) {
  fun clamped(): NormalizedPoint =
    NormalizedPoint(
      x = x.coerceIn(0f, NORMALIZED_SPACE_MAX),
      y = y.coerceIn(0f, NORMALIZED_SPACE_MAX)
    )
}

sealed interface PinGeometry {
  data class Quad(
    val topLeft: NormalizedPoint,
    val topRight: NormalizedPoint,
    val bottomRight: NormalizedPoint,
    val bottomLeft: NormalizedPoint
  ) : PinGeometry {
    fun corners(): List<NormalizedPoint> = listOf(topLeft, topRight, bottomRight, bottomLeft)

    fun center(): NormalizedPoint =
      NormalizedPoint(
        x = (topLeft.x + topRight.x + bottomRight.x + bottomLeft.x) / 4f,
        y = (topLeft.y + topRight.y + bottomRight.y + bottomLeft.y) / 4f
      )

    fun withCorner(index: Int, point: NormalizedPoint): Quad {
      val c = point.clamped()
      return when (index) {
        0 -> copy(topLeft = c)
        1 -> copy(topRight = c)
        2 -> copy(bottomRight = c)
        else -> copy(bottomLeft = c)
      }
    }

    fun translated(dx: Float, dy: Float): Quad =
      Quad(
        topLeft = NormalizedPoint(topLeft.x + dx, topLeft.y + dy).clamped(),
        topRight = NormalizedPoint(topRight.x + dx, topRight.y + dy).clamped(),
        bottomRight = NormalizedPoint(bottomRight.x + dx, bottomRight.y + dy).clamped(),
        bottomLeft = NormalizedPoint(bottomLeft.x + dx, bottomLeft.y + dy).clamped()
      )

    fun isConvex(): Boolean {
      val pts = corners()
      var sign = 0f
      for (i in 0 until 4) {
        val a = pts[i]
        val b = pts[(i + 1) % 4]
        val c = pts[(i + 2) % 4]
        val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
        if (abs(cross) < 1e-3f) return false
        if (sign == 0f) {
          sign = cross
        } else if (sign * cross <= 0f) {
          return false
        }
      }
      return true
    }
  }

  data class Circle(val centerX: Float, val centerY: Float, val radius: Float) : PinGeometry {
    fun clamped(): Circle =
      Circle(
        centerX = centerX.coerceIn(0f, NORMALIZED_SPACE_MAX),
        centerY = centerY.coerceIn(0f, NORMALIZED_SPACE_MAX),
        radius = radius.coerceIn(8f, 450f)
      )
  }

  data class Anchor(val centerX: Float, val centerY: Float, val radius: Float = 24f) : PinGeometry {
    fun clamped(): Anchor =
      Anchor(
        centerX = centerX.coerceIn(0f, NORMALIZED_SPACE_MAX),
        centerY = centerY.coerceIn(0f, NORMALIZED_SPACE_MAX),
        radius = radius.coerceIn(6f, 200f)
      )
  }
}

enum class PinOverlayBackdrop(val label: String) {
  TRANSPARENT("Transparent"),
  SOFT_GLASS("Soft Glass"),
  DARK_LCD("Dark LCD")
}

data class PinOverlayStyle(
  val backdrop: PinOverlayBackdrop = PinOverlayBackdrop.TRANSPARENT,
  val alignment: MetadataAlignment = MetadataAlignment.LEFT,
  val showAlbum: Boolean = true,
  val customTextColorHex: String? = null
)

data class CalibrationPin(
  val id: String,
  val type: PinType,
  val label: String,
  val isPrimary: Boolean = false,
  val visible: Boolean = true,
  val locked: Boolean = false,
  val opacity: Float = 1f,
  val confidence: Float = 1f,
  val assignedThemeId: String? = null,
  val overlayStyle: PinOverlayStyle = PinOverlayStyle(),
  val geometry: PinGeometry
)

data class CalibrationData(
  val deviceProfile: DeviceProfile = DeviceProfile.STEREO_BOOMBOX,
  val disableRightSpeaker: Boolean = false,
  val sourceWidth: Int = 1000,
  val sourceHeight: Int = 1000,
  val pins: List<CalibrationPin> = emptyList()
) {
  fun extraCountFor(type: PinType): Int =
    pins.count { it.type == type && !it.isPrimary }

  fun canAddPin(type: PinType): Boolean =
    extraCountFor(type) < type.maxExtraCount

  fun activePins(): List<CalibrationPin> =
    pins.filter { pin ->
      pin.visible && !(disableRightSpeaker && pin.id == "speaker_r")
    }

  fun reorderPin(fromIndex: Int, toIndex: Int): CalibrationData {
    if (fromIndex !in pins.indices || toIndex !in pins.indices || fromIndex == toIndex) return this
    val mutable = pins.toMutableList()
    val moved = mutable.removeAt(fromIndex)
    mutable.add(toIndex, moved)
    return copy(pins = mutable)
  }

  fun movePinBy(pinId: String, delta: Int): CalibrationData {
    if (delta == 0) return this
    val idx = pins.indexOfFirst { it.id == pinId }
    if (idx < 0) return this
    val target = (idx + delta).coerceIn(0, pins.lastIndex)
    return reorderPin(idx, target)
  }

  fun applyLayerOrder(orderedIds: List<String>): CalibrationData {
    if (orderedIds.isEmpty() || pins.size <= 1) return this
    val rank = orderedIds.withIndex().associate { (i, id) -> id to i }
    val sorted = pins.withIndex()
      .sortedWith(
        compareBy<IndexedValue<CalibrationPin>> { rank[it.value.id] ?: Int.MAX_VALUE }
          .thenBy { it.index }
      )
      .map { it.value }
    return if (sorted == pins) this else copy(pins = sorted)
  }
}

enum class ThemeCategory(val label: String) {
  ALL("All"),
  EQ_RTA("EQ / RTA"),
  RETRO_ANALOG("Retro / Analog"),
  SCOPE_FX("Scope / FX")
}

data class VisualizerThemeSpec(
  val id: String,
  val name: String,
  val category: ThemeCategory,
  val defaultAccentHex: String,
  val description: String,
  val shaderKey: String
)

enum class StudioLayerId(val displayName: String, val renderOrder: Int) {
  SPEAKER_CONES("Speaker Cone Response", 1),
  SPEAKER_RINGS("Speaker Light Rings", 2),
  MAIN_SCREEN("Main Screen Visualizer", 3),
  HARDWARE_METERS("Built-in Hardware Meters", 4),
  CASSETTE_REELS("Cassette Reels", 5),
  VU_NEEDLE("VU Needle", 6),
  POWER_LEDS("Power LEDs", 7),
  PROGRESS_BAR("Progress Bar", 8),
  MUSIC_NOTES("Music-Note Particles", 9),
  METADATA_TYPE("Title & Artist Metadata", 10),
  CUSTOM_DECALS("Custom Decal Badges", 11),
  POST_PROCESSING("Global Post-Processing", 12)
}

data class LayerConfig(
  val layerId: StudioLayerId,
  val visible: Boolean = true,
  val locked: Boolean = false,
  val opacity: Float = 1f,
  val customColorHex: String? = null
)

enum class StudioAccentPreset(val id: String, val label: String, val hex: String) {
  ELECTRIC_CYAN("cyan", "Electric Cyan", "#00E5FF"),
  TUNGSTEN_AMBER("amber", "Tungsten Amber", "#FFB000"),
  SYNTH_VIOLET("violet", "Synth Violet", "#B84DFF"),
  TELEMETRY_LIME("lime", "Telemetry Lime", "#10E88A"),
  WARM_ANALOG("analog", "Warm Analog", "#FF6E40")
}

data class GradientStop(val position: Float, val colorHex: String, val opacity: Float = 1f)

data class ColorLabConfig(
  val globalAccentHex: String = "#00E5FF",
  val accentLocked: Boolean = false,
  val artworkSwatches: List<String> = emptyList(),
  val userPaletteSlots: List<String> = listOf("#00E5FF", "#FFB000", "#10E88A", "#B84DFF", "#FF2E93"),
  val backgroundTintHex: String = "#06090F",
  val glowColorHex: String = "#00E5FF",
  val peakColorHex: String = "#FF3B5C",
  val gradientStops: List<GradientStop> = listOf(
    GradientStop(0f, "#00E5FF", 1f),
    GradientStop(1f, "#10E88A", 1f)
  )
)

enum class FrequencyScale(val label: String) {
  LOGARITHMIC("Logarithmic"),
  LINEAR("Linear")
}

enum class StereoLayoutMode(val label: String) {
  STEREO_SPLIT("Split L/R"),
  MIRRORED("Mirrored"),
  MONO_SUM("Mono Sum"),
  INDEPENDENT("Independent")
}

data class SpectrumConfig(
  val density: Float = 0.65f,
  val frequencyScale: FrequencyScale = FrequencyScale.LOGARITHMIC,
  val lowFreqHz: Int = 24,
  val highFreqHz: Int = 18000,
  val gain: Float = 1.0f,
  val attack: Float = 0.72f,
  val decay: Float = 0.58f,
  val smoothing: Float = 0.35f,
  val peakHoldMs: Int = 420,
  val peakFallSpeed: Float = 0.45f,
  val stereoLayout: StereoLayoutMode = StereoLayoutMode.STEREO_SPLIT,
  val showDbGrid: Boolean = true
)

data class SpeakerPhysicsConfig(
  val bassSensitivity: Float = 1.0f,
  val coneDisplacement: Float = 1.0f,
  val transientPunch: Float = 1.0f,
  val ringSize: Float = 1.0f,
  val ringLifetime: Float = 0.85f,
  val ringGlow: Float = 0.9f,
  val linkLeftRight: Boolean = true,
  val idleMotion: Boolean = true
)

enum class AudioSignalSource(val label: String, val explanation: String) {
  SUB_BASS("Sub-Bass (20–60 Hz)", "Deep kick & sub energy"),
  BASS("Bass (60–250 Hz)", "Punchy low-end warmth"),
  LOW_MID("Low-Mid (250–1 kHz)", "Vocals, snare body & synth"),
  HIGH_MID("High-Mid (1–6 kHz)", "Lead presence & harmonics"),
  TREBLE("Treble (6–20 kHz)", "Hi-hats, shimmer & air"),
  FULL_SPECTRUM("Full Spectrum Energy", "Overall broadband loudness"),
  LEFT_RMS("Left Channel RMS", "Left stereo average level"),
  RIGHT_RMS("Right Channel RMS", "Right stereo average level"),
  PEAK_LEVEL("Stereo Peak Level", "Instantaneous signal ceiling"),
  TRANSIENT_FLUX("Spectral Flux / Transient", "Sharp drum & beat onsets"),
  PLAYBACK_PROGRESS("Playback Progress", "Normalized track position")
}

enum class VisualTargetProperty(val label: String) {
  SPEAKER_DISPLACEMENT("Speaker Cone Displacement"),
  SPEAKER_RING_BURST("Speaker Light Ring Burst"),
  EQ_BAR_HEIGHT("Screen Visualizer Height"),
  PARTICLE_SPAWN("Music Note Particle Spawn"),
  VU_NEEDLE_SWING("Analog VU Needle Swing"),
  POWER_LED_PULSE("Power LED Pulse"),
  GLOW_INTENSITY("Global Bloom & Glow"),
  REEL_SPEED("Cassette Reel Spin")
}

enum class ReactivityCurve(val label: String) {
  LINEAR("Linear"),
  SOFT("Soft"),
  HARD("Hard"),
  EXPONENTIAL("Exponential"),
  LOGARITHMIC("Logarithmic")
}

data class ReactivityMapping(
  val id: String,
  val source: AudioSignalSource,
  val target: VisualTargetProperty,
  val sensitivity: Float = 1.0f,
  val minOutput: Float = 0.0f,
  val maxOutput: Float = 1.0f,
  val smoothing: Float = 0.35f,
  val inverted: Boolean = false,
  val curve: ReactivityCurve = ReactivityCurve.LINEAR
)

data class MotionFxConfig(
  val intensity: Float = 1.0f,
  val animationSpeed: Float = 1.0f,
  val damping: Float = 0.5f,
  val particleCount: Float = 0.65f,
  val particleSize: Float = 1.0f,
  val bloom: Float = 0.72f,
  val glow: Float = 0.68f,
  val scanlines: Float = 0.25f,
  val phosphorPersistence: Float = 0.4f,
  val crtCurvature: Float = 0.12f,
  val grain: Float = 0.08f,
  val vignette: Float = 0.2f,
  val chromaticAberration: Float = 0.1f,
  val pixelation: Float = 0f,
  val reflection: Float = 0.3f,
  val bypassPostFx: Boolean = false,
  val idleAnimation: Boolean = true,
  val reducedMotion: Boolean = false
)

enum class MetadataFontChoice(val label: String) {
  SPACE_GROTESK("Space Grotesk"),
  JETBRAINS_MONO("JetBrains Mono"),
  SYSTEM_SANS("System Sans")
}

enum class MetadataAlignment(val label: String) {
  LEFT("Left"),
  CENTER("Center"),
  RIGHT("Right")
}

data class MetadataTypeConfig(
  val showTitle: Boolean = true,
  val showArtist: Boolean = true,
  val showTelemetryOverlay: Boolean = false,
  val showTimeProgress: Boolean = true,
  val fontChoice: MetadataFontChoice = MetadataFontChoice.SPACE_GROTESK,
  val titleScale: Float = 1.05f,
  val artistScale: Float = 0.9f,
  val letterSpacing: Float = 0.04f,
  val alignment: MetadataAlignment = MetadataAlignment.LEFT,
  val plateOpacity: Float = 0.45f
)

enum class PreviewQualityTier(val label: String, val scalePercent: Int, val bloomFactor: Float) {
  ECO("Eco", 50, 0.5f),
  BALANCED("Balanced", 75, 0.85f),
  STUDIO("Studio", 100, 1.0f),
  ULTRA("Ultra", 135, 1.25f),
  CUSTOM("Custom", 100, 1.0f)
}

data class VisualLabConfig(
  val themeId: String = "02",
  val perRegionThemes: Map<String, String> = emptyMap(),
  val colorLab: ColorLabConfig = ColorLabConfig(),
  val layers: List<LayerConfig> = StudioLayerId.entries.map { LayerConfig(it) },
  val spectrum: SpectrumConfig = SpectrumConfig(),
  val speakerPhysics: SpeakerPhysicsConfig = SpeakerPhysicsConfig(),
  val reactivityMappings: List<ReactivityMapping> = defaultReactivityMappings(),
  val motionFx: MotionFxConfig = MotionFxConfig(),
  val metadataType: MetadataTypeConfig = MetadataTypeConfig(),
  val qualityTier: PreviewQualityTier = PreviewQualityTier.STUDIO,
  val customQualityPercent: Int = 100
) {
  fun effectiveRenderScale(): Float =
    (if (qualityTier == PreviewQualityTier.CUSTOM) customQualityPercent else qualityTier.scalePercent)
      .coerceIn(35, 150) / 100f

  companion object {
    fun defaultReactivityMappings(): List<ReactivityMapping> = listOf(
      ReactivityMapping("map_speaker", AudioSignalSource.SUB_BASS, VisualTargetProperty.SPEAKER_DISPLACEMENT, 1.1f),
      ReactivityMapping("map_rings", AudioSignalSource.TRANSIENT_FLUX, VisualTargetProperty.SPEAKER_RING_BURST, 1.0f),
      ReactivityMapping("map_eq", AudioSignalSource.FULL_SPECTRUM, VisualTargetProperty.EQ_BAR_HEIGHT, 1.0f),
      ReactivityMapping("map_notes", AudioSignalSource.TRANSIENT_FLUX, VisualTargetProperty.PARTICLE_SPAWN, 0.9f),
      ReactivityMapping("map_vu", AudioSignalSource.LEFT_RMS, VisualTargetProperty.VU_NEEDLE_SWING, 1.0f),
      ReactivityMapping("map_led", AudioSignalSource.PEAK_LEVEL, VisualTargetProperty.POWER_LED_PULSE, 0.95f)
    )
  }
}

data class VisualizerPreset(
  val schemaVersion: Int = PRESET_SCHEMA_VERSION,
  val id: String,
  val name: String,
  val isFavorite: Boolean = false,
  val isBuiltIn: Boolean = false,
  val createdAt: Long,
  val updatedAt: Long,
  val config: VisualLabConfig,
  val pinLayerOrder: List<String> = emptyList()
)

enum class DecalPresetStyle(val label: String, val defaultText: String) {
  REC("REC", "REC ●"),
  BASS_BOOST("BASS BOOST", "BASS BOOST"),
  STEREO("STEREO", "STEREO HI-FI"),
  DOLBY_NR("DOLBY NR", "DOLBY NR"),
  POWER("POWER", "POWER ON"),
  CUSTOM("CUSTOM", "BOXVISION")
}

data class HardwareDecal(
  val id: String,
  val style: DecalPresetStyle,
  val text: String,
  val x: Float = 500f,
  val y: Float = 260f,
  val scale: Float = 1.0f,
  val colorHex: String = "#00E5FF",
  val glowEnabled: Boolean = true
)

enum class ExportResolution(val label: String, val shortEdge: Int) {
  R720P("720p HD", 720),
  R1080P("1080p FHD", 1080),
  R1440P("1440p QHD", 1440),
  R4K("4K UHD", 2160)
}

enum class ExportAspectRatio(val label: String, val w: Int, val h: Int) {
  RATIO_9_16("9:16 Vertical", 9, 16),
  RATIO_16_9("16:9 Widescreen", 16, 9),
  RATIO_1_1("1:1 Square", 1, 1),
  RATIO_4_5("4:5 Social", 4, 5)
}

enum class ExportFramingMode(val label: String) {
  FIT("Fit"),
  FILL("Fill"),
  CUSTOM("Custom")
}

enum class VideoCodecOption(val label: String, val mimeType: String) {
  AVC("H.264 / AVC", "video/avc"),
  HEVC("H.265 / HEVC", "video/hevc")
}

enum class ExportPresetIntent(val label: String, val subtitle: String) {
  SOCIAL_VERTICAL("Social Vertical", "1080p · 9:16 · 60 fps · 30 Mbps"),
  WIDE_VIDEO("Wide Video", "1080p · 16:9 · 60 fps · 30 Mbps"),
  SQUARE("Square Post", "1080p · 1:1 · 30 fps · 20 Mbps"),
  HIGH_QUALITY("High Quality", "1440p · 9:16 · 60 fps · HEVC 45 Mbps")
}

data class ExportConfiguration(
  val resolution: ExportResolution = ExportResolution.R1080P,
  val aspectRatio: ExportAspectRatio = ExportAspectRatio.RATIO_9_16,
  val framingMode: ExportFramingMode = ExportFramingMode.FIT,
  val customPanX: Float = 0f,
  val customPanY: Float = 0f,
  val customZoom: Float = 1f,
  val fps: Int = 60,
  val codec: VideoCodecOption = VideoCodecOption.AVC,
  val videoBitrateMbps: Int = 30,
  val audioBitrateKbps: Int = 256
) {
  fun outputDimensions(): Pair<Int, Int> {
    val shortEdge = resolution.shortEdge
    val rawW: Int
    val rawH: Int
    if (aspectRatio.w <= aspectRatio.h) {
      rawW = shortEdge
      rawH = (shortEdge * aspectRatio.h.toFloat() / aspectRatio.w.toFloat()).toInt()
    } else {
      rawH = shortEdge
      rawW = (shortEdge * aspectRatio.w.toFloat() / aspectRatio.h.toFloat()).toInt()
    }
    // Align to 16-pixel macroblock boundary for MediaCodec hardware encoders
    val alignedW = ((rawW + 8) / 16) * 16
    val alignedH = ((rawH + 8) / 16) * 16
    return alignedW to alignedH
  }

  fun estimateFileSizeBytes(durationMs: Long): Long {
    val sec = (durationMs.coerceAtLeast(1000L)) / 1000.0
    val totalBitsPerSec = (videoBitrateMbps * 1_000_000.0) + (audioBitrateKbps * 1_000.0)
    return ((totalBitsPerSec * sec) / 8.0).toLong()
  }
}

enum class MediaSourceType {
  DEMO_RESOURCE,
  FILE_PATH,
  CONTENT_URI,
  MISSING
}

data class AudioMetadata(
  val title: String = "Untitled Track",
  val artist: String = "Unknown Artist",
  val album: String = "",
  val durationMs: Long = 0L,
  val sampleRate: Int = 44100,
  val channels: Int = 2,
  val mimeType: String = "audio/wav"
)

data class BoxVisionProject(
  val schemaVersion: Int = PROJECT_SCHEMA_VERSION,
  val id: String,
  val name: String,
  val isDemo: Boolean = false,
  val imageSourceType: MediaSourceType = MediaSourceType.DEMO_RESOURCE,
  val imagePathOrUri: String = "demo_boombox",
  val imageWidth: Int = 900,
  val imageHeight: Int = 1200,
  val exifOrientation: Int = 1,
  val audioSourceType: MediaSourceType = MediaSourceType.DEMO_RESOURCE,
  val audioPathOrUri: String = "demo_groove",
  val audioMetadata: AudioMetadata = AudioMetadata(),
  val trimStartMs: Long = 0L,
  val trimEndMs: Long = 0L,
  val loopEnabled: Boolean = true,
  val calibration: CalibrationData = CalibrationData(),
  val visualConfig: VisualLabConfig = VisualLabConfig(),
  val decals: List<HardwareDecal> = emptyList(),
  val exportConfig: ExportConfiguration = ExportConfiguration(),
  val createdAt: Long,
  val updatedAt: Long
) {
  fun effectiveDurationMs(): Long {
    val total = audioMetadata.durationMs.coerceAtLeast(0L)
    if (total == 0L) return 0L
    val end = if (trimEndMs <= 0L || trimEndMs > total) total else trimEndMs
    val start = trimStartMs.coerceIn(0L, (end - 500L).coerceAtLeast(0L))
    return (end - start).coerceAtLeast(0L)
  }
}
