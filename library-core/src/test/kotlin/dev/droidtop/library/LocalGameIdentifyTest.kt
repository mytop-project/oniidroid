package dev.droidtop.library

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Identifying a local game with a plugin source (docs/SPEC.md 7g): one concrete entry, a candidate the person
 * confirms, and a link written for that entry alone. No plugin and no scan: the backend is a fake.
 */
class LocalGameIdentifyTest {
    private val week1 = LibraryEntry(id = "/games/Fetish Locator/Week 1", title = "Fetish Locator", kind = LibraryEntryKind.RENPY)
    private val week2 = LibraryEntry(id = "/games/Fetish Locator/Week 2", title = "Fetish Locator", kind = LibraryEntryKind.RENPY)
    private val store = LibraryEntry(id = "steam:440", title = "Team Fortress 2", kind = LibraryEntryKind.COMPUTER_GAME)
    private val app = LibraryEntry(id = "com.example.app", title = "App", kind = LibraryEntryKind.NATIVE_ANDROID_APP)
    private val gone = LibraryEntry(id = "/games/Old Game", title = "Old Game", kind = LibraryEntryKind.RENPY, missing = true)

    private val forum = UpdateSources.Source("forum", "Forum", "a thread link")
    private val found = UpdateSources.Found("42", "Fetish Locator", "0.3", "https://forum/42", "on your watch list")
    private val other = UpdateSources.Found("43", "Fetish Locator 2", null, null, null)

    private class Fake(
        var entries: List<LibraryEntry>?,
        var sources: List<UpdateSources.Source>,
    ) : IdentifyBackend {
        var matchAnswer: List<UpdateSources.Found> = emptyList()
        var resolveAnswer: UpdateSources.Found? = null
        val asked = mutableListOf<Triple<String, String, List<String>>>()
        val resolved = mutableListOf<Pair<String, String>>()
        val linked = mutableListOf<Triple<String, String, String>>()
        val existing = mutableMapOf<String, String>()
        var sourcesGate: CompletableDeferred<Unit>? = null

        override suspend fun entries() = entries
        override suspend fun sources(): List<UpdateSources.Source> {
            sourcesGate?.await()
            return sources
        }
        override suspend fun matches(source: String, title: String, versions: List<String>): List<UpdateSources.Found> {
            asked += Triple(source, title, versions)
            return matchAnswer
        }
        /** What the automatic pass asks, per call; defaults to [matchAnswer]. Throw to fail the call. */
        var checkedHandler: suspend (String, String, List<String>) -> List<UpdateSources.Found> = { _, _, _ -> matchAnswer }
        val checkedAsked = mutableListOf<Triple<String, String, List<String>>>()
        override suspend fun matchesChecked(source: String, title: String, versions: List<String>): List<UpdateSources.Found> {
            checkedAsked += Triple(source, title, versions)
            return checkedHandler(source, title, versions)
        }
        override suspend fun resolve(source: String, text: String): UpdateSources.Found? {
            resolved += source to text
            return resolveAnswer
        }
        override suspend fun linkedRecord(entryId: String, source: String) = existing[entryId + "@" + source]
        override suspend fun link(entryId: String, source: String, externalId: String): String? {
            linked += Triple(entryId, source, externalId)
            return null
        }
    }

    private fun backend() = Fake(listOf(week1, week2, store, app, gone), listOf(forum)).apply { matchAnswer = listOf(found, other) }

    @Test
    fun `only real local entries are offered and identical titles stay distinguishable`() {
        val games = LocalGame.from(listOf(week1, week2, store, app, gone))
        assertEquals(listOf(week1.id, week2.id), games.map { it.entryId })
        assertEquals(2, games.map { it.name }.distinct().size)
        assertTrue(games[0].name.contains("/games/Fetish Locator/Week 1"))
        assertTrue(games[1].name.contains("Week 2"))
    }

    @Test
    fun `an unread cache is reported as unread, not waited for, and a retry reads it again`() = runBlocking {
        val fake = Fake(null, listOf(forum))
        val identify = LocalGameIdentify(fake)
        assertNull(identify.games())
        assertEquals("That game is no longer in the library", identify.select(week1.id))
        fake.entries = listOf(week1)
        assertEquals(listOf(week1.id), identify.games()?.map { it.entryId })
    }

