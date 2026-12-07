package com.tushick.boxvision.core.persistence

import com.tushick.boxvision.core.model.*
import org.json.JSONArray
import org.json.JSONObject

object ProjectSerializer {

  fun serializeProject(project: BoxVisionProject): String {
    val root = JSONObject()
    root.put("schemaVersion", PROJECT_SCHEMA_VERSION)
    root.put("id", project.id)
    root.put("name", project.name)
    root.put("isDemo", project.isDemo)
    root.put("imageSourceType", project.imageSourceType.name)
    root.put("imagePathOrUri", project.imagePathOrUri)
    root.put("imageWidth", project.imageWidth)
    root.put("imageHeight", project.imageHeight)
    root.put("exifOrientation", project.exifOrientation)
    root.put("audioSourceType", project.audioSourceType.name)
    root.put("audioPathOrUri", project.audioPathOrUri)
    root.put("audioMetadata", serializeAudioMetadata(project.audioMetadata))
    root.put("trimStartMs", project.trimStartMs)
    root.put("trimEndMs", project.trimEndMs)
    root.put("loopEnabled", project.loopEnabled)
    root.put("calibration", serializeCalibration(project.calibration))
    root.put("visualConfig", serializeVisualLabConfig(project.visualConfig))
    root.put("decals", JSONArray().apply {
      project.decals.forEach { put(serializeDecal(it)) }
    })
    root.put("exportConfig", serializeExportConfig(project.exportConfig))
    root.put("createdAt", project.createdAt)
    root.put("updatedAt", project.updatedAt)
    return root.toString(2)
  }

  fun deserializeProject(rawJson: String): BoxVisionProject {
    val root = JSONObject(rawJson)
    val version = root.optInt("schemaVersion", 1)
    return if (version <= 1 && !root.has("visualConfig")) {
      migrateLegacyV1Project(root)
    } else {
      parseV2Project(root)
    }
  }

  private fun parseV2Project(root: JSONObject): BoxVisionProject {
    val audioMeta = root.optJSONObject("audioMetadata")?.let(::parseAudioMetadata) ?: AudioMetadata()
    val calibration = root.optJSONObject("calibration")?.let(::parseCalibration) ?: CalibrationData()
    val visualConfig = root.optJSONObject("visualConfig")?.let(::parseVisualLabConfig) ?: VisualLabConfig()
    val decals = mutableListOf<HardwareDecal>()
    root.optJSONArray("decals")?.let { arr ->
      for (i in 0 until arr.length()) {
        arr.optJSONObject(i)?.let { decals.add(parseDecal(it)) }
      }
    }
    val exportCfg = root.optJSONObject("exportConfig")?.let(::parseExportConfig) ?: ExportConfiguration()
    return BoxVisionProject(
      schemaVersion = PROJECT_SCHEMA_VERSION,
      id = root.getString("id"),
      name = root.optString("name", "Untitled BoxVision"),
      isDemo = root.optBoolean("isDemo", false),
      imageSourceType = enumOrDefault(root.optString("imageSourceType"), MediaSourceType.MISSING),
      imagePathOrUri = root.optString("imagePathOrUri", ""),
      imageWidth = root.optInt("imageWidth", 1000).coerceAtLeast(1),
      imageHeight = root.optInt("imageHeight", 1000).coerceAtLeast(1),
      exifOrientation = root.optInt("exifOrientation", 1),
      audioSourceType = enumOrDefault(root.optString("audioSourceType"), MediaSourceType.MISSING),
      audioPathOrUri = root.optString("audioPathOrUri", ""),
      audioMetadata = audioMeta,
      trimStartMs = root.optLong("trimStartMs", 0L).coerceAtLeast(0L),
      trimEndMs = root.optLong("trimEndMs", 0L).coerceAtLeast(0L),
      loopEnabled = root.optBoolean("loopEnabled", true),
      calibration = calibration,
      visualConfig = visualConfig,
      decals = decals,
      exportConfig = exportCfg,
      createdAt = root.optLong("createdAt", System.currentTimeMillis()),
      updatedAt = root.optLong("updatedAt", System.currentTimeMillis())
    )
  }

