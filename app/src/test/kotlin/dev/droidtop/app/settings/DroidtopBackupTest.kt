package dev.droidtop.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import dev.droidtop.library.integrations.PluginRestoreHints
import org.junit.Test

/** What a "Restore droidtop" archive may put where (mytop-project/tracker#625): only its own files, never outside them. */
class DroidtopBackupTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `legacy archive keeps plugin ids in a staged review checklist`() {
        val archive = archiveOf(
            "manifest.json" to """{"format":1}""",
            "plugins.json" to """[{"id":"alpha.source","origin":"alpha","label":"Source","version":"1.0"}]""",
        )
        val pending = tmp.newFolder()
        val staged = DroidtopBackup.readArchive(archive.inputStream(), pending, includePluginData = false)
        assertEquals(listOf("alpha.source"), staged.pluginHints.plugins.map { it.id })
        assertEquals(staged.pluginHints, PluginRestoreHints.read(File(pending, PluginRestoreHints.FILE_NAME)))
        assertFalse(File(pending, "files/plugins").exists())
        assertFalse(File(pending, "files/plugin-catalogs.json").exists())
    }

    @Test
    fun `archive catalog addresses are staged as untrusted hints only`() {
        val archive = archiveOf(
            "manifest.json" to """{"format":1}""",
            "catalogs.json" to """[{"id":"alpha/catalog","name":"Alpha","indexUrl":"https://example.com/index.json","masterKey":"not-a-key","acceptedDisclaimer":100}]""",
            "files/plugin-catalogs.json" to """[{"id":"untrusted"}]""",
            "files/plugins/state.json" to """{"enabled":true}""",
        )
        val pending = tmp.newFolder()
        val staged = DroidtopBackup.readArchive(archive.inputStream(), pending, includePluginData = false)
        val file = File(pending, PluginRestoreHints.FILE_NAME)
        assertTrue(file.isFile)
        assertEquals("alpha/catalog", staged.pluginHints.catalogs.single().id)
        assertFalse(file.readText().contains("masterKey"))
        assertFalse(file.readText().contains("acceptedDisclaimer"))
        assertFalse(File(pending, "files/plugin-catalogs.json").exists())
        assertFalse(File(pending, "files/plugins/state.json").exists())
    }

    private fun archiveOf(vararg entries: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, body) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    @Test
    fun `the archive's own files go where they came from`() {
        assertEquals("files/library/games/ab/cd.json", DroidtopBackup.destinationOf("files/library/games/ab/cd.json"))
        assertEquals("files/play-log.json", DroidtopBackup.destinationOf("files/play-log.json"))
        assertEquals("databases/droidtop-play-history.db", DroidtopBackup.destinationOf("databases/droidtop-play-history.db"))
        assertEquals("databases/droidtop-rom-cache.db", DroidtopBackup.destinationOf("databases/droidtop-rom-cache.db"))
    }

    @Test
    fun `anything else, and anything climbing out, is skipped`() {
        assertNull(DroidtopBackup.destinationOf("files/library/games/../../shared_prefs/x.xml"))
        assertNull(DroidtopBackup.destinationOf("../evil"))
        assertNull(DroidtopBackup.destinationOf("/data/data/x"))
        assertNull(DroidtopBackup.destinationOf("files/plugins/some/plugin.bin"))
        assertNull(DroidtopBackup.destinationOf("files/library/games/"))
        assertNull(DroidtopBackup.destinationOf("databases/droidtop-library-index.db"))
        assertNull(DroidtopBackup.destinationOf("databases/../shared_prefs/x.xml"))
        assertNull(DroidtopBackup.destinationOf("files\\library\\games\\x"))
        assertNull(DroidtopBackup.destinationOf(DroidtopBackup.SETTINGS))
    }

    @Test
    fun `the remote desktop pairing goes only into windowcast's own folder`() {
        assertEquals("files/windowcast/client-identity.key", DroidtopBackup.pairingDestinationOf("windowcast/client-identity.key"))
        assertEquals("files/windowcast/client-trusted-hosts", DroidtopBackup.pairingDestinationOf("windowcast/client-trusted-hosts"))
        assertNull(DroidtopBackup.pairingDestinationOf("windowcast/../shared_prefs/x.xml"))
        assertNull(DroidtopBackup.pairingDestinationOf("windowcast/"))
        assertNull(DroidtopBackup.pairingDestinationOf("windowcast"))
        assertNull(DroidtopBackup.pairingDestinationOf("windowcast\\x"))
        assertNull(DroidtopBackup.pairingDestinationOf("files/windowcast/client-identity.key"))
        // An ordinary archive entry never names the pairing, so a file backup can't carry or plant one.
        assertNull(DroidtopBackup.destinationOf("windowcast/client-identity.key"))
        assertNull(DroidtopBackup.destinationOf("files/windowcast/client-identity.key"))
    }
}
