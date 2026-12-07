package com.tushick.boxvision.engine.export

import android.content.ContentValues
import android.content.Context
import android.media.*
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import com.tushick.boxvision.core.model.BoxVisionProject
import com.tushick.boxvision.core.persistence.SettingsDataStore
import com.tushick.boxvision.data.media.MediaLoader
import com.tushick.boxvision.diagnostics.CrashLogger
import com.tushick.boxvision.engine.audio.AudioDecoder
import com.tushick.boxvision.engine.audio.AudioPlaybackController
import com.tushick.boxvision.engine.audio.AudioTelemetryEngine
import com.tushick.boxvision.engine.graphics.BoomboxGLRenderer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.min

sealed interface ExportState {
  val projectId: String? get() = null
  val projectName: String? get() = null

  data object Idle : ExportState
  data class Running(
    override val projectId: String,
    override val projectName: String,
    val progress: Float,
    val renderedFrames: Int,
    val totalFrames: Int,
    val elapsedMs: Long,
    val estimatedRemainingMs: Long?
  ) : ExportState
  data class Completed(
    override val projectId: String,
    override val projectName: String,
    val outputUri: Uri,
    val fileName: String,
    val sizeBytes: Long
  ) : ExportState
  data class Cancelled(
    override val projectId: String? = null,
    override val projectName: String? = null,
    val message: String = "Export cancelled"
  ) : ExportState
  data class Failed(
    override val projectId: String? = null,
    override val projectName: String? = null,
    val message: String
  ) : ExportState
}

object ExportStateHolder {
  private val _state = MutableStateFlow<ExportState>(ExportState.Idle)
  val state: StateFlow<ExportState> = _state.asStateFlow()

  private var activeJob: Job? = null

  fun update(newState: ExportState) {
    _state.value = newState
  }

  fun attachJob(job: Job) {
    activeJob = job
  }

  fun cancelExport() {
    val cur = _state.value
    activeJob?.cancel()
    activeJob = null
    if (cur is ExportState.Running) {
      _state.value = ExportState.Cancelled(projectId = cur.projectId, projectName = cur.projectName)
    }
  }

  fun isRunning(): Boolean = _state.value is ExportState.Running || activeJob?.isActive == true

  fun reset() {
    if (_state.value !is ExportState.Running) {
      _state.value = ExportState.Idle
    }
  }
}

class VideoExportEngine(private val context: Context) {

  suspend fun exportProject(
    project: BoxVisionProject,
    audioController: AudioPlaybackController,
    onProgressNotification: (Int, Int) -> Unit
  ) {
    val exportExecutor = Executors.newSingleThreadExecutor { r ->
      Thread(r, "BoxVision-ExportGL").apply { isDaemon = true }
    }
    val exportDispatcher = exportExecutor.asCoroutineDispatcher()
    try {
      withContext(exportDispatcher) {
        exportProjectInternal(project, audioController, onProgressNotification)
      }
    } finally {
      exportDispatcher.close()
      exportExecutor.shutdown()
    }
  }

