package dev.droidtop.library.integrations

import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.LibraryEntryKind
import dev.droidtop.library.SourceKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ranking, merging and streaming of the one search (docs/SPEC.md 12a
 * "One search"), against fake sources so no plugin connection is needed.
 */
class UnifiedSearchTest {

    private fun result(id: String, title: String = id) = AcquireContentResult(
        id = id, title = title, subtitle = null, sizeLabel = null, platform = null,
        artUrl = null, raw = "{}",
    )

    private fun source(
        id: String,
        delayMs: Long = 0,
        throws: Boolean = false,
        results: List<AcquireContentResult> = emptyList(),
        recordNamespace: String? = null,
    ): GameSourceProvider = object : GameSourceProvider {
        override val id = id
        override val label = id.uppercase()
        override fun recordKey(result: AcquireContentResult): SourceKey? =
            recordNamespace?.let { namespace -> result.id.takeIf { it.isNotBlank() }?.let { SourceKey(namespace, it) } }
        override fun detailScreen(result: AcquireContentResult, systemId: String?, systemName: String?, destination: java.io.File?) =
            dev.droidtop.library.settings.CatalogScreen("fake_detail", result.title, groups = { emptyList() })
        override suspend fun search(context: android.content.Context, query: String, platform: String?): Result<List<AcquireContentResult>> {
            delay(delayMs)
            if (throws) error("$id failed")
            return Result.success(results)
        }
    }

    private fun local(kind: SearchRowKind, title: String) = LocalSearchRow(title, kind, title) {}

    private fun run(
        query: String,
        local: List<LocalSearchRow> = emptyList(),
        sources: List<GameSourceProvider> = emptyList(),
        carry: List<SourceHit> = emptyList(),
        timeoutMs: Long = 2_000,
        keep: (AcquireContentResult) -> Boolean = { true },
    ): Flow<UnifiedState> = UnifiedSearch.stream(
        query = query,
        local = { local },
        carry = carry,
        keep = keep,
        debounceMs = 0,
        timeoutMs = timeoutMs,
        loadSources = { sources to emptyList() },
        fetch = { it.search(android.content.ContextWrapper(null), query, null) },
    )

    @Test
    fun `match quality ranks before kind and before source`() {
        assertEquals(SearchRank.EXACT, SearchRank.score("Sonic", "sonic"))
        assertEquals(SearchRank.PREFIX, SearchRank.score("Sonic Mania", "sonic"))
        assertEquals(SearchRank.WORD, SearchRank.score("Super Sonic Racing", "sonic"))
        assertEquals(SearchRank.WORD, SearchRank.score("Mega Man X", "man x"))
        assertEquals(SearchRank.CONTAINS, SearchRank.score("Ultrasonic", "sonic"))
        assertEquals(SearchRank.OTHER, SearchRank.score("Tetris", "sonic"))
    }

    @Test
    fun `a source exact match outranks a device substring match, and ties go to the device`() {
        val s = source("s")
        val hits = listOf(
            SourceHit(s, result("1", "Sonic")),
            SourceHit(s, result("2", "Sonic Mania")),
        )
        val rows = UnifiedSearch.rank(
            "sonic",
            listOf(local(SearchRowKind.GAME, "Ultrasonic"), local(SearchRowKind.GAME, "Sonic"), local(SearchRowKind.APP, "Sonic")),
            listOf(SourceOutcome(s, hits.map { it.result })),
            emptyList(),
            listOf(s),
        )
        // The library's Sonic and the source's Sonic are one game: one row, the device's in front (docs/SPEC.md 12a).
        assertEquals(
            listOf("APP:Sonic", "GAME:Sonic", "SOURCE:Sonic Mania", "GAME:Ultrasonic"),
            rows.map { "${it.kind}:${it.title}" },
        )
        assertEquals(listOf("GAME:Sonic", "SOURCE:Sonic"), rows[1].choices.map { "${it.kind}:${it.title}" })
    }

