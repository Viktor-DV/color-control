package com.colorcontrol.data

import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * Следит за изменениями внутри включённых папок через inotify (FileObserver).
 *
 * FileObserver не рекурсивен, но наш пикер добавляет КАЖДУЮ подпапку
 * отдельной записью — поэтому вешаем наблюдатель на каждую запись,
 * и всё дерево покрывается без рекурсивного обхода.
 *
 * События дебаунсятся (~800мс): пачка изменений (копирование, распаковка)
 * даёт один колбэк. Все вызовы [sync]/[stop] должны быть с главного потока.
 */
class FolderWatcher(private val onChange: (dirPath: String) -> Unit) {

    private val handler = Handler(Looper.getMainLooper())
    private val observers = mutableMapOf<String, FileObserver>()
    private val pending = LinkedHashSet<String>()

    private val flushRunnable = Runnable {
        val dirs = pending.toList()
        pending.clear()
        dirs.forEach(onChange)
    }

    /** Приводит набор наблюдаемых папок к [paths] (добавляет/снимает лишние). */
    fun sync(paths: Set<String>) {
        val want = paths.filter { File(it).isDirectory }.toSet()
        // снять наблюдателей с папок, которых больше нет в списке
        observers.keys.filter { it !in want }.forEach { stopOne(it) }
        // добавить новые
        want.filter { it !in observers }.forEach { startOne(it) }
    }

    fun stop() {
        observers.keys.toList().forEach(::stopOne)
        handler.removeCallbacks(flushRunnable)
        pending.clear()
    }

    private fun startOne(path: String) {
        // создаётся на главном потоке (sync вызывается через main.post) —
        // события FileObserver придут на его Looper
        val obs = object : FileObserver(File(path), MASK) {
            override fun onEvent(event: Int, p: String?) {
                pending += path
                handler.removeCallbacks(flushRunnable)
                handler.postDelayed(flushRunnable, DEBOUNCE_MS)
            }
        }
        obs.startWatching()
        observers[path] = obs
    }

    private fun stopOne(path: String) {
        observers.remove(path)?.stopWatching()
    }

    private companion object {
        // CLOSE_WRITE — файл дописан; MOVED_* — переименования/перемещения
        val MASK = FileObserver.CREATE or FileObserver.DELETE or
            FileObserver.MOVED_FROM or FileObserver.MOVED_TO or
            FileObserver.CLOSE_WRITE or FileObserver.DELETE_SELF or FileObserver.MOVE_SELF
        const val DEBOUNCE_MS = 800L
    }
}
