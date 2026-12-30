package dev.droidtop.library

import org.junit.Assert.*
import org.junit.Test

/** Synthetic folder layouts, no actual library data. */
class MultipartNamingRegressionTest {
    @Test fun `part folders accept underscore and dash separators at the library depth boundary`() {
        for (name in listOf("Part_1", "Chapter-2", "Disc_03", "Book_Three")) {
            assertTrue(name, GameNaming.isStructuralFolderName(name))
            val derived = GameNaming.derive("Series/$name")
            assertEquals("Series", derived.name)
            assertNotNull(derived.segment)
        }
    }

    @Test fun `platform tags must not obscure the part of a flat titled folder`() {
        val derived = GameNaming.derive("Series - Part 2 - PC")
        assertEquals("Series", derived.name)
        assertEquals(2, derived.segment?.order)
        assertEquals("part2", GameNaming.segmentKey(derived.segment!!))
    }

    @Test fun `part number variants share an identity within one named series`() {
        val variants = listOf("Part2", "Part_02", "Part II", "Pt 2")
        assertEquals(setOf("part2"), variants.map { GameNaming.segmentKey(GameNaming.derive("Series/$it").segment!!) }.toSet())
        assertNotEquals(GameNaming.segmentKey(GameNaming.derive("Series/Week 2").segment!!), "part2")
    }

    @Test fun `nested version and platform folder keeps its part and title`() {
        val derived = GameNaming.derive("Series/Chapter_2/v1.2/windows")
        assertEquals("Series", derived.name)
        assertEquals(2, derived.segment?.order)
        assertEquals("1.2", derived.version)
        assertTrue(GameNaming.isStructuralFolderName("v1.2"))
        assertEquals("1.2", GameNaming.derive("Series/Chapter_2/v1.2").version)
        assertTrue(GameNaming.derive("rootless").segment == null)
    }

    @Test fun `a platform or release stage retains explicit version and variants below the part`() {
        for (leaf in listOf("windows", "win64 build", "REC")) {
            val derived = GameNaming.derive("Series/Part_2/v1.2-english-extra/$leaf")
            assertEquals("Series", derived.name)
            assertEquals("part2", GameNaming.segmentKey(derived.segment!!))
            assertEquals("1.2", derived.version)
            assertEquals("en", derived.language)
            assertEquals(listOf("extra"), derived.mods)
        }
        // A version above an explicit part is not necessarily the part's version.
        assertEquals("", GameNaming.derive("Series/v1.2/Part_2/windows").version)
        assertEquals("", GameNaming.derive("Series/Part_2/windows").version)
        assertTrue(GameNaming.derive("windows").unidentified)
    }

    @Test fun `an ordinary versioned build retains its version without altering title identity`() {
        val derived = GameNaming.derive("Some Game/v1.2/windows")
        assertEquals("Some Game", derived.name)
        assertEquals("1.2", derived.version)
        assertNull(derived.segment)
        assertEquals(GameNaming.nameKey("Some Game"), GameNaming.nameKey(derived.name))
    }

    @Test fun `a root-level part marker is a part of the parent the person gave, else of an unidentified game`() {
        val named = GameNaming.derive("Part2", "Series A")
        assertEquals("Series A", named.name)
        assertFalse(named.unidentified)
        val segment = requireNotNull(named.segment)
        assertEquals("part2", GameNaming.segmentKey(segment))
        assertEquals(2, segment.order)
        val orphan = GameNaming.derive("Part2")
        assertTrue(orphan.unidentified)
        assertEquals("Part2", orphan.name)
        assertEquals(2, orphan.segment?.order)
        // A titled folder above the marker is still what names the game; the parent given never replaces it.
        assertEquals("Series", GameNaming.derive("Series/Part_2", "Other").name)
        // Not a marker: an ordinary title is untouched by a parent.
        assertEquals("Some Game", GameNaming.derive("Some Game", "Other").name)
        assertEquals("Series", GameNaming.derive("Series/Part_2/v1.2/windows", "Series").name)
    }

    @Test fun `root-level parts retain the independent version through a platform or stage subfolder`() {
        for (leaf in listOf("Part_2/v1.2", "Part_2/v1.2/windows", "Part_2/v1.2/REC")) {
            val named = GameNaming.derive(leaf, "Series A")
            assertEquals("Series A", named.name)
            assertEquals("1.2", named.version)
            assertEquals("part2", GameNaming.segmentKey(named.segment!!))
            assertFalse(named.unidentified)
            val orphan = GameNaming.derive(leaf)
            assertTrue(orphan.unidentified)
            assertEquals("1.2", orphan.version)
            assertEquals("part2", GameNaming.segmentKey(orphan.segment!!))
        }
    }

    @Test fun `part labels are spaced for display only`() {
        for (raw in listOf("Part2", "Part_02", "part 2", "Part-2", "PART2", "Pt II")) {
            val segment = GameNaming.derive("Series/$raw").segment!!
            assertEquals("Part 2", GameNaming.partLabel(segment))
        }
        assertEquals("Chapter 3", GameNaming.partLabel(GameNaming.derive("Series/Chapter3").segment!!))
        assertEquals("Chapter 3", GameNaming.partLabel(GameNaming.derive("Series/Chap_03").segment!!))
        assertEquals("Part 2", GameNaming.partLabel(GameNaming.derive("Series/Part II").segment!!))
        // The raw label and the grouping key are unchanged.
        assertEquals("Part2", GameNaming.derive("Series/Part2").segment!!.label)
        // More than a marker and a number is kept as written.
        assertEquals("Part 2 Deluxe", GameNaming.partLabel(GameNaming.Segment("Part 2 Deluxe", 2)))
    }

    @Test fun `entry display names distinguish subsets without confusing filing paths with games`() {
        val roots = listOf("/synthetic", "/synthetic/library")
        assertEquals("Series A · Part 2", GameNaming.entryDisplayTitle("Part2", null, "/synthetic/Series A/Part2", roots))
        assertEquals("Series B · Part 2", GameNaming.entryDisplayTitle("Part2", null, "/synthetic/Series B/Part2", roots))
        assertEquals("Named series · Chapter 2", GameNaming.entryDisplayTitle("windows", "Named series", "/synthetic/library/Chapter_2/v1.2/windows", roots))
        assertEquals("Unidentified folder · Part 2", GameNaming.entryDisplayTitle("Part2", null, "/synthetic/library/Part2", roots))
        assertEquals("Unidentified folder · Part 2", GameNaming.entryDisplayTitle("Part2", null, "/unrelated/title/Part2", roots))
        assertEquals("Game 2", GameNaming.entryDisplayTitle("Game 2", null, "/synthetic/Game 2", roots))
        assertEquals("Store title", GameNaming.entryDisplayTitle("Store title", null, null, roots))
    }

    @Test fun `ordinary title words ending in a marker must not merge unrelated sequels`() {
        for (title in listOf("Counterpart 2", "Escape 2", "Summerday 1", "V1", "Part Time Job", "Name_book1")) {
            assertNull(title, GameNaming.derive(title).segment)
        }
        assertEquals(3, GameNaming.derive("SeriesPart3").segment?.order)
    }
}
