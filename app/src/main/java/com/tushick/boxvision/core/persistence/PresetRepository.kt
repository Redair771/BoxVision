package com.tushick.boxvision.core.persistence

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.tushick.boxvision.core.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

class PresetRepository(
  context: Context,
  private val settingsDataStore: SettingsDataStore = SettingsDataStore(context)
) {
  private val appContext = context.applicationContext
  private val presetsDir = File(appContext.filesDir, "presets").apply { mkdirs() }
  private val exportCacheDir = File(appContext.cacheDir, "exports").apply { mkdirs() }

  private val _presets = MutableStateFlow<List<VisualizerPreset>>(builtInPresets())
  val presets: StateFlow<List<VisualizerPreset>> = _presets.asStateFlow()

  suspend fun loadPresets() = withContext(Dispatchers.IO) {
    val custom = presetsDir.listFiles { f -> f.isFile && f.extension == "json" }
      .orEmpty()
      .mapNotNull { file ->
        runCatching { ProjectSerializer.deserializePreset(file.readText()) }.getOrNull()
      }
      .sortedByDescending { it.updatedAt }
    val favBuiltIns = runCatching {
      settingsDataStore.preferencesFlow.first().favoriteBuiltInPresetIds
    }.getOrDefault(StudioPreferences.DEFAULT_BUILTIN_FAVORITE_PRESETS)
    val builtIns = builtInPresets().map { it.copy(isFavorite = it.id in favBuiltIns) }
    _presets.value = (custom + builtIns).distinctBy { it.id }
  }

  suspend fun savePreset(
    name: String,
    config: VisualLabConfig,
    pinLayerOrder: List<String> = emptyList()
  ): VisualizerPreset = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    val preset = VisualizerPreset(
      id = "preset_$now",
      name = name.trim().ifEmpty { "Custom Visual Preset" },
      isFavorite = false,
      isBuiltIn = false,
      createdAt = now,
      updatedAt = now,
      config = config,
      pinLayerOrder = pinLayerOrder
    )
    writePresetFile(preset)
    loadPresets()
    preset
  }

  suspend fun duplicatePreset(preset: VisualizerPreset): VisualizerPreset =
    savePreset("${preset.name} Copy", preset.config, preset.pinLayerOrder)

  suspend fun renamePreset(presetId: String, newName: String): VisualizerPreset? = withContext(Dispatchers.IO) {
    val trimmed = newName.trim().take(60)
    if (trimmed.isEmpty()) return@withContext null
    val target = _presets.value.firstOrNull { it.id == presetId && !it.isBuiltIn } ?: return@withContext null
    val updated = target.copy(name = trimmed, updatedAt = System.currentTimeMillis())
    writePresetFile(updated)
    loadPresets()
    updated
  }

  suspend fun toggleFavorite(presetId: String) = withContext(Dispatchers.IO) {
    val target = _presets.value.firstOrNull { it.id == presetId } ?: return@withContext
    if (target.isBuiltIn) {
      settingsDataStore.toggleFavoriteBuiltInPreset(presetId)
      loadPresets()
      return@withContext
    }
    val updated = target.copy(isFavorite = !target.isFavorite, updatedAt = System.currentTimeMillis())
    writePresetFile(updated)
    loadPresets()
  }

  suspend fun deletePreset(presetId: String) = withContext(Dispatchers.IO) {
    val target = _presets.value.firstOrNull { it.id == presetId }
    if (target?.isBuiltIn == true) return@withContext
    val file = File(presetsDir, "${presetId.replace(Regex("[^A-Za-z0-9_-]"), "_")}.json")
    if (file.exists()) file.delete()
    loadPresets()
  }

  suspend fun importPresetJson(rawJson: String): Result<VisualizerPreset> = withContext(Dispatchers.IO) {
    runCatching {
      val parsed = ProjectSerializer.deserializePreset(rawJson)
      savePreset(parsed.name, parsed.config, parsed.pinLayerOrder)
    }
  }

  suspend fun exportPresetUri(preset: VisualizerPreset): Uri = withContext(Dispatchers.IO) {
    exportCacheDir.mkdirs()
    val safeName = preset.name.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "preset" }.take(28)
    val file = File(exportCacheDir, "${safeName}_preset.json")
    file.writeText(ProjectSerializer.serializePreset(preset))
    FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
  }

  private fun writePresetFile(preset: VisualizerPreset) {
    val file = File(presetsDir, "${preset.id.replace(Regex("[^A-Za-z0-9_-]"), "_")}.json")
    val tmp = File(presetsDir, "${file.name}.tmp")
    tmp.writeText(ProjectSerializer.serializePreset(preset))
    if (!tmp.renameTo(file)) {
      file.writeText(tmp.readText())
      tmp.delete()
    }
  }

  companion object {
    fun builtInPresets(): List<VisualizerPreset> {
      val baseTime = 1735689600000L
      return listOf(
        VisualizerPreset(
          id = "builtin_vfd_studio",
          name = "VFD Cyber Reference",
          isFavorite = true,
          isBuiltIn = true,
          createdAt = baseTime,
          updatedAt = baseTime,
          config = VisualLabConfig(
            themeId = "02",
            colorLab = ColorLabConfig(globalAccentHex = "#00E5FF", accentLocked = true),
            motionFx = MotionFxConfig(intensity = 1.05f, bloom = 0.8f)
          )
        ),
        VisualizerPreset(
          id = "builtin_tungsten_rack",
          name = "Warm Analog Tungsten",
          isFavorite = true,
          isBuiltIn = true,
          createdAt = baseTime,
          updatedAt = baseTime,
          config = VisualLabConfig(
            themeId = "01",
            colorLab = ColorLabConfig(globalAccentHex = "#FFB000", accentLocked = true),
            motionFx = MotionFxConfig(intensity = 0.95f, bloom = 0.65f, crtCurvature = 0.2f, grain = 0.14f)
          )
        ),
        VisualizerPreset(
          id = "builtin_synth_outrun",
          name = "Neon Synthwave Drive",
          isFavorite = false,
          isBuiltIn = true,
          createdAt = baseTime,
          updatedAt = baseTime,
          config = VisualLabConfig(
            themeId = "03",
            colorLab = ColorLabConfig(globalAccentHex = "#FF2E93", accentLocked = false),
            motionFx = MotionFxConfig(intensity = 1.2f, bloom = 1.1f, scanlines = 0.35f)
          )
        ),
        VisualizerPreset(
          id = "builtin_rta_calibrated",
          name = "31-Band Mastering RTA",
          isFavorite = false,
          isBuiltIn = true,
          createdAt = baseTime,
          updatedAt = baseTime,
          config = VisualLabConfig(
            themeId = "13",
            colorLab = ColorLabConfig(globalAccentHex = "#38BDF8", accentLocked = true),
            spectrum = SpectrumConfig(density = 0.95f, peakHoldMs = 700, showDbGrid = true),
            motionFx = MotionFxConfig(intensity = 1.0f, bloom = 0.45f)
          )
        )
      )
    }
  }
}
