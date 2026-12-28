package com.colorcontrol.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import kotlin.random.Random

/**
 * Собирает очередь изображений для вкладки из включённых папок
 * и отдаёт следующий путь по выбранному порядку.
 *
 * Индекс строится в фоне (IO), кэшируется; перестраивается при
 * смене настроек/списка папок (version bump через [reload]).
 */
class WallpaperRepository(context: Context) {

    private val app = context.applicationContext
    private val store = SettingsStore(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // tab -> построенный источник
    private val sources = mutableMapOf<Int, TabSource>()
    private var sourceVersion = mutableMapOf<Int, Int>()

    init {
        // пересборка при старте; также дергается из UI после изменений
        reload(0); reload(1)
    }

    fun reload(tab: Int) {
        scope.launch { rebuild(tab) }
    }

    @Synchronized
    private fun rebuild(tab: Int) {
        val folders = store.folders(tab).filter { it.enabled }
        val groups = folders.mapNotNull { f ->
            val dir = File(f.path)
            if (!dir.isDirectory) null
            else Group(dir.path, FolderIndex.directImages(dir).map { it.absolutePath })
        }.filter { it.images.isNotEmpty() }
        // отдельные изображения — каждая как группа из одного файла, в конец очереди
        val fileGroups = store.files(tab).filter { it.enabled }
            .map { Group(it.path, listOf(it.path)) }
        sources[tab] = TabSource(groups + fileGroups, store.tabSettings(tab).order)
        sourceVersion[tab] = (sourceVersion[tab] ?: 0) + 1
    }

    /** Следующий путь картинки для вкладки или null, если очередь пуста. */
    @Synchronized
    fun nextImage(tab: Int): String? {
        // lock может делить очередь с home
        val srcTab = if (tab == 1 && store.lockSameAsHome) 0 else tab
        // источника может ещё не быть (rebuild идёт в фоне) — строим синхронно
        val src = sources[srcTab] ?: run { rebuild(srcTab); sources[srcTab] } ?: return null
        val path = src.next()
        if (path != null) store.saveLastImage(tab, path)
        return path
    }

    fun currentSettings(tab: Int) = store.tabSettings(tab)

    /** true, если path ещё покрывается включёнными папками/файлами вкладки. */
    fun isEnabled(tab: Int, path: String): Boolean {
        val t = if (tab == 1 && store.lockSameAsHome) 0 else tab
        val parent = File(path).parent
        return store.folders(t).any { it.enabled && it.path == parent } ||
            store.files(t).any { it.enabled && it.path == path }
    }

    fun lastImage(tab: Int): String? = store.lastImage(tab)

    fun paletteColors(): IntArray = PaletteStore.colorsFor(store)

    fun setPalette(index: Int, custom: IntArray? = null) {
        store.paletteIndex = index
        if (custom != null) store.customColors = custom
    }

    companion object {
        @Volatile private var instance: WallpaperRepository? = null
        fun get(context: Context): WallpaperRepository =
            instance ?: synchronized(this) {
                instance ?: WallpaperRepository(context.applicationContext).also { instance = it }
            }
    }
}

private class Group(val folderPath: String, val images: List<String>)

private class TabSource(private val groups: List<Group>, private val order: RotationOrder) {
    private val all = groups.flatMap { it.images }
    private val seq = all.toMutableList()
    private var seqIndex = 0
    private var lastRandom: String? = null

    // BY_FOLDERS: перемешанная очередь групп
    private val byFolderBag = groups.map { g -> ArrayDeque(g.images.shuffled()) }.toMutableList()
    private var bagCursor = 0

    // ROUND_ROBIN: по одной картинке из каждой группы по кругу
    private val rrIndex = IntArray(groups.size)
    private var rrCursor = 0

    fun next(): String? {
        if (all.isEmpty()) return null
        return when (order) {
            RotationOrder.SEQUENTIAL -> {
                if (seqIndex >= seq.size) seqIndex = 0
                seq[seqIndex++].also { lastRandom = it }
            }
            RotationOrder.RANDOM -> {
                var p = all[Random.nextInt(all.size)]
                var tries = 0
                while (p == lastRandom && all.size > 1 && tries < 10) {
                    p = all[Random.nextInt(all.size)]; tries++
                }
                lastRandom = p; p
            }
            RotationOrder.BY_FOLDERS -> {
                while (bagCursor < byFolderBag.size) {
                    val bag = byFolderBag[bagCursor]
                    if (bag.isNotEmpty()) {
                        lastRandom = bag.removeFirst(); return lastRandom
                    }
                    bagCursor++
                }
                // все мешки кончились — пересобрать
                bagCursor = 0
                byFolderBag.indices.forEach { i ->
                    val g = groups[i]
                    byFolderBag[i] = ArrayDeque(g.images.shuffled())
                }
                byFolderBag.firstOrNull()?.removeFirstOrNull()?.also { lastRandom = it }
            }
            RotationOrder.ROUND_ROBIN_FOLDERS -> {
                var checked = 0
                while (checked < groups.size) {
                    val g = groups[rrCursor % groups.size]
                    if (rrIndex[rrCursor % groups.size] < g.images.size) {
                        val p = g.images[rrIndex[rrCursor % groups.size]]
                        rrIndex[rrCursor % groups.size]++
                        rrCursor++
                        lastRandom = p
                        return p
                    }
                    checked++
                    rrCursor++
                }
                // круг пройден — сброс указателей и заново
                rrIndex.fill(0)
                rrCursor = 0
                groups.first().images.firstOrNull().also { lastRandom = it }
            }
        }
    }
}
