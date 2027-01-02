package com.colorcontrol.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.colorcontrol.R
import androidx.compose.ui.unit.dp
import com.colorcontrol.data.*
import com.colorcontrol.wallpaper.ColorWallpaperService
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SurfaceColor = Color(0xFF1E1E1E)
private val TextColor = Color(0xFFE0E0E0)
private val TextDim = Color(0xFF9E9E9E)
private val PreviewBg = Color(0xFF2A2A2A)

@Composable
fun FolderTabScreen(
    tab: Int,
    store: SettingsStore,
    repo: WallpaperRepository,
    onChanged: () -> Unit,
    onPreview: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // при синхронизации lock-вкладка показывает и редактирует папки главного экрана
    val effTab = if (tab == 1 && store.lockSameAsHome) 0 else tab
    var entries by remember(tab, effTab) { mutableStateOf<List<FolderEntry>>(store.folders(effTab)) }
    var files by remember(tab, effTab) { mutableStateOf<List<FolderEntry>>(store.files(effTab)) }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var showPicker by remember { mutableStateOf(false) }
    var previews by remember { mutableStateOf(mapOf<String, Pair<Int, List<String>>>()) }
    var galleryPath by remember { mutableStateOf<String?>(null) }
    var showFavGallery by remember { mutableStateOf(false) }
    var showFavHelp by remember { mutableStateOf(false) }
    var favExpanded by remember { mutableStateOf(false) }
    // «Избранное» — виртуальная папка: галочка включает лайки в ротацию вкладки
    var favEnabled by remember(effTab) { mutableStateOf(store.favoritesEnabled(effTab)) }
    var favSort by remember {
        mutableStateOf(
            FavSort.entries.firstOrNull { it.name == store.favSort } ?: FavSort.ADDED
        )
    }
    var favs by remember { mutableStateOf(store.favorites()) }
    var deadDirs by remember { mutableStateOf(setOf<String>()) }
    var confirmFileDelete by remember { mutableStateOf<FolderEntry?>(null) }

    // папки, удалённые извне — помечаем в дереве
    LaunchedEffect(entries) {
        deadDirs = withContext(Dispatchers.IO) {
            entries.filter { !File(it.path).isDirectory }.map { it.path }.toSet()
        }
    }

    // лайки могли измениться виджетом/системой — обновляем при возврате в приложение
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                favs = store.favorites()
                repo.reload(0); repo.reload(1) // внешние изменения файлов
                // чистим мёртвые пути из избранного
                scope.launch {
                    val dead = withContext(Dispatchers.IO) {
                        favs.filter { !File(it).exists() }
                    }
                    if (dead.isNotEmpty()) {
                        store.removeFavorites(dead)
                        favs = store.favorites()
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    fun onToggleFavorite(path: String) {
        store.toggleFavorite(path)
        favs = store.favorites()
        com.colorcontrol.widget.HeartWidgetProvider.refresh(context)
    }

    // если отключили источник текущей заставки — сразу меняем её
    fun rotateIfCurrentDisabled() {
        val cur = store.lastImage(effTab) ?: return
        if (!repo.isEnabled(effTab, cur)) {
            ColorWallpaperService.rotateNow(effTab)
        }
    }

    fun persist() {
        store.saveFolders(effTab, entries)
        repo.reload(effTab)
        onChanged()
        rotateIfCurrentDisabled()
    }

    fun persistFiles() {
        store.saveFiles(effTab, files)
        repo.reload(effTab)
        onChanged()
        rotateIfCurrentDisabled()
    }

    // одиночное медиа: копируем в приватную папку, дальше обычный путь.
    // OpenDocument принимает НЕСКОЛЬКО mime — фото, видео, гифки.
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    try {
                        val dir = File(context.filesDir, "wallpapers").apply { mkdirs() }
                        // расширение из mime — у content uri его обычно нет,
                        // а без расширения FolderIndex файл не признает медиа
                        val mime = context.contentResolver.getType(uri)
                        val ext = android.webkit.MimeTypeMap.getSingleton()
                            .getExtensionFromMimeType(mime) ?: "jpg"
                        val out = File(dir, "img_${System.currentTimeMillis()}.$ext")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            out.outputStream().use { input.copyTo(it) }
                        } ?: return@withContext null
                        out.absolutePath
                    } catch (e: Exception) { null }
                }
                if (saved != null && files.none { it.path == saved }) {
                    files = files + FolderEntry(saved, true)
                    persistFiles()
                }
            }
        }
    }

    fun loadPreview(path: String) {
        scope.launch {
            val imgs = withContext(Dispatchers.IO) { FolderIndex.directMedia(File(path)) }
            previews = previews + (path to (imgs.size to imgs.take(4).map { it.absolutePath }))
        }
    }

    // превью избранного — не папка, а список лайкнутых путей
    fun loadFavPreview() {
        previews = previews + (FAV_KEY to (favs.size to favs.take(4).toList()))
    }
    LaunchedEffect(favs) { loadFavPreview() }

    fun toggleFolder(path: String, enable: Boolean) {
        entries = entries.map {
            if (it.path == path || it.path.startsWith(path + File.separator))
                it.copy(enabled = enable) else it
        }
        persist()
    }

    fun deleteFolder(path: String) {
        entries = entries.filter {
            !(it.path == path || it.path.startsWith(path + File.separator))
        }
        persist()
    }

    val tree = remember(entries) { FolderIndex.buildTree(entries) }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (tab == 1 && store.lockSameAsHome) {
                Text(
                    stringResource(R.string.synced_with_home),
                    color = TextDim, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = onSettings,
                    modifier = Modifier.weight(0.8f),
                ) { Text("⚙", color = TextColor, style = MaterialTheme.typography.titleMedium) }
                TextButton(
                    onClick = { showPicker = true },
                    modifier = Modifier.weight(1f),
                ) { Text("📁+", color = TextColor, style = MaterialTheme.typography.titleMedium) }
                TextButton(
                    onClick = { pickImage.launch(arrayOf("image/*", "video/*")) },
                    modifier = Modifier.weight(1f),
                ) { Text("🖼+", color = TextColor, style = MaterialTheme.typography.titleMedium) }
                OutlinedButton(
                    onClick = onPreview,
                    modifier = Modifier.weight(1.6f),
                ) {
                    Text(stringResource(R.string.btn_preview), color = TextColor,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1, softWrap = false)
                }
            }

            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
                // «Избранное» — всегда первая строка, не папка и не удаляется
                item {
                    FavoritesRow(
                        count = favs.size,
                        enabled = favEnabled,
                        onCheck = { v ->
                            favEnabled = v
                            store.saveFavoritesEnabled(effTab, v)
                            repo.reload(effTab)
                            onChanged()
                            rotateIfCurrentDisabled()
                        },
                        preview = previews[FAV_KEY],
                        expanded = favExpanded,
                        onToggleExpand = { favExpanded = !favExpanded },
                        onNeedPreview = { if (previews[FAV_KEY] == null) loadFavPreview() },
                        onOpenGallery = { showFavGallery = true },
                        onHelp = { showFavHelp = true },
                    )
                }
                if (files.isNotEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.images_section),
                            color = TextDim, style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
                        )
                    }
                    files.forEach { f ->
                        item {
                            FileRow(
                                entry = f,
                                onCheck = { e ->
                                    files = files.map {
                                        if (it.path == f.path) it.copy(enabled = e) else it
                                    }
                                    persistFiles()
                                },
                                onDelete = { confirmFileDelete = f },
                            )
                        }
                    }
                }
                tree.forEach { node ->
                    item {
                        FolderNodeRow(
                            depth = 0,
                            node = node,
                            expanded = expanded,
                            previews = previews,
                            onToggleExpand = { p ->
                                expanded = if (p in expanded) expanded - p else expanded + p
                            },
                            onNeedPreview = ::loadPreview,
                            onCheck = { p, e -> toggleFolder(p, e) },
                            onDelete = { p -> deleteFolder(p) },
                            onOpenGallery = { p -> galleryPath = p },
                            deadDirs = deadDirs,
                        )
                    }
                }
            }
        }

    if (showPicker) {
        DirectoryPickerScreen(
            onAdd = { dirs ->
                val newEntries = mutableListOf<FolderEntry>()
                dirs.forEach { d ->
                    FolderIndex.allFolders(d).forEach { f ->
                        val p = f.absolutePath
                        if (entries.none { it.path == p }) newEntries += FolderEntry(p, true)
                    }
                }
                entries = entries + newEntries
                persist()
                showPicker = false
            },
            onDismiss = { showPicker = false },
        )
    }

    galleryPath?.let { path ->
        ImageGalleryDialog(
            title = File(path).name.ifEmpty { path },
            loadImages = {
                FolderIndex.directMedia(File(path)).sortedBy { it.name.lowercase() }
            },
            favorites = favs,
            onToggleFavorite = ::onToggleFavorite,
            deleteMode = GalleryDeleteMode.DELETE,
            onChanged = { deleted ->
                // удалённые файлы могли быть и одиночными изображениями
                val hit = files.filter { it.path in deleted }
                if (hit.isNotEmpty()) {
                    files = files.filter { it.path !in deleted }
                    store.saveFiles(effTab, files)
                }
                previews = previews - path
                repo.reload(effTab)
                onChanged()
                rotateIfCurrentDisabled()
            },
            onDismiss = { galleryPath = null },
        )
    }

    // удаление одиночного изображения — с подтверждением, как везде
    confirmFileDelete?.let { f ->
        AlertDialog(
            onDismissRequest = { confirmFileDelete = null },
            title = { Text(stringResource(R.string.file_delete_title), color = TextColor) },
            text = {
                Text(
                    stringResource(R.string.gallery_delete_text, 1),
                    color = TextDim,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmFileDelete = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { File(f.path).delete() }
                        if (ok) {
                            files = files.filter { it.path != f.path }
                            persistFiles() // внутри уже rotateIfCurrentDisabled
                        }
                    }
                }) { Text(stringResource(R.string.btn_delete), color = Color(0xFFE53935)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmFileDelete = null }) {
                    Text(stringResource(R.string.cancel), color = TextColor)
                }
            },
        )
    }

    if (showFavGallery) {
        ImageGalleryDialog(
            title = stringResource(R.string.favorites),
            loadImages = {
                favs.map { File(it) }.filter { it.exists() }
            },
            favorites = favs,
            onToggleFavorite = ::onToggleFavorite,
            deleteMode = GalleryDeleteMode.UNLIKE,
            favoritesSort = favSort,
            onFavoritesSort = { s ->
                favSort = s
                store.favSort = s.name
            },
            onChanged = { removed ->
                store.removeFavorites(removed)
                favs = store.favorites()
                previews = previews - FAV_KEY
                loadFavPreview()
            },
            onDismiss = { showFavGallery = false },
        )
    }

    if (showFavHelp) {
        AlertDialog(
            onDismissRequest = { showFavHelp = false },
            title = { Text(stringResource(R.string.favorites), color = TextColor) },
            text = {
                Column {
                    Text(stringResource(R.string.favorites_help), color = TextDim)
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = {
                        // системный диалог «добавить виджет» — без нашего UI
                        // requestPinAppWidget — системный диалог «добавить на рабочий стол»
                        val mgr = AppWidgetManager.getInstance(context)
                        val provider = ComponentName(
                            context, com.colorcontrol.widget.HeartWidgetProvider::class.java
                        )
                        if (!mgr.isRequestPinAppWidgetSupported ||
                            !mgr.requestPinAppWidget(provider, null, null)
                        ) {
                            android.widget.Toast.makeText(
                                context, R.string.widget_add_unsupported,
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }) { Text(stringResource(R.string.add_widget), color = TextColor) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFavHelp = false }) {
                    Text(stringResource(R.string.close), color = TextColor)
                }
            },
        )
    }
    }
}

