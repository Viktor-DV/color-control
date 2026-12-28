package com.colorcontrol.ui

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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.colorcontrol.R
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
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

    // одиночное изображение: копируем в приватную папку, дальше обычный путь
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    try {
                        val dir = File(context.filesDir, "wallpapers").apply { mkdirs() }
                        val safe = (uri.lastPathSegment ?: "img")
                            .replace(Regex("[^A-Za-z0-9._-]"), "_")
                        val out = File(dir, "img_${System.currentTimeMillis()}_$safe")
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
            val imgs = withContext(Dispatchers.IO) { FolderIndex.directImages(File(path)) }
            previews = previews + (path to (imgs.size to imgs.take(4).map { it.absolutePath }))
        }
    }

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
                OutlinedButton(
                    onClick = { showPicker = true },
                    modifier = Modifier.weight(1f),
                ) { Text("📁+", color = TextColor, style = MaterialTheme.typography.titleMedium) }
                OutlinedButton(
                    onClick = { pickImage.launch("image/*") },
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
                                onDelete = {
                                    File(f.path).delete()
                                    files = files.filter { it.path != f.path }
                                    persistFiles()
                                },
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
) {
    val isExpanded = node.path in expanded
    val preview = previews[node.path]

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
                    color = TextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    node.path,
                    color = TextDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            IconButton(onClick = { onDelete(node.path) }) { Text("✕", color = TextDim) }
        }

        if (isExpanded) {
            preview?.let { (count, imgs) ->
                if (count > 0) {
                    val shown = imgs.take(3)
                    Row(
                        Modifier.padding(start = ((depth + 1) * 16 + 40).dp, end = 8.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        shown.forEach { p ->
                            AsyncImage(
                                model = File(p),
                                contentDescription = null,
                                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(6.dp))
                                    .background(PreviewBg),
                                contentScale = ContentScale.Crop,
                            )
                        }
                        val extra = count - shown.size
                        if (extra > 0) {
                            Box(
                                Modifier.size(56.dp).clip(RoundedCornerShape(6.dp))
                                    .background(PreviewBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("+$extra", color = TextDim,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            node.children.forEach { child ->
                FolderNodeRow(depth + 1, child, expanded, previews, onToggleExpand,
                    onNeedPreview, onCheck, onDelete)
            }
        }
    }
}

/** Галочка с тремя состояниями: 0 — пусто, 1 — галка, 2 — минус (частично). */
@Composable
private fun TriCheck(state: Int, onClick: () -> Unit) {
    val active = state != 0
    Box(
        Modifier.size(20.dp)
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
        AsyncImage(
            model = File(entry.path),
            contentDescription = null,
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
