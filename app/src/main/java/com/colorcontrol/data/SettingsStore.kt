package com.colorcontrol.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class RotationOrder { SEQUENTIAL, RANDOM, BY_FOLDERS, ROUND_ROBIN_FOLDERS }
enum class FillMode { FILL, FIT, STRETCH, FIT_PLAIN }

data class TabSettings(
    var rotationEnabled: Boolean = false,
    var intervalSec: Int = 300,
    var order: RotationOrder = RotationOrder.SEQUENTIAL,
    var fillMode: FillMode = FillMode.FILL,
)

data class FolderEntry(
    val path: String,
    val enabled: Boolean,
)

/** Лёгкое хранилище на SharedPreferences + org.json. Без Room — MVP. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("cc", Context.MODE_PRIVATE)

    // ---- палитра ----
    var paletteIndex: Int
        get() = prefs.getInt("palette_index", 0)
        set(v) = prefs.edit().putInt("palette_index", v).apply()

    // custom цвета (ARGB int), -1 = не задан
    var customColors: IntArray
        get() {
            val s = prefs.getString("custom_colors", null) ?: return intArrayOf(-1, -1, -1)
            val a = s.split(",").map { it.toInt() }.toIntArray()
            return if (a.size == 3) a else intArrayOf(-1, -1, -1)
        }
        set(v) = prefs.edit().putString("custom_colors", v.joinToString(",")).apply()

    // ---- вкладки ----
    fun tabSettings(tab: Int): TabSettings {
        val p = "tab$tab"
        return TabSettings(
            rotationEnabled = prefs.getBoolean("${p}_rot", false),
            intervalSec = prefs.getInt("${p}_int", 300),
            order = RotationOrder.entries[prefs.getInt("${p}_ord", 0).coerceIn(0, 3)],
            fillMode = FillMode.entries[prefs.getInt("${p}_fill", 0).coerceIn(0, FillMode.entries.size - 1)],
        )
    }

    fun saveTabSettings(tab: Int, s: TabSettings) {
        val p = "tab$tab"
        prefs.edit()
            .putBoolean("${p}_rot", s.rotationEnabled)
            .putInt("${p}_int", s.intervalSec)
            .putInt("${p}_ord", s.order.ordinal)
            .putInt("${p}_fill", s.fillMode.ordinal)
            .apply()
    }

    // ---- папки (плоский список путей; дерево строится по префиксам) ----
    private fun loadEntries(key: String): MutableList<FolderEntry> {
        val s = prefs.getString(key, "[]") ?: "[]"
        val out = mutableListOf<FolderEntry>()
        val arr = JSONArray(s)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out += FolderEntry(o.getString("p"), o.getBoolean("e"))
        }
        return out
    }

    private fun saveEntries(key: String, list: List<FolderEntry>) {
        val arr = JSONArray()
        for (f in list) {
            arr.put(JSONObject().put("p", f.path).put("e", f.enabled))
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    fun folders(tab: Int) = loadEntries("folders$tab")
    fun saveFolders(tab: Int, list: List<FolderEntry>) = saveEntries("folders$tab", list)

    // ---- отдельные изображения (копируются в приватную папку приложения) ----
    fun files(tab: Int) = loadEntries("files$tab")
    fun saveFiles(tab: Int, list: List<FolderEntry>) = saveEntries("files$tab", list)

    // lock-экран использует ту же очередь, что и home
    var lockSameAsHome: Boolean
        get() = prefs.getBoolean("lock_same_as_home", false)
        set(v) = prefs.edit().putBoolean("lock_same_as_home", v).apply()

    // ---- состояние ротации (персистим, чтобы не начинать с нуля) ----
    fun rotationIndex(tab: Int): Int = prefs.getInt("rot_idx$tab", 0)
    fun saveRotationIndex(tab: Int, i: Int) = prefs.edit().putInt("rot_idx$tab", i).apply()
    fun lastImage(tab: Int): String? = prefs.getString("last_img$tab", null)
    fun saveLastImage(tab: Int, p: String?) =
        prefs.edit().putString("last_img$tab", p).apply()
}
