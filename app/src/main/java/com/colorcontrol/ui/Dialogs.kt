package com.colorcontrol.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.colorcontrol.R
import com.colorcontrol.data.FillMode
import com.colorcontrol.data.PaletteStore
import com.colorcontrol.data.RotationOrder
import com.colorcontrol.data.SettingsStore
import com.colorcontrol.data.TabSettings

private val TextColor = Color(0xFFE0E0E0)
private val TextDim = Color(0xFF9E9E9E)
private val CardBg = Color(0xFF242424)

/** Расширенная превью-палитра: 3 опорных + тона к белому/чёрному. */
fun expandPalette(colors: IntArray): List<Int> {
    fun mix(c: Int, target: Int, t: Float): Int {
        val r = ((c shr 16) and 0xFF) + (((target shr 16 and 0xFF) - ((c shr 16) and 0xFF)) * t).toInt()
        val g = ((c shr 8) and 0xFF) + (((target shr 8 and 0xFF) - ((c shr 8) and 0xFF)) * t).toInt()
        val b = (c and 0xFF) + (((target and 0xFF) - (c and 0xFF)) * t).toInt()
        return 0xFF000000.toInt() or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    }
    val white = 0xFFFFFFFF.toInt(); val black = 0xFF000000.toInt()
    return colors.flatMap { c -> listOf(c, mix(c, white, 0.35f), mix(c, black, 0.35f)) }
}

// ---------- Настройки ротации (компактно) ----------

@Composable
fun RotationSettingsDialog(
    tab: Int,
    store: SettingsStore,
    onSave: (Int, TabSettings) -> Unit,
    onDismiss: () -> Unit,
    onSyncChange: (() -> Unit)? = null,
) {
    var sameAsHome by remember { mutableStateOf(store.lockSameAsHome) }
    var innerTab by remember { mutableIntStateOf(tab) }
    // при синхронизации lock использует настройки home; свои сохранены, но не трогаем
    val effTab = if (innerTab == 1 && sameAsHome) 0 else innerTab
    val s = store.tabSettings(effTab)
    var enabled by remember(effTab) { mutableStateOf(s.rotationEnabled) }
    var interval by remember(effTab) { mutableStateOf(s.intervalSec.toString()) }
    var order by remember(effTab) { mutableStateOf(s.order) }
    var fill by remember(effTab) { mutableStateOf(s.fillMode) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.btn_settings), color = TextColor) },
        text = {
            Column {
                // общие обои на оба экрана
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.opt_same_wallpaper), color = TextColor,
                        modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = sameAsHome,
                        onCheckedChange = {
                            sameAsHome = it
                            store.lockSameAsHome = it
                            onSyncChange?.invoke()
                        },
                    )
                }
                if (sameAsHome) {
                    Text(
                        stringResource(R.string.opt_same_wallpaper_hint),
                        color = TextDim, style = MaterialTheme.typography.labelSmall,
                    )
                }
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = TextDim.copy(alpha = 0.3f))
                Spacer(Modifier.height(8.dp))

                // вкладки: для какого экрана настраиваем
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(R.string.tab_home to 0, R.string.tab_lock to 1).forEach { (labelRes, i) ->
                        val selected = innerTab == i
                        OutlinedButton(
                            onClick = { innerTab = i },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) Color(0xFF2E4A6B) else Color.Transparent,
                            ),
                        ) { Text(stringResource(labelRes), color = TextColor, style = MaterialTheme.typography.labelMedium) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.opt_autoswitch), color = TextColor, modifier = Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.interval_sec), color = TextDim, style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(
                    value = interval,
                    onValueChange = { interval = it.filter(Char::isDigit) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                // две колонки: порядок | заполнение
                Row(Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.order_label), color = TextDim, style = MaterialTheme.typography.labelMedium)
                        orderOptions.forEach { (label, o) ->
                            Row(
                                Modifier.fillMaxWidth().clickable { order = o }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = order == o, onClick = { order = o })
                                Text(stringResource(label), color = TextColor, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.fill_label), color = TextDim, style = MaterialTheme.typography.labelMedium)
                        fillOptions.forEach { (label, f) ->
                            Row(
                                Modifier.fillMaxWidth().clickable { fill = f }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = fill == f, onClick = { fill = f })
                                Text(stringResource(label), color = TextColor, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(effTab, TabSettings(enabled, interval.toIntOrNull()?.coerceIn(1, 86400) ?: 300, order, fill))
                onDismiss()
            }) { Text(stringResource(R.string.save), color = TextColor) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = TextColor) } },
    )
}

