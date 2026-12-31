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

    /** True when [filter] is empty or appears in [name] (title, version, part or path). */
    fun matches(filter: String): Boolean = filter.isEmpty() || name.contains(filter, ignoreCase = true)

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

        /**
         * Every real local entry of the one game [entryId] belongs to, when that game has several parts (seasons,
         * chapters, books): the same grouping the library itself uses ([LibraryGrouping.group]), so a source thread that
         * covers a whole series reaches each part and nothing is guessed from names here. Empty when the entry is not
         * a part of a multi-part game. Each entry (a part's versions too) stays its own row; none is merged.
         * Pure; [roots] are the games roots, as for the library.
         */
        fun partsOfSameGame(entries: List<LibraryEntry>, entryId: String, roots: Collection<String> = emptyList()): List<LocalGame> {
            val group = LibraryGrouping.group(entries, roots = roots).firstOrNull { entryId in it.entriesByPath } ?: return emptyList()
            if (group.game.segments.size < 2) return emptyList()
            val inParts = group.game.segments.flatMap { it.versions }.flatMap { it.copies }.mapTo(LinkedHashSet()) { it.path }
            if (entryId !in inParts) return emptyList()
            val local = from(inParts.mapNotNull { group.entriesByPath[it] }).associateBy { it.entryId }
            // Preserve the library grouping order (Season 2 before Season 10).
            return inParts.mapNotNull { local[it] }
        }
    }
}

/** What [LocalGameIdentify] needs from the library. An interface so every step can be tested with no plugin and no scan. */
interface IdentifyBackend {
    /** The cached games scan ([Library.backgroundScanState]); null when it has not been read yet. Reads no folder. */
    suspend fun entries(): List<LibraryEntry>?

    /** The `library.updates` providers available now. */
    suspend fun sources(): List<UpdateSources.Source>

    suspend fun matches(source: String, title: String, versions: List<String>): List<UpdateSources.Found>

    /** [matches] that throws [java.io.IOException] when the source could not be asked, so a failure is not "no match". */
    suspend fun matchesChecked(source: String, title: String, versions: List<String>): List<UpdateSources.Found>

    suspend fun resolve(source: String, text: String): UpdateSources.Found?

    /** The games roots, so grouping parts reads titles the way the library does. */
    fun roots(): Collection<String> = emptyList()

    /** The record [entryId] is linked to at [source], if any. */
    suspend fun linkedRecord(entryId: String, source: String): String?

    /** Links exactly [entryId] (no other entry) to [externalId] at [source]; why the first check failed, or null. */
    suspend fun link(entryId: String, source: String, externalId: String): String?
}

/** The one [IdentifyBackend]: the library's own calls, with no provider-specific mechanism of its own. */
class LibraryIdentifyBackend(private val library: Library, private val roots: Collection<String> = emptyList()) : IdentifyBackend {
    override fun roots(): Collection<String> = roots

    override suspend fun entries(): List<LibraryEntry>? = library.backgroundScanState(LibraryKinds.GAMES).value

    override suspend fun sources(): List<UpdateSources.Source> = library.updateSources()

    override suspend fun matches(source: String, title: String, versions: List<String>) =
        library.sourceMatches(source, title, versions)

    override suspend fun matchesChecked(source: String, title: String, versions: List<String>) =
        library.sourceMatchesChecked(source, title, versions)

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
class LocalGameIdentify(private val backend: IdentifyBackend, private val passChanged: () -> Unit = {}) {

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
        /** The automatic pass's staged results for one source; kept while one entry is reviewed. Null before a pass. */
        val batch: Batch? = null,
        /** The session token a pass writes under; a new one (see [next]) makes a pass still running write nothing. */
        val generation: Long = 0,
    )

    /** What one source said about one entry. [MATCHED] has [Result.matches], [NONE] is a clean "knows none", [FAILED] is a call that did not answer. */
    enum class Outcome { MATCHED, NONE, FAILED }

    /**
     * One entry's staged answer, keyed by its stable [LocalGame.entryId]. Staged only: nothing is linked until the
     * entry is reviewed and one candidate confirmed.
     */
    data class Result(
        val game: LocalGame,
        val outcome: Outcome,
        val matches: List<UpdateSources.Found> = emptyList(),
        val error: String? = null,
    )

    /** The automatic pass over [source]: [results] in the order asked, and the entries skipped because the source already has a link for them. */
    data class Batch(
        val source: UpdateSources.Source,
        val results: Map<String, Result> = emptyMap(),
        val linked: Set<String> = emptySet(),
        /** The last pass was cancelled or stopped before it finished; what it completed is kept. */
        val interrupted: Boolean = false,
    )

