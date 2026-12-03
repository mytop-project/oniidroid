package dev.droidtop.app.settings

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class BackupMigrationTest {
    @Test
    fun legacyArchiveStagesRecordsAndSettingsForTheNewInstallation() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.oniimediaworks.oniidroid", app.packageName)
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "migration-").toFile()
        try {
            val oldInstall = File(root, "dev.droidtop.app").apply { mkdir() }
            val newInstall = File(root, "com.oniimediaworks.oniidroid").apply { mkdir() }
            val oldRecord = File(oldInstall, "library/games/sample.json").apply {
                parentFile?.mkdirs()
                writeText("""{"title":"Sample game"}""")
            }
            val restoreContext = object : ContextWrapper(app) {
                override fun getFilesDir() = newInstall
                override fun getDatabasePath(name: String) = File(newInstall, "databases/$name")
            }
            val archive = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zip ->
                    fun entry(path: String, value: String) {
                        zip.putNextEntry(ZipEntry(path))
                        zip.write(value.toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                    }
                    entry("manifest.json", """{"format":1,"app":"0.2.0-dev.3547"}""")
                    entry("settings.json", """{"example_enabled":true}""")
                    entry("files/library/games/sample.json", oldRecord.readText())
                    entry("files/play-log.json", "{}")
                }
            }
            val staged = DroidtopBackup.stage(restoreContext, archive.toByteArray().inputStream())
            assertEquals(2, staged.files)
            assertEquals(true, staged.settings?.getBoolean("example_enabled"))
            val brokenTransfer = runCatching {
                DroidtopBackup.stage(restoreContext, archive.toByteArray().inputStream(), verifyComplete = {
                    throw IOException("Synthetic reliable pipe failure")
                })
            }
            assertEquals("Synthetic reliable pipe failure", brokenTransfer.exceptionOrNull()?.message)

            val imported = File(newInstall, "library/games/sample.json")
            assertFalse(imported.exists())
            DroidtopBackup.finishPendingRestore(restoreContext)
            assertEquals("Sample game", JSONObject(imported.readText()).getString("title"))
            assertEquals("{}", File(newInstall, "play-log.json").readText())
            assertEquals(oldRecord.readText(), imported.readText())
        } finally {
            root.deleteRecursively()
        }
    }
}
