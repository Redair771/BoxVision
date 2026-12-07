package com.tushick.boxvision.engine.export

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import com.tushick.boxvision.core.model.ExportAspectRatio
import com.tushick.boxvision.core.model.ExportConfiguration
import com.tushick.boxvision.core.model.ExportResolution
import com.tushick.boxvision.core.model.VideoCodecOption

data class PreflightResult(
  val isSupported: Boolean,
  val encoderName: String?,
  val summary: String,
  val warningOrReason: String? = null,
  val recommendedFallback: ExportConfiguration? = null
)

data class EncoderCandidate(
  val encoderName: String?,
  val mimeType: String,
  val width: Int,
  val height: Int,
  val fps: Int,
  val bitrateBps: Int
)

object EncoderCapabilityChecker {

  fun checkConfiguration(config: ExportConfiguration): PreflightResult {
    val (width, height) = config.outputDimensions()
    val mime = config.codec.mimeType
    val matchingEncoders = surfaceEncodersForMime(mime)

    if (matchingEncoders.isEmpty()) {
      val altCodec = if (config.codec == VideoCodecOption.HEVC) VideoCodecOption.AVC else VideoCodecOption.HEVC
      return PreflightResult(
        isSupported = false,
        encoderName = null,
        summary = "No surface encoder found for ${config.codec.label}.",
        warningOrReason = "${config.codec.label} encoder unavailable on this device.",
        recommendedFallback = config.copy(
          codec = altCodec,
          resolution = ExportResolution.R720P,
          fps = 30,
          videoBitrateMbps = 10
        )
      )
    }

    var bestEncoder: MediaCodecInfo? = null
    for (info in matchingEncoders) {
      val vCaps = runCatching { info.getCapabilitiesForType(mime).videoCapabilities }.getOrNull() ?: continue
      val sizeSupported = vCaps.isSizeSupported(width, height)
      val fpsSupported = sizeSupported && vCaps.areSizeAndRateSupported(width, height, config.fps.toDouble())
      val bitrateSupported = vCaps.bitrateRange.contains(config.videoBitrateMbps * 1_000_000)

      if (sizeSupported && fpsSupported && bitrateSupported) {
        bestEncoder = info
        break
      }
      if (bestEncoder == null) bestEncoder = info
    }

    val chosenInfo = bestEncoder ?: matchingEncoders.first()
    val vCaps = runCatching { chosenInfo.getCapabilitiesForType(mime).videoCapabilities }.getOrNull()
    if (vCaps != null) {
      val sizeOk = vCaps.isSizeSupported(width, height)
      val rateOk = sizeOk && vCaps.areSizeAndRateSupported(width, height, config.fps.toDouble())
      val bitOk = vCaps.bitrateRange.contains(config.videoBitrateMbps * 1_000_000)
      if (!sizeOk || !rateOk || !bitOk) {
        val fallbackRes = if (sizeOk) {
          config.resolution
        } else {
          ExportResolution.entries.reversed().firstOrNull { candidateRes ->
            val (cw, ch) = config.copy(resolution = candidateRes).outputDimensions()
            vCaps.isSizeSupported(cw, ch)
          } ?: ExportResolution.R720P
        }
        val (fbW, fbH) = config.copy(resolution = fallbackRes).outputDimensions()
        val maxFps = if (vCaps.isSizeSupported(fbW, fbH)) {
          runCatching { vCaps.getSupportedFrameRatesFor(fbW, fbH).upper.toInt() }.getOrDefault(30).coerceIn(24, 60)
        } else 30
        val minMbps = (vCaps.bitrateRange.lower / 1_000_000).coerceAtLeast(1)
        val maxMbps = (vCaps.bitrateRange.upper / 1_000_000).coerceAtLeast(minMbps)
        val fallback = config.copy(
          resolution = fallbackRes,
          fps = minOf(config.fps, maxFps).coerceAtLeast(24),
          videoBitrateMbps = config.videoBitrateMbps.coerceIn(minMbps, maxMbps)
        )
        val reason = when {
          !sizeOk -> "${width}×${height} exceeds ${chosenInfo.name} size ceiling."
          !rateOk -> "${width}×${height} @ ${config.fps} fps exceeds encoder rate limit (max ~${maxFps} fps)."
          else -> "${config.videoBitrateMbps} Mbps exceeds encoder bitrate ceiling (max ${maxMbps} Mbps)."
        }
        return PreflightResult(
          isSupported = false,
          encoderName = chosenInfo.name,
          summary = "Adjusted profile needed for ${chosenInfo.name}",
          warningOrReason = reason,
          recommendedFallback = fallback
        )
      }
    }

    return PreflightResult(
      isSupported = true,
      encoderName = chosenInfo.name,
      summary = "${chosenInfo.name} ready · ${width}×${height} @ ${config.fps} fps"
    )
  }

