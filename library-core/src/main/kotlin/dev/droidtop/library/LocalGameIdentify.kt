package dev.droidtop.library

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * One real local game folder or file the person can ask a source about (docs/SPEC.md 7g, "Identifying a local game").
 * It is one concrete library entry, never a grouped game: two parts or versions of one title are two of these.
 * [path] is shown to the person and never sent to a source.
 */
data class LocalGame(
    val entryId: String,
    /** What a source is asked: the entry's title. */
    val title: String,
    /** The versions this entry's folder or files name; what a source is asked beside [title]. */
    val versions: List<String>,
    val path: String,
    /** The part of a game this entry is ("Week 2"), when its folder says so. */
    val part: String?,
) {
    /** The name that tells entries with one title apart: title, version, part, and the path they sit at. */
    val name: String
        get() = buildString {
            append(title)
            versions.firstOrNull()?.let { append(" ").append(it) }
            part?.let { append(" · ").append(it) }
            append(" · ").append(path)
        }

    companion object {
        /**
         * The real local entries among [entries] (those with a [groupingPath], not a store row, an app or a game
         * the scan no longer finds), by name then path. Pure.
         */
        fun from(entries: List<LibraryEntry>): List<LocalGame> = entries.mapNotNull { entry ->
            val path = entry.groupingPath() ?: return@mapNotNull null
            if (entry.missing || entry.hidden) return@mapNotNull null
            val derived = GameNaming.derive(path)
            LocalGame(
                entryId = entry.id,
                title = entry.title,
                versions = listOf(derived.version.ifBlank { entry.filesVersion.orEmpty() }).filter { it.isNotBlank() },
                path = path,
                part = derived.segment?.let(GameNaming::partLabel),
            )
        }.distinctBy { it.entryId }.sortedWith(compareBy({ it.title.lowercase() }, { it.path }))
    }
}

/** What [LocalGameIdentify] needs from the library. An interface so every step can be tested with no plugin and no scan. */
interface IdentifyBackend {
    /** The cached games scan ([Library.backgroundScanState]); null when it has not been read yet. Reads no folder. */
    suspend fun entries(): List<LibraryEntry>?

    /** The `library.updates` providers available now. */
    suspend fun sources(): List<UpdateSources.Source>

    suspend fun matches(source: String, title: String, versions: List<String>): List<UpdateSources.Found>

    suspend fun resolve(source: String, text: String): UpdateSources.Found?

    /** The record [entryId] is linked to at [source], if any. */
    suspend fun linkedRecord(entryId: String, source: String): String?

    /** Links exactly [entryId] (no other entry) to [externalId] at [source]; why the first check failed, or null. */
    suspend fun link(entryId: String, source: String, externalId: String): String?
}

/** The one [IdentifyBackend]: the library's own calls, with no provider-specific mechanism of its own. */
class LibraryIdentifyBackend(private val library: Library) : IdentifyBackend {
    override suspend fun entries(): List<LibraryEntry>? = library.backgroundScanState(LibraryKinds.GAMES).value

    override suspend fun sources(): List<UpdateSources.Source> = library.updateSources()

    override suspend fun matches(source: String, title: String, versions: List<String>) =
        library.sourceMatches(source, title, versions)

    override suspend fun resolve(source: String, text: String) = library.resolveSourceText(source, text)

    override suspend fun linkedRecord(entryId: String, source: String): String? =
        library.gameLinks(listOf(entryId))?.sources?.firstOrNull { it.source == source }?.externalId

    override suspend fun link(entryId: String, source: String, externalId: String): String? =
        library.linkSource(listOf(entryId), source, externalId)
}

/**
 * The person's choice of one local game, one source and one candidate record (docs/SPEC.md 7g, "Identifying a local
 * game"). Nothing here scans, merges or links by itself: a search or a typed link only produces candidates, and
 * a link is written by [confirm] alone, for the one selected entry, after the person picked that candidate.
 * Query and candidates survive a retry; [reset] clears them when the screen is left.
 */
class LocalGameIdentify(private val backend: IdentifyBackend) {

    data class Candidate(val found: UpdateSources.Found, val fromTypedLink: Boolean)

    data class State(
        val game: LocalGame? = null,
        val source: UpdateSources.Source? = null,
        val query: String = "",
        val candidates: List<Candidate> = emptyList(),
        /** What the last step said, shown on the screen. */
        val note: String? = null,
        /** The filter typed over the game list. */
        val filter: String = "",
    )

    @Volatile
    var state: State = State()
        private set

    private fun update(change: (State) -> State) = synchronized(this) { state = change(state) }

    fun reset() = update { State() }

    fun filter(text: String) = update { it.copy(filter = text.trim()) }

    fun setQuery(text: String) = update { it.copy(query = text.trim().ifEmpty { it.game?.title.orEmpty() }) }

    /** The providers available now, for the screen to list (and to notice one that went away: [checkSource]). */
    suspend fun sources(): List<UpdateSources.Source> = backend.sources()

    /** The local games in the cache now, or null when the cache has not been read (the screen offers an explicit retry). */
    suspend fun games(): List<LocalGame>? = backend.entries()?.let(LocalGame::from)

    /** Picks [entryId]. Choosing the same entry again keeps the query and candidates; another one starts clean. */
    suspend fun select(entryId: String): String {
        val game = games()?.firstOrNull { it.entryId == entryId } ?: return "That game is no longer in the library"
        update { old ->
            if (old.game?.entryId == entryId) old else State(game = game, query = game.title, filter = old.filter)
        }
        return "Selected ${game.name}"
    }

