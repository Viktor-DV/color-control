package com.colorcontrol.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.colorcontrol.R
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.colorcontrol.MainActivity
import com.colorcontrol.data.PaletteStore
import com.colorcontrol.data.SettingsStore
import com.colorcontrol.data.WallpaperRepository
import com.colorcontrol.wallpaper.ColorWallpaperService
import java.io.File

// Тёмная тема по умолчанию
private val Bg = Color(0xFF121212)
private val Surface = Color(0xFF1E1E1E)
private val Text = Color(0xFFE0E0E0)
private val TextDim = Color(0xFF9E9E9E)

@Composable
fun App() {
    val context = LocalContext.current
    val activity = context as MainActivity
    var hasAccess by remember { mutableStateOf(activity.hasAllFilesAccess()) }

    // перепроверять доступ при возврате в приложение (после выдачи в настройках)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) hasAccess = activity.hasAllFilesAccess()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Bg,
            surface = Surface,
            onBackground = Text,
            onSurface = Text,
            primary = Color(0xFF8AB4FF),
        )
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
            if (!hasAccess) {
                AccessGate { activity.requestAllFilesAccess() }
            } else {
                MainScreen()
            }
        }
    }
}

@Composable
private fun AccessGate(onGrant: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.access_title), color = Text, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(R.string.access_desc),
            color = TextDim, style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onGrant) { Text(stringResource(R.string.grant_access), color = Color.White) }
    }
}

@Composable
private fun MainScreen() {
    val context = LocalContext.current
    val repo = remember { WallpaperRepository.get(context) }
    val store = remember { SettingsStore(context) }
    var tab by remember { mutableIntStateOf(0) } // 0 = home, 1 = lock
    var showPalette by remember { mutableStateOf(false) }
    var showRotation by remember { mutableStateOf(false) }
    var viewImage by remember { mutableStateOf<String?>(null) }
    var dirty by remember { mutableStateOf(false) } // есть несохранённые изменения → «Применить»
    var paletteVersion by remember { mutableIntStateOf(0) }

    val palette = remember(paletteVersion) { PaletteStore.colorsFor(store) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // --- Панель палитры (применяется сразу и независимо) ---
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PalettePreview(palette, Modifier.weight(1f))
            TextButton(onClick = { showPalette = true }) { Text(stringResource(R.string.btn_palette), color = Text) }
        }

        // --- Кнопки, сетка 2 столбца ---
        fun currentWallpaper(i: Int): String? {
            // при синхронизации lock показывает обои главного экрана
            val t = if (i == 1 && store.lockSameAsHome) 0 else i
            return store.lastImage(t)
        }
        fun viewOrToast(i: Int) {
            val p = currentWallpaper(i)
            if (p != null) viewImage = p
            else Toast.makeText(context, context.getString(R.string.toast_no_wallpapers), Toast.LENGTH_SHORT).show()
        }
        val buttons = listOfNotNull(
            if (!ColorWallpaperService.isWallpaperActive()) {
                stringResource(R.string.btn_make_wallpaper) to {
                    val intent = Intent(android.app.WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                        .putExtra(
                            android.app.WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                            android.content.ComponentName(
                                context, ColorWallpaperService::class.java
                            )
                        )
                    context.startActivity(intent)
                }
            } else null
        )

        buttons.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (label, action) ->
                    OutlinedButton(
                        onClick = action,
                        modifier = Modifier.weight(1f).padding(vertical = 3.dp),
                    ) {
                        Text(label, color = Text,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1, softWrap = false)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        Spacer(Modifier.height(4.dp))

        // --- Применить (лево) | Настройки (право) ---
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = {
                    repo.reload(tab); repo.reload(1 - tab)
                    ColorWallpaperService.onConfigChanged()
                    dirty = false
                },
                enabled = dirty,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8AB4FF)),
            ) { Text(stringResource(R.string.btn_apply), color = Color.White) }
            OutlinedButton(
                onClick = { showRotation = true },
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(R.string.btn_settings), color = Text) }
        }

        Spacer(Modifier.height(8.dp))

        // --- Вкладки ---
        TabRow(selectedTabIndex = tab, containerColor = Surface) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.tab_home), color = Text) })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.tab_lock), color = Text) })
        }

        FolderTabScreen(
            tab = tab,
            store = store,
            repo = repo,
            onChanged = { dirty = true },
            onPreview = { viewOrToast(tab) },
            modifier = Modifier.weight(1f),
        )
    }

    viewImage?.let { path ->
        AlertDialog(
            onDismissRequest = { viewImage = null },
            title = {
                Text(
                    stringResource(if (path == store.lastImage(0)) R.string.tab_home else R.string.tab_lock),
                    color = Text,
                )
            },
            text = {
                Column {
                    AsyncImage(
                        model = File(path),
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                        contentScale = ContentScale.Fit,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { openInFiles(context, path) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.open_in_files), color = Text) }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewImage = null }) { Text(stringResource(R.string.close), color = Text) }
            },
        )
    }

    if (showPalette) {
        PaletteDialog(
            store = store,
            onPick = { idx, custom ->
                val normalized = custom?.map { if (it == -1) 0xFF888888.toInt() else it }?.toIntArray()
                repo.setPalette(idx, normalized)
                ColorWallpaperService.notifyColorsChanged() // палитра — отдельно и сразу
                paletteVersion++
            },
            onDismiss = { showPalette = false },
        )
    }

    if (showRotation) {
        RotationSettingsDialog(
            tab = tab,
            store = store,
            onSave = { targetTab, s ->
                store.saveTabSettings(targetTab, s)
                // «Сохранить» = сразу применить: перезагружаем и двигаем engine
                repo.reload(0); repo.reload(1)
                ColorWallpaperService.onConfigChanged()
                dirty = false
            },
            onSyncChange = { dirty = true },
            onDismiss = { showRotation = false },
        )
    }
}

private fun openInFiles(context: android.content.Context, path: String?) {
    if (path == null) {
        Toast.makeText(context, context.getString(R.string.toast_no_wallpapers_yet), Toast.LENGTH_SHORT).show()
        return
    }
    // сначала пытаемся открыть РОДИТЕЛЬСКУЮ папку — так сработают
    // файловые менеджеры (mime resource/folder), а не просмотрщики фото
    val parent = File(path).parentFile
    if (parent != null && parent.exists()) {
        try {
            val dirUri = FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", parent
            )
            context.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(dirUri, "resource/folder")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            return
        } catch (_: Exception) { }
    }
    // fallback — открыть сам файл
    try {
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", File(path)
        )
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "image/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    } catch (e: Exception) {
        Toast.makeText(context, context.getString(R.string.toast_open_failed), Toast.LENGTH_SHORT).show()
    }
}
