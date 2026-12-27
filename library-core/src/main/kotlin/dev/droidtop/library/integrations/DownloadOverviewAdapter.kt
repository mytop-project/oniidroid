package dev.droidtop.library.integrations

import dev.droidtop.library.settings.DownloadDashboardEntry
import dev.droidtop.library.settings.DownloadPhase
import dev.droidtop.library.settings.DownloadTransferBytes
import dev.droidtop.shared.downloads.JobNumbers
import dev.droidtop.shared.downloads.JobState

/** Pure host-to-shared projection. Real queue and report state, not a second scheduler. */
internal fun downloadPhase(state: JobState, reportNeedsAttention: Boolean): DownloadPhase = when (state) {
    JobState.RUNNING -> DownloadPhase.ACTIVE
    JobState.HELD, JobState.WAITING_FOR_NETWORK, JobState.WAITING_TO_RETRY -> DownloadPhase.WAITING
    JobState.PAUSED -> DownloadPhase.PAUSED
    JobState.FAILED -> DownloadPhase.NEEDS_ATTENTION
    JobState.DONE -> if (reportNeedsAttention) DownloadPhase.NEEDS_ATTENTION else DownloadPhase.FINISHED
}

internal fun <T> downloadEntry(
    id: String,
    state: JobState,
    reportNeedsAttention: Boolean,
    value: T,
    isTransfer: Boolean,
    numbers: JobNumbers?,
): DownloadDashboardEntry<T> = DownloadDashboardEntry(
    id = id,
    phase = downloadPhase(state, reportNeedsAttention),
    value = value,
    isTransfer = isTransfer,
    bytes = numbers?.takeIf { isTransfer }?.let { DownloadTransferBytes.knownOrNull(it.bytesDone, it.bytesTotal) },
)
