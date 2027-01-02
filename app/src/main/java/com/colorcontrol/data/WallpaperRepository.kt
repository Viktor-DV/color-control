package com.colorcontrol.data

import android.content.Context
import android.os.Handler
import android.os.Looper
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
    private val main = Handler(Looper.getMainLooper())

    // inotify-наблюдатели за включёнными папками: внешние изменения
    // (удалил файл/папку, докинул фото) → пересборка очереди
    private val watcher = FolderWatcher { dir -> onFsChange(dir) }

    /** Вызывается на main после каждой пересборки очереди вкладки. */
    @Volatile var onQueueChanged: ((tab: Int) -> Unit)? = null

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
            else Group(dir.path, FolderIndex.directWallpapers(dir).map { it.absolutePath })
        }.filter { it.images.isNotEmpty() }
        // «Избранное» — виртуальная папка: включённые лайки идут в очередь как группа
        val favGroup = if (store.favoritesEnabled(tab)) {
            val favFiles = store.favorites()
                .map { File(it) }
                .filter { it.isFile && FolderIndex.isWallpaper(it) }
                .map { it.absolutePath }
            if (favFiles.isNotEmpty()) listOf(Group(FAV_GROUP, favFiles)) else emptyList()
        } else emptyList()
        // отдельные изображения — каждая как группа из одного файла, в конец очереди
        val fileGroups = store.files(tab).filter { it.enabled }
            .filter { FolderIndex.isWallpaper(File(it.path)) }
            .map { Group(it.path, listOf(it.path)) }
        sources[tab] = TabSource(
            groups + favGroup + fileGroups, store.tabSettings(tab).order,
            favoritesProvider = { store.favorites() },
        )
        sourceVersion[tab] = (sourceVersion[tab] ?: 0) + 1

        // синхронизировать наблюдателей со свежим списком папок
        val watch = (store.folders(0) + store.folders(1))
            .filter { it.enabled }.map { it.path }.toSet()
        main.post {
            watcher.sync(watch)
            onQueueChanged?.invoke(tab)
        }
    }

    /** Изменение внутри наблюдаемой папки → пересобрать затронутые вкладки. */
    private fun onFsChange(dir: String) {
        val tabs = (0..1).filter { t ->
            store.folders(t).any { it.enabled && it.path == dir }
        }
        // папка могла быть удалена — её запись ещё в store, пересобираем все
        val targets = tabs.ifEmpty { listOf(0, 1) }
        targets.forEach { t -> scope.launch { rebuild(t) } }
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
            store.files(t).any { it.enabled && it.path == path } ||
            (store.favoritesEnabled(t) && path in store.favorites())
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

private const val FAV_GROUP = "__favorites__"

private class Group(val folderPath: String, val images: List<String>)

private class TabSource(
    private val groups: List<Group>,
    private val order: RotationOrder,
    private val favoritesProvider: () -> Set<String>,
) {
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
                // лайкнутые обои выпадают чаще: вес FAV_WEIGHT против 1
                val favs = favoritesProvider()
                var p = weightedPick(all, favs)
                var tries = 0
                while (p == lastRandom && all.size > 1 && tries < 10) {
                    p = weightedPick(all, favs); tries++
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

    private fun weightedPick(all: List<String>, favs: Set<String>): String {
        if (favs.isEmpty()) return all[Random.nextInt(all.size)]
        var total = 0
        val weights = IntArray(all.size) { i ->
            (if (all[i] in favs) FAV_WEIGHT else 1).also { total += it }
        }
        var r = Random.nextInt(total)
        for (i in all.indices) {
            r -= weights[i]
            if (r < 0) return all[i]
        }
        return all.last()
    }

    private companion object { const val FAV_WEIGHT = 4 }
}
