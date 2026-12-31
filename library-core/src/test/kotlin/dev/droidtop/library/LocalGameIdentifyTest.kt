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