  private suspend fun exportProjectInternal(
    project: BoxVisionProject,
    audioController: AudioPlaybackController,
    onProgressNotification: (Int, Int) -> Unit
  ) {
    val cfg = project.exportConfig
    val startMs = System.currentTimeMillis()
    val globalReducedMotion = runCatching {
      SettingsDataStore(context).preferencesFlow.first().reducedMotion
    }.getOrDefault(false)

    val bitmap = MediaLoader.loadProjectBitmap(context, project)
      ?: throw IllegalStateException("Project hardware image is missing")
    try {
      val decodedAudio = AudioDecoder.decodeProjectAudio(context, project).getOrNull()
        ?: throw IllegalStateException("Project audio track is missing or unreadable")

      val trimEnd = if (project.trimEndMs <= 0L || project.trimEndMs > decodedAudio.durationMs) {
        decodedAudio.durationMs
      } else project.trimEndMs
      val trimStart = project.trimStartMs.coerceIn(0L, (trimEnd - 500L).coerceAtLeast(0L))
      val durationMs = (trimEnd - trimStart).coerceAtLeast(1000L)

      val allCandidates = EncoderCapabilityChecker.buildExportCandidates(cfg)
      // Try primary candidate first, then safe 720p/30fps on reliable encoder, then alternate encoder/MIME
      val attemptCandidates = buildList {
        allCandidates.firstOrNull()?.let { first ->
          add(first)
          allCandidates.firstOrNull {
            it !in this &&
              it.width <= 720 &&
              it.fps <= 30 &&
              it.encoderName?.contains("goldfish", ignoreCase = true) != true
          }?.let { add(it) }
          allCandidates.firstOrNull {
            it !in this &&
              (it.encoderName ?: it.mimeType) != (first.encoderName ?: first.mimeType)
          }?.let { add(it) }
        }
      }
      val finalAttempts = attemptCandidates.ifEmpty { allCandidates.take(1) }

      var lastFailure: Exception? = null
      for ((attemptIdx, startCandidate) in finalAttempts.withIndex()) {
        currentCoroutineContext().ensureActive()
        val remainingCandidates = allCandidates.drop(allCandidates.indexOf(startCandidate).coerceAtLeast(0))
        val tempFile = File(context.cacheDir, "exports/boxvision_export_${System.currentTimeMillis()}_$attemptIdx.mp4").apply {
          parentFile?.mkdirs()
        }
        try {
          exportSingleAttempt(
            project = project,
            bitmap = bitmap,
            decodedAudio = decodedAudio,
            audioController = audioController,
            trimStart = trimStart,
            trimEnd = trimEnd,
            durationMs = durationMs,
            startMs = startMs,
            candidateList = remainingCandidates,
            tempFile = tempFile,
            reducedMotionOverride = globalReducedMotion,
            onProgressNotification = onProgressNotification
          )
          return
        } catch (e: CancellationException) {
          tempFile.delete()
          ExportStateHolder.update(ExportState.Cancelled(projectId = project.id, projectName = project.name))
          throw e
        } catch (e: Exception) {
          tempFile.delete()
          lastFailure = e
          Log.w("VideoExportEngine", "Export attempt ${attemptIdx + 1} failed (${e.message}), remaining=${finalAttempts.size - attemptIdx - 1}")
          CrashLogger.addBreadcrumb("Export attempt ${attemptIdx + 1} failed: ${e.message}")
        }
      }

      val finalError = lastFailure ?: IllegalStateException("Export failed")
      Log.e("VideoExportEngine", "Export failed after retries: ${finalError.message}", finalError)
      CrashLogger.record("ERROR", "VideoExportEngine", "Export failed: ${finalError.message}", finalError)
      ExportStateHolder.update(
        ExportState.Failed(
          projectId = project.id,
          projectName = project.name,
          message = finalError.message ?: "Export failed"
        )
      )
    } finally {
      runCatching {
        if (!bitmap.isRecycled) bitmap.recycle()
      }
    }
  }

