package com.tushick.boxvision

import com.tushick.boxvision.core.model.*
import com.tushick.boxvision.core.persistence.DemoProjectFactory
import com.tushick.boxvision.core.persistence.ProjectSerializer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BoxVisionModelsAndMigrationTest {

  @Test
  fun `catalog contains all 18 visualizer themes`() {
    assertEquals(18, VisualizerCatalog.themes.size)
    assertEquals("01", VisualizerCatalog.themes.first().id)
    assertEquals("18", VisualizerCatalog.themes.last().id)
  }

  @Test
  fun `all 14 pin types enforce cap of 4 extra pins`() {
    assertEquals(14, PinType.entries.size)
    val base = DemoProjectFactory.defaultStarterCalibration()
    val extras = (1..4).map { idx ->
      CalibrationPin(
        id = "extra_led_$idx",
        type = PinType.POWER_LED,
        label = "LED $idx",
        isPrimary = false,
        geometry = PinGeometry.Anchor(100f * idx, 200f)
      )
    }
    val atCap = base.copy(pins = base.pins + extras)
    assertEquals(4, atCap.extraCountFor(PinType.POWER_LED))
    assertFalse(atCap.canAddPin(PinType.POWER_LED))
    assertTrue(atCap.canAddPin(PinType.VU_METER))
    assertTrue(atCap.canAddPin(PinType.TRACK_TITLE))
    assertTrue(atCap.canAddPin(PinType.ARTIST))
    assertTrue(atCap.canAddPin(PinType.METADATA_CARD))
  }

  @Test
  fun `quad convexity detects bowtie and accepts valid quad`() {
    val valid = PinGeometry.Quad(
      topLeft = NormalizedPoint(200f, 300f),
      topRight = NormalizedPoint(800f, 320f),
      bottomRight = NormalizedPoint(780f, 540f),
      bottomLeft = NormalizedPoint(220f, 530f)
    )
    assertTrue(valid.isConvex())

    val bowtie = PinGeometry.Quad(
      topLeft = NormalizedPoint(200f, 300f),
      topRight = NormalizedPoint(800f, 540f),
      bottomRight = NormalizedPoint(800f, 320f),
      bottomLeft = NormalizedPoint(220f, 530f)
    )
    assertFalse(bowtie.isConvex())
  }

  @Test
  fun `project v2 round trip serialization preserves calibration and visual lab`() {
    val demo = DemoProjectFactory.createDemoProject().copy(
      decals = listOf(HardwareDecal("d1", DecalPresetStyle.REC, "REC ●", 420f, 250f))
    )
    val json = ProjectSerializer.serializeProject(demo)
    val parsed = ProjectSerializer.deserializeProject(json)
    assertEquals(demo.id, parsed.id)
    assertEquals(demo.name, parsed.name)
    assertEquals(demo.calibration.pins.size, parsed.calibration.pins.size)
    assertEquals(demo.visualConfig.themeId, parsed.visualConfig.themeId)
    assertEquals(1, parsed.decals.size)
  }

  @Test
  fun `legacy v1 Boombox Kit project JSON migrates cleanly to BoxVision v2`() {
    val legacyJson = """
      {
        "schemaVersion": 1,
        "id": "legacy_123",
        "title": "Boombox Kit Test",
        "themeId": "13",
        "accentColorHex": "#FFB000",
        "accentLocked": true,
        "trackTitle": "Retro Groove",
        "durationMs": 45000,
        "calibration": {
          "disableRightSpeaker": true,
          "screenQuad": {
            "topLeft": {"x": 300, "y": 350},
            "topRight": {"x": 700, "y": 350},
            "bottomRight": {"x": 700, "y": 500},
            "bottomLeft": {"x": 300, "y": 500}
          },
          "leftSpeaker": {"cx": 200, "cy": 600, "radius": 115}
        }
      }
    """.trimIndent()

    val migrated = ProjectSerializer.deserializeProject(legacyJson)
    assertEquals(PROJECT_SCHEMA_VERSION, migrated.schemaVersion)
    assertEquals("BoxVision Test", migrated.name)
    assertEquals("13", migrated.visualConfig.themeId)
    assertEquals("#FFB000", migrated.visualConfig.colorLab.globalAccentHex)
    assertTrue(migrated.visualConfig.colorLab.accentLocked)
    assertTrue(migrated.calibration.disableRightSpeaker)
    assertEquals(2, migrated.calibration.pins.size)
  }

  @Test
  fun `export dimensions align to 16px macroblocks and size estimate scales`() {
    val cfg = ExportConfiguration(
      resolution = ExportResolution.R1080P,
      aspectRatio = ExportAspectRatio.RATIO_9_16,
      videoBitrateMbps = 30,
      audioBitrateKbps = 256
    )
    val (w, h) = cfg.outputDimensions()
    assertEquals(0, w % 16)
    assertEquals(0, h % 16)
    assertTrue(h > w)
    assertTrue(cfg.estimateFileSizeBytes(12_000L) > 30_000_000L)
  }

  @Test
  fun `calibration layer reordering preserves pin geometry themes and handles boundaries`() {
    val cal = DemoProjectFactory.createDemoProject().calibration
    val originalIds = cal.pins.map { it.id }
    val movedUp = cal.movePinBy("screen_primary", -1)
    assertEquals(originalIds.size - 2, movedUp.pins.indexOfFirst { it.id == "screen_primary" })

    // Coordinates, lock, opacity, and type are untouched by layer move
    val originalScreen = cal.pins.first { it.id == "screen_primary" }
    val movedScreen = movedUp.pins.first { it.id == "screen_primary" }
    assertEquals(originalScreen.geometry, movedScreen.geometry)
    assertEquals(originalScreen.opacity, movedScreen.opacity, 0.0001f)
    assertEquals(originalScreen.locked, movedScreen.locked)

    // Clamping at boundaries is a safe no-op when already at front or back
    assertEquals(cal, cal.movePinBy(originalIds.first(), -1))
    assertEquals(cal, cal.movePinBy(originalIds.last(), 1))

    // Moving front-most pin to the bottom places it at lastIndex
    val toBack = cal.reorderPin(0, cal.pins.lastIndex)
    assertEquals(originalIds.first(), toBack.pins.last().id)

    // applyLayerOrder prioritizes specified IDs and keeps unmentioned pins in relative order
    val reordered = cal.applyLayerOrder(listOf("screen_primary", "progress_1"))
    assertEquals("screen_primary", reordered.pins[0].id)
    assertEquals("progress_1", reordered.pins[1].id)
    assertEquals(cal.pins.size, reordered.pins.size)
  }

  @Test
  fun `project and preset serializer preserve pin layer z-order`() {
    val base = DemoProjectFactory.createDemoProject()
    val reorderedCal = base.calibration.reorderPin(base.calibration.pins.lastIndex, 0)
    val projectJson = ProjectSerializer.serializeProject(base.copy(calibration = reorderedCal))
    val parsedProject = ProjectSerializer.deserializeProject(projectJson)
    assertEquals(reorderedCal.pins.map { it.id }, parsedProject.calibration.pins.map { it.id })

    val preset = VisualizerPreset(
      id = "preset_layers_test",
      name = "Layered Stack",
      createdAt = 1000L,
      updatedAt = 2000L,
      config = base.visualConfig,
      pinLayerOrder = reorderedCal.pins.map { it.id }
    )
    val presetJson = ProjectSerializer.serializePreset(preset)
    val parsedPreset = ProjectSerializer.deserializePreset(presetJson)
    assertEquals(preset.pinLayerOrder, parsedPreset.pinLayerOrder)
  }
}