    /** What the screen shows of the pass: counts, with [remaining] the entries not yet asked about (at most; some may turn out already linked). */
    data class Summary(
        val source: UpdateSources.Source,
        val matched: Int,
        val none: Int,
        val failed: Int,
        val linked: Int,
        val remaining: Int,
        val interrupted: Boolean,
    )

    private val counter = java.util.concurrent.atomic.AtomicLong()
    private val running = java.util.concurrent.atomic.AtomicBoolean()
    private val stopRequested = java.util.concurrent.atomic.AtomicBoolean()
    val batchRunning: Boolean get() = running.get()

    /** End after the current bounded request; previously staged results remain available. */
    fun stopMatching(): String {
        if (!batchRunning) return "No matching pass is running"
        stopRequested.set(true)
        return "Stopping after the current request"
    }

    /** A fresh session token. */
    private fun next(): Long = counter.incrementAndGet()

    @Volatile
    var state: State = State()
        private set

    private fun update(change: (State) -> State) = synchronized(this) { state = change(state) }

    fun reset() = update { State(generation = next()) }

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
            if (old.game?.entryId == entryId) old
            else State(game = game, query = game.title, filter = old.filter, batch = old.batch, generation = next())
        }
        return "Selected ${game.name}"
    }

    /** Back to the list; the pass's staged results and its source stay. */
    fun clearGame() = update { State(filter = it.filter, source = it.batch?.source, batch = it.batch, generation = next()) }

    /** Picks [sourceKey] when it is still available; another source starts with no candidates. */
    suspend fun chooseSource(sourceKey: String): String {
        val source = backend.sources().firstOrNull { it.key == sourceKey } ?: run {
            update { it.copy(source = null, candidates = emptyList(), batch = null, generation = next()) }
            return "That source is no longer available"
        }
        update { old ->
            if (old.source?.key == sourceKey) old
            else old.copy(
                source = source,
                candidates = emptyList(),
                // A pass belongs to its source; another source with no game picked starts a new pass.
                batch = old.batch.takeIf { old.game != null || it?.source?.key == sourceKey },
                generation = next(),
            )
        }
        return "Chose ${source.label}"
    }

    /**
     * Drops the chosen source (and its candidates) when the provider is gone. True when it was still there.
     * Called when the screen is built, so a provider that disappears is never written to.
     */
    suspend fun checkSource(available: List<UpdateSources.Source>): Boolean {
        val chosen = state.source ?: return true
        if (available.any { it.key == chosen.key }) return true
        update { it.copy(source = null, candidates = emptyList(), batch = null, generation = next(), note = "${chosen.label} is no longer available") }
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
        update { old ->
            // The entry now has a link at this source: it leaves the staged results and is counted as linked.
            val batch = old.batch?.takeIf { it.source.key == chosen.key }?.let {
                it.copy(results = it.results - game.entryId, linked = it.linked + game.entryId)
            } ?: old.batch
            old.copy(candidates = emptyList(), note = line, batch = batch)
        }
        return line
    }

    /**
     * The entries of every part of the selected game (a source thread that covers several seasons), the selected one
     * included, in part order; empty when the selected game is not one part of several (docs/SPEC.md 7g, "One thread,
     * several parts"). Reads the cached scan only.
     */
    suspend fun partsOfSelected(): List<LocalGame> {
        val game = state.game ?: return emptyList()
        val entries = backend.entries() ?: return emptyList()
        return LocalGame.partsOfSameGame(entries, game.entryId, backend.roots())
    }

    /**
     * The person's explicit confirmation of the candidate [externalId] for every part of the selected game: the one
     * record is linked to each part's own entry, one entry at a time, so no part is merged into another or dropped.
     * An entry that already has a link at this source to a different record keeps it and is named, never replaced
     * (replacing is [confirm]'s explicit, per-entry step). The checks of [confirm] apply first.
     */
    suspend fun confirmAllParts(externalId: String, expectedEntryId: String? = null, expectedSource: String? = null): String {
        val now = state
        val game = now.game ?: return "Pick a game first"
        val chosen = now.source ?: return "Choose a source first"
        if ((expectedEntryId != null && game.entryId != expectedEntryId) ||
            (expectedSource != null && chosen.key != expectedSource)) return "The selected game or source changed. Nothing was linked"
        val candidate = now.candidates.firstOrNull { it.found.externalId == externalId }
            ?: return "That match is no longer offered. Search again"
        val parts = partsOfSelected()
        if (parts.none { it.entryId == game.entryId }) return "${game.title} is not one part of several. Nothing was linked"
        if (backend.sources().none { it.key == chosen.key }) {
            update { it.copy(source = null, candidates = emptyList()) }
            return "${chosen.label} is no longer available. Nothing was linked"
        }
        currentCoroutineContext().ensureActive()
        if (state.game?.entryId != game.entryId || state.source?.key != chosen.key ||
            state.candidates.none { it == candidate }) return "The selected game or match changed. Nothing was linked"
        val name = candidate.found.title ?: "#${candidate.found.externalId}"
        val linked = ArrayList<String>()
        val kept = ArrayList<LocalGame>()
        val failures = ArrayList<String>()
        for (part in parts) {
            currentCoroutineContext().ensureActive()
            val existing = backend.linkedRecord(part.entryId, chosen.key)
            when {
                existing == externalId -> linked += part.entryId
                existing != null -> kept += part
                else -> {
                    backend.link(part.entryId, chosen.key, externalId)?.let { failures += it }
                    linked += part.entryId
                }
            }
        }
        val line = buildString {
            append("Linked $name to ${linked.size} of ${parts.size} parts")
            if (kept.isNotEmpty()) append(". Kept their own links: ").append(kept.joinToString { it.name })
            if (failures.isNotEmpty()) append(". Checking it failed: ").append(failures.distinct().joinToString())
        }
        update { old ->
            val batch = old.batch?.takeIf { it.source.key == chosen.key }?.let {
                it.copy(results = it.results - linked.toSet(), linked = it.linked + linked)
            } ?: old.batch
            old.copy(candidates = emptyList(), note = line, batch = batch)
        }
        return line
    }

    // ---- The automatic pass (docs/SPEC.md 7g, "Identifying a local game", step 3a) ----

    /** The counts the screen shows for the pass over the games in the cache that pass the filter; null before a pass. */
    suspend fun summary(): Summary? {
        val batch = state.batch ?: return null
        val filter = state.filter
        val games = games().orEmpty().filter { it.matches(filter) }
        val shown = games.mapTo(HashSet()) { it.entryId }
        val results = batch.results.values.filter { it.game.entryId in shown }
        val seen = HashSet<String>().apply { addAll(batch.results.keys); addAll(batch.linked) }
        return Summary(
            source = batch.source,
            matched = results.count { it.outcome == Outcome.MATCHED },
            none = results.count { it.outcome == Outcome.NONE },
            failed = results.count { it.outcome == Outcome.FAILED },
            linked = batch.linked.size,
            remaining = games.count { it.entryId !in seen },
            interrupted = batch.interrupted,
        )
    }

    /**
     * One bounded pass: asks the chosen source about up to [BATCH_SIZE] more cached local entries (those passing the
     * filter that the pass has not asked about and the source has no link for), one after another, each with its
     * title and version and no path. Each answer is staged as it arrives, so a cancellation keeps what finished. Press
     * again for the next batch. Nothing is linked.
     */
    suspend fun findMatches(onStatus: (String) -> Unit = {}): String = runPass(retryFailed = false, onStatus)

    /** The same pass over the entries whose last call failed (up to [BATCH_SIZE]); earlier matches are kept if a retry fails again. */
    suspend fun retryFailed(onStatus: (String) -> Unit = {}): String = runPass(retryFailed = true, onStatus)

    private suspend fun runPass(retryFailed: Boolean, onStatus: (String) -> Unit): String {
        if (!running.compareAndSet(false, true)) return "A matching pass is already running"
        stopRequested.set(false)
        passChanged()
        try {
            return runPassImpl(retryFailed, onStatus)
        } finally {
            running.set(false)
            passChanged()
        }
    }

    private suspend fun runPassImpl(retryFailed: Boolean, onStatus: (String) -> Unit): String {
        if (state.game != null) return "Go back to the list first"
        val chosen = state.source ?: return "Choose a source first"
        val source = backend.sources().firstOrNull { it.key == chosen.key } ?: run {
            update { it.copy(source = null, candidates = emptyList(), batch = null, generation = next()) }
            return "${chosen.label} is no longer available"
        }
        val games = games() ?: return "Your games have not been read yet. Read them again, then retry"
        val filter = state.filter
        val token = next()
        update { old ->
            val batch = old.batch?.takeIf { it.source.key == source.key } ?: Batch(source)
            old.copy(generation = token, source = source, batch = batch.copy(interrupted = false))
        }
        val batch = state.batch ?: return "The results were cleared. Find matches again"
        val targets = if (retryFailed) {
            val live = games.associateBy { it.entryId }
            batch.results.values.filter { it.outcome == Outcome.FAILED }.mapNotNull { live[it.game.entryId] }.take(BATCH_SIZE)
        } else {
            val seen = HashSet<String>().apply { addAll(batch.results.keys); addAll(batch.linked) }
            val picked = ArrayList<LocalGame>()
            val alreadyLinked = ArrayList<String>()
            var inspected = 0
            for (game in games) {
                if (picked.size >= BATCH_SIZE || inspected >= MAX_INSPECT) break
                if (game.entryId in seen || !game.matches(filter)) continue
                inspected++
                currentCoroutineContext().ensureActive()
                if (backend.linkedRecord(game.entryId, source.key) != null) alreadyLinked += game.entryId else picked += game
            }
            if (alreadyLinked.isNotEmpty()) update { old ->
                if (old.generation != token) old else old.copy(batch = old.batch?.let { it.copy(linked = it.linked + alreadyLinked) })
            }
            picked
        }
        if (targets.isEmpty()) {
            val line = if (retryFailed) "No failed entry to retry" else "Nothing more to ask ${source.label} about"
            return line
        }
        var asked = 0
        var failuresInARow = 0
        try {
            for (game in targets) {
                currentCoroutineContext().ensureActive()
                if (state.generation != token) return "Stopped. ${asked} of ${targets.size} asked; what finished is kept"
                if (stopRequested.get()) {
                    update { old -> if (old.generation != token) old else old.copy(batch = old.batch?.copy(interrupted = true)) }
                    return "Stopped after $asked of ${targets.size}. Completed matches are kept"
                }
                onStatus("Asking ${source.label} ${asked + 1}/${targets.size}...")
                val result = ask(source, game)
                asked++
                failuresInARow = if (result.outcome == Outcome.FAILED) failuresInARow + 1 else 0
                stage(token, result)
                if (failuresInARow >= MAX_FAILURES_IN_A_ROW) {
                    update { old -> if (old.generation != token) old else old.copy(batch = old.batch?.copy(interrupted = true)) }
                    return "${source.label} is not answering ($failuresInARow in a row). Stopped after $asked of ${targets.size}; retry the failed ones later"
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            update { old -> if (old.generation != token) old else old.copy(batch = old.batch?.copy(interrupted = true)) }
            throw e
        }
        return "Asked ${source.label} about $asked ${if (asked == 1) "game" else "games"}. Nothing is linked until you review one"
    }

    /** One call under its own budget: title and versions only. A failure or a timeout is [Outcome.FAILED], never [Outcome.NONE]. */
    private suspend fun ask(source: UpdateSources.Source, game: LocalGame): Result = try {
        val found = kotlinx.coroutines.withTimeout(ENTRY_TIMEOUT_MS) { backend.matchesChecked(source.key, game.title, game.versions) }
        if (found.isEmpty()) Result(game, Outcome.NONE) else Result(game, Outcome.MATCHED, found)
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        Result(game, Outcome.FAILED, error = "${source.label} did not answer in time")
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Result(game, Outcome.FAILED, error = e.message ?: "${source.label} did not answer")
    }

    /**
     * Writes [result] only under [token]. A retry asks only entries that failed, so a failed retry never replaces a
     * staged match: every other entry's result, and this one's error, stay as they were.
     */
    private fun stage(token: Long, result: Result) = update { old ->
        val batch = old.batch
        if (old.generation != token || batch == null) old
        else old.copy(batch = batch.copy(results = batch.results + (result.game.entryId to result)))
    }

    /**
     * Opens one staged entry for review: revalidates that it is still in the library and the source still available,
     * then makes it the selected game with its staged candidates, to confirm one with [confirm] or to search or paste by
     * hand. Allowed for any outcome, so a no match or a failure leads to the manual fallback. Links nothing.
     */
    suspend fun review(entryId: String): String {
        val batch = state.batch ?: return "No results to review. Find matches first"
        val staged = batch.results[entryId] ?: return "That game is not in the results"
        val game = games()?.firstOrNull { it.entryId == entryId } ?: return "${staged.game.title} is no longer in the library"
        val source = backend.sources().firstOrNull { it.key == batch.source.key } ?: run {
            update { it.copy(source = null, candidates = emptyList(), batch = null, generation = next()) }
            return "${batch.source.label} is no longer available"
        }
        val candidates = staged.matches.map { Candidate(it, false) }
        val line = when (staged.outcome) {
            Outcome.MATCHED -> "${candidates.size} possible ${if (candidates.size == 1) "match" else "matches"} from ${source.label}. Nothing is linked until you pick one"
            Outcome.NONE -> "${source.label} offered no match. Search by hand or paste a link"
            Outcome.FAILED -> "${source.label} did not answer for this game. Search by hand or paste a link"
        }
        update { old ->
            State(game = game, source = source, query = game.title, candidates = candidates, note = line,
                filter = old.filter, batch = old.batch, generation = next())
        }
        return line
    }

    companion object {
        /** Entries one pass asks about. */
        const val BATCH_SIZE = 20

        /** Entries one pass looks at to find [BATCH_SIZE] unlinked ones; the rest wait for the next pass. */
        const val MAX_INSPECT = 500

        /** One entry's budget: the plugin's own quick-call budget (15 s) plus a margin. */
        const val ENTRY_TIMEOUT_MS = 20_000L

        /** A source that fails this many entries in a row is not answering: the pass stops rather than wait out the rest. */
        const val MAX_FAILURES_IN_A_ROW = 3
    }
}
