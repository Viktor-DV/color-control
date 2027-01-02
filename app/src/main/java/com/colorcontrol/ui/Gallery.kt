package com.colorcontrol.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity

import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.colorcontrol.R
import com.colorcontrol.data.FavSort
import com.colorcontrol.data.FolderIndex
import com.colorcontrol.util.stillFor
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val GalleryBg = Color(0xFF121212)
private val GallerySurface = Color(0xFF1E1E1E)
private val GalleryText = Color(0xFFE0E0E0)
private val GalleryDim = Color(0xFF9E9E9E)
private val Accent = Color(0xFF8AB4FF)

/** DELETE — файлы удаляются с диска; UNLIKE — просто снятие лайка (избранное). */
enum class GalleryDeleteMode { DELETE, UNLIKE }

/**
 * Полноэкранная галерея медиафайлов.
 * Сетка ленивая (LazyVerticalGrid), превью — Coil для картинок и
 * кадр из MediaMetadataRetriever для видео, поэтому папки в ~20к
 * файлов не кладут приложение.
 *
 * @param loadImages отдаёт список файлов (читается на IO один раз при открытии)
 * @param favorites текущие лайки (пути); сердечко отражает их
 * @param favoritesSort порядок отображения в UNLIKE-режиме (избранное)
 */