    @Test
    fun `searching asks with the title and version only and links nothing`() = runBlocking {
        val fake = backend()
        val identify = LocalGameIdentify(fake)
        identify.select(week1.id)
        identify.chooseSource("forum")
        identify.search()
        assertEquals(1, fake.asked.size)
        val (source, title, versions) = fake.asked.single()
        assertEquals("forum", source)
        assertEquals("Fetish Locator", title)
        assertFalse((listOf(title) + versions).any { it.contains("/") || it.contains("games") })
        assertEquals(listOf("42", "43"), identify.state.candidates.map { it.found.externalId })
        assertTrue(fake.linked.isEmpty())
    }

    @Test
    fun `a pasted link becomes a candidate to confirm and links nothing`() = runBlocking {
        val fake = backend().apply { resolveAnswer = found }
        val identify = LocalGameIdentify(fake)
        identify.select(week1.id)
        identify.chooseSource("forum")
        identify.resolveText("  https://forum/42 ")
        assertEquals("https://forum/42", fake.resolved.single().second)
        assertEquals(listOf("42"), identify.state.candidates.map { it.found.externalId })
        assertTrue(identify.state.candidates.single().fromTypedLink)
        assertTrue(fake.linked.isEmpty())
    }

    @Test
    fun `confirming links the selected part only, never its sibling part`() = runBlocking {
        val fake = backend()
        val identify = LocalGameIdentify(fake)
        identify.select(week2.id)
        identify.chooseSource("forum")
        identify.search()
        identify.confirm("42")
        assertEquals(listOf(Triple(week2.id, "forum", "42")), fake.linked)
        assertTrue(fake.linked.none { it.first == week1.id })
    }

    @Test
    fun `stale confirmation cannot link another part even with the same thread`() = runBlocking {
        val fake = backend()
        val identify = LocalGameIdentify(fake)
        identify.select(week1.id)
        identify.chooseSource("forum")
        identify.search()
        identify.select(week2.id)
        identify.chooseSource("forum")
        identify.search()
        identify.confirm("42", week1.id, "forum")
        assertTrue(fake.linked.isEmpty())
        identify.confirm("42", week2.id, "forum")
        assertEquals(listOf(Triple(week2.id, "forum", "42")), fake.linked)
    }

    @Test
    fun `two seasons sharing one thread keep independent registrations`() = runBlocking {
        val fake = backend()
        val identify = LocalGameIdentify(fake)
        for (entry in listOf(week1, week2)) {
            identify.select(entry.id)
            identify.chooseSource("forum")
            identify.search()
            identify.confirm("42", entry.id, "forum")
        }
        assertEquals(listOf(Triple(week1.id, "forum", "42"), Triple(week2.id, "forum", "42")), fake.linked)
    }

    private val dikS1 = LibraryEntry(id = "/games/Being a DIK/Season 1/v0.9", title = "Being a DIK", kind = LibraryEntryKind.RENPY)
    private val dikS2 = LibraryEntry(id = "/games/Being a DIK/Season 2/v0.3", title = "Being a DIK", kind = LibraryEntryKind.RENPY)
    private val dikS3 = LibraryEntry(id = "/games/Being a DIK/Season 3/v0.1", title = "Being a DIK", kind = LibraryEntryKind.RENPY)
    private val dikIds = listOf(dikS1.id, dikS2.id, dikS3.id)

    private fun dikBackend() = Fake(listOf(dikS1, dikS2, dikS3, week1, store), listOf(forum)).apply { matchAnswer = listOf(found) }

    @Test
    fun `parts of one game are found from any one of them and a single entry or other game has none`() {
        val entries = listOf(dikS1, dikS2, dikS3, week1, store)
        for (id in dikIds) {
            assertEquals(dikIds.toSet(), LocalGame.partsOfSameGame(entries, id).map { it.entryId }.toSet())
        }
        assertEquals(listOf("Season 1", "Season 2", "Season 3"), LocalGame.partsOfSameGame(entries, dikS1.id).map { it.part })
        assertTrue(LocalGame.partsOfSameGame(entries, week1.id).isEmpty())
        assertTrue(LocalGame.partsOfSameGame(entries, store.id).isEmpty())
        assertTrue(LocalGame.partsOfSameGame(entries, "/games/nothing").isEmpty())
    }

