package com.colorcontrol.data

import java.io.File

private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp")
private val VIDEO_EXTS = setOf("mp4", "m4v", "mkv", "webm", "3gp", "mov", "avi")
private val ANIM_EXTS = setOf("gif") // animated webp определяется декодером

object FolderIndex {

    fun isImage(f: File): Boolean {
        val ext = f.extension.lowercase()
        return f.isFile && ext in IMAGE_EXTS
    }

    fun isVideo(f: File): Boolean {
        val ext = f.extension.lowercase()
        return f.isFile && ext in VIDEO_EXTS
    }

    fun isAnimated(f: File): Boolean {
        val ext = f.extension.lowercase()
        return f.isFile && (ext in ANIM_EXTS || ext == "webp")
    }

    /** Всё, что может быть обоями: картинки, видео, гифки, анимированный webp. */
    fun isMedia(f: File): Boolean = isImage(f) || isVideo(f) || isAnimated(f)

    /** Кандидаты в обои: картинки и анимация; видео в ротацию не берём. */
    fun isWallpaper(f: File): Boolean = isImage(f) || isAnimated(f)

    fun directMedia(dir: File): List<File> =
        dir.listFiles()?.filter(::isMedia) ?: emptyList()

    fun directWallpapers(dir: File): List<File> =
        dir.listFiles()?.filter(::isWallpaper) ?: emptyList()

    /** Рекурсивный обход: все подпапки (без скрытых). */
    fun subFolders(dir: File): List<File> =
        dir.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()

    /** Плоский список всех папок дерева (включая сам dir). */
    fun allFolders(dir: File): List<File> {
        val out = mutableListOf<File>()
        fun walk(d: File) {
            out += d
            for (s in subFolders(d)) walk(s)
        }
        walk(dir)
        return out
    }

    /**
     * Строит дерево из плоского списка путей.
     * Корень = папка, у которой нет родителя в списке (т.е. выбранная
     * пользователем), а не вершина файловой системы.
     */
    fun buildTree(entries: List<FolderEntry>): List<TreeNode> {
        val byPath = entries.associateBy { it.path }
        fun parentOf(p: String): String? {
            val i = p.lastIndexOf(File.separatorChar)
            return if (i > 0) p.substring(0, i) else null
        }
        val childrenOf = mutableMapOf<String, MutableList<FolderEntry>>()
        val roots = mutableListOf<FolderEntry>()
        for (e in entries) {
            val parent = parentOf(e.path)
            if (parent != null && byPath.containsKey(parent)) {
                childrenOf.getOrPut(parent) { mutableListOf() } += e
            } else {
                roots += e
            }
        }
        fun node(e: FolderEntry): TreeNode = TreeNode(
            name = File(e.path).name.ifEmpty { e.path },
            path = e.path,
            enabled = e.enabled,
            children = (childrenOf[e.path] ?: emptyList()).map(::node),
        )
        return roots.sortedBy { it.path }.map(::node)
    }
}

data class TreeNode(
    val name: String,
    val path: String,
    val enabled: Boolean,
    val children: List<TreeNode>,
)
