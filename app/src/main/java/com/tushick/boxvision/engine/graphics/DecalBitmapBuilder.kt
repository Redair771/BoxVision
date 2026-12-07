package com.tushick.boxvision.engine.graphics

import android.content.Context
import android.graphics.*
import androidx.core.content.res.ResourcesCompat
import com.tushick.boxvision.R
import com.tushick.boxvision.core.model.DecalPresetStyle
import com.tushick.boxvision.core.model.HardwareDecal

class DecalBitmapBuilder(context: Context) {
  private val jetBrainsMono: Typeface? = runCatching {
    ResourcesCompat.getFont(context, R.font.jetbrains_mono)
  }.getOrNull()

  private val spaceGrotesk: Typeface? = runCatching {
    ResourcesCompat.getFont(context, R.font.space_grotesk)
  }.getOrNull()

  private val bitmap = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
  private val canvas = Canvas(bitmap)
  private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
  private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)

  private var lastSignature: String? = null

  fun getOrRenderDecals(decals: List<HardwareDecal>): Pair<Bitmap, Boolean> {
    val sig = decals.joinToString("|") {
      "${it.id}:${it.style.name}:${it.text}:${it.x}:${it.y}:${it.scale}:${it.colorHex}:${it.glowEnabled}"
    }
    if (sig == lastSignature) {
      return bitmap to false
    }
    lastSignature = sig
    canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

    for (decal in decals) {
      val s = decal.scale.coerceIn(0.5f, 2.5f)
      val cx = (decal.x.coerceIn(20f, 980f) / 1000f) * bitmap.width
      val cy = (decal.y.coerceIn(20f, 980f) / 1000f) * bitmap.height
      val badgeColor = runCatching { Color.parseColor(decal.colorHex) }.getOrDefault(Color.CYAN)

      textPaint.typeface = when (decal.style) {
        DecalPresetStyle.REC, DecalPresetStyle.DOLBY_NR -> jetBrainsMono ?: Typeface.MONOSPACE
        else -> spaceGrotesk ?: Typeface.SANS_SERIF
      }
      textPaint.textSize = 24f * s
      textPaint.letterSpacing = 0.08f
      textPaint.isFakeBoldText = true
      textPaint.textAlign = Paint.Align.CENTER
      textPaint.color = if (decal.style == DecalPresetStyle.REC) Color.rgb(255, 84, 108) else badgeColor

      if (decal.glowEnabled) {
        textPaint.setShadowLayer(10f * s, 0f, 0f, badgeColor)
      } else {
        textPaint.clearShadowLayer()
      }

      val label = decal.text.ifBlank { decal.style.defaultText }.take(20)
      val textW = textPaint.measureText(label)
      val padX = 18f * s
      val padY = 11f * s
      val boxW = textW + padX * 2f
      val boxH = textPaint.textSize + padY * 2f
      val rect = RectF(cx - boxW * 0.5f, cy - boxH * 0.5f, cx + boxW * 0.5f, cy + boxH * 0.5f)
      val cornerR = 8f * s

      bgPaint.color = Color.argb(205, 8, 11, 18)
      if (decal.glowEnabled) {
        borderPaint.setShadowLayer(12f * s, 0f, 0f, badgeColor)
      } else {
        borderPaint.clearShadowLayer()
      }
      borderPaint.strokeWidth = (2.2f * s).coerceIn(1.5f, 5f)
      borderPaint.color = Color.argb(220, Color.red(badgeColor), Color.green(badgeColor), Color.blue(badgeColor))

      canvas.drawRoundRect(rect, cornerR, cornerR, bgPaint)
      canvas.drawRoundRect(rect, cornerR, cornerR, borderPaint)

      val fm = textPaint.fontMetrics
      val baseline = cy - (fm.ascent + fm.descent) * 0.5f
      canvas.drawText(label, cx, baseline, textPaint)
    }

    return bitmap to true
  }
}