    @Test
    fun `parts follow numeric library order rather than alphabetical labels`() {
        val season10 = dikS3.copy(id = "/games/Being a DIK/Season 10/v0.1")
        val season2 = dikS2
        assertEquals(listOf("Season 2", "Season 10"),
            LocalGame.partsOfSameGame(listOf(season10, season2), season10.id).map { it.part })
    }

    @Test
    fun `one thread for every season links each part's own entry once and keeps them separate`() = runBlocking {
        val fake = dikBackend()
        val identify = LocalGameIdentify(fake)
        identify.select(dikS2.id)
        identify.chooseSource("forum")
        identify.search()
        assertEquals(3, identify.partsOfSelected().size)
        val line = identify.confirmAllParts("42", dikS2.id, "forum")
        assertEquals(dikIds.map { Triple(it, "forum", "42") }.toSet(), fake.linked.toSet())
        assertEquals(3, fake.linked.size)
        assertTrue(line, line.startsWith("Linked Fetish Locator to 3 of 3 parts"))
        // The library still has three entries: nothing was merged, copied or dropped.
        assertEquals(3, LocalGame.from(fake.entries!!).count { it.entryId in dikIds })
        assertTrue(identify.state.candidates.isEmpty())
    }

    @Test
    fun `a part with a different link keeps it and the others are still linked`() = runBlocking {
        val fake = dikBackend()
        fake.existing[dikS1.id + "@forum"] = "7"
        fake.existing[dikS3.id + "@forum"] = "42"
        val identify = LocalGameIdentify(fake)
        identify.select(dikS2.id)
        identify.chooseSource("forum")
        identify.search()
        val line = identify.confirmAllParts("42", dikS2.id, "forum")
        assertEquals(listOf(Triple(dikS2.id, "forum", "42")), fake.linked)
        assertTrue(line, line.startsWith("Linked Fetish Locator to 2 of 3 parts"))
        assertTrue(line, line.contains("Season 1"))
    }

    @Test
    fun `linking every part writes nothing for a game that is not one part of several or a stale match`() = runBlocking {
        val fake = dikBackend()
        val identify = LocalGameIdentify(fake)
        identify.select(week1.id)
        identify.chooseSource("forum")
        identify.search()
        assertTrue(identify.confirmAllParts("42", week1.id, "forum").contains("Nothing was linked"))
        identify.select(dikS1.id)
        identify.chooseSource("forum")
        identify.search()
        assertTrue(identify.confirmAllParts("999", dikS1.id, "forum").contains("no longer offered"))
        assertTrue(identify.confirmAllParts("42", dikS2.id, "forum").contains("Nothing was linked"))
        assertTrue(fake.linked.isEmpty())
    }

    @Test
    fun `linking every part writes nothing when the provider is gone`() = runBlocking {
        val fake = dikBackend()
        val identify = LocalGameIdentify(fake)
        identify.select(dikS1.id)
        identify.chooseSource("forum")
        identify.search()
        fake.sources = emptyList()
        identify.confirmAllParts("42", dikS1.id, "forum")
        assertTrue(fake.linked.isEmpty())
        assertNull(identify.state.source)
    }

    @Test
    fun `only a candidate that was shown can be confirmed`() = runBlocking {
        val fake = backend()
        val identify = LocalGameIdentify(fake)
        identify.select(week1.id)
        identify.chooseSource("forum")
        identify.search()
        identify.confirm("999")
        assertTrue(fake.linked.isEmpty())
    }

    @Test
    fun `a retry that gets nothing keeps the query and the earlier candidates`() = runBlocking {
        val fake = backend()
        val identify = LocalGameIdentify(fake)
        identify.select(week1.id)
        identify.chooseSource("forum")
        identify.setQuery("Locator")
        identify.search()
        fake.matchAnswer = emptyList()
        identify.search()
        assertEquals("Locator", identify.state.query)
        assertEquals(listOf("42", "43"), identify.state.candidates.map { it.found.externalId })
        assertEquals("Locator", fake.asked.last().second)
    }

