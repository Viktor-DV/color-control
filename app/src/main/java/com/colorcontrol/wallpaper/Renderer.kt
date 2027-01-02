package com.colorcontrol.wallpaper

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import com.colorcontrol.data.FillMode

/** Рисует bitmap на canvas согласно режиму заполнения. Без анимации — один кадр. */
object Renderer {

    fun draw(canvas: Canvas, bmp: Bitmap, w: Int, h: Int, mode: FillMode, night: Boolean = true) {
        val mode = if (mode == FillMode.SMART_AUTO) smartMode(bmp, w, h) else mode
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
            FillMode.SMART_AUTO -> Unit // разрешён выше, сюда не попадает
        }
    }

    /**
     * «Умное» заполнение: если при cover-режиме теряется >30% кадра
     * (картинка сильно не совпадает по AR с экраном — напр. 16:9 на 20:9),
     * вписываем целиком на размытом фоне; иначе обычный FILL.
     */
    private fun smartMode(bmp: Bitmap, w: Int, h: Int): FillMode {
        val sx = w.toFloat() / bmp.width
        val sy = h.toFloat() / bmp.height
        val scale = maxOf(sx, sy)
        val visible = (sx * sy) / (scale * scale) // доля кадра, попадающая на экран
        return if (visible >= 0.7f) FillMode.FILL else FillMode.FIT
    }

    /**
     * Рисует анимированный drawable (GIF / animated WebP) по тому же fillMode.
     * FIT с фоном для анимации — приближение: растянутый полупрозрачный кадр.
     */
    fun drawAnim(canvas: Canvas, d: Drawable, w: Int, h: Int, mode: FillMode, night: Boolean = true) {
        canvas.drawColor(if (night) Color.BLACK else Color.WHITE)
        val iw = d.intrinsicWidth.coerceAtLeast(1)
        val ih = d.intrinsicHeight.coerceAtLeast(1)
        val eff = if (mode == FillMode.SMART_AUTO) {
            val sx = w.toFloat() / iw; val sy = h.toFloat() / ih
            val sc = maxOf(sx, sy)
            if ((sx * sy) / (sc * sc) >= 0.7f) FillMode.FILL else FillMode.FIT
        } else mode

        fun rect(fill: Boolean): Rect {
            val s = if (fill) maxOf(w.toFloat() / iw, h.toFloat() / ih)
                    else minOf(w.toFloat() / iw, h.toFloat() / ih)
            val dw = iw * s; val dh = ih * s
            return Rect(
                ((w - dw) / 2).toInt(), ((h - dh) / 2).toInt(),
                ((w + dw) / 2).toInt(), ((h + dh) / 2).toInt()
            )
        }

        when (eff) {
            FillMode.FIT -> {
                // «фон» — тот же кадр на весь экран с малой альфой
                d.alpha = 90
                d.bounds = Rect(0, 0, w, h)
                d.draw(canvas)
                d.alpha = 255
                d.bounds = rect(fill = false)
                d.draw(canvas)
            }
            FillMode.FIT_PLAIN, FillMode.SMART_AUTO -> {
                d.bounds = rect(fill = false); d.draw(canvas)
            }
            FillMode.STRETCH -> {
                d.bounds = Rect(0, 0, w, h); d.draw(canvas)
            }
            else -> { // FILL
                d.bounds = rect(fill = true); d.draw(canvas)
            }
        }
    }
}
