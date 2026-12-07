package com.tushick.boxvision.engine.mapping

import android.graphics.Bitmap
import android.graphics.Color
import com.tushick.boxvision.core.model.*
import kotlin.math.*

data class AutoMapResult(
  val calibration: CalibrationData,
  val providerName: String,
  val isCloud: Boolean,
  val summary: String
)

object LocalBoomboxCvAnalyzer {

  fun analyze(bitmap: Bitmap): AutoMapResult {
    // Downscale to deterministic 160px analysis grid for fast offline CV
    val analysisW = 160
    val analysisH = ((bitmap.height.toFloat() / bitmap.width.coerceAtLeast(1)) * analysisW)
      .roundToInt().coerceIn(80, 240)
    val small = Bitmap.createScaledBitmap(bitmap, analysisW, analysisH, true)
    val pixels = IntArray(analysisW * analysisH)
    small.getPixels(pixels, 0, analysisW, 0, 0, analysisW, analysisH)
    if (small !== bitmap) small.recycle()

    val luma = FloatArray(analysisW * analysisH)
    for (i in pixels.indices) {
      val c = pixels[i]
      luma[i] = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
    }

    // 1. Sobel gradient magnitude + direction
    val gx = FloatArray(analysisW * analysisH)
    val gy = FloatArray(analysisW * analysisH)
    val grad = FloatArray(analysisW * analysisH)
    for (y in 1 until analysisH - 1) {
      for (x in 1 until analysisW - 1) {
        val idx = y * analysisW + x
        val dx = -luma[(y - 1) * analysisW + (x - 1)] + luma[(y - 1) * analysisW + (x + 1)] -
          2f * luma[y * analysisW + (x - 1)] + 2f * luma[y * analysisW + (x + 1)] -
          luma[(y + 1) * analysisW + (x - 1)] + luma[(y + 1) * analysisW + (x + 1)]
        val dy = -luma[(y - 1) * analysisW + (x - 1)] - 2f * luma[(y - 1) * analysisW + x] - luma[(y - 1) * analysisW + (x + 1)] +
          luma[(y + 1) * analysisW + (x - 1)] + 2f * luma[(y + 1) * analysisW + x] + luma[(y + 1) * analysisW + (x + 1)]
        gx[idx] = dx
        gy[idx] = dy
        grad[idx] = hypot(dx, dy)
      }
    }

    // 2. Radial dot-product circle voting for left, right, or mono speaker
    data class CircleCandidate(val cxNorm: Float, val cyNorm: Float, val rNorm: Float, val score: Float)
    val candidates = mutableListOf<CircleCandidate>()
    val minR = (min(analysisW, analysisH) * 0.08f).toInt().coerceAtLeast(6)
    val maxR = (min(analysisW, analysisH) * 0.24f).toInt().coerceAtLeast(minR + 4)

    for (cy in (analysisH * 0.28f).toInt()..(analysisH * 0.78f).toInt() step 4) {
      for (cx in (analysisW * 0.10f).toInt()..(analysisW * 0.90f).toInt() step 4) {
        var bestR = minR
        var bestScore = -1f
        for (r in minR..maxR step 3) {
          var vote = 0f
          for (k in 0 until 16) {
            val ang = 2.0 * PI * k / 16.0
            val ux = cos(ang).toFloat()
            val uy = sin(ang).toFloat()
            val px = (cx + ux * r).roundToInt()
            val py = (cy + uy * r).roundToInt()
            if (px in 1 until analysisW - 1 && py in 1 until analysisH - 1) {
              val idx = py * analysisW + px
              vote += abs(gx[idx] * ux + gy[idx] * uy)
            }
          }
          val avgVote = vote / 16f
          if (avgVote > bestScore) {
            bestScore = avgVote
            bestR = r
          }
        }
        if (bestScore > 0.18f) {
          candidates.add(
            CircleCandidate(
              cxNorm = cx * 1000f / analysisW,
              cyNorm = cy * 1000f / analysisH,
              rNorm = bestR * 1000f / min(analysisW, analysisH),
              score = bestScore
            )
          )
        }
      }
    }

    val leftBest = candidates.filter { it.cxNorm < 420f }.maxByOrNull { it.score }
    val rightBest = candidates.filter { it.cxNorm > 580f }.maxByOrNull { it.score }
    val centerMono = candidates.filter { it.cxNorm in 380f..620f }.maxByOrNull { it.score }

    val isMono = leftBest == null && rightBest == null && centerMono != null ||
      (leftBest != null && rightBest == null && (leftBest.cxNorm in 300f..700f))

    // 3. Dark-glass bezel quad scoring in upper-center hardware zone
    val screenQuad = detectBezelScreenQuad(luma, grad, analysisW, analysisH)

    val pins = mutableListOf<CalibrationPin>()
    pins.add(
      CalibrationPin(
        id = "screen_primary",
        type = PinType.SCREEN,
        label = "Main Screen",
        isPrimary = true,
        confidence = 0.82f,
        geometry = screenQuad
      )
    )

    if (isMono && (centerMono != null || leftBest != null)) {
      val sp = centerMono ?: leftBest!!
      pins.add(
        CalibrationPin(
          id = "speaker_l",
          type = PinType.SPEAKER,
          label = "Main Speaker",
          isPrimary = true,
          confidence = 0.78f,
          geometry = PinGeometry.Circle(sp.cxNorm, sp.cyNorm, sp.rNorm.coerceIn(70f, 220f)).clamped()
        )
      )
    } else {
      val l = leftBest ?: CircleCandidate(190f, 560f, 125f, 0.5f)
      val r = rightBest ?: CircleCandidate(810f, 560f, 125f, 0.5f)
      pins.add(
        CalibrationPin(
          id = "speaker_l",
          type = PinType.SPEAKER,
          label = "Speaker L",
          isPrimary = true,
          confidence = l.score.coerceIn(0.45f, 0.95f),
          geometry = PinGeometry.Circle(l.cxNorm, l.cyNorm, l.rNorm.coerceIn(60f, 200f)).clamped()
        )
      )
      pins.add(
        CalibrationPin(
          id = "speaker_r",
          type = PinType.SPEAKER,
          label = "Speaker R",
          isPrimary = true,
          confidence = r.score.coerceIn(0.45f, 0.95f),
          geometry = PinGeometry.Circle(r.cxNorm, r.cyNorm, r.rNorm.coerceIn(60f, 200f)).clamped()
        )
      )
    }

    // Add default Progress strip cleanly below screen
    val scrBot = (screenQuad.bottomLeft.y + screenQuad.bottomRight.y) * 0.5f
    pins.add(
      CalibrationPin(
        id = "progress_1",
        type = PinType.PROGRESS,
        label = "Progress Strip",
        isPrimary = false,
        confidence = 0.7f,
        geometry = PinGeometry.Quad(
          topLeft = NormalizedPoint(screenQuad.topLeft.x, (scrBot + 8f).coerceAtMost(960f)),
          topRight = NormalizedPoint(screenQuad.topRight.x, (scrBot + 8f).coerceAtMost(960f)),
          bottomRight = NormalizedPoint(screenQuad.topRight.x, (scrBot + 26f).coerceAtMost(980f)),
          bottomLeft = NormalizedPoint(screenQuad.topLeft.x, (scrBot + 26f).coerceAtMost(980f))
        )
      )
    )

    val rawCal = CalibrationData(
      deviceProfile = if (isMono) DeviceProfile.MONO_SPEAKER else DeviceProfile.STEREO_BOOMBOX,
      disableRightSpeaker = isMono,
      sourceWidth = bitmap.width,
      sourceHeight = bitmap.height,
      pins = pins
    )
    val refined = PixelGeometryRefiner.refine(bitmap, rawCal, searchRadiusNorm = 14)
    return AutoMapResult(
      calibration = refined,
      providerName = "Offline CV Analyzer",
      isCloud = false,
      summary = if (isMono) {
        "Detected mono speaker + screen + progress strip locally"
      } else {
        "Detected stereo speakers + screen + progress strip locally"
      }
    )
  }

