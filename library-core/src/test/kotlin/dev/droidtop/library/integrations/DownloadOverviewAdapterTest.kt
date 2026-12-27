package dev.droidtop.library.integrations

import dev.droidtop.library.settings.DownloadPhase
import dev.droidtop.library.settings.DownloadsDashboard
import dev.droidtop.library.settings.DownloadTransferBytes
import dev.droidtop.shared.downloads.JobNumbers
import dev.droidtop.shared.downloads.JobState
import org.junit.Assert.*
import org.junit.Test

class DownloadOverviewAdapterTest {
    @Test fun realJobStatesAreMappedWithoutAnInventedScheduler() {
        assertEquals(DownloadPhase.ACTIVE, downloadPhase(JobState.RUNNING, false))
        for (state in listOf(JobState.HELD, JobState.WAITING_FOR_NETWORK, JobState.WAITING_TO_RETRY))
            assertEquals(DownloadPhase.WAITING, downloadPhase(state, false))
        assertEquals(DownloadPhase.PAUSED, downloadPhase(JobState.PAUSED, false))
        assertEquals(DownloadPhase.NEEDS_ATTENTION, downloadPhase(JobState.FAILED, false))
        assertEquals(DownloadPhase.NEEDS_ATTENTION, downloadPhase(JobState.DONE, true))
        assertEquals(DownloadPhase.FINISHED, downloadPhase(JobState.DONE, false))
    }

    @Test fun nontransferByteReportsDoNotEnterAggregateAndUnknownTransferHidesIt() {
        val real = downloadEntry("real", JobState.RUNNING, false, "real", true, JobNumbers(bytesDone = 60, bytesTotal = 100))
        val background = downloadEntry("background", JobState.RUNNING, false, "background", false, JobNumbers(bytesDone = 1000, bytesTotal = 1000))
        assertNull(background.bytes)
        assertEquals(DownloadTransferBytes(60, 100), DownloadsDashboard(listOf(background, real)).activeTransferBytes)
        val unknown = downloadEntry("unknown", JobState.RUNNING, false, "unknown", true, JobNumbers(bytesDone = 20, bytesTotal = -1))
        val dashboard = DownloadsDashboard(listOf(background, real, unknown))
        assertEquals(2, dashboard.activeTransferCount)
        assertNull(dashboard.activeTransferBytes)
        assertEquals(listOf("real", "unknown", "background"), dashboard.inPhase(DownloadPhase.ACTIVE).map { it.id })
    }

    @Test fun sameJobIdentitySurvivesPauseWaitAndSuccessfulCompletion() {
        val states = listOf(JobState.RUNNING, JobState.HELD, JobState.PAUSED, JobState.DONE)
        for (state in states)
            assertEquals("same", downloadEntry("same", state, false, "payload", true, null).id)
    }
}