@Composable
fun ImageGalleryDialog(
    title: String,
    loadImages: suspend () -> List<File>,
    favorites: Set<String>,
    onToggleFavorite: (String) -> Unit,
    deleteMode: GalleryDeleteMode,
    favoritesSort: FavSort = FavSort.ADDED,
    onFavoritesSort: ((FavSort) -> Unit)? = null,
    onChanged: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()

    var images by remember { mutableStateOf<List<File>?>(null) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var viewing by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<List<String>?>(null) }
    var showSort by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        images = withContext(Dispatchers.IO) { loadImages() }
    }

    // в избранном — сортировка по выбору пользователя; в папках — порядок ФС
    val display = remember(images, favoritesSort, deleteMode) {
        images?.let { if (deleteMode == GalleryDeleteMode.UNLIKE) sortFiles(it, favoritesSort) else it }
    }

    fun toggleLike(path: String) {
        val wasFav = path in favorites
        onToggleFavorite(path)
        // в режиме избранного снятие лайка убирает элемент из списка
        if (deleteMode == GalleryDeleteMode.UNLIKE && wasFav) {
            images = images?.filter { it.absolutePath != path }
            selected = selected - path
        }
    }

    fun removeSelected(paths: List<String>) {
        val set = paths.toSet()
        images = images?.filter { it.absolutePath !in set }
        selected = selected - set
        if (viewing in set) viewing = null
        onChanged(paths)
    }

    // Полоса под системными кнопками. Инсеты внутри Compose Dialog
    // на Android 15/HyperOS приходят нулями (известный баг), поэтому
    // меряем activity-окно напрямую через rootWindowInsets + dimen-fallback.
    val context = LocalContext.current
    val density = LocalDensity.current
    val activity = remember(context) {
        var c: android.content.Context? = context
        while (c is android.content.ContextWrapper && c !is android.app.Activity) {
            c = c.baseContext
        }
        c as? android.app.Activity
    }
    val navBottomPx = remember(activity) {
        activity?.window?.decorView?.rootWindowInsets
            ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())
            ?.bottom ?: 0
    }
    val navRes = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
    val navDimen = if (navRes > 0) {
        with(density) { context.resources.getDimensionPixelSize(navRes).toDp() }
    } else 0.dp
    val navBottom = maxOf(
        with(density) { navBottomPx.toDp() }, navDimen, 40.dp,
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(Modifier.fillMaxSize(), color = GalleryBg) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                // --- Шапка ---
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            title,
                            color = GalleryText, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        images?.let {
                            Text(
                                "${it.size}",
                                color = GalleryDim, style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    // меню сортировки — только в избранном
                    if (deleteMode == GalleryDeleteMode.UNLIKE && onFavoritesSort != null) {
                        Box {
                            IconButton(onClick = { showSort = true }) {
                                Text("⇅", color = GalleryText)
                            }
                            DropdownMenu(
                                expanded = showSort,
                                onDismissRequest = { showSort = false },
                            ) {
                                FavSort.entries.forEach { s ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(favSortLabel(s)),
                                                color = GalleryText,
                                            )
                                        },
                                        onClick = {
                                            showSort = false
                                            onFavoritesSort?.invoke(s)
                                        },
                                    )
                                }
                            }
                        }
                    }
                    IconButton(onClick = onDismiss) { Text("✕", color = GalleryDim) }
                }

                // --- Сетка ---
                val list = display
                when {
                    list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = GalleryText)
                    }
                    list.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.no_images), color = GalleryDim)
                    }
                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(96.dp),
                        // паддинг на модификаторе, НЕ в contentPadding:
                        // contentPadding — это отступ конца контента, при
                        // скролле элементы всё равно проходят под ним
                        // (и залезают под системные кнопки)
                        modifier = Modifier.fillMaxSize().padding(bottom = navBottom),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        contentPadding = PaddingValues(2.dp),
                    ) {
                        items(list.size, key = { list[it].absolutePath }) { index ->
                            val f = list[index]
                            val path = f.absolutePath
                            val isSel = path in selected
                            val liked = path in favorites
                            Box(
                                Modifier.aspectRatio(1f)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(GallerySurface)
                                    .clickable { viewing = path },
                            ) {
                                MediaThumb(
                                    f,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                                // чекбокс выбора — слева сверху
                                TriCheck(
                                    state = if (isSel) 1 else 0,
                                    onClick = {
                                        selected = if (isSel) selected - path else selected + path
                                    },
                                    modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
                                )
                                // сердечко: залитое белое при лайке, серый контур без
                                Icon(
                                    painter = painterResource(
                                        if (liked) R.drawable.ic_heart_filled
                                        else R.drawable.ic_heart_outline
                                    ),
                                    contentDescription = null,
                                    tint = if (liked) Color.White else GalleryDim,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(6.dp)
                                        .size(24.dp)
                                        .clickable { toggleLike(path) },
                                )
                            }
                        }
                    }
                }

                // --- Нижняя панель массовых действий ---
                if (selected.isNotEmpty()) {
                    Surface(color = GallerySurface, modifier = Modifier.padding(bottom = navBottom)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.selected_count, selected.size),
                                color = GalleryText, style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                selected = if (selected.size == list?.size) emptySet()
                                else list?.mapTo(mutableSetOf()) { it.absolutePath } ?: emptySet()
                            }) { Text(stringResource(R.string.btn_select_all), color = GalleryText) }
                            if (deleteMode == GalleryDeleteMode.DELETE) {
                                // массовый лайк: все выбраны → снять у всех, иначе → поставить всем
                                val allFav = selected.all { it in favorites }
                                IconButton(onClick = {
                                    selected.forEach { p ->
                                        if (allFav == (p in favorites)) onToggleFavorite(p)
                                    }
                                }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_heart_filled),
                                        contentDescription = null,
                                        tint = Accent,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                            IconButton(onClick = {
                                val paths = selected.toList()
                                if (deleteMode == GalleryDeleteMode.UNLIKE) {
                                    // отликать = просто убрать из избранного, файл не трогаем
                                    paths.forEach { if (it in favorites) onToggleFavorite(it) }
                                    removeSelected(paths)
                                } else {
                                    pendingDelete = paths
                                }
                            }) {
                                Text("🗑", color = Color(0xFFE53935))
                            }
                            IconButton(onClick = { selected = emptySet() }) {
                                Text("✕", color = GalleryDim)
                            }
                        }
                    }
                }
            }
        }
    }

    // --- Просмотр: видео — ExoPlayer, остальное — картинка ---
    viewing?.let { path ->
        val f = File(path)
        if (FolderIndex.isVideo(f)) {
            VideoViewerDialog(path) { viewing = null }
        } else {
            Dialog(
                onDismissRequest = { viewing = null },
                properties = DialogProperties(
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false,
                ),
            ) {
                Box(
                    Modifier.fillMaxSize().background(Color.Black)
                        .padding(bottom = navBottom)
                        .clickable { viewing = null },
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = f,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                    Text(
                        f.name,
                        color = Color.White, style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.align(Alignment.BottomCenter)
                            .padding(bottom = 16.dp, top = 16.dp),
                    )
                }
            }
        }
    }

    // --- Подтверждение удаления (только DELETE-режим) ---
    if (deleteMode == GalleryDeleteMode.DELETE) {
        pendingDelete?.let { toDelete ->
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                title = { Text(stringResource(R.string.gallery_delete_title), color = GalleryText) },
                text = {
                    Text(
                        stringResource(R.string.gallery_delete_text, toDelete.size),
                        color = GalleryText,
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        scope.launch {
                            val moved = withContext(Dispatchers.IO) {
                                toDelete.filter { File(it).delete() }
                            }
                            if (moved.isNotEmpty()) {
                                val movedSet = moved.toSet()
                                images = images?.filter { it.absolutePath !in movedSet }
                                selected = selected - movedSet
                                onChanged(moved)
                            }
                            pendingDelete = null
                        }
                    }) { Text(stringResource(R.string.btn_delete), color = Color(0xFFE53935)) }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDelete = null }) {
                        Text(stringResource(R.string.cancel), color = GalleryText)
                    }
                },
            )
        }
    }
}