  /**
   * Migrates legacy Boombox Kit v1 project JSON (e.g. from com.boom.studio) into BoxVision v2
   * while preserving normalized 0..1000 geometry, theme selection, and audio trim.
   */
  private fun migrateLegacyV1Project(root: JSONObject): BoxVisionProject {
    val now = System.currentTimeMillis()
    val id = root.optString("id", "migrated_$now")
    val name = root.optString("name", root.optString("title", "Migrated Project"))
      .replace("Boombox Kit", "BoxVision")
    val pins = mutableListOf<CalibrationPin>()
    val legacyCal = root.optJSONObject("calibration") ?: root.optJSONObject("calibrationData")
    if (legacyCal != null) {
      legacyCal.optJSONObject("screenQuad")?.let { q ->
        pins.add(
          CalibrationPin(
            id = "screen_primary",
            type = PinType.SCREEN,
            label = "Main Screen",
            isPrimary = true,
            geometry = parseLegacyQuad(q)
          )
        )
      }
      legacyCal.optJSONObject("leftSpeaker")?.let { c ->
        pins.add(
          CalibrationPin(
            id = "speaker_l",
            type = PinType.SPEAKER,
            label = "Speaker L",
            isPrimary = true,
            geometry = PinGeometry.Circle(
              c.optDouble("cx", 200.0).toFloat(),
              c.optDouble("cy", 560.0).toFloat(),
              c.optDouble("radius", 120.0).toFloat()
            ).clamped()
          )
        )
      }
      legacyCal.optJSONObject("rightSpeaker")?.let { c ->
        pins.add(
          CalibrationPin(
            id = "speaker_r",
            type = PinType.SPEAKER,
            label = "Speaker R",
            isPrimary = true,
            geometry = PinGeometry.Circle(
              c.optDouble("cx", 800.0).toFloat(),
              c.optDouble("cy", 560.0).toFloat(),
              c.optDouble("radius", 120.0).toFloat()
            ).clamped()
          )
        )
      }
      legacyCal.optJSONArray("pins")?.let { arr ->
        for (i in 0 until arr.length()) {
          arr.optJSONObject(i)?.let { obj ->
            parseCalibrationPin(obj)?.let { pins.add(it) }
          }
        }
      }
    }
    val themeIdRaw = root.optString("themeId", root.optString("visualizerThemeId", "02"))
    val normalizedThemeId = themeIdRaw.padStart(2, '0').take(2)
    val accentHex = root.optString("accentColorHex", "#00E5FF")
    val accentLocked = root.optBoolean("accentLocked", false)
    val visualConfig = VisualLabConfig(
      themeId = VisualizerCatalog.findById(normalizedThemeId).id,
      colorLab = ColorLabConfig(
        globalAccentHex = accentHex,
        accentLocked = accentLocked
      ),
      motionFx = MotionFxConfig(
        intensity = root.optDouble("intensity", 1.0).toFloat().coerceIn(0.2f, 1.5f),
        bloom = root.optDouble("bloom", 0.72).toFloat().coerceIn(0f, 1.5f)
      )
    )
    val imgPath = root.optString("imagePath", root.optString("imageUri", ""))
    val audioPath = root.optString("audioPath", root.optString("audioUri", ""))
    return BoxVisionProject(
      schemaVersion = PROJECT_SCHEMA_VERSION,
      id = id,
      name = name,
      isDemo = false,
      imageSourceType = if (imgPath.isNotBlank()) MediaSourceType.FILE_PATH else MediaSourceType.MISSING,
      imagePathOrUri = imgPath,
      imageWidth = root.optInt("imageWidth", 1000).coerceAtLeast(1),
      imageHeight = root.optInt("imageHeight", 1000).coerceAtLeast(1),
      audioSourceType = if (audioPath.isNotBlank()) MediaSourceType.FILE_PATH else MediaSourceType.MISSING,
      audioPathOrUri = audioPath,
      audioMetadata = AudioMetadata(
        title = root.optString("trackTitle", "Imported Track"),
        artist = root.optString("trackArtist", "Unknown Artist"),
        durationMs = root.optLong("durationMs", 0L)
      ),
      trimStartMs = root.optLong("trimStartMs", 0L),
      trimEndMs = root.optLong("trimEndMs", 0L),
      loopEnabled = root.optBoolean("loopEnabled", true),
      calibration = CalibrationData(
        deviceProfile = enumOrDefault(legacyCal?.optString("deviceProfile"), DeviceProfile.STEREO_BOOMBOX),
        disableRightSpeaker = legacyCal?.optBoolean("disableRightSpeaker", false) ?: false,
        sourceWidth = root.optInt("imageWidth", 1000),
        sourceHeight = root.optInt("imageHeight", 1000),
        pins = pins
      ),
      visualConfig = visualConfig,
      createdAt = root.optLong("createdAt", now),
      updatedAt = now
    )
  }