  /**
   * Builds an ordered list of encoder candidates starting with the exact requested config,
   * followed by device-clamped and safe fallback profiles so MediaCodec.configure() never fails
   * with BAD_VALUE on strict hardware or emulator encoders.
   */
  fun buildExportCandidates(config: ExportConfiguration): List<EncoderCandidate> {
    val candidates = mutableListOf<EncoderCandidate>()
    val primaryMime = config.codec.mimeType
    val altMime = if (config.codec == VideoCodecOption.HEVC) VideoCodecOption.AVC.mimeType else VideoCodecOption.HEVC.mimeType

    fun addForMime(mime: String) {
      val encoders = surfaceEncodersForMime(mime)
      val (reqW, reqH) = config.outputDimensions()
      val reqFps = config.fps.coerceIn(24, 120)
      val reqBit = config.videoBitrateMbps.coerceIn(2, 60) * 1_000_000

      for (info in encoders) {
        val vCaps = runCatching { info.getCapabilitiesForType(mime).videoCapabilities }.getOrNull()
        if (vCaps == null) {
          candidates += EncoderCandidate(info.name, mime, reqW, reqH, reqFps, reqBit)
          continue
        }
        val clampedBit = reqBit.coerceIn(vCaps.bitrateRange.lower, vCaps.bitrateRange.upper.coerceAtLeast(vCaps.bitrateRange.lower))
        val isSoftware = info.name.startsWith("c2.android.", ignoreCase = true) ||
          info.name.startsWith("omx.google.", ignoreCase = true) ||
          info.name.contains("goldfish", ignoreCase = true)

        val alignW = vCaps.widthAlignment.coerceAtLeast(2)
        val alignH = vCaps.heightAlignment.coerceAtLeast(2)
        val alignedReqW = ((reqW / alignW) * alignW).coerceIn(vCaps.supportedWidths.lower, vCaps.supportedWidths.upper)
        val alignedReqH = ((reqH / alignH) * alignH).coerceIn(vCaps.supportedHeights.lower, vCaps.supportedHeights.upper)
        val candidateDims = listOf(reqW to reqH, alignedReqW to alignedReqH).distinct()

        for ((cw, ch) in candidateDims) {
          if (vCaps.isSizeSupported(cw, ch)) {
            val maxFps = runCatching { vCaps.getSupportedFrameRatesFor(cw, ch).upper.toInt() }.getOrDefault(30).coerceIn(24, 120)
            val safeFps = minOf(reqFps, maxFps)
            if (!isSoftware && safeFps == reqFps && clampedBit == reqBit) {
              candidates += EncoderCandidate(info.name, mime, cw, ch, reqFps, reqBit)
            }
            val conservativeFps = if (isSoftware) minOf(safeFps, 30) else safeFps
            val conservativeBit = if (isSoftware) minOf(clampedBit, 10_000_000) else minOf(clampedBit, 16_000_000)
            candidates += EncoderCandidate(info.name, mime, cw, ch, conservativeFps, conservativeBit)
          }
        }

        // Step down resolutions & scale to encoder max supported dimensions preserving aspect ratio
        val stepResolutions = listOf(ExportResolution.R1080P, ExportResolution.R720P)
        for (res in stepResolutions) {
          val (sw, sh) = config.copy(resolution = res).outputDimensions()
          val asw = ((sw / alignW) * alignW).coerceIn(vCaps.supportedWidths.lower, vCaps.supportedWidths.upper)
          val ash = ((sh / alignH) * alignH).coerceIn(vCaps.supportedHeights.lower, vCaps.supportedHeights.upper)
          for ((tw, th) in listOf(sw to sh, asw to ash).distinct()) {
            if (vCaps.isSizeSupported(tw, th)) {
              val maxFps = runCatching { vCaps.getSupportedFrameRatesFor(tw, th).upper.toInt() }.getOrDefault(30).coerceIn(24, 60)
              candidates += EncoderCandidate(info.name, mime, tw, th, minOf(reqFps, maxFps, 30), minOf(clampedBit, 8_000_000))
            }
          }
        }

        // Ultimate safe fit within encoder's supported width/height bounds
        val safeDims = fitDimensionsToCapabilities(vCaps, config.aspectRatio)
        if (safeDims != null) {
          val (fw, fh) = safeDims
          val safeFps = runCatching { vCaps.getSupportedFrameRatesFor(fw, fh).upper.toInt() }.getOrDefault(30).coerceIn(15, 30)
          candidates += EncoderCandidate(
            info.name,
            mime,
            fw,
            fh,
            safeFps,
            4_000_000.coerceIn(vCaps.bitrateRange.lower, vCaps.bitrateRange.upper.coerceAtLeast(vCaps.bitrateRange.lower))
          )
        }
      }
    }

    addForMime(primaryMime)
    addForMime(altMime)
    // Generic final fallback using system default AVC encoder
    candidates += EncoderCandidate(null, VideoCodecOption.AVC.mimeType, 720, 1280, 30, 5_000_000)
    candidates += EncoderCandidate(null, VideoCodecOption.AVC.mimeType, 480, 848, 30, 3_000_000)
    val distinct = candidates.distinct()
    val reliable = distinct.filterNot { it.encoderName?.contains("goldfish", ignoreCase = true) == true }
    val goldfish = distinct.filter { it.encoderName?.contains("goldfish", ignoreCase = true) == true }
    return reliable + goldfish
  }

