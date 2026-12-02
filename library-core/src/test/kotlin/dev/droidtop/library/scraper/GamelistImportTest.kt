package dev.droidtop.library.scraper

import dev.droidtop.library.consoles.GameMetadataEntity
import dev.droidtop.library.consoles.RomDatabase
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class GamelistImportTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `imports repeat rows in order and keeps existing edits and media`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val folder = temp.newFolder("Library")
        val rom = folder.resolve("Game.chd").apply { writeText("ROM") }
        val cover = folder.resolve("Cover.png").apply { writeText("cover") }
        folder.resolve("gamelist.xml").writeText(
            """
            <gameList>
              <game><path>./Game.chd</path><desc>Scraped text</desc><developer>First</developer>
                <favorite>true</favorite><image>./Cover.png</image><video>Absent.mp4</video></game>
              <game><path>Missing.chd</path><desc>Missing ROM</desc></game>
              <game><path>./Game.chd</path><developer>Second</developer>
                <completed>true</completed><image>Absent.png</image></game>
            </gameList>
            """.trimIndent(),
        )
        val dao = RomDatabase.get(context).romDao()
        dao.upsertGameMetadata(
            GameMetadataEntity(
                id = rom.absolutePath,
                description = "My edit",
                fieldSources = FieldSources.encode(mapOf(FieldSources.DESCRIPTION to FieldSources.EDITED)),
            ),
        )

        assertEquals(
            "Library: imported 2 of 3 gamelist entries (1 point at files that aren't here).",
            importGamelistXml(context, folder),
        )
        val row = checkNotNull(dao.getGameMetadataSingle(rom.absolutePath))
        assertEquals("My edit", row.description)
        assertEquals("Second", row.developer)
        assertTrue(row.favorite)
        assertTrue(row.completed)
        assertEquals(cover.absolutePath, row.artworkPath)
        assertNull(row.videoPath)
        assertEquals(
            mapOf(
                FieldSources.DESCRIPTION to FieldSources.EDITED,
                FieldSources.DEVELOPER to FieldSources.GAMELIST,
                FieldSources.COVER to FieldSources.GAMELIST,
            ),
            FieldSources.decode(row.fieldSources),
        )
        assertNull(dao.getGameMetadataSingle(folder.resolve("Missing.chd").absolutePath))

        assertEquals(
            "Library: imported 2 of 3 gamelist entries (1 point at files that aren't here).",
            importGamelistXml(context, folder),
        )
        assertEquals(row, dao.getGameMetadataSingle(rom.absolutePath))
    }

    @Test
    fun `malformed document reports failure before writing even its first valid row`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val folder = temp.newFolder("Broken")
        val rom = folder.resolve("Game.chd").apply { writeText("ROM") }
        val gamelist = folder.resolve("gamelist.xml").apply {
            writeText("<gameList><game><path>Game.chd</path></game><game></gameList>")
        }

        assertTrue(importGamelistXml(context, folder).startsWith("Couldn't parse ${gamelist.absolutePath}:"))
        assertNull(RomDatabase.get(context).romDao().getGameMetadataSingle(rom.absolutePath))
    }

    @Test
    fun `a storage failure rolls back earlier games and the same import can be retried`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val folder = temp.newFolder("Retry")
        val first = folder.resolve("First.chd").apply { writeText("ROM") }
        val second = folder.resolve("Second.chd").apply { writeText("ROM") }
        folder.resolve("gamelist.xml").writeText(
            "<gameList><game><path>First.chd</path><desc>First</desc></game>" +
                "<game><path>Second.chd</path><desc>Second</desc></game></gameList>",
        )
        val database = RomDatabase.get(context)
        val sql = database.openHelper.writableDatabase
        val dao = database.romDao()
        sql.execSQL(
            "CREATE TRIGGER reject_import BEFORE INSERT ON game_metadata " +
                "WHEN NEW.id LIKE '%/Retry/Second.chd' BEGIN SELECT RAISE(ABORT, 'import failed'); END",
        )
        try {
            assertTrue(runCatching { importGamelistXml(context, folder) }.isFailure)
            assertNull(dao.getGameMetadataSingle(first.absolutePath))
            assertNull(dao.getGameMetadataSingle(second.absolutePath))
        } finally {
            sql.execSQL("DROP TRIGGER reject_import")
        }

        assertEquals("Retry: imported 2 of 2 gamelist entries.", importGamelistXml(context, folder))
        assertEquals("First", dao.getGameMetadataSingle(first.absolutePath)?.description)
        assertEquals("Second", dao.getGameMetadataSingle(second.absolutePath)?.description)
    }
}
