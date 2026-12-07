package com.tushick.boxvision.engine.graphics

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.util.Log
import com.tushick.boxvision.core.model.*
import com.tushick.boxvision.diagnostics.CrashLogger
import com.tushick.boxvision.engine.audio.AudioFrameTelemetry
import com.tushick.boxvision.engine.audio.AudioTelemetryEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

object IdleTelemetrySynthesizer {
  fun resolveTelemetry(
    live: AudioFrameTelemetry,
    playing: Boolean,
    idleAnimation: Boolean,
    reducedMotion: Boolean,
    timeSec: Float
  ): AudioFrameTelemetry {
    if (playing || !idleAnimation) return live
    val ampScale = if (reducedMotion) 0.45f else 1.0f

    val spec96 = FloatArray(96) { i ->
      val breathe = 0.14f +
        0.10f * sin(timeSec * 1.85f + i * 0.16f) +
        0.05f * cos(timeSec * 2.95f - i * 0.10f)
      max(live.spectrum96[i], (breathe * ampScale).coerceIn(0.05f, 0.42f))
    }
    val peaks96 = FloatArray(96) { i ->
      max(live.spectrumPeaks96[i], (spec96[i] + 0.05f * ampScale).coerceIn(0.08f, 0.50f))
    }
    val spec128 = FloatArray(128) { i ->
      val breathe = 0.14f +
        0.10f * sin(timeSec * 1.85f + i * 0.12f) +
        0.05f * cos(timeSec * 2.95f - i * 0.075f)
      max(live.spectrum128[i], (breathe * ampScale).coerceIn(0.05f, 0.42f))
    }
    val peaks128 = FloatArray(128) { i ->
      max(live.spectrumPeaks128[i], (spec128[i] + 0.05f * ampScale).coerceIn(0.08f, 0.50f))
    }
    val wave128 = FloatArray(128) { i ->
      val prev = spec128[(i - 1).coerceAtLeast(0)]
      val next = spec128[(i + 1).coerceAtMost(127)]
      val smooth = prev * 0.2f + spec128[i] * 0.6f + next * 0.2f
      max(live.wave128[i], smooth)
    }

    val spec = FloatArray(64) { i ->
      val sIdx = ((i + 0.5f) / 64f * 96f).toInt().coerceIn(0, 95)
      max(live.spectrum64[i], spec96[sIdx])
    }
    val peaks = FloatArray(64) { i ->
      val sIdx = ((i + 0.5f) / 64f * 96f).toInt().coerceIn(0, 95)
      max(live.spectrumPeaks64[i], peaks96[sIdx])
    }
    val wave = FloatArray(36) { i ->
      val sIdx = (i * 128 / 36).coerceIn(0, 127)
      max(live.wave36[i], wave128[sIdx])
    }
    val scope = FloatArray(128) { i ->
      val hasLiveScope = live.scope128.any { kotlin.math.abs(it) > 0.02f }
      if (hasLiveScope) {
        live.scope128[i]
      } else {
        val s = (sin(timeSec * 2.4f + i * 0.14f) * 0.24f + cos(timeSec * 3.9f - i * 0.08f) * 0.10f) * ampScale
        s.coerceIn(-0.6f, 0.6f)
      }
    }

    val breatheSub = (0.16f + 0.09f * sin(timeSec * 1.4f)) * ampScale
    val breatheBass = (0.18f + 0.10f * sin(timeSec * 1.7f + 0.6f)) * ampScale
    val breatheMid = (0.15f + 0.08f * cos(timeSec * 2.1f)) * ampScale
    val breatheTreble = (0.12f + 0.07f * sin(timeSec * 2.6f + 1.1f)) * ampScale
    val leftIdle = (0.32f + 0.18f * (0.5f + 0.5f * sin(timeSec * 1.65f)) + 0.05f * cos(timeSec * 3.1f)) * ampScale
    val rightIdle = (0.32f + 0.18f * (0.5f + 0.5f * sin(timeSec * 1.65f + 0.65f)) + 0.05f * cos(timeSec * 2.7f)) * ampScale
    val leftFastIdle = (leftIdle + 0.13f * ampScale + 0.07f * ampScale * max(0f, sin(timeSec * 3.2f))).coerceIn(0f, 0.90f)
    val rightFastIdle = (rightIdle + 0.13f * ampScale + 0.07f * ampScale * max(0f, sin(timeSec * 3.2f + 0.8f))).coerceIn(0f, 0.90f)
    val leftPeakIdle = (leftIdle + 0.24f * ampScale).coerceIn(leftFastIdle, 0.94f)
    val rightPeakIdle = (rightIdle + 0.24f * ampScale).coerceIn(rightFastIdle, 0.94f)

    return live.copy(
      spectrum64 = spec,
      spectrumPeaks64 = peaks,
      wave36 = wave,
      scope128 = scope,
      spectrum96 = spec96,
      spectrumPeaks96 = peaks96,
      spectrum128 = spec128,
      spectrumPeaks128 = peaks128,
      wave128 = wave128,
      subBass = max(live.subBass, breatheSub),
      bass = max(live.bass, breatheBass),
      lowMid = max(live.lowMid, breatheMid),
      highMid = max(live.highMid, breatheMid * 0.9f),
      treble = max(live.treble, breatheTreble),
      transientFlux = max(live.transientFlux, (0.14f + 0.08f * max(0f, sin(timeSec * 1.5f))) * ampScale),
      leftRms = max(live.leftRms, leftIdle),
      rightRms = max(live.rightRms, rightIdle),
      leftFastPeak = max(live.leftFastPeak, leftFastIdle),
      rightFastPeak = max(live.rightFastPeak, rightFastIdle),
      leftPeak = max(live.leftPeak, leftPeakIdle),
      rightPeak = max(live.rightPeak, rightPeakIdle)
    )
  }

  fun computeQuadAspect(quad: PinGeometry.Quad, imageWidth: Int, imageHeight: Int): Float {
    val imgW = imageWidth.coerceAtLeast(1).toFloat()
    val imgH = imageHeight.coerceAtLeast(1).toFloat()
    val topW = hypot(
      (quad.topRight.x - quad.topLeft.x) * imgW / 1000f,
      (quad.topRight.y - quad.topLeft.y) * imgH / 1000f
    )
    val leftH = hypot(
      (quad.bottomLeft.x - quad.topLeft.x) * imgW / 1000f,
      (quad.bottomLeft.y - quad.topLeft.y) * imgH / 1000f
    )
    return (topW / max(leftH, 1f)).coerceIn(0.35f, 24.0f)
  }
}

