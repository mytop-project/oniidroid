package dev.droidtop.library

import org.junit.Assert.*
import org.junit.Test

class LinkedGameUpdatesTest {
    private fun group(vararg paths: String): LibraryGameGroup {
        val entries = paths.map { LibraryEntry(id = it, title = "Series", kind = LibraryEntryKind.RENPY) }
        return LibraryGrouping.group(entries, roots = listOf("/synthetic")).single()
    }

    private fun link(id: String, version: String) = SourceLink("forum", id, SourceAnswer(version, 1))

    @Test fun `part updates use real version rules without cross-part suppression or target substitution`() {
        val first = "/synthetic/Series/Part_1/v5.0"
        val second = "/synthetic/Series/Part_2/v1.0"
        val result = group(first, second).linkedSourceUpdates(mapOf(first to listOf(link("1", "5.0")), second to listOf(link("2", "2.0"))))
        val offer = result.offers.single()
        assertEquals(second, offer.targetEntryId)
        assertEquals(SourceKey("forum", "2"), offer.sourceKey)
        assertEquals("1.0", offer.installedVersion)
        assertEquals("2.0", offer.offeredVersion)
        assertEquals("Part 2", offer.segmentLabel)
    }

    @Test fun `an explicitly named root chapter retains its own update target and version`() {
        val first = "/synthetic/Chapter_1/v5.0/windows"
        val second = "/synthetic/Chapter_2/v1.0/windows"
        val entries = listOf(first, second).map { LibraryEntry(id = it, title = "Part", kind = LibraryEntryKind.RENPY, gameName = "Series A") }
        val grouped = LibraryGrouping.group(entries, roots = listOf("/synthetic")).single()
        val offers = grouped.linkedSourceUpdates(mapOf(first to listOf(link("1", "5.0")), second to listOf(link("2", "2.0")))).offers
        assertEquals(second, offers.single().targetEntryId)
        assertEquals("Chapter 2", offers.single().segmentLabel)
        assertEquals("1.0", offers.single().installedVersion)
        assertEquals(SourceKey("forum", "2"), offers.single().sourceKey)
    }

    @Test fun `shared record across parts is ambiguous, not a guessed update`() {
        val first = "/synthetic/Series/Part_1/v1.0"
        val second = "/synthetic/Series/Part_2/v1.0"
        val result = group(first, second).linkedSourceUpdates(mapOf(first to listOf(link("same", "2.0")), second to listOf(link("same", "2.0"))))
        assertTrue(result.offers.isEmpty())
        assertEquals(setOf(SourceKey("forum", "same")), result.ambiguousKeys)
    }

    @Test fun `cached part version cannot become the whole series scalar badge`() {
        val game = GameGrouping.group(listOf(
            GameGrouping.Found("/synthetic/Series/Part_1/v5.0", latestKnown = "5.0"),
            GameGrouping.Found("/synthetic/Series/Part_2/v1.0", latestKnown = "2.0"),
        )).single()
        assertNull(game.availableUpdate)
        assertTrue(game.segments.flatMap { it.versions }.none { it.updateAvailable })
    }
}