  private fun parseLegacyQuad(q: JSONObject): PinGeometry.Quad {
    val tl = q.optJSONObject("topLeft")
    val tr = q.optJSONObject("topRight")
    val br = q.optJSONObject("bottomRight")
    val bl = q.optJSONObject("bottomLeft")
    return PinGeometry.Quad(
      topLeft = NormalizedPoint(tl?.optDouble("x", 350.0)?.toFloat() ?: 350f, tl?.optDouble("y", 420.0)?.toFloat() ?: 420f).clamped(),
      topRight = NormalizedPoint(tr?.optDouble("x", 650.0)?.toFloat() ?: 650f, tr?.optDouble("y", 420.0)?.toFloat() ?: 420f).clamped(),
      bottomRight = NormalizedPoint(br?.optDouble("x", 650.0)?.toFloat() ?: 650f, br?.optDouble("y", 520.0)?.toFloat() ?: 520f).clamped(),
      bottomLeft = NormalizedPoint(bl?.optDouble("x", 350.0)?.toFloat() ?: 350f, bl?.optDouble("y", 520.0)?.toFloat() ?: 520f).clamped()
    )
  }

  fun serializePreset(preset: VisualizerPreset): String {
    val obj = JSONObject()
    obj.put("schemaVersion", PRESET_SCHEMA_VERSION)
    obj.put("id", preset.id)
    obj.put("name", preset.name)
    obj.put("isFavorite", preset.isFavorite)
    obj.put("isBuiltIn", preset.isBuiltIn)
    obj.put("createdAt", preset.createdAt)
    obj.put("updatedAt", preset.updatedAt)
    obj.put("config", serializeVisualLabConfig(preset.config))
    if (preset.pinLayerOrder.isNotEmpty()) {
      obj.put("pinLayerOrder", JSONArray(preset.pinLayerOrder))
    }
    return obj.toString(2)
  }

  fun deserializePreset(rawJson: String): VisualizerPreset {
    val obj = JSONObject(rawJson)
    val now = System.currentTimeMillis()
    return VisualizerPreset(
      schemaVersion = obj.optInt("schemaVersion", PRESET_SCHEMA_VERSION),
      id = obj.optString("id", "preset_$now"),
      name = obj.optString("name", "Imported Preset"),
      isFavorite = obj.optBoolean("isFavorite", false),
      isBuiltIn = obj.optBoolean("isBuiltIn", false),
      createdAt = obj.optLong("createdAt", now),
      updatedAt = obj.optLong("updatedAt", now),
      config = obj.optJSONObject("config")?.let(::parseVisualLabConfig) ?: VisualLabConfig(),
      pinLayerOrder = jsonArrayToStrings(obj.optJSONArray("pinLayerOrder"))
    )
  }

  private fun serializeAudioMetadata(m: AudioMetadata) = JSONObject().apply {
    put("title", m.title)
    put("artist", m.artist)
    put("album", m.album)
    put("durationMs", m.durationMs)
    put("sampleRate", m.sampleRate)
    put("channels", m.channels)
    put("mimeType", m.mimeType)
  }

  private fun parseAudioMetadata(o: JSONObject) = AudioMetadata(
    title = o.optString("title", "Untitled Track"),
    artist = o.optString("artist", "Unknown Artist"),
    album = o.optString("album", ""),
    durationMs = o.optLong("durationMs", 0L),
    sampleRate = o.optInt("sampleRate", 44100),
    channels = o.optInt("channels", 2),
    mimeType = o.optString("mimeType", "audio/wav")
  )

  private fun serializeCalibration(c: CalibrationData) = JSONObject().apply {
    put("deviceProfile", c.deviceProfile.name)
    put("disableRightSpeaker", c.disableRightSpeaker)
    put("sourceWidth", c.sourceWidth)
    put("sourceHeight", c.sourceHeight)
    put("pins", JSONArray().apply { c.pins.forEach { put(serializeCalibrationPin(it)) } })
  }

  private fun parseCalibration(o: JSONObject): CalibrationData {
    val pins = mutableListOf<CalibrationPin>()
    o.optJSONArray("pins")?.let { arr ->
      for (i in 0 until arr.length()) {
        arr.optJSONObject(i)?.let(::parseCalibrationPin)?.let(pins::add)
      }
    }
    return CalibrationData(
      deviceProfile = enumOrDefault(o.optString("deviceProfile"), DeviceProfile.STEREO_BOOMBOX),
      disableRightSpeaker = o.optBoolean("disableRightSpeaker", false),
      sourceWidth = o.optInt("sourceWidth", 1000).coerceAtLeast(1),
      sourceHeight = o.optInt("sourceHeight", 1000).coerceAtLeast(1),
      pins = pins
    )
  }

