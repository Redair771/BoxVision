package com.tushick.boxvision.core.persistence

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.tushick.boxvision.core.model.BoxVisionProject
import com.tushick.boxvision.diagnostics.CrashLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

data class ProjectLoadIssue(val fileName: String, val error: String)

class ProjectRepository(context: Context) {
  private val appContext = context.applicationContext
  private val projectsDir = File(appContext.filesDir, "projects").apply { mkdirs() }
  private val exportCacheDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
  private val managedImagesDir = File(appContext.filesDir, "media/images")
  private val managedAudioDir = File(appContext.filesDir, "media/audio")
  private val mutex = Mutex()

  private val _projects = MutableStateFlow<List<BoxVisionProject>>(emptyList())
  val projects: StateFlow<List<BoxVisionProject>> = _projects.asStateFlow()

  private val _loadIssues = MutableStateFlow<List<ProjectLoadIssue>>(emptyList())
  val loadIssues: StateFlow<List<ProjectLoadIssue>> = _loadIssues.asStateFlow()

  suspend fun initialize() = withContext(Dispatchers.IO) {
    mutex.withLock {
      val files = projectsDir.listFiles { f -> f.isFile && f.extension == "json" }.orEmpty()
      val loaded = mutableListOf<BoxVisionProject>()
      val issues = mutableListOf<ProjectLoadIssue>()
      if (files.isEmpty()) {
        val demo = DemoProjectFactory.createDemoProject()
        writeProjectLocked(demo)
        loaded.add(demo)
      } else {
        files.forEach { file ->
          runCatching {
            ProjectSerializer.deserializeProject(file.readText())
          }.onSuccess { project ->
            loaded.add(project)
          }.onFailure { err ->
            CrashLogger.record("WARN", "ProjectRepo", "Failed to load ${file.name}", err)
            issues.add(ProjectLoadIssue(file.name, err.message ?: "Corrupted JSON"))
          }
        }
      }
      _loadIssues.value = issues
      _projects.value = loaded.sortedByDescending { it.updatedAt }
    }
  }

  suspend fun getProject(id: String): BoxVisionProject? = withContext(Dispatchers.IO) {
    _projects.value.firstOrNull { it.id == id } ?: run {
      val file = projectFile(id)
      if (file.exists()) {
        runCatching { ProjectSerializer.deserializeProject(file.readText()) }.getOrNull()
      } else null
    }
  }

  suspend fun saveProject(project: BoxVisionProject): BoxVisionProject = withContext(Dispatchers.IO) {
    val updated = project.copy(updatedAt = System.currentTimeMillis())
    mutex.withLock {
      writeProjectLocked(updated)
      val current = _projects.value.filterNot { it.id == updated.id } + updated
      _projects.value = current.sortedByDescending { it.updatedAt }
    }
    updated
  }

  suspend fun duplicateProject(projectId: String): BoxVisionProject? = withContext(Dispatchers.IO) {
    val source = getProject(projectId) ?: return@withContext null
    val now = System.currentTimeMillis()
    val copy = source.copy(
      id = "proj_$now",
      name = "${source.name} (Copy)",
      isDemo = false,
      createdAt = now,
      updatedAt = now
    )
    saveProject(copy)
  }

  suspend fun renameProject(projectId: String, newName: String): BoxVisionProject? = withContext(Dispatchers.IO) {
    val trimmed = newName.trim().take(60)
    if (trimmed.isEmpty()) return@withContext null
    val source = getProject(projectId) ?: return@withContext null
    saveProject(source.copy(name = trimmed))
  }

  suspend fun deleteProject(projectId: String) = withContext(Dispatchers.IO) {
    mutex.withLock {
      val removed = _projects.value.firstOrNull { it.id == projectId }
      val file = projectFile(projectId)
      if (file.exists()) file.delete()
      _projects.value = _projects.value.filterNot { it.id == projectId }
      if (removed != null) {
        deleteUnreferencedMediaLocked(listOf(removed.imagePathOrUri, removed.audioPathOrUri))
      }
    }
  }

  suspend fun cleanupOrphanedMedia(vararg candidatePaths: String) = withContext(Dispatchers.IO) {
    val paths = candidatePaths.filter { it.isNotBlank() }
    if (paths.isEmpty()) return@withContext
    mutex.withLock {
      deleteUnreferencedMediaLocked(paths)
    }
  }

  suspend fun restoreDemoProject(): BoxVisionProject {
    val demo = DemoProjectFactory.createDemoProject()
    return saveProject(demo)
  }

  suspend fun importProjectJson(rawJson: String): Result<BoxVisionProject> = withContext(Dispatchers.IO) {
    runCatching {
      val parsed = ProjectSerializer.deserializeProject(rawJson)
      val now = System.currentTimeMillis()
      val imported = parsed.copy(
        id = "proj_$now",
        isDemo = false,
        createdAt = now,
        updatedAt = now
      )
      saveProject(imported)
    }
  }

  suspend fun exportProjectFileUri(project: BoxVisionProject): Uri = withContext(Dispatchers.IO) {
    exportCacheDir.mkdirs()
    val safeName = project.name.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "project" }.take(32)
    val exportFile = File(exportCacheDir, "${safeName}_boxvision.json")
    exportFile.writeText(ProjectSerializer.serializeProject(project))
    FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", exportFile)
  }

  private fun projectFile(id: String): File {
    val safeId = id.replace(Regex("[^A-Za-z0-9_-]"), "_")
    return File(projectsDir, "$safeId.json")
  }

  private fun deleteUnreferencedMediaLocked(candidates: List<String>) {
    val referenced = _projects.value
      .flatMap { listOf(it.imagePathOrUri, it.audioPathOrUri) }
      .filter { it.isNotBlank() }
      .toSet()
    val imgDir = managedImagesDir.canonicalFile
    val audDir = managedAudioDir.canonicalFile
    candidates.distinct().forEach { path ->
      if (path.isBlank() || path in referenced) return@forEach
      runCatching {
        val file = File(path).canonicalFile
        val inManagedMedia = file.parentFile == imgDir || file.parentFile == audDir
        if (inManagedMedia && file.exists()) {
          file.delete()
        }
      }
    }
  }

  private fun writeProjectLocked(project: BoxVisionProject) {
    val dst = projectFile(project.id)
    val tmp = File(projectsDir, "${dst.name}.tmp")
    tmp.writeText(ProjectSerializer.serializeProject(project))
    if (!tmp.renameTo(dst)) {
      dst.writeText(tmp.readText())
      tmp.delete()
    }
  }
}
