package com.colorcontrol.data

import android.graphics.Color

/**
 * Палитры = тройки опорных цветов для WallpaperColors(primary, secondary, tertiary).
 * Система сама разложит их в полную Monet-палитру.
 */
data class PalettePreset(val name: String, val colors: IntArray)

object PaletteStore {
    val presets = listOf(
        PalettePreset("Graphite", intArrayOf(0xFF8AB4FF.toInt(), 0xFFB8C6FF.toInt(), 0xFFD0BCFF.toInt())),
        PalettePreset("Forest", intArrayOf(0xFFA8DAB5.toInt(), 0xFFB5F2C6.toInt(), 0xFF9ED2A8.toInt())),
        PalettePreset("Ember", intArrayOf(0xFFFFB4A2.toInt(), 0xFFFFDAD4.toInt(), 0xFFE8B4A0.toInt())),
        PalettePreset("Lagoon", intArrayOf(0xFF7FD4E8.toInt(), 0xFFB3ECFF.toInt(), 0xFF8FD8E8.toInt())),
        PalettePreset("Royal", intArrayOf(0xFFC0A8E8.toInt(), 0xFFE3D4FF.toInt(), 0xFFB8A0E0.toInt())),
        PalettePreset("Sand", intArrayOf(0xFFE8D5B0.toInt(), 0xFFFFE8CC.toInt(), 0xFFD8C4A0.toInt())),
        PalettePreset("Mono", intArrayOf(0xFFCCCCCC.toInt(), 0xFFAAAAAA.toInt(), 0xFF888888.toInt())),
        PalettePreset("Rose", intArrayOf(0xFFF0A8C0.toInt(), 0xFFFFD6E8.toInt(), 0xFFE8B0D0.toInt())),
        // тёмные вариации
        PalettePreset("Midnight", intArrayOf(0xFF355070.toInt(), 0xFF6D8EA0.toInt(), 0xFF293241.toInt())),
        PalettePreset("Onyx", intArrayOf(0xFF3A3A3A.toInt(), 0xFF6E6E6E.toInt(), 0xFF262626.toInt())),
        PalettePreset("Dark Moss", intArrayOf(0xFF3E5641.toInt(), 0xFF7A8B6F.toInt(), 0xFF2A3829.toInt())),
        PalettePreset("Plum Night", intArrayOf(0xFF4A2C5A.toInt(), 0xFF7A5C8A.toInt(), 0xFF33203F.toInt())),
    )

    fun colorsFor(store: SettingsStore): IntArray {
        if (store.paletteIndex == presets.size) {
            val c = store.customColors
            if (c.all { it != -1 }) return c
        }
        return presets[store.paletteIndex.coerceIn(0, presets.lastIndex)].colors
    }
}