  private fun serializeCalibrationPin(p: CalibrationPin) = JSONObject().apply {
    put("id", p.id)
    put("type", p.type.id)
    put("label", p.label)
    put("isPrimary", p.isPrimary)
    put("visible", p.visible)
    put("locked", p.locked)
    put("opacity", p.opacity.toDouble())
    put("confidence", p.confidence.toDouble())
    if (p.assignedThemeId != null) put("assignedThemeId", p.assignedThemeId)
    put("overlayStyle", JSONObject().apply {
      put("backdrop", p.overlayStyle.backdrop.name)
      put("alignment", p.overlayStyle.alignment.name)
      put("showAlbum", p.overlayStyle.showAlbum)
      if (p.overlayStyle.customTextColorHex != null) {
        put("customTextColorHex", p.overlayStyle.customTextColorHex)
      }
    })
    val geomObj = JSONObject()
    when (val g = p.geometry) {
      is PinGeometry.Quad -> {
        geomObj.put("kind", "QUAD")
        geomObj.put("tlX", g.topLeft.x.toDouble())
        geomObj.put("tlY", g.topLeft.y.toDouble())
        geomObj.put("trX", g.topRight.x.toDouble())
        geomObj.put("trY", g.topRight.y.toDouble())
        geomObj.put("brX", g.bottomRight.x.toDouble())
        geomObj.put("brY", g.bottomRight.y.toDouble())
        geomObj.put("blX", g.bottomLeft.x.toDouble())
        geomObj.put("blY", g.bottomLeft.y.toDouble())
      }
      is PinGeometry.Circle -> {
        geomObj.put("kind", "CIRCLE")
        geomObj.put("cx", g.centerX.toDouble())
        geomObj.put("cy", g.centerY.toDouble())
        geomObj.put("r", g.radius.toDouble())
      }
      is PinGeometry.Anchor -> {
        geomObj.put("kind", "ANCHOR")
        geomObj.put("cx", g.centerX.toDouble())
        geomObj.put("cy", g.centerY.toDouble())
        geomObj.put("r", g.radius.toDouble())
      }
    }
    put("geometry", geomObj)
  }

  private fun parseCalibrationPin(o: JSONObject): CalibrationPin? {
    val type = PinType.fromId(o.optString("type")) ?: return null
    val gObj = o.optJSONObject("geometry") ?: return null
    val geom: PinGeometry = when (gObj.optString("kind")) {
      "QUAD" -> PinGeometry.Quad(
        topLeft = NormalizedPoint(gObj.optDouble("tlX").toFloat(), gObj.optDouble("tlY").toFloat()).clamped(),
        topRight = NormalizedPoint(gObj.optDouble("trX").toFloat(), gObj.optDouble("trY").toFloat()).clamped(),
        bottomRight = NormalizedPoint(gObj.optDouble("brX").toFloat(), gObj.optDouble("brY").toFloat()).clamped(),
        bottomLeft = NormalizedPoint(gObj.optDouble("blX").toFloat(), gObj.optDouble("blY").toFloat()).clamped()
      )
      "CIRCLE" -> PinGeometry.Circle(
        gObj.optDouble("cx", 500.0).toFloat(),
        gObj.optDouble("cy", 500.0).toFloat(),
        gObj.optDouble("r", 80.0).toFloat()
      ).clamped()
      else -> PinGeometry.Anchor(
        gObj.optDouble("cx", 500.0).toFloat(),
        gObj.optDouble("cy", 500.0).toFloat(),
        gObj.optDouble("r", 24.0).toFloat()
      ).clamped()
    }
    val ovObj = o.optJSONObject("overlayStyle")
    val overlayStyle = if (ovObj != null) {
      PinOverlayStyle(
        backdrop = enumOrDefault(ovObj.optString("backdrop"), PinOverlayBackdrop.TRANSPARENT),
        alignment = enumOrDefault(ovObj.optString("alignment"), MetadataAlignment.LEFT),
        showAlbum = ovObj.optBoolean("showAlbum", true),
        customTextColorHex = ovObj.optString("customTextColorHex").takeIf { it.isNotBlank() }
      )
    } else {
      PinOverlayStyle()
    }
    return CalibrationPin(
      id = o.optString("id", "${type.id}_${System.nanoTime()}"),
      type = type,
      label = o.optString("label", type.displayName),
      isPrimary = o.optBoolean("isPrimary", false),
      visible = o.optBoolean("visible", true),
      locked = o.optBoolean("locked", false),
      opacity = o.optDouble("opacity", 1.0).toFloat().coerceIn(0f, 1f),
      confidence = o.optDouble("confidence", 1.0).toFloat().coerceIn(0f, 1f),
      assignedThemeId = o.optString("assignedThemeId").takeIf { it.isNotBlank() },
      overlayStyle = overlayStyle,
      geometry = geom
    )
  }

