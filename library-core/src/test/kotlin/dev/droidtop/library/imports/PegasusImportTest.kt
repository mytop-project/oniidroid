package dev.droidtop.library.imports

import org.junit.Assert.assertEquals
import org.junit.Test

/** Reading Pegasus's collections and favourites for an import (mytop-project/tracker#724). */
class PegasusImportTest {
    @Test
    fun `collections gather their own files and their games' files`() {
        val text = """
            # My SNES set
            collection: Super Nintendo
            shortname: snes
            files:
              Chrono Trigger.sfc
              Earthbound.sfc

            game: Super Metroid
            file: ./Super Metroid.sfc
            developer: Nintendo

            collection: Favourite RPGs
            files:
              Chrono Trigger.sfc
        """.trimIndent()
        assertEquals(
            listOf(
                PegasusImport.Collection("Super Nintendo", listOf("Chrono Trigger.sfc", "Earthbound.sfc", "./Super Metroid.sfc")),
                PegasusImport.Collection("Favourite RPGs", listOf("Chrono Trigger.sfc")),
            ),
            PegasusImport.parseMetadata(text),
        )
    }

    @Test
    fun `files match by path, by relative path, then by a unique file name`() {
        val paths = listOf("/sd/roms/snes/Chrono Trigger.sfc", "/sd/roms/snes/Super Metroid.sfc", "/sd/a/Tetris.gb", "/sd/b/Tetris.gb")
        val match = PegasusImport.match(listOf("snes/Chrono Trigger.sfc", "./Super Metroid.sfc", "Tetris.gb", "Missing.sfc", "/sd/a/Tetris.gb"), paths)
        assertEquals(listOf("/sd/roms/snes/Chrono Trigger.sfc", "/sd/roms/snes/Super Metroid.sfc", "/sd/a/Tetris.gb"), match.ids)
        // Tetris.gb alone names two entries, so it is not guessed; the absolute path names one.
        assertEquals(listOf("Tetris.gb", "Missing.sfc"), match.unmatched)
    }

    @Test
    fun `favourites are one file per line, and the report says what was found`() {
        assertEquals(listOf("/sd/a.sfc", "/sd/b.sfc"), PegasusImport.parseFavorites("/sd/a.sfc\n\n/sd/b.sfc\n/sd/a.sfc\n"))
        assertEquals("Favourites: 2 of 3 games found; 1 not in your library", PegasusImport.reportLine(2, 3, "Favourites"))
        assertEquals("Favourites: 3 of 3 games found", PegasusImport.reportLine(3, 3, "Favourites"))
    }

    @Test
    fun `reopened collections keep their order and repeated file listings collapse`() {
        val text = """
            file: ignored-before-a-collection.chd
            collection: First
            FiLeS: first.chd
              # comment between file values
              second.chd
            invalid line
              first.chd
            genre: puzzle
              ignored-non-file-continuation.chd
            collection: Other
            file: other.chd
            collection: First
            file: third.chd
            file: second.chd
        """.trimIndent()
        assertEquals(
            listOf(
                PegasusImport.Collection("First", listOf("first.chd", "second.chd", "third.chd")),
                PegasusImport.Collection("Other", listOf("other.chd")),
            ),
            PegasusImport.parseMetadata(text),
        )
        assertEquals(emptyList<PegasusImport.Collection>(), PegasusImport.parseMetadata("  orphan\nno colon"))
    }

    @Test
    fun `exact matches win while ambiguous and missing references remain in input order`() {
        val paths = listOf("/a/snes/Game.sfc", "/b/snes/Game.sfc", "/a/gba/Unique.gba")
        val match = PegasusImport.match(
            listOf("snes\\Game.sfc", "/b/snes/Game.sfc", "Unique.gba", "./gba/Unique.gba", "missing", "missing"),
            paths,
        )
        assertEquals(listOf("/b/snes/Game.sfc", "/a/gba/Unique.gba"), match.ids)
        assertEquals(listOf("snes\\Game.sfc", "missing", "missing"), match.unmatched)
    }

    @Test
    fun `a leading Unicode signature does not hide the first collection or favourite`() {
        assertEquals(
            listOf(PegasusImport.Collection("Arcade", listOf("first.chd", "second.chd"))),
            PegasusImport.parseMetadata("\uFEFFcollection: Arcade\r\nfiles:\r\n  first.chd\r\n  second.chd"),
        )
        assertEquals(
            listOf("first.chd", "second.chd"),
            PegasusImport.parseFavorites("\uFEFFfirst.chd\r\nsecond.chd"),
        )
    }

    @Test
    fun `an unnamed collection cannot append games to the preceding collection`() {
        val text = """
            collection: First
            file: first.chd
            collection:
            game: Unassigned
            files:
              unassigned.chd
            collection: Second
            file: second.chd
        """.trimIndent()

        assertEquals(
            listOf(
                PegasusImport.Collection("First", listOf("first.chd")),
                PegasusImport.Collection("Second", listOf("second.chd")),
            ),
            PegasusImport.parseMetadata(text),
        )
    }
}
