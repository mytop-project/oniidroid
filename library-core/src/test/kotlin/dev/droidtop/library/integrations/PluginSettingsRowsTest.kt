package dev.droidtop.library.integrations

import dev.droidtop.pluginhost.PluginErrorCode
import dev.droidtop.pluginhost.PluginReply
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** A declared setting's `when` is decided on states droidtop already knows, with no plugin call (mytop-project/tracker#880). */
class PluginSettingsRowsTest {

    @Test
    fun `settings keeps a provider reply received within budget`() = runTest {
        val reply = PluginReply.error(PluginErrorCode.UNSUPPORTED, "No settings available")
        assertSame(reply, PluginSettingsRows.awaitReply(timeoutMs = 5_000) { reply })
    }

    @Test
    fun `settings produces a timeout when the provider never replies`() = runTest {
        val reply = PluginSettingsRows.awaitReply(timeoutMs = 10) { awaitCancellation() }
        assertEquals(PluginErrorCode.TIMEOUT, reply.code)
    }

    private val signedIn = PluginSettingsRows.States(signedIn = true, computerPaired = false, granted = setOf("web.session"))
    private val signedOut = signedIn.copy(signedIn = false)

    @Test
    fun `when shows a row only while its state holds, and not inverts it`() {
        assertTrue(PluginSettingsRows.holds(null, signedOut))
        assertTrue(PluginSettingsRows.holds("web.session.signed_in", signedIn))
        assertFalse(PluginSettingsRows.holds("web.session.signed_in", signedOut))
        assertTrue(PluginSettingsRows.holds("not web.session.signed_in", signedOut))
        assertFalse(PluginSettingsRows.holds("computer.paired", signedIn))
        assertTrue(PluginSettingsRows.holds("permission:web.session", signedIn))
        assertFalse(PluginSettingsRows.holds("permission:net.any", signedIn))
    }
}
