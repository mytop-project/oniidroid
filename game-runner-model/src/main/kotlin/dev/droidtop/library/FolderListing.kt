package dev.droidtop.library

import java.io.File

/**
 * One folder as a detection pass sees it: its entry NAMES from a single
 * `readdir`, and the kind of an entry only when a rule needs it. Every
 * condition below is a question about names first (a marker file, an
 * extension, a prefix), so the common answer, "no such name here", costs
 * nothing; an entry is `stat`ed once, and only when its name could matter,
 * and the answer is kept for every later rule asked of the same folder.
 * The rules used to list the folder again and `stat` all of its entries for
 * each condition of each of the database's rows, which on an SD card behind
 * Android's FUSE layer made one engine check cost seconds
 * (mytop-project/tracker#275). A facts object is for one detection pass on one
 * thread; it is never shared.
 */
class FolderListing(val folder: File) {
    private val names: Array<String> by lazy { folder.list() ?: emptyArray() }
    private val kinds = HashMap<String, Int>()
    private val children = HashMap<String, FolderListing>()

    /** The folder's entry names, unsorted, files and folders alike. */
    fun entryNames(): Array<String> = names

    private fun kindOf(name: String): Int = kinds.getOrPut(name) {
        try {
            val attributes = java.nio.file.Files.readAttributes(
                File(folder, name).toPath(),
                java.nio.file.attribute.BasicFileAttributes::class.java,
            )
            when {
                attributes.isRegularFile -> KIND_FILE
                attributes.isDirectory -> KIND_FOLDER
                else -> KIND_OTHER
            }
        } catch (_: java.io.IOException) {
            KIND_OTHER
        }
    }

    fun isFile(name: String): Boolean = kindOf(name) == KIND_FILE

    fun isFolder(name: String): Boolean = kindOf(name) == KIND_FOLDER

    /** The facts of the subfolder [name] (which must be one of this folder's entries). */
    fun child(name: String): FolderListing = children.getOrPut(name) { FolderListing(File(folder, name)) }

    /** Whether a FILE whose name passes [test] is here; only names that pass are `stat`ed. */
    fun hasFile(test: (String) -> Boolean): Boolean = names.any { test(it) && isFile(it) }

    /** Whether the relative [path] (slash separated) names a file, or a folder when [folderWanted]. */
    fun hasPath(path: String, folderWanted: Boolean): Boolean {
        val first = path.substringBefore('/')
        // Names are compared without case here and the real path is asked
        // only for a name that matches, so a card that ignores case still
        // answers the way the direct question did.
        if (names.none { it.equals(first, ignoreCase = true) }) return false
        val target = File(folder, path)
        return if (folderWanted) target.isDirectory else target.isFile
    }

    private companion object {
        const val KIND_FILE = 1
        const val KIND_FOLDER = 2
        const val KIND_OTHER = 3
    }
}