    @Test
    fun `a source keeps its own order for rows that tie and is capped`() {
        val s = source("s")
        val many = (1..25).map { result("r$it", "Sonic $it") }
        val rows = UnifiedSearch.rank("sonic", emptyList(), listOf(SourceOutcome(s, many)), emptyList(), listOf(s))
        assertEquals(UnifiedSearch.MAX_ROWS_PER_SOURCE, rows.size)
        assertEquals((1..UnifiedSearch.MAX_ROWS_PER_SOURCE).map { "r$it" }, rows.map { it.hit!!.result.id })
    }

    @Test
    fun `two sources tie in the order they were asked, as the places of one row`() {
        val a = source("a")
        val b = source("b")
        val rows = UnifiedSearch.rank(
            "x", emptyList(),
            listOf(SourceOutcome(b, listOf(result("b1", "X"))), SourceOutcome(a, listOf(result("a1", "X")))),
            emptyList(), listOf(a, b),
        )
        assertEquals(listOf("a1", "b1"), rows.single().choices.map { it.hit!!.result.id })
    }

    @Test
    fun `the device's rows are emitted before any source answers, then each source joins as it answers`() = runBlocking {
        val fast = source("fast", results = listOf(result("f", "Sonic Fast")))
        val slow = source("slow", delayMs = 150, results = listOf(result("s", "Sonic Slow")))
        val states = run("sonic", local = listOf(local(SearchRowKind.GAME, "Sonic")), sources = listOf(fast, slow)).toList()
        assertEquals(listOf("Sonic"), states.first().rows.map { it.title })
        assertFalse(states.first().settled)
        val withFastOnly = states.first { s -> s.sourceHits.any { it.source.id == "fast" } && s.sourceHits.none { it.source.id == "slow" } }
        assertFalse(withFastOnly.settled)
        assertTrue(withFastOnly.sources.first { it.source.id == "slow" }.pending)
        val last = states.last()
        assertTrue(last.settled)
        assertEquals(listOf("Sonic", "Sonic Fast", "Sonic Slow"), last.rows.map { it.title })
    }

    @Test
    fun `a failing or hung source is reported and never stops the others`() = runBlocking {
        val ok = source("ok", results = listOf(result("o", "Sonic OK")))
        val broken = source("broken", throws = true)
        val hung = source("hung", delayMs = 5_000)
        val last = run("sonic", sources = listOf(ok, broken, hung), timeoutMs = 60).toList().last()
        assertTrue(last.settled)
        assertEquals(listOf("Sonic OK"), last.rows.map { it.title })
        assertEquals("broken failed", last.sources.first { it.source.id == "broken" }.failure)
        assertTrue(last.sources.first { it.source.id == "hung" }.failure != null)
    }

    /** mytop-project/tracker#848: a source is started first, on its own bound, so a slow start is not spent out of its search. */
    private fun runWarm(source: GameSourceProvider, warm: suspend (GameSourceProvider) -> String?, timeoutMs: Long, loadTimeoutMs: Long) =
        UnifiedSearch.stream(
            query = "sonic",
            local = { emptyList() },
            debounceMs = 0,
            timeoutMs = timeoutMs,
            loadSources = { listOf(source) to emptyList() },
            fetch = { it.search(android.content.ContextWrapper(null), "sonic", null) },
            warm = warm,
            loadTimeoutMs = loadTimeoutMs,
        )

    @Test
    fun `a slow start is not taken out of the search's budget, and the row says it is starting`() = runBlocking {
        val s = source("cold", delayMs = 20, results = listOf(result("r", "Sonic")))
        // Starting takes longer than the whole search budget: before, that was "did not answer in time".
        val states = runWarm(s, warm = { delay(150); null }, timeoutMs = 100, loadTimeoutMs = 2_000).toList()
        assertTrue(states.any { st -> st.sources.any { it.starting } })
        val last = states.last()
        assertTrue(last.settled)
        assertEquals(null, last.sources.single().failure)
        assertEquals(listOf("Sonic"), last.rows.map { it.title })
    }

