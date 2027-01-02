package com.colorcontrol.wallpaper

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import com.colorcontrol.data.FillMode
import com.colorcontrol.data.SettingsStore
import com.colorcontrol.data.WallpaperRepository
import com.colorcontrol.util.decodeAnimated
import com.colorcontrol.util.isAnimatedPath
import com.colorcontrol.util.isVideoPath
import com.colorcontrol.util.stillFor
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class MediaKind { NONE, IMAGE, ANIM }

class ColorWallpaperService : WallpaperService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var repo: WallpaperRepository
    private lateinit var store: SettingsStore

    // tab(0=home,1=lock) -> когда следующий тик
    private val nextDue = LongArray(2)

    override fun onCreate() {
        super.onCreate()
        repo = WallpaperRepository.get(this)
        store = SettingsStore(this)
        activeService = this
    }

    override fun onDestroy() {
        activeService = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onCreateEngine(): Engine = MyEngine()

    inner class MyEngine : Engine() {
        private var visible = false
        private var surfaceW = 0
        private var surfaceH = 0
        private var current: Bitmap? = null
        private var anim: AnimatedImageDrawable? = null
        private var kind = MediaKind.NONE

        // анимация сама планирует кадры через Drawable.Callback → invalidateDrawable → redraw
        private val animCallback = object : Drawable.Callback {
            override fun invalidateDrawable(who: Drawable) {
                if (visible && kind == MediaKind.ANIM) redraw()
            }
            override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
                handler.postAtTime(what, `when`)
            }
            override fun unscheduleDrawable(who: Drawable, what: Runnable) {
                handler.removeCallbacks(what)
            }
        }

        private val tick = object : Runnable {
            override fun run() {
                rotateDue()
                schedule()
            }
        }

        override fun onCreate(surfaceHolder: android.view.SurfaceHolder) {
            super.onCreate(surfaceHolder)
            activeEngine = this
            repo.onQueueChanged = { t -> onQueueChanged(t) }
            ensureCurrent()
        }

        /** После пересборки очереди: текущая обои могла быть удалена извне. */
        private fun onQueueChanged(tab: Int) {
            val eff = if (tab == 1 && store.lockSameAsHome) 0 else tab
            val last = store.lastImage(eff) ?: return
            if (!File(last).exists()) rotateTab(eff)
        }

        override fun onDestroy() {
            activeEngine = null
            releaseMedia()
            current?.recycle(); current = null
            super.onDestroy()
        }

        override fun onSurfaceChanged(h: android.view.SurfaceHolder, f: Int, w: Int, ht: Int) {
            super.onSurfaceChanged(h, f, w, ht)
            surfaceW = w; surfaceH = ht
            ensureCurrent() // самовосстановление после пересоздания surface
            redraw()
        }

        override fun onSurfaceDestroyed(holder: android.view.SurfaceHolder) {
            super.onSurfaceDestroyed(holder)
        }

        override fun onVisibilityChanged(v: Boolean) {
            super.onVisibilityChanged(v)
            visible = v
            if (v) {
                if (kind == MediaKind.ANIM) anim?.start()
                ensureCurrent()
                schedule()
            } else {
                anim?.stop()
            }
        }

        override fun onComputeColors(): WallpaperColors {
            val c = repo.paletteColors()
            return WallpaperColors(
                Color.valueOf(c[0]), Color.valueOf(c[1]), Color.valueOf(c[2]),
            )
        }

        // ---------- отрисовка ----------

        fun redraw() {
            val holder = surfaceHolder
            if (surfaceW <= 0 || surfaceH <= 0) return
            val canvas: Canvas = holder.lockCanvas() ?: return
            try {
                val night = (resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                val s = store.tabSettings(0)
                when (kind) {
                    MediaKind.ANIM -> anim?.let {
                        Renderer.drawAnim(canvas, it, surfaceW, surfaceH, s.fillMode, night)
                    } ?: canvas.drawColor(0xFF121212.toInt())
                    MediaKind.IMAGE -> {
                        val c = current
                        if (c != null) Renderer.draw(canvas, c, surfaceW, surfaceH, s.fillMode, night)
                        else canvas.drawColor(0xFF121212.toInt())
                    }
                    else -> canvas.drawColor(0xFF121212.toInt())
                }
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        }

        // ---------- медиа-источники ----------

        /** Освобождает анимацию/битмап текущего контента. */
        private fun releaseMedia() {
            anim?.let { it.callback = null; it.stop() }; anim = null
            current?.recycle(); current = null
            kind = MediaKind.NONE
        }

        private fun setImage(bmp: Bitmap) {
            releaseMedia()
            current = bmp
            kind = MediaKind.IMAGE
            redraw()
        }

        private fun setAnim(d: AnimatedImageDrawable) {
            releaseMedia()
            d.callback = animCallback // без callback drawable не планирует кадры — gif бы замер
            anim = d
            kind = MediaKind.ANIM
            d.start()
            redraw()
        }

        /** Статичный кадр пути → FLAG_LOCK (для видео — кадр из файла). */
        private fun applyLock(path: String) {
            io.launch {
                val wm = WallpaperManager.getInstance(this@ColorWallpaperService)
                val w = wm.desiredMinimumWidth.coerceAtLeast(1080)
                val h = wm.desiredMinimumHeight.coerceAtLeast(1920)
                val bmp = withContext(Dispatchers.Default) { stillFor(path, w, h) }
                    ?: return@launch
                withContext(Dispatchers.Main) {
                    try {
                        WallpaperManager.getInstance(this@ColorWallpaperService)
                            .setBitmap(bmp, null, true, WallpaperManager.FLAG_LOCK)
                    } catch (_: Exception) { }
                }
            }
        }

        /** Загрузка контента по пути: анимация (gif/webp) / статика.
         *  Видео в обои не берём — пропускаем к следующему в очереди. */
        private fun loadPath(path: String) {
            if (isVideoPath(path)) { rotateTab(0); return }
            when {
                isAnimatedPath(path) -> io.launch {
                    val d = withContext(Dispatchers.Default) {
                        decodeAnimated(
                            path,
                            surfaceW.coerceAtLeast(360),
                            surfaceH.coerceAtLeast(640),
                        )
                    }
                    withContext(Dispatchers.Main) {
                        when (d) {
                            is AnimatedImageDrawable -> setAnim(d)
                            is BitmapDrawable -> d.bitmap?.let { setImage(it) }
                            else -> rotateTab(0) // не декодировалось — следующий
                        }
                    }
                }
                else -> io.launch {
                    val bmp = withContext(Dispatchers.Default) {
                        stillFor(path, surfaceW.coerceAtLeast(1), surfaceH.coerceAtLeast(1))
                    }
                    withContext(Dispatchers.Main) {
                        if (bmp != null) setImage(bmp) else rotateTab(0)
                    }
                }
            }
        }

        private fun ensureCurrent() {
            if (kind != MediaKind.NONE) {
                // после пересоздания surface анимацию надо перезапустить
                if (kind == MediaKind.ANIM && visible) anim?.start()
                redraw()
                return
            }
            val last = repo.lastImage(0)
            if (last != null) loadPath(last) else rotateTab(0)
        }

        // ---------- ротация ----------

        private fun schedule() {
            handler.removeCallbacks(tick)
            val now = System.currentTimeMillis()
            var minDelay = Long.MAX_VALUE
            for (t in 0..1) {
                val s = store.tabSettings(t)
                if (!s.rotationEnabled) continue
                val due = nextDue[t].takeIf { it > 0 } ?: (now + s.intervalSec * 1000L)
                minDelay = minOf(minDelay, (due - now).coerceAtLeast(0))
            }
            if (minDelay == Long.MAX_VALUE) return
            handler.postDelayed(tick, minDelay.coerceAtMost(Int.MAX_VALUE.toLong()))
        }

        private fun rotateDue() {
            val now = System.currentTimeMillis()
            for (t in 0..1) {
                if (t == 1 && store.lockSameAsHome) continue // lock следует за home
                val s = store.tabSettings(t)
                if (!s.rotationEnabled) continue
                if (nextDue[t] <= 0) nextDue[t] = now + s.intervalSec * 1000L
                if (now >= nextDue[t]) {
                    nextDue[t] = now + s.intervalSec * 1000L
                    rotateTab(t)
                }
            }
        }

        fun rotateTab(tab: Int) { // вызывается и из companion (rotateNow)
            io.launch {
                val path = repo.nextImage(tab) ?: return@launch
                if (tab == 1) {
                    // lock — только статичный кадр (setBitmap не умеет видео)
                    val wm = WallpaperManager.getInstance(this@ColorWallpaperService)
                    val w = wm.desiredMinimumWidth.coerceAtLeast(1080)
                    val h = wm.desiredMinimumHeight.coerceAtLeast(1920)
                    val bmp = withContext(Dispatchers.Default) { stillFor(path, w, h) }
                        ?: return@launch
                    withContext(Dispatchers.Main) {
                        try {
                            WallpaperManager.getInstance(this@ColorWallpaperService)
                                .setBitmap(bmp, null, true, WallpaperManager.FLAG_LOCK)
                        } catch (_: Exception) { }
                    }
                    return@launch
                }
                // tab == 0: домашний экран — живой контент
                withContext(Dispatchers.Main) {
                    loadPath(path)
                    if (store.lockSameAsHome) applyLock(path)
                    // виджет-сердечко показывает обои главного экрана — обновить
                    com.colorcontrol.widget.HeartWidgetProvider.refresh(this@ColorWallpaperService)
                }
            }
        }

        /** Вызывается из UI после смены настроек/папок/палитры. */
        fun onConfigChanged() {
            repo.reload(0); repo.reload(1)
            notifyColorsChanged()
            ensureCurrent()
            schedule()
        }
    }

    companion object {
        @Volatile private var activeService: ColorWallpaperService? = null
        @Volatile private var activeEngine: MyEngine? = null

        fun notifyColorsChanged() {
            activeEngine?.notifyColorsChanged()
        }

        fun onConfigChanged() {
            activeEngine?.onConfigChanged()
        }

        /** Немедленная смена обоев вкладки (напр. текущая папка отключена). */
        fun rotateNow(tab: Int) {
            activeEngine?.rotateTab(tab)
        }

        fun isWallpaperActive() = activeService != null
    }
}
