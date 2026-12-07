package com.tushick.boxvision.feature.library

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tushick.boxvision.core.model.*
import com.tushick.boxvision.core.persistence.*
import com.tushick.boxvision.data.media.MediaLoader
import com.tushick.boxvision.data.media.StagedAudioResult
import com.tushick.boxvision.data.media.StagedImageResult
import com.tushick.boxvision.diagnostics.CrashLogger
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

enum class ProjectSortMode(val label: String) {
  RECENT("Last Edited"),
  NAME("Name A–Z")
}

data class LibraryUiState(
  val isLoading: Boolean = true,
  val projects: List<BoxVisionProject> = emptyList(),
  val searchQuery: String = "",
  val sortMode: ProjectSortMode = ProjectSortMode.RECENT,
  val loadIssues: List<ProjectLoadIssue> = emptyList(),
  val preferences: StudioPreferences = StudioPreferences(),
  val errorMessage: String? = null,
  val isCreatingProject: Boolean = false
) {
  val filteredProjects: List<BoxVisionProject>
    get() {
      val q = searchQuery.trim().lowercase()
      val filtered = if (q.isEmpty()) projects else projects.filter {
        it.name.lowercase().contains(q) || it.audioMetadata.title.lowercase().contains(q)
      }
      return when (sortMode) {
        ProjectSortMode.RECENT -> filtered.sortedByDescending { it.updatedAt }
        ProjectSortMode.NAME -> filtered.sortedBy { it.name.lowercase() }
      }
    }
}

class LibraryViewModel(application: Application) : AndroidViewModel(application) {
  val projectRepo = ProjectRepository(application)
  val settingsStore = SettingsDataStore(application)

  private val _searchQuery = MutableStateFlow("")
  private val _sortMode = MutableStateFlow(ProjectSortMode.RECENT)
  private val _isLoading = MutableStateFlow(true)
  private val _isCreating = MutableStateFlow(false)
  private val _errorMessage = MutableStateFlow<String?>(null)

  val uiState: StateFlow<LibraryUiState> = combine(
    projectRepo.projects,
    projectRepo.loadIssues,
    settingsStore.preferencesFlow,
    _searchQuery,
    _sortMode,
    _isLoading,
    _isCreating,
    _errorMessage
  ) { values ->
    @Suppress("UNCHECKED_CAST")
    LibraryUiState(
      isLoading = values[5] as Boolean,
      projects = values[0] as List<BoxVisionProject>,
      searchQuery = values[3] as String,
      sortMode = values[4] as ProjectSortMode,
      loadIssues = values[1] as List<ProjectLoadIssue>,
      preferences = values[2] as StudioPreferences,
      errorMessage = values[7] as String?,
      isCreatingProject = values[6] as Boolean
    )
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryUiState())

  init {
    viewModelScope.launch {
      _isLoading.value = true
      projectRepo.initialize()
      _isLoading.value = false
    }
  }

  fun setSearchQuery(q: String) {
    _searchQuery.value = q
  }

  fun setSortMode(mode: ProjectSortMode) {
    _sortMode.value = mode
  }

  fun dismissError() {
    _errorMessage.value = null
  }

  fun reportError(message: String) {
    _errorMessage.value = message
  }

  fun setAccentPreset(preset: StudioAccentPreset) {
    viewModelScope.launch { settingsStore.setAccentPreset(preset) }
  }

  fun setReducedMotion(enabled: Boolean) {
    viewModelScope.launch { settingsStore.setReducedMotion(enabled) }
  }

  fun createProject(
    name: String,
    imageUri: Uri?,
    audioUri: Uri?,
    useDemoStarter: Boolean,
    onCreated: (String) -> Unit
  ) {
    viewModelScope.launch {
      _isCreating.value = true
      try {
        val now = System.currentTimeMillis()
        if (useDemoStarter) {
          val demo = DemoProjectFactory.createDemoProject(now).copy(
            id = "proj_$now",
            name = name.trim().ifEmpty { "Studio Deck Project" },
            isDemo = false
          )
          projectRepo.saveProject(demo)
          CrashLogger.addBreadcrumb("Created project from Demo template: ${demo.name}")
          onCreated(demo.id)
          return@launch
        }

        val stagedImg: StagedImageResult? = imageUri?.let {
          MediaLoader.stageImageFromUri(getApplication(), it).getOrElse { err ->
            _errorMessage.value = err.message ?: "Failed to import selected image."
            return@launch
          }
        }
        if (stagedImg == null) {
          _errorMessage.value = "Please select a hardware photo first."
          return@launch
        }

        val stagedAudio: StagedAudioResult? = audioUri?.let {
          MediaLoader.stageAudioFromUri(getApplication(), it).getOrElse { err ->
            _errorMessage.value = "Image loaded, but audio failed: ${err.message}"
            null
          }
        }

        val cal = DemoProjectFactory.defaultStarterCalibration(stagedImg.width, stagedImg.height)
        val project = BoxVisionProject(
          id = "proj_$now",
          name = name.trim().ifEmpty { "BoxVision Project" },
          isDemo = false,
          imageSourceType = MediaSourceType.FILE_PATH,
          imagePathOrUri = stagedImg.filePath,
          imageWidth = stagedImg.width,
          imageHeight = stagedImg.height,
          exifOrientation = stagedImg.exifOrientation,
          audioSourceType = if (stagedAudio != null) MediaSourceType.FILE_PATH else MediaSourceType.MISSING,
          audioPathOrUri = stagedAudio?.filePath.orEmpty(),
          audioMetadata = stagedAudio?.metadata ?: AudioMetadata(title = "No Audio Selected", artist = ""),
          trimStartMs = 0L,
          trimEndMs = stagedAudio?.metadata?.durationMs ?: 0L,
          calibration = cal,
          visualConfig = VisualLabConfig(
            colorLab = ColorLabConfig(
              artworkSwatches = stagedImg.extractedSwatches,
              globalAccentHex = stagedImg.extractedSwatches.firstOrNull() ?: "#00E5FF"
            )
          ),
          createdAt = now,
          updatedAt = now
        )
        projectRepo.saveProject(project)
        CrashLogger.addBreadcrumb("Created project ${project.name}")
        onCreated(project.id)
      } finally {
        _isCreating.value = false
      }
    }
  }

  fun renameProject(id: String, newName: String) {
    val clean = newName.trim().take(60)
    if (clean.isEmpty()) {
      _errorMessage.value = "Project name cannot be empty."
      return
    }
    viewModelScope.launch { projectRepo.renameProject(id, clean) }
  }

  fun duplicateProject(id: String) {
    viewModelScope.launch { projectRepo.duplicateProject(id) }
  }

  fun deleteProject(id: String) {
    viewModelScope.launch { projectRepo.deleteProject(id) }
  }

  fun restoreDemoProject() {
    viewModelScope.launch { projectRepo.restoreDemoProject() }
  }

  fun importProjectFromUri(uri: Uri) {
    viewModelScope.launch {
      runCatching {
        val raw = getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
          ?: error("Cannot read file")
        projectRepo.importProjectJson(raw).getOrThrow()
      }.onFailure { err ->
        _errorMessage.value = "Import failed: ${err.message}"
      }
    }
  }
}
