package com.tushick.boxvision.engine.mapping

import android.graphics.Bitmap
import android.graphics.Color
import com.tushick.boxvision.core.model.*
import com.tushick.boxvision.engine.graphics.HomographyCalculator
import kotlin.math.*

object PixelGeometryRefiner {

  fun refine(
    bitmap: Bitmap,
    calibration: CalibrationData,
    searchRadiusNorm: Int = 18
  ): CalibrationData {
    if (searchRadiusNorm <= 0) return calibration
    val luma = buildLuminanceMap(bitmap)
    val w = bitmap.width
    val h = bitmap.height

    val refinedPins = calibration.pins.map { pin ->
      if (pin.locked) return@map pin
      when (val g = pin.geometry) {
        is PinGeometry.Quad -> {
          val snapped = snapQuadCorners(luma, w, h, g, searchRadiusNorm)
          val normalized = if (pin.type == PinType.PROGRESS) normalizeProgressHeight(snapped) else snapped
          pin.copy(geometry = normalized)
        }
        is PinGeometry.Circle -> {
          if (pin.type == PinType.SPEAKER) {
            pin.copy(geometry = snapCircleSeam(luma, w, h, g, searchRadiusNorm.coerceAtMost(16)))
          } else pin
        }
        is PinGeometry.Anchor -> pin
      }
    }
    return calibration.copy(pins = refinedPins)
  }

  fun snapSingleCorner(
    bitmap: Bitmap,
    quad: PinGeometry.Quad,
    cornerIndex: Int,
    searchRadiusNorm: Int = 14
  ): PinGeometry.Quad {
    if (searchRadiusNorm <= 0) return quad
    val luma = buildLuminanceMap(bitmap)
    val pt = quad.corners()[cornerIndex]
    val best = findStrongestEdgeNear(luma, bitmap.width, bitmap.height, pt.x, pt.y, searchRadiusNorm)
    val candidate = quad.withCorner(cornerIndex, best)
    return if (HomographyCalculator.validateQuad(candidate)) candidate else quad
  }

  fun snapCircleSeam(
    bitmap: Bitmap,
    circle: PinGeometry.Circle,
    searchRadiusNorm: Int = 16
  ): PinGeometry.Circle {
    if (searchRadiusNorm <= 0) return circle
    val luma = buildLuminanceMap(bitmap)
    return snapCircleSeam(luma, bitmap.width, bitmap.height, circle, searchRadiusNorm)
  }

  private fun snapQuadCorners(
    luma: FloatArray,
    w: Int,
    h: Int,
    quad: PinGeometry.Quad,
    radiusNorm: Int
  ): PinGeometry.Quad {
    var current = quad
    for (i in 0 until 4) {
      val c = current.corners()[i]
      val snapped = findStrongestEdgeNear(luma, w, h, c.x, c.y, radiusNorm)
      val candidate = current.withCorner(i, snapped)
      if (HomographyCalculator.validateQuad(candidate)) {
        current = candidate
      }
    }
    return current
  }

  private fun findStrongestEdgeNear(
    luma: FloatArray,
    w: Int,
    h: Int,
    normX: Float,
    normY: Float,
    radiusNorm: Int
  ): NormalizedPoint {
    val cx = ((normX / 1000f) * (w - 1)).roundToInt().coerceIn(2, w - 3)
    val cy = ((normY / 1000f) * (h - 1)).roundToInt().coerceIn(2, h - 3)
    val rx = ((radiusNorm / 1000f) * w).roundToInt().coerceIn(2, 32)
    val ry = ((radiusNorm / 1000f) * h).roundToInt().coerceIn(2, 32)

    var bestScore = -1f
    var bestX = cx
    var bestY = cy
    val step = max(1, min(rx, ry) / 6)

    var y = (cy - ry).coerceIn(2, h - 3)
    while (y <= (cy + ry).coerceAtMost(h - 3)) {
      var x = (cx - rx).coerceIn(2, w - 3)
      while (x <= (cx + rx).coerceAtMost(w - 3)) {
        val gx = abs(luma[y * w + (x + 1)] - luma[y * w + (x - 1)])
        val gy = abs(luma[(y + 1) * w + x] - luma[(y - 1) * w + x])
        val grad = gx + gy
        val distPenalty = hypot((x - cx).toFloat(), (y - cy).toFloat()) * 0.008f
        val score = grad - distPenalty
        if (score > bestScore) {
          bestScore = score
          bestX = x
          bestY = y
        }
        x += step
      }
      y += step
    }

    return if (bestScore > 0.14f) {
      NormalizedPoint(bestX * 1000f / (w - 1), bestY * 1000f / (h - 1)).clamped()
    } else {
      NormalizedPoint(normX, normY).clamped()
    }
  }

