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

    @Volatile
    private var session: LocalGameIdentify? = null

    private fun session(context: Context): LocalGameIdentify =
        session ?: synchronized(this) {
            session ?: LocalGameIdentify(LibraryIdentifyBackend(LibraryCore.library(context))).also { session = it }
        }

    fun screen() = CatalogScreen(
        id = ID,
        title = "Identify a local game",
        subtitle = "Ask a source about one game already on this device",
        groups = { context -> groups(session(context)) },
        indexGroups = { emptyList() },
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
            add(gameGroup(identify, state, game))
            if (game != null) {
                add(sourceGroup(identify, state, available))
                state.source?.let { add(candidateGroup(identify, state, game, it.label)) }
            }
        }
    }

    private suspend fun gameGroup(identify: LocalGameIdentify, state: LocalGameIdentify.State, game: LocalGame?): CatalogGroup {
        val items = mutableListOf<CatalogItem>()
        if (game != null) {
            items += ActionItem(id = "identify_selected", title = game.name, subtitle = "The one game this will link", icon = CatalogIcon.LIBRARY)
            items += AsyncActionItem(
                id = "identify_change_game",
                title = "Choose a different game",
                run = { _, _ -> identify.clearGame(); "Pick another game" },
            )
        } else {
            val games = identify.games()
            if (games == null) {
                items += TextBlockItem(id = "identify_not_read", text = "Your games have not been read yet. Nothing is waiting: press the button to look again.")
                items += AsyncActionItem(id = "identify_retry_games", title = "Read my games again", run = { _, _ ->
                    if (identify.games() == null) "Still not read. Try again in a moment" else "Games read"
                })
            } else {
                val shown = games.filter { it.matches(state.filter) }
                items += TextInputItem(
                    id = "identify_filter",
                    title = "Find a game here",
                    subtitle = "Narrows the list by name or folder",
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
            title = "Search for",
            subtitle = "What $sourceLabel is asked. Only this text and the version are sent, never a folder path",
            value = state.query,
            onChange = { _, text -> identify.setQuery(text) },
        )
        items += AsyncActionItem(
            id = "identify_search",
            title = "Search $sourceLabel",
            subtitle = if (state.candidates.isEmpty()) "Nothing is linked by searching" else "Press again to retry; what is shown stays until an answer replaces it",
            run = { _, onStatus -> onStatus("Asking $sourceLabel..."); identify.search() },
        )
        items += TextInputItem(
            id = "identify_link",
            title = "Or paste a link or id",
            subtitle = "$sourceLabel reads it and shows the record to confirm. Nothing is linked until you pick it",
            value = "",
            onChange = { _, text -> identify.resolveText(text) },
        )
        state.note?.let { items += TextBlockItem(id = "identify_note", text = it) }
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
        }
        return CatalogGroup(id = "identify_candidate_group", title = "Possible matches", items = items)
    }

    private fun LocalGame.matches(filter: String): Boolean =
        filter.isEmpty() || name.contains(filter, ignoreCase = true)
}