  private fun serializeVisualLabConfig(v: VisualLabConfig) = JSONObject().apply {
    put("themeId", v.themeId)
    put("perRegionThemes", JSONObject().apply {
      v.perRegionThemes.forEach { (k, t) -> put(k, t) }
    })
    put("colorLab", JSONObject().apply {
      put("globalAccentHex", v.colorLab.globalAccentHex)
      put("accentLocked", v.colorLab.accentLocked)
      put("artworkSwatches", JSONArray(v.colorLab.artworkSwatches))
      put("userPaletteSlots", JSONArray(v.colorLab.userPaletteSlots))
      put("backgroundTintHex", v.colorLab.backgroundTintHex)
      put("glowColorHex", v.colorLab.glowColorHex)
      put("peakColorHex", v.colorLab.peakColorHex)
      put("gradientStops", JSONArray().apply {
        v.colorLab.gradientStops.forEach { stop ->
          put(JSONObject().apply {
            put("position", stop.position.toDouble())
            put("colorHex", stop.colorHex)
            put("opacity", stop.opacity.toDouble())
          })
        }
      })
    })
    put("layers", JSONArray().apply {
      v.layers.forEach { l ->
        put(JSONObject().apply {
          put("layerId", l.layerId.name)
          put("visible", l.visible)
          put("locked", l.locked)
          put("opacity", l.opacity.toDouble())
          if (l.customColorHex != null) put("customColorHex", l.customColorHex)
        })
      }
    })
    put("spectrum", JSONObject().apply {
      put("density", v.spectrum.density.toDouble())
      put("frequencyScale", v.spectrum.frequencyScale.name)
      put("lowFreqHz", v.spectrum.lowFreqHz)
      put("highFreqHz", v.spectrum.highFreqHz)
      put("gain", v.spectrum.gain.toDouble())
      put("attack", v.spectrum.attack.toDouble())
      put("decay", v.spectrum.decay.toDouble())
      put("smoothing", v.spectrum.smoothing.toDouble())
      put("peakHoldMs", v.spectrum.peakHoldMs)
      put("peakFallSpeed", v.spectrum.peakFallSpeed.toDouble())
      put("stereoLayout", v.spectrum.stereoLayout.name)
      put("showDbGrid", v.spectrum.showDbGrid)
    })
    put("speakerPhysics", JSONObject().apply {
      put("bassSensitivity", v.speakerPhysics.bassSensitivity.toDouble())
      put("coneDisplacement", v.speakerPhysics.coneDisplacement.toDouble())
      put("transientPunch", v.speakerPhysics.transientPunch.toDouble())
      put("ringSize", v.speakerPhysics.ringSize.toDouble())
      put("ringLifetime", v.speakerPhysics.ringLifetime.toDouble())
      put("ringGlow", v.speakerPhysics.ringGlow.toDouble())
      put("linkLeftRight", v.speakerPhysics.linkLeftRight)
      put("idleMotion", v.speakerPhysics.idleMotion)
    })
    put("reactivityMappings", JSONArray().apply {
      v.reactivityMappings.forEach { m ->
        put(JSONObject().apply {
          put("id", m.id)
          put("source", m.source.name)
          put("target", m.target.name)
          put("sensitivity", m.sensitivity.toDouble())
          put("minOutput", m.minOutput.toDouble())
          put("maxOutput", m.maxOutput.toDouble())
          put("smoothing", m.smoothing.toDouble())
          put("inverted", m.inverted)
          put("curve", m.curve.name)
        })
      }
    })
    put("motionFx", JSONObject().apply {
      put("intensity", v.motionFx.intensity.toDouble())
      put("animationSpeed", v.motionFx.animationSpeed.toDouble())
      put("damping", v.motionFx.damping.toDouble())
      put("particleCount", v.motionFx.particleCount.toDouble())
      put("particleSize", v.motionFx.particleSize.toDouble())
      put("bloom", v.motionFx.bloom.toDouble())
      put("glow", v.motionFx.glow.toDouble())
      put("scanlines", v.motionFx.scanlines.toDouble())
      put("phosphorPersistence", v.motionFx.phosphorPersistence.toDouble())
      put("crtCurvature", v.motionFx.crtCurvature.toDouble())
      put("grain", v.motionFx.grain.toDouble())
      put("vignette", v.motionFx.vignette.toDouble())
      put("chromaticAberration", v.motionFx.chromaticAberration.toDouble())
      put("pixelation", v.motionFx.pixelation.toDouble())
      put("reflection", v.motionFx.reflection.toDouble())
      put("bypassPostFx", v.motionFx.bypassPostFx)
      put("idleAnimation", v.motionFx.idleAnimation)
      put("reducedMotion", v.motionFx.reducedMotion)
    })
    put("metadataType", JSONObject().apply {
      put("showTitle", v.metadataType.showTitle)
      put("showArtist", v.metadataType.showArtist)
      put("showTelemetryOverlay", v.metadataType.showTelemetryOverlay)
      put("showTimeProgress", v.metadataType.showTimeProgress)
      put("fontChoice", v.metadataType.fontChoice.name)
      put("titleScale", v.metadataType.titleScale.toDouble())
      put("artistScale", v.metadataType.artistScale.toDouble())
      put("letterSpacing", v.metadataType.letterSpacing.toDouble())
      put("alignment", v.metadataType.alignment.name)
      put("plateOpacity", v.metadataType.plateOpacity.toDouble())
    })
    put("qualityTier", v.qualityTier.name)
    put("customQualityPercent", v.customQualityPercent)
  }

