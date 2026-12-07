package com.tushick.boxvision.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.tushick.boxvision.R
import com.tushick.boxvision.core.model.AudioMetadata
import com.tushick.boxvision.core.model.BoxVisionProject
import com.tushick.boxvision.core.model.MediaSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class StagedImageResult(
  val filePath: String,
  val width: Int,
  val height: Int,
  val exifOrientation: Int,
  val extractedSwatches: List<String>
)

data class StagedAudioResult(
  val filePath: String,
  val metadata: AudioMetadata
)

object MediaLoader {
  private const val MAX_IMAGE_DIM = 2048

  suspend fun stageImageFromUri(context: Context, uri: Uri): Result<StagedImageResult> =
    withContext(Dispatchers.IO) {
      runCatching {
        val resolver = context.contentResolver
        val exifOrientation = resolver.openInputStream(uri)?.use { stream ->
          ExifInterface(stream).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
          )
        } ?: ExifInterface.ORIENTATION_NORMAL

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val srcW = bounds.outWidth.coerceAtLeast(1)
        val srcH = bounds.outHeight.coerceAtLeast(1)
        var sampleSize = 1
        while (max(srcW / sampleSize, srcH / sampleSize) > MAX_IMAGE_DIM * 2) {
          sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = resolver.openInputStream(uri)?.use {
          BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: error("Unable to decode selected image")

        val oriented = applyExifTransform(decoded, exifOrientation)
        if (oriented !== decoded) decoded.recycle()

        val scaled = scaleToMaxDimension(oriented, MAX_IMAGE_DIM)
        if (scaled !== oriented) oriented.recycle()

        val mediaDir = File(context.filesDir, "media/images").apply { mkdirs() }
        val outFile = File(mediaDir, "hw_${System.currentTimeMillis()}.jpg")
        FileOutputStream(outFile).use { fos ->
          scaled.compress(Bitmap.CompressFormat.JPEG, 92, fos)
        }
        val swatches = ArtworkColorExtractor.extractPalette(scaled)
        val finalW = scaled.width
        val finalH = scaled.height
        scaled.recycle()

        StagedImageResult(
          filePath = outFile.absolutePath,
          width = finalW,
          height = finalH,
          exifOrientation = exifOrientation,
          extractedSwatches = swatches
        )
      }
    }

  suspend fun loadProjectBitmap(context: Context, project: BoxVisionProject, maxDim: Int = MAX_IMAGE_DIM): Bitmap? =
    withContext(Dispatchers.IO) {
      runCatching {
        when (project.imageSourceType) {
          MediaSourceType.DEMO_RESOURCE -> {
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            BitmapFactory.decodeResource(context.resources, R.drawable.img_demo_boombox_1796527356417, opts)
          }
          MediaSourceType.FILE_PATH -> {
            val f = File(project.imagePathOrUri)
            if (!f.exists()) return@runCatching null
            decodeSampledFile(f.absolutePath, maxDim)
          }
          MediaSourceType.CONTENT_URI -> {
            val uri = Uri.parse(project.imagePathOrUri)
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
          }
          MediaSourceType.MISSING -> null
        }
      }.getOrNull()
    }

  suspend fun stageAudioFromUri(context: Context, uri: Uri): Result<StagedAudioResult> =
    withContext(Dispatchers.IO) {
      runCatching {
        val resolver = context.contentResolver
        val displayName = queryDisplayName(context, uri) ?: "track_${System.currentTimeMillis()}"
        val ext = displayName.substringAfterLast('.', "mp3").lowercase().take(6)
        val audioDir = File(context.filesDir, "media/audio").apply { mkdirs() }
        val outFile = File(audioDir, "trk_${System.currentTimeMillis()}.$ext")
        resolver.openInputStream(uri)?.use { input ->
          FileOutputStream(outFile).use { output -> input.copyTo(output) }
        } ?: error("Cannot open audio stream")

        val retriever = MediaMetadataRetriever()
        val metadata = try {
          retriever.setDataSource(outFile.absolutePath)
          val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: displayName.substringBeforeLast('.')
          val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            ?.takeIf { it.isNotBlank() }
            ?: "Unknown Artist"
          val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            ?.trim()
            .orEmpty()
          var durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
          if (durationMs <= 0L) {
            durationMs = extractDurationFallback(outFile)
          }
          val sampleRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
            ?.toIntOrNull() ?: 44100
          val mime = resolver.getType(uri) ?: "audio/$ext"
          AudioMetadata(
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            sampleRate = sampleRate,
            channels = 2,
            mimeType = mime
          )
        } finally {
          runCatching { retriever.release() }
        }

        StagedAudioResult(filePath = outFile.absolutePath, metadata = metadata)
      }
    }

  suspend fun extractEmbeddedAudioMetadata(
    context: Context,
    project: BoxVisionProject
  ): AudioMetadata = withContext(Dispatchers.IO) {
    val cur = project.audioMetadata
    when (project.audioSourceType) {
      MediaSourceType.DEMO_RESOURCE -> AudioMetadata(
        title = "Sunset Groove (116 BPM)",
        artist = "BoxVision Studio Demo",
        album = "BoxVision Sessions · Vol. 1",
        durationMs = cur.durationMs,
        sampleRate = cur.sampleRate,
        channels = cur.channels,
        mimeType = cur.mimeType
      )
      MediaSourceType.FILE_PATH -> {
        val file = File(project.audioPathOrUri)
        if (!file.exists()) return@withContext cur
        val retriever = MediaMetadataRetriever()
        try {
          retriever.setDataSource(file.absolutePath)
          val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: file.nameWithoutExtension
          val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            ?.takeIf { it.isNotBlank() }
            ?: "Unknown Artist"
          val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            ?.trim()
            .orEmpty()
          cur.copy(title = title, artist = artist, album = album)
        } catch (_: Exception) {
          cur
        } finally {
          runCatching { retriever.release() }
        }
      }
      MediaSourceType.CONTENT_URI -> {
        val uri = Uri.parse(project.audioPathOrUri)
        val displayName = queryDisplayName(context, uri)
        val retriever = MediaMetadataRetriever()
        try {
          retriever.setDataSource(context, uri)
          val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: displayName?.substringBeforeLast('.')
            ?: cur.title
          val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            ?.takeIf { it.isNotBlank() }
            ?: "Unknown Artist"
          val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            ?.trim()
            .orEmpty()
          cur.copy(title = title, artist = artist, album = album)
        } catch (_: Exception) {
          cur
        } finally {
          runCatching { retriever.release() }
        }
      }
      MediaSourceType.MISSING -> cur
    }
  }

  private fun extractDurationFallback(file: File): Long {
    if (file.extension.equals("wav", ignoreCase = true)) {
      val wavDur = runCatching {
        file.inputStream().use { com.tushick.boxvision.engine.audio.AudioDecoder.parseWavStream(it).durationMs }
      }.getOrNull()
      if (wavDur != null && wavDur > 0L) return wavDur
    }
    return runCatching {
      val extractor = android.media.MediaExtractor()
      try {
        extractor.setDataSource(file.absolutePath)
        for (i in 0 until extractor.trackCount) {
          val fmt = extractor.getTrackFormat(i)
          val mime = fmt.getString(android.media.MediaFormat.KEY_MIME) ?: continue
          if (mime.startsWith("audio/") && fmt.containsKey(android.media.MediaFormat.KEY_DURATION)) {
            return@runCatching (fmt.getLong(android.media.MediaFormat.KEY_DURATION) / 1000L).coerceAtLeast(0L)
          }
        }
        0L
      } finally {
        runCatching { extractor.release() }
      }
    }.getOrDefault(0L)
  }

  fun isProjectImageAvailable(project: BoxVisionProject): Boolean = when (project.imageSourceType) {
    MediaSourceType.DEMO_RESOURCE -> true
    MediaSourceType.FILE_PATH -> File(project.imagePathOrUri).exists()
    MediaSourceType.CONTENT_URI -> project.imagePathOrUri.isNotBlank()
    MediaSourceType.MISSING -> false
  }

  fun isProjectAudioAvailable(project: BoxVisionProject): Boolean = when (project.audioSourceType) {
    MediaSourceType.DEMO_RESOURCE -> true
    MediaSourceType.FILE_PATH -> File(project.audioPathOrUri).exists()
    MediaSourceType.CONTENT_URI -> project.audioPathOrUri.isNotBlank()
    MediaSourceType.MISSING -> false
  }

  private fun decodeSampledFile(path: String, maxDim: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (max(bounds.outWidth / sample, bounds.outHeight / sample) > maxDim * 2) {
      sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
      inSampleSize = sample
      inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val bmp = BitmapFactory.decodeFile(path, opts) ?: return null
    val scaled = scaleToMaxDimension(bmp, maxDim)
    if (scaled !== bmp) bmp.recycle()
    return scaled
  }

  private fun queryDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { c ->
          if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
  }

  fun applyExifTransform(bitmap: Bitmap, orientation: Int): Bitmap {
    val m = Matrix()
    when (orientation) {
      ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.setScale(-1f, 1f)
      ExifInterface.ORIENTATION_ROTATE_180 -> m.setRotate(180f)
      ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
        m.setRotate(180f)
        m.postScale(-1f, 1f)
      }
      ExifInterface.ORIENTATION_TRANSPOSE -> {
        m.setRotate(90f)
        m.postScale(-1f, 1f)
      }
      ExifInterface.ORIENTATION_ROTATE_90 -> m.setRotate(90f)
      ExifInterface.ORIENTATION_TRANSVERSE -> {
        m.setRotate(-90f)
        m.postScale(-1f, 1f)
      }
      ExifInterface.ORIENTATION_ROTATE_270 -> m.setRotate(-90f)
      else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
  }

  private fun scaleToMaxDimension(bitmap: Bitmap, maxDim: Int): Bitmap {
    val largest = max(bitmap.width, bitmap.height)
    if (largest <= maxDim) return bitmap
    val ratio = maxDim.toFloat() / largest.toFloat()
    val w = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
    val h = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(bitmap, w, h, true)
  }
}

object ArtworkColorExtractor {
  fun extractPalette(bitmap: Bitmap, maxColors: Int = 6): List<String> {
    val stepX = (bitmap.width / 28).coerceAtLeast(1)
    val stepY = (bitmap.height / 28).coerceAtLeast(1)
    val buckets = HashMap<Int, Int>()
    val hsv = FloatArray(3)
    var y = 0
    while (y < bitmap.height) {
      var x = 0
      while (x < bitmap.width) {
        val px = bitmap.getPixel(x, y)
        Color.colorToHSV(px, hsv)
        // Quantize to 4-bit per channel so similar hardware surfaces cluster cleanly
        val r = (Color.red(px) shr 4) shl 4
        val g = (Color.green(px) shr 4) shl 4
        val b = (Color.blue(px) shr 4) shl 4
        val weight = if (hsv[1] > 0.25f) 3 else 1
        val key = Color.rgb(r, g, b)
        buckets[key] = (buckets[key] ?: 0) + weight
        x += stepX
      }
      y += stepY
    }
    val sorted = buckets.entries
      .sortedByDescending { it.value }
      .map { it.key }
    val selected = mutableListOf<Int>()
    for (c in sorted) {
      if (selected.none { colorDistance(it, c) < 42 }) {
        selected.add(c)
        if (selected.size >= maxColors) break
      }
    }
    return selected.map { String.format("#%06X", 0xFFFFFF and it) }
      .ifEmpty { listOf("#00E5FF", "#151922", "#FFB000") }
  }

  fun computeHarmonies(hex: String): List<Pair<String, String>> {
    val color = runCatching { Color.parseColor(hex) }.getOrDefault(Color.CYAN)
    val hsv = FloatArray(3)
    Color.colorToHSV(color, hsv)
    fun shifted(deg: Float, satScale: Float = 1f, valScale: Float = 1f): String {
      val copy = floatArrayOf(
        ((hsv[0] + deg) % 360f + 360f) % 360f,
        (hsv[1] * satScale).coerceIn(0.15f, 1f),
        (hsv[2] * valScale).coerceIn(0.35f, 1f)
      )
      return String.format("#%06X", 0xFFFFFF and Color.HSVToColor(copy))
    }
    return listOf(
      "Complementary" to shifted(180f),
      "Split A" to shifted(150f),
      "Split B" to shifted(210f),
      "Triadic A" to shifted(120f),
      "Triadic B" to shifted(240f),
      "Analogous" to shifted(30f)
    )
  }

  fun samplePixelHex(bitmap: Bitmap, normX: Float, normY: Float): String {
    val px = ((normX / 1000f) * (bitmap.width - 1)).roundToInt().coerceIn(0, bitmap.width - 1)
    val py = ((normY / 1000f) * (bitmap.height - 1)).roundToInt().coerceIn(0, bitmap.height - 1)
    val c = bitmap.getPixel(px, py)
    return String.format("#%06X", 0xFFFFFF and c)
  }

  private fun colorDistance(a: Int, b: Int): Int {
    val dr = Color.red(a) - Color.red(b)
    val dg = Color.green(a) - Color.green(b)
    val db = Color.blue(a) - Color.blue(b)
    return kotlin.math.sqrt((dr * dr + dg * dg + db * db).toDouble()).toInt()
  }
}
