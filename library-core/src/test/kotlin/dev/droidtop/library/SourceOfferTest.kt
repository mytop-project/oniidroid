package dev.droidtop.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceOfferTest {
    private fun link(source: String, id: String, version: String, checked: Long = 1, gone: Boolean = false) =
        SourceLink(source, id, SourceAnswer(version, checked, gone))

    @Test
    fun `older numeric releases are not offered`() {
        assertNull(GameUpdates.available("v0.34", listOf("v0.35")))
        assertNull(GameUpdates.available("1.9", listOf("1.10")))
        assertNull(GameUpdates.available("1.0.0", listOf("1.0")))
        assertNull(GameUpdates.available("0.3", listOf("0.2", "0.4")))
        assertEquals("0.7.1", GameUpdates.available("v0.7.1", listOf("0.7")))
        assertEquals("0.8.16r2", GameUpdates.available("v0.8.16r2", listOf("0.8.15r")))
    }

    @Test
    fun `opaque labels are reports not numerical upgrades`() {
        assertEquals("Studio Edition", GameUpdates.available("Studio Edition", listOf("0.5")))
        assertEquals(GameUpdates.Relation.UNORDERED, GameUpdates.relation("Studio Edition", "0.5"))
        assertEquals(GameUpdates.Relation.UNORDERED, GameUpdates.relation("0.5beta", "0.6"))
        assertEquals(GameUpdates.Relation.UNORDERED, GameUpdates.relation("0.5x", "0.6y"))
        assertNull(GameUpdates.available("N/A", listOf("0.5")))
        assertNull(GameUpdates.available("P3 Ep.10 v0.0.10", listOf("0.0.10")))
        assertEquals("Version Alpha", GameUpdates.normalize("Version Alpha"))
    }

    @Test
    fun `exact offer selection never substitutes a different record or computer`() {
        val links = listOf(
            link("provider", "older", "1.0"), link("provider", "current", "2.0", checked = 2),
            link("another", "gone", "2.0", checked = 3, gone = true),
            link("computer:pc1", "not-a-page", "3.0"),
        )
        assertEquals(SourceKey("provider", "current"), GameUpdates.sourceLinkFor("v2.0", links, setOf("provider"))?.key)
        assertNull(GameUpdates.sourceLinkFor("3.0", links, setOf("provider")))
        assertNull(GameUpdates.sourceLinkFor("v2.0", links, setOf("provider"), expected = SourceKey("provider", "older")))
        assertNull(GameUpdates.sourceLinkFor("v2.1", links, setOf("provider"), expected = SourceKey("provider", "current")))
        // A label identifies the release; don't strip it when binding a record to the visible offer.
        assertNull(GameUpdates.sourceLinkFor("Part 2 v2.0", listOf(link("provider", "1", "Part 1 v2.0")), setOf("provider")))
    }

    @Test
    fun `a refreshed record must confirm the exact selected release before its mirror can be used`() {
        val record = UpdateSources.Record("42", "Example game", version = "v1.2")
        assertEquals(true, record.confirmsRelease("42", "1.2"))
        assertEquals(false, record.confirmsRelease("41", "1.2"))
        assertEquals(false, record.confirmsRelease("42", "1.1"))
        assertEquals(false, record.confirmsRelease("42", null))
        assertEquals(false, record.copy(version = null).confirmsRelease("42", "1.2"))
        assertEquals(false, record.copy(version = "Part 2 v1.2").confirmsRelease("42", "Part 1 v1.2"))
    }

    @Test
    fun `two records with the same page address stay two records, picked only by their key`() {
        val address = "https://example.org/threads/shared"
        val links = listOf(
            SourceLink("forum", "1", SourceAnswer("2.0", 1, url = address)),
            SourceLink("forum", "2", SourceAnswer("2.0", 2, url = address)),
        )
        assertEquals(SourceKey("forum", "1"), GameUpdates.sourceLinkFor("2.0", links, setOf("forum"), SourceKey("forum", "1"))?.key)
        assertEquals(SourceKey("forum", "2"), GameUpdates.sourceLinkFor("2.0", links, setOf("forum"), SourceKey("forum", "2"))?.key)
        // A key that no link has is no match, though both links carry that very address.
        assertNull(GameUpdates.sourceLinkFor("2.0", links, setOf("forum"), SourceKey("forum", "3")))
    }

    @Test
    fun `unavailable exact link remains reviewable and equivalent live provider can be picked deliberately`() {
        val links = listOf(link("absent", "1", "2.0", 3), link("active", "2", "v2.0", 1))
        assertEquals(SourceKey("absent", "1"), GameUpdates.sourceLinkFor("2.0", links, emptySet())?.key)
        assertEquals(SourceKey("active", "2"), GameUpdates.sourceLinkFor("2.0", links, setOf("active"))?.key)
        // Opening an already selected offer cannot silently switch to another provider.
        assertEquals(SourceKey("absent", "1"), GameUpdates.sourceLinkFor("2.0", links, setOf("active"), SourceKey("absent", "1"))?.key)
    }
}