  private suspend fun exportSingleAttempt(
    project: BoxVisionProject,
    bitmap: android.graphics.Bitmap,
    decodedAudio: com.tushick.boxvision.engine.audio.DecodedAudioBuffer,
    audioController: AudioPlaybackController,
    trimStart: Long,
    trimEnd: Long,
    durationMs: Long,
    startMs: Long,
    candidateList: List<EncoderCandidate>,
    tempFile: File,
    reducedMotionOverride: Boolean,
    onProgressNotification: (Int, Int) -> Unit
  ) {
    val cfg = project.exportConfig
    var videoCodec: MediaCodec? = null
    var audioCodec: MediaCodec? = null
    var inputSurface: Surface? = null
    var muxer: MediaMuxer? = null
    var eglContext: EGLExportContext? = null
    var renderer: BoomboxGLRenderer? = null
    var muxerStarted = false
    var videoSamplesWritten = 0
    var audioSamplesWritten = 0

    try {
      val (configuredVideoCodec, encoderSurface, chosenCandidate) = openConfiguredVideoEncoder(candidateList)
      videoCodec = configuredVideoCodec
      inputSurface = encoderSurface
      val width = chosenCandidate.width
      val height = chosenCandidate.height
      val fps = chosenCandidate.fps
      val totalFrames = ((durationMs / 1000.0) * fps).toInt().coerceAtLeast(1)

      audioCodec = openConfiguredAudioEncoder(
        sampleRate = decodedAudio.sampleRate,
        channels = decodedAudio.channels.coerceIn(1, 2),
        targetBitrateBps = cfg.audioBitrateKbps * 1000
      )

      Log.i(
        "VideoExportEngine",
        "Starting export: video=${chosenCandidate.encoderName ?: chosenCandidate.mimeType} ${width}x${height}@${fps}fps frames=$totalFrames"
      )

      eglContext = EGLExportContext(encoderSurface)
      val exportTelemetry = AudioTelemetryEngine()
      renderer = BoomboxGLRenderer(context.applicationContext, exportTelemetry).apply {
        initGlResources()
        setHardwareBitmap(bitmap)
      }

      var videoOutputFormat: MediaFormat? = null
      var audioOutputFormat: MediaFormat? = null
      var videoCsdFallback: ByteArray? = null
      var audioCsdFallback: ByteArray? = null
      var videoTrackIdx = -1
      var audioTrackIdx = -1
      val vInfo = MediaCodec.BufferInfo()
      val aInfo = MediaCodec.BufferInfo()
      val dtSec = 1f / fps
      val dtMs = 1000f / fps

      val ch = decodedAudio.channels.coerceIn(1, 2)
      val totalPcmFrames = decodedAudio.interleavedPcm.size / ch
      require(totalPcmFrames > 0) { "Decoded audio buffer contains no PCM samples" }
      var startSampleFrame = ((trimStart * decodedAudio.sampleRate) / 1000L).toInt().coerceIn(0, totalPcmFrames)
      var endSampleFrame = ((trimEnd * decodedAudio.sampleRate) / 1000L).toInt().coerceIn(startSampleFrame, totalPcmFrames)
      if (endSampleFrame - startSampleFrame < 1024 && totalPcmFrames >= 1024) {
        startSampleFrame = (totalPcmFrames - 1024).coerceAtLeast(0)
        endSampleFrame = totalPcmFrames
      }
      var audioCursor = startSampleFrame
      var audioEosSent = false
      var lastAudioInputPtsUs = 0L
      var maxVideoRenderedPtsUs = 1_000L
      var audioDone = false
      var videoDone = false
      var frameIdx = 0
      var videoSamplesReceived = 0
      var lastVideoPtsUs = -1L
      var lastAudioPtsUs = -1L
      var audioCopyScratch = ByteArray(0)

      data class PendingSample(val bytes: ByteArray, val size: Int, val ptsUs: Long, val flags: Int)
      val pendingVideoSamples = ArrayDeque<PendingSample>()
      val pendingAudioSamples = ArrayDeque<PendingSample>()

      fun writeSanitizedSample(
        m: MediaMuxer,
        trackIdx: Int,
        buf: ByteBuffer,
        size: Int,
        rawPtsUs: Long,
        rawFlags: Int,
        isVideo: Boolean
      ) {
        if (size <= 0 || trackIdx < 0) return
        val lastPts = if (isVideo) lastVideoPtsUs else lastAudioPtsUs
        val (safePtsUs, safeFlags) = MuxerSampleSanitizer.sanitize(
          rawPtsUs = rawPtsUs,
          rawFlags = rawFlags,
          lastPtsUs = lastPts,
          isVideo = isVideo
        )
        if (isVideo) {
          lastVideoPtsUs = safePtsUs
          videoSamplesWritten++
        } else {
          lastAudioPtsUs = safePtsUs
          audioSamplesWritten++
        }
        val outInfo = MediaCodec.BufferInfo().apply {
          set(buf.position(), size, safePtsUs, safeFlags)
        }
        m.writeSampleData(trackIdx, buf, outInfo)
      }

      fun tryStartMuxer(forceWithoutSecondCsd: Boolean = false) {
        if (muxerStarted) return
        val vFmt = videoOutputFormat ?: return
        val aFmt = audioOutputFormat ?: return
        // Drop any leading non-keyframes before the first sync frame so MPEG4Writer always starts on an I-frame
        while (pendingVideoSamples.isNotEmpty() &&
          (pendingVideoSamples.first().flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) == 0
        ) {
          pendingVideoSamples.removeFirst()
        }
        val firstKeyframeBytes = pendingVideoSamples.firstOrNull()?.bytes
        val videoHasCsd = AvcCsdParser.hasCompleteVideoCsd(
          format = vFmt,
          mimeType = chosenCandidate.mimeType,
          fallback = videoCsdFallback,
          firstKeyframe = firstKeyframeBytes,
          allowPartialOnEos = forceWithoutSecondCsd
        )
        val audioHasCsd = aFmt.containsKey("csd-0") || audioCsdFallback != null
        // Wait until both tracks have complete codec-specific data AND at least one keyframe video + audio sample
        if (!videoHasCsd || !audioHasCsd) return
        if (pendingVideoSamples.isEmpty() || pendingAudioSamples.isEmpty()) return

        AvcCsdParser.applyVideoFallbackCsd(vFmt, chosenCandidate.mimeType, videoCsdFallback, firstKeyframeBytes)
        AvcCsdParser.applyAudioFallbackCsd(aFmt, audioCsdFallback)

        val m = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
          videoTrackIdx = m.addTrack(vFmt)
          audioTrackIdx = m.addTrack(aFmt)
          m.start()
        } catch (t: Throwable) {
          runCatching { m.release() }
          throw t
        }
        muxer = m
        muxerStarted = true

        while (pendingVideoSamples.isNotEmpty()) {
          val s = pendingVideoSamples.removeFirst()
          val directBuf = ByteBuffer.allocateDirect(s.size).apply {
            put(s.bytes, 0, s.size)
            flip()
          }
          writeSanitizedSample(m, videoTrackIdx, directBuf, s.size, s.ptsUs, s.flags, isVideo = true)
        }
        while (pendingAudioSamples.isNotEmpty()) {
          val s = pendingAudioSamples.removeFirst()
          val directBuf = ByteBuffer.allocateDirect(s.size).apply {
            put(s.bytes, 0, s.size)
            flip()
          }
          writeSanitizedSample(m, audioTrackIdx, directBuf, s.size, s.ptsUs, s.flags, isVideo = false)
        }
      }

      while (!videoDone || !audioDone) {
        currentCoroutineContext().ensureActive()

        // 1. Render deterministic video frame (start >= 1ms so Surface never substitutes CLOCK_MONOTONIC for 0ns)
        if (frameIdx < totalFrames && (frameIdx - videoSamplesReceived) < 8) {
          val ptsNs = 1_000_000L + (frameIdx * 1_000_000_000L / fps)
          maxVideoRenderedPtsUs = maxOf(maxVideoRenderedPtsUs, ptsNs / 1_000L)
          val trackTimeMs = trimStart + (frameIdx * 1000L) / fps
          val snap = audioController.computeDeterministicTelemetry(
            buffer = decodedAudio,
            exportEngine = exportTelemetry,
            timeMs = trackTimeMs,
            trimStartMs = trimStart,
            trimEndMs = trimEnd,
            config = project.visualConfig.spectrum,
            dtMs = dtMs
          )
          renderer.renderDeterministicFrame(
            project = project,
            telemetry = snap,
            dtSec = dtSec,
            positionMs = trackTimeMs,
            targetWidth = width,
            targetHeight = height,
            reducedMotionOverride = reducedMotionOverride
          )
          eglContext.setPresentationTime(ptsNs)
          eglContext.swapBuffers()
          frameIdx++
          if (frameIdx == totalFrames) {
            videoCodec.signalEndOfInputStream()
          }
          if (frameIdx % 4 == 0 || frameIdx == totalFrames) {
            val elapsed = System.currentTimeMillis() - startMs
            val prog = frameIdx.toFloat() / totalFrames
            val eta = if (prog > 0.05f) ((elapsed / prog) * (1f - prog)).toLong() else null
            ExportStateHolder.update(
              ExportState.Running(
                projectId = project.id,
                projectName = project.name,
                progress = prog,
                renderedFrames = frameIdx,
                totalFrames = totalFrames,
                elapsedMs = elapsed,
                estimatedRemainingMs = eta
              )
            )
            onProgressNotification(frameIdx, totalFrames)
          }
        }

        // 2. Feed audio encoder (throttle pre-start and interleave within ~1.5s of rendered video)
        val audioWithinInterleaveWindow = if (muxerStarted) {
          frameIdx >= totalFrames || lastAudioInputPtsUs <= maxVideoRenderedPtsUs + 1_500_000L
        } else {
          pendingAudioSamples.size < 64
        }
        if (!audioEosSent && audioWithinInterleaveWindow) {
          val inIdx = audioCodec.dequeueInputBuffer(2000L)
          if (inIdx >= 0) {
            val buf = audioCodec.getInputBuffer(inIdx)!!
            buf.clear()
            if (audioCursor >= endSampleFrame) {
              audioCodec.queueInputBuffer(
                inIdx,
                0,
                0,
                lastAudioInputPtsUs + 1_000L,
                MediaCodec.BUFFER_FLAG_END_OF_STREAM
              )
              audioEosSent = true
            } else {
              val framesAvail = endSampleFrame - audioCursor
              val maxFrames = min(framesAvail, buf.capacity() / (ch * 2))
              if (maxFrames > 0) {
                val shortCount = maxFrames * ch
                val byteCount = shortCount * 2
                if (audioCopyScratch.size < byteCount) {
                  audioCopyScratch = ByteArray(byteCount)
                }
                val tmp = ByteBuffer.wrap(audioCopyScratch, 0, byteCount).order(ByteOrder.LITTLE_ENDIAN)
                tmp.asShortBuffer().put(decodedAudio.interleavedPcm, audioCursor * ch, shortCount)
                buf.put(audioCopyScratch, 0, byteCount)
                val ptsUs = 1_000L + ((audioCursor - startSampleFrame) * 1_000_000L) / decodedAudio.sampleRate
                lastAudioInputPtsUs = ptsUs
                audioCodec.queueInputBuffer(inIdx, 0, byteCount, ptsUs, 0)
                audioCursor += maxFrames
              } else {
                audioCodec.queueInputBuffer(
                  inIdx,
                  0,
                  0,
                  lastAudioInputPtsUs + 1_000L,
                  MediaCodec.BUFFER_FLAG_END_OF_STREAM
                )
                audioEosSent = true
              }
            }
          }
        }

        // 3. Drain video encoder (wait longer when surface pipeline has >= 8 frames in flight or all frames queued)
        var videoFirstPoll = true
        while (!videoDone) {
          val pollTimeoutUs = if (videoFirstPoll && (frameIdx >= totalFrames || (frameIdx - videoSamplesReceived) >= 8)) 8_000L else 1_000L
          videoFirstPoll = false
          val outIdx = videoCodec.dequeueOutputBuffer(vInfo, pollTimeoutUs)
          when {
            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
              if (videoOutputFormat == null) {
                videoOutputFormat = videoCodec.outputFormat
                tryStartMuxer()
              }
            }
            outIdx >= 0 -> {
              val outBuf = videoCodec.getOutputBuffer(outIdx)!!
              if ((vInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                if (vInfo.size > 0) {
                  outBuf.position(vInfo.offset)
                  outBuf.limit(vInfo.offset + vInfo.size)
                  val cfgBytes = ByteArray(vInfo.size).also { outBuf.get(it) }
                  videoCsdFallback = AvcCsdParser.appendBytes(videoCsdFallback, cfgBytes)
                  // Some encoders bundle SPS/PPS + first IDR in a single CODEC_CONFIG buffer; keep IDR slices if present
                  if (!AvcCsdParser.containsIdrNalu(cfgBytes, chosenCandidate.mimeType)) {
                    vInfo.size = 0
                  }
                } else {
                  vInfo.size = 0
                }
                if (!muxerStarted) {
                  tryStartMuxer()
                }
              }
              if (vInfo.size > 0) {
                videoSamplesReceived++
                outBuf.position(vInfo.offset)
                outBuf.limit(vInfo.offset + vInfo.size)
                val activeMuxer = muxer
                if (muxerStarted && activeMuxer != null) {
                  writeSanitizedSample(
                    activeMuxer,
                    videoTrackIdx,
                    outBuf,
                    vInfo.size,
                    vInfo.presentationTimeUs,
                    vInfo.flags,
                    isVideo = true
                  )
                } else {
                  val copy = ByteArray(vInfo.size)
                  outBuf.get(copy)
                  val effectiveFlags = if ((vInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) == 0 &&
                    AvcCsdParser.containsIdrNalu(copy, chosenCandidate.mimeType)
                  ) {
                    vInfo.flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                  } else {
                    vInfo.flags
                  }
                  pendingVideoSamples.addLast(
                    PendingSample(copy, vInfo.size, vInfo.presentationTimeUs, effectiveFlags)
                  )
                  tryStartMuxer()
                }
              }
              videoCodec.releaseOutputBuffer(outIdx, false)
              if ((vInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                videoDone = true
              }
            }
            else -> break
          }
        }

        // 4. Drain audio encoder
        while (!audioDone) {
          val outIdx = audioCodec.dequeueOutputBuffer(aInfo, 1000L)
          when {
            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
              if (audioOutputFormat == null) {
                audioOutputFormat = audioCodec.outputFormat
                tryStartMuxer()
              }
            }
            outIdx >= 0 -> {
              val outBuf = audioCodec.getOutputBuffer(outIdx)!!
              if ((aInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                if (aInfo.size > 0) {
                  outBuf.position(aInfo.offset)
                  outBuf.limit(aInfo.offset + aInfo.size)
                  val cfgBytes = ByteArray(aInfo.size).also { outBuf.get(it) }
                  audioCsdFallback = AvcCsdParser.appendBytes(audioCsdFallback, cfgBytes)
                }
                aInfo.size = 0
                if (!muxerStarted) {
                  tryStartMuxer()
                }
              }
              if (aInfo.size > 0) {
                outBuf.position(aInfo.offset)
                outBuf.limit(aInfo.offset + aInfo.size)
                val activeMuxer = muxer
                if (muxerStarted && activeMuxer != null) {
                  writeSanitizedSample(
                    activeMuxer,
                    audioTrackIdx,
                    outBuf,
                    aInfo.size,
                    aInfo.presentationTimeUs,
                    aInfo.flags,
                    isVideo = false
                  )
                } else {
                  val copy = ByteArray(aInfo.size)
                  outBuf.get(copy)
                  pendingAudioSamples.addLast(
                    PendingSample(copy, aInfo.size, aInfo.presentationTimeUs, aInfo.flags)
                  )
                  tryStartMuxer()
                }
              }
              audioCodec.releaseOutputBuffer(outIdx, false)
              if ((aInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                audioDone = true
              }
            }
            else -> break
          }
        }
      }

      if (!muxerStarted) {
        tryStartMuxer(forceWithoutSecondCsd = true)
      }

      val activeMuxer = muxer
      if (muxerStarted && activeMuxer != null) {
        muxerStarted = false
        muxer = null
        try {
          if (videoSamplesWritten > 0 && audioSamplesWritten > 0) {
            activeMuxer.stop()
          } else {
            throw IllegalStateException("Export produced incomplete streams (video=$videoSamplesWritten, audio=$audioSamplesWritten)")
          }
        } finally {
          runCatching { activeMuxer.release() }
        }
      } else {
        throw IllegalStateException(
          "Muxer failed to initialize tracks (videoFormat=${videoOutputFormat != null}, audioFormat=${audioOutputFormat != null}, pendingV=${pendingVideoSamples.size}, pendingA=${pendingAudioSamples.size})"
        )
      }

      val safeTitle = project.name.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "export" }.take(28)
      val outName = "BoxVision_${safeTitle}_${System.currentTimeMillis()}.mp4"
      val outUri = publishToMediaStore(tempFile, outName)
      val size = tempFile.length()
      tempFile.delete()
      ExportStateHolder.update(
        ExportState.Completed(
          projectId = project.id,
          projectName = project.name,
          outputUri = outUri,
          fileName = outName,
          sizeBytes = size
        )
      )
    } finally {
      // Release any unstopped muxer BEFORE codecs; MediaMuxer.release() calls stop() once internally if still STARTED,
      // so avoid calling stop() + release() back-to-back which triggers MPEG4Writer double-stop errors.
      val danglingMuxer = muxer
      muxer = null
      muxerStarted = false
      if (danglingMuxer != null) {
        runCatching { danglingMuxer.release() }
      }
      runCatching { renderer?.release() }
      runCatching { eglContext?.release() }
      runCatching { videoCodec?.stop() }
      runCatching { videoCodec?.release() }
      runCatching { inputSurface?.release() }
      runCatching { audioCodec?.stop() }
      runCatching { audioCodec?.release() }
    }
  }