    @Test
    fun `a provider that disappears is never written to`() = runBlocking {
        val fake = backend()
        val identify = LocalGameIdentify(fake)
        identify.select(week1.id)
        identify.chooseSource("forum")
        identify.search()
        fake.sources = emptyList()
        identify.confirm("42")
        assertTrue(fake.linked.isEmpty())
        assertNull(identify.state.source)
        assertTrue(identify.state.candidates.isEmpty())
    }

    @Test
    fun `a game that left the library is not linked`() = runBlocking {
        val fake = backend()
        val identify = LocalGameIdentify(fake)
        identify.select(week1.id)
        identify.chooseSource("forum")
        identify.search()
        fake.entries = listOf(week2)
        identify.confirm("42")
        assertTrue(fake.linked.isEmpty())
    }

    @Test
    fun `cancelling a confirmation before it writes changes no link`() = runBlocking {
        val fake = backend()
        val identify = LocalGameIdentify(fake)
        identify.select(week1.id)
        identify.chooseSource("forum")
        identify.search()
        fake.sourcesGate = CompletableDeferred()
        val job = async(start = CoroutineStart.UNDISPATCHED) { identify.confirm("42") }
        job.cancel()
        runCatching { job.await() }
        assertTrue(job.isCancelled)
        assertTrue(fake.linked.isEmpty())
    }

    @Test
    fun `choosing another game starts clean and choosing the same one keeps what was offered`() = runBlocking {
        val fake = backend()
        val identify = LocalGameIdentify(fake)
        identify.select(week1.id)
        identify.chooseSource("forum")
        identify.search()
        identify.select(week1.id)
        assertEquals(2, identify.state.candidates.size)
        identify.select(week2.id)
        assertTrue(identify.state.candidates.isEmpty())
        assertNotEquals(week1.id, identify.state.game?.entryId)
    }

    // ---- The automatic pass ----

    private fun many(n: Int) = (1..n).map { LibraryEntry(id = "/games/Game %03d".format(it), title = "Game %03d".format(it), kind = LibraryEntryKind.RENPY) }

    private fun passFake(n: Int) = Fake(many(n), listOf(forum)).apply { matchAnswer = listOf(found) }

    private suspend fun ready(fake: Fake): LocalGameIdentify = LocalGameIdentify(fake).also { it.chooseSource("forum") }

    @Test
    fun `a pass asks a bounded batch with title and version only, then the next batch, and links nothing`() = runBlocking {
        val fake = passFake(25)
        val identify = ready(fake)
        identify.findMatches()
        assertEquals(LocalGameIdentify.BATCH_SIZE, fake.checkedAsked.size)
        assertEquals(20, identify.state.batch!!.results.size)
        assertTrue(fake.checkedAsked.all { (source, title, versions) -> source == "forum" && !title.contains("/") && versions.none { it.contains("/") } })
        assertEquals(5, identify.summary()!!.remaining)
        identify.findMatches()
        assertEquals(25, fake.checkedAsked.size)
        assertEquals(25, fake.checkedAsked.map { it.second }.distinct().size)
        assertEquals(0, identify.summary()!!.remaining)
        assertEquals("Nothing more to ask Forum about", identify.findMatches())
        assertEquals(25, fake.checkedAsked.size)
        assertTrue(fake.linked.isEmpty())
        assertTrue(fake.asked.isEmpty())
    }

    @Test
    fun `entries the source already links are skipped and counted, and the filter narrows the pass`() = runBlocking {
        val fake = passFake(6).apply { existing["/games/Game 002@forum"] = "9" }
        val identify = ready(fake)
        identify.filter("Game 00")
        identify.findMatches()
        assertEquals(5, fake.checkedAsked.size)
        assertFalse(fake.checkedAsked.any { it.second == "Game 002" })
        assertEquals(1, identify.summary()!!.linked)
        val narrow = passFake(6)
        val other = ready(narrow)
        other.filter("Game 004")
        other.findMatches()
        assertEquals(listOf("Game 004"), narrow.checkedAsked.map { it.second })
    }

