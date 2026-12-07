package com.tushick.boxvision.engine.ai

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.*
import com.tushick.boxvision.core.model.*
import com.tushick.boxvision.diagnostics.CrashLogger
import com.tushick.boxvision.engine.mapping.AutoMapResult
import com.tushick.boxvision.engine.mapping.LocalBoomboxCvAnalyzer
import com.tushick.boxvision.engine.mapping.PixelGeometryRefiner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "VisionMapperRepo"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
  "unavailable", "overloaded", "high demand", "resource exhausted",
  "resource_exhausted", "quota", "rate limit", "too many requests", "deadline exceeded"
)

class VisionMapperRepository {

  private val mappingSchema = Schema.obj(
    properties = mapOf(
      "deviceProfile" to Schema.enumeration(
        values = listOf("STEREO_BOOMBOX", "MONO_SPEAKER", "CASSETTE_DECK", "HIFI_SYSTEM", "CUSTOM"),
        description = "Detected hardware category"
      ),
      "isMonoSpeaker" to Schema.boolean(
        description = "True if device has only a single speaker/woofer rather than L/R stereo speakers"
      ),
      "pins" to Schema.array(
        items = Schema.obj(
          properties = mapOf(
            "type" to Schema.enumeration(
              values = PinType.entries.map { it.id },
              description = "Hardware or overlay pin type"
            ),
            "label" to Schema.string(description = "Human-readable pin label"),
            "isPrimary" to Schema.boolean(description = "True for primary screen or primary speaker(s)"),
            "confidence" to Schema.double(description = "Detection confidence 0.0 to 1.0"),
            "cx" to Schema.double(description = "Center X in 0..1000 normalized image coordinates", nullable = true),
            "cy" to Schema.double(description = "Center Y in 0..1000 normalized image coordinates", nullable = true),
            "radius" to Schema.double(description = "Radius in 0..1000 normalized units", nullable = true),
            "tlX" to Schema.double(description = "Top-left X 0..1000 for quads", nullable = true),
            "tlY" to Schema.double(description = "Top-left Y 0..1000 for quads", nullable = true),
            "trX" to Schema.double(description = "Top-right X 0..1000 for quads", nullable = true),
            "trY" to Schema.double(description = "Top-right Y 0..1000 for quads", nullable = true),
            "brX" to Schema.double(description = "Bottom-right X 0..1000 for quads", nullable = true),
            "brY" to Schema.double(description = "Bottom-right Y 0..1000 for quads", nullable = true),
            "blX" to Schema.double(description = "Bottom-left X 0..1000 for quads", nullable = true),
            "blY" to Schema.double(description = "Bottom-left Y 0..1000 for quads", nullable = true)
          ),
          optionalProperties = listOf("cx", "cy", "radius", "tlX", "tlY", "trX", "trY", "brX", "brY", "blX", "blY")
        ),
        description = "List of detected hardware pins in 0..1000 normalized coordinates"
      )
    )
  )

  private fun buildConfig(level: ThinkingLevel) = generationConfig {
    responseMimeType = "application/json"
    responseSchema = mappingSchema
    maxOutputTokens = 4096
    thinkingConfig = thinkingConfig {
      thinkingLevel = level
    }
  }

  private val primaryModel: GenerativeModel by lazy {
    Firebase.ai.generativeModel(
      modelName = "gemini-4-hydrogen",
      generationConfig = buildConfig(ThinkingLevel.LOW)
    )
  }

  private val fallbackModel: GenerativeModel by lazy {
    Firebase.ai.generativeModel(
      modelName = "gemini-3.5-flash-lite",
      generationConfig = buildConfig(ThinkingLevel.MINIMAL)
    )
  }

  suspend fun runOfflineCv(bitmap: Bitmap): AutoMapResult = withContext(Dispatchers.Default) {
    LocalBoomboxCvAnalyzer.analyze(bitmap)
  }

