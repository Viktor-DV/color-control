package com.colorcontrol.wallpaper

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.service.wallpaper.WallpaperService
import com.colorcontrol.data.SettingsStore
import com.colorcontrol.data.WallpaperRepository
import com.colorcontrol.util.decodeWallpaper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

        private val tick = object : Runnable {
            override fun run() {
                rotateDue()
                schedule()
            }
        }

        override fun onCreate(surfaceHolder: android.view.SurfaceHolder) {
            super.onCreate(surfaceHolder)
            activeEngine = this
            ensureCurrent()
        }

        override fun onDestroy() {
            activeEngine = null
            current?.recycle(); current = null
            super.onDestroy()
        }

        override fun onSurfaceChanged(h: android.view.SurfaceHolder, f: Int, w: Int, ht: Int) {
            super.onSurfaceChanged(h, f, w, ht)
            surfaceW = w; surfaceH = ht
            redraw()
        }

        override fun onVisibilityChanged(v: Boolean) {
            super.onVisibilityChanged(v)
            visible = v
            if (v) {
                ensureCurrent()
                schedule()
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
                val c = current
                if (c != null) {
                    val s = store.tabSettings(0)
                    val night = (resources.configuration.uiMode and
                        android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                        android.content.res.Configuration.UI_MODE_NIGHT_YES
                    Renderer.draw(canvas, c, surfaceW, surfaceH, s.fillMode, night)
                } else {
                    // нет битмапа — всё равно красим кадр, чтобы система
                    // не показывала свою заглушку-переходник
                    canvas.drawColor(0xFF121212.toInt())
                }
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
        }

        private fun ensureCurrent() {
            if (current != null) { redraw(); return }
            val last = repo.lastImage(0)
            if (last != null) {
                io.launch {
                    val bmp = withContext(Dispatchers.Default) {
                        decodeWallpaper(last, surfaceW.coerceAtLeast(1), surfaceH.coerceAtLeast(1))
                    }
                    if (bmp != null) {
                        current?.recycle()
                        current = bmp
                        redraw()
                    } else rotateTab(0)
                }
            } else rotateTab(0)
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
                val s = store.tabSettings(tab)
                val bmp = withContext(Dispatchers.Default) {
                    val w = if (tab == 0) surfaceW.coerceAtLeast(1080)
                            else WallpaperManager.getInstance(this@ColorWallpaperService)
                                .desiredMinimumWidth.coerceAtLeast(1080)
                    val h = if (tab == 0) surfaceH.coerceAtLeast(1920)
                            else WallpaperManager.getInstance(this@ColorWallpaperService)
                                .desiredMinimumHeight.coerceAtLeast(1920)
                    decodeWallpaper(path, w, h)
                } ?: return@launch
                withContext(Dispatchers.Main) {
                    if (tab == 0) {
                        current?.recycle()
                        current = bmp
                        redraw()
                        // синхронный lock: то же изображение на экран блокировки
                        if (store.lockSameAsHome) {
                            try {
                                WallpaperManager.getInstance(this@ColorWallpaperService)
                                    .setBitmap(bmp, null, true, WallpaperManager.FLAG_LOCK)
                            } catch (_: Exception) { }
                        }
                    } else {
                        try {
                            WallpaperManager.getInstance(this@ColorWallpaperService)
                                .setBitmap(bmp, null, true, WallpaperManager.FLAG_LOCK)
                        } catch (_: Exception) { }
                        bmp.recycle()
                    }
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
