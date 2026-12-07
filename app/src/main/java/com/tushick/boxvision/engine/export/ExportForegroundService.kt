package com.tushick.boxvision.engine.export

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.tushick.boxvision.core.persistence.ProjectRepository
import com.tushick.boxvision.engine.audio.AudioPlaybackController
import kotlinx.coroutines.*

class ExportForegroundService : Service() {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_CANCEL) {
      ExportStateHolder.cancelExport()
      stopSelf()
      return START_NOT_STICKY
    }

    val projectId = intent?.getStringExtra(EXTRA_PROJECT_ID) ?: run {
      stopSelf()
      return START_NOT_STICKY
    }

    ensureChannel()
    val initialNotif = buildNotification("Preparing BoxVision render…", 0, 100)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      startForeground(NOTIF_ID, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else {
      startForeground(NOTIF_ID, initialNotif)
    }

    if (ExportStateHolder.isRunning()) {
      return START_NOT_STICKY
    }

    ExportStateHolder.update(
      ExportState.Running(
        projectId = projectId,
        projectName = "Project",
        progress = 0f,
        renderedFrames = 0,
        totalFrames = 1,
        elapsedMs = 0L,
        estimatedRemainingMs = null
      )
    )
    val job = serviceScope.launch {
      var audioController: AudioPlaybackController? = null
      var resolvedName = "Project"
      try {
        val repo = ProjectRepository(applicationContext)
        val project = repo.getProject(projectId)
          ?: throw IllegalStateException("Project not found for export")
        resolvedName = project.name
        audioController = AudioPlaybackController(applicationContext)
        val engine = VideoExportEngine(applicationContext)
        ExportStateHolder.update(
          ExportState.Running(
            projectId = project.id,
            projectName = project.name,
            progress = 0f,
            renderedFrames = 0,
            totalFrames = 1,
            elapsedMs = 0L,
            estimatedRemainingMs = null
          )
        )
        engine.exportProject(project, audioController) { frame, total ->
          val mgr = getSystemService(NotificationManager::class.java)
          mgr.notify(
            NOTIF_ID,
            buildNotification("Rendering MP4 ($frame / $total frames)…", frame, total)
          )
        }
      } catch (_: CancellationException) {
        ExportStateHolder.update(ExportState.Cancelled(projectId = projectId, projectName = resolvedName))
      } catch (e: Exception) {
        ExportStateHolder.update(
          ExportState.Failed(
            projectId = projectId,
            projectName = resolvedName,
            message = e.message ?: "Export error"
          )
        )
      } finally {
        runCatching { audioController?.release() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
      }
    }
    ExportStateHolder.attachJob(job)
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    serviceScope.cancel()
    super.onDestroy()
  }

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val ch = NotificationChannel(CHANNEL_ID, "BoxVision Video Export", NotificationManager.IMPORTANCE_LOW)
      getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }
  }

  private fun buildNotification(text: String, progress: Int, max: Int) =
    NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_media_play)
      .setContentTitle("BoxVision Export")
      .setContentText(text)
      .setOngoing(true)
      .setProgress(max, progress, max <= 1)
      .addAction(
        android.R.drawable.ic_menu_close_clear_cancel,
        "Cancel",
        PendingIntent.getService(
          this,
          1,
          Intent(this, ExportForegroundService::class.java).setAction(ACTION_CANCEL),
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
      )
      .build()

  companion object {
    private const val CHANNEL_ID = "boxvision_export_channel"
    private const val NOTIF_ID = 4402
    const val EXTRA_PROJECT_ID = "extra_project_id"
    const val ACTION_CANCEL = "com.tushick.boxvision.ACTION_CANCEL_EXPORT"

    fun startExport(context: Context, projectId: String) {
      val intent = Intent(context, ExportForegroundService::class.java)
        .putExtra(EXTRA_PROJECT_ID, projectId)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    fun cancelExport(context: Context) {
      ExportStateHolder.cancelExport()
    }
  }
}
