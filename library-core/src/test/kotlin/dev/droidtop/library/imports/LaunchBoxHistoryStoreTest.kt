package dev.droidtop.library.imports

import dev.droidtop.library.settings.PlayLogStore
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class LaunchBoxHistoryStoreTest {
    @Test
    fun `failed write leaves both history and marker unchanged and retry records once`() {
        val context = RuntimeEnvironment.getApplication()
        val gameId = "test-rom"
        val start = 1_700_000_000_000L
        val end = start + 15_000
        val temporary = File(context.filesDir, "play-log.json.tmp")
        PlayLogStore.record(context, gameId, "Test", null, start, end)
        fun importSession() = PlayLogStore.recordImported(context, "source-id", gameId, "Test", null, start, end)

        assertTrue(temporary.mkdir())
        try {
            assertTrue(runCatching { importSession() }.exceptionOrNull() is IOException)
            assertEquals(15L, PlayLogStore.log(context).getValue(gameId).totalSeconds)
        } finally {
            assertTrue(temporary.delete())
        }

        assertTrue(importSession())
        assertEquals(30L, PlayLogStore.log(context).getValue(gameId).totalSeconds)
        PlayLogStore.record(context, gameId, "Test", null, start, end)
        assertFalse(importSession())
        assertEquals(45L, PlayLogStore.log(context).getValue(gameId).totalSeconds)
    }
}
