package dev.droidtop.app.settings

import android.content.Context
import dev.droidtop.app.LibraryCore
import dev.droidtop.library.LibraryIdentifyBackend
import dev.droidtop.library.LocalGame
import dev.droidtop.library.LocalGameIdentify
import dev.droidtop.library.UpdateSources
import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.AsyncActionItem
import dev.droidtop.library.settings.CatalogGroup
import dev.droidtop.library.settings.CatalogIcon
import dev.droidtop.library.settings.CatalogItem
import dev.droidtop.library.settings.CatalogScreen
import dev.droidtop.library.settings.TextBlockItem
import dev.droidtop.library.settings.TextInputItem

/**
 * Game sources' "Identify a local game" (docs/SPEC.md 7g, "Identifying a local game"): pick one real local game entry,
 * pick an available `library.updates` source, see what the source offers for it (or paste a link or id), and confirm one
 * candidate for that entry alone. Nothing scans, merges or links on its own; the folder or file itself is added by
 * [dev.droidtop.runtime.windows.AddGame] on Add a game. The steps are [LocalGameIdentify]'s; this only draws them.
 */
internal object LocalGameIdentifyScreen {
    const val ID = "stores_identify_screen"

    /** Rows of the game list drawn at once; the filter row narrows the rest. A library can hold thousands of folders. */
    internal const val MAX_GAME_ROWS = 100

    private val passChanges = kotlinx.coroutines.flow.MutableStateFlow(0)

    @Volatile
    private var session: LocalGameIdentify? = null

    private fun session(context: Context): LocalGameIdentify =
        session ?: synchronized(this) {
            session ?: LocalGameIdentify(LibraryIdentifyBackend(LibraryCore.library(context), dev.droidtop.library.GamesRoots.current(context).map { it.absolutePath })) { passChanges.value++ }.also { session = it }
        }

    fun screen() = CatalogScreen(
        id = ID,
        title = "Identify a local game",
        subtitle = "Find source records for games already on this device",
        groups = { context -> groups(session(context)) },
        indexGroups = { emptyList() },
        live = passChanges,
        // Leaving the screen drops what was picked and offered; nothing was linked by leaving.
        onLeave = { session?.reset() },
        needsNetwork = true,
    )

    internal suspend fun groups(identify: LocalGameIdentify): List<CatalogGroup> {
        val available = identify.sources()
        identify.checkSource(available)
        val state = identify.state
        val game = state.game
        return buildList {
            // With no game picked, the automatic pass comes first; a picked game (by hand or from a result) is looked up alone.
            if (game == null) add(automaticGroup(identify, state, available))
            add(gameGroup(identify, state, game))
            if (game != null) {
                add(sourceGroup(identify, state, available))
                state.source?.let { add(candidateGroup(identify, state, game, it.label)) }
            }
        }
    }