    @Test
    fun `a source that does not start says why, and one that never starts is bounded`() = runBlocking {
        val s = source("s", results = listOf(result("r", "Sonic")))
        val refused = runWarm(s, warm = { "its protection did not start" }, timeoutMs = 100, loadTimeoutMs = 2_000).toList().last()
        assertTrue(refused.settled)
        assertTrue(refused.rows.isEmpty())
        assertTrue(refused.sources.single().failure!!.isNotBlank())
        val stuck = runWarm(s, warm = { delay(10_000); null }, timeoutMs = 100, loadTimeoutMs = 50).toList().last()
        assertTrue(stuck.settled)
        assertTrue(stuck.sources.single().failure!!.isNotBlank())
        assertTrue(stuck.rows.isEmpty())
    }

    @Test
    fun `a blank query is an empty settled state and asks nothing`() = runBlocking {
        var asked = false
        val state = UnifiedSearch.stream(
            query = "  ", local = { asked = true; emptyList() }, debounceMs = 0,
            loadSources = { asked = true; emptyList<GameSourceProvider>() to emptyList() },
            fetch = { asked = true; Result.success(emptyList()) },
        ).first()
        assertTrue(state.settled)
        assertTrue(state.rows.isEmpty())
        assertFalse(asked)
    }

    @Test
    fun `a surface can drop the results it has no use for`() = runBlocking {
        val s = source("s", results = listOf(result("pc1", "Sonic PC").copy(platform = "Windows"), result("psp1", "Sonic PSP").copy(platform = "PSP")))
        val last = run("sonic", sources = listOf(s), keep = { it.platform != "PSP" }).toList().last()
        assertEquals(listOf("pc1"), last.rows.map { it.hit!!.result.id })
    }

    @Test
    fun `no source installed settles with the device's rows alone`() = runBlocking {
        val last = run("sonic", local = listOf(local(SearchRowKind.APP, "Sonic Browser"))).toList().last()
        assertTrue(last.settled)
        assertEquals(listOf("Sonic Browser"), last.rows.map { it.title })
    }

    @Test
    fun `the previous query's source rows stay until their source answers`() = runBlocking {
        val s = source("s", delayMs = 100, results = listOf(result("new", "Sonic Mania")))
        val old = SourceHit(s, result("old", "Sonic"))
        val unrelated = SourceHit(s, result("gone", "Tetris"))
        val states = run("sonic m", sources = listOf(s), carry = listOf(old, unrelated)).toList()
        // "Sonic" does not contain "sonic m", so it is not carried; neither is the unrelated one.
        assertTrue(states.first().sourceHits.isEmpty())
        val carried = run("sonic", sources = listOf(s), carry = listOf(old, unrelated)).toList()
        assertEquals(listOf("old"), carried.first().sourceHits.map { it.result.id })
        assertEquals(listOf("new"), carried.last().sourceHits.map { it.result.id })
    }

    @Test
    fun `cancelling the collector stops a slow source`() = runBlocking {
        var finished = false
        val slow = object : GameSourceProvider by source("slow") {
            override suspend fun search(context: android.content.Context, query: String, platform: String?): Result<List<AcquireContentResult>> {
                delay(10_000)
                finished = true
                return Result.success(emptyList())
            }
        }
        try {
            withTimeout(200) { run("sonic", sources = listOf(slow)).toList() }
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
        }
        delay(50)
        assertFalse(finished)
    }

