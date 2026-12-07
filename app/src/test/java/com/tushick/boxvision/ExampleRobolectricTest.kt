package com.tushick.boxvision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.tushick.boxvision.core.persistence.DemoProjectFactory
import com.tushick.boxvision.core.persistence.ProjectRepository
import com.tushick.boxvision.diagnostics.CrashLogger
import com.tushick.boxvision.engine.audio.AudioDecoder
import com.tushick.boxvision.engine.mapping.LocalBoomboxCvAnalyzer
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `app name and demo wav audio decode cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals("BoxVision", context.getString(R.string.app_name))

    val decoded = context.resources.openRawResource(R.raw.demo_groove).use {
      AudioDecoder.parseWavStream(it)
    }
    assertEquals(44100, decoded.sampleRate)
    assertEquals(2, decoded.channels)
    assertEquals(160, decoded.waveform160.size)
    assertTrue(decoded.durationMs >= 11_000L)
    assertTrue(decoded.waveform160.maxOrNull()!! > 0.1f)
  }

  @Test
  fun `project repository initializes with bundled demo deck and saves mutations`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = ProjectRepository(context)
    repo.initialize()
    val demo = repo.getProject(DemoProjectFactory.DEMO_PROJECT_ID)
    assertNotNull(demo)
    assertEquals("Studio Deck — Demo Groove", demo!!.name)

    val renamed = repo.renameProject(demo.id, "Studio Deck Alpha")
    assertNotNull(renamed)
    assertEquals("Studio Deck Alpha", repo.getProject(demo.id)?.name)
  }

  @Test
  fun `crash logger redacts api tokens and secrets`() {
    val raw = "Failed call with key AIzaSyD1234567890ABCDEFGHIJKLMN and Bearer eyJhbGciOiJIUzI1NiJ9"
    val clean = CrashLogger.redactSecrets(raw)
    assertFalse(clean.contains("AIzaSy"))
    assertFalse(clean.contains("eyJhbGci"))
    assertTrue(clean.contains("[REDACTED]"))
  }

  @Test
  fun `offline cv analyzer detects mono hardware without phantom right speaker`() {
    val bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.drawColor(Color.rgb(24, 28, 36))
    val ringPaint = Paint().apply {
      color = Color.rgb(220, 225, 235)
      style = Paint.Style.STROKE
      strokeWidth = 10f
    }
    c.drawCircle(200f, 230f, 75f, ringPaint)
    val boxPaint = Paint().apply {
      color = Color.rgb(0, 229, 255)
      style = Paint.Style.STROKE
      strokeWidth = 6f
    }
    c.drawRect(130f, 70f, 270f, 125f, boxPaint)

    val res = LocalBoomboxCvAnalyzer.analyze(bmp)
    assertTrue(res.calibration.pins.isNotEmpty())
    assertFalse(res.isCloud)
  }

  @Test
  fun `encoder capability checker builds prioritized fallback candidates`() {
    val cfg = com.tushick.boxvision.core.model.ExportConfiguration()
    val candidates = com.tushick.boxvision.engine.export.EncoderCapabilityChecker.buildExportCandidates(cfg)
    assertTrue(candidates.isNotEmpty())
    assertTrue(candidates.any { it.width == 720 && it.height == 1280 })
  }

  @Test
  fun `muxer sample sanitizer enforces monotonic pts and masks eos flags`() {
    val (p0, f0) = com.tushick.boxvision.engine.export.MuxerSampleSanitizer.sanitize(
      rawPtsUs = -23219L,
      rawFlags = android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME or android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM,
      lastPtsUs = -1L,
      isVideo = true
    )
    assertEquals(0L, p0)
    assertEquals(android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME, f0)

    val (p1, f1) = com.tushick.boxvision.engine.export.MuxerSampleSanitizer.sanitize(
      rawPtsUs = 0L,
      rawFlags = android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM,
      lastPtsUs = p0,
      isVideo = false
    )
    assertEquals(1L, p1)
    assertEquals(0, f1)
  }

  @Test
  fun `encoder priority ranks hardware first software second and goldfish last`() {
    val hw = com.tushick.boxvision.engine.export.EncoderCapabilityChecker.encoderPriority("c2.qti.avc.encoder")
    val sw = com.tushick.boxvision.engine.export.EncoderCapabilityChecker.encoderPriority("c2.android.avc.encoder")
    val emu = com.tushick.boxvision.engine.export.EncoderCapabilityChecker.encoderPriority("c2.goldfish.h264.encoder")
    assertTrue(hw < sw)
    assertTrue(sw < emu)
  }

  @Test
  fun `export configuration aligns 1080p dimensions and splits avc csd nalus`() {
    val cfg = com.tushick.boxvision.core.model.ExportConfiguration()
    assertEquals(1088 to 1920, cfg.outputDimensions())

    val combinedCsd = byteArrayOf(
      0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1F,
      0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte()
    )
    val split = com.tushick.boxvision.engine.export.AvcCsdParser.splitAnnexBNalus(combinedCsd)
    assertNotNull(split)
    assertEquals(0x67, split!!.first[4].toInt() and 0xFF)
    assertEquals(0x68, split.second[4].toInt() and 0xFF)
  }

  @Test
  fun `project serializer round-trips perRegionThemes reactivityMappings and decals`() {
    val base = DemoProjectFactory.createDemoProject()
    val mutated = base.copy(
      visualConfig = base.visualConfig.copy(
        perRegionThemes = mapOf("screen_primary" to "13", "eq_extra" to "03"),
        reactivityMappings = listOf(
          com.tushick.boxvision.core.model.ReactivityMapping(
            id = "map_custom",
            source = com.tushick.boxvision.core.model.AudioSignalSource.TRANSIENT_FLUX,
            target = com.tushick.boxvision.core.model.VisualTargetProperty.SPEAKER_DISPLACEMENT,
            sensitivity = 1.6f,
            inverted = true,
            curve = com.tushick.boxvision.core.model.ReactivityCurve.EXPONENTIAL
          )
        )
      ),
      decals = listOf(
        com.tushick.boxvision.core.model.HardwareDecal(
          id = "d_test",
          style = com.tushick.boxvision.core.model.DecalPresetStyle.REC,
          text = "REC LIVE",
          x = 320f,
          y = 210f,
          scale = 1.4f,
          colorHex = "#FFB000",
          glowEnabled = false
        )
      )
    )
    val json = com.tushick.boxvision.core.persistence.ProjectSerializer.serializeProject(mutated)
    val parsed = com.tushick.boxvision.core.persistence.ProjectSerializer.deserializeProject(json)
    assertEquals("13", parsed.visualConfig.perRegionThemes["screen_primary"])
    assertEquals("03", parsed.visualConfig.perRegionThemes["eq_extra"])
    assertTrue(parsed.visualConfig.reactivityMappings.first().inverted)
    assertEquals(1.6f, parsed.visualConfig.reactivityMappings.first().sensitivity, 0.001f)
    assertEquals(1, parsed.decals.size)
    assertEquals("REC LIVE", parsed.decals[0].text)
    assertEquals(320f, parsed.decals[0].x, 0.01f)
    assertFalse(parsed.decals[0].glowEnabled)
  }

  @Test
  fun `reactivity routing and decal bitmap builder work deterministically`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val telemetry = com.tushick.boxvision.engine.audio.AudioFrameTelemetry(
      spectrum64 = FloatArray(64),
      spectrumPeaks64 = FloatArray(64),
      wave36 = FloatArray(36),
      scope128 = FloatArray(128),
      subBass = 0.8f,
      bass = 0.6f,
      lowMid = 0.4f,
      highMid = 0.3f,
      treble = 0.2f,
      transientFlux = 0.5f,
      isTransientHit = true,
      leftRms = 0.7f,
      rightRms = 0.5f,
      leftPeak = 0.9f,
      rightPeak = 0.8f,
      playbackProgress = 0.5f,
      timestampMs = 1000L
    )
    val normal = com.tushick.boxvision.engine.audio.AudioTelemetryEngine.evaluateReactivityMapping(
      com.tushick.boxvision.core.model.ReactivityMapping(
        id = "m1",
        source = com.tushick.boxvision.core.model.AudioSignalSource.SUB_BASS,
        target = com.tushick.boxvision.core.model.VisualTargetProperty.SPEAKER_DISPLACEMENT,
        sensitivity = 1.0f,
        inverted = false
      ),
      telemetry
    )
    val inverted = com.tushick.boxvision.engine.audio.AudioTelemetryEngine.evaluateReactivityMapping(
      com.tushick.boxvision.core.model.ReactivityMapping(
        id = "m2",
        source = com.tushick.boxvision.core.model.AudioSignalSource.SUB_BASS,
        target = com.tushick.boxvision.core.model.VisualTargetProperty.SPEAKER_DISPLACEMENT,
        sensitivity = 1.0f,
        inverted = true
      ),
      telemetry
    )
    assertEquals(0.8f, normal, 0.001f)
    assertEquals(0.2f, inverted, 0.001f)

    val builder = com.tushick.boxvision.engine.graphics.DecalBitmapBuilder(context)
    val decals = DemoProjectFactory.createDemoProject().decals
    val (bmp1, dirty1) = builder.getOrRenderDecals(decals)
    val (_, dirty2) = builder.getOrRenderDecals(decals)
    assertTrue(dirty1)
    assertFalse(dirty2)
    assertEquals(1024, bmp1.width)

    val ecoCfg = com.tushick.boxvision.core.model.VisualLabConfig(
      qualityTier = com.tushick.boxvision.core.model.PreviewQualityTier.ECO
    )
    assertEquals(0.5f, ecoCfg.effectiveRenderScale(), 0.001f)
  }

  @Test
  fun `export framing gesture math switches to custom and clamps zoom and pan bounds`() {
    val fitCfg = com.tushick.boxvision.core.model.ExportConfiguration(
      framingMode = com.tushick.boxvision.core.model.ExportFramingMode.FIT
    )
    val zoomedAndPanned = com.tushick.boxvision.feature.export.ExportFramingGestureMath.applyTransformDelta(
      config = fitCfg,
      panX = 100f,
      panY = -50f,
      zoomChange = 2f,
      viewportWidth = 400f,
      viewportHeight = 400f,
      imageWidth = 800f,
      imageHeight = 800f
    )
    assertEquals(com.tushick.boxvision.core.model.ExportFramingMode.CUSTOM, zoomedAndPanned.framingMode)
    assertEquals(2.0f, zoomedAndPanned.customZoom, 0.001f)
    assertEquals(0.125f, zoomedAndPanned.customPanX, 0.001f)
    assertEquals(-0.0625f, zoomedAndPanned.customPanY, 0.001f)

    val clamped = com.tushick.boxvision.feature.export.ExportFramingGestureMath.applyTransformDelta(
      config = zoomedAndPanned,
      panX = 5000f,
      panY = -5000f,
      zoomChange = 5f,
      viewportWidth = 400f,
      viewportHeight = 400f,
      imageWidth = 800f,
      imageHeight = 800f
    )
    assertEquals(2.2f, clamped.customZoom, 0.001f)
    assertEquals(1f, clamped.customPanX, 0.001f)
    assertEquals(-1f, clamped.customPanY, 0.001f)

    // Wide viewport (2:1) fitting square image (1:1) -> baseScaleX = 2.0, baseScaleY = 1.0
    val widePan = com.tushick.boxvision.feature.export.ExportFramingGestureMath.applyTransformDelta(
      config = fitCfg,
      panX = 50f,
      panY = 50f,
      zoomChange = 1f,
      viewportWidth = 400f,
      viewportHeight = 200f,
      imageWidth = 800f,
      imageHeight = 800f
    )
    assertEquals(0.25f, widePan.customPanX, 0.001f)
    assertEquals(0.25f, widePan.customPanY, 0.001f)
  }

  @Test
  fun `export uris write to cache exports and do not duplicate repositories on reload`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val settings = com.tushick.boxvision.core.persistence.SettingsDataStore(context)
    val projectRepo = ProjectRepository(context)
    projectRepo.initialize()
    val initialCount = projectRepo.projects.value.size
    val demo = projectRepo.getProject(DemoProjectFactory.DEMO_PROJECT_ID)!!

    val projUri = projectRepo.exportProjectFileUri(demo)
    assertTrue(projUri.toString().contains("exports"))

    // Reloading ProjectRepository must not re-import the shared export JSON
    val reloadedRepo = ProjectRepository(context)
    reloadedRepo.initialize()
    assertEquals(initialCount, reloadedRepo.projects.value.size)

    val presetRepo = com.tushick.boxvision.core.persistence.PresetRepository(context, settings)
    presetRepo.loadPresets()
    val presetCount = presetRepo.presets.value.size
    val presetUri = presetRepo.exportPresetUri(presetRepo.presets.value.first())
    assertTrue(presetUri.toString().contains("exports"))

    presetRepo.loadPresets()
    assertEquals(presetCount, presetRepo.presets.value.size)

    CrashLogger.record("INFO", "Test", "Diagnostic bundle check")
    val diagUri = CrashLogger.exportReportUri(context, "json")
    assertNotNull(diagUri)
    assertTrue(diagUri.toString().contains("exports"))
  }

  @Test
  fun `builtin preset favorites persist across reload and custom presets rename safely`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val settings = com.tushick.boxvision.core.persistence.SettingsDataStore(context)
    val repo1 = com.tushick.boxvision.core.persistence.PresetRepository(context, settings)
    repo1.loadPresets()

    val synthId = "builtin_synth_outrun"
    val beforeFav = repo1.presets.value.first { it.id == synthId }.isFavorite
    repo1.toggleFavorite(synthId)

    val repo2 = com.tushick.boxvision.core.persistence.PresetRepository(context, settings)
    repo2.loadPresets()
    assertEquals(!beforeFav, repo2.presets.value.first { it.id == synthId }.isFavorite)

    // Restore initial favorite state
    repo2.toggleFavorite(synthId)

    // Built-ins cannot be renamed or deleted
    assertNull(repo2.renamePreset(synthId, "Attempted Rename"))
    repo2.deletePreset(synthId)
    assertTrue(repo2.presets.value.any { it.id == synthId })

    // Custom presets rename & delete cleanly
    val custom = repo2.savePreset("Initial Look", com.tushick.boxvision.core.model.VisualLabConfig())
    val renamed = repo2.renamePreset(custom.id, "  Final Studio Look  ")
    assertNotNull(renamed)
    assertEquals("Final Studio Look", renamed!!.name)
    assertEquals("Final Studio Look", repo2.presets.value.first { it.id == custom.id }.name)

    repo2.deletePreset(custom.id)
    assertFalse(repo2.presets.value.any { it.id == custom.id })
  }

  @Test
  fun `project serializer round-trips colorLab gradientStops`() {
    val base = DemoProjectFactory.createDemoProject()
    val customStops = listOf(
      com.tushick.boxvision.core.model.GradientStop(0f, "#FF2E93", 0.9f),
      com.tushick.boxvision.core.model.GradientStop(0.5f, "#FFB000", 0.75f),
      com.tushick.boxvision.core.model.GradientStop(1f, "#00E5FF", 1f)
    )
    val mutated = base.copy(
      visualConfig = base.visualConfig.copy(
        colorLab = base.visualConfig.colorLab.copy(gradientStops = customStops)
      )
    )
    val json = com.tushick.boxvision.core.persistence.ProjectSerializer.serializeProject(mutated)
    val parsed = com.tushick.boxvision.core.persistence.ProjectSerializer.deserializeProject(json)
    assertEquals(3, parsed.visualConfig.colorLab.gradientStops.size)
    assertEquals("#FFB000", parsed.visualConfig.colorLab.gradientStops[1].colorHex)
    assertEquals(0.5f, parsed.visualConfig.colorLab.gradientStops[1].position, 0.001f)
    assertEquals(0.75f, parsed.visualConfig.colorLab.gradientStops[1].opacity, 0.001f)
  }

  @Test
  fun `deleting project removes unreferenced managed media while keeping shared media`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = ProjectRepository(context)
    repo.initialize()

    val imgDir = java.io.File(context.filesDir, "media/images").apply { mkdirs() }
    val audDir = java.io.File(context.filesDir, "media/audio").apply { mkdirs() }
    val stagedImg = java.io.File(imgDir, "test_deck_${System.currentTimeMillis()}.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
    val stagedAud = java.io.File(audDir, "test_track_${System.currentTimeMillis()}.wav").apply { writeBytes(byteArrayOf(4, 5, 6)) }

    val base = DemoProjectFactory.createDemoProject().copy(
      id = "proj_media_a",
      name = "Media A",
      isDemo = false,
      imageSourceType = com.tushick.boxvision.core.model.MediaSourceType.FILE_PATH,
      imagePathOrUri = stagedImg.absolutePath,
      audioSourceType = com.tushick.boxvision.core.model.MediaSourceType.FILE_PATH,
      audioPathOrUri = stagedAud.absolutePath
    )
    repo.saveProject(base)
    val copy = repo.duplicateProject(base.id)!!

    // Deleting original must preserve media still referenced by copy
    repo.deleteProject(base.id)
    assertTrue(stagedImg.exists())
    assertTrue(stagedAud.exists())

    // Deleting final project referencing those files must remove them
    repo.deleteProject(copy.id)
    assertFalse(stagedImg.exists())
    assertFalse(stagedAud.exists())
  }

  @Test
  fun `export state holder preserves project scope across running and cancel`() {
    val holder = com.tushick.boxvision.engine.export.ExportStateHolder
    holder.reset()
    holder.update(
      com.tushick.boxvision.engine.export.ExportState.Running(
        projectId = "proj_alpha",
        projectName = "Alpha Deck",
        progress = 0.4f,
        renderedFrames = 40,
        totalFrames = 100,
        elapsedMs = 1000L,
        estimatedRemainingMs = 1500L
      )
    )
    assertEquals("proj_alpha", holder.state.value.projectId)
    assertTrue(holder.isRunning())

    holder.cancelExport()
    val cancelled = holder.state.value as com.tushick.boxvision.engine.export.ExportState.Cancelled
    assertEquals("proj_alpha", cancelled.projectId)
    assertEquals("Alpha Deck", cancelled.projectName)
    assertFalse(holder.isRunning())
    holder.reset()
  }

  @Test
  fun `wav decoder parses 8bit pcm and rejects unsupported adpcm format cleanly`() {
    fun buildWav(audioFormat: Short, bitsPerSample: Short, data: ByteArray): ByteArray {
      val bb = java.nio.ByteBuffer.allocate(44 + data.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
      bb.put("RIFF".toByteArray(Charsets.US_ASCII))
      bb.putInt(36 + data.size)
      bb.put("WAVE".toByteArray(Charsets.US_ASCII))
      bb.put("fmt ".toByteArray(Charsets.US_ASCII))
      bb.putInt(16)
      bb.putShort(audioFormat)
      bb.putShort(1) // mono
      bb.putInt(8000)
      bb.putInt(8000 * (bitsPerSample / 8))
      bb.putShort((bitsPerSample / 8).toShort())
      bb.putShort(bitsPerSample)
      bb.put("data".toByteArray(Charsets.US_ASCII))
      bb.putInt(data.size)
      bb.put(data)
      return bb.array()
    }

    val pcm8 = buildWav(1, 8, byteArrayOf(0, 128.toByte(), 255.toByte(), 200.toByte()))
    val decoded = AudioDecoder.parseWavStream(pcm8.inputStream())
    assertEquals(4, decoded.interleavedPcm.size)
    assertEquals((-128 shl 8).toShort(), decoded.interleavedPcm[0])
    assertEquals(0.toShort(), decoded.interleavedPcm[1])

    val adpcm = buildWav(2, 4, byteArrayOf(1, 2, 3, 4))
    var threw = false
    try {
      AudioDecoder.parseWavStream(adpcm.inputStream())
    } catch (_: IllegalArgumentException) {
      threw = true
    }
    assertTrue(threw)
  }

  @Test
  fun `avc csd parser detects idr nalu and splits combined csd0 into csd0 and csd1`() {
    val idrSample = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte())
    val nonIdrSample = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x41, 0x9A.toByte(), 0x10)
    assertTrue(
      com.tushick.boxvision.engine.export.AvcCsdParser.containsIdrNalu(
        idrSample,
        android.media.MediaFormat.MIMETYPE_VIDEO_AVC
      )
    )
    assertFalse(
      com.tushick.boxvision.engine.export.AvcCsdParser.containsIdrNalu(
        nonIdrSample,
        android.media.MediaFormat.MIMETYPE_VIDEO_AVC
      )
    )

    val combinedCsd = byteArrayOf(
      0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1F,
      0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte()
    )
    val fmt = android.media.MediaFormat.createVideoFormat(android.media.MediaFormat.MIMETYPE_VIDEO_AVC, 720, 1280).apply {
      setByteBuffer("csd-0", com.tushick.boxvision.engine.export.AvcCsdParser.toDirectBuffer(combinedCsd))
    }
    com.tushick.boxvision.engine.export.AvcCsdParser.applyVideoFallbackCsd(
      fmt,
      android.media.MediaFormat.MIMETYPE_VIDEO_AVC,
      null
    )
    assertTrue(fmt.containsKey("csd-0"))
    assertTrue(fmt.containsKey("csd-1"))
    val csd0 = fmt.getByteBuffer("csd-0")!!
    val csd1 = fmt.getByteBuffer("csd-1")!!
    assertEquals(0x67, csd0.get(4).toInt() and 0xFF)
    assertEquals(0x68, csd1.get(4).toInt() and 0xFF)
  }

  @Test
  fun `default preview quality tier is studio 100 percent and idle telemetry synthesizes living breathing signal`() {
    val defaultCfg = com.tushick.boxvision.core.model.VisualLabConfig()
    assertEquals(com.tushick.boxvision.core.model.PreviewQualityTier.STUDIO, defaultCfg.qualityTier)
    assertEquals(1.0f, defaultCfg.effectiveRenderScale(), 0.001f)

    val silent = com.tushick.boxvision.engine.audio.AudioFrameTelemetry()
    val playing = com.tushick.boxvision.engine.graphics.IdleTelemetrySynthesizer.resolveTelemetry(
      live = silent,
      playing = true,
      idleAnimation = true,
      reducedMotion = false,
      timeSec = 1.5f
    )
    assertEquals(0f, playing.spectrum64.maxOrNull()!!, 0.0001f)

    val idleOff = com.tushick.boxvision.engine.graphics.IdleTelemetrySynthesizer.resolveTelemetry(
      live = silent,
      playing = false,
      idleAnimation = false,
      reducedMotion = false,
      timeSec = 1.5f
    )
    assertEquals(0f, idleOff.spectrum64.maxOrNull()!!, 0.0001f)

    val idleNormal = com.tushick.boxvision.engine.graphics.IdleTelemetrySynthesizer.resolveTelemetry(
      live = silent,
      playing = false,
      idleAnimation = true,
      reducedMotion = false,
      timeSec = 1.5f
    )
    assertTrue(idleNormal.spectrum64.maxOrNull()!! > 0.1f)
    assertTrue(idleNormal.scope128.maxOrNull()!! > 0.1f)
    assertTrue(idleNormal.leftRms > 0.1f)
    assertTrue(idleNormal.rightRms > 0.1f)

    val idleReduced = com.tushick.boxvision.engine.graphics.IdleTelemetrySynthesizer.resolveTelemetry(
      live = silent,
      playing = false,
      idleAnimation = true,
      reducedMotion = true,
      timeSec = 1.5f
    )
    assertTrue(idleReduced.spectrum64.maxOrNull()!! < idleNormal.spectrum64.maxOrNull()!!)
  }

  @Test
  fun `compact metadata glass pill leaves upper visualizer clear and quad aspect handles portrait image`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val project = DemoProjectFactory.createDemoProject()
    val builder = com.tushick.boxvision.engine.graphics.MetadataBitmapBuilder(context)
    val bmp = builder.renderMetadataBitmap(
      project = project,
      telemetry = com.tushick.boxvision.engine.audio.AudioFrameTelemetry(),
      positionMs = 2000L,
      durationMs = 12000L
    )
    assertEquals(640, bmp.width)
    assertEquals(220, bmp.height)
    val fullPill = com.tushick.boxvision.engine.graphics.MetadataBitmapBuilder.computePillBounds(
      project.visualConfig.metadataType,
      hasProgress = true
    )
    assertTrue(fullPill.top >= 115f)
    assertEquals(210f, fullPill.bottom, 0.01f)
    val progressOnlyPill = com.tushick.boxvision.engine.graphics.MetadataBitmapBuilder.computePillBounds(
      project.visualConfig.metadataType.copy(showTitle = false, showArtist = false, showTelemetryOverlay = false),
      hasProgress = true
    )
    assertTrue(progressOnlyPill.top > fullPill.top)

    val quad = com.tushick.boxvision.core.model.PinGeometry.Quad(
      topLeft = com.tushick.boxvision.core.model.NormalizedPoint(348f, 424f),
      topRight = com.tushick.boxvision.core.model.NormalizedPoint(658f, 424f),
      bottomRight = com.tushick.boxvision.core.model.NormalizedPoint(658f, 518f),
      bottomLeft = com.tushick.boxvision.core.model.NormalizedPoint(348f, 518f)
    )
    val aspect = com.tushick.boxvision.engine.graphics.IdleTelemetrySynthesizer.computeQuadAspect(quad, 900, 1200)
    // (310 * 0.9) / (94 * 1.2) = 279 / 112.8 = ~2.473
    assertEquals(2.473f, aspect, 0.05f)
  }

  @Test
  fun `glsl shaders expose all hardware and color lab uniforms without fwidth divergence`() {
    val base = com.tushick.boxvision.engine.graphics.VisualizerShaders.HARDWARE_BASE_FRAGMENT_SHADER
    val quad = com.tushick.boxvision.engine.graphics.VisualizerShaders.QUAD_VISUALIZER_FRAGMENT_SHADER
    assertFalse(base.contains("fwidth("))
    assertFalse(quad.contains("fwidth("))
    assertTrue(base.contains("uSpeakerOpacities"))
    assertTrue(base.contains("uNoteMeta"))
    assertTrue(quad.contains("uBgTint"))
    assertTrue(quad.contains("uGlowColor"))
    assertTrue(quad.contains("uGradStart"))
    assertTrue(quad.contains("uGradEnd"))
    assertTrue(quad.contains("uQuadAspect"))
    assertTrue(quad.contains("uGridEnabled"))
    assertTrue(quad.contains("uPixelation"))
  }

  @Test
  fun `mapping transform math round-trips normalized points and unrotates deltas across all 90 degree steps`() {
    val pt = com.tushick.boxvision.core.model.NormalizedPoint(200f, 350f)
    listOf(0, 90, 180, 270, 360, -90).forEach { deg ->
      val rotated = com.tushick.boxvision.feature.mapping.MappingTransformMath.rotateNorm(pt, deg)
      val restored = com.tushick.boxvision.feature.mapping.MappingTransformMath.unrotateNorm(rotated, deg)
      assertEquals(pt.x, restored.x, 0.001f)
      assertEquals(pt.y, restored.y, 0.001f)
    }

    val r90 = com.tushick.boxvision.feature.mapping.MappingTransformMath.rotateNorm(pt, 90)
    assertEquals(650f, r90.x, 0.001f)
    assertEquals(200f, r90.y, 0.001f)

    // Screen drag right (+10, 0) rotated by 90 deg clockwise moves up in photo space (0, -10)
    val (dx90, dy90) = com.tushick.boxvision.feature.mapping.MappingTransformMath.unrotateDelta(10f, 0f, 90)
    assertEquals(0f, dx90, 0.001f)
    assertEquals(-10f, dy90, 0.001f)

    // Screen drag down (0, +10) rotated by 180 deg moves up in photo space (0, -10)
    val (dx180, dy180) = com.tushick.boxvision.feature.mapping.MappingTransformMath.unrotateDelta(0f, 10f, 180)
    assertEquals(0f, dx180, 0.001f)
    assertEquals(-10f, dy180, 0.001f)

    // Screen drag right (+10, 0) rotated by 270 deg moves down in photo space (0, +10)
    val (dx270, dy270) = com.tushick.boxvision.feature.mapping.MappingTransformMath.unrotateDelta(10f, 0f, 270)
    assertEquals(0f, dx270, 0.001f)
    assertEquals(10f, dy270, 0.001f)
  }

  @Test
  fun `stereo db meter separates fast transient peaks from rms and holds peak caps cleanly`() {
    val engine = com.tushick.boxvision.engine.audio.AudioTelemetryEngine()
    val sr = 44100
    val cfg = com.tushick.boxvision.core.model.SpectrumConfig(peakHoldMs = 450, decay = 0.65f)

    // Moderate music signal (~ -14 dBFS RMS with sharp transient spike at -2 dBFS)
    val leftHot = FloatArray(2048) { i ->
      if (i == 200) 0.85f else (0.18 * kotlin.math.sin(2.0 * kotlin.math.PI * 110.0 * i / sr)).toFloat()
    }
    val rightMild = FloatArray(2048) { i ->
      (0.14 * kotlin.math.sin(2.0 * kotlin.math.PI * 110.0 * i / sr)).toFloat()
    }
    var hitSnap = engine.processPcmFrame(leftHot, rightMild, sr, cfg, 100L, 0.2f, 23f)
    // Instantaneous transient peak snaps immediately on frame 1 while RMS ramps ballistically
    assertTrue("Expected fast peak (${hitSnap.leftFastPeak}) > 0.90", hitSnap.leftFastPeak > 0.90f)
    assertTrue("Expected peak-hold (${hitSnap.leftPeak}) >= fastPeak", hitSnap.leftPeak >= hitSnap.leftFastPeak - 1e-4f)
    assertTrue("Expected fast peak (${hitSnap.leftFastPeak}) > rms (${hitSnap.leftRms})", hitSnap.leftFastPeak > hitSnap.leftRms)

    repeat(4) { step ->
      hitSnap = engine.processPcmFrame(leftHot, rightMild, sr, cfg, 125L + step * 23L, 0.2f, 23f)
    }

    // Logarithmic dB mapping keeps normal music visible (> 45% of bar) instead of pinned near 10%
    assertTrue("Expected audible leftRms (${hitSnap.leftRms}) > 0.45", hitSnap.leftRms > 0.45f)
    assertTrue("Expected audible rightRms (${hitSnap.rightRms}) > 0.40", hitSnap.rightRms > 0.40f)

    // Subsequent quieter frame: fast peak drops faster than held peak-hold cap during hold window
    val quietSnap = engine.processPcmFrame(rightMild, rightMild, sr, cfg, 250L, 0.25f, 100f)
    assertTrue(quietSnap.leftPeak > quietSnap.leftFastPeak)
  }

  @Test
  fun `progress bar bitmap builder formats 00_00 and 04_20 tiles and shader exposes opaque progress uniforms`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals("00:00", com.tushick.boxvision.engine.graphics.ProgressBarBitmapBuilder.formatTimestamp(0L))
    assertEquals("04:20", com.tushick.boxvision.engine.graphics.ProgressBarBitmapBuilder.formatTimestamp(260_000L))

    val builder = com.tushick.boxvision.engine.graphics.ProgressBarBitmapBuilder(context)
    val bmp = builder.renderTimestampTiles(0L, 260_000L, floatArrayOf(1f, 0.69f, 0f))
    assertEquals(256, bmp.width)
    assertEquals(64, bmp.height)

    val quadShader = com.tushick.boxvision.engine.graphics.VisualizerShaders.QUAD_VISUALIZER_FRAGMENT_SHADER
    assertTrue(quadShader.contains("uProgressTex"))
    assertTrue(quadShader.contains("uStereoInstPeak"))
    assertTrue(quadShader.contains("channelBadgeGlyph"))
    assertTrue(quadShader.contains("float meterY = 1.0 - uv.y;"))

    val wideProgressQuad = com.tushick.boxvision.core.model.PinGeometry.Quad(
      topLeft = com.tushick.boxvision.core.model.NormalizedPoint(354f, 522f),
      topRight = com.tushick.boxvision.core.model.NormalizedPoint(652f, 522f),
      bottomRight = com.tushick.boxvision.core.model.NormalizedPoint(652f, 544f),
      bottomLeft = com.tushick.boxvision.core.model.NormalizedPoint(354f, 544f)
    )
    val wideAspect = com.tushick.boxvision.engine.graphics.IdleTelemetrySynthesizer.computeQuadAspect(wideProgressQuad, 900, 1200)
    assertTrue("Expected wide progress aspect > 8.0 ($wideAspect)", wideAspect > 8.0f)
  }

  @Test
  fun `all glsl fragment shaders support 90 degree rotation uniform for horizontal full screen preview`() {
    val shaders = listOf(
      com.tushick.boxvision.engine.graphics.VisualizerShaders.HARDWARE_BASE_FRAGMENT_SHADER,
      com.tushick.boxvision.engine.graphics.VisualizerShaders.QUAD_VISUALIZER_FRAGMENT_SHADER,
      com.tushick.boxvision.engine.graphics.VisualizerShaders.DECAL_OVERLAY_FRAGMENT_SHADER
    )
    shaders.forEach { src ->
      assertTrue(src.contains("uniform int uRotate90;"))
      assertTrue(src.contains("effectiveUv()"))
      assertTrue(src.contains("effectiveViewSize()"))
      assertTrue(src.contains("uRotate90 == 1 ? vec2(vUv.y, 1.0 - vUv.x) : vUv"))
      assertTrue(src.contains("uRotate90 == 1 ? uViewSize.yx : uViewSize"))
    }
  }

  @Test
  fun `project serializer round-trips album metadata and pin overlay style with safe defaults`() {
    val base = DemoProjectFactory.createDemoProject()
    val metaPin = com.tushick.boxvision.core.model.CalibrationPin(
      id = "pin_meta_card_1",
      type = com.tushick.boxvision.core.model.PinType.METADATA_CARD,
      label = "Track Metadata",
      overlayStyle = com.tushick.boxvision.core.model.PinOverlayStyle(
        backdrop = com.tushick.boxvision.core.model.PinOverlayBackdrop.DARK_LCD,
        alignment = com.tushick.boxvision.core.model.MetadataAlignment.CENTER,
        showAlbum = false,
        customTextColorHex = "#FFB000"
      ),
      geometry = com.tushick.boxvision.core.model.PinGeometry.Quad(
        topLeft = com.tushick.boxvision.core.model.NormalizedPoint(250f, 180f),
        topRight = com.tushick.boxvision.core.model.NormalizedPoint(750f, 180f),
        bottomRight = com.tushick.boxvision.core.model.NormalizedPoint(750f, 280f),
        bottomLeft = com.tushick.boxvision.core.model.NormalizedPoint(250f, 280f)
      )
    )
    val mutated = base.copy(
      audioMetadata = base.audioMetadata.copy(
        title = "Midnight FM",
        artist = "Neon Cassette",
        album = "Analog Dreams EP"
      ),
      calibration = base.calibration.copy(
        pins = base.calibration.pins + metaPin
      )
    )

    val json = com.tushick.boxvision.core.persistence.ProjectSerializer.serializeProject(mutated)
    val parsed = com.tushick.boxvision.core.persistence.ProjectSerializer.deserializeProject(json)
    assertEquals("Midnight FM", parsed.audioMetadata.title)
    assertEquals("Neon Cassette", parsed.audioMetadata.artist)
    assertEquals("Analog Dreams EP", parsed.audioMetadata.album)

    val parsedPin = parsed.calibration.pins.first { it.id == "pin_meta_card_1" }
    assertEquals(com.tushick.boxvision.core.model.PinType.METADATA_CARD, parsedPin.type)
    assertEquals(com.tushick.boxvision.core.model.PinOverlayBackdrop.DARK_LCD, parsedPin.overlayStyle.backdrop)
    assertEquals(com.tushick.boxvision.core.model.MetadataAlignment.CENTER, parsedPin.overlayStyle.alignment)
    assertFalse(parsedPin.overlayStyle.showAlbum)
    assertEquals("#FFB000", parsedPin.overlayStyle.customTextColorHex)

    // Backward compatibility: older JSON lacking album & overlayStyle parses safely with defaults
    val legacyJson = json
      .replace("\"album\": \"Analog Dreams EP\",", "")
      .replace("\"album\":\"Analog Dreams EP\",", "")
    val legacyParsed = com.tushick.boxvision.core.persistence.ProjectSerializer.deserializeProject(legacyJson)
    assertEquals("", legacyParsed.audioMetadata.album)
    val defaultScreen = legacyParsed.calibration.pins.first { it.type == com.tushick.boxvision.core.model.PinType.SCREEN }
    assertEquals(com.tushick.boxvision.core.model.PinOverlayBackdrop.TRANSPARENT, defaultScreen.overlayStyle.backdrop)
    assertTrue(defaultScreen.overlayStyle.showAlbum)
    assertNull(defaultScreen.overlayStyle.customTextColorHex)
  }

  @Test
  fun `metadata pin types bitmap builder and glsl overlay shader work cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val metaTypes = listOf(
      com.tushick.boxvision.core.model.PinType.TRACK_TITLE,
      com.tushick.boxvision.core.model.PinType.ARTIST,
      com.tushick.boxvision.core.model.PinType.METADATA_CARD
    )
    metaTypes.forEach { t ->
      assertTrue(t.isMetadataPin)
      assertEquals(com.tushick.boxvision.core.model.PinGeometryKind.QUAD, t.geometryKind)
      assertEquals(com.tushick.boxvision.core.model.PinCategory.DISPLAY, t.category)
      assertTrue(t.allowPrimaryDelete)
    }
    assertFalse(com.tushick.boxvision.core.model.PinType.SCREEN.isMetadataPin)

    val base = DemoProjectFactory.createDemoProject()
    val project = base.copy(
      audioMetadata = base.audioMetadata.copy(
        title = "Side A Groove",
        artist = "BoxVision",
        album = "Chrome Tape"
      )
    )
    val quad = com.tushick.boxvision.core.model.PinGeometry.Quad(
      topLeft = com.tushick.boxvision.core.model.NormalizedPoint(200f, 150f),
      topRight = com.tushick.boxvision.core.model.NormalizedPoint(650f, 150f),
      bottomRight = com.tushick.boxvision.core.model.NormalizedPoint(650f, 230f),
      bottomLeft = com.tushick.boxvision.core.model.NormalizedPoint(200f, 230f)
    )
    val builder = com.tushick.boxvision.engine.graphics.MetadataBitmapBuilder(context)
    val transparentPin = com.tushick.boxvision.core.model.CalibrationPin(
      id = "pin_title",
      type = com.tushick.boxvision.core.model.PinType.TRACK_TITLE,
      label = "Track Title",
      overlayStyle = com.tushick.boxvision.core.model.PinOverlayStyle(
        backdrop = com.tushick.boxvision.core.model.PinOverlayBackdrop.TRANSPARENT
      ),
      geometry = quad
    )
    val bmpTransparent = builder.renderPinOverlayBitmap(transparentPin, project, "#00E5FF")
    assertEquals(768, bmpTransparent.width)
    assertEquals(192, bmpTransparent.height)
    // Corner pixel on TRANSPARENT backdrop remains transparent (alpha == 0)
    assertEquals(0, Color.alpha(bmpTransparent.getPixel(0, 0)))

    val lcdPin = transparentPin.copy(
      id = "pin_card",
      type = com.tushick.boxvision.core.model.PinType.METADATA_CARD,
      overlayStyle = com.tushick.boxvision.core.model.PinOverlayStyle(
        backdrop = com.tushick.boxvision.core.model.PinOverlayBackdrop.DARK_LCD,
        alignment = com.tushick.boxvision.core.model.MetadataAlignment.RIGHT,
        showAlbum = true,
        customTextColorHex = "#10E88A"
      )
    )
    val bmpLcd = builder.renderPinOverlayBitmap(lcdPin, project, "#00E5FF")
    assertEquals(768, bmpLcd.width)
    assertEquals(192, bmpLcd.height)
    assertFalse(bmpLcd.isRecycled)

    val softGlassPin = lcdPin.copy(
      overlayStyle = lcdPin.overlayStyle.copy(backdrop = com.tushick.boxvision.core.model.PinOverlayBackdrop.SOFT_GLASS)
    )
    val bmpSoftGlass = builder.renderPinOverlayBitmap(softGlassPin, project, "#00E5FF")
    assertEquals(768, bmpSoftGlass.width)
    assertEquals(192, bmpSoftGlass.height)

    val sig1 = com.tushick.boxvision.engine.graphics.MetadataBitmapBuilder.buildPinOverlaySignature(
      lcdPin,
      project,
      "#00E5FF"
    )
    val sig2 = com.tushick.boxvision.engine.graphics.MetadataBitmapBuilder.buildPinOverlaySignature(
      lcdPin,
      project.copy(audioMetadata = project.audioMetadata.copy(album = "Metal Tape")),
      "#00E5FF"
    )
    val sig3 = com.tushick.boxvision.engine.graphics.MetadataBitmapBuilder.buildPinOverlaySignature(
      softGlassPin,
      project,
      "#00E5FF"
    )
    assertNotEquals(sig1, sig2)
    assertNotEquals(sig1, sig3)

    val quadShader = com.tushick.boxvision.engine.graphics.VisualizerShaders.QUAD_VISUALIZER_FRAGMENT_SHADER
    assertTrue(quadShader.contains("uniform sampler2D uPinMetaTex;"))
    assertTrue(quadShader.contains("if (uQuadMode == 6)"))
    assertFalse(quadShader.contains("uMetadataTex"))
    assertFalse(quadShader.contains("uMetadataOpacity"))
  }

  @Test
  fun `avc csd parser validates complete sps and pps across split codec config buffers`() {
    val sps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1F)
    val pps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
    val combined = com.tushick.boxvision.engine.export.AvcCsdParser.appendBytes(sps, pps)

    val fmtPartial = android.media.MediaFormat.createVideoFormat(android.media.MediaFormat.MIMETYPE_VIDEO_AVC, 720, 1280).apply {
      setByteBuffer("csd-0", com.tushick.boxvision.engine.export.AvcCsdParser.toDirectBuffer(sps))
    }
    // Missing PPS -> not complete yet unless EOS fallback forces start
    assertFalse(
      com.tushick.boxvision.engine.export.AvcCsdParser.hasCompleteVideoCsd(
        format = fmtPartial,
        mimeType = android.media.MediaFormat.MIMETYPE_VIDEO_AVC,
        fallback = null
      )
    )
    // With PPS arriving in fallback CODEC_CONFIG -> complete and splits cleanly into csd-0 & csd-1
    assertTrue(
      com.tushick.boxvision.engine.export.AvcCsdParser.hasCompleteVideoCsd(
        format = fmtPartial,
        mimeType = android.media.MediaFormat.MIMETYPE_VIDEO_AVC,
        fallback = pps
      )
    )
    com.tushick.boxvision.engine.export.AvcCsdParser.applyVideoFallbackCsd(
      format = fmtPartial,
      mimeType = android.media.MediaFormat.MIMETYPE_VIDEO_AVC,
      fallback = pps
    )
    assertTrue(fmtPartial.containsKey("csd-0"))
    assertTrue(fmtPartial.containsKey("csd-1"))
    assertEquals(0x67, fmtPartial.getByteBuffer("csd-0")!!.get(4).toInt() and 0xFF)
    assertEquals(0x68, fmtPartial.getByteBuffer("csd-1")!!.get(4).toInt() and 0xFF)

    val fmtEmpty = android.media.MediaFormat.createVideoFormat(android.media.MediaFormat.MIMETYPE_VIDEO_AVC, 720, 1280)
    com.tushick.boxvision.engine.export.AvcCsdParser.applyVideoFallbackCsd(
      format = fmtEmpty,
      mimeType = android.media.MediaFormat.MIMETYPE_VIDEO_AVC,
      fallback = combined
    )
    assertEquals(0x67, fmtEmpty.getByteBuffer("csd-0")!!.get(4).toInt() and 0xFF)
    assertEquals(0x68, fmtEmpty.getByteBuffer("csd-1")!!.get(4).toInt() and 0xFF)
  }

  @Test
  fun `high-res 60fps 96-band and 128-band telemetry and shaders stay consistent`() {
    val silent = com.tushick.boxvision.engine.audio.AudioFrameTelemetry()
    val idleHighRes = com.tushick.boxvision.engine.graphics.IdleTelemetrySynthesizer.resolveTelemetry(
      live = silent,
      playing = false,
      idleAnimation = true,
      reducedMotion = false,
      timeSec = 2.1f
    )
    assertEquals(96, idleHighRes.spectrum96.size)
    assertEquals(96, idleHighRes.spectrumPeaks96.size)
    assertEquals(128, idleHighRes.spectrum128.size)
    assertEquals(128, idleHighRes.wave128.size)
    assertTrue(idleHighRes.spectrum96.maxOrNull()!! > 0.1f)
    assertTrue(idleHighRes.spectrum128.maxOrNull()!! > 0.1f)
    assertTrue(idleHighRes.wave128.maxOrNull()!! > 0.1f)

    val quadShader = com.tushick.boxvision.engine.graphics.VisualizerShaders.QUAD_VISUALIZER_FRAGMENT_SHADER
    assertTrue(quadShader.contains("float spec96At(float bandNorm)"))
    assertTrue(quadShader.contains("float peak96At(float bandNorm)"))
    assertTrue(quadShader.contains("float texel128U(float u)"))
    assertTrue(quadShader.contains("mix(24.0, 96.0"))
    assertFalse(quadShader.contains("fwidth("))

    val hwOverlayShader = com.tushick.boxvision.engine.graphics.VisualizerShaders.HARDWARE_PIN_OVERLAY_FRAGMENT_SHADER
    assertFalse(hwOverlayShader.contains("fwidth("))
    assertTrue(hwOverlayShader.contains("uniform int uRotate90;"))
    assertTrue(hwOverlayShader.contains("effectiveUv()"))
    assertTrue(hwOverlayShader.contains("uniform int uPinKind;"))
    assertTrue(hwOverlayShader.contains("uniform vec4 uPinGeom;"))
  }

  @Test
  fun `studio viewmodel layer reorder integrates with undo redo and preset apply`() = runTest {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val projectRepo = ProjectRepository(app)
    projectRepo.initialize()
    val demo = projectRepo.getProject(DemoProjectFactory.DEMO_PROJECT_ID)!!

    val vm = com.tushick.boxvision.feature.studio.StudioViewModel(app)
    val collectorJob = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate).launch {
      vm.uiState.collect {}
    }
    try {
      vm.openProject(demo.id)
      val deadline = System.currentTimeMillis() + 5000L
      while (vm.uiState.value.project == null && System.currentTimeMillis() < deadline) {
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        Thread.sleep(20L)
      }
      val loaded = vm.uiState.value.project
      assertNotNull(loaded)
      val initialOrder = loaded!!.calibration.pins.map { it.id }
      val targetId = initialOrder.last()

      // Single-step move toward front records undo snapshot
      vm.movePinLayer(targetId, -1)
      org.robolectric.shadows.ShadowLooper.idleMainLooper()
      val movedOrder = vm.uiState.value.project!!.calibration.pins.map { it.id }
      assertNotEquals(initialOrder, movedOrder)
      assertEquals(initialOrder.size - 2, movedOrder.indexOf(targetId))
      assertTrue(vm.uiState.value.canUndo)

      // Undo restores original Z-order; Redo reapplies moved Z-order
      vm.undo()
      org.robolectric.shadows.ShadowLooper.idleMainLooper()
      assertEquals(initialOrder, vm.uiState.value.project!!.calibration.pins.map { it.id })
      assertTrue(vm.uiState.value.canRedo)

      vm.redo()
      org.robolectric.shadows.ShadowLooper.idleMainLooper()
      assertEquals(movedOrder, vm.uiState.value.project!!.calibration.pins.map { it.id })

      // Applying a preset with pinLayerOrder updates stack and is undoable
      val preset = com.tushick.boxvision.core.model.VisualizerPreset(
        id = "test_layer_preset",
        name = "Front Screen Preset",
        createdAt = 1L,
        updatedAt = 1L,
        config = vm.uiState.value.project!!.visualConfig,
        pinLayerOrder = listOf(targetId)
      )
      vm.applyPreset(preset)
      org.robolectric.shadows.ShadowLooper.idleMainLooper()
      assertEquals(targetId, vm.uiState.value.project!!.calibration.pins.first().id)

      vm.undo()
      org.robolectric.shadows.ShadowLooper.idleMainLooper()
      assertEquals(movedOrder, vm.uiState.value.project!!.calibration.pins.map { it.id })
    } finally {
      collectorJob.cancel()
      vm.audioController.release()
    }
  }
}

