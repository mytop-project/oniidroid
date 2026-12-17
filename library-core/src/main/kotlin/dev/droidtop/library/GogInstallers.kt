package dev.droidtop.library

import kotlinx.serialization.Serializable

/**
 * A GOG offline installer found in a games folder, not yet installed (docs/SPEC.md 7g, "Installers in a games
 * folder", mytop-project/tracker#405): the folder's row is an Install row, and Install takes the game out of [file]
 * without running it.
 */
object GogInstallers {
    private val SETUP = Regex("""setup_(.+)\.exe""", RegexOption.IGNORE_CASE)
    private val BRACKETED = Regex("""\((.*)\)""")
    private val BUILD = Regex("""\d+""")
    private val VERSION = Regex("""v?\d+(\.\d+)+[a-z0-9.\-]*""", RegexOption.IGNORE_CASE)

    /** Whether [name] is a GOG installer program. */
    fun isSetupName(name: String): Boolean = SETUP.matches(name)

    /** The installer [name] stands for, or null when it is not a GOG installer's name. */
    fun parse(name: String): FolderInstaller? {
        val stem = SETUP.matchEntire(name)?.groupValues?.get(1) ?: return null
        val tokens = stem.split('_').filter { it.isNotEmpty() }
        // GOG puts the build last, in brackets; other bracketed words ("(64bit)", "(a)") say nothing a person reads.
        val build = tokens.lastOrNull()?.let { BRACKETED.matchEntire(it)?.groupValues?.get(1) }?.takeIf { BUILD.matches(it) }
        val words = tokens.filterNot { BRACKETED.matches(it) }
        // The version is the first dotted number after the slug's first word; a bare number ("3") is part of the name.
        val versionAt = words.indices.firstOrNull { it > 0 && VERSION.matches(words[it]) }
        val slug = if (versionAt != null) words.take(versionAt) else words
        if (slug.isEmpty()) return null
        return FolderInstaller(
            file = name,
            title = slug.joinToString(" ") { word -> word.replaceFirstChar { it.uppercaseChar() } },
            version = versionAt?.let { words[it] },
            build = build,
        )
    }

    /**
     * The game installer among a folder's file [names], or null when there is none or the installers there are not
     * one game: the one with the shortest name, when every other installer shares its first two words (its DLC).
     */
    fun baseOf(names: List<String>): FolderInstaller? {
        val installers = names.mapNotNull(::parse)
        if (installers.isEmpty()) return null
        val base = installers.minWith(compareBy({ it.title.length }, { it.file.lowercase() }))
        val key = base.title.lowercase().split(' ').take(2)
        return base.takeIf { installers.all { it.title.lowercase().split(' ').take(2) == key } }
    }
}
