package dev.droidtop.library.settings

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Before

/** What an entry to the Updates page says (mytop-project/tracker#792). */
class UpdatesWaitingTest {
    @Before fun installWords() = WordsForTests.install()
    @Test
    fun `entry says how many are pending without claiming a successful check`() {
        assertEquals("No updates listed", UpdatesWaiting.line(0))
        assertEquals("3 pending", UpdatesWaiting.line(3))
    }

    @Test
    fun `a published count is never negative`() {
        UpdatesWaiting.publish(-2)
        assertEquals(0, UpdatesWaiting.count.value)
        UpdatesWaiting.publish(4)
        assertEquals(4, UpdatesWaiting.count.value)
    }
}