    fun clearGame() = update { State(filter = it.filter) }

    /** Picks [sourceKey] when it is still available; another source starts with no candidates. */
    suspend fun chooseSource(sourceKey: String): String {
        val source = backend.sources().firstOrNull { it.key == sourceKey } ?: run {
            update { it.copy(source = null, candidates = emptyList()) }
            return "That source is no longer available"
        }
        update { old -> if (old.source?.key == sourceKey) old else old.copy(source = source, candidates = emptyList()) }
        return "Chose ${source.label}"
    }

    /**
     * Drops the chosen source (and its candidates) when the provider is gone. True when it was still there.
     * Called when the screen is built, so a provider that disappears is never written to.
     */
    suspend fun checkSource(available: List<UpdateSources.Source>): Boolean {
        val chosen = state.source ?: return true
        if (available.any { it.key == chosen.key }) return true
        update { it.copy(source = null, candidates = emptyList(), note = "${chosen.label} is no longer available") }
        return false
    }

    /**
     * Asks the chosen source for records that may be the selected entry, with its title (or the edited query) and
     * versions; no path. The answer replaces the candidates; an empty answer keeps the previous ones for the same
     * query, because a source that did not answer cannot be told from one that knows none.
     */
    suspend fun search(): String {
        val now = state
        val game = now.game ?: return "Pick a game first"
        val chosen = now.source ?: return "Choose a source first"
        val source = backend.sources().firstOrNull { it.key == chosen.key } ?: run {
            update { it.copy(source = null, candidates = emptyList()) }
            return "${chosen.label} is no longer available"
        }
        val query = now.query.ifBlank { game.title }
        val found = backend.matches(source.key, query, game.versions)
        currentCoroutineContext().ensureActive()
        if (found.isEmpty()) {
            val kept = now.candidates.count { !it.fromTypedLink }
            val line = if (kept > 0) "${source.label} gave nothing this time, or did not answer. Your earlier matches are kept; press again to retry"
            else "${source.label} offered no match for \"$query\", or did not answer. Press again to retry, or change the search"
            update { it.copy(note = line) }
            return line
        }
        val line = "${found.size} possible ${if (found.size == 1) "match" else "matches"} from ${source.label}. Nothing is linked until you pick one"
        update { old ->
            // Only the entry and source that were asked: a screen change meanwhile drops the answer.
            if (old.game?.entryId != game.entryId || old.source?.key != source.key) old
            else old.copy(candidates = found.map { Candidate(it, false) }, note = line)
        }
        return line
    }

    /** A pasted link or id, resolved by the source into one candidate to confirm; it never links. */
    suspend fun resolveText(text: String): String {
        val now = state
        val game = now.game ?: return "Pick a game first"
        val chosen = now.source ?: return "Choose a source first"
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return "Type a link or id"
        val source = backend.sources().firstOrNull { it.key == chosen.key } ?: return "${chosen.label} is no longer available"
        val found = backend.resolve(source.key, trimmed)
        currentCoroutineContext().ensureActive()
        val line = if (found == null) "${source.label} does not know that link" + (source.hint?.let { ": $it" } ?: "")
        else "${source.label} named ${found.title ?: "#${found.externalId}"}. Nothing is linked until you pick it"
        update { old ->
            if (old.game?.entryId != game.entryId || old.source?.key != source.key) old
            else if (found == null) old.copy(note = line)
            else old.copy(
                candidates = listOf(Candidate(found, true)) + old.candidates.filter { it.found.externalId != found.externalId },
                note = line,
            )
        }
        return line
    }

    /** What confirming [externalId] would replace: the record the selected entry already has at the chosen source, if another. */
    suspend fun replaces(externalId: String): String? {
        val now = state
        val game = now.game ?: return null
        val source = now.source ?: return null
        return backend.linkedRecord(game.entryId, source.key)?.takeIf { it != externalId }
    }

    /**
     * The person's explicit confirmation of the candidate [externalId]: links the selected entry, and only it. Nothing is
     * written when the entry left the library, the provider is gone, the record is not one of the shown candidates, or the
     * work was cancelled first.
     */
    suspend fun confirm(externalId: String, expectedEntryId: String? = null, expectedSource: String? = null): String {
        val now = state
        val game = now.game ?: return "Pick a game first"
        val chosen = now.source ?: return "Choose a source first"
        if ((expectedEntryId != null && game.entryId != expectedEntryId) ||
            (expectedSource != null && chosen.key != expectedSource)) return "The selected game or source changed. Nothing was linked"
        val candidate = now.candidates.firstOrNull { it.found.externalId == externalId }
            ?: return "That match is no longer offered. Search again"
        if (games()?.any { it.entryId == game.entryId } != true) return "${game.title} is no longer in the library. Nothing was linked"
        if (backend.sources().none { it.key == chosen.key }) {
            update { it.copy(source = null, candidates = emptyList()) }
            return "${chosen.label} is no longer available. Nothing was linked"
        }
        currentCoroutineContext().ensureActive()
        if (state.game?.entryId != game.entryId || state.source?.key != chosen.key ||
            state.candidates.none { it == candidate }) return "The selected game or match changed. Nothing was linked"
        val name = candidate.found.title ?: "#${candidate.found.externalId}"
        val failure = backend.link(game.entryId, chosen.key, candidate.found.externalId)
        val line = if (failure != null) "Linked $name to ${game.name}, but checking it failed: $failure" else "Linked $name to ${game.name}"
        update { it.copy(candidates = emptyList(), note = line) }
        return line
    }
}
