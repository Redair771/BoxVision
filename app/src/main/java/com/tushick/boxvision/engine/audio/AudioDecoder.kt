package com.tushick.boxvision.engine.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.tushick.boxvision.R
import com.tushick.boxvision.core.model.BoxVisionProject
import com.tushick.boxvision.core.model.MediaSourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class DecodedAudioBuffer(
  val sampleRate: Int,
  val channels: Int,
  val durationMs: Long,
  val interleavedPcm: ShortArray,
  val waveform160: FloatArray
)

object AudioDecoder {
  /**
   * Decodes stereo/mono PCM from demo WAV resource, staged file, or SAF URI, and builds a 160-bin waveform.
   */
  suspend fun decodeProjectAudio(context: Context, project: BoxVisionProject): Result<DecodedAudioBuffer> =
    withContext(Dispatchers.IO) {
      try {
        val buf = when (project.audioSourceType) {
          MediaSourceType.DEMO_RESOURCE -> {
            context.resources.openRawResource(R.raw.demo_groove).use { parseWavStream(it) }
          }
          MediaSourceType.FILE_PATH -> {
            val file = File(project.audioPathOrUri)
            require(file.exists()) { "Audio file not found" }
            if (file.extension.equals("wav", ignoreCase = true)) {
              file.inputStream().use { parseWavStream(it) }
            } else {
              decodeViaMediaCodec(filePath = file.absolutePath, uri = null, context = context)
            }
          }
          MediaSourceType.CONTENT_URI -> {
            val uri = Uri.parse(project.audioPathOrUri)
            decodeViaMediaCodec(filePath = null, uri = uri, context = context)
          }
          MediaSourceType.MISSING -> error("No audio track attached")
        }
        Result.success(buf)
      } catch (e: CancellationException) {
        throw e
      } catch (t: Throwable) {
        Result.failure(t)
      }
    }

  fun parseWavStream(stream: InputStream): DecodedAudioBuffer {
    val bytes = stream.readBytes()
    require(bytes.size >= 44) { "Invalid WAV stream" }
    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    var pos = 12
    var audioFormat = 1
    var sampleRate = 44100
    var channels = 2
    var bitsPerSample = 16
    var dataOffset = 44
    var dataSize = bytes.size - 44

    while (pos + 8 <= bytes.size) {
      val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
      val chunkSize = bb.getInt(pos + 4).coerceAtLeast(0)
      if (chunkId == "fmt " && pos + 24 <= bytes.size) {
        audioFormat = bb.getShort(pos + 8).toInt() and 0xFFFF
        channels = bb.getShort(pos + 10).toInt().coerceIn(1, 2)
        sampleRate = bb.getInt(pos + 12).coerceIn(8000, 192000)
        bitsPerSample = bb.getShort(pos + 22).toInt() and 0xFFFF
      } else if (chunkId == "data") {
        dataOffset = pos + 8
        dataSize = min(chunkSize, bytes.size - dataOffset).coerceAtLeast(0)
        break
      }
      pos += 8 + chunkSize + (chunkSize and 1)
    }

    require(dataSize > 0 && dataOffset < bytes.size) { "WAV stream contains no sample data" }

    val bytesPerSample = (bitsPerSample / 8).coerceAtLeast(1)
    val sampleCount = dataSize / bytesPerSample
    val pcm = ShortArray(sampleCount)
    val dataBuf = ByteBuffer.wrap(bytes, dataOffset, dataSize).order(ByteOrder.LITTLE_ENDIAN)

    when {
      audioFormat == 1 && bitsPerSample == 8 -> {
        for (i in 0 until sampleCount) {
          val unsigned = dataBuf.get().toInt() and 0xFF
          pcm[i] = ((unsigned - 128) shl 8).toShort()
        }
      }
      audioFormat == 1 && bitsPerSample == 16 -> {
        for (i in 0 until sampleCount) {
          pcm[i] = dataBuf.short
        }
      }
      audioFormat == 1 && bitsPerSample == 24 -> {
        for (i in 0 until sampleCount) {
          val b0 = dataBuf.get().toInt() and 0xFF
          val b1 = dataBuf.get().toInt() and 0xFF
          val b2 = dataBuf.get().toInt() // signed high byte
          val sample24 = (b2 shl 16) or (b1 shl 8) or b0
          pcm[i] = (sample24 shr 8).toShort()
        }
      }
      audioFormat == 1 && bitsPerSample == 32 -> {
        for (i in 0 until sampleCount) {
          pcm[i] = (dataBuf.int shr 16).toShort()
        }
      }
      audioFormat == 3 && bitsPerSample == 32 -> {
        for (i in 0 until sampleCount) {
          val f = dataBuf.float.coerceIn(-1f, 1f)
          pcm[i] = (f * 32767f).toInt().toShort()
        }
      }
      else -> throw IllegalArgumentException("Unsupported WAV encoding ($bitsPerSample-bit, format=$audioFormat)")
    }

    val frames = sampleCount / channels.coerceAtLeast(1)
    val durationMs = (frames * 1000L) / sampleRate
    val waveform = WaveformGenerator.generateBins(pcm, channels, 160)
    return DecodedAudioBuffer(sampleRate, channels, durationMs, pcm, waveform)
  }