    @Test
    fun `same title yields three independent results and only linked PC choices group`() {
        val first = source("first", recordNamespace = "first")
        val second = source("second", recordNamespace = "second")
        val other = source("other")
        val pc = LibraryEntry("pc-game", "Echo Harbor", LibraryEntryKind.WINE_PROFILE,
            sourceKeys = setOf(SourceKey("first", "10"), SourceKey("second", "20")))
        val retro = LibraryEntry("retro-game", pc.title, LibraryEntryKind.CONSOLE_ROM, systemId = "snes")
        val local = listOf(LocalSearchRow.game(pc, "Installed") {}, LocalSearchRow.game(retro, "SNES") {})
        val outcomes = listOf(
            SourceOutcome(first, listOf(result("10", pc.title).copy(platform = "windows"))),
            SourceOutcome(second, listOf(result("20", pc.title).copy(platform = "PC"))),
            SourceOutcome(other, listOf(result("30", pc.title).copy(platform = "windows"))),
        )
        val sources = listOf(first, second, other)
        val before = UnifiedSearch.rank(pc.title, local, emptyList(), emptyList(), sources)
        val partial = UnifiedSearch.rank(pc.title, local, outcomes.take(1), emptyList(), sources)
        val rows = UnifiedSearch.rank(pc.title, local, outcomes, emptyList(), sources)
        assertEquals(listOf("pc-game", "retro-game", "other/30"), rows.map { it.key })
        assertEquals(listOf("pc-game", "first/10", "second/20"), rows.first().choices.map { it.key })
        assertEquals("Installed · FIRST · SECOND", rows.first().detail)
        assertFalse(rows.first().isNew)
        assertTrue(rows.last().isNew)
        assertTrue(rows.drop(1).all { it.choices.size == 1 })
        assertEquals(before.first().key, partial.first().key)
        assertEquals(before.first().key, rows.first().key)
        assertEquals(before.first().kind, rows.first().kind)
        val state = UnifiedState(pc.title, rows, emptyList(), emptyList(), settled = true)
        assertEquals(listOf("10", "20", "30"), state.sourceHits.map { it.result.id })
    }

    @Test
    fun `a better ranked source moves the group without changing its selection identity`() {
        val provider = source("first", recordNamespace = "first")
        val game = LibraryEntry("local", "Echo Harbor Deluxe", LibraryEntryKind.WINE_PROFILE,
            sourceKeys = setOf(SourceKey("first", "10")))
        val local = listOf(local(SearchRowKind.APP, "Echo"), local(SearchRowKind.APP, "Echo Other"),
            LocalSearchRow.game(game, "Installed") {})
        val before = UnifiedSearch.rank("Echo", local, emptyList(), emptyList(), listOf(provider))
        val outcomes = listOf(SourceOutcome(provider, listOf(result("10", "Echo"))))
        val after = UnifiedSearch.rank("Echo", local, outcomes, emptyList(), listOf(provider))
        assertEquals(listOf("Echo", "Echo Other", "local"), before.map { it.key })
        // The exact app match still wins its kind tie. The source supplies the group's better score.
        assertEquals(listOf("Echo", "local", "Echo Other"), after.map { it.key })
        assertEquals(SearchRank.EXACT, after[1].score)
        assertEquals(before.last().kind, after[1].kind)
        assertEquals(listOf("first/10", "local"), after[1].choices.map { it.key })
    }

    @Test
    fun `an explicit record link cannot hide a different known platform`() {
        val provider = source("first", recordNamespace = "first")
        val game = LibraryEntry("pc-game", "Echo Harbor", LibraryEntryKind.WINE_PROFILE,
            sourceKeys = setOf(SourceKey("first", "10")))
        val rows = UnifiedSearch.rank(game.title, listOf(LocalSearchRow.game(game, "Installed") {}),
            listOf(SourceOutcome(provider, listOf(result("10", game.title).copy(platform = "snes")))),
            emptyList(), listOf(provider))
        assertEquals(listOf("pc-game", "first/10"), rows.map { it.key })
        assertTrue(rows.all { it.choices.size == 1 })
    }