    @Test
    fun `several matches are staged for review and two parts of one thread stay two entries with no writes`() = runBlocking {
        val fake = backend().apply { matchAnswer = listOf(found, other) }
        val identify = ready(fake)
        identify.findMatches()
        val results = identify.state.batch!!.results
        assertEquals(setOf(week1.id, week2.id), results.keys)
        assertEquals(listOf("42", "43"), results.getValue(week1.id).matches.map { it.externalId })
        assertEquals(listOf("42", "43"), results.getValue(week2.id).matches.map { it.externalId })
        assertTrue(fake.linked.isEmpty())
        assertNull(identify.state.game)
        // Reviewing one entry stages its candidates; only a confirmation for that entry writes, and only for it.
        identify.review(week2.id)
        assertEquals(week2.id, identify.state.game?.entryId)
        assertEquals(listOf("42", "43"), identify.state.candidates.map { it.found.externalId })
        assertTrue(fake.linked.isEmpty())
        identify.confirm("42", week2.id, "forum")
        assertEquals(listOf(Triple(week2.id, "forum", "42")), fake.linked)
        identify.clearGame()
        assertEquals(setOf(week1.id), identify.state.batch!!.results.keys)
        assertEquals(1, identify.summary()!!.linked)
        assertEquals("forum", identify.state.source?.key)
    }

    @Test
    fun `a failed call is told from a clean no match and a retry asks only the failures`() = runBlocking {
        val fake = passFake(3)
        fake.checkedHandler = { _, title, _ ->
            when (title) {
                "Game 002" -> throw java.io.IOException("the site is down")
                "Game 003" -> emptyList()
                else -> listOf(found)
            }
        }
        val identify = ready(fake)
        identify.findMatches()
        val results = identify.state.batch!!.results
        assertEquals(LocalGameIdentify.Outcome.MATCHED, results.getValue("/games/Game 001").outcome)
        assertEquals(LocalGameIdentify.Outcome.FAILED, results.getValue("/games/Game 002").outcome)
        assertEquals("the site is down", results.getValue("/games/Game 002").error)
        assertEquals(LocalGameIdentify.Outcome.NONE, results.getValue("/games/Game 003").outcome)
        val summary = identify.summary()!!
        assertEquals(1, summary.matched); assertEquals(1, summary.none); assertEquals(1, summary.failed)
        // A retry that fails again changes nothing else.
        fake.checkedAsked.clear()
        identify.retryFailed()
        assertEquals(listOf("Game 002"), fake.checkedAsked.map { it.second })
        assertEquals(LocalGameIdentify.Outcome.FAILED, identify.state.batch!!.results.getValue("/games/Game 002").outcome)
        assertEquals(listOf("42"), identify.state.batch!!.results.getValue("/games/Game 001").matches.map { it.externalId })
        // Once the source answers, the retry stages its matches.
        fake.checkedHandler = { _, _, _ -> listOf(found, other) }
        fake.checkedAsked.clear()
        identify.retryFailed()
        assertEquals(listOf("Game 002"), fake.checkedAsked.map { it.second })
        assertEquals(2, identify.state.batch!!.results.getValue("/games/Game 002").matches.size)
        assertEquals("No failed entry to retry", identify.retryFailed())
        assertTrue(fake.linked.isEmpty())
    }

    @Test
    fun `a source that keeps failing stops the pass instead of waiting out every entry`() = runBlocking {
        val fake = passFake(10)
        fake.checkedHandler = { _, _, _ -> throw java.io.IOException("down") }
        val identify = ready(fake)
        identify.findMatches()
        assertEquals(LocalGameIdentify.MAX_FAILURES_IN_A_ROW, fake.checkedAsked.size)
        assertTrue(identify.state.batch!!.interrupted)
        assertEquals(LocalGameIdentify.MAX_FAILURES_IN_A_ROW, identify.summary()!!.failed)
    }