private const val FAV_KEY = "__favorites__"

/** Строка «Избранное»: виртуальная папка — галочка = участие в ротации, «?» вместо «✕». */
@Composable
private fun FavoritesRow(
    count: Int,
    enabled: Boolean,
    onCheck: (Boolean) -> Unit,
    preview: Pair<Int, List<String>>?,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onNeedPreview: () -> Unit,
    onOpenGallery: () -> Unit,
    onHelp: () -> Unit,
) {
    LaunchedEffect(Unit) { onNeedPreview() }

    Column {
        Row(
            Modifier.fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // галочка = «участвует в ротации», сердечко — маркер лайков
            TriCheck(
                state = if (enabled) 1 else 0,
                onClick = { onCheck(!enabled) },
            )
            Icon(
                painter = painterResource(R.drawable.ic_heart_filled),
                contentDescription = null,
                tint = if (enabled) Color.White else TextDim,
                modifier = Modifier.padding(start = 6.dp).size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(
                Modifier.weight(1f)
                    .clickable { onToggleExpand() }
                    .padding(vertical = 8.dp)
            ) {
                Text(
                    stringResource(R.string.favorites),
                    color = TextColor, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.favorites_subtitle),
                    color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            IconButton(onClick = onHelp) { Text("?", color = TextDim) }
        }

        // превью лайкнутых — как у папок, под спойлером; тап → галерея избранного
        if (expanded) {
            val (c, imgs) = preview ?: (0 to emptyList())
            Row(
                Modifier.padding(start = 52.dp, end = 8.dp, bottom = 8.dp)
                    .clickable { onOpenGallery() },
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                imgs.take(3).forEach { p ->
                    MediaThumb(
                        File(p),
                        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(6.dp))
                            .background(PreviewBg),
                        contentScale = ContentScale.Crop,
                    )
                }
                Box(
                    Modifier.size(56.dp).clip(RoundedCornerShape(6.dp))
                        .background(PreviewBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("$c", color = TextDim, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun FolderNodeRow(
    depth: Int,
    node: TreeNode,
    expanded: Set<String>,
    previews: Map<String, Pair<Int, List<String>>>,
    onToggleExpand: (String) -> Unit,
    onNeedPreview: (String) -> Unit,
    onCheck: (String, Boolean) -> Unit,
    onDelete: (String) -> Unit,
    onOpenGallery: (String) -> Unit,
    deadDirs: Set<String> = emptySet(),
) {
    val isExpanded = node.path in expanded
    val preview = previews[node.path]
    val dead = node.path in deadDirs

    // tri-state: полностью / частично / ничего не выбрано в поддереве
    fun subtreeCounts(n: TreeNode): Pair<Int, Int> {
        var en = if (n.enabled) 1 else 0
        var tot = 1
        n.children.forEach { val (e, t) = subtreeCounts(it); en += e; tot += t }
        return en to tot
    }
    val (en, tot) = subtreeCounts(node)
    val checkState = when {
        en == 0 -> 0 // unchecked
        en == tot -> 1 // checked
        else -> 2 // indeterminate
    }

    // подгрузить превью при первом раскрытии
    LaunchedEffect(isExpanded) {
        if (isExpanded && preview == null) onNeedPreview(node.path)
    }

    Column {
        Row(
            Modifier.fillMaxWidth()
                .padding(start = (depth * 16).dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TriCheck(
                state = checkState,
                onClick = { onCheck(node.path, checkState != 1) },
            )
            Spacer(Modifier.width(8.dp))
            Column(
                Modifier.weight(1f)
                    .clickable { onToggleExpand(node.path) }
                    .padding(vertical = 8.dp)
            ) {
                Text(
                    node.name,
                    color = if (dead) TextDim else TextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    if (dead) stringResource(R.string.folder_missing) else node.path,
                    color = TextDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            IconButton(onClick = { onDelete(node.path) }) { Text("✕", color = TextDim) }
        }

        if (isExpanded && !dead) {
            preview?.let { (count, imgs) ->
                if (count > 0) {
                    val shown = imgs.take(3)
                    Row(
                        Modifier.padding(start = ((depth + 1) * 16 + 40).dp, end = 8.dp, bottom = 8.dp)
                            .clickable { onOpenGallery(node.path) },
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        shown.forEach { p ->
                            MediaThumb(
                                File(p),
                                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(6.dp))
                                    .background(PreviewBg),
                                contentScale = ContentScale.Crop,
                            )
                        }
                        // счётчик количества — всегда виден, тап открывает галерею
                        Box(
                            Modifier.size(56.dp).clip(RoundedCornerShape(6.dp))
                                .background(PreviewBg),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("$count", color = TextDim,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            node.children.forEach { child ->
                FolderNodeRow(depth + 1, child, expanded, previews, onToggleExpand,
                    onNeedPreview, onCheck, onDelete, onOpenGallery, deadDirs)
            }
        }
    }
}

/** Галочка с тремя состояниями: 0 — пусто, 1 — галка, 2 — минус (частично). */
@Composable
fun TriCheck(state: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val active = state != 0
    Box(
        modifier
            .size(20.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (active) Color(0xFF8AB4FF) else Color.Transparent)
            .border(2.dp, if (active) Color(0xFF8AB4FF) else TextDim,
                RoundedCornerShape(4.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            when (state) { 1 -> "✓"; 2 -> "–"; else -> "" },
            color = Color.White, style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun FileRow(
    entry: FolderEntry,
    onCheck: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TriCheck(state = if (entry.enabled) 1 else 0, onClick = { onCheck(!entry.enabled) })
        Spacer(Modifier.width(8.dp))
        MediaThumb(
            File(entry.path),
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(6.dp))
                .background(PreviewBg),
            contentScale = ContentScale.Crop,
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                File(entry.path).name,
                color = TextColor, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                entry.path,
                color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        IconButton(onClick = onDelete) { Text("✕", color = TextDim) }
    }
}
