package dev.droidtop.library

import android.content.Context

/** The folded library and, per drawn game, every folder and store row behind it (docs/SPEC.md 7m). */
class FoldedPcLibrary internal constructor(
    val games: List<LibraryEntry>,
    val siblings: Map<String, List<LibraryEntry>>,
    /** A multi-part game's card id to the entry Play starts (the first part not finished, docs/SPEC.md 7n); only games where that differs from the card. */
    val continuing: Map<String, LibraryEntry>,
)

/** ONE card per game, not per folder (docs/SPEC.md 7m). Call off the main thread: it reads the games roots and part progress. */
fun foldPcLibrary(context: Context, entries: List<LibraryEntry>, pruneCopyChoices: Boolean = true): FoldedPcLibrary {
    // Which copy each card's button acts on (docs/SPEC.md 7i, "Which copy"); a choice whose copy left its card is dropped.
    val choices = CopyChoices.all(context)
    val groups = LibraryGrouping.group(entries, PartProgress.finished(context), GamesRoots.current(context).map { it.absolutePath }, choices)
    if (pruneCopyChoices) CopyChoices.forget(context, CopyChoices.stale(groups, choices))
    return FoldedPcLibrary(
        games = groups.map { it.displayEntry },
        siblings = groups.associate { group -> group.displayEntry.id to group.entriesByPath.values.toList() },
        continuing = groups
            .mapNotNull { group -> group.continueEntry?.takeIf { it.id != group.displayEntry.id }?.let { group.displayEntry.id to it } }
            .toMap(),
    )
}
