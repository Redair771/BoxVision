package com.tushick.boxvision.engine.graphics

import android.content.Context
import android.graphics.*
import androidx.core.content.res.ResourcesCompat
import com.tushick.boxvision.R
import com.tushick.boxvision.core.model.*
import com.tushick.boxvision.engine.audio.AudioFrameTelemetry
import java.util.Locale

class MetadataBitmapBuilder(context: Context) {
  private val spaceGrotesk: Typeface? = runCatching {
    ResourcesCompat.getFont(context, R.font.space_grotesk)
  }.getOrNull()

  private val jetBrainsMono: Typeface? = runCatching {
    ResourcesCompat.getFont(context, R.font.jetbrains_mono)
  }.getOrNull()

  private val bitmap = Bitmap.createBitmap(640, 220, Bitmap.Config.ARGB_8888)
  private val canvas = Canvas(bitmap)
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeWidth = 1.5f
  }

  fun renderMetadataBitmap(
    project: BoxVisionProject,
    telemetry: AudioFrameTelemetry,
    positionMs: Long,
    durationMs: Long
  ): Bitmap {
    canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
    val meta = project.visualConfig.metadataType
    val hasProgress = meta.showTimeProgress && durationMs > 0L
    if (!meta.showTitle && !meta.showArtist && !hasProgress && !meta.showTelemetryOverlay) {
      return bitmap
    }

    val accentColor = runCatching {
      Color.parseColor(project.visualConfig.colorLab.globalAccentHex)
    }.getOrDefault(Color.CYAN)

    val pillRect = computePillBounds(meta, hasProgress)
    val pillTop = pillRect.top

    // Compact frosted bottom glass pill leaving the upper visualizer bright and unobstructed
    if (meta.plateOpacity > 0.02f) {
      val bgAlpha = (meta.plateOpacity * 215f).toInt().coerceIn(0, 225)
      bgPaint.color = Color.argb(bgAlpha, 7, 11, 18)
      canvas.drawRoundRect(pillRect, 14f, 14f, bgPaint)

      val borderAlpha = (meta.plateOpacity * 130f).toInt().coerceIn(18, 140)
      borderPaint.color = Color.argb(
        borderAlpha,
        Color.red(accentColor),
        Color.green(accentColor),
        Color.blue(accentColor)
      )
      canvas.drawRoundRect(pillRect, 14f, 14f, borderPaint)
    }

    val selectedFace = when (meta.fontChoice) {
      MetadataFontChoice.SPACE_GROTESK -> spaceGrotesk ?: Typeface.SANS_SERIF
      MetadataFontChoice.JETBRAINS_MONO -> jetBrainsMono ?: Typeface.MONOSPACE
      MetadataFontChoice.SYSTEM_SANS -> Typeface.SANS_SERIF
    }

    paint.typeface = selectedFace
    paint.letterSpacing = meta.letterSpacing
    paint.setShadowLayer(4f, 0f, 1.5f, Color.argb(190, 0, 0, 0))
    paint.textAlign = when (meta.alignment) {
      MetadataAlignment.LEFT -> Paint.Align.LEFT
      MetadataAlignment.CENTER -> Paint.Align.CENTER
      MetadataAlignment.RIGHT -> Paint.Align.RIGHT
    }
    val xPos = when (meta.alignment) {
      MetadataAlignment.LEFT -> 30f
      MetadataAlignment.CENTER -> 320f
      MetadataAlignment.RIGHT -> 610f
    }

    var yCursor = if (hasProgress) pillTop + 26f else pillTop + 28f
    if (meta.showTitle) {
      paint.color = Color.WHITE
      paint.textSize = (22f * meta.titleScale).coerceIn(15f, 34f)
      paint.isFakeBoldText = true
      val title = project.audioMetadata.title.ifBlank { project.name }.take(34)
      canvas.drawText(title, xPos, yCursor, paint)
      yCursor += (21f * meta.artistScale).coerceIn(16f, 28f)
    }

    if (meta.showArtist) {
      paint.color = accentColor
      paint.isFakeBoldText = false
      paint.textSize = (16f * meta.artistScale).coerceIn(12f, 26f)
      val artist = project.audioMetadata.artist.ifBlank { "BoxVision Studio" }.take(38)
      canvas.drawText(artist, xPos, yCursor, paint)
    }

    if (meta.showTelemetryOverlay) {
      paint.typeface = jetBrainsMono ?: Typeface.MONOSPACE
      paint.isFakeBoldText = false
      paint.textAlign = Paint.Align.RIGHT
      paint.textSize = 13.5f
      paint.color = Color.argb(235, 16, 232, 138)
      val tel = String.format(
        Locale.US,
        "SUB %.0f%%  BASS %.0f%%  RMS %.0f%%",
        telemetry.subBass * 100f,
        telemetry.bass * 100f,
        ((telemetry.leftRms + telemetry.rightRms) * 50f)
      )
      val telY = if (meta.alignment == MetadataAlignment.RIGHT && (meta.showTitle || meta.showArtist)) {
        pillTop + 18f
      } else {
        pillTop + 22f
      }
      canvas.drawText(tel, 610f, telY, paint)
    }

    if (hasProgress) {
      paint.typeface = jetBrainsMono ?: Typeface.MONOSPACE
      paint.isFakeBoldText = false
      paint.textSize = 15f
      paint.textAlign = Paint.Align.LEFT
      paint.color = Color.argb(235, 226, 236, 248)
      val curStr = formatTime(positionMs)
      val totStr = formatTime(durationMs)
      canvas.drawText(curStr, 30f, 197f, paint)
      paint.textAlign = Paint.Align.RIGHT
      canvas.drawText(totStr, 610f, 197f, paint)

      val barLeft = 98f
      val barRight = 542f
      val barY = 192f
      bgPaint.color = Color.argb(72, 255, 255, 255)
      canvas.drawRoundRect(RectF(barLeft, barY - 3.5f, barRight, barY + 3.5f), 4f, 4f, bgPaint)
      val prog = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
      bgPaint.color = accentColor
      canvas.drawRoundRect(
        RectF(barLeft, barY - 3.5f, barLeft + (barRight - barLeft) * prog, barY + 3.5f),
        4f,
        4f,
        bgPaint
      )
    }

    return bitmap
  }

  private val pinBitmap = Bitmap.createBitmap(PIN_TEX_WIDTH, PIN_TEX_HEIGHT, Bitmap.Config.ARGB_8888)
  private val pinCanvas = Canvas(pinBitmap)
  private val pinTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val pinPlatePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val pinBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeWidth = 2.5f
  }

  fun renderPinOverlayBitmap(
    pin: CalibrationPin,
    project: BoxVisionProject,
    effectiveAccentHex: String
  ): Bitmap {
    pinCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
    val style = pin.overlayStyle
    val meta = project.audioMetadata
    val accentInt = runCatching { Color.parseColor(effectiveAccentHex) }.getOrDefault(Color.CYAN)
    val customTextInt = style.customTextColorHex?.let {
      runCatching { Color.parseColor(it) }.getOrNull()
    }

    val rect = RectF(6f, 6f, PIN_TEX_WIDTH - 6f, PIN_TEX_HEIGHT - 6f)
    when (style.backdrop) {
      PinOverlayBackdrop.TRANSPARENT -> Unit
      PinOverlayBackdrop.SOFT_GLASS -> {
        pinPlatePaint.color = Color.argb(156, 8, 12, 20)
        pinCanvas.drawRoundRect(rect, 20f, 20f, pinPlatePaint)
        pinBorderPaint.color = Color.argb(145, Color.red(accentInt), Color.green(accentInt), Color.blue(accentInt))
        pinCanvas.drawRoundRect(rect, 20f, 20f, pinBorderPaint)
      }
      PinOverlayBackdrop.DARK_LCD -> {
        pinPlatePaint.color = Color.argb(246, 7, 10, 15)
        pinCanvas.drawRoundRect(rect, 16f, 16f, pinPlatePaint)
        pinBorderPaint.color = Color.argb(190, Color.red(accentInt), Color.green(accentInt), Color.blue(accentInt))
        pinCanvas.drawRoundRect(rect, 16f, 16f, pinBorderPaint)
      }
    }

    val face = when (project.visualConfig.metadataType.fontChoice) {
      MetadataFontChoice.SPACE_GROTESK -> spaceGrotesk ?: Typeface.SANS_SERIF
      MetadataFontChoice.JETBRAINS_MONO -> jetBrainsMono ?: Typeface.MONOSPACE
      MetadataFontChoice.SYSTEM_SANS -> Typeface.SANS_SERIF
    }
    pinTextPaint.typeface = face
    pinTextPaint.letterSpacing = project.visualConfig.metadataType.letterSpacing.coerceIn(0f, 0.16f)
    pinTextPaint.textAlign = when (style.alignment) {
      MetadataAlignment.LEFT -> Paint.Align.LEFT
      MetadataAlignment.CENTER -> Paint.Align.CENTER
      MetadataAlignment.RIGHT -> Paint.Align.RIGHT
    }
    val padX = 28f
    val xPos = when (style.alignment) {
      MetadataAlignment.LEFT -> padX
      MetadataAlignment.CENTER -> PIN_TEX_WIDTH * 0.5f
      MetadataAlignment.RIGHT -> PIN_TEX_WIDTH - padX
    }
    val maxWidth = PIN_TEX_WIDTH - padX * 2f

    if (style.backdrop == PinOverlayBackdrop.TRANSPARENT) {
      pinTextPaint.setShadowLayer(8f, 0f, 2f, Color.argb(220, 0, 0, 0))
    } else {
      pinTextPaint.setShadowLayer(4f, 0f, 1.5f, Color.argb(170, 0, 0, 0))
    }

    val titleText = meta.title.ifBlank { project.name.ifBlank { "Untitled Track" } }.take(64)
    val artistText = meta.artist.ifBlank { "Unknown Artist" }.take(64)
    val artistAlbumLine = if (style.showAlbum && meta.album.isNotBlank()) {
      "$artistText · ${meta.album.take(48)}"
    } else {
      artistText
    }

    when (pin.type) {
      PinType.TRACK_TITLE -> {
        pinTextPaint.color = customTextInt ?: Color.WHITE
        pinTextPaint.isFakeBoldText = true
        drawFittedSingleLine(pinCanvas, titleText, xPos, PIN_TEX_HEIGHT * 0.5f, 76f, 24f, maxWidth, pinTextPaint)
      }
      PinType.ARTIST -> {
        pinTextPaint.color = customTextInt ?: accentInt
        pinTextPaint.isFakeBoldText = false
        drawFittedSingleLine(pinCanvas, artistAlbumLine, xPos, PIN_TEX_HEIGHT * 0.5f, 64f, 22f, maxWidth, pinTextPaint)
      }
      PinType.METADATA_CARD -> {
        pinTextPaint.color = customTextInt ?: Color.WHITE
        pinTextPaint.isFakeBoldText = true
        drawFittedSingleLine(pinCanvas, titleText, xPos, PIN_TEX_HEIGHT * 0.36f, 56f, 22f, maxWidth, pinTextPaint)

        val subColor = if (customTextInt != null) {
          Color.argb(225, Color.red(customTextInt), Color.green(customTextInt), Color.blue(customTextInt))
        } else {
          accentInt
        }
        pinTextPaint.color = subColor
        pinTextPaint.isFakeBoldText = false
        drawFittedSingleLine(pinCanvas, artistAlbumLine, xPos, PIN_TEX_HEIGHT * 0.72f, 40f, 18f, maxWidth, pinTextPaint)
      }
      else -> Unit
    }
    return pinBitmap
  }

  private fun drawFittedSingleLine(
    targetCanvas: Canvas,
    text: String,
    x: Float,
    centerY: Float,
    desiredSizePx: Float,
    minSizePx: Float,
    maxWidthPx: Float,
    textPaint: Paint
  ) {
    textPaint.textSize = desiredSizePx
    val measured = textPaint.measureText(text).coerceAtLeast(1f)
    if (measured > maxWidthPx) {
      textPaint.textSize = (desiredSizePx * (maxWidthPx / measured)).coerceAtLeast(minSizePx)
    }
    val fm = textPaint.fontMetrics
    val baseline = centerY - (fm.ascent + fm.descent) * 0.5f
    targetCanvas.drawText(text, x, baseline, textPaint)
  }

  private fun formatTime(ms: Long): String {
    val sec = (ms / 1000L).coerceAtLeast(0L)
    return String.format(Locale.US, "%02d:%02d", sec / 60L, sec % 60L)
  }

  companion object {
    const val PIN_TEX_WIDTH = 768
    const val PIN_TEX_HEIGHT = 192

    fun buildPinOverlaySignature(
      pin: CalibrationPin,
      project: BoxVisionProject,
      effectiveAccentHex: String
    ): String {
      val m = project.audioMetadata
      val vt = project.visualConfig.metadataType
      val s = pin.overlayStyle
      return "${pin.id}|${pin.type.name}|${m.title}|${m.artist}|${m.album}|${project.name}|" +
        "${vt.fontChoice.name}|${vt.letterSpacing}|$effectiveAccentHex|" +
        "${s.backdrop.name}|${s.alignment.name}|${s.showAlbum}|${s.customTextColorHex.orEmpty()}"
    }

    fun computePillBounds(meta: MetadataTypeConfig, hasProgress: Boolean): RectF {
      val hasHeaderText = meta.showTitle || meta.showArtist || meta.showTelemetryOverlay
      val pillTop = when {
        hasHeaderText && hasProgress -> 118f
        hasHeaderText -> 136f
        else -> 168f
      }
      return RectF(16f, pillTop, 624f, 210f)
    }
  }
}