  private fun parseVisualLabConfig(o: JSONObject): VisualLabConfig {
    val themeId = VisualizerCatalog.findById(o.optString("themeId", "02")).id
    val regionMap = mutableMapOf<String, String>()
    o.optJSONObject("perRegionThemes")?.let { r ->
      r.keys().forEach { key -> regionMap[key] = r.optString(key) }
    }
    val cObj = o.optJSONObject("colorLab")
    val parsedStops = mutableListOf<GradientStop>()
    cObj?.optJSONArray("gradientStops")?.let { arr ->
      for (i in 0 until arr.length()) {
        val gs = arr.optJSONObject(i) ?: continue
        parsedStops.add(
          GradientStop(
            position = gs.optDouble("position", i.toDouble()).toFloat().coerceIn(0f, 1f),
            colorHex = gs.optString("colorHex", "#00E5FF"),
            opacity = gs.optDouble("opacity", 1.0).toFloat().coerceIn(0f, 1f)
          )
        )
      }
    }
    val colorLab = if (cObj != null) {
      ColorLabConfig(
        globalAccentHex = cObj.optString("globalAccentHex", "#00E5FF"),
        accentLocked = cObj.optBoolean("accentLocked", false),
        artworkSwatches = jsonArrayToStrings(cObj.optJSONArray("artworkSwatches")),
        userPaletteSlots = jsonArrayToStrings(cObj.optJSONArray("userPaletteSlots"))
          .ifEmpty { ColorLabConfig().userPaletteSlots },
        backgroundTintHex = cObj.optString("backgroundTintHex", "#06090F"),
        glowColorHex = cObj.optString("glowColorHex", "#00E5FF"),
        peakColorHex = cObj.optString("peakColorHex", "#FF3B5C"),
        gradientStops = parsedStops.ifEmpty { ColorLabConfig().gradientStops }
      )
    } else ColorLabConfig()

    val parsedLayers = mutableMapOf<StudioLayerId, LayerConfig>()
    o.optJSONArray("layers")?.let { arr ->
      for (i in 0 until arr.length()) {
        val lo = arr.optJSONObject(i) ?: continue
        val lid = enumOrDefault(lo.optString("layerId"), StudioLayerId.MAIN_SCREEN)
        parsedLayers[lid] = LayerConfig(
          layerId = lid,
          visible = lo.optBoolean("visible", true),
          locked = lo.optBoolean("locked", false),
          opacity = lo.optDouble("opacity", 1.0).toFloat().coerceIn(0f, 1f),
          customColorHex = lo.optString("customColorHex").takeIf { it.isNotBlank() }
        )
      }
    }
    val layers = StudioLayerId.entries.map { parsedLayers[it] ?: LayerConfig(it) }

    val sObj = o.optJSONObject("spectrum")
    val spectrum = if (sObj != null) SpectrumConfig(
      density = sObj.optDouble("density", 0.65).toFloat().coerceIn(0.1f, 1f),
      frequencyScale = enumOrDefault(sObj.optString("frequencyScale"), FrequencyScale.LOGARITHMIC),
      lowFreqHz = sObj.optInt("lowFreqHz", 24).coerceIn(20, 200),
      highFreqHz = sObj.optInt("highFreqHz", 18000).coerceIn(4000, 20000),
      gain = sObj.optDouble("gain", 1.0).toFloat().coerceIn(0.2f, 2.5f),
      attack = sObj.optDouble("attack", 0.72).toFloat().coerceIn(0.05f, 1f),
      decay = sObj.optDouble("decay", 0.58).toFloat().coerceIn(0.05f, 1f),
      smoothing = sObj.optDouble("smoothing", 0.35).toFloat().coerceIn(0f, 0.95f),
      peakHoldMs = sObj.optInt("peakHoldMs", 420).coerceIn(0, 2000),
      peakFallSpeed = sObj.optDouble("peakFallSpeed", 0.45).toFloat().coerceIn(0.05f, 1f),
      stereoLayout = enumOrDefault(sObj.optString("stereoLayout"), StereoLayoutMode.STEREO_SPLIT),
      showDbGrid = sObj.optBoolean("showDbGrid", true)
    ) else SpectrumConfig()

    val spObj = o.optJSONObject("speakerPhysics")
    val speakerPhysics = if (spObj != null) SpeakerPhysicsConfig(
      bassSensitivity = spObj.optDouble("bassSensitivity", 1.0).toFloat().coerceIn(0f, 2f),
      coneDisplacement = spObj.optDouble("coneDisplacement", 1.0).toFloat().coerceIn(0f, 2f),
      transientPunch = spObj.optDouble("transientPunch", 1.0).toFloat().coerceIn(0f, 2f),
      ringSize = spObj.optDouble("ringSize", 1.0).toFloat().coerceIn(0.2f, 2f),
      ringLifetime = spObj.optDouble("ringLifetime", 0.85).toFloat().coerceIn(0.2f, 2f),
      ringGlow = spObj.optDouble("ringGlow", 0.9).toFloat().coerceIn(0f, 1.5f),
      linkLeftRight = spObj.optBoolean("linkLeftRight", true),
      idleMotion = spObj.optBoolean("idleMotion", true)
    ) else SpeakerPhysicsConfig()

    val mappings = mutableListOf<ReactivityMapping>()
    o.optJSONArray("reactivityMappings")?.let { arr ->
      for (i in 0 until arr.length()) {
        val mo = arr.optJSONObject(i) ?: continue
        mappings.add(
          ReactivityMapping(
            id = mo.optString("id", "map_$i"),
            source = enumOrDefault(mo.optString("source"), AudioSignalSource.SUB_BASS),
            target = enumOrDefault(mo.optString("target"), VisualTargetProperty.SPEAKER_DISPLACEMENT),
            sensitivity = mo.optDouble("sensitivity", 1.0).toFloat().coerceIn(0f, 2.5f),
            minOutput = mo.optDouble("minOutput", 0.0).toFloat().coerceIn(0f, 1f),
            maxOutput = mo.optDouble("maxOutput", 1.0).toFloat().coerceIn(0f, 1f),
            smoothing = mo.optDouble("smoothing", 0.35).toFloat().coerceIn(0f, 0.95f),
            inverted = mo.optBoolean("inverted", false),
            curve = enumOrDefault(mo.optString("curve"), ReactivityCurve.LINEAR)
          )
        )
      }
    }

    val mObj = o.optJSONObject("motionFx")
    val motionFx = if (mObj != null) MotionFxConfig(
      intensity = mObj.optDouble("intensity", 1.0).toFloat().coerceIn(0.2f, 1.5f),
      animationSpeed = mObj.optDouble("animationSpeed", 1.0).toFloat().coerceIn(0.25f, 2.5f),
      damping = mObj.optDouble("damping", 0.5).toFloat().coerceIn(0f, 1f),
      particleCount = mObj.optDouble("particleCount", 0.65).toFloat().coerceIn(0f, 1.5f),
      particleSize = mObj.optDouble("particleSize", 1.0).toFloat().coerceIn(0.3f, 2f),
      bloom = mObj.optDouble("bloom", 0.72).toFloat().coerceIn(0f, 1.5f),
      glow = mObj.optDouble("glow", 0.68).toFloat().coerceIn(0f, 1.5f),
      scanlines = mObj.optDouble("scanlines", 0.25).toFloat().coerceIn(0f, 1f),
      phosphorPersistence = mObj.optDouble("phosphorPersistence", 0.4).toFloat().coerceIn(0f, 1f),
      crtCurvature = mObj.optDouble("crtCurvature", 0.12).toFloat().coerceIn(0f, 0.6f),
      grain = mObj.optDouble("grain", 0.08).toFloat().coerceIn(0f, 0.5f),
      vignette = mObj.optDouble("vignette", 0.2).toFloat().coerceIn(0f, 1f),
      chromaticAberration = mObj.optDouble("chromaticAberration", 0.1).toFloat().coerceIn(0f, 0.5f),
      pixelation = mObj.optDouble("pixelation", 0.0).toFloat().coerceIn(0f, 1f),
      reflection = mObj.optDouble("reflection", 0.3).toFloat().coerceIn(0f, 1f),
      bypassPostFx = mObj.optBoolean("bypassPostFx", false),
      idleAnimation = mObj.optBoolean("idleAnimation", true),
      reducedMotion = mObj.optBoolean("reducedMotion", false)
    ) else MotionFxConfig()

    val mtObj = o.optJSONObject("metadataType")
    val metadataType = if (mtObj != null) MetadataTypeConfig(
      showTitle = mtObj.optBoolean("showTitle", true),
      showArtist = mtObj.optBoolean("showArtist", true),
      showTelemetryOverlay = mtObj.optBoolean("showTelemetryOverlay", false),
      showTimeProgress = mtObj.optBoolean("showTimeProgress", true),
      fontChoice = enumOrDefault(mtObj.optString("fontChoice"), MetadataFontChoice.SPACE_GROTESK),
      titleScale = mtObj.optDouble("titleScale", 1.05).toFloat().coerceIn(0.75f, 2.6f),
      artistScale = mtObj.optDouble("artistScale", 0.9).toFloat().coerceIn(0.75f, 2.6f),
      letterSpacing = mtObj.optDouble("letterSpacing", 0.04).toFloat().coerceIn(0f, 0.2f),
      alignment = enumOrDefault(mtObj.optString("alignment"), MetadataAlignment.LEFT),
      plateOpacity = mtObj.optDouble("plateOpacity", 0.45).toFloat().coerceIn(0f, 1f)
    ) else MetadataTypeConfig()

    return VisualLabConfig(
      themeId = themeId,
      perRegionThemes = regionMap,
      colorLab = colorLab,
      layers = layers,
      spectrum = spectrum,
      speakerPhysics = speakerPhysics,
      reactivityMappings = mappings.ifEmpty { VisualLabConfig.defaultReactivityMappings() },
      motionFx = motionFx,
      metadataType = metadataType,
      qualityTier = enumOrDefault(o.optString("qualityTier"), PreviewQualityTier.STUDIO),
      customQualityPercent = o.optInt("customQualityPercent", 100).coerceIn(35, 150)
    )
  }