  private fun openConfiguredVideoEncoder(
    candidates: List<EncoderCandidate>
  ): Triple<MediaCodec, Surface, EncoderCandidate> {
    var lastError: Throwable? = null
    for (cand in candidates) {
      var codec: MediaCodec? = null
      try {
        codec = if (cand.encoderName != null) {
          MediaCodec.createByCodecName(cand.encoderName)
        } else {
          MediaCodec.createEncoderByType(cand.mimeType)
        }
        val fmt = MediaFormat.createVideoFormat(cand.mimeType, cand.width, cand.height).apply {
          setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
          setInteger(MediaFormat.KEY_BIT_RATE, cand.bitrateBps)
          setInteger(MediaFormat.KEY_FRAME_RATE, cand.fps)
          setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        codec.start()
        CrashLogger.addBreadcrumb(
          "Video encoder ready: ${cand.encoderName ?: cand.mimeType} (${cand.width}x${cand.height}@${cand.fps}fps)"
        )
        return Triple(codec, surface, cand)
      } catch (t: Throwable) {
        lastError = t
        runCatching { codec?.reset() }
        runCatching { codec?.release() }
      }
    }
    throw IllegalStateException("No compatible video encoder available (${lastError?.message ?: "unknown"})", lastError)
  }

  private fun openConfiguredAudioEncoder(
    sampleRate: Int,
    channels: Int,
    targetBitrateBps: Int
  ): MediaCodec {
    val mime = MediaFormat.MIMETYPE_AUDIO_AAC
    val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
      .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, ignoreCase = true) } }
      .sortedBy { info ->
        val n = info.name.lowercase()
        when {
          n.contains("goldfish") -> 2
          n.startsWith("c2.android.") || n.startsWith("omx.google.") -> 0
          else -> 1
        }
      }
      .map { it.name }

    val brCandidates = listOf(targetBitrateBps.coerceIn(64_000, 320_000), 128_000, 96_000).distinct()

    var lastError: Throwable? = null
    for (br in brCandidates) {
      for (includeProfile in listOf(true, false)) {
        for (name in (encoders + listOf<String?>(null))) {
          var codec: MediaCodec? = null
          try {
            codec = if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createEncoderByType(mime)
            val fmt = MediaFormat.createAudioFormat(mime, sampleRate, channels).apply {
              setInteger(MediaFormat.KEY_BIT_RATE, br)
              if (includeProfile) {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
              }
            }
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            return codec
          } catch (t: Throwable) {
            lastError = t
            runCatching { codec?.reset() }
            runCatching { codec?.release() }
          }
        }
      }
    }
    throw IllegalStateException("No compatible AAC audio encoder available (${lastError?.message ?: "unknown"})", lastError)
  }

  private fun publishToMediaStore(file: File, displayName: String): Uri {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
      put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
      put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/BoxVision")
        put(MediaStore.Video.Media.IS_PENDING, 1)
      }
    }
    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
      ?: throw IllegalStateException("Unable to create MediaStore video entry")
    try {
      val stream = resolver.openOutputStream(uri)
        ?: throw IllegalStateException("Unable to open MediaStore output stream")
      stream.use { out ->
        file.inputStream().use { input -> input.copyTo(out) }
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        values.clear()
        values.put(MediaStore.Video.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
      }
      return uri
    } catch (t: Throwable) {
      runCatching { resolver.delete(uri, null, null) }
      throw t
    }
  }
}

