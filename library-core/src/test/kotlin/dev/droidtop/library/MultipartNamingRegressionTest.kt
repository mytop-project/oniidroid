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

    @Test fun `ordinary title words ending in a marker must not merge unrelated sequels`() {
        for (title in listOf("Counterpart 2", "Escape 2", "Summerday 1", "V1", "Part Time Job", "Name_book1")) {
            assertNull(title, GameNaming.derive(title).segment)
        }
        assertEquals(3, GameNaming.derive("SeriesPart3").segment?.order)
    }
}
