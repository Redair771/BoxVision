package com.tushick.boxvision.engine.graphics

import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tushick.boxvision.core.model.BoxVisionProject
import com.tushick.boxvision.core.model.ExportFramingMode
import com.tushick.boxvision.engine.audio.AudioTelemetryEngine

@Composable
fun BoomboxGLPreview(
  project: BoxVisionProject,
  hardwareBitmap: Bitmap?,
  telemetryEngine: AudioTelemetryEngine,
  isPlaying: Boolean,
  positionMs: Long,
  modifier: Modifier = Modifier,
  reducedMotionOverride: Boolean = false,
  framingMode: ExportFramingMode = ExportFramingMode.FIT,
  customPanX: Float = 0f,
  customPanY: Float = 0f,
  customZoom: Float = 1f,
  renderScaleOverride: Float? = null,
  rotate90: Boolean = false
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val renderer = remember(telemetryEngine) {
    BoomboxGLRenderer(context.applicationContext, telemetryEngine)
  }
  var glViewRef by remember { mutableStateOf<GLSurfaceView?>(null) }

  LaunchedEffect(
    project,
    isPlaying,
    positionMs,
    reducedMotionOverride,
    framingMode,
    customPanX,
    customPanY,
    customZoom,
    renderScaleOverride,
    rotate90
  ) {
    renderer.updateProjectState(
      project = project,
      playing = isPlaying,
      positionMs = positionMs,
      reducedMotionOverride = reducedMotionOverride,
      framingMode = framingMode,
      customPanX = customPanX,
      customPanY = customPanY,
      customZoom = customZoom,
      renderScaleOverride = renderScaleOverride,
      rotate90 = rotate90
    )
  }

  LaunchedEffect(hardwareBitmap) {
    if (hardwareBitmap != null) {
      renderer.setHardwareBitmap(hardwareBitmap)
    }
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> glViewRef?.onResume()
        Lifecycle.Event.ON_PAUSE -> glViewRef?.onPause()
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      glViewRef?.queueEvent { renderer.release() }
    }
  }

  AndroidView(
    modifier = modifier,
    factory = { ctx ->
      GLSurfaceView(ctx).apply {
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        glViewRef = this
      }
    },
    update = {
      renderer.updateProjectState(
        project = project,
        playing = isPlaying,
        positionMs = positionMs,
        reducedMotionOverride = reducedMotionOverride,
        framingMode = framingMode,
        customPanX = customPanX,
        customPanY = customPanY,
        customZoom = customZoom,
        renderScaleOverride = renderScaleOverride,
        rotate90 = rotate90
      )
      if (hardwareBitmap != null) {
        renderer.setHardwareBitmap(hardwareBitmap)
      }
    }
  )
}
