package dev.droidtop.runtime.windows

import dev.droidtop.library.StoreMarker
import dev.droidtop.library.StoreUpdate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreUpdateResultTest {
    private val checked = 1000L
    private val marker = StoreMarker("gog", "42", "old-build")
    private val proof = StoreMarkerProof.from(marker)
    private val window = 6000L
    private fun result(update: StoreUpdate) = StoreUpdateResult(update, "new-build", checked, proof)

    @Test fun `a cached answer is tied to the exact store game and installed build`() {
        for (update in listOf(StoreUpdate.AVAILABLE, StoreUpdate.CURRENT)) {
            val answer = result(update)
            assertTrue(answer.appliesTo(marker, checked + 1, window))
            assertFalse(answer.appliesTo(marker.copy(buildId = "new-build"), checked + 1, window))
            assertFalse(answer.appliesTo(marker.copy(storeId = "epic"), checked + 1, window))
            assertFalse(answer.appliesTo(marker.copy(gameId = "43"), checked + 1, window))
            assertFalse(answer.appliesTo(marker.copy(buildId = null), checked + 1, window))
            assertFalse(answer.appliesTo(marker.copy(buildId = " "), checked + 1, window))
            assertFalse(answer.appliesTo(null, checked + 1, window))
        }
    }

    @Test fun `a normal store answer is never a marker answer`() {
        val answer = StoreUpdateResult(StoreUpdate.CURRENT, null, checked)
        assertTrue(answer.appliesTo(null, checked + 1, window))
        assertFalse(answer.appliesTo(marker, checked + 1, window))
        assertFalse(answer.appliesTo(marker.copy(buildId = null), checked + 1, window))
    }

    @Test fun `neither expired nor future answers are current even with matching marker`() {
        val answer = result(StoreUpdate.AVAILABLE)
        assertFalse(answer.appliesTo(marker, checked - 1, window))
        assertFalse(answer.appliesTo(marker, checked + window, window))
        assertTrue(answer.appliesTo(marker, checked + window - 1, window))
    }
}
