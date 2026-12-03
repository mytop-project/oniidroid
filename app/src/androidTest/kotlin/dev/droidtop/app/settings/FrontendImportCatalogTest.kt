package dev.droidtop.app.settings

import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.droidtop.app.GamesRootPrefs
import dev.droidtop.app.LibraryCore
import dev.droidtop.library.LibraryEntryKind
import dev.droidtop.library.consoles.RomDatabase
import dev.droidtop.library.settings.CatalogPrefs
import dev.droidtop.library.settings.DocumentPickItem
import dev.droidtop.library.settings.PlayLogStore
import dev.droidtop.library.settings.SettingsScreenRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class FrontendImportCatalogTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private suspend fun importRows(): Map<String, DocumentPickItem> {
        val screen = checkNotNull(SettingsScreenRegistry.get(FrontendImportCatalog.SCREEN_ID))
        return screen.groups(context).flatMap { it.items }.filterIsInstance<DocumentPickItem>().associateBy { it.id }
    }

    private suspend fun pick(row: DocumentPickItem, text: String, charset: java.nio.charset.Charset = Charsets.UTF_8): String {
        val bytes = text.toByteArray(charset)
        val file = File.createTempFile("frontend-import", ".fixture", context.cacheDir)
        try {
            file.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val result = row.onPicked(context, uri)
            assertArrayEquals(bytes, file.readBytes())
            return result
        } finally {
            file.delete()
        }
    }


    @Test
    fun utf16LaunchBoxDocumentsReachTheRegisteredImporter() = runBlocking {
        val row = importRows().getValue("frontend_import_launchbox_platform")
        val missing = "Café-${UUID.randomUUID()}.chd"
        val document = "<LaunchBox><Game><ApplicationPath>$missing</ApplicationPath></Game></LaunchBox>"

        assertEquals("LaunchBox: 0 of 1 games found; 1 not in your library", pick(row, document, Charsets.UTF_16))
    }

    @Test
    fun reportsEmptyAndMalformedDocumentsThroughRegisteredSettingsRows() = runBlocking {
        val rows = importRows()
        val collections = rows.getValue("frontend_import_pegasus_metadata")
        val favourites = rows.getValue("frontend_import_pegasus_favorites")
        val launchBox = rows.getValue("frontend_import_launchbox_platform")

        for (row in listOf(collections, favourites, launchBox)) {
            val intent = row.pickerIntent()
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
            assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
            assertEquals("*/*", intent.type)
        }

        assertEquals("No Pegasus collection in that file", pick(collections, "file: orphan.chd"))
        assertEquals("No favourite in that file", pick(favourites, "  # comment\n\n"))
        assertEquals(
            "No LaunchBox game in that file",
            pick(launchBox, "<LaunchBox><Game><ApplicationPath> </ApplicationPath></Game><Game>"),
        )
    }

    @Test
    fun validPegasusDocumentsReportUnmatchedPathsWithoutChangingSourceFiles() = runBlocking {
        val rows = importRows()
        val absentRom = "${UUID.randomUUID()}.chd"

        assertEquals(
            "1 collections: 0 of 1 games found; 1 not in your library",
            pick(rows.getValue("frontend_import_pegasus_metadata"), "collection: Imported\nfile: ./$absentRom\n"),
        )
        assertEquals(
            "Favourites: 0 of 1 games found; 1 not in your library",
            pick(rows.getValue("frontend_import_pegasus_favorites"), "$absentRom\n$absentRom\n"),
        )
    }

    @Test
    fun repeatedFavouritesKeepTheStoredMarkWithAnOlderLibraryIndex() = runBlocking {
        val rows = importRows()
        val root = File(context.cacheDir, "import-" + UUID.randomUUID()).apply { check(mkdir()) }
        val nes = File(root, "nes").apply { check(mkdir()) }
        val rom = File(nes, "ImportFixture.nes").apply {
            writeBytes(byteArrayOf(0x4e, 0x45, 0x53, 0x1a, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0) + ByteArray(16_384))
        }
        val library = LibraryCore.library(context)
        val database = RomDatabase.get(context)
        val dao = database.romDao()
        val prefs = CatalogPrefs.prefs(context)
        val legacyKey = "droidtop_import_launchbox_played"
        val originalKeys = prefs.getStringSet(legacyKey, null)?.toSet()
        val importedId = UUID.randomUUID().toString()
        val missing = File(nes, "$importedId.nes")
        GamesRootPrefs.addGamesRoot(context, root)
        try {
            library.indexPaths(added = listOf(rom))
            val indexed = library.currentEntriesOf(setOf(LibraryEntryKind.CONSOLE_ROM)).single { it.id == rom.absolutePath }
            assertTrue(!indexed.favorite)
            dao.setFavorite(rom.absolutePath, favorite = true)

            val sql = database.openHelper.writableDatabase
            val quotedId = rom.absolutePath.replace("'", "''")
            sql.execSQL(
                "CREATE TRIGGER reject_redundant_import_favorite BEFORE UPDATE OF favorite ON game_metadata " +
                    "WHEN OLD.id = '$quotedId' AND OLD.favorite = 1 AND NEW.favorite = 1 " +
                    "BEGIN SELECT RAISE(ABORT, 'redundant favorite write'); END",
            )
            try {
                val pegasus = rows.getValue("frontend_import_pegasus_favorites")
                val favorites = "${rom.absolutePath}\n./nes/${rom.name}\n${missing.absolutePath}"
                assertEquals("Favourites: 1 of 3 games found; 2 not in your library", pick(pegasus, favorites))
                assertTrue(dao.getGameMetadataSingle(rom.absolutePath)?.favorite == true)

                prefs.edit().putStringSet(legacyKey, originalKeys.orEmpty() + importedId).apply()
                val historyBefore = PlayLogStore.log(context)[rom.absolutePath]
                val launchBox = rows.getValue("frontend_import_launchbox_platform")
                val game = "<Game><ID>$importedId</ID><ApplicationPath>${rom.absolutePath}</ApplicationPath>" +
                    "<Favorite>true</Favorite><PlayTime>60</PlayTime></Game>"
                val absent = "<Game><ApplicationPath>${missing.absolutePath}</ApplicationPath><Favorite>true</Favorite></Game>"
                repeat(2) {
                    assertEquals(
                        "LaunchBox: 2 of 3 games found; 1 not in your library",
                        pick(launchBox, "<LaunchBox>$game$game$absent</LaunchBox>"),
                    )
                    assertTrue(dao.getGameMetadataSingle(rom.absolutePath)?.favorite == true)
                    assertEquals(historyBefore, PlayLogStore.log(context)[rom.absolutePath])
                    assertEquals(null, dao.getGameMetadataSingle(missing.absolutePath))
                }
            } finally {
                sql.execSQL("DROP TRIGGER reject_redundant_import_favorite")
            }
        } finally {
            val editor = prefs.edit()
            if (originalKeys == null) editor.remove(legacyKey) else editor.putStringSet(legacyKey, originalKeys)
            editor.apply()
            root.deleteRecursively()
            library.indexPaths(removed = listOf(rom))
            dao.deleteGameMetadata(listOf(rom.absolutePath))
            GamesRootPrefs.removeGamesRoot(context, root.absolutePath)
        }
    }
}