class BoomboxGLRenderer(
  private val context: Context,
  private val telemetrySource: AudioTelemetryEngine
) : GLSurfaceView.Renderer {

  private var baseProgram = 0
  private var quadProgram = 0
  private var hardwarePinProgram = 0
  private var decalProgram = 0
  private var photoTexId = 0
  private var spectrumTexId = 0
  private var decalTexId = 0
  private var progressTexId = 0
  private var quadVbo = 0
  private var quadVao = 0
  private var scaleFbo = 0
  private var scaleFboTex = 0
  private var scaleFboW = 0
  private var scaleFboH = 0

  private var viewWidth = 1080
  private var viewHeight = 1920
  private var imageWidth = 900
  private var imageHeight = 1200

  @Volatile
  private var activeProject: BoxVisionProject? = null

  @Volatile
  private var pendingBitmap: Bitmap? = null

  @Volatile
  private var isPlayingAudio = false

  @Volatile
  private var playbackPositionMs = 0L

  @Volatile
  private var globalReducedMotion = false

  @Volatile
  private var previewFramingMode = ExportFramingMode.FIT

  @Volatile
  private var previewCustomPanX = 0f

  @Volatile
  private var previewCustomPanY = 0f

  @Volatile
  private var previewCustomZoom = 1f

  @Volatile
  private var previewRenderScale = 1f

  @Volatile
  private var previewRotate90 = false

  private val metadataBuilder = MetadataBitmapBuilder(context)
  private val decalBuilder = DecalBitmapBuilder(context)
  private val progressBuilder = ProgressBarBitmapBuilder(context)
  private val spectrumPixels = ByteBuffer.allocateDirect(128 * 4 * 4).order(ByteOrder.nativeOrder())

  // Animated hardware physics state (non-Compose, zero-allocation)
  private var ringProgress = 1f
  private var ringIntensity = 0f
  private var reelAngleRad = 0f
  private var vuNeedleSmoothed = 0f
  private var lastFrameNs = System.nanoTime()
  private var elapsedSec = 0f
  private var lastNoteSpawnSec = -10f
  private var lastIdleRingSec = -10f
  private var lastMetaQuantizedBucket = Long.MIN_VALUE
  private var lastProgressSignature = ""
  private val pinMetaTextures = mutableMapOf<String, Pair<Int, String>>()

  private data class NoteParticle(
    var pinId: String = "",
    var x: Float = 0f,
    var y: Float = 0f,
    var size: Float = 0.03f,
    var alpha: Float = 0f,
    var vx: Float = 0f,
    var vy: Float = 0f,
    var rotRad: Float = 0f,
    var variant: Float = 0f,
    var glowPulse: Float = 0.5f
  )

  private val notesPool = Array(8) { NoteParticle() }
  private var nextNoteSlot = 0

  fun updateProjectState(
    project: BoxVisionProject,
    playing: Boolean,
    positionMs: Long,
    reducedMotionOverride: Boolean = false,
    framingMode: ExportFramingMode = ExportFramingMode.FIT,
    customPanX: Float = 0f,
    customPanY: Float = 0f,
    customZoom: Float = 1f,
    renderScaleOverride: Float? = null,
    rotate90: Boolean = false
  ) {
    activeProject = project
    isPlayingAudio = playing
    playbackPositionMs = positionMs
    globalReducedMotion = reducedMotionOverride
    previewFramingMode = framingMode
    previewCustomPanX = customPanX
    previewCustomPanY = customPanY
    previewCustomZoom = customZoom
    previewRenderScale = (renderScaleOverride ?: project.visualConfig.effectiveRenderScale()).coerceIn(0.35f, 1.5f)
    previewRotate90 = rotate90
  }

  fun setHardwareBitmap(bitmap: Bitmap?) {
    if (bitmap != null) {
      imageWidth = bitmap.width.coerceAtLeast(1)
      imageHeight = bitmap.height.coerceAtLeast(1)
      pendingBitmap = bitmap
    }
  }

  override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
    initGlResources()
  }

  override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
    viewWidth = width.coerceAtLeast(1)
    viewHeight = height.coerceAtLeast(1)
    GLES30.glViewport(0, 0, viewWidth, viewHeight)
  }

  override fun onDrawFrame(gl: GL10?) {
    val nowNs = System.nanoTime()
    val dtSec = ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
    lastFrameNs = nowNs
    val project = activeProject ?: return
    val telemetry = telemetrySource.currentSnapshot()
    val scale = previewRenderScale
    val useScaleFbo = kotlin.math.abs(scale - 1f) > 0.02f && viewWidth >= 64 && viewHeight >= 64
    val scaledW = if (useScaleFbo) (viewWidth * scale).toInt().coerceAtLeast(64) else viewWidth
    val scaledH = if (useScaleFbo) (viewHeight * scale).toInt().coerceAtLeast(64) else viewHeight

    val fboReady = if (useScaleFbo) ensureScaleFbo(scaledW, scaledH) else false
    if (fboReady) {
      GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, scaleFbo)
      renderFrameInternal(
        project = project,
        rawTelemetry = telemetry,
        dtSec = dtSec,
        positionMs = playbackPositionMs,
        playing = isPlayingAudio,
        targetWidth = scaledW,
        targetHeight = scaledH,
        framingMode = previewFramingMode,
        customPanX = previewCustomPanX,
        customPanY = previewCustomPanY,
        customZoom = previewCustomZoom,
        reducedMotionOverride = globalReducedMotion,
        rotate90 = previewRotate90
      )
      GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, scaleFbo)
      GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
      GLES30.glBlitFramebuffer(
        0, 0, scaledW, scaledH,
        0, 0, viewWidth, viewHeight,
        GLES30.GL_COLOR_BUFFER_BIT,
        GLES30.GL_LINEAR
      )
      GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
      GLES30.glViewport(0, 0, viewWidth, viewHeight)
    } else {
      GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
      renderFrameInternal(
        project = project,
        rawTelemetry = telemetry,
        dtSec = dtSec,
        positionMs = playbackPositionMs,
        playing = isPlayingAudio,
        targetWidth = viewWidth,
        targetHeight = viewHeight,
        framingMode = previewFramingMode,
        customPanX = previewCustomPanX,
        customPanY = previewCustomPanY,
        customZoom = previewCustomZoom,
        reducedMotionOverride = globalReducedMotion,
        rotate90 = previewRotate90
      )
    }
  }

  /**
   * Used by off-screen EGL14 MP4 Export for exact deterministic frame rendering.
   */
  fun initGlResources() {
    scaleFbo = 0
    scaleFboTex = 0
    scaleFboW = 0
    scaleFboH = 0
    pinMetaTextures.clear()
    baseProgram = compileProgram(VisualizerShaders.FULLSCREEN_VERTEX_SHADER, VisualizerShaders.HARDWARE_BASE_FRAGMENT_SHADER)
    quadProgram = compileProgram(VisualizerShaders.FULLSCREEN_VERTEX_SHADER, VisualizerShaders.QUAD_VISUALIZER_FRAGMENT_SHADER)
    hardwarePinProgram = compileProgram(VisualizerShaders.FULLSCREEN_VERTEX_SHADER, VisualizerShaders.HARDWARE_PIN_OVERLAY_FRAGMENT_SHADER)
    decalProgram = compileProgram(VisualizerShaders.FULLSCREEN_VERTEX_SHADER, VisualizerShaders.DECAL_OVERLAY_FRAGMENT_SHADER)

    val vertices = floatArrayOf(
      -1f, -1f, 0f, 1f,
      1f, -1f, 1f, 1f,
      -1f, 1f, 0f, 0f,
      1f, 1f, 1f, 0f
    )
    val vb: FloatBuffer = ByteBuffer.allocateDirect(vertices.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    vb.put(vertices).position(0)

    val vaos = IntArray(1)
    val vbos = IntArray(1)
    GLES30.glGenVertexArrays(1, vaos, 0)
    GLES30.glGenBuffers(1, vbos, 0)
    quadVao = vaos[0]
    quadVbo = vbos[0]

    GLES30.glBindVertexArray(quadVao)
    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
    GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, vb, GLES30.GL_STATIC_DRAW)
    GLES30.glEnableVertexAttribArray(0)
    GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, 0)
    GLES30.glEnableVertexAttribArray(1)
    GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, 8)
    GLES30.glBindVertexArray(0)

    val tex = IntArray(4)
    GLES30.glGenTextures(4, tex, 0)
    photoTexId = tex[0]
    spectrumTexId = tex[1]
    decalTexId = tex[2]
    progressTexId = tex[3]

    listOf(photoTexId, spectrumTexId, decalTexId, progressTexId).forEach { id ->
      GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
      GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
      GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
      GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
      GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
    }
    GLES30.glEnable(GLES30.GL_BLEND)
    GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
  }

  fun renderDeterministicFrame(
    project: BoxVisionProject,
    telemetry: AudioFrameTelemetry,
    dtSec: Float,
    positionMs: Long,
    targetWidth: Int,
    targetHeight: Int,
    reducedMotionOverride: Boolean = false
  ) {
    renderFrameInternal(
      project = project,
      rawTelemetry = telemetry,
      dtSec = dtSec,
      positionMs = positionMs,
      playing = true,
      targetWidth = targetWidth,
      targetHeight = targetHeight,
      framingMode = project.exportConfig.framingMode,
      customPanX = project.exportConfig.customPanX,
      customPanY = project.exportConfig.customPanY,
      customZoom = project.exportConfig.customZoom,
      reducedMotionOverride = reducedMotionOverride,
      rotate90 = false
    )
  }

  private fun renderFrameInternal(
    project: BoxVisionProject,
    rawTelemetry: AudioFrameTelemetry,
    dtSec: Float,
    positionMs: Long,
    playing: Boolean,
    targetWidth: Int,
    targetHeight: Int,
    framingMode: ExportFramingMode,
    customPanX: Float,
    customPanY: Float,
    customZoom: Float,
    reducedMotionOverride: Boolean,
    rotate90: Boolean
  ) {
    pendingBitmap?.let { bmp ->
      pendingBitmap = null
      GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, photoTexId)
      GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
    }

    val vCfg = project.visualConfig
    val motion = vCfg.motionFx
    val effectiveReducedMotion = motion.reducedMotion || reducedMotionOverride
    val speedMul = if (effectiveReducedMotion) 0.35f else motion.animationSpeed
    elapsedSec += dtSec * speedMul

    val telemetry = IdleTelemetrySynthesizer.resolveTelemetry(
      live = rawTelemetry,
      playing = playing,
      idleAnimation = motion.idleAnimation,
      reducedMotion = effectiveReducedMotion,
      timeSec = elapsedSec
    )

    // Upload 128x4 high-res spectrum/wave/peak/scope + 96-band discrete texture
    // Row 0 (y=0.125): r=spectrum128, g=wave128
    // Row 1 (y=0.375): r=spectrumPeaks128, g=scope128
    // Row 2 (y=0.625): r=spectrum96 (cols 0..95), g=spectrumPeaks96 (cols 0..95)
    // Row 3 (y=0.875): r=spectrum128, g=wave128 (padding mirror)
    spectrumPixels.clear()
    for (i in 0 until 128) {
      val s = (telemetry.spectrum128[i] * 255f).toInt().coerceIn(0, 255)
      val w = (telemetry.wave128[i] * 255f).toInt().coerceIn(0, 255)
      spectrumPixels.put(s.toByte())
      spectrumPixels.put(w.toByte())
      spectrumPixels.put(0.toByte())
      spectrumPixels.put(255.toByte())
    }
    for (i in 0 until 128) {
      val p = (telemetry.spectrumPeaks128[i] * 255f).toInt().coerceIn(0, 255)
      val sc = (((telemetry.scope128[i] + 1f) * 0.5f) * 255f).toInt().coerceIn(0, 255)
      spectrumPixels.put(p.toByte())
      spectrumPixels.put(sc.toByte())
      spectrumPixels.put(0.toByte())
      spectrumPixels.put(255.toByte())
    }
    for (i in 0 until 128) {
      val idx96 = i.coerceIn(0, 95)
      val s96 = (telemetry.spectrum96[idx96] * 255f).toInt().coerceIn(0, 255)
      val p96 = (telemetry.spectrumPeaks96[idx96] * 255f).toInt().coerceIn(0, 255)
      spectrumPixels.put(s96.toByte())
      spectrumPixels.put(p96.toByte())
      spectrumPixels.put(0.toByte())
      spectrumPixels.put(255.toByte())
    }
    for (i in 0 until 128) {
      val s = (telemetry.spectrum128[i] * 255f).toInt().coerceIn(0, 255)
      val w = (telemetry.wave128[i] * 255f).toInt().coerceIn(0, 255)
      spectrumPixels.put(s.toByte())
      spectrumPixels.put(w.toByte())
      spectrumPixels.put(0.toByte())
      spectrumPixels.put(255.toByte())
    }
    spectrumPixels.position(0)
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, spectrumTexId)
    GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, 128, 4, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, spectrumPixels)

    val totalDurMs = project.audioMetadata.durationMs.coerceAtLeast(0L)
    val trimEndMs = if (project.trimEndMs <= 0L || project.trimEndMs > totalDurMs) totalDurMs else project.trimEndMs
    val trimStartMs = project.trimStartMs.coerceIn(0L, (trimEndMs - 500L).coerceAtLeast(0L))
    val effectiveDurMs = project.effectiveDurationMs().takeIf { it > 0L } ?: totalDurMs
    val effectivePosMs = (positionMs - trimStartMs).coerceIn(0L, effectiveDurMs.coerceAtLeast(0L))
    val effectiveProgress = if (effectiveDurMs > 0L) {
      (effectivePosMs.toFloat() / effectiveDurMs.toFloat()).coerceIn(0f, 1f)
    } else {
      telemetry.playbackProgress.coerceIn(0f, 1f)
    }

    // Resolve layer configs & opacities
    fun layerOf(id: StudioLayerId): LayerConfig =
      vCfg.layers.firstOrNull { it.layerId == id } ?: LayerConfig(id)

    fun layerOpacity(id: StudioLayerId): Float {
      val l = layerOf(id)
      return if (l.visible) l.opacity.coerceIn(0f, 1f) else 0f
    }

    // Evaluate Visual Lab reactivity signal routing
    fun evalReactivity(target: VisualTargetProperty, fallback: Float): Float {
      val mapping = vCfg.reactivityMappings.firstOrNull { it.target == target } ?: return fallback
      return AudioTelemetryEngine.evaluateReactivityMapping(mapping, telemetry)
    }

    val spPhysics = vCfg.speakerPhysics
    val speakerOpacity = layerOpacity(StudioLayerId.SPEAKER_CONES)
    val ringOpacity = layerOpacity(StudioLayerId.SPEAKER_RINGS)
    val reelOpacity = layerOpacity(StudioLayerId.CASSETTE_REELS)
    val vuOpacity = layerOpacity(StudioLayerId.VU_NEEDLE)
    val ledOpacity = layerOpacity(StudioLayerId.POWER_LEDS)
    val noteOpacity = layerOpacity(StudioLayerId.MUSIC_NOTES)
    val postOpacity = layerOpacity(StudioLayerId.POST_PROCESSING)
    val mainScreenOpacity = layerOpacity(StudioLayerId.MAIN_SCREEN)
    val metersOpacity = layerOpacity(StudioLayerId.HARDWARE_METERS)
    val progressOpacity = layerOpacity(StudioLayerId.PROGRESS_BAR)
    val decalOpacity = layerOpacity(StudioLayerId.CUSTOM_DECALS)

    val speakerSignal = evalReactivity(
      VisualTargetProperty.SPEAKER_DISPLACEMENT,
      telemetry.subBass * 0.7f + telemetry.bass * 0.3f
    )
    val ringSignal = evalReactivity(VisualTargetProperty.SPEAKER_RING_BURST, telemetry.transientFlux)
    val eqSignal = evalReactivity(
      VisualTargetProperty.EQ_BAR_HEIGHT,
      (telemetry.subBass + telemetry.bass + telemetry.lowMid + telemetry.highMid + telemetry.treble) / 5f
    )
    val noteSignal = evalReactivity(VisualTargetProperty.PARTICLE_SPAWN, telemetry.transientFlux)
    val vuSignal = evalReactivity(
      VisualTargetProperty.VU_NEEDLE_SWING,
      (telemetry.leftRms + telemetry.rightRms) * 0.5f
    )
    val ledSignal = evalReactivity(
      VisualTargetProperty.POWER_LED_PULSE,
      max(telemetry.transientFlux, telemetry.subBass * 0.85f)
    )
    val glowMod = vCfg.reactivityMappings.firstOrNull { it.target == VisualTargetProperty.GLOW_INTENSITY }
      ?.let { 0.5f + AudioTelemetryEngine.evaluateReactivityMapping(it, telemetry) } ?: motion.glow
    val reelMod = vCfg.reactivityMappings.firstOrNull { it.target == VisualTargetProperty.REEL_SPEED }
      ?.let { 0.4f + AudioTelemetryEngine.evaluateReactivityMapping(it, telemetry) * 1.4f } ?: 1f

    // Update animated hardware physics (including gentle ambient ring pulse when idle)
    val ringRate = dtSec / spPhysics.ringLifetime.coerceIn(0.25f, 2f)
    val ringBurstScale = if (effectiveReducedMotion) 0.55f else 1f
    val idleRingDue = !playing && spPhysics.idleMotion && motion.idleAnimation && (elapsedSec - lastIdleRingSec >= 2.2f)
    if ((telemetry.isTransientHit && ringSignal > 0.18f) || (playing && ringSignal > 0.55f && ringProgress > 0.65f)) {
      ringProgress = 0f
      ringIntensity = ((ringSignal * 1.35f + telemetry.subBass * 0.55f).coerceIn(0.35f, 1.45f)) *
        spPhysics.transientPunch * ringOpacity * ringBurstScale
    } else if (idleRingDue && ringOpacity > 0.01f) {
      lastIdleRingSec = elapsedSec
      ringProgress = 0f
      ringIntensity = 0.28f * spPhysics.transientPunch * ringOpacity * ringBurstScale
    } else {
      ringProgress = (ringProgress + ringRate).coerceAtMost(1f)
      ringIntensity *= (1f - dtSec * 1.35f).coerceAtLeast(0f)
    }

    if (playing || (spPhysics.idleMotion && motion.idleAnimation)) {
      val spin = if (playing) 2.3f * reelMod else 0.48f
      reelAngleRad = (reelAngleRad + dtSec * spin * speedMul) % 6.28318f
    }

    val targetVu = (vuSignal * 0.92f).coerceIn(0f, 1f)
    vuNeedleSmoothed += (targetVu - vuNeedleSmoothed) * (dtSec * 12f).coerceIn(0.05f, 0.8f)

    // Update multi-glyph vector music note particle pool with reliable interval cadence
    val noteAnchors = project.calibration.activePins().filter { it.type == PinType.NOTES }
    if (noteOpacity > 0.01f && !effectiveReducedMotion && noteAnchors.isNotEmpty()) {
      val densityScale = motion.particleCount.coerceIn(0.25f, 1.5f)
      val cadenceSec = if (playing) (0.36f / densityScale) else 1.05f
      val sinceLast = elapsedSec - lastNoteSpawnSec
      val hitReady = playing && telemetry.isTransientHit && noteSignal > 0.22f && sinceLast >= 0.14f
      val cadenceReady = (playing || motion.idleAnimation) && sinceLast >= cadenceSec

      if (hitReady || cadenceReady) {
        lastNoteSpawnSec = elapsedSec
        val anchorPin = noteAnchors[nextNoteSlot % noteAnchors.size]
        val anchor = anchorPin.geometry as? PinGeometry.Circle
        if (anchor != null) {
          val slot = notesPool[nextNoteSlot]
          val angle = elapsedSec * 4.1f + nextNoteSlot * 1.3f
          val radiusNorm = anchor.radius / 1000f
          slot.pinId = anchorPin.id
          slot.x = (anchor.centerX / 1000f) + cos(angle) * (radiusNorm * 0.42f)
          slot.y = (anchor.centerY / 1000f) + sin(angle * 0.7f) * (radiusNorm * 0.14f)
          slot.size = (anchor.radius / 2200f).coerceIn(0.022f, 0.062f) * motion.particleSize
          val baseAlpha = if (playing) (0.58f + 0.42f * noteSignal) else 0.55f
          slot.alpha = (baseAlpha * noteOpacity * anchorPin.opacity.coerceIn(0f, 1f)).coerceIn(0f, 1f)
          slot.vx = sin(angle) * 0.035f
          slot.vy = -(if (playing) 0.15f else 0.09f) * speedMul
          slot.rotRad = sin(angle * 0.8f) * 0.22f
          slot.variant = if (nextNoteSlot % 2 == 0) 0f else 1f
          slot.glowPulse = if (playing) noteSignal.coerceIn(0.2f, 1f) else 0.45f
          nextNoteSlot = (nextNoteSlot + 1) % notesPool.size
        }
      }
    }
    notesPool.forEach { n ->
      if (n.alpha > 0f) {
        n.x += n.vx * dtSec + sin(elapsedSec * 3.5f + n.rotRad * 5f) * 0.012f * dtSec
        n.y += n.vy * dtSec
        n.alpha = (n.alpha - dtSec * (if (playing) 0.46f else 0.34f)).coerceAtLeast(0f)
      }
    }

    GLES30.glViewport(0, 0, targetWidth, targetHeight)
    GLES30.glClearColor(0.043f, 0.051f, 0.067f, 1f)
    GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

    val accentRgb = parseHexRgb(vCfg.colorLab.globalAccentHex)
    val peakRgb = parseHexRgb(vCfg.colorLab.peakColorHex)
    val bgTintRgb = parseHexRgb(vCfg.colorLab.backgroundTintHex)
    val glowColorRgb = parseHexRgb(vCfg.colorLab.glowColorHex)
    val sortedStops = vCfg.colorLab.gradientStops.sortedBy { it.position }
    val gradStartRgb = sortedStops.firstOrNull()?.colorHex?.let(::parseHexRgb) ?: accentRgb
    val gradEndRgb = sortedStops.lastOrNull()?.colorHex?.let(::parseHexRgb) ?: accentRgb
    val hasGrad = if (sortedStops.size >= 2) 1f else 0f

    fun layerColorRgb(id: StudioLayerId): FloatArray =
      layerOf(id).customColorHex?.let(::parseHexRgb) ?: accentRgb

    // Pass 1: Hardware Photo + Speaker Warp + Rings + Reels + VU + LEDs + Notes + PostFX
    GLES30.glUseProgram(baseProgram)
    GLES30.glBindVertexArray(quadVao)
    GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, photoTexId)
    GLES30.glUniform1i(GLES30.glGetUniformLocation(baseProgram, "uPhotoTex"), 0)
    GLES30.glUniform2f(GLES30.glGetUniformLocation(baseProgram, "uViewSize"), targetWidth.toFloat(), targetHeight.toFloat())
    GLES30.glUniform2f(GLES30.glGetUniformLocation(baseProgram, "uImageSize"), imageWidth.toFloat(), imageHeight.toFloat())
    GLES30.glUniform1i(GLES30.glGetUniformLocation(baseProgram, "uFramingMode"), framingMode.ordinal)
    GLES30.glUniform3f(GLES30.glGetUniformLocation(baseProgram, "uCustomTransform"), customPanX, customPanY, customZoom)
    GLES30.glUniform1i(GLES30.glGetUniformLocation(baseProgram, "uRotate90"), if (rotate90) 1 else 0)
    GLES30.glUniform3f(GLES30.glGetUniformLocation(baseProgram, "uAccentColor"), accentRgb[0], accentRgb[1], accentRgb[2])
    GLES30.glUniform3f(GLES30.glGetUniformLocation(baseProgram, "uGlowColor"), glowColorRgb[0], glowColorRgb[1], glowColorRgb[2])

    val ringCol = layerColorRgb(StudioLayerId.SPEAKER_RINGS)
    val reelCol = layerColorRgb(StudioLayerId.CASSETTE_REELS)
    val vuCol = layerColorRgb(StudioLayerId.VU_NEEDLE)
    val ledCol = layerColorRgb(StudioLayerId.POWER_LEDS)
    val noteCol = layerColorRgb(StudioLayerId.MUSIC_NOTES)
    GLES30.glUniform3f(GLES30.glGetUniformLocation(baseProgram, "uRingColor"), ringCol[0], ringCol[1], ringCol[2])
    GLES30.glUniform3f(GLES30.glGetUniformLocation(baseProgram, "uReelColor"), reelCol[0], reelCol[1], reelCol[2])
    GLES30.glUniform3f(GLES30.glGetUniformLocation(baseProgram, "uVuColor"), vuCol[0], vuCol[1], vuCol[2])
    GLES30.glUniform3f(GLES30.glGetUniformLocation(baseProgram, "uLedColor"), ledCol[0], ledCol[1], ledCol[2])
    GLES30.glUniform3f(GLES30.glGetUniformLocation(baseProgram, "uNoteColor"), noteCol[0], noteCol[1], noteCol[2])
    GLES30.glUniform4f(
      GLES30.glGetUniformLocation(baseProgram, "uHardwareOpacities"),
      reelOpacity,
      vuOpacity,
      ledOpacity,
      postOpacity
    )

    val activePins = project.calibration.activePins()
    val bottomMostQuadIdx = activePins.indexOfLast { it.geometry is PinGeometry.Quad }
    val belowQuadPins = if (bottomMostQuadIdx < 0) {
      activePins.asReversed()
    } else {
      activePins.subList(bottomMostQuadIdx + 1, activePins.size).asReversed()
    }

    val speakers = if (speakerOpacity > 0.01f || ringOpacity > 0.01f) {
      activePins.asReversed().filter { it.type == PinType.SPEAKER }.take(6)
    } else emptyList()
    GLES30.glUniform1i(GLES30.glGetUniformLocation(baseProgram, "uSpeakerCount"), speakers.size)
    val spArray = FloatArray(6 * 4)
    val spOpArray = FloatArray(6)
    speakers.forEachIndexed { idx, pin ->
      val c = pin.geometry as? PinGeometry.Circle ?: return@forEachIndexed
      val channelSig = if (spPhysics.linkLeftRight) {
        speakerSignal
      } else {
        if (pin.id.endsWith("_r") || c.centerX > 500f) telemetry.rightRms else telemetry.leftRms
      }
      val pinOp = pin.opacity.coerceIn(0f, 1f)
      val bassWarp = channelSig * spPhysics.bassSensitivity * spPhysics.coneDisplacement * motion.intensity * speakerOpacity * pinOp
      spArray[idx * 4] = c.centerX / 1000f
      spArray[idx * 4 + 1] = c.centerY / 1000f
      spArray[idx * 4 + 2] = c.radius / 1000f
      spArray[idx * 4 + 3] = bassWarp
      spOpArray[idx] = pinOp
    }
    GLES30.glUniform4fv(GLES30.glGetUniformLocation(baseProgram, "uSpeakers"), 6, spArray, 0)
    GLES30.glUniform1fv(GLES30.glGetUniformLocation(baseProgram, "uSpeakerOpacities"), 6, spOpArray, 0)
    GLES30.glUniform4f(
      GLES30.glGetUniformLocation(baseProgram, "uRingState"),
      ringProgress,
      if (ringOpacity > 0.01f) ringIntensity else 0f,
      spPhysics.ringSize,
      spPhysics.ringGlow * glowMod
    )

    val reels = if (reelOpacity > 0.01f) belowQuadPins.filter { it.type == PinType.REEL }.take(4) else emptyList()
    GLES30.glUniform1i(GLES30.glGetUniformLocation(baseProgram, "uReelCount"), reels.size)
    val rlArray = FloatArray(4 * 4)
    val rlOpArray = FloatArray(4)
    reels.forEachIndexed { idx, pin ->
      val a = pin.geometry as? PinGeometry.Anchor ?: return@forEachIndexed
      rlArray[idx * 4] = a.centerX / 1000f
      rlArray[idx * 4 + 1] = a.centerY / 1000f
      rlArray[idx * 4 + 2] = a.radius / 1000f
      rlArray[idx * 4 + 3] = reelAngleRad
      rlOpArray[idx] = pin.opacity.coerceIn(0f, 1f)
    }
    GLES30.glUniform4fv(GLES30.glGetUniformLocation(baseProgram, "uReels"), 4, rlArray, 0)
    GLES30.glUniform1fv(GLES30.glGetUniformLocation(baseProgram, "uReelOpacities"), 4, rlOpArray, 0)

    val vus = if (vuOpacity > 0.01f) belowQuadPins.filter { it.type == PinType.VU_METER }.take(2) else emptyList()
    GLES30.glUniform1i(GLES30.glGetUniformLocation(baseProgram, "uVuCount"), vus.size)
    val vuArray = FloatArray(2 * 4)
    val vuOpArray = FloatArray(2)
    vus.forEachIndexed { idx, pin ->
      val a = pin.geometry as? PinGeometry.Anchor ?: return@forEachIndexed
      vuArray[idx * 4] = a.centerX / 1000f
      vuArray[idx * 4 + 1] = a.centerY / 1000f
      vuArray[idx * 4 + 2] = a.radius / 1000f
      vuArray[idx * 4 + 3] = vuNeedleSmoothed
      vuOpArray[idx] = pin.opacity.coerceIn(0f, 1f)
    }
    GLES30.glUniform4fv(GLES30.glGetUniformLocation(baseProgram, "uVuMeters"), 2, vuArray, 0)
    GLES30.glUniform1fv(GLES30.glGetUniformLocation(baseProgram, "uVuOpacities"), 2, vuOpArray, 0)

    val allActiveLeds = if (ledOpacity > 0.01f) activePins.filter { it.type == PinType.POWER_LED } else emptyList()
    val ledIndexMap = allActiveLeds.withIndex().associate { (i, p) -> p.id to i }
    val leds = belowQuadPins.filter { it.type == PinType.POWER_LED }.take(4)
    GLES30.glUniform1i(GLES30.glGetUniformLocation(baseProgram, "uLedCount"), leds.size)
    val ldArray = FloatArray(4 * 4)
    val ldOpArray = FloatArray(4)
    leds.forEachIndexed { idx, pin ->
      val a = pin.geometry as? PinGeometry.Anchor ?: return@forEachIndexed
      val pulsePhaseIdx = ledIndexMap[pin.id] ?: idx
      val pulse = if (playing) ledSignal else (0.38f + 0.32f * (0.5f + 0.5f * sin(elapsedSec * 2.2f + pulsePhaseIdx)))
      ldArray[idx * 4] = a.centerX / 1000f
      ldArray[idx * 4 + 1] = a.centerY / 1000f
      ldArray[idx * 4 + 2] = a.radius / 1000f
      ldArray[idx * 4 + 3] = pulse
      ldOpArray[idx] = pin.opacity.coerceIn(0f, 1f)
    }
    GLES30.glUniform4fv(GLES30.glGetUniformLocation(baseProgram, "uLeds"), 4, ldArray, 0)
    GLES30.glUniform1fv(GLES30.glGetUniformLocation(baseProgram, "uLedOpacities"), 4, ldOpArray, 0)

    val belowNoteIds = belowQuadPins.filter { it.type == PinType.NOTES }.map { it.id }.toSet()
    val activeNoteIds = activePins.filter { it.type == PinType.NOTES }.map { it.id }.toSet()
    val baseNotes = if (noteOpacity > 0.01f && belowNoteIds.isNotEmpty()) {
      notesPool.filter { n ->
        n.alpha > 0.01f && (n.pinId in belowNoteIds || (n.pinId !in activeNoteIds && belowNoteIds.isNotEmpty()))
      }
    } else emptyList()
    GLES30.glUniform1i(GLES30.glGetUniformLocation(baseProgram, "uNoteCount"), baseNotes.size)
    val ntArray = FloatArray(8 * 4)
    val ntMetaArray = FloatArray(8 * 4)
    baseNotes.forEachIndexed { idx, n ->
      ntArray[idx * 4] = n.x
      ntArray[idx * 4 + 1] = n.y
      ntArray[idx * 4 + 2] = n.size
      ntArray[idx * 4 + 3] = n.alpha * noteOpacity
      ntMetaArray[idx * 4] = n.rotRad
      ntMetaArray[idx * 4 + 1] = n.variant
      ntMetaArray[idx * 4 + 2] = n.glowPulse
      ntMetaArray[idx * 4 + 3] = 0f
    }
    GLES30.glUniform4fv(GLES30.glGetUniformLocation(baseProgram, "uNotes"), 8, ntArray, 0)
    GLES30.glUniform4fv(GLES30.glGetUniformLocation(baseProgram, "uNoteMeta"), 8, ntMetaArray, 0)

    val bloomVal = motion.bloom * vCfg.qualityTier.bloomFactor * glowMod * (if (effectiveReducedMotion) 0.65f else 1f)
    val caVal = motion.chromaticAberration * (if (effectiveReducedMotion) 0.35f else 1f)
    GLES30.glUniform4f(
      GLES30.glGetUniformLocation(baseProgram, "uPostFx"),
      bloomVal,
      motion.scanlines,
      motion.grain,
      motion.vignette
    )
    GLES30.glUniform2f(GLES30.glGetUniformLocation(baseProgram, "uExtraFx"), caVal, elapsedSec)
    GLES30.glUniform1f(GLES30.glGetUniformLocation(baseProgram, "uBypassFx"), if (motion.bypassPostFx || postOpacity <= 0.01f) 1f else 0f)
    GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

    // Pass 2: Strict bottom-to-top Z-ordered stack (Quads + any Reels/VU/LED/Notes layered above a Quad)
    if (bottomMostQuadIdx >= 0) {
      val screenCustomCol = layerOf(StudioLayerId.MAIN_SCREEN).customColorHex?.let(::parseHexRgb)
      val metersCustomCol = layerOf(StudioLayerId.HARDWARE_METERS).customColorHex?.let(::parseHexRgb)
      val progressCustomCol = layerOf(StudioLayerId.PROGRESS_BAR).customColorHex?.let(::parseHexRgb)

      val progressAccent = progressCustomCol ?: accentRgb
      val posSec = effectivePosMs / 1000L
      val durSec = effectiveDurMs / 1000L
      val progSig = "$posSec|$durSec|${progressAccent[0]}|${progressAccent[1]}|${progressAccent[2]}"
      if (progSig != lastProgressSignature) {
        lastProgressSignature = progSig
        val progBmp = progressBuilder.renderTimestampTiles(effectivePosMs, effectiveDurMs, progressAccent)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, progressTexId)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, progBmp, 0)
      }

      val eqDrive = (0.50f + eqSignal * 0.95f) * motion.intensity
      var quadSharedBound = false
      var hwSharedBound = false
      var currentPassProgram = 0

      for (idx in bottomMostQuadIdx downTo 0) {
        val pin = activePins[idx]
        if (pin.geometry is PinGeometry.Quad) {
          val quad = pin.geometry
          val (quadMode, layerAlpha, customCol) = when (pin.type) {
            PinType.SCREEN -> if (mainScreenOpacity > 0.01f) Triple(0, mainScreenOpacity, screenCustomCol) else continue
            PinType.WAVE_DISPLAY -> if (metersOpacity > 0.01f) Triple(1, metersOpacity, metersCustomCol) else continue
            PinType.EQ_METER -> if (metersOpacity > 0.01f) Triple(2, metersOpacity, metersCustomCol) else continue
            PinType.LR_RMS -> if (metersOpacity > 0.01f) Triple(3, metersOpacity, metersCustomCol) else continue
            PinType.LR_PEAK -> if (metersOpacity > 0.01f) Triple(4, metersOpacity, metersCustomCol) else continue
            PinType.PROGRESS -> if (progressOpacity > 0.01f) Triple(5, progressOpacity, progressCustomCol) else continue
            PinType.TRACK_TITLE, PinType.ARTIST, PinType.METADATA_CARD -> {
              val metaLayer = layerOf(StudioLayerId.METADATA_TYPE)
              val mOpacity = if (metaLayer.visible) metaLayer.opacity.coerceIn(0f, 1f) else 0f
              if (mOpacity > 0.01f) {
                Triple(6, mOpacity, metaLayer.customColorHex?.let(::parseHexRgb))
              } else {
                continue
              }
            }
            else -> continue
          }

          if (currentPassProgram != quadProgram) {
            GLES30.glUseProgram(quadProgram)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            currentPassProgram = quadProgram
            if (!quadSharedBound) {
              GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
              GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, spectrumTexId)
              GLES30.glUniform1i(GLES30.glGetUniformLocation(quadProgram, "uSpectrumTex"), 0)
              GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
              GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, progressTexId)
              GLES30.glUniform1i(GLES30.glGetUniformLocation(quadProgram, "uProgressTex"), 2)

              GLES30.glUniform2f(GLES30.glGetUniformLocation(quadProgram, "uViewSize"), targetWidth.toFloat(), targetHeight.toFloat())
              GLES30.glUniform2f(GLES30.glGetUniformLocation(quadProgram, "uImageSize"), imageWidth.toFloat(), imageHeight.toFloat())
              GLES30.glUniform1i(GLES30.glGetUniformLocation(quadProgram, "uFramingMode"), framingMode.ordinal)
              GLES30.glUniform3f(GLES30.glGetUniformLocation(quadProgram, "uCustomTransform"), customPanX, customPanY, customZoom)
              GLES30.glUniform1i(GLES30.glGetUniformLocation(quadProgram, "uRotate90"), if (rotate90) 1 else 0)
              GLES30.glUniform3f(GLES30.glGetUniformLocation(quadProgram, "uPeakColor"), peakRgb[0], peakRgb[1], peakRgb[2])
              GLES30.glUniform3f(GLES30.glGetUniformLocation(quadProgram, "uBgTint"), bgTintRgb[0], bgTintRgb[1], bgTintRgb[2])
              GLES30.glUniform3f(GLES30.glGetUniformLocation(quadProgram, "uGlowColor"), glowColorRgb[0], glowColorRgb[1], glowColorRgb[2])
              GLES30.glUniform3f(GLES30.glGetUniformLocation(quadProgram, "uGradStart"), gradStartRgb[0], gradStartRgb[1], gradStartRgb[2])
              GLES30.glUniform3f(GLES30.glGetUniformLocation(quadProgram, "uGradEnd"), gradEndRgb[0], gradEndRgb[1], gradEndRgb[2])
              GLES30.glUniform1f(GLES30.glGetUniformLocation(quadProgram, "uHasGradient"), hasGrad)
              GLES30.glUniform1f(GLES30.glGetUniformLocation(quadProgram, "uGridEnabled"), if (vCfg.spectrum.showDbGrid) 1f else 0f)
              GLES30.glUniform1f(GLES30.glGetUniformLocation(quadProgram, "uPixelation"), motion.pixelation)
              GLES30.glUniform1f(GLES30.glGetUniformLocation(quadProgram, "uGlowStrength"), motion.glow)

              GLES30.glUniform4f(
                GLES30.glGetUniformLocation(quadProgram, "uThemeParams"),
                eqDrive,
                elapsedSec,
                vCfg.spectrum.density,
                telemetry.subBass
              )
              GLES30.glUniform4f(
                GLES30.glGetUniformLocation(quadProgram, "uMotionParams"),
                telemetry.transientFlux,
                effectiveProgress,
                vCfg.spectrum.decay,
                bloomVal
              )
              GLES30.glUniform4f(
                GLES30.glGetUniformLocation(quadProgram, "uStereoParams"),
                telemetry.leftRms,
                telemetry.rightRms,
                telemetry.leftPeak,
                telemetry.rightPeak
              )
              GLES30.glUniform2f(
                GLES30.glGetUniformLocation(quadProgram, "uStereoInstPeak"),
                telemetry.leftFastPeak,
                telemetry.rightFastPeak
              )
              GLES30.glUniform4f(
                GLES30.glGetUniformLocation(quadProgram, "uFxParams"),
                motion.scanlines * postOpacity,
                motion.crtCurvature * postOpacity,
                motion.pixelation,
                motion.reflection
              )
              GLES30.glUniform1f(GLES30.glGetUniformLocation(quadProgram, "uBypassFx"), if (motion.bypassPostFx || postOpacity <= 0.01f) 1f else 0f)
              quadSharedBound = true
            }
          }

          if (quadMode == 6) {
            val accentHex = pin.overlayStyle.customTextColorHex
              ?: layerOf(StudioLayerId.METADATA_TYPE).customColorHex
              ?: vCfg.colorLab.globalAccentHex
            val sig = MetadataBitmapBuilder.buildPinOverlaySignature(pin, project, accentHex)
            val existing = pinMetaTextures[pin.id]
            val texId = if (existing != null) {
              existing.first
            } else {
              val ids = IntArray(1)
              GLES30.glGenTextures(1, ids, 0)
              GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
              GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
              GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
              GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
              GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
              ids[0]
            }
            if (existing == null || existing.second != sig) {
              val bmp = metadataBuilder.renderPinOverlayBitmap(pin, project, accentHex)
              GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
              GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
              pinMetaTextures[pin.id] = texId to sig
            }
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(quadProgram, "uPinMetaTex"), 3)
          }

          val quadAccent = customCol ?: accentRgb
          val quadAccentLock = if (customCol != null || vCfg.colorLab.accentLocked) 1f else 0f
          val regionTheme = vCfg.perRegionThemes[pin.id] ?: pin.assignedThemeId ?: vCfg.themeId
          val themeIdx = VisualizerCatalog.themeIndexZeroBased(regionTheme)
          val fwd = HomographyCalculator.solveUnitSquareToQuad(quad)
          val inv = HomographyCalculator.invert3x3(fwd)

          val colMajor = floatArrayOf(
            inv[0], inv[3], inv[6],
            inv[1], inv[4], inv[7],
            inv[2], inv[5], inv[8]
          )
          GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(quadProgram, "uInvHomography"), 1, false, colMajor, 0)
          GLES30.glUniform1i(GLES30.glGetUniformLocation(quadProgram, "uQuadMode"), quadMode)
          GLES30.glUniform1i(GLES30.glGetUniformLocation(quadProgram, "uThemeIndex"), themeIdx)
          GLES30.glUniform1f(GLES30.glGetUniformLocation(quadProgram, "uQuadAspect"), IdleTelemetrySynthesizer.computeQuadAspect(quad, imageWidth, imageHeight))
          GLES30.glUniform1f(GLES30.glGetUniformLocation(quadProgram, "uOpacity"), (pin.opacity * layerAlpha).coerceIn(0f, 1f))
          GLES30.glUniform1f(GLES30.glGetUniformLocation(quadProgram, "uAccentLock"), quadAccentLock)
          GLES30.glUniform3f(GLES30.glGetUniformLocation(quadProgram, "uAccentColor"), quadAccent[0], quadAccent[1], quadAccent[2])
          GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        } else if (
          pin.type == PinType.REEL ||
          pin.type == PinType.VU_METER ||
          pin.type == PinType.POWER_LED ||
          pin.type == PinType.NOTES
        ) {
          val (pinKind, layerOp, pinRgb) = when (pin.type) {
            PinType.REEL -> Triple(0, reelOpacity, reelCol)
            PinType.VU_METER -> Triple(1, vuOpacity, vuCol)
            PinType.POWER_LED -> Triple(2, ledOpacity, ledCol)
            PinType.NOTES -> Triple(3, noteOpacity, noteCol)
            else -> continue
          }
          val combinedOp = (pin.opacity * layerOp).coerceIn(0f, 1f)
          if (combinedOp <= 0.01f) continue

          val pinNotes = if (pinKind == 3) {
            notesPool.filter { it.alpha > 0.01f && it.pinId == pin.id }
          } else emptyList()
          if (pinKind == 3 && pinNotes.isEmpty()) continue

          if (currentPassProgram != hardwarePinProgram) {
            GLES30.glUseProgram(hardwarePinProgram)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            currentPassProgram = hardwarePinProgram
            if (!hwSharedBound) {
              GLES30.glUniform2f(GLES30.glGetUniformLocation(hardwarePinProgram, "uViewSize"), targetWidth.toFloat(), targetHeight.toFloat())
              GLES30.glUniform2f(GLES30.glGetUniformLocation(hardwarePinProgram, "uImageSize"), imageWidth.toFloat(), imageHeight.toFloat())
              GLES30.glUniform1i(GLES30.glGetUniformLocation(hardwarePinProgram, "uFramingMode"), framingMode.ordinal)
              GLES30.glUniform3f(GLES30.glGetUniformLocation(hardwarePinProgram, "uCustomTransform"), customPanX, customPanY, customZoom)
              GLES30.glUniform1i(GLES30.glGetUniformLocation(hardwarePinProgram, "uRotate90"), if (rotate90) 1 else 0)
              GLES30.glUniform3f(GLES30.glGetUniformLocation(hardwarePinProgram, "uGlowColor"), glowColorRgb[0], glowColorRgb[1], glowColorRgb[2])
              hwSharedBound = true
            }
          }

          GLES30.glUniform1i(GLES30.glGetUniformLocation(hardwarePinProgram, "uPinKind"), pinKind)
          GLES30.glUniform1f(GLES30.glGetUniformLocation(hardwarePinProgram, "uPinOpacity"), combinedOp)
          GLES30.glUniform3f(GLES30.glGetUniformLocation(hardwarePinProgram, "uPinColor"), pinRgb[0], pinRgb[1], pinRgb[2])

          when (pinKind) {
            0, 1, 2 -> {
              val a = pin.geometry as? PinGeometry.Anchor ?: continue
              val param = when (pinKind) {
                0 -> reelAngleRad
                1 -> vuNeedleSmoothed
                else -> {
                  val pulsePhaseIdx = ledIndexMap[pin.id] ?: 0
                  if (playing) ledSignal else (0.38f + 0.32f * (0.5f + 0.5f * sin(elapsedSec * 2.2f + pulsePhaseIdx)))
                }
              }
              GLES30.glUniform4f(
                GLES30.glGetUniformLocation(hardwarePinProgram, "uPinGeom"),
                a.centerX / 1000f,
                a.centerY / 1000f,
                a.radius / 1000f,
                param
              )
              GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            }
            3 -> {
              val pNtArray = FloatArray(8 * 4)
              val pNtMetaArray = FloatArray(8 * 4)
              pinNotes.forEachIndexed { nIdx, n ->
                pNtArray[nIdx * 4] = n.x
                pNtArray[nIdx * 4 + 1] = n.y
                pNtArray[nIdx * 4 + 2] = n.size
                pNtArray[nIdx * 4 + 3] = n.alpha * noteOpacity
                pNtMetaArray[nIdx * 4] = n.rotRad
                pNtMetaArray[nIdx * 4 + 1] = n.variant
                pNtMetaArray[nIdx * 4 + 2] = n.glowPulse
                pNtMetaArray[nIdx * 4 + 3] = 0f
              }
              GLES30.glUniform1i(GLES30.glGetUniformLocation(hardwarePinProgram, "uNoteCount"), pinNotes.size)
              GLES30.glUniform4fv(GLES30.glGetUniformLocation(hardwarePinProgram, "uNotes"), 8, pNtArray, 0)
              GLES30.glUniform4fv(GLES30.glGetUniformLocation(hardwarePinProgram, "uNoteMeta"), 8, pNtMetaArray, 0)
              GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            }
          }
        }
      }
      GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
    }

    // Pass 3: Hardware Decal Badges (renderOrder = 11)
    if (decalOpacity > 0.01f && project.decals.isNotEmpty()) {
      val (decalBmp, dirty) = decalBuilder.getOrRenderDecals(project.decals)
      GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
      GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, decalTexId)
      if (dirty) {
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, decalBmp, 0)
      }
      GLES30.glUseProgram(decalProgram)
      GLES30.glUniform1i(GLES30.glGetUniformLocation(decalProgram, "uDecalTex"), 0)
      GLES30.glUniform2f(GLES30.glGetUniformLocation(decalProgram, "uViewSize"), targetWidth.toFloat(), targetHeight.toFloat())
      GLES30.glUniform2f(GLES30.glGetUniformLocation(decalProgram, "uImageSize"), imageWidth.toFloat(), imageHeight.toFloat())
      GLES30.glUniform1i(GLES30.glGetUniformLocation(decalProgram, "uFramingMode"), framingMode.ordinal)
      GLES30.glUniform3f(GLES30.glGetUniformLocation(decalProgram, "uCustomTransform"), customPanX, customPanY, customZoom)
      GLES30.glUniform1i(GLES30.glGetUniformLocation(decalProgram, "uRotate90"), if (rotate90) 1 else 0)
      GLES30.glUniform1f(GLES30.glGetUniformLocation(decalProgram, "uDecalOpacity"), decalOpacity)
      GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    GLES30.glBindVertexArray(0)
  }

  fun release() {
    if (baseProgram != 0) GLES30.glDeleteProgram(baseProgram)
    if (quadProgram != 0) GLES30.glDeleteProgram(quadProgram)
    if (hardwarePinProgram != 0) GLES30.glDeleteProgram(hardwarePinProgram)
    if (decalProgram != 0) GLES30.glDeleteProgram(decalProgram)
    if (photoTexId != 0) GLES30.glDeleteTextures(4, intArrayOf(photoTexId, spectrumTexId, decalTexId, progressTexId), 0)
    if (pinMetaTextures.isNotEmpty()) {
      val ids = pinMetaTextures.values.map { it.first }.toIntArray()
      GLES30.glDeleteTextures(ids.size, ids, 0)
      pinMetaTextures.clear()
    }
    if (scaleFboTex != 0) GLES30.glDeleteTextures(1, intArrayOf(scaleFboTex), 0)
    if (scaleFbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(scaleFbo), 0)
    if (quadVbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(quadVbo), 0)
    if (quadVao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(quadVao), 0)
    scaleFbo = 0
    scaleFboTex = 0
    scaleFboW = 0
    scaleFboH = 0
  }

  private fun ensureScaleFbo(width: Int, height: Int): Boolean {
    if (scaleFbo != 0 && scaleFboTex != 0 && scaleFboW == width && scaleFboH == height) {
      return true
    }
    if (scaleFbo == 0) {
      val fbos = IntArray(1)
      GLES30.glGenFramebuffers(1, fbos, 0)
      scaleFbo = fbos[0]
    }
    if (scaleFboTex == 0) {
      val texs = IntArray(1)
      GLES30.glGenTextures(1, texs, 0)
      scaleFboTex = texs[0]
    }
    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, scaleFboTex)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
    GLES30.glTexImage2D(
      GLES30.GL_TEXTURE_2D,
      0,
      GLES30.GL_RGBA8,
      width,
      height,
      0,
      GLES30.GL_RGBA,
      GLES30.GL_UNSIGNED_BYTE,
      null
    )
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, scaleFbo)
    GLES30.glFramebufferTexture2D(
      GLES30.GL_FRAMEBUFFER,
      GLES30.GL_COLOR_ATTACHMENT0,
      GLES30.GL_TEXTURE_2D,
      scaleFboTex,
      0
    )
    val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    if (status == GLES30.GL_FRAMEBUFFER_COMPLETE) {
      scaleFboW = width
      scaleFboH = height
      return true
    }
    return false
  }

  private fun compileProgram(vsSrc: String, fsSrc: String): Int {
    val vs = compileShader(GLES30.GL_VERTEX_SHADER, vsSrc)
    val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fsSrc)
    val prog = GLES30.glCreateProgram()
    GLES30.glAttachShader(prog, vs)
    GLES30.glAttachShader(prog, fs)
    GLES30.glLinkProgram(prog)
    val linked = IntArray(1)
    GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, linked, 0)
    if (linked[0] == 0) {
      val log = GLES30.glGetProgramInfoLog(prog)
      Log.e("BoomboxGLRenderer", "GL link error: $log")
      CrashLogger.record("ERROR", "BoomboxGLRenderer", "GL program link failed: $log")
    }
    GLES30.glDeleteShader(vs)
    GLES30.glDeleteShader(fs)
    return prog
  }

  private fun compileShader(type: Int, src: String): Int {
    val shader = GLES30.glCreateShader(type)
    GLES30.glShaderSource(shader, src)
    GLES30.glCompileShader(shader)
    val compiled = IntArray(1)
    GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, compiled, 0)
    if (compiled[0] == 0) {
      val log = GLES30.glGetShaderInfoLog(shader)
      Log.e("BoomboxGLRenderer", "GL shader compile error ($type): $log")
      CrashLogger.record("ERROR", "BoomboxGLRenderer", "GL shader compile failed ($type): $log")
    }
    return shader
  }

  private fun parseHexRgb(hex: String): FloatArray {
    val c = runCatching { Color.parseColor(hex) }.getOrDefault(Color.CYAN)
    return floatArrayOf(Color.red(c) / 255f, Color.green(c) / 255f, Color.blue(c) / 255f)
  }
}