    /**
     * Find matches for many games at once: one chosen source, up to [LocalGameIdentify.BATCH_SIZE] cached entries a
     * press, the answers staged as rows. Pressing a row reviews that one entry (candidates to confirm, or the manual
     * search and link); nothing is linked here.
     */
    private suspend fun automaticGroup(
        identify: LocalGameIdentify,
        state: LocalGameIdentify.State,
        available: List<UpdateSources.Source>,
    ): CatalogGroup {
        val items = mutableListOf<CatalogItem>()
        if (available.isEmpty()) {
            items += TextBlockItem(id = "identify_auto_no_source", text = "No update source is ready. Install or allow one in Plugins, then look again.")
            items += AsyncActionItem(id = "identify_auto_retry_sources", title = "Check sources again", run = { _, _ ->
                if (identify.sources().isEmpty()) "Still no source" else "Sources found"
            })
            return CatalogGroup(id = "identify_auto_group", title = "Find matches for many games", items = items)
        }
        items += TextBlockItem(id = "identify_auto_help", text = "Choose a source, then press Find matches. It asks about up to ${LocalGameIdentify.BATCH_SIZE} games at a time, with the game's title and version only (never a folder path). The box under Local game narrows which games. Nothing is linked until you open one result and confirm it; you can always pick a game below and search or paste a link yourself.")
        available.forEach { source ->
            items += AsyncActionItem(
                id = "identify_auto_source_${source.key}",
                title = source.label,
                value = if (state.source?.key == source.key) "Chosen" else null,
                run = { _, _ -> identify.chooseSource(source.key) },
            )
        }
        val chosen = state.source ?: return CatalogGroup(id = "identify_auto_group", title = "Find matches for many games", items = items)
        val summary = identify.summary()
        if (summary != null) {
            items += TextBlockItem(
                id = "identify_auto_status",
                text = "${chosen.label}: ${summary.matched} with matches, ${summary.none} with none, ${summary.failed} failed, " +
                    "${summary.linked} already linked, up to ${summary.remaining} not asked yet." +
                    (if (summary.interrupted) " The last pass stopped early; what finished is kept." else ""),
            )
        }
        if (identify.batchRunning) {
            items += ActionItem(
                id = "identify_stop_matches",
                title = "Stop matching",
                subtitle = "Finish the current request and keep completed matches.",
                run = { identify.stopMatching() },
            )
        } else if (summary == null || summary.remaining > 0) {
            items += AsyncActionItem(
                id = "identify_auto_find",
                title = if (summary == null || summary.matched + summary.none + summary.failed == 0) "Find matches" else "Next batch",
                subtitle = "Asks ${chosen.label} about up to ${LocalGameIdentify.BATCH_SIZE} games, one after another",
                run = { _, onStatus -> identify.findMatches(onStatus) },
            )
        }
        if (!identify.batchRunning && summary != null && summary.failed > 0) {
            items += AsyncActionItem(
                id = "identify_auto_retry",
                title = "Retry the ${summary.failed} that failed",
                subtitle = "Earlier matches are kept if it fails again",
                run = { _, onStatus -> identify.retryFailed(onStatus) },
            )
        }
        val batch = state.batch?.takeIf { it.source.key == chosen.key }
        val listed = batch?.results?.values?.filter { it.game.matches(state.filter) }.orEmpty()
        listed.take(MAX_GAME_ROWS).forEach { result ->
            items += AsyncActionItem(
                id = "identify_result_${result.game.entryId}",
                title = result.game.name,
                subtitle = when (result.outcome) {
                    LocalGameIdentify.Outcome.MATCHED -> result.matches.mapNotNull { it.title }.take(3).joinToString(" · ").ifEmpty { null }
                    LocalGameIdentify.Outcome.NONE -> "No match. Open to search or paste a link yourself"
                    LocalGameIdentify.Outcome.FAILED -> "Did not answer: ${result.error ?: "unknown"}. Open to search yourself, or retry"
                },
                value = when (result.outcome) {
                    LocalGameIdentify.Outcome.MATCHED -> "${result.matches.size} possible"
                    LocalGameIdentify.Outcome.NONE -> "None"
                    LocalGameIdentify.Outcome.FAILED -> "Failed"
                },
                run = { _, _ -> identify.review(result.game.entryId) },
            )
        }
        if (listed.size > MAX_GAME_ROWS) {
            items += TextBlockItem(id = "identify_auto_more", text = "${listed.size - MAX_GAME_ROWS} more results are kept but not listed. Narrow the games with the box below.")
        }
        return CatalogGroup(id = "identify_auto_group", title = "Find matches for many games", items = items)
    }

    private suspend fun gameGroup(identify: LocalGameIdentify, state: LocalGameIdentify.State, game: LocalGame?): CatalogGroup {
        val items = mutableListOf<CatalogItem>()
        if (game != null) {
            items += ActionItem(id = "identify_selected", title = game.name, subtitle = "The one game this will link", icon = CatalogIcon.LIBRARY)
            items += AsyncActionItem(
                id = "identify_change_game",
                title = if (state.batch != null) "Back to the list and results" else "Choose a different game",
                run = { _, _ -> identify.clearGame(); "Pick another game" },
            )
        } else {
            val games = identify.games()
            if (games == null) {
                items += TextBlockItem(id = "identify_not_read", text = "Your games have not been read yet. Nothing is waiting: press the button to look again.")
                items += AsyncActionItem(id = "identify_retry_games", title = "Scan for local games", run = { _, _ ->
                    if (identify.games() == null) "Still not read. Try again in a moment" else "Games read"
                })
            } else {
                val shown = games.filter { it.matches(state.filter) }
                items += TextInputItem(
                    id = "identify_filter",
                    title = "Filter local games",
                    subtitle = "Filter by game name or folder.",
                    value = state.filter,
                    search = true,
                    onChange = { _, text -> identify.filter(text) },
                )
                if (shown.isEmpty()) {
                    items += TextBlockItem(
                        id = "identify_none",
                        text = if (games.isEmpty()) "No game folders or files on this device yet. Add one on Add a game." else "No game matches that.",
                    )
                }
                shown.take(MAX_GAME_ROWS).forEach { local ->
                    items += AsyncActionItem(
                        id = "identify_game_${local.entryId}",
                        title = local.title,
                        subtitle = listOfNotNull(local.versions.firstOrNull(), local.part, local.path).joinToString(" · "),
                        run = { _, _ -> identify.select(local.entryId) },
                    )
                }
                if (shown.size > MAX_GAME_ROWS) {
                    items += TextBlockItem(id = "identify_more", text = "${shown.size - MAX_GAME_ROWS} more. Type in the search above to narrow the list.")
                }
            }
        }
        return CatalogGroup(id = "identify_game_group", title = "Local game", items = items)
    }

