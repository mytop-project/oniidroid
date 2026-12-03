package dev.droidtop.app.settings

import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.droidtop.library.settings.DocumentPickItem
import dev.droidtop.library.settings.SettingsScreenRegistry
import kotlinx.coroutines.runBlocking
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

    private suspend fun pick(row: DocumentPickItem, text: String): String {
        val file = File.createTempFile("frontend-import", ".fixture", context.cacheDir)
        try {
            file.writeText(text)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val result = row.onPicked(context, uri)
            assertEquals(text, file.readText())
            return result
        } finally {
            file.delete()
        }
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
}
