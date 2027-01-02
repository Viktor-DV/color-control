package com.colorcontrol.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import com.colorcontrol.data.FolderIndex
import java.io.File

/** Декодирует изображение, уменьшенное до ~reqW×reqH (inSampleSize, степени двойки). */
fun decodeWallpaper(path: String, reqW: Int, reqH: Int): Bitmap? {
    val file = File(path)
    if (!file.exists()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= reqW &&
        bounds.outHeight / (sample * 2) >= reqH
    ) {
        sample *= 2
    }
    return BitmapFactory.decodeFile(
        path,
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
    )
}

fun isVideoPath(path: String): Boolean = FolderIndex.isVideo(File(path))
fun isAnimatedPath(path: String): Boolean = FolderIndex.isAnimated(File(path))

/**
 * GIF / animated WebP через системный ImageDecoder (API 28+).
 * Возвращает Drawable: для анимации — Animatable, для статичного webp — BitmapDrawable.
 */
fun decodeAnimated(path: String, reqW: Int, reqH: Int): Drawable? {
    val file = File(path)
    if (!file.exists()) return null
    return try {
        val src = ImageDecoder.createSource(file)
        ImageDecoder.decodeDrawable(src) { decoder, info, _ ->
            val sample = maxOf(
                1,
                maxOf(info.size.width / reqW.coerceAtLeast(1),
                    info.size.height / reqH.coerceAtLeast(1))
            )
            decoder.setTargetSampleSize(sample)
        }
    } catch (_: Exception) { null }
}

/**
 * Статичный кадр для lock-обоев (setBitmap принимает только Bitmap).
 * Видео — кадр через MediaMetadataRetriever; остальное — decodeWallpaper
 * (для gif/webp BitmapFactory отдаёт первый кадр).
 */
fun stillFor(path: String, reqW: Int, reqH: Int): Bitmap? {
    if (!isVideoPath(path)) return decodeWallpaper(path, reqW, reqH)
    val mr = MediaMetadataRetriever()
    return try {
        mr.setDataSource(path)
        // MediaMetadataRetriever отдаёт кадр в НАТИВНОМ разрешении:
        // 4K≈33МБ, 8K≈130МБ ARGB — на больших видео это OOM и десятки секунд.
        // Такие ролики пропускаем (обои всё равно покажет плеер).
        val vw = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val vh = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        if (vw.toLong() * vh > 60_000_000L) return null
        // ~0.5с от начала: первый кадр видео часто чёрный/заставка
        val frame = mr.getFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            ?: return null
        // cover-crop под reqW×reqH — как режим FILL
        val scale = maxOf(reqW.toFloat() / frame.width, reqH.toFloat() / frame.height)
        val sw = (frame.width * scale).toInt()
        val sh = (frame.height * scale).toInt()
        val scaled = Bitmap.createScaledBitmap(frame, sw, sh, true)
        val x = ((sw - reqW) / 2).coerceIn(0, sw - reqW)
        val y = ((sh - reqH) / 2).coerceIn(0, sh - reqH)
        val out = Bitmap.createBitmap(scaled, x, y, reqW, reqH)
        if (scaled != frame && scaled != out) scaled.recycle()
        if (frame != scaled && frame != out) frame.recycle()
        out
    } catch (_: Exception) {
        null
    } finally {
        try { mr.release() } catch (_: Exception) { }
    }
}