  private fun serializeDecal(d: HardwareDecal) = JSONObject().apply {
    put("id", d.id)
    put("style", d.style.name)
    put("text", d.text)
    put("x", d.x.toDouble())
    put("y", d.y.toDouble())
    put("scale", d.scale.toDouble())
    put("colorHex", d.colorHex)
    put("glowEnabled", d.glowEnabled)
  }

  private fun parseDecal(o: JSONObject) = HardwareDecal(
    id = o.optString("id", "decal_${System.nanoTime()}"),
    style = enumOrDefault(o.optString("style"), DecalPresetStyle.STEREO),
    text = o.optString("text", "STEREO"),
    x = o.optDouble("x", 500.0).toFloat().coerceIn(0f, 1000f),
    y = o.optDouble("y", 260.0).toFloat().coerceIn(0f, 1000f),
    scale = o.optDouble("scale", 1.0).toFloat().coerceIn(0.5f, 2.5f),
    colorHex = o.optString("colorHex", "#00E5FF"),
    glowEnabled = o.optBoolean("glowEnabled", true)
  )

  private fun serializeExportConfig(e: ExportConfiguration) = JSONObject().apply {
    put("resolution", e.resolution.name)
    put("aspectRatio", e.aspectRatio.name)
    put("framingMode", e.framingMode.name)
    put("customPanX", e.customPanX.toDouble())
    put("customPanY", e.customPanY.toDouble())
    put("customZoom", e.customZoom.toDouble())
    put("fps", e.fps)
    put("codec", e.codec.name)
    put("videoBitrateMbps", e.videoBitrateMbps)
    put("audioBitrateKbps", e.audioBitrateKbps)
  }