private val orderOptions = listOf(
    R.string.order_sequential to RotationOrder.SEQUENTIAL,
    R.string.order_random to RotationOrder.RANDOM,
    R.string.order_by_folders to RotationOrder.BY_FOLDERS,
    R.string.order_round_robin to RotationOrder.ROUND_ROBIN_FOLDERS,
)
private val fillOptions = listOf(
    R.string.fill_crop to FillMode.FILL,
    R.string.fill_fit_plain to FillMode.FIT_PLAIN,
    R.string.fill_fit_bg to FillMode.FIT,
    R.string.fill_stretch to FillMode.STRETCH,
    R.string.fill_smart to FillMode.SMART_AUTO,
)

// ---------- Палитра ----------

@Composable
fun PalettePreview(colors: IntArray, modifier: Modifier = Modifier) {
    Row(modifier) {
        expandPalette(colors).take(8).forEach { c ->
            Box(
                Modifier.weight(1f).padding(end = 2.dp).height(22.dp)
                    .clip(RoundedCornerShape(4.dp)).background(Color(c))
            )
        }
    }
}

@Composable
fun PaletteDialog(
    store: SettingsStore,
    onPick: (presetIndex: Int, customColors: IntArray?) -> Unit,
    onDismiss: () -> Unit,
) {
    // pending — выбор применяется только по «Применить»
    var pendingPreset by remember { mutableIntStateOf(store.paletteIndex) }
    var pendingCustom by remember { mutableStateOf(store.customColors) }
    var customMode by remember { mutableStateOf(store.paletteIndex == PaletteStore.presets.size) }

    val previewColors = if (customMode) {
        if (pendingCustom.all { it != -1 }) pendingCustom else intArrayOf(0xFF888888.toInt(), 0xFF666666.toInt(), 0xFF444444.toInt())
    } else PaletteStore.presets[pendingPreset.coerceIn(0, PaletteStore.presets.lastIndex)].colors

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.94f).heightIn(max = 640.dp),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF1E1E1E),
            border = BorderStroke(1.dp, Color(0xFF3A3A3A)),
        ) {
            Column(Modifier.padding(16.dp).heightIn(max = 640.dp)) {
                Text(stringResource(R.string.btn_palette), color = TextColor, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))

                // живое превью выбора — обведенная карточка
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF242424),
                    border = BorderStroke(1.dp, Color(0xFF3A3A3A)),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        PalettePreview(previewColors, Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        Text(
                            expandPalette(previewColors).take(8).joinToString(" ") { "■" },
                            color = TextDim, style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))

                // скроллится только список: пресеты + блок «своя»
                Column(
                    Modifier.fillMaxWidth().height(320.dp).verticalScroll(rememberScrollState()),
                ) {
                    PaletteStore.presets.forEachIndexed { i, p ->
                        val selected = !customMode && pendingPreset == i
                        Column(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) Color(0xFF2E4A6B) else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (selected) Color(0xFF8AB4FF) else Color(0xFF333333),
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable { customMode = false; pendingPreset = i }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            PalettePreview(p.colors, Modifier.fillMaxWidth())
                            Spacer(Modifier.height(4.dp))
                            Text(p.name, color = TextColor,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(Modifier.height(6.dp))
                    }

                    if (customMode) {
                        Spacer(Modifier.height(4.dp))
                    // три опорных цвета: превью + HSV-пикер для выбранного
                    var editing by remember { mutableIntStateOf(0) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (i in 0 until 3) {
                            val c = pendingCustom.getOrElse(i) { 0xFF888888.toInt() }
                            Column(
                                Modifier.weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (editing == i) Color(0xFF2E4A6B) else CardBg)
                                    .clickable { editing = i }
                                    .padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(Modifier.size(32.dp).clip(CircleShape).background(Color(c)))
                                Text(stringResource(
                                    listOf(R.string.color_primary, R.string.color_secondary, R.string.color_tertiary)[i]
                                ), color = TextDim, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    key(editing) {
                        HsvColorPicker(
                            initial = pendingCustom.getOrElse(editing) { 0xFF888888.toInt() },
                            onColor = { argb ->
                                val arr = pendingCustom.copyOf()
                                arr[editing] = argb
                                pendingCustom = arr
                            },
                        )
                    }
                    }
                }

                Spacer(Modifier.height(8.dp))
                // статичная панель кнопок: Отмена | Своя | Применить
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) {
                        Text(stringResource(R.string.cancel), color = TextDim,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = { customMode = !customMode },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (customMode) Color(0xFF2E4A6B) else Color.Transparent,
                        ),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) {
                        Text(stringResource(R.string.custom), color = TextColor,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1, softWrap = false)
                    }
                    Button(
                        onClick = {
                            onPick(if (customMode) PaletteStore.presets.size else pendingPreset,
                                if (customMode) pendingCustom else null)
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8AB4FF)),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) {
                        Text(stringResource(R.string.btn_apply), color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

// ---------- HSV-пикер (без зависимостей) ----------

@Composable
private fun HsvColorPicker(initial: Int, onColor: (Int) -> Unit) {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) } }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    var sat by remember { mutableFloatStateOf(hsv[1]) }
    var value by remember { mutableFloatStateOf(hsv[2]) }

    fun emit() {
        hsv[0] = hue; hsv[1] = sat; hsv[2] = value
        onColor(android.graphics.Color.HSVToColor(hsv))
    }

    Column {
        // SV-квадрат: hue-фон + градиенты saturation/value
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(140.dp)
                .clip(RoundedCornerShape(8.dp))
        ) {
            val w = constraints.maxWidth.toFloat()
            val h = constraints.maxHeight.toFloat()
            val hueColor = Color.hsv(hue, 1f, 1f)
            Box(
                Modifier.fillMaxSize()
                    .background(hueColor)
                    .background(Brush.horizontalGradient(listOf(Color.White, Color.Transparent)))
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            sat = (change.position.x / w).coerceIn(0f, 1f)
                            value = 1f - (change.position.y / h).coerceIn(0f, 1f)
                            emit()
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { off ->
                            sat = (off.x / w).coerceIn(0f, 1f)
                            value = 1f - (off.y / h).coerceIn(0f, 1f)
                            emit()
                        }
                    }
            ) {
                // маркер текущего цвета
                Box(
                    Modifier.offset {
                        androidx.compose.ui.unit.IntOffset(
                            (sat * w).toInt() - 8, (h * (1f - value)).toInt() - 8
                        )
                    }
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(Color(android.graphics.Color.HSVToColor(hsv)))
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        // hue-полоса
        BoxWithConstraints(Modifier.fillMaxWidth().height(24.dp)) {
            val w = constraints.maxWidth.toFloat()
            Box(
                Modifier.fillMaxSize()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color(0xFFFF0000), Color(0xFFFFFF00), Color(0xFF00FF00),
                                Color(0xFF00FFFF), Color(0xFF0000FF), Color(0xFFFF00FF),
                                Color(0xFFFF0000),
                            )
                        )
                    )
                    .pointerInput(Unit) {
                        fun setHue(x: Float) { hue = (x / w * 360f).coerceIn(0f, 360f); emit() }
                        detectDragGestures { change, _ -> setHue(change.position.x) }
                        detectTapGestures { off -> setHue(off.x) }
                    }
            ) {
                Box(
                    Modifier.offset { androidx.compose.ui.unit.IntOffset((hue / 360f * w).toInt() - 8, 0) }
                        .size(16.dp).clip(CircleShape).background(Color.White)
                )
            }
        }
    }
}
