package dev.droidtop.app.settings

import dev.droidtop.app.settings.DifferentKeyMigration.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The emergency different-key option's rules (owner, 2026-12-11): off by default, one code, short-lived. */
class DifferentKeyMigrationTest {
    private val start = 1_000_000L
    private val on = State.on(start, "123456", "salt", credentials = false)

    @Test
    fun `it is off by default and for no longer than its window`() {
        assertFalse(State.OFF.isOn(start))
        assertTrue(on.isOn(start))
        assertTrue(on.isOn(start + DifferentKeyMigration.WINDOW_MS - 1))
        assertFalse(on.isOn(start + DifferentKeyMigration.WINDOW_MS))
        // A clock set back can't stretch the window.
        assertFalse(on.isOn(start - 1))
    }

    @Test
    fun `the right code works once`() {
        val (after, ok) = on.check("123456", start + 1)
        assertTrue(ok)
        assertFalse(after.check("123456", start + 2).second)
        // Still on until the stream or the window ends it, so the approval screen can confirm.
        assertTrue(after.isOn(start + 2))
    }

    @Test
    fun `three wrong codes turn it off`() {
        var state = on
        repeat(DifferentKeyMigration.MAX_ATTEMPTS - 1) {
            val (next, ok) = state.check("000000", start + 1)
            assertFalse(ok)
            assertTrue(next.isOn(start + 1))
            state = next
        }
        val (last, ok) = state.check("000000", start + 1)
        assertFalse(ok)
        assertEquals(State.OFF, last)
        assertFalse(last.check("123456", start + 1).second)
    }

    @Test
    fun `an expired option refuses even the right code`() {
        val (after, ok) = on.check("123456", start + DifferentKeyMigration.WINDOW_MS)
        assertFalse(ok)
        assertEquals(State.OFF, after)
    }

    @Test
    fun `the code is never kept in the clear`() {
        assertFalse(on.codeHash.contains("123456"))
        assertEquals(64, on.codeHash.length)
    }
}
