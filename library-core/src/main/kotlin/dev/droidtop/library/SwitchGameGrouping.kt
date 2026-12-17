package dev.droidtop.library

import dev.droidtop.library.consoles.SwitchContent
import dev.droidtop.shared.version.Versions
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.Serializable

/**
 * What a whole Switch game has, once its files are folded together
 * (docs/SPEC.md 7m, "Switch content"): the update its folders carry
 * (which version, if a filename said), how many add-on packages it has,
 * and where those files are. Set only on the row a list draws for the
 * game -- one file cannot know this, the game can, the same shape as
 * [LibraryEntry.availableUpdate].
 */
object SwitchGameGrouping {

    /**
     * The scan's rows with every Switch update and DLC folded into its
     * base game's row. Non-Switch rows pass through untouched, and the
     * input's order is kept: a folded row sits where its base game sat.
     */
    fun fold(entries: List<LibraryEntry>): List<LibraryEntry> {
        val rows = entries.map { Row(it, contentOf(it)) }
        val presentBases = rows.mapNotNull { (it.content as? SwitchContent.BaseGame)?.baseTitleId }.toSet()

        val factsByBase = HashMap<String, Parts>()
        for (row in rows) {
            val content = row.content ?: continue
            val base = content.baseTitleId?.takeIf { it in presentBases } ?: continue
            factsByBase.getOrPut(base) { Parts() }.add(content, row.entry.id)
        }

        return rows.mapNotNull { row ->
            when (val content = row.content) {
                null -> row.entry
                is SwitchContent.BaseGame -> {
                    val base = content.baseTitleId ?: content.titleId ?: return@mapNotNull row.entry
                    row.entry.copy(switchFacts = factsByBase[base]?.facts(base) ?: SwitchGameFacts(baseTitleId = base))
                }
                // Its base game is one of this library's rows: the file is
                // that row's to carry, and no row of its own remains.
                is SwitchContent.Update -> if (content.baseTitleId in presentBases) {
                    null
                } else {
                    row.entry.copy(
                        switchFacts = SwitchGameFacts(
                            baseTitleId = content.baseTitleId,
                            hasUpdate = true,
                            updateVersion = content.version,
                            updatePaths = listOf(row.entry.id),
                            loose = true,
                        ),
                    )
                }
                is SwitchContent.Dlc -> if (content.baseTitleId in presentBases) {
                    null
                } else {
                    row.entry.copy(
                        switchFacts = SwitchGameFacts(
                            baseTitleId = content.baseTitleId,
                            dlcCount = 1,
                            dlcPaths = listOf(row.entry.id),
                            loose = true,
                        ),
                    )
                }
            }
        }
    }

    /** One scan row and what its file says it is. */
    private data class Row(val entry: LibraryEntry, val content: SwitchContent?)

    /** The update and DLC files of one base game, before they become [SwitchGameFacts]. */
    private class Parts {
        private val updates = mutableListOf<Pair<String, String?>>() // path to [vN] version
        private val dlcs = mutableListOf<Pair<String, Int?>>() // path to add-on index

        fun add(content: SwitchContent, path: String) {
            when (content) {
                is SwitchContent.Update -> updates += path to content.version
                is SwitchContent.Dlc -> dlcs += path to content.addOnIndex
                is SwitchContent.BaseGame -> Unit
            }
        }

        fun facts(baseTitleId: String): SwitchGameFacts = SwitchGameFacts(
            baseTitleId = baseTitleId,
            hasUpdate = updates.isNotEmpty(),
            // The newest of what the filenames said, by the one version
            // comparison the library already has (GameVersion's); an
            // update with no version tag is still an update, just an
            // unnumbered one.
            updateVersion = updates.mapNotNull { it.second?.takeIf(String::isNotEmpty) }
                .maxWithOrNull { a, b -> Versions.compareLoose(a, b) },
            // Add-on packages, not files: two files of the same add-on
            // index are one package twice. A file whose index could not
            // be read is counted by itself, because no two of those may
            // be merged on a guess.
            dlcCount = dlcs.map { it.second }.filterNotNull().distinct().size +
                dlcs.count { it.second == null },
            updatePaths = updates.map { it.first },
            dlcPaths = dlcs.map { it.first },
        )
    }

    /**
     * What [entry]'s file says it is, cached by path and modification
     * time. Non-Switch rows are answered before the filesystem is
     * touched at all: the fold runs over the WHOLE games list, and a
     * stat per ROM of an 18,000-file folder per re-fold (every library
     * publish) is exactly the disk work the spec forbids. The cache is
     * what keeps a re-fold of a Switch library at one stat per file
     * instead of one PFS0 header read, and it is capped because it is a
     * cache, not a store: cleared whole when it outgrows any real Switch
     * library.
     */
    private fun contentOf(entry: LibraryEntry): SwitchContent? {
        if (entry.kind != LibraryEntryKind.CONSOLE_ROM || entry.systemId != SwitchContent.SYSTEM_ID) return null
        val file = File(entry.id)
        val modified = file.lastModified()
        cache[entry.id]?.takeIf { it.modified == modified }?.let { return it.content }
        val content = SwitchContent.classify(file)
        if (cache.size >= MAX_CACHED_FILES) cache.clear()
        cache[entry.id] = Cached(modified, content)
        return content
    }

    private data class Cached(val modified: Long, val content: SwitchContent?)

    private val cache = ConcurrentHashMap<String, Cached>()

    /** Any real Switch library is a few hundred files; past that the cache is a leak, not a cache. */
    private const val MAX_CACHED_FILES = 1024
}