  /**
   * Executes two-pass Firebase AI Logic vision hardware mapping (extract + critique),
   * followed by PixelGeometryRefiner edge/radial snapping.
   */
  suspend fun runCloudAiAutoMap(
    bitmap: Bitmap,
    onStageUpdate: (String) -> Unit
  ): Result<AutoMapResult> = withContext(Dispatchers.IO) {
    val resized = scaleForVision(bitmap, maxDim = 1024)
    try {
      onStageUpdate("Scanning hardware with Gemini…")
      val pass1Json = streamMappingPass(
        bitmap = resized,
        promptText = """
          Analyze this audio hardware photo and map all visible components in 0..1000 normalized image coordinates (0,0 top-left to 1000,1000 bottom-right).
          Detect:
          - Primary display screen quad (`screen`, tl/tr/br/bl)
          - Speakers (`speaker`, cx/cy/radius). If this is a single-speaker mono portable speaker, set isMonoSpeaker=true and output ONLY ONE speaker.
          - Optional cassette tape reels (`reel`, cx/cy/radius), analog VU meter (`vu_meter`), power LED (`power_led`), wave/EQ/RMS/peak meters, or progress strip.
          Be accurate to physical bezel edges and circular speaker surrounds.
        """.trimIndent()
      )
      val pass1Cal = parseStructuredCalibration(pass1Json, bitmap.width, bitmap.height)

      onStageUpdate("Refining alignment (Pass 2)…")
      val finalCal = runCatching {
        val pass2Json = streamMappingPass(
          bitmap = resized,
          promptText = """
            Critique and refine these Pass 1 hardware coordinates against the image:
            $pass1Json
            Fix any corner drift, misaligned speaker centers/radii, or false-positive right speaker on mono hardware. Return the corrected JSON.
          """.trimIndent()
        )
        parseStructuredCalibration(pass2Json, bitmap.width, bitmap.height)
      }.getOrElse { err ->
        if (err is CancellationException) throw err
        Log.w(TAG, "Pass 2 refinement failed; preserving Pass 1 result", err)
        pass1Cal
      }

      onStageUpdate("Snapping pixel edges…")
      val snapped = withContext(Dispatchers.Default) {
        PixelGeometryRefiner.refine(bitmap, finalCal, searchRadiusNorm = 16)
      }
      Result.success(
        AutoMapResult(
          calibration = snapped,
          providerName = "Gemini (Firebase AI Logic)",
          isCloud = true,
          summary = "Detected ${snapped.pins.size} regions (${snapped.deviceProfile.displayName})"
        )
      )
    } catch (e: TimeoutCancellationException) {
      Log.e(TAG, "Gemini Auto-Map timed out", e)
      CrashLogger.record("ERROR", TAG, "Gemini Auto-Map timed out", e)
      Result.failure(Exception("Gemini Auto-Map timed out. Try Offline CV or retry.", e))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Gemini Auto-Map failed", e)
      CrashLogger.record("ERROR", TAG, "Gemini Auto-Map failed: ${e.message}", e)
      Result.failure(e)
    } finally {
      if (resized !== bitmap && !resized.isRecycled) {
        resized.recycle()
      }
    }
  }

  private suspend fun streamMappingPass(bitmap: Bitmap, promptText: String): String {
    val input = content {
      image(bitmap)
      text(promptText)
    }
    return runWithFallback { model ->
      val sb = StringBuilder()
      model.generateContentStream(input).collect { chunk ->
        chunk.text?.let { sb.append(it) }
      }
      val out = sb.toString()
      if (out.isBlank()) throw IllegalStateException("Model returned empty JSON response.")
      out
    }
  }