  private fun surfaceEncodersForMime(mime: String): List<MediaCodecInfo> {
    val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
    return list.codecInfos.filter { info ->
      if (!info.isEncoder) return@filter false
      if (info.supportedTypes.none { it.equals(mime, ignoreCase = true) }) return@filter false
      val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull() ?: return@filter false
      caps.colorFormats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
    }.sortedBy { info -> encoderPriority(info.name) }
  }

  internal fun encoderPriority(encoderName: String): Int {
    val name = encoderName.lowercase()
    return when {
      name.contains("goldfish") -> 2 // Emulator goldfish encoder is unreliable with MediaMuxer
      name.startsWith("c2.android.") || name.startsWith("omx.google.") -> 1
      else -> 0 // Real device hardware-backed encoders first
    }
  }

  private fun fitDimensionsToCapabilities(
    vCaps: android.media.MediaCodecInfo.VideoCapabilities,
    aspect: ExportAspectRatio
  ): Pair<Int, Int>? {
    val maxW = vCaps.supportedWidths.upper
    val maxH = vCaps.supportedHeights.upper
    val alignW = vCaps.widthAlignment.coerceAtLeast(16)
    val alignH = vCaps.heightAlignment.coerceAtLeast(16)
    val maxShortFromW = if (aspect.w <= aspect.h) maxW else (maxW * aspect.h) / aspect.w
    val maxShortFromH = if (aspect.w <= aspect.h) (maxH * aspect.w) / aspect.h else maxH
    val shortEdge = minOf(720, maxShortFromW, maxShortFromH).coerceAtLeast(128)
    for (scale in listOf(1.0f, 0.85f, 0.7f, 0.5f)) {
      val s = (shortEdge * scale).toInt().coerceAtLeast(128)
      val rawW = if (aspect.w <= aspect.h) s else (s * aspect.w.toFloat() / aspect.h.toFloat()).toInt()
      val rawH = if (aspect.w <= aspect.h) (s * aspect.h.toFloat() / aspect.w.toFloat()).toInt() else s
      val aw = ((rawW / alignW) * alignW).coerceIn(vCaps.supportedWidths.lower, maxW)
      val ah = ((rawH / alignH) * alignH).coerceIn(vCaps.supportedHeights.lower, maxH)
      if (vCaps.isSizeSupported(aw, ah)) return aw to ah
    }
    return null
  }
}