internal object MuxerSampleSanitizer {
  fun sanitize(
    rawPtsUs: Long,
    rawFlags: Int,
    lastPtsUs: Long,
    isVideo: Boolean
  ): Pair<Long, Int> {
    var ptsUs = rawPtsUs.coerceAtLeast(0L)
    if (ptsUs <= lastPtsUs) {
      ptsUs = lastPtsUs + 1L
    }
    val safeFlags = if (isVideo) {
      rawFlags and MediaCodec.BUFFER_FLAG_KEY_FRAME
    } else {
      0
    }
    return ptsUs to safeFlags
  }
}

internal object AvcCsdParser {
  fun splitAnnexBNalus(csd: ByteArray): Pair<ByteArray, ByteArray>? {
    val starts = mutableListOf<Int>()
    var i = 0
    while (i + 3 < csd.size) {
      if (csd[i].toInt() == 0 && csd[i + 1].toInt() == 0) {
        if (csd[i + 2].toInt() == 1) {
          starts += i
          i += 3
          continue
        } else if (i + 3 < csd.size && csd[i + 2].toInt() == 0 && csd[i + 3].toInt() == 1) {
          starts += i
          i += 4
          continue
        }
      }
      i++
    }
    if (starts.size < 2) return null
    var sps: ByteArray? = null
    var pps: ByteArray? = null
    for (idx in starts.indices) {
      val s = starts[idx]
      val e = if (idx + 1 < starts.size) starts[idx + 1] else csd.size
      val scLen = if (s + 2 < csd.size && csd[s + 2].toInt() == 1) 3 else 4
      if (s + scLen < e) {
        val nalType = csd[s + scLen].toInt() and 0x1F
        val slice = csd.copyOfRange(s, e)
        if (nalType == 7 && sps == null) sps = slice
        if (nalType == 8 && pps == null) pps = slice
      }
    }
    return if (sps != null && pps != null) sps to pps else null
  }

