package dev.droidtop.pluginhost

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [Legacy] is the removed jobPercent, verbatim from develop c469d67b8; the names droidtop keeps over mytop-downloads
 * must answer every sample as it did (mytop-project/tracker#960 step 1.7). Delete [Legacy] once the shared model has
 * shipped.
 */
class JobModelParityTest {
    private object Legacy {
        fun jobPercent(percent: Int, numbers: JobNumbers?): Int = when {
            percent >= 0 -> percent.coerceAtMost(100)
            numbers == null -> -1
            numbers.bytesTotal > 0 && numbers.bytesDone >= 0 -> (numbers.bytesDone * 100 / numbers.bytesTotal).toInt().coerceIn(0, 100)
            numbers.itemsTotal > 0 && numbers.itemsDone >= 0 -> (numbers.itemsDone * 100 / numbers.itemsTotal).coerceIn(0, 100)
            else -> -1
        }
    }

    private val percents = listOf(-5, -1, 0, 1, 50, 100, 101, 999)
    private val longs = listOf(-1L, 0L, 1L, 7L, 100L, 1_000_000_007L)
    private val ints = listOf(-1, 0, 1, 3, 10)

    @Test
    fun `the aliases keep the entry names and order callers persist and compare by`() {
        assertEquals(
            listOf("RUNNING", "WAITING_FOR_NETWORK", "WAITING_TO_RETRY", "HELD", "PAUSED", "DONE", "FAILED"),
            JobState.values().map { it.name },
        )
        assertEquals(listOf("NETWORK", "RETRY"), WaitReason.values().map { it.name })
        assertEquals(JobWait(WaitReason.RETRY, 5L), JobWait(reason = WaitReason.RETRY, untilMs = 5L))
        assertEquals(JobNumbers(-1, -1, -1, -1, -1, -1), JobNumbers())
    }

    @Test
    fun `jobPercent agrees with the removed code over a grid of numbers`() {
        val all = mutableListOf<JobNumbers?>(null)
        for (done in longs) for (total in longs) for (id in ints) for (it in ints) {
            all += JobNumbers(bytesDone = done, bytesTotal = total, itemsDone = id, itemsTotal = it)
        }
        var checked = 0
        for (p in percents) for (n in all) {
            assertEquals("$p $n", Legacy.jobPercent(p, n), jobPercent(p, n))
            checked++
        }
        assertEquals(percents.size * all.size, checked)
    }
}
