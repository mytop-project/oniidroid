package dev.droidtop.library.imports

/**
 * Matches paths from external frontend exports to the paths already in a library.
 * Build once per import so a file can be resolved without walking every library entry.
 */
class ImportPathIndex(entryPaths: List<String>) {
    private val exactPaths = entryPaths.toHashSet()
    private val pathsByName = entryPaths.groupBy { it.substringAfterLast('/') }

    /**
     * Prefer the exact path, then a unique relative suffix, then a unique file name.
     * Keep duplicate entries in the name index so either fallback still detects ambiguity.
     */
    fun find(file: String): String? {
        val path = file.withImportSlashes().removePrefix("./")
        if (path in exactPaths) return path
        val candidates = pathsByName[path.substringAfterLast('/')] ?: return null
        val suffix = "/$path"
        return candidates.singleOrNull { it.endsWith(suffix) } ?: candidates.singleOrNull()
    }
}

internal fun String.withImportSlashes(): String = replace('\\', '/')