    @Test
    fun `a source link claimed by two library rows leaves all choices separate`() {
        val provider = source("first", recordNamespace = "first")
        val game = LibraryEntry("pc-one", "Echo Harbor", LibraryEntryKind.WINE_PROFILE,
            sourceKeys = setOf(SourceKey("first", "10")))
        val local = listOf(
            LocalSearchRow.game(game, "Installed") {},
            LocalSearchRow.game(game.copy(id = "pc-two"), "Installed") {},
        )
        val rows = UnifiedSearch.rank(game.title, local,
            listOf(SourceOutcome(provider, listOf(result("10", game.title)))), emptyList(), listOf(provider))
        assertEquals(listOf("pc-one", "pc-two", "first/10"), rows.map { it.key })
        assertTrue(rows.all { it.choices.size == 1 })
    }

    @Test
    fun `missing identity and utility rows keep their own results even with an identical title`() {
        val title = "Echo Harbor"
        val provider = source("first", recordNamespace = "first")
        val rows = UnifiedSearch.rank(
            title,
            listOf(
                LocalSearchRow("app", SearchRowKind.APP, title) {},
                LocalSearchRow("game", SearchRowKind.GAME, title) {},
                LocalSearchRow("system:echo", SearchRowKind.GAME, title) {},
                LocalSearchRow("calc", SearchRowKind.CALC, title) {},
                LocalSearchRow("web", SearchRowKind.WEB, title) {},
            ),
            listOf(SourceOutcome(provider, listOf(result("10", title), result("20", title)))),
            emptyList(),
            listOf(provider),
        )
        assertEquals(listOf("calc", "app", "game", "system:echo", "first/10", "first/20", "web"), rows.map { it.key })
        assertTrue(rows.all { it.choices.size == 1 })
    }

    @Test
    fun `a source the person turned off is not asked, and is listed as off`() = runBlocking {
        val on = source("on", results = listOf(result("o", "Sonic On")))
        val off = source("off", results = listOf(result("x", "Sonic Off")))
        val last = UnifiedSearch.stream(
            query = "sonic", local = { emptyList() }, debounceMs = 0, timeoutMs = 2_000,
            loadSources = { listOf(on, off) to emptyList() },
            fetch = { it.search(android.content.ContextWrapper(null), "sonic", null) },
            isOff = { it.id == "off" },
        ).toList().last()
        assertEquals(listOf("Sonic On"), last.rows.map { it.title })
        assertEquals(listOf("on"), last.sources.map { it.source.id })
        assertEquals(listOf("off"), last.off.map { it.id })
    }

    @Test
    fun `with no query, featured sources take turns and unverified same-title results stay separate`() = runBlocking {
        val a = source("a")
        val b = source("b")
        val features = mapOf(
            "a" to listOf(result("a1", "Alpha"), result("a2", "Shared Game")),
            "b" to listOf(result("b1", "Beta"), result("b2", "Shared Game")),
        )
        val last = UnifiedSearch.stream(
            query = "", local = { listOf(local(SearchRowKind.GAME, "Not asked")) }, debounceMs = 0, timeoutMs = 2_000,
            loadSources = { listOf(a, b) to emptyList() },
            fetch = { error("a search is not asked with no query") },
            featured = { Result.success(features.getValue(it.id)) },
        ).toList().last()
        assertTrue(last.featured)
        assertTrue(last.settled)
        assertEquals(listOf("Alpha", "Beta", "Shared Game", "Shared Game"), last.rows.map { it.title })
        assertEquals(listOf("a/a1", "b/b1", "a/a2", "b/b2"), last.rows.map { it.key })
    }

    @Test
    fun `with no query and no featured asked, the search is empty`() = runBlocking {
        val last = run("", sources = listOf(source("s", results = listOf(result("r", "R"))))).toList().last()
        assertTrue(last.rows.isEmpty())
        assertFalse(last.featured)
    }

    @Test
    fun `the filter keeps the sources turned off, so a new source is on`() {
        assertEquals(setOf("a"), SourceSelection.toggled(emptySet(), "a", on = false))
        assertEquals(emptySet<String>(), SourceSelection.toggled(setOf("a"), "a", on = true))
        assertEquals(setOf("a"), SourceSelection.toggled(setOf("a"), "b", on = true))
    }
}