    private suspend fun sourceGroup(
        identify: LocalGameIdentify,
        state: LocalGameIdentify.State,
        available: List<UpdateSources.Source>,
    ): CatalogGroup {
        val items = mutableListOf<CatalogItem>()
        if (available.isEmpty()) {
            items += TextBlockItem(id = "identify_no_source", text = "No update source is ready. Install or allow one in Plugins, then look again.")
            items += AsyncActionItem(id = "identify_retry_sources", title = "Look for sources again", run = { _, _ ->
                if (identify.sources().isEmpty()) "Still no source" else "Sources found"
            })
        }
        available.forEach { source ->
            items += AsyncActionItem(
                id = "identify_source_${source.key}",
                title = source.label,
                value = if (state.source?.key == source.key) "Chosen" else null,
                run = { _, onStatus ->
                    val chosen = identify.chooseSource(source.key)
                    if (identify.state.source?.key != source.key) chosen else {
                        onStatus("Asking ${source.label}...")
                        identify.search()
                    }
                },
            )
        }
        return CatalogGroup(id = "identify_source_group", title = "Source", items = items)
    }

    private suspend fun candidateGroup(identify: LocalGameIdentify, state: LocalGameIdentify.State, game: LocalGame, sourceLabel: String): CatalogGroup {
        val items = mutableListOf<CatalogItem>()
        items += TextInputItem(
            id = "identify_query",
            title = "Game title and version",
            subtitle = "What $sourceLabel is asked. Only this text and the version are sent, never a folder path",
            value = state.query,
            onChange = { _, text -> identify.setQuery(text) },
        )
        items += AsyncActionItem(
            id = "identify_search",
            title = "Search $sourceLabel",
            subtitle = if (state.candidates.isEmpty()) "Nothing is linked by searching" else "Retry. The earlier matches stay until the source answers again",
            run = { _, onStatus -> onStatus("Asking $sourceLabel..."); identify.search() },
        )
        items += TextInputItem(
            id = "identify_link",
            title = "Paste a link or ID",
            subtitle = "$sourceLabel reads it and shows the record to confirm. Nothing is linked until you pick it",
            value = "",
            onChange = { _, text -> identify.resolveText(text) },
        )
        state.note?.let { items += TextBlockItem(id = "identify_note", text = it) }
        val parts = identify.partsOfSelected()
        for (candidate in state.candidates) {
            val found = candidate.found
            val name = found.title ?: "#${found.externalId}"
            val replaces = identify.replaces(found.externalId)
            items += AsyncActionItem(
                id = "identify_candidate_${found.externalId}",
                title = name,
                subtitle = listOfNotNull(found.version, found.note, found.url).joinToString(" · ").ifEmpty { null },
                value = if (candidate.fromTypedLink) "From your link" else null,
                confirmTitle = "Link $name to ${game.name} only?" +
                    (replaces?.let { " It replaces this entry's link to #$it at $sourceLabel." } ?: ""),
                confirmKeep = "Do not link",
                run = { _, onStatus ->
                    onStatus("Linking...")
                    identify.confirm(found.externalId, game.entryId, state.source?.key)
                },
            )
            // One thread for a whole series: each part keeps its own entry and its own link (docs/SPEC.md 7g).
            if (parts.size > 1) items += AsyncActionItem(
                id = "identify_candidate_all_${found.externalId}",
                title = "$name covers every part",
                subtitle = "Link it to each of the ${parts.size} parts of ${game.title}. Each part stays its own game",
                confirmTitle = "Link $name to all ${parts.size} parts of ${game.title}?" +
                    " A part that already has a different link at $sourceLabel keeps it.",
                confirmKeep = "Do not link",
                run = { _, onStatus ->
                    onStatus("Linking...")
                    identify.confirmAllParts(found.externalId, game.entryId, state.source?.key)
                },
            )
        }
        return CatalogGroup(id = "identify_candidate_group", title = "Possible matches", items = items)
    }
}
