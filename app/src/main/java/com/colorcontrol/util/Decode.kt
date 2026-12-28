package com.colorcontrol.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