  private fun snapCircleSeam(
    luma: FloatArray,
    w: Int,
    h: Int,
    circle: PinGeometry.Circle,
    radiusNorm: Int
  ): PinGeometry.Circle {
    var bestScore = -1f
    var bestCx = circle.centerX
    var bestCy = circle.centerY
    var bestR = circle.radius

    val centerStep = max(2f, radiusNorm / 4f)
    var dy = -radiusNorm.toFloat()
    while (dy <= radiusNorm) {
      var dx = -radiusNorm.toFloat()
      while (dx <= radiusNorm) {
        val cx = (circle.centerX + dx).coerceIn(40f, 960f)
        val cy = (circle.centerY + dy).coerceIn(40f, 960f)
        for (rMul in listOf(0.86f, 0.93f, 1.0f, 1.07f, 1.14f)) {
          val r = (circle.radius * rMul).coerceIn(24f, 400f)
          val score = radialEdgeScore(luma, w, h, cx, cy, r)
          if (score > bestScore) {
            bestScore = score
            bestCx = cx
            bestCy = cy
            bestR = r
          }
        }
        dx += centerStep
      }
      dy += centerStep
    }
    return PinGeometry.Circle(bestCx, bestCy, bestR).clamped()
  }

  private fun radialEdgeScore(
    luma: FloatArray,
    w: Int,
    h: Int,
    cxNorm: Float,
    cyNorm: Float,
    rNorm: Float
  ): Float {
    var sum = 0f
    val samples = 16
    for (i in 0 until samples) {
      val ang = (2.0 * PI * i / samples)
      val cosA = cos(ang).toFloat()
      val sinA = sin(ang).toFloat()
      val rIn = (rNorm - 6f).coerceAtLeast(4f)
      val rOut = rNorm + 6f
      val xIn = (((cxNorm + cosA * rIn) / 1000f) * (w - 1)).roundToInt().coerceIn(0, w - 1)
      val yIn = (((cyNorm + sinA * rIn) / 1000f) * (h - 1)).roundToInt().coerceIn(0, h - 1)
      val xOut = (((cxNorm + cosA * rOut) / 1000f) * (w - 1)).roundToInt().coerceIn(0, w - 1)
      val yOut = (((cyNorm + sinA * rOut) / 1000f) * (h - 1)).roundToInt().coerceIn(0, h - 1)
      sum += abs(luma[yOut * w + xOut] - luma[yIn * w + xIn])
    }
    return sum / samples
  }

  private fun normalizeProgressHeight(quad: PinGeometry.Quad): PinGeometry.Quad {
    val avgTop = (quad.topLeft.y + quad.topRight.y) * 0.5f
    val avgBot = (quad.bottomLeft.y + quad.bottomRight.y) * 0.5f
    if (avgBot - avgTop <= 36f) return quad
    val midY = (avgTop + avgBot) * 0.5f
    return quad.copy(
      topLeft = quad.topLeft.copy(y = (midY - 12f).coerceIn(0f, 1000f)),
      topRight = quad.topRight.copy(y = (midY - 12f).coerceIn(0f, 1000f)),
      bottomRight = quad.bottomRight.copy(y = (midY + 12f).coerceIn(0f, 1000f)),
      bottomLeft = quad.bottomLeft.copy(y = (midY + 12f).coerceIn(0f, 1000f))
    )
  }

  private fun buildLuminanceMap(bitmap: Bitmap): FloatArray {
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    val luma = FloatArray(w * h)
    for (i in pixels.indices) {
      val c = pixels[i]
      luma[i] = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
    }
    return luma
  }
}
