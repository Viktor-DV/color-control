package com.colorcontrol.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.colorcontrol.R
import com.colorcontrol.data.FolderIndex
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val TextColor = Color(0xFFE0E0E0)
private val TextDim = Color(0xFF9E9E9E)
private val Bg = Color(0xFF121212)

/** Проводник: выбор папок галочками (мультивыбор), навигация по дереву. */
@Composable
fun DirectoryPickerScreen(
    onAdd: (List<File>) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf(File("/storage/emulated/0")) }
    var dirs by remember { mutableStateOf(emptyList<File>()) }
    var selected by remember { mutableStateOf(setOf<String>()) }

    fun load(dir: File) {
        scope.launch {
            val list = withContext(Dispatchers.IO) { FolderIndex.subFolders(dir) }
            dirs = list
            current = dir
        }
    }

    LaunchedEffect(Unit) { load(current) }

    Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // header
            Row(
                Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = TextDim) }
                Text(
                    current.absolutePath,
                    color = TextDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                )
                TextButton(onClick = { onAdd(selected.map { File(it) }) }) {
                    Text(stringResource(R.string.picker_add, selected.size), color = TextColor)
                }
            }

            // вверх
            if (current.parentFile != null && current.absolutePath != "/") {
                Text(
                    "⬅ ..",
                    color = TextColor,
                    modifier = Modifier.fillMaxWidth()
                        .clickable { load(current.parentFile!!) }
                        .padding(12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            LazyColumn(Modifier.fillMaxSize()) {
                items(dirs) { d ->
                    val p = d.absolutePath
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable {
                                if (p in selected) selected = selected - p
                                else selected = selected + p
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = p in selected, onCheckedChange = null)
                        Column(Modifier.weight(1f).clickable { load(d) }.padding(8.dp)) {
                            Text(d.name, color = TextColor, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