  fun containsIdrNalu(sample: ByteArray, mimeType: String): Boolean {
    var i = 0
    val isAvc = mimeType.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true)
    val isHevc = mimeType.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true)
    while (i + 4 < sample.size) {
      val scLen = when {
        sample[i].toInt() == 0 && sample[i + 1].toInt() == 0 && sample[i + 2].toInt() == 1 -> 3
        sample[i].toInt() == 0 && sample[i + 1].toInt() == 0 && sample[i + 2].toInt() == 0 && sample[i + 3].toInt() == 1 -> 4
        else -> 0
      }
      if (scLen > 0 && i + scLen < sample.size) {
        val header = sample[i + scLen].toInt() and 0xFF
        if (isAvc && (header and 0x1F) == 5) return true
        if (isHevc) {
          val hevcType = (header ushr 1) and 0x3F
          if (hevcType in 19..21) return true
        }
        i += scLen + 1
      } else {
        i++
      }
    }
    return false
  }

  fun toDirectBuffer(bytes: ByteArray): ByteBuffer =
    ByteBuffer.allocateDirect(bytes.size).apply {
      put(bytes)
      flip()
    }

  fun appendBytes(existing: ByteArray?, extra: ByteArray): ByteArray {
    if (extra.isEmpty()) return existing ?: extra
    if (existing == null || existing.isEmpty()) return extra
    val combined = ByteArray(existing.size + extra.size)
    existing.copyInto(combined, 0)
    extra.copyInto(combined, existing.size)
    return combined
  }

  fun hasCompleteVideoCsd(
    format: MediaFormat,
    mimeType: String,
    fallback: ByteArray?,
    firstKeyframe: ByteArray? = null,
    allowPartialOnEos: Boolean = false
  ): Boolean {
    val isAvc = mimeType.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true)
    if (!isAvc || allowPartialOnEos) {
      return format.containsKey("csd-0") || (fallback != null && fallback.isNotEmpty())
    }
    if (format.containsKey("csd-0") && format.containsKey("csd-1")) {
      return true
    }
    val combined = buildCombinedBytes(format, fallback, firstKeyframe) ?: return false
    return splitAnnexBNalus(combined) != null
  }

  private fun readBufferBytes(buf: ByteBuffer?): ByteArray? {
    if (buf == null) return null
    val dup = buf.duplicate()
    val out = ByteArray(dup.remaining())
    dup.get(out)
    return out
  }

  private fun buildCombinedBytes(
    format: MediaFormat,
    fallback: ByteArray?,
    firstKeyframe: ByteArray?
  ): ByteArray? {
    var acc: ByteArray? = null
    readBufferBytes(if (format.containsKey("csd-0")) format.getByteBuffer("csd-0") else null)?.let {
      acc = appendBytes(acc, it)
    }
    readBufferBytes(if (format.containsKey("csd-1")) format.getByteBuffer("csd-1") else null)?.let {
      acc = appendBytes(acc, it)
    }
    if (fallback != null && fallback.isNotEmpty()) {
      acc = appendBytes(acc, fallback)
    }
    if (firstKeyframe != null && firstKeyframe.isNotEmpty()) {
      acc = appendBytes(acc, firstKeyframe)
    }
    return acc
  }

  fun applyVideoFallbackCsd(
    format: MediaFormat,
    mimeType: String,
    fallback: ByteArray?,
    firstKeyframe: ByteArray? = null
  ) {
    val isAvc = mimeType.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true)
    if (format.containsKey("csd-0")) {
      if (isAvc && !format.containsKey("csd-1")) {
        val combined = buildCombinedBytes(format, fallback, firstKeyframe)
        val split = combined?.let { splitAnnexBNalus(it) }
        if (split != null) {
          format.setByteBuffer("csd-0", toDirectBuffer(split.first))
          format.setByteBuffer("csd-1", toDirectBuffer(split.second))
        }
      }
      return
    }
    val sourceBytes = buildCombinedBytes(format, fallback, firstKeyframe) ?: return
    if (isAvc) {
      val split = splitAnnexBNalus(sourceBytes)
      if (split != null) {
        format.setByteBuffer("csd-0", toDirectBuffer(split.first))
        if (!format.containsKey("csd-1")) {
          format.setByteBuffer("csd-1", toDirectBuffer(split.second))
        }
        return
      }
    }
    val fallbackOnly = fallback?.takeIf { it.isNotEmpty() } ?: return
    format.setByteBuffer("csd-0", toDirectBuffer(fallbackOnly))
  }

  fun applyAudioFallbackCsd(format: MediaFormat, fallback: ByteArray?) {
    if (fallback == null || fallback.isEmpty()) return
    if (!format.containsKey("csd-0")) {
      format.setByteBuffer("csd-0", toDirectBuffer(fallback))
    }
  }
}

