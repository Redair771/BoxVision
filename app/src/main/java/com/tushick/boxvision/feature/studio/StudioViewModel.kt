package com.tushick.boxvision.feature.studio

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tushick.boxvision.core.model.*
import com.tushick.boxvision.core.persistence.*
import com.tushick.boxvision.data.media.ArtworkColorExtractor
import com.tushick.boxvision.data.media.MediaLoader
import com.tushick.boxvision.diagnostics.CrashLogger
import com.tushick.boxvision.engine.ai.VisionMapperRepository
import com.tushick.boxvision.engine.audio.AudioPlaybackController
import com.tushick.boxvision.engine.audio.AudioUiState
import com.tushick.boxvision.engine.export.*
import com.tushick.boxvision.engine.mapping.AutoMapResult
import com.tushick.boxvision.engine.mapping.PixelGeometryRefiner
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class SaveStatus(val label: String) {
  SAVED("Saved"),
  SAVING("Saving…"),
  UNSAVED("Edited")
}

sealed interface AutoMapStatus {
  data object Idle : AutoMapStatus
  data class Running(val stage: String, val isCloud: Boolean) : AutoMapStatus
  data class ReviewPending(val result: AutoMapResult) : AutoMapStatus
  data class Error(val message: String) : AutoMapStatus
}

