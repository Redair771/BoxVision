package com.tushick.boxvision.engine.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.tushick.boxvision.core.model.BoxVisionProject
import com.tushick.boxvision.core.model.SpectrumConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.min

enum class AudioStatus {
  IDLE,
  DECODING,
  READY,
  PLAYING,
  PAUSED,
  UNAVAILABLE,
  ERROR
}

data class AudioUiState(
  val status: AudioStatus = AudioStatus.IDLE,
  val isPlaying: Boolean = false,
  val positionMs: Long = 0L,
  val durationMs: Long = 0L,
  val trimStartMs: Long = 0L,
  val trimEndMs: Long = 0L,
  val loopEnabled: Boolean = true,
  val sampleRate: Int = 44100,
  val channels: Int = 2,
  val waveformBins: FloatArray = FloatArray(160),
  val statusMessage: String = "Ready",
  val uiSubBass: Float = 0f,
  val uiBass: Float = 0f,
  val uiMid: Float = 0f,
  val uiTreble: Float = 0f,
  val uiLeftRms: Float = 0f,
  val uiRightRms: Float = 0f,
  val uiLeftPeak: Float = 0f,
  val uiRightPeak: Float = 0f,
  val uiBandsPreview: List<Float> = List(16) { 0f }
)

class AudioPlaybackController(
  private val context: Context,
  val telemetryEngine: AudioTelemetryEngine = AudioTelemetryEngine()
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var playbackJob: Job? = null
  private var decodeJob: Job? = null

  @Volatile
  private var currentBuffer: DecodedAudioBuffer? = null

  @Volatile
  private var activeSpectrumConfig: SpectrumConfig = SpectrumConfig()

  @Volatile
  private var currentProjectId: String? = null

  private val _uiState = MutableStateFlow(AudioUiState())
  val uiState: StateFlow<AudioUiState> = _uiState.asStateFlow()

  private val leftWindow = FloatArray(4096)
  private val rightWindow = FloatArray(4096)

  fun loadProjectAudio(project: BoxVisionProject, onDurationDiscovered: ((Long) -> Unit)? = null) {
    if (currentProjectId == project.id &&
      currentBuffer != null &&
      _uiState.value.status != AudioStatus.ERROR &&
      _uiState.value.status != AudioStatus.UNAVAILABLE
    ) {
      updateTrimAndLoop(project.trimStartMs, project.trimEndMs, project.loopEnabled)
      return
    }
    stop()
    currentProjectId = project.id
    activeSpectrumConfig = project.visualConfig.spectrum
    decodeJob?.cancel()
    _uiState.value = _uiState.value.copy(
      status = AudioStatus.DECODING,
      statusMessage = "Decoding audio stream…",
      isPlaying = false
    )
    decodeJob = scope.launch {
      val result = AudioDecoder.decodeProjectAudio(context, project)
      result.onSuccess { decoded ->
        currentBuffer = decoded
        val totalMs = decoded.durationMs.coerceAtLeast(project.audioMetadata.durationMs)
        val trimEnd = if (project.trimEndMs <= 0L || project.trimEndMs > totalMs) totalMs else project.trimEndMs
        val trimStart = project.trimStartMs.coerceIn(0L, (trimEnd - 500L).coerceAtLeast(0L))
        _uiState.value = _uiState.value.copy(
          status = AudioStatus.READY,
          isPlaying = false,
          positionMs = trimStart,
          durationMs = totalMs,
          trimStartMs = trimStart,
          trimEndMs = trimEnd,
          loopEnabled = project.loopEnabled,
          sampleRate = decoded.sampleRate,
          channels = decoded.channels,
          waveformBins = decoded.waveform160,
          statusMessage = "${decoded.sampleRate / 1000}kHz ${if (decoded.channels == 2) "Stereo" else "Mono"}"
        )
        if (project.audioMetadata.durationMs <= 0L && totalMs > 0L) {
          withContext(Dispatchers.Main) { onDurationDiscovered?.invoke(totalMs) }
        }
      }.onFailure { err ->
        currentBuffer = null
        _uiState.value = _uiState.value.copy(
          status = AudioStatus.UNAVAILABLE,
          isPlaying = false,
          waveformBins = FloatArray(160),
          statusMessage = err.message ?: "No audio loaded"
        )
      }
    }
  }

  fun updateSpectrumConfig(config: SpectrumConfig) {
    activeSpectrumConfig = config
  }

  fun updateTrimAndLoop(trimStartMs: Long, trimEndMs: Long, loopEnabled: Boolean) {
    val dur = _uiState.value.durationMs
    val end = if (dur > 0L) trimEndMs.coerceIn(500L.coerceAtMost(dur), dur) else trimEndMs
    val start = trimStartMs.coerceIn(0L, (end - 500L).coerceAtLeast(0L))
    val pos = _uiState.value.positionMs.coerceIn(start, end.coerceAtLeast(start))
    _uiState.value = _uiState.value.copy(
      trimStartMs = start,
      trimEndMs = end,
      loopEnabled = loopEnabled,
      positionMs = pos
    )
  }

  fun togglePlayPause() {
    if (_uiState.value.isPlaying) pause() else play()
  }

  fun play() {
    val buffer = currentBuffer ?: return
    if (_uiState.value.isPlaying) return
    playbackJob?.cancel()
    _uiState.value = _uiState.value.copy(status = AudioStatus.PLAYING, isPlaying = true)

    playbackJob = scope.launch {
      val sr = buffer.sampleRate
      val ch = buffer.channels.coerceIn(1, 2)
      val channelMask = if (ch == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
      val minBuf = AudioTrack.getMinBufferSize(sr, channelMask, AudioFormat.ENCODING_PCM_16BIT)
      // True 60 Hz telemetry hop cadence (~16.67 ms per hop @ 44.1/48 kHz) with 4096-sample overlapping FFT window
      val hopFrames = (sr / 60).coerceIn(512, 1024)
      val track = runCatching {
        AudioTrack.Builder()
          .setAudioAttributes(
            AudioAttributes.Builder()
              .setUsage(AudioAttributes.USAGE_MEDIA)
              .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
              .build()
          )
          .setAudioFormat(
            AudioFormat.Builder()
              .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
              .setSampleRate(sr)
              .setChannelMask(channelMask)
              .build()
          )
          .setBufferSizeInBytes((hopFrames * ch * 2 * 3).coerceAtLeast(minBuf))
          .setTransferMode(AudioTrack.MODE_STREAM)
          .build()
      }.getOrNull()

      runCatching { track?.play() }

      val totalFrames = buffer.interleavedPcm.size / ch
      var frameCursor = ((_uiState.value.positionMs * sr) / 1000L).toInt().coerceIn(0, (totalFrames - 1).coerceAtLeast(0))
      var lastUiPublishNs = System.nanoTime()

      try {
        while (isActive && _uiState.value.isPlaying) {
          val state = _uiState.value
          val startFrame = ((state.trimStartMs * sr) / 1000L).toInt().coerceIn(0, totalFrames)
          val endFrame = ((state.trimEndMs * sr) / 1000L).toInt().coerceIn(startFrame + 1, totalFrames)

          if (frameCursor >= endFrame || frameCursor < startFrame) {
            if (state.loopEnabled) {
              frameCursor = startFrame
            } else {
              frameCursor = startFrame
              _uiState.value = _uiState.value.copy(
                status = AudioStatus.PAUSED,
                isPlaying = false,
                positionMs = state.trimStartMs
              )
              break
            }
          }

          val framesToWrite = min(hopFrames, endFrame - frameCursor)
          val shortOffset = frameCursor * ch
          val shortCount = framesToWrite * ch

          // Feed FFT telemetry
          extractWindow(buffer.interleavedPcm, ch, frameCursor)
          val posMs = (frameCursor * 1000L) / sr
          val spanMs = (state.trimEndMs - state.trimStartMs).coerceAtLeast(1L)
          val normProg = ((posMs - state.trimStartMs).toFloat() / spanMs).coerceIn(0f, 1f)
          val snap = telemetryEngine.processPcmFrame(
            leftSamples = leftWindow,
            rightSamples = rightWindow,
            sampleRate = sr,
            config = activeSpectrumConfig,
            timestampMs = posMs,
            progressNormalized = normProg,
            dtMs = (framesToWrite * 1000f) / sr
          )

          if (track != null && track.playState == AudioTrack.PLAYSTATE_PLAYING) {
            track.write(buffer.interleavedPcm, shortOffset, shortCount)
          } else {
            delay(((framesToWrite * 1000L) / sr).coerceAtLeast(10L))
          }

          frameCursor += framesToWrite
          val nowNs = System.nanoTime()
          if (nowNs - lastUiPublishNs >= 33_000_000L) {
            lastUiPublishNs = nowNs
            val preview16 = List(16) { b -> snap.spectrum96[(b * 6).coerceIn(0, 95)] }
            _uiState.value = _uiState.value.copy(
              positionMs = (frameCursor * 1000L) / sr,
              uiSubBass = snap.subBass,
              uiBass = snap.bass,
              uiMid = (snap.lowMid + snap.highMid) * 0.5f,
              uiTreble = snap.treble,
              uiLeftRms = snap.leftRms,
              uiRightRms = snap.rightRms,
              uiLeftPeak = snap.leftPeak,
              uiRightPeak = snap.rightPeak,
              uiBandsPreview = preview16
            )
          }
        }
      } finally {
        runCatching { track?.stop() }
        runCatching { track?.release() }
      }
    }
  }

  fun pause() {
    playbackJob?.cancel()
    playbackJob = null
    if (_uiState.value.status == AudioStatus.PLAYING) {
      _uiState.value = _uiState.value.copy(status = AudioStatus.PAUSED, isPlaying = false)
    }
  }

  fun stop() {
    playbackJob?.cancel()
    playbackJob = null
    telemetryEngine.reset()
    _uiState.value = _uiState.value.copy(
      status = if (currentBuffer != null) AudioStatus.READY else AudioStatus.IDLE,
      isPlaying = false,
      positionMs = _uiState.value.trimStartMs
    )
  }

  fun seekTo(positionMs: Long) {
    val state = _uiState.value
    val clamped = positionMs.coerceIn(state.trimStartMs, state.trimEndMs.coerceAtLeast(state.trimStartMs))
    val buffer = currentBuffer
    if (buffer == null) {
      _uiState.value = state.copy(positionMs = clamped)
      return
    }
    val frame = ((clamped * buffer.sampleRate) / 1000L).toInt()
    extractWindow(buffer.interleavedPcm, buffer.channels, frame)
    val span = (state.trimEndMs - state.trimStartMs).coerceAtLeast(1L)
    val norm = ((clamped - state.trimStartMs).toFloat() / span).coerceIn(0f, 1f)
    val snap = telemetryEngine.processPcmFrame(leftWindow, rightWindow, buffer.sampleRate, activeSpectrumConfig, clamped, norm)
    val preview16 = List(16) { b -> snap.spectrum96[(b * 6).coerceIn(0, 95)] }
    _uiState.value = state.copy(
      positionMs = clamped,
      uiSubBass = snap.subBass,
      uiBass = snap.bass,
      uiMid = (snap.lowMid + snap.highMid) * 0.5f,
      uiTreble = snap.treble,
      uiLeftRms = snap.leftRms,
      uiRightRms = snap.rightRms,
      uiLeftPeak = snap.leftPeak,
      uiRightPeak = snap.rightPeak,
      uiBandsPreview = preview16
    )
    if (state.isPlaying) {
      pause()
      play()
    }
  }

  fun getDecodedBuffer(): DecodedAudioBuffer? = currentBuffer

  /**
   * Computes deterministic telemetry at an exact track timestamp for off-screen MP4 export.
   */
  fun computeDeterministicTelemetry(
    buffer: DecodedAudioBuffer,
    exportEngine: AudioTelemetryEngine,
    timeMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    config: SpectrumConfig,
    dtMs: Float
  ): AudioFrameTelemetry {
    val frame = ((timeMs * buffer.sampleRate) / 1000L).toInt()
    val lWin = FloatArray(4096)
    val rWin = FloatArray(4096)
    val ch = buffer.channels.coerceIn(1, 2)
    val totalFrames = buffer.interleavedPcm.size / ch
    for (i in 0 until 4096) {
      val f = frame + i
      if (f in 0 until totalFrames) {
        val base = f * ch
        lWin[i] = buffer.interleavedPcm[base] / 32768f
        rWin[i] = if (ch == 2) buffer.interleavedPcm[base + 1] / 32768f else lWin[i]
      }
    }
    val span = (trimEndMs - trimStartMs).coerceAtLeast(1L)
    val norm = ((timeMs - trimStartMs).toFloat() / span).coerceIn(0f, 1f)
    return exportEngine.processPcmFrame(lWin, rWin, buffer.sampleRate, config, timeMs, norm, dtMs)
  }

  private fun extractWindow(pcm: ShortArray, channels: Int, startFrame: Int) {
    val ch = channels.coerceIn(1, 2)
    val totalFrames = pcm.size / ch
    for (i in 0 until 4096) {
      val f = startFrame + i
      if (f in 0 until totalFrames) {
        val idx = f * ch
        leftWindow[i] = pcm[idx] / 32768f
        rightWindow[i] = if (ch == 2) pcm[idx + 1] / 32768f else leftWindow[i]
      } else {
        leftWindow[i] = 0f
        rightWindow[i] = 0f
      }
    }
  }

  fun release() {
    decodeJob?.cancel()
    playbackJob?.cancel()
    scope.cancel()
  }
}