    @Test
    fun `cancelling a pass keeps the entries it finished and a later pass continues`() = runBlocking {
        val fake = passFake(5)
        val gate = CompletableDeferred<Unit>()
        fake.checkedHandler = { _, title, _ -> if (title == "Game 003") gate.await(); listOf(found) }
        val identify = ready(fake)
        val job = async(start = CoroutineStart.UNDISPATCHED) { identify.findMatches() }
        job.cancel()
        runCatching { job.await() }
        assertTrue(job.isCancelled)
        assertEquals(listOf("/games/Game 001", "/games/Game 002"), identify.state.batch!!.results.keys.toList())
        assertTrue(identify.state.batch!!.interrupted)
        assertEquals(3, identify.summary()!!.remaining)
        assertTrue(fake.linked.isEmpty())
        gate.complete(Unit)
        identify.findMatches()
        assertEquals(5, identify.state.batch!!.results.size)
        assertFalse(identify.state.batch!!.interrupted)
    }

    @Test
    fun `stop matching retains completed results and stops before another request`() = runBlocking {
        val fake = passFake(5)
        val gate = CompletableDeferred<Unit>()
        fake.checkedHandler = { _, title, _ -> if (title == "Game 002") gate.await(); listOf(found) }
        val identify = ready(fake)
        val job = async(start = CoroutineStart.UNDISPATCHED) { identify.findMatches() }
        assertTrue(identify.batchRunning)
        identify.stopMatching()
        gate.complete(Unit)
        job.await()
        assertFalse(identify.batchRunning)
        assertEquals(2, fake.checkedAsked.size)
        assertEquals(2, identify.state.batch!!.results.size)
        assertTrue(identify.state.batch!!.interrupted)
        assertTrue(fake.linked.isEmpty())
    }

    @Test
    fun `a pass of a screen that was left or changed writes nothing`() = runBlocking {
        val fake = passFake(3)
        val gate = CompletableDeferred<Unit>()
        fake.checkedHandler = { _, title, _ -> if (title == "Game 002") gate.await(); listOf(found) }
        val identify = ready(fake)
        val job = async(start = CoroutineStart.UNDISPATCHED) { identify.findMatches() }
        identify.reset()
        gate.complete(Unit)
        job.await()
        assertNull(identify.state.batch)
        assertNull(identify.state.source)
        assertEquals(2, fake.checkedAsked.size)
        assertTrue(fake.linked.isEmpty())
    }

    @Test
    fun `review revalidates the provider and the entry, and a no match still opens the manual fallback`() = runBlocking {
        val fake = backend()
        fake.checkedHandler = { _, title, _ -> if (title == "Fetish Locator") emptyList() else listOf(found) }
        val identify = ready(fake)
        identify.findMatches()
        assertEquals(LocalGameIdentify.Outcome.NONE, identify.state.batch!!.results.getValue(week1.id).outcome)
        // The manual fallback: no candidates, but a pasted link works and one confirmation links this entry only.
        fake.resolveAnswer = found
        identify.review(week1.id)
        assertEquals(week1.id, identify.state.game?.entryId)
        assertTrue(identify.state.candidates.isEmpty())
        identify.resolveText("https://forum/42")
        identify.confirm("42", week1.id, "forum")
        assertEquals(listOf(Triple(week1.id, "forum", "42")), fake.linked)
        // An entry that left the library, or a provider that went away, is not reviewed.
        identify.clearGame()
        fake.entries = listOf(app)
        assertTrue(identify.review(week2.id).contains("no longer in the library"))
        fake.entries = listOf(week1, week2)
        fake.sources = emptyList()
        assertTrue(identify.review(week2.id).contains("no longer available"))
        assertNull(identify.state.game)
        assertNull(identify.state.batch)
        assertEquals(1, fake.linked.size)
    }

    @Test
    fun `the person is told which existing link a confirmation would replace`() = runBlocking {
        val fake = backend().apply { existing[week1.id + "@forum"] = "7" }
        val identify = LocalGameIdentify(fake)
        identify.select(week1.id)
        identify.chooseSource("forum")
        assertEquals("7", identify.replaces("42"))
        assertNull(identify.replaces("7"))
    }
}
