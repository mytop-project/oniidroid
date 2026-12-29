package dev.droidtop.library

import org.junit.Assert.*
import org.junit.Test

class SourceAttemptThrottleTest {
    @Test fun `failed attempt without an answer still throttles background and manual checks`() {
        val throttle = SourceAttemptThrottle<String>()
        assertTrue(throttle.due("a", null, 1_000, 60))
        throttle.attempted(listOf("a"), 1_000)
        assertFalse(throttle.due("a", null, 1_059, 60))
        assertTrue(throttle.due("a", null, 1_060, 60))
        assertFalse(throttle.due("a", null, 1_060, 360))
        assertTrue(throttle.due("b", null, 1_060, 360))
    }

    @Test fun `persisted answers and new attempts each keep their own most recent timestamp`() {
        val throttle = SourceAttemptThrottle<String>()
        throttle.attempted(listOf("a"), 1_000)
        assertFalse(throttle.due("a", 1_100, 1_130, 60))
        assertFalse(throttle.due("a", 999, 1_030, 60))
        throttle.retain(emptySet())
        assertTrue(throttle.due("a", null, 1_030, 60))
    }
}
