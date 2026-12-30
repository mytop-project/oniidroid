package dev.droidtop.library.integrations

import dev.droidtop.pluginhost.OpenTarget
import dev.droidtop.pluginhost.Outcome
import dev.droidtop.pluginhost.ReportItem

/** A game the current metadata review queue still holds; its id is the same one the game page opens. */
data class MetadataReviewGame(val id: String, val title: String, val noMatch: Boolean = false)

/** The live Downloads projection is separate from the immutable job reports in History. */
internal object MetadataReviewProjection {
    /** One review row per library id, including different games with identical titles. Stable focus and order. */
    fun distinctGames(games: List<MetadataReviewGame>): List<MetadataReviewGame> =
        games.distinctBy { it.id }.sortedWith(compareBy<MetadataReviewGame> { it.title.lowercase() }.thenBy { it.id })

    /** A completed library scan's identified game choices belong to the live queue, not its historical scan row.
     * Failed reports and other kinds of review must remain attention. When the queue is unreadable, nothing is hidden.
     */
    fun reportNeedsAttention(
        items: List<ReportItem>,
        hasAuthoritativeReview: Boolean,
        completedLibraryScrape: Boolean,
    ): Boolean = items.any { item ->
        val representedByQueue = hasAuthoritativeReview && completedLibraryScrape &&
            (item.open as? OpenTarget.Game)?.entryId?.isNotBlank() == true
        item.outcome == Outcome.FAILED || (item.outcome == Outcome.NEEDS_PICK && !representedByQueue)
    }
}
