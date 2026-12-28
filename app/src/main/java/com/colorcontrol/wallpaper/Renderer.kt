package com.colorcontrol.wallpaper

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import com.colorcontrol.data.FillMode

/** Рисует bitmap на canvas согласно режиму заполнения. Без анимации — один кадр. */
object Renderer {

    fun draw(canvas: Canvas, bmp: Bitmap, w: Int, h: Int, mode: FillMode, night: Boolean = true) {
        canvas.drawColor(if (night) Color.BLACK else Color.WHITE)
        when (mode) {
            FillMode.FILL -> {
                val scale = maxOf(w.toFloat() / bmp.width, h.toFloat() / bmp.height)
                val dw = bmp.width * scale
                val dh = bmp.height * scale
                val m = Matrix().apply {
                    setScale(scale, scale)
                    postTranslate((w - dw) / 2f, (h - dh) / 2f)
                }
                canvas.drawBitmap(bmp, m, null)
            }
            FillMode.FIT -> {
                // поля letterbox заливаем тем же кадром: растянутый + затемнённый
                val dim = Paint().apply { alpha = 110 }
                canvas.drawBitmap(
                    bmp, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), dim
                )
                val scale = minOf(w.toFloat() / bmp.width, h.toFloat() / bmp.height)
                val dw = bmp.width * scale
                val dh = bmp.height * scale
                val m = Matrix().apply {
                    setScale(scale, scale)
                    postTranslate((w - dw) / 2f, (h - dh) / 2f)
                }
                canvas.drawBitmap(bmp, m, null)
            }
            FillMode.FIT_PLAIN -> {
                val scale = minOf(w.toFloat() / bmp.width, h.toFloat() / bmp.height)
                val dw = bmp.width * scale
                val dh = bmp.height * scale
                val m = Matrix().apply {
                    setScale(scale, scale)
                    postTranslate((w - dw) / 2f, (h - dh) / 2f)
                }
                canvas.drawBitmap(bmp, m, null)
            }
            FillMode.STRETCH -> {
                canvas.drawBitmap(bmp, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), null)
            }
        }
    }
}