private fun favSortLabel(s: FavSort): Int = when (s) {
    FavSort.ADDED -> R.string.fav_sort_added
    FavSort.NAME -> R.string.fav_sort_name
    FavSort.FOLDER -> R.string.fav_sort_folder
    FavSort.MODIFIED -> R.string.fav_sort_modified
}

private fun sortFiles(list: List<File>, s: FavSort): List<File> = when (s) {
    FavSort.ADDED -> list
    FavSort.NAME -> list.sortedBy { it.name.lowercase() }
    FavSort.FOLDER -> list.sortedWith(
        compareBy({ it.parentFile?.path ?: "" }, { it.name.lowercase() })
    )
    FavSort.MODIFIED -> list.sortedByDescending { it.lastModified() }
}

/**
 * Превью медиафайла: картинки/GIF — Coil, видео — статичный кадр
 * через MediaMetadataRetriever (coil-video капризничает с file://).
 */
@Composable
fun MediaThumb(
    f: File,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    if (FolderIndex.isVideo(f)) {
        val bmp by produceState<Bitmap?>(initialValue = null, f.absolutePath) {
            value = withContext(Dispatchers.IO) {
                stillFor(f.absolutePath, 384, 384)
            }
        }
        val b = bmp
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = null,
                modifier = modifier,
                contentScale = contentScale,
            )
        } else {
            Box(modifier.background(GallerySurface), contentAlignment = Alignment.Center) {
                Text("▶", color = GalleryDim)
            }
        }
    } else {
        AsyncImage(
            model = f,
            contentDescription = null,
            modifier = modifier,
            contentScale = contentScale,
        )
    }
}

/** Полноэкранный просмотр видео через ExoPlayer: тап — пауза/пуск, ✕ — закрыть. */
@Composable
fun VideoViewerDialog(path: String, onDismiss: () -> Unit) {
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                        val p = ExoPlayer.Builder(ctx).build().apply {
                            setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
                            prepare()
                            playWhenReady = true
                        }
                        this.player = p
                        player = p
                    }
                },
                modifier = Modifier.fillMaxSize()
                    .clickable {
                        player?.let { if (it.isPlaying) it.pause() else it.play() }
                    },
                onRelease = {
                    player?.release()
                    player = null
                },
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            ) { Text("✕", color = Color.White) }
            Text(
                File(path).name,
                color = Color.White, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(
                        bottom = 16.dp + WindowInsets.navigationBars
                            .asPaddingValues().calculateBottomPadding(),
                        top = 16.dp,
                    ),
            )
        }
    }
}
