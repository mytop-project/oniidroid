package dev.droidtop.library.imports

import dev.droidtop.library.consoles.GamelistXml

/** Applies parsed gamelist entries in document order, using the caller's file and metadata stores. */
internal object GamelistImport {
    data class Result(val imported: Int, val missing: Int) {
        fun report(folderName: String): String =
            "$folderName: imported $imported of ${imported + missing} gamelist entries" +
                if (missing > 0) " ($missing point at files that aren't here)." else "."
    }

    suspend fun apply(
        entries: List<GamelistXml.Entry>,
        findFile: (String) -> String?,
        write: suspend (GamelistXml.Entry, rom: String, artwork: String?, video: String?) -> Unit,
    ): Result {
        var imported = 0
        var missing = 0
        // Repeat rows are written in order. Later metadata wins while the store
        // can retain flags or media recorded by earlier rows.
        for (entry in entries) {
            val rom = findFile(entry.path)
            if (rom == null) {
                missing++
                continue
            }
            write(entry, rom, entry.imagePath?.let(findFile), entry.videoPath?.let(findFile))
            imported++
        }
        return Result(imported, missing)
    }
}
