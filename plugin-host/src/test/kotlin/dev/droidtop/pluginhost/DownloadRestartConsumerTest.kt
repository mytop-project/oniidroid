package dev.droidtop.pluginhost

import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadRestartConsumerTest {
    @Test
    fun aRetriedDownloadDoesNotReplaceAnotherDownloadsRestoredCheckpoint(): Unit = runBlocking {
        val snapshot = Files.createTempFile("download-restart", ".json").toFile()
        val jobs = PluginJobsCenter
        val dispatcher = jobs.nativeDispatcher
        val kind = "test_two_download_restart"
        val runningArgs = mapOf("url" to "https://example.invalid/first.zip", "name" to "first.zip")
        val failedArgs = mapOf("url" to "https://example.invalid/second.zip", "name" to "second.zip")
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val reattached = CompletableDeferred<Pair<Map<String, String>, String?>>()
        val finishRestored = CompletableDeferred<Unit>()
        val retried = CompletableDeferred<Pair<Map<String, String>, String?>>()
        val failedAttempts = AtomicInteger()
        val ids = mutableListOf<String>()
        jobs.nativeDispatcher = Dispatchers.Default
        try {
            jobs.registerNative(kind, reattachOnRestart = true, download = true) { args, checkpoint, report ->
                when (args) {
                    runningArgs -> if (checkpoint == null) {
                        try {
                            val numbers = JobNumbers(bytesDone = 7, bytesTotal = 20)
                            report(DownloadJobs.percentOf(-1, numbers.bytesDone, numbers.bytesTotal), "Receiving first.zip", "first-byte-7")
                            started.complete(Unit)
                            awaitCancellation()
                        } finally {
                            stopped.complete(Unit)
                        }
                    } else {
                        reattached.complete(args to checkpoint)
                        finishRestored.await()
                        "first.zip resumed"
                    }
                    failedArgs -> {
                        if (failedAttempts.incrementAndGet() == 1) error("Synthetic transfer failure")
                        retried.complete(args to checkpoint)
                        "second.zip retried"
                    }
                    else -> error("Unexpected download arguments")
                }
            }
            val running = requireNotNull(jobs.startNative(null, kind, "First download", runningArgs)).also(ids::add)
            val failed = requireNotNull(jobs.startNative(null, kind, "Second download", failedArgs)).also(ids::add)
            withTimeout(5_000) { started.await() }
            val failedEntry = done(failed)
            assertEquals(JobState.FAILED, failedEntry.state)
            val runningEntry = requireNotNull(jobs.find(running))
            assertEquals(JobState.RUNNING, runningEntry.state)
            assertEquals(jobPercent(-1, JobNumbers(bytesDone = 7, bytesTotal = 20)), runningEntry.shownPercent)
            assertEquals(35, runningEntry.shownPercent)

            snapshot.writeText(jobs.encodeEntries(listOf(runningEntry, failedEntry)))
            assertTrue(jobs.cancel(running))
            withTimeout(5_000) { stopped.await() }
            assertTrue(jobs.clear(failed))
            assertNull(jobs.find(running))
            assertNull(jobs.find(failed))

            val restored = jobs.decodeEntries(snapshot.readText()).associateBy { it.jobId }
            assertEquals(setOf(running, failed), restored.keys)
            assertEquals(35, restored.getValue(running).shownPercent)
            assertEquals(JobState.PAUSED, restored.getValue(running).state)
            assertEquals(JobState.FAILED, restored.getValue(failed).state)
            assertTrue(restored.getValue(failed).retryable)
            jobs.restore(restored.values.toList())
            assertEquals(runningArgs to "first-byte-7", withTimeout(5_000) { reattached.await() })

            val retry = requireNotNull(jobs.retry(null, failed)).also(ids::add)
            assertNotEquals(failed, retry)
            assertEquals(failedArgs to null, withTimeout(5_000) { retried.await() })
            assertEquals(JobState.DONE, done(retry).state)
            assertEquals(retry, jobs.followed(failed))
            assertEquals("first-byte-7", jobs.find(running)?.resumePayload)
            assertEquals(JobState.RUNNING, jobs.find(running)?.state)
            finishRestored.complete(Unit)
            assertEquals("first.zip resumed", done(running).result?.values?.get("summary"))
        } finally {
            ids.forEach { if (!jobs.clear(it)) jobs.cancel(it) }
            jobs.nativeDispatcher = dispatcher
            snapshot.delete()
        }
    }

    private suspend fun done(id: String): PluginJobsCenter.Entry = withTimeout(5_000) {
        var entry = PluginJobsCenter.find(id)
        while (entry?.done != true) {
            delay(5)
            entry = PluginJobsCenter.find(id)
        }
        requireNotNull(entry)
    }
}
