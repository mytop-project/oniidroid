package dev.droidtop.library

import org.junit.Assert.*
import org.junit.Test

class ScopedReleaseOffersTest {
    private fun copy(id: String, scope: String, version: String, key: String, answer: String?, gone: Boolean = false, eligible: Boolean = true) =
        ScopedInstalledCopy(id, scope, scope.takeUnless { it == "whole" }, version, eligible, listOf(ScopedReleaseEvidence(key, answer, gone)))

    private fun project(vararg copies: ScopedInstalledCopy<String>): ScopedReleaseResult<String> =
        ScopedReleaseOffers.project(copies.toList(), { a, b -> a.removePrefix("v") == b.removePrefix("v") }) { latest, versions ->
            // These synthetic numbers exercise the routing contract; the integration test invokes the production comparison.
            latest?.takeIf { v -> versions.all { it.toInt() < v.removePrefix("v").toInt() } }
        }

    @Test fun `newer Part 1 never suppresses older Part 2 or becomes its target`() {
        val result = project(copy("one", "Part 1", "5", "forum/1", "5"), copy("two", "Part 2", "1", "forum/2", "2"))
        val offer = result.offers.single()
        assertEquals("two", offer.targetEntryId)
        assertEquals("forum/2", offer.sourceKey)
        assertEquals("1", offer.installedVersion)
        assertEquals("2", offer.offeredVersion)
        assertEquals("Part 2", offer.segmentLabel)
    }

    @Test fun `whole series has its own comparable installations`() {
        val result = project(copy("whole", "whole", "1", "series", "2"), copy("part", "Part 1", "7", "part", "7"))
        assertEquals("whole", result.offers.single().targetEntryId)
    }

    @Test fun `a link shared across parts or whole and part is ambiguous`() {
        val result = project(copy("a", "whole", "1", "shared", "2"), copy("b", "Part 2", "1", "shared", "2"))
        assertTrue(result.offers.isEmpty())
        assertEquals(setOf("shared"), result.ambiguousKeys)
    }

    @Test fun `the same source but different record ids stays separate even when offered versions match`() {
        val result = project(copy("a", "Part 1", "1", "forum/a", "2"), copy("b", "Part 2", "1", "forum/b", "2"))
        assertEquals(listOf("a", "b"), result.offers.map { it.targetEntryId })
        assertEquals(listOf("forum/a", "forum/b"), result.offers.map { it.sourceKey })
    }

    @Test fun `copies in the same explicit scope and record compare together, not unrelated variants`() {
        val result = project(copy("new", "Part 2", "3", "forum/a", "3"), copy("old", "Part 2", "1", "forum/a", "3"),
            copy("other", "Part 2", "1", "forum/b", "2"))
        assertEquals("other", result.offers.single().targetEntryId)
    }

    @Test fun `opening a row does not substitute another part or source or changed offer`() {
        val offers = project(copy("one", "Part 1", "1", "a", "2"), copy("two", "Part 2", "1", "b", "2")).offers
        fun lookup(id: String, key: String?, version: String?) = ScopedReleaseOffers.select(offers, id, key, version, String::equals)
        assertEquals("one", lookup("one", "a", "2")?.targetEntryId)
        assertNull(lookup("one", "b", "2"))
        assertNull(lookup("one", "a", "3"))
        assertNull(lookup("missing", "a", "2"))
        val twoRecords = project(copy("one", "Part 1", "1", "a", "2"), copy("one", "Part 1", "1", "b", "2")).offers
        assertNull(ScopedReleaseOffers.select(twoRecords, "one", null, "2", String::equals))
    }

    @Test fun `unanswered conflicting unavailable or wrong targets cannot become actionable`() {
        val result = project(copy("unknown", "Part 1", "", "a", "2"), copy("store", "Part 2", "1", "b", "2", eligible = false),
            copy("bad1", "Part 3", "1", "c", "2"), copy("bad2", "Part 3", "1", "c", "3"),
            copy("gone", "Part 4", "1", "d", "2", gone = true))
        assertTrue(result.offers.isEmpty())
        assertEquals(setOf("c", "d"), result.ambiguousKeys)
    }
}