  private fun detectBezelScreenQuad(
    luma: FloatArray,
    grad: FloatArray,
    w: Int,
    h: Int
  ): PinGeometry.Quad {
    var bestScore = -1f
    var bestBox = floatArrayOf(340f, 380f, 660f, 510f)
    val xStarts = listOf(0.28f, 0.33f, 0.38f)
    val xEnds = listOf(0.62f, 0.67f, 0.72f)
    val yStarts = listOf(0.26f, 0.34f, 0.40f)
    val yEnds = listOf(0.45f, 0.52f, 0.58f)

    for (xs in xStarts) for (xe in xEnds) {
      if (xe - xs < 0.18f) continue
      for (ys in yStarts) for (ye in yEnds) {
        if (ye - ys < 0.08f) continue
        val x0 = (xs * w).toInt(); val x1 = (xe * w).toInt()
        val y0 = (ys * h).toInt(); val y1 = (ye * h).toInt()
        var darkSum = 0f
        var count = 0
        for (y in y0 until y1 step 2) {
          for (x in x0 until x1 step 2) {
            darkSum += (1f - luma[y * w + x])
            count++
          }
        }
        var edgeSum = 0f
        var edgeCount = 0
        for (x in x0..x1 step 2) {
          edgeSum += grad[y0 * w + x] + grad[y1 * w + x]
          edgeCount += 2
        }
        val score = (darkSum / count.coerceAtLeast(1)) * 0.6f + (edgeSum / edgeCount.coerceAtLeast(1)) * 0.4f
        if (score > bestScore) {
          bestScore = score
          bestBox = floatArrayOf(xs * 1000f, ys * 1000f, xe * 1000f, ye * 1000f)
        }
      }
    }
    return PinGeometry.Quad(
      topLeft = NormalizedPoint(bestBox[0], bestBox[1]),
      topRight = NormalizedPoint(bestBox[2], bestBox[1]),
      bottomRight = NormalizedPoint(bestBox[2], bestBox[3]),
      bottomLeft = NormalizedPoint(bestBox[0], bestBox[3])
    )
  }
}
