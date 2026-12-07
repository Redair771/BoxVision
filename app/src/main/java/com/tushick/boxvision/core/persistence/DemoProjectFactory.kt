package com.tushick.boxvision.core.persistence

import com.tushick.boxvision.core.model.*

object DemoProjectFactory {
  const val DEMO_PROJECT_ID = "demo_boxvision_studio_v1"

  fun createDemoProject(now: Long = System.currentTimeMillis()): BoxVisionProject {
    val pins = listOf(
      CalibrationPin(
        id = "notes_1",
        type = PinType.NOTES,
        label = "Music Notes FX",
        isPrimary = false,
        geometry = PinGeometry.Circle(centerX = 500f, centerY = 310f, radius = 92f)
      ),
      CalibrationPin(
        id = "led_power",
        type = PinType.POWER_LED,
        label = "Power LED",
        isPrimary = false,
        geometry = PinGeometry.Anchor(centerX = 178f, centerY = 344f, radius = 18f)
      ),
      CalibrationPin(
        id = "progress_1",
        type = PinType.PROGRESS,
        label = "Progress Strip",
        isPrimary = false,
        geometry = PinGeometry.Quad(
          topLeft = NormalizedPoint(354f, 522f),
          topRight = NormalizedPoint(652f, 522f),
          bottomRight = NormalizedPoint(652f, 544f),
          bottomLeft = NormalizedPoint(354f, 544f)
        )
      ),
      CalibrationPin(
        id = "vu_main",
        type = PinType.VU_METER,
        label = "Analog VU Meter",
        isPrimary = false,
        geometry = PinGeometry.Anchor(centerX = 625f, centerY = 622f, radius = 42f)
      ),
      CalibrationPin(
        id = "reel_l",
        type = PinType.REEL,
        label = "Cassette Reel L",
        isPrimary = false,
        geometry = PinGeometry.Anchor(centerX = 408f, centerY = 608f, radius = 26f)
      ),
      CalibrationPin(
        id = "reel_r",
        type = PinType.REEL,
        label = "Cassette Reel R",
        isPrimary = false,
        geometry = PinGeometry.Anchor(centerX = 504f, centerY = 608f, radius = 26f)
      ),
      CalibrationPin(
        id = "speaker_l",
        type = PinType.SPEAKER,
        label = "Speaker L",
        isPrimary = true,
        geometry = PinGeometry.Circle(centerX = 182f, centerY = 562f, radius = 126f)
      ),
      CalibrationPin(
        id = "speaker_r",
        type = PinType.SPEAKER,
        label = "Speaker R",
        isPrimary = true,
        geometry = PinGeometry.Circle(centerX = 820f, centerY = 562f, radius = 126f)
      ),
      CalibrationPin(
        id = "screen_primary",
        type = PinType.SCREEN,
        label = "Main VFD Screen",
        isPrimary = true,
        geometry = PinGeometry.Quad(
          topLeft = NormalizedPoint(348f, 424f),
          topRight = NormalizedPoint(658f, 424f),
          bottomRight = NormalizedPoint(658f, 518f),
          bottomLeft = NormalizedPoint(348f, 518f)
        )
      )
    )

    return BoxVisionProject(
      schemaVersion = PROJECT_SCHEMA_VERSION,
      id = DEMO_PROJECT_ID,
      name = "Studio Deck — Demo Groove",
      isDemo = true,
      imageSourceType = MediaSourceType.DEMO_RESOURCE,
      imagePathOrUri = "demo_boombox",
      imageWidth = 900,
      imageHeight = 1200,
      exifOrientation = 1,
      audioSourceType = MediaSourceType.DEMO_RESOURCE,
      audioPathOrUri = "demo_groove",
      audioMetadata = AudioMetadata(
        title = "Sunset Groove (116 BPM)",
        artist = "BoxVision Studio Demo",
        album = "BoxVision Sessions · Vol. 1",
        durationMs = 12_000L,
        sampleRate = 44100,
        channels = 2,
        mimeType = "audio/wav"
      ),
      trimStartMs = 0L,
      trimEndMs = 12_000L,
      loopEnabled = true,
      calibration = CalibrationData(
        deviceProfile = DeviceProfile.STEREO_BOOMBOX,
        disableRightSpeaker = false,
        sourceWidth = 900,
        sourceHeight = 1200,
        pins = pins
      ),
      visualConfig = VisualLabConfig(
        themeId = "02",
        colorLab = ColorLabConfig(
          globalAccentHex = "#00E5FF",
          accentLocked = false,
          artworkSwatches = listOf("#00E5FF", "#16202C", "#425264", "#9FB4C8", "#FFB000", "#10E88A")
        )
      ),
      decals = listOf(
        HardwareDecal(
          id = "decal_stereo",
          style = DecalPresetStyle.STEREO,
          text = "STEREO HI-FI",
          x = 500f,
          y = 290f,
          scale = 0.9f,
          colorHex = "#00E5FF",
          glowEnabled = true
        )
      ),
      exportConfig = ExportConfiguration(),
      createdAt = now,
      updatedAt = now
    )
  }

  fun defaultStarterCalibration(width: Int = 1000, height: Int = 1000): CalibrationData =
    CalibrationData(
      deviceProfile = DeviceProfile.STEREO_BOOMBOX,
      disableRightSpeaker = false,
      sourceWidth = width,
      sourceHeight = height,
      pins = listOf(
        CalibrationPin(
          id = "screen_primary",
          type = PinType.SCREEN,
          label = "Main Screen",
          isPrimary = true,
          geometry = PinGeometry.Quad(
            topLeft = NormalizedPoint(320f, 360f),
            topRight = NormalizedPoint(680f, 360f),
            bottomRight = NormalizedPoint(680f, 520f),
            bottomLeft = NormalizedPoint(320f, 520f)
          )
        ),
        CalibrationPin(
          id = "speaker_l",
          type = PinType.SPEAKER,
          label = "Speaker L",
          isPrimary = true,
          geometry = PinGeometry.Circle(200f, 560f, 120f)
        ),
        CalibrationPin(
          id = "speaker_r",
          type = PinType.SPEAKER,
          label = "Speaker R",
          isPrimary = true,
          geometry = PinGeometry.Circle(800f, 560f, 120f)
        )
      )
    )
}