  private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
    try {
      return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
    } catch (e: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      Log.w(TAG, "Primary model timed out; failing over to gemini-3.5-flash-lite", e)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (!isTransientAiFailure(e)) throw e
      Log.w(TAG, "Primary model hit transient error; failing over", e)
    }
    return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
  }

  private fun isTransientAiFailure(e: Exception): Boolean {
    if (e is RequestTimeoutException || e is QuotaExceededException) return true
    if (e is ServerException) {
      val msg = e.message.orEmpty().lowercase()
      if ("app check" in msg || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg)) return false
      return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg) ||
        TRANSIENT_PHRASES.any { it in msg }
    }
    return false
  }

  private fun scaleForVision(src: Bitmap, maxDim: Int): Bitmap {
    val largest = maxOf(src.width, src.height)
    if (largest <= maxDim) return src
    val ratio = maxDim.toFloat() / largest
    return Bitmap.createScaledBitmap(
      src,
      (src.width * ratio).toInt().coerceAtLeast(1),
      (src.height * ratio).toInt().coerceAtLeast(1),
      true
    )
  }

  companion object {
    fun parseStructuredCalibration(rawJson: String, srcW: Int, srcH: Int): CalibrationData {
      val root = JSONObject(rawJson)
      val profile = runCatching {
        DeviceProfile.valueOf(root.optString("deviceProfile", DeviceProfile.STEREO_BOOMBOX.name))
      }.getOrDefault(DeviceProfile.STEREO_BOOMBOX)
      val isMono = root.optBoolean("isMonoSpeaker", profile == DeviceProfile.MONO_SPEAKER)
      val arr = root.optJSONArray("pins")
      val pins = mutableListOf<CalibrationPin>()
      var speakerIndex = 0

      if (arr != null) {
        for (i in 0 until arr.length()) {
          val p = arr.optJSONObject(i) ?: continue
          val type = PinType.fromId(p.optString("type")) ?: continue
          if (type == PinType.SPEAKER && isMono && speakerIndex >= 1) continue

          val isPrimary = p.optBoolean("isPrimary", i < 3)
          val confidence = p.optDouble("confidence", 0.85).toFloat().coerceIn(0f, 1f)
          val geom: PinGeometry = when (type.geometryKind) {
            PinGeometryKind.QUAD -> PinGeometry.Quad(
              topLeft = NormalizedPoint(p.optDouble("tlX", 320.0).toFloat(), p.optDouble("tlY", 360.0).toFloat()).clamped(),
              topRight = NormalizedPoint(p.optDouble("trX", 680.0).toFloat(), p.optDouble("trY", 360.0).toFloat()).clamped(),
              bottomRight = NormalizedPoint(p.optDouble("brX", 680.0).toFloat(), p.optDouble("brY", 520.0).toFloat()).clamped(),
              bottomLeft = NormalizedPoint(p.optDouble("blX", 320.0).toFloat(), p.optDouble("blY", 520.0).toFloat()).clamped()
            )
            PinGeometryKind.CIRCLE -> PinGeometry.Circle(
              centerX = p.optDouble("cx", 500.0).toFloat(),
              centerY = p.optDouble("cy", 560.0).toFloat(),
              radius = p.optDouble("radius", 110.0).toFloat()
            ).clamped()
            PinGeometryKind.ANCHOR -> PinGeometry.Anchor(
              centerX = p.optDouble("cx", 500.0).toFloat(),
              centerY = p.optDouble("cy", 500.0).toFloat(),
              radius = p.optDouble("radius", 26.0).toFloat()
            ).clamped()
          }
          val id = when {
            type == PinType.SCREEN && pins.none { it.type == PinType.SCREEN } -> "screen_primary"
            type == PinType.SPEAKER && speakerIndex == 0 -> "speaker_l"
            type == PinType.SPEAKER && speakerIndex == 1 -> "speaker_r"
            else -> "${type.id}_${i}_${System.nanoTime()}"
          }
          if (type == PinType.SPEAKER) speakerIndex++
          pins.add(
            CalibrationPin(
              id = id,
              type = type,
              label = p.optString("label", type.displayName).ifBlank { type.displayName },
              isPrimary = isPrimary,
              confidence = confidence,
              geometry = geom
            )
          )
        }
      }

      if (pins.isEmpty()) {
        throw IllegalStateException("No hardware regions were detected. Adjust framing or try Offline CV.")
      }

      return CalibrationData(
        deviceProfile = profile,
        disableRightSpeaker = isMono,
        sourceWidth = srcW,
        sourceHeight = srcH,
        pins = pins
      )
    }
  }
}
