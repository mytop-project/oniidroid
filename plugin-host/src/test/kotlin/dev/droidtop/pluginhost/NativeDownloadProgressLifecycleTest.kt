package dev.droidtop.pluginhost

import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class NativeDownloadProgressLifecycleTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `a paused attempt cannot overwrite the resumed download checkpoint`() = runTest {
        val jobs = PluginJobsCenter
        val dispatcher = jobs.nativeDispatcher
        jobs.nativeDispatcher = StandardTestDispatcher(testScheduler)
        var attempt = 0
        val file = File(temp.root, "partial.txt")
        val finish = CompletableDeferred<Unit>()
        val kind = "test_native_download_pause_progress"
        jobs.registerNative(kind, download = true) { _, checkpoint, report ->
            when (++attempt) {
                1 -> {
                    file.writeText("abc")
                    report(10, "Old first", "checkpoint-before-pause")
                    report(15, "Old pending", "checkpoint-before-pause")
                    awaitCancellation()
                }
                2 -> {
                    assertEquals("checkpoint-before-pause", checkpoint)
                    file.appendText("def")
                    report(60, "Resumed", "checkpoint-after-resume")
                    finish.await()
                    "Downloaded"
                }
                else -> error("Unexpected attempt")
            }
        }
        var id: String? = null
        try {
            id = requireNotNull(jobs.startNative(null, kind, "Synthetic download"))
            runCurrent()
            assertEquals("Old first", jobs.find(id)?.statusLine)
            assertTrue(jobs.pause(id))
            assertTrue(jobs.resume(id))
            runCurrent()
            assertEquals("Resumed", jobs.find(id)?.statusLine)
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals("abcdef", file.readText())
            assertEquals(60, jobs.find(id)?.percent)
            assertEquals("Resumed", jobs.find(id)?.statusLine)
            assertEquals("checkpoint-after-resume", jobs.find(id)?.resumePayload)
            finish.complete(Unit)
            runCurrent()
            assertEquals(JobState.DONE, jobs.find(id)?.state)
        } finally {
            id?.let { if (!jobs.clear(it)) jobs.cancel(it) }
            runCurrent()
            jobs.nativeDispatcher = dispatcher
        }
    }

    @Test fun `the active attempt still publishes a trailing report`() = runTest {
        val jobs = PluginJobsCenter
        val dispatcher = jobs.nativeDispatcher
        jobs.nativeDispatcher = StandardTestDispatcher(testScheduler)
        val kind = "test_native_download_trailing_progress"
        jobs.registerNative(kind, download = true) { _, _, report ->
            report(10, "Receiving", "checkpoint")
            report(25, "Receiving more", null)
            awaitCancellation()
        }
        var id: String? = null
        try {
            id = requireNotNull(jobs.startNative(null, kind, "Synthetic download"))
            runCurrent()
            assertEquals(10, jobs.find(id)?.percent)
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(25, jobs.find(id)?.percent)
            assertEquals("Receiving more", jobs.find(id)?.statusLine)
            assertEquals("checkpoint", jobs.find(id)?.resumePayload)
            assertTrue(jobs.pause(id))
            runCurrent()
            assertEquals(JobState.PAUSED, jobs.find(id)?.state)
        } finally {
            id?.let(jobs::cancel)
            runCurrent()
            jobs.nativeDispatcher = dispatcher
        }
    }

    @Test fun `cancel removes a pending report and invokes cleanup once`() = runTest {
        val jobs = PluginJobsCenter
        val dispatcher = jobs.nativeDispatcher
        jobs.nativeDispatcher = StandardTestDispatcher(testScheduler)
        val file = File(temp.root, "cancel.txt")
        val calls = AtomicInteger()
        val cleaned = CompletableDeferred<String?>()
        val kind = "test_native_download_cancel_progress"
        jobs.registerNative(kind, onCancel = { _, _, checkpoint ->
            calls.incrementAndGet()
            file.delete()
            cleaned.complete(checkpoint)
        }, download = true) { _, _, report ->
            file.writeText("abc")
            report(10, "Receiving", "checkpoint")
            report(15, "Receiving more", null)
            awaitCancellation()
        }
        var id: String? = null
        try {
            id = requireNotNull(jobs.startNative(null, kind, "Synthetic download"))
            runCurrent()
            assertTrue(file.isFile)
            assertTrue(jobs.cancel(id))
            assertEquals("checkpoint", cleaned.await())
            advanceTimeBy(1_000)
            runCurrent()
            assertNull(jobs.find(id))
            assertEquals(1, calls.get())
            assertTrue(!file.exists())
        } finally {
            id?.let(jobs::cancel)
            runCurrent()
            jobs.nativeDispatcher = dispatcher
        }
    }
}
