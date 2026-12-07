package com.tushick.boxvision.engine.graphics

import android.content.Context
import android.graphics.*
import androidx.core.content.res.ResourcesCompat
import com.tushick.boxvision.R
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

class ProgressBarBitmapBuilder(context: Context) {
  private val jetBrainsMono: Typeface? = runCatching {
    ResourcesCompat.getFont(context, R.font.jetbrains_mono)
  }.getOrNull()

  private val bitmap = Bitmap.createBitmap(TEX_WIDTH, TEX_HEIGHT, Bitmap.Config.ARGB_8888)
  private val canvas = Canvas(bitmap)
  private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = Typeface.create(jetBrainsMono ?: Typeface.MONOSPACE, Typeface.BOLD)
    textAlign = Paint.Align.CENTER
    letterSpacing = 0.03f
  }

  fun renderTimestampTiles(
    positionMs: Long,
    durationMs: Long,
    accentRgb: FloatArray
  ): Bitmap {
    canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
    val posStr = formatTimestamp(positionMs)
    val durStr = formatTimestamp(durationMs)

    val brightAccent = boostReadableAccent(accentRgb)
    textPaint.color = brightAccent
    textPaint.setShadowLayer(4f, 0f, 0f, Color.argb(180, Color.red(brightAccent), Color.green(brightAccent), Color.blue(brightAccent)))

    drawCenteredTileText(posStr, tileIndex = 0)
    drawCenteredTileText(durStr, tileIndex = 1)
    return bitmap
  }

  private fun drawCenteredTileText(text: String, tileIndex: Int) {
    var sizePx = 36f
    textPaint.textSize = sizePx
    val measured = textPaint.measureText(text)
    if (measured > TILE_WIDTH - 10f && measured > 1f) {
      sizePx *= (TILE_WIDTH - 10f) / measured
      textPaint.textSize = max(sizePx, 18f)
    }
    val fm = textPaint.fontMetrics
    val centerX = tileIndex * TILE_WIDTH + TILE_WIDTH * 0.5f
    val baselineY = TILE_HEIGHT * 0.5f - (fm.ascent + fm.descent) * 0.5f
    canvas.drawText(text, centerX, baselineY, textPaint)
  }

  private fun boostReadableAccent(rgb: FloatArray): Int {
    val r = (rgb.getOrElse(0) { 0f }).coerceIn(0f, 1f)
    val g = (rgb.getOrElse(1) { 0.9f }).coerceIn(0f, 1f)
    val b = (rgb.getOrElse(2) { 1f }).coerceIn(0f, 1f)
    val luma = 0.299f * r + 0.587f * g + 0.114f * b
    val lift = if (luma < 0.45f) ((0.45f - luma) * 1.15f).coerceIn(0f, 0.55f) else 0.14f
    val outR = ((r + (1f - r) * lift) * 255f).roundToInt().coerceIn(0, 255)
    val outG = ((g + (0.96f - g) * lift) * 255f).roundToInt().coerceIn(0, 255)
    val outB = ((b + (0.88f - b) * lift) * 255f).roundToInt().coerceIn(0, 255)
    return Color.argb(255, outR, outG, outB)
  }

  companion object {
    const val TEX_WIDTH = 256
    const val TEX_HEIGHT = 64
    const val TILE_WIDTH = 128
    const val TILE_HEIGHT = 64

    fun formatTimestamp(ms: Long): String {
      val totalSec = (ms / 1000L).coerceAtLeast(0L)
      val mins = totalSec / 60L
      val secs = totalSec % 60L
      return String.format(Locale.US, "%02d:%02d", mins, secs)
    }
  }
}