  private fun parseExportConfig(o: JSONObject) = ExportConfiguration(
    resolution = enumOrDefault(o.optString("resolution"), ExportResolution.R1080P),
    aspectRatio = enumOrDefault(o.optString("aspectRatio"), ExportAspectRatio.RATIO_9_16),
    framingMode = enumOrDefault(o.optString("framingMode"), ExportFramingMode.FIT),
    customPanX = o.optDouble("customPanX", 0.0).toFloat(),
    customPanY = o.optDouble("customPanY", 0.0).toFloat(),
    customZoom = o.optDouble("customZoom", 1.0).toFloat().coerceIn(0.5f, 4f),
    fps = o.optInt("fps", 60).let { if (it in listOf(24, 30, 60, 120)) it else 60 },
    codec = enumOrDefault(o.optString("codec"), VideoCodecOption.AVC),
    videoBitrateMbps = o.optInt("videoBitrateMbps", 30).coerceIn(1, 120),
    audioBitrateKbps = o.optInt("audioBitrateKbps", 256).coerceIn(96, 320)
  )

  private fun jsonArrayToStrings(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
  }

  private inline fun <reified T : Enum<T>> enumOrDefault(name: String?, fallback: T): T {
    if (name.isNullOrBlank()) return fallback
    return runCatching { enumValueOf<T>(name) }.getOrDefault(fallback)
  }
}
