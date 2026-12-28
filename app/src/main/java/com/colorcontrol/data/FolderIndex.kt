package com.colorcontrol.data

import java.io.File

private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif")

object FolderIndex {

    fun isImage(f: File): Boolean {
        val ext = f.extension.lowercase()
        return f.isFile && ext in IMAGE_EXTS
    }

    fun directImages(dir: File): List<File> =
        dir.listFiles()?.filter(::isImage) ?: emptyList()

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