  private suspend fun decodeViaMediaCodec(
    filePath: String?,
    uri: Uri?,
    context: Context
  ): DecodedAudioBuffer {
    val extractor = MediaExtractor()
    if (filePath != null) {
      extractor.setDataSource(filePath)
    } else if (uri != null) {
      extractor.setDataSource(context, uri, null)
    }

    var trackIndex = -1
    var format: MediaFormat? = null
    for (i in 0 until extractor.trackCount) {
      val f = extractor.getTrackFormat(i)
      val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
      if (mime.startsWith("audio/")) {
        trackIndex = i
        format = f
        break
      }
    }
    require(trackIndex >= 0 && format != null) { "No supported audio track found" }
    extractor.selectTrack(trackIndex)

    val mime = format.getString(MediaFormat.KEY_MIME)!!
    var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)

    val codec = openConfiguredAudioDecoder(mime, format, sampleRate, channels)
    codec.start()

    val info = MediaCodec.BufferInfo()
    val chunks = ArrayList<ShortArray>()
    var totalShorts = 0
    var inputDone = false
    var outputDone = false
    // Cap decoded preview buffer at ~6 minutes @ 44.1k stereo to stay memory-safe
    val maxShorts = 44100 * 2 * 360

    try {
      while (!outputDone) {
        currentCoroutineContext().ensureActive()
        if (!inputDone) {
          val inIdx = codec.dequeueInputBuffer(10_000L)
          if (inIdx >= 0) {
            val inBuf = codec.getInputBuffer(inIdx)!!
            val sampleSize = extractor.readSampleData(inBuf, 0)
            if (sampleSize < 0) {
              codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
              inputDone = true
            } else {
              codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
              extractor.advance()
            }
          }
        }
        val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
        if (outIdx >= 0) {
          val outBuf = codec.getOutputBuffer(outIdx)!!
          if (info.size > 0 && totalShorts < maxShorts) {
            outBuf.position(info.offset)
            outBuf.limit(info.offset + info.size)
            val shortCount = info.size / 2
            val arr = ShortArray(shortCount)
            outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(arr)
            chunks.add(arr)
            totalShorts += shortCount
          }
          codec.releaseOutputBuffer(outIdx, false)
          if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
            outputDone = true
          }
        } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
          val outFmt = codec.outputFormat
          if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
          }
          if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
          }
        }
      }
    } finally {
      runCatching { codec.stop() }
      runCatching { codec.release() }
      runCatching { extractor.release() }
    }

    val merged = ShortArray(totalShorts)
    var offset = 0
    for (c in chunks) {
      c.copyInto(merged, offset)
      offset += c.size
    }
    val frames = totalShorts / channels.coerceAtLeast(1)
    val durationMs = (frames * 1000L) / sampleRate.coerceAtLeast(1)
    val waveform = WaveformGenerator.generateBins(merged, channels, 160)
    return DecodedAudioBuffer(sampleRate, channels, durationMs, merged, waveform)
  }

  private fun openConfiguredAudioDecoder(
    mime: String,
    extractorFormat: MediaFormat,
    sampleRate: Int,
    channels: Int
  ): MediaCodec {
    val cleanFormat = MediaFormat.createAudioFormat(mime, sampleRate, channels).apply {
      if (extractorFormat.containsKey("csd-0")) {
        setByteBuffer("csd-0", extractorFormat.getByteBuffer("csd-0"))
      }
      if (extractorFormat.containsKey("csd-1")) {
        setByteBuffer("csd-1", extractorFormat.getByteBuffer("csd-1"))
      }
    }
    val formats = listOf(extractorFormat, cleanFormat)
    val decoderNames = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS)
      .codecInfos
      .filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, ignoreCase = true) } }
      .map { it.name }

    var lastError: Throwable? = null
    for (fmt in formats) {
      val candidates = listOf<String?>(null) + decoderNames
      for (name in candidates) {
        var codec: MediaCodec? = null
        try {
          codec = if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createDecoderByType(mime)
          codec.configure(fmt, null, null, 0)
          return codec
        } catch (t: Throwable) {
          lastError = t
          runCatching { codec?.reset() }
          runCatching { codec?.release() }
        }
      }
    }
    throw IllegalStateException("Unable to configure audio decoder for $mime", lastError)
  }
}

object WaveformGenerator {
  fun generateBins(pcm: ShortArray, channels: Int, binCount: Int = 160): FloatArray {
    val out = FloatArray(binCount)
    if (pcm.isEmpty() || binCount <= 0) return out
    val ch = channels.coerceAtLeast(1)
    val totalFrames = pcm.size / ch
    if (totalFrames == 0) return out
    val framesPerBin = max(1, totalFrames / binCount)
    var globalMax = 1f
    for (b in 0 until binCount) {
      val startFrame = (b.toLong() * totalFrames / binCount).toInt()
      val endFrame = min(totalFrames, startFrame + framesPerBin)
      val step = max(1, (endFrame - startFrame) / 64)
      var peak = 0
      var f = startFrame
      while (f < endFrame) {
        val sampleIdx = f * ch
        if (sampleIdx < pcm.size) {
          val v = abs(pcm[sampleIdx].toInt())
          if (v > peak) peak = v
        }
        f += step
      }
      val norm = peak / 32768f
      out[b] = norm
      if (norm > globalMax) globalMax = norm
    }
    if (globalMax > 0.05f) {
      for (b in out.indices) out[b] = (out[b] / globalMax).coerceIn(0.03f, 1f)
    }
    return out
  }
}
