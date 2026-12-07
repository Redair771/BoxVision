package com.tushick.boxvision.engine.graphics

import com.tushick.boxvision.core.model.NormalizedPoint
import com.tushick.boxvision.core.model.PinGeometry
import kotlin.math.abs

object HomographyCalculator {

  fun validateQuad(quad: PinGeometry.Quad): Boolean = quad.isConvex()

  /**
   * Computes a 3x3 column-major inverse homography matrix mapping quad UV/NDC [0..1]^2
   * or inverse mapping screen pixels to unit quad space [0..1]^2.
   * Source corners: (0,0), (1,0), (1,1), (0,1).
   * Destination corners: normalized [0..1] in [0..1000] image plane.
   */
  fun solveUnitSquareToQuad(quad: PinGeometry.Quad): FloatArray {
    val x0 = quad.topLeft.x / 1000f
    val y0 = quad.topLeft.y / 1000f
    val x1 = quad.topRight.x / 1000f
    val y1 = quad.topRight.y / 1000f
    val x2 = quad.bottomRight.x / 1000f
    val y2 = quad.bottomRight.y / 1000f
    val x3 = quad.bottomLeft.x / 1000f
    val y3 = quad.bottomLeft.y / 1000f

    val dx1 = x1 - x2
    val dx2 = x3 - x2
    val sx = x0 - x1 + x2 - x3
    val dy1 = y1 - y2
    val dy2 = y3 - y2
    val sy = y0 - y1 + y2 - y3

    val det = dx1 * dy2 - dx2 * dy1
    if (abs(det) < 1e-7f) {
      return floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    }

    val g = (sx * dy2 - dx2 * sy) / det
    val h = (dx1 * sy - sx * dy1) / det

    val a = x1 - x0 + g * x1
    val b = x3 - x0 + h * x3
    val c = x0

    val d = y1 - y0 + g * y1
    val e = y3 - y0 + h * y3
    val f = y0

    // Row-major 3x3:
    // [ a  b  c ]
    // [ d  e  f ]
    // [ g  h  1 ]
    return floatArrayOf(a, b, c, d, e, f, g, h, 1f)
  }

  fun invert3x3(m: FloatArray): FloatArray {
    val a = m[0]; val b = m[1]; val c = m[2]
    val d = m[3]; val e = m[4]; val f = m[5]
    val g = m[6]; val h = m[7]; val i = m[8]

    val c00 = e * i - f * h
    val c01 = -(d * i - f * g)
    val c02 = d * h - e * g

    val c10 = -(b * i - c * h)
    val c11 = a * i - c * g
    val c12 = -(a * h - b * g)

    val c20 = b * f - c * e
    val c21 = -(a * f - c * d)
    val c22 = a * e - b * d

    val det = a * c00 + b * c01 + c * c02
    if (abs(det) < 1e-8f) {
      return floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    }
    val invDet = 1f / det
    return floatArrayOf(
      c00 * invDet, c10 * invDet, c20 * invDet,
      c01 * invDet, c11 * invDet, c21 * invDet,
      c02 * invDet, c12 * invDet, c22 * invDet
    )
  }

  fun transformPoint(m: FloatArray, x: Float, y: Float): NormalizedPoint {
    val w = m[6] * x + m[7] * y + m[8]
    val safeW = if (abs(w) < 1e-6f) 1e-6f else w
    val ox = (m[0] * x + m[1] * y + m[2]) / safeW
    val oy = (m[3] * x + m[4] * y + m[5]) / safeW
    return NormalizedPoint(ox, oy)
  }
}