data class StudioUiState(
  val isLoading: Boolean = true,
  val project: BoxVisionProject? = null,
  val hardwareBitmap: Bitmap? = null,
  val isImageMissing: Boolean = false,
  val isAudioMissing: Boolean = false,
  val saveStatus: SaveStatus = SaveStatus.SAVED,
  val canUndo: Boolean = false,
  val canRedo: Boolean = false,
  val preferences: StudioPreferences = StudioPreferences(),
  val presets: List<VisualizerPreset> = emptyList(),
  val autoMapStatus: AutoMapStatus = AutoMapStatus.Idle,
  val preflightResult: PreflightResult? = null,
  val statusBanner: String? = null
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {
  private val projectRepo = ProjectRepository(application)
  private val settingsStore = SettingsDataStore(application)
  private val presetRepo = PresetRepository(application, settingsStore)
  private val visionMapper = VisionMapperRepository()
  val audioController = AudioPlaybackController(application)

  private val _project = MutableStateFlow<BoxVisionProject?>(null)
  private val _bitmap = MutableStateFlow<Bitmap?>(null)
  private val _isLoading = MutableStateFlow(true)
  private val _saveStatus = MutableStateFlow(SaveStatus.SAVED)
  private val _autoMapStatus = MutableStateFlow<AutoMapStatus>(AutoMapStatus.Idle)
  private val _preflight = MutableStateFlow<PreflightResult?>(null)
  private val _statusBanner = MutableStateFlow<String?>(null)

  private val undoStack = ArrayDeque<BoxVisionProject>()
  private val redoStack = ArrayDeque<BoxVisionProject>()
  private val maxUndoDepth = 50
  private val _canUndo = MutableStateFlow(false)
  private val _canRedo = MutableStateFlow(false)

  private var autosaveJob: Job? = null
  private var openProjectJob: Job? = null
  private var autoMapJob: Job? = null
  private var snapJob: Job? = null
  private var preflightJob: Job? = null

  val audioUiState: StateFlow<AudioUiState> = audioController.uiState
  val exportState: StateFlow<ExportState> = ExportStateHolder.state

  val uiState: StateFlow<StudioUiState> = combine(
    _isLoading,
    _project,
    _bitmap,
    _saveStatus,
    _canUndo,
    _canRedo,
    settingsStore.preferencesFlow,
    presetRepo.presets,
    _autoMapStatus,
    _preflight,
    _statusBanner
  ) { v ->
    val proj = v[1] as BoxVisionProject?
    StudioUiState(
      isLoading = v[0] as Boolean,
      project = proj,
      hardwareBitmap = v[2] as Bitmap?,
      isImageMissing = proj != null && !MediaLoader.isProjectImageAvailable(proj),
      isAudioMissing = proj != null && !MediaLoader.isProjectAudioAvailable(proj),
      saveStatus = v[3] as SaveStatus,
      canUndo = v[4] as Boolean,
      canRedo = v[5] as Boolean,
      preferences = v[6] as StudioPreferences,
      presets = @Suppress("UNCHECKED_CAST") (v[7] as List<VisualizerPreset>),
      autoMapStatus = v[8] as AutoMapStatus,
      preflightResult = v[9] as PreflightResult?,
      statusBanner = v[10] as String?
    )
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StudioUiState())

  init {
    viewModelScope.launch { presetRepo.loadPresets() }
  }

  fun openProject(projectId: String) {
    if (_project.value?.id == projectId && !_isLoading.value) return
    val pendingUnsaved = if (autosaveJob?.isActive == true) _project.value else null
    autosaveJob?.cancel()
    autoMapJob?.cancel()
    snapJob?.cancel()
    openProjectJob?.cancel()

    _autoMapStatus.value = AutoMapStatus.Idle
    _statusBanner.value = null
    audioController.stop()

    openProjectJob = viewModelScope.launch {
      _isLoading.value = true
      undoStack.clear()
      redoStack.clear()
      updateUndoFlags()

      if (pendingUnsaved != null && pendingUnsaved.id != projectId) {
        projectRepo.saveProject(pendingUnsaved)
      }
      _saveStatus.value = SaveStatus.SAVED

      val loaded = projectRepo.getProject(projectId)
      ensureActive()
      if (loaded == null) {
        _project.value = null
        _bitmap.value = null
        _statusBanner.value = "Unable to load selected project."
        _isLoading.value = false
        return@launch
      }

      _project.value = loaded
      CrashLogger.addBreadcrumb("Opened project ${loaded.name}")
      CrashLogger.updateStudioSnapshot(
        "Theme=${loaded.visualConfig.themeId} | Quality=${loaded.visualConfig.qualityTier.name}"
      )
      val bmp = MediaLoader.loadProjectBitmap(getApplication(), loaded)
      ensureActive()
      _bitmap.value = bmp
      if (bmp != null && loaded.visualConfig.colorLab.artworkSwatches.isEmpty()) {
        val swatches = withContext(Dispatchers.Default) { ArtworkColorExtractor.extractPalette(bmp) }
        ensureActive()
        if (_project.value?.id == loaded.id) {
          mutateProject(recordUndo = false) {
            it.copy(visualConfig = it.visualConfig.copy(colorLab = it.visualConfig.colorLab.copy(artworkSwatches = swatches)))
          }
        }
      }
      audioController.loadProjectAudio(loaded) { discoveredMs ->
        if (_project.value?.id == loaded.id) {
          mutateProject(recordUndo = false) {
            it.copy(
              audioMetadata = it.audioMetadata.copy(durationMs = discoveredMs),
              trimEndMs = if (it.trimEndMs <= 0L) discoveredMs else it.trimEndMs
            )
          }
        }
      }
      runExportPreflight(loaded.exportConfig)
      _isLoading.value = false
    }
  }

  fun flushAndPauseOnExit() {
    audioController.pause()
    val pending = if (autosaveJob?.isActive == true) _project.value else null
    if (pending != null) {
      autosaveJob?.cancel()
      viewModelScope.launch {
        _saveStatus.value = SaveStatus.SAVING
        projectRepo.saveProject(pending)
        _saveStatus.value = SaveStatus.SAVED
      }
    }
  }

  fun clearBanner() {
    _statusBanner.value = null
  }

  fun showBanner(message: String) {
    _statusBanner.value = message
  }

  fun undo() {
    val current = _project.value ?: return
    val prev = undoStack.removeLastOrNull() ?: return
    redoStack.addLast(current)
    _project.value = prev
    audioController.updateSpectrumConfig(prev.visualConfig.spectrum)
    updateUndoFlags()
    scheduleAutosave(prev)
    CrashLogger.addBreadcrumb("Undo")
  }

  fun redo() {
    val current = _project.value ?: return
    val next = redoStack.removeLastOrNull() ?: return
    undoStack.addLast(current)
    _project.value = next
    audioController.updateSpectrumConfig(next.visualConfig.spectrum)
    updateUndoFlags()
    scheduleAutosave(next)
    CrashLogger.addBreadcrumb("Redo")
  }

  fun mutateProject(recordUndo: Boolean = true, transform: (BoxVisionProject) -> BoxVisionProject) {
    val cur = _project.value ?: return
    val next = transform(cur)
    if (next == cur) return
    if (recordUndo) {
      undoStack.addLast(cur)
      while (undoStack.size > maxUndoDepth) undoStack.removeFirst()
      redoStack.clear()
      updateUndoFlags()
    }
    _project.value = next
    _saveStatus.value = SaveStatus.UNSAVED
    audioController.updateSpectrumConfig(next.visualConfig.spectrum)
    CrashLogger.updateStudioSnapshot("Theme=${next.visualConfig.themeId} | Quality=${next.visualConfig.qualityTier.name}")
    scheduleAutosave(next)
  }

  fun commitUndoSnapshot(previous: BoxVisionProject) {
    val current = _project.value ?: return
    if (previous == current) return
    undoStack.addLast(previous)
    while (undoStack.size > maxUndoDepth) undoStack.removeFirst()
    redoStack.clear()
    updateUndoFlags()
  }

  fun updateCalibration(recordUndo: Boolean = true, transform: (CalibrationData) -> CalibrationData) {
    mutateProject(recordUndo) { proj ->
      proj.copy(calibration = transform(proj.calibration))
    }
  }

  fun movePinLayer(pinId: String, delta: Int) {
    updateCalibration(recordUndo = true) { cal -> cal.movePinBy(pinId, delta) }
  }

  fun reorderPinLayer(fromIndex: Int, toIndex: Int, recordUndo: Boolean = false) {
    updateCalibration(recordUndo = recordUndo) { cal -> cal.reorderPin(fromIndex, toIndex) }
  }

  fun snapSelectedPin(pinId: String) {
    val bmp = _bitmap.value ?: return
    val proj = _project.value ?: return
    val pin = proj.calibration.pins.firstOrNull { it.id == pinId } ?: return
    if (pin.locked) {
      _statusBanner.value = "${pin.label} is locked. Unlock it to snap geometry."
      return
    }
    val targetProjectId = proj.id
    val radius = uiState.value.preferences.snapStrength.searchRadiusNorm.coerceAtLeast(12)
    snapJob?.cancel()
    snapJob = viewModelScope.launch(Dispatchers.Default) {
      val singleCal = proj.calibration.copy(pins = listOf(pin))
      val refined = PixelGeometryRefiner.refine(bmp, singleCal, radius).pins.firstOrNull() ?: return@launch
      withContext(Dispatchers.Main) {
        if (_project.value?.id != targetProjectId) return@withContext
        updateCalibration(recordUndo = true) { cal ->
          cal.copy(pins = cal.pins.map { if (it.id == pinId && !it.locked) refined else it })
        }
        _statusBanner.value = "Snapped ${pin.label} to edge contrast"
      }
    }
  }

  fun startOfflineCvAutoMap() {
    val proj = _project.value ?: return
    val bmp = _bitmap.value ?: run {
      _autoMapStatus.value = AutoMapStatus.Error("Hardware image is not loaded.")
      return
    }
    val targetProjectId = proj.id
    autoMapJob?.cancel()
    autoMapJob = viewModelScope.launch {
      try {
        _autoMapStatus.value = AutoMapStatus.Running("Running Offline CV detector…", isCloud = false)
        val result = visionMapper.runOfflineCv(bmp)
        if (_project.value?.id == targetProjectId) {
          _autoMapStatus.value = AutoMapStatus.ReviewPending(result)
          CrashLogger.addBreadcrumb("Offline CV Auto-Map finished")
        }
      } catch (e: CancellationException) {
        if (_autoMapStatus.value is AutoMapStatus.Running) _autoMapStatus.value = AutoMapStatus.Idle
        throw e
      } catch (e: Exception) {
        if (_project.value?.id == targetProjectId) {
          _autoMapStatus.value = AutoMapStatus.Error(e.message ?: "Offline CV Auto-Map failed")
        }
      }
    }
  }

  fun startCloudGeminiAutoMap() {
    val proj = _project.value ?: return
    val bmp = _bitmap.value ?: run {
      _autoMapStatus.value = AutoMapStatus.Error("Hardware image is not loaded.")
      return
    }
    val targetProjectId = proj.id
    autoMapJob?.cancel()
    autoMapJob = viewModelScope.launch {
      try {
        _autoMapStatus.value = AutoMapStatus.Running("Connecting to Gemini Vision…", isCloud = true)
        val res = visionMapper.runCloudAiAutoMap(bmp) { stage ->
          if (_project.value?.id == targetProjectId) {
            _autoMapStatus.value = AutoMapStatus.Running(stage, isCloud = true)
          }
        }
        if (_project.value?.id != targetProjectId) return@launch
        res.onSuccess { mapped ->
          _autoMapStatus.value = AutoMapStatus.ReviewPending(mapped)
          CrashLogger.addBreadcrumb("Gemini Auto-Map review ready")
        }.onFailure { err ->
          _autoMapStatus.value = AutoMapStatus.Error(err.message ?: "Gemini Auto-Map failed")
        }
      } catch (e: CancellationException) {
        if (_autoMapStatus.value is AutoMapStatus.Running) _autoMapStatus.value = AutoMapStatus.Idle
        throw e
      }
    }
  }

  fun cancelAutoMap() {
    autoMapJob?.cancel()
    autoMapJob = null
    if (_autoMapStatus.value is AutoMapStatus.Running) {
      _autoMapStatus.value = AutoMapStatus.Idle
      CrashLogger.addBreadcrumb("Cancelled Auto-Map")
    }
  }

  fun acceptAutoMapResult(result: AutoMapResult) {
    if (result.calibration.pins.isEmpty()) {
      _autoMapStatus.value = AutoMapStatus.Error("No pins detected to apply.")
      return
    }
    mutateProject(recordUndo = true) { it.copy(calibration = result.calibration) }
    _autoMapStatus.value = AutoMapStatus.Idle
    _statusBanner.value = "${result.providerName}: ${result.summary}"
  }

  fun dismissAutoMap() {
    _autoMapStatus.value = AutoMapStatus.Idle
  }

  fun updateVisualConfig(recordUndo: Boolean = true, transform: (VisualLabConfig) -> VisualLabConfig) {
    mutateProject(recordUndo) { proj ->
      proj.copy(visualConfig = transform(proj.visualConfig))
    }
  }

  fun selectTheme(themeId: String, keepCustomSettings: Boolean) {
    viewModelScope.launch { settingsStore.recordRecentTheme(themeId) }
    val spec = VisualizerCatalog.findById(themeId)
    updateVisualConfig { cfg ->
      val preserveCustom = cfg.colorLab.accentLocked || keepCustomSettings
      val nextAccent = if (preserveCustom) cfg.colorLab.globalAccentHex else spec.defaultAccentHex
      val nextGlow = if (preserveCustom) cfg.colorLab.glowColorHex else spec.defaultAccentHex
      cfg.copy(
        themeId = spec.id,
        colorLab = cfg.colorLab.copy(
          globalAccentHex = nextAccent,
          glowColorHex = nextGlow
        )
      )
    }
  }

  fun toggleFavoriteTheme(themeId: String) {
    viewModelScope.launch { settingsStore.toggleFavoriteTheme(themeId) }
  }

  fun savePreset(name: String) {
    val proj = _project.value ?: return
    val cfg = proj.visualConfig
    val pinLayerOrder = proj.calibration.pins.map { it.id }
    val cleanName = name.trim().take(60)
    if (cleanName.isEmpty()) {
      _statusBanner.value = "Enter a preset name before saving."
      return
    }
    viewModelScope.launch {
      presetRepo.savePreset(cleanName, cfg, pinLayerOrder)
      _statusBanner.value = "Saved preset \"$cleanName\""
    }
  }

  fun applyPreset(preset: VisualizerPreset) {
    mutateProject(recordUndo = true) { proj ->
      val cur = proj.visualConfig
      val nextVisual = preset.config.copy(
        perRegionThemes = cur.perRegionThemes,
        colorLab = preset.config.colorLab.copy(
          artworkSwatches = cur.colorLab.artworkSwatches
        )
      )
      val nextCalibration = if (preset.pinLayerOrder.isNotEmpty()) {
        proj.calibration.applyLayerOrder(preset.pinLayerOrder)
      } else {
        proj.calibration
      }
      proj.copy(
        calibration = nextCalibration,
        visualConfig = nextVisual
      )
    }
    _statusBanner.value = "Applied preset \"${preset.name}\""
  }

  fun renamePreset(presetId: String, newName: String) {
    val trimmed = newName.trim().take(60)
    if (trimmed.isEmpty()) {
      _statusBanner.value = "Preset name cannot be empty."
      return
    }
    viewModelScope.launch {
      val updated = presetRepo.renamePreset(presetId, trimmed)
      if (updated != null) {
        _statusBanner.value = "Renamed preset to \"${updated.name}\""
      }
    }
  }

  fun duplicatePreset(preset: VisualizerPreset) {
    viewModelScope.launch { presetRepo.duplicatePreset(preset) }
  }

  fun toggleFavoritePreset(presetId: String) {
    viewModelScope.launch { presetRepo.toggleFavorite(presetId) }
  }

  fun deletePreset(presetId: String) {
    viewModelScope.launch { presetRepo.deletePreset(presetId) }
  }

  fun importPresetFromUri(uri: Uri) {
    viewModelScope.launch {
      runCatching {
        val raw = getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
          ?: error("Unable to read preset")
        val imported = presetRepo.importPresetJson(raw).getOrThrow()
        _statusBanner.value = "Imported preset \"${imported.name}\""
      }.onFailure { err ->
        _statusBanner.value = "Preset import failed: ${err.message}"
      }
    }
  }

  suspend fun exportPresetUri(preset: VisualizerPreset): Uri = presetRepo.exportPresetUri(preset)

  fun relinkImage(uri: Uri) {
    val currentProj = _project.value ?: return
    val targetProjectId = currentProj.id
    val previousPath = if (currentProj.imageSourceType == MediaSourceType.FILE_PATH) currentProj.imagePathOrUri else ""
    viewModelScope.launch {
      MediaLoader.stageImageFromUri(getApplication(), uri).onSuccess { staged ->
        if (_project.value?.id != targetProjectId) {
          projectRepo.cleanupOrphanedMedia(staged.filePath)
          return@onSuccess
        }
        mutateProject { proj ->
          proj.copy(
            imageSourceType = MediaSourceType.FILE_PATH,
            imagePathOrUri = staged.filePath,
            imageWidth = staged.width,
            imageHeight = staged.height,
            exifOrientation = staged.exifOrientation,
            visualConfig = proj.visualConfig.copy(
              colorLab = proj.visualConfig.colorLab.copy(artworkSwatches = staged.extractedSwatches)
            )
          )
        }
        _project.value?.let { updated ->
          autosaveJob?.cancel()
          projectRepo.saveProject(updated)
          _saveStatus.value = SaveStatus.SAVED
          _bitmap.value = MediaLoader.loadProjectBitmap(getApplication(), updated)
        }
        if (previousPath.isNotBlank() && previousPath != staged.filePath) {
          projectRepo.cleanupOrphanedMedia(previousPath)
        }
        _statusBanner.value = "Updated hardware photo"
      }.onFailure { err ->
        _statusBanner.value = "Image import failed: ${err.message}"
      }
    }
  }

  fun importAudioTrack(uri: Uri) {
    val currentProj = _project.value ?: return
    val targetProjectId = currentProj.id
    val previousPath = if (currentProj.audioSourceType == MediaSourceType.FILE_PATH) currentProj.audioPathOrUri else ""
    viewModelScope.launch {
      MediaLoader.stageAudioFromUri(getApplication(), uri).onSuccess { staged ->
        if (_project.value?.id != targetProjectId) {
          projectRepo.cleanupOrphanedMedia(staged.filePath)
          return@onSuccess
        }
        mutateProject { proj ->
          proj.copy(
            audioSourceType = MediaSourceType.FILE_PATH,
            audioPathOrUri = staged.filePath,
            audioMetadata = staged.metadata,
            trimStartMs = 0L,
            trimEndMs = staged.metadata.durationMs
          )
        }
        val saved = _project.value?.let { updated ->
          autosaveJob?.cancel()
          val s = projectRepo.saveProject(updated)
          _saveStatus.value = SaveStatus.SAVED
          s
        }
        saved?.let { proj ->
          audioController.loadProjectAudio(proj) { discoveredMs ->
            if (_project.value?.id == proj.id) {
              mutateProject(recordUndo = false) { latest ->
                latest.copy(
                  audioMetadata = latest.audioMetadata.copy(durationMs = discoveredMs),
                  trimEndMs = if (latest.trimEndMs <= 0L) discoveredMs else latest.trimEndMs
                )
              }
            }
          }
        }
        if (previousPath.isNotBlank() && previousPath != staged.filePath) {
          projectRepo.cleanupOrphanedMedia(previousPath)
        }
        _statusBanner.value = "Loaded \"${staged.metadata.title}\""
      }.onFailure { err ->
        _statusBanner.value = "Audio import failed: ${err.message}"
      }
    }
  }

  fun updateAudioTrim(trimStartMs: Long, trimEndMs: Long, loopEnabled: Boolean) {
    audioController.updateTrimAndLoop(trimStartMs, trimEndMs, loopEnabled)
    mutateProject(recordUndo = false) { proj ->
      proj.copy(trimStartMs = trimStartMs, trimEndMs = trimEndMs, loopEnabled = loopEnabled)
    }
  }

  fun updateAudioMetadata(title: String, artist: String, album: String) {
    val cleanTitle = title.trim().take(80).ifBlank { "Untitled Track" }
    val cleanArtist = artist.trim().take(80).ifBlank { "Unknown Artist" }
    val cleanAlbum = album.trim().take(80)
    mutateProject(recordUndo = true) { proj ->
      proj.copy(
        audioMetadata = proj.audioMetadata.copy(
          title = cleanTitle,
          artist = cleanArtist,
          album = cleanAlbum
        )
      )
    }
    _statusBanner.value = "Updated track metadata"
  }

  fun resetAudioMetadataToFileTags() {
    val proj = _project.value ?: return
    val targetProjectId = proj.id
    viewModelScope.launch {
      val detected = MediaLoader.extractEmbeddedAudioMetadata(getApplication(), proj)
      if (_project.value?.id != targetProjectId) return@launch
      mutateProject(recordUndo = true) { latest ->
        latest.copy(
          audioMetadata = latest.audioMetadata.copy(
            title = detected.title,
            artist = detected.artist,
            album = detected.album
          )
        )
      }
      _statusBanner.value = "Restored detected track metadata"
    }
  }

  fun updateExportConfig(transform: (ExportConfiguration) -> ExportConfiguration) {
    mutateProject(recordUndo = false) { proj ->
      val next = transform(proj.exportConfig)
      runExportPreflight(next)
      proj.copy(exportConfig = next)
    }
  }

  fun runExportPreflight(config: ExportConfiguration) {
    preflightJob?.cancel()
    preflightJob = viewModelScope.launch(Dispatchers.Default) {
      _preflight.value = EncoderCapabilityChecker.checkConfiguration(config)
    }
  }

  fun startMp4Export() {
    val proj = _project.value ?: return
    if (ExportStateHolder.isRunning()) {
      _statusBanner.value = "An MP4 export is already in progress."
      return
    }
    viewModelScope.launch {
      autosaveJob?.cancel()
      projectRepo.saveProject(proj)
      _saveStatus.value = SaveStatus.SAVED
      ExportForegroundService.startExport(getApplication(), proj.id)
      CrashLogger.addBreadcrumb("Started MP4 export (${proj.exportConfig.resolution.label})")
    }
  }

  fun cancelMp4Export() {
    ExportForegroundService.cancelExport(getApplication())
    CrashLogger.addBreadcrumb("Cancelled MP4 export")
  }

  fun setPreferences(
    accent: StudioAccentPreset? = null,
    reducedMotion: Boolean? = null,
    loupeEnabled: Boolean? = null,
    snapStrength: SnapStrength? = null,
    gridGuides: Boolean? = null,
    oneHandedMode: Boolean? = null
  ) {
    viewModelScope.launch {
      accent?.let { settingsStore.setAccentPreset(it) }
      reducedMotion?.let { settingsStore.setReducedMotion(it) }
      loupeEnabled?.let { settingsStore.setLoupeEnabled(it) }
      snapStrength?.let { settingsStore.setSnapStrength(it) }
      gridGuides?.let { settingsStore.setGridGuides(it) }
      oneHandedMode?.let { settingsStore.setOneHandedMode(it) }
    }
  }

  private fun updateUndoFlags() {
    _canUndo.value = undoStack.isNotEmpty()
    _canRedo.value = redoStack.isNotEmpty()
  }

  private fun scheduleAutosave(project: BoxVisionProject) {
    autosaveJob?.cancel()
    autosaveJob = viewModelScope.launch {
      delay(400L)
      _saveStatus.value = SaveStatus.SAVING
      projectRepo.saveProject(project)
      _saveStatus.value = SaveStatus.SAVED
    }
  }

  override fun onCleared() {
    val pending = if (autosaveJob?.isActive == true) _project.value else null
    autosaveJob?.cancel()
    openProjectJob?.cancel()
    autoMapJob?.cancel()
    snapJob?.cancel()
    preflightJob?.cancel()
    if (pending != null) {
      CoroutineScope(Dispatchers.IO).launch {
        runCatching { projectRepo.saveProject(pending) }
      }
    }
    audioController.release()
    super.onCleared()
  }
}
