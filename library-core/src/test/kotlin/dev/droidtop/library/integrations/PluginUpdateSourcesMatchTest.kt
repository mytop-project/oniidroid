package dev.droidtop.library.integrations

import dev.droidtop.pluginhost.PluginReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A source's `match` reply (docs/plugin-api.md 3 A6): no reply or a failed one is an [java.io.IOException] with a reason,
 * so the automatic pass of "Identify a local game" can tell a source that failed from one that knows no record.
 */
class PluginUpdateSourcesMatchTest {
    private fun fails(reply: PluginReply?): String? = runCatching { PluginUpdateSources.matchReply("threads", reply) }
        .exceptionOrNull()?.also { assertTrue(it is java.io.IOException) }?.message

    @Test
    fun `no reply or a failed reply is a failed call with its reason`() {
        assertEquals("The source threads is not installed or not running", fails(null))
        assertEquals("the site is down", fails(PluginReply.parse("""{"ok":false,"error":{"code":"FAILED","message":"the site is down"}}""")))
    }

    @Test
    fun `an ok reply, even with no candidates, is an answer`() {
        val ok = PluginReply.parse("""{"ok":true,"data":{"candidates":[]}}""")
        assertSame(ok, PluginUpdateSources.matchReply("threads", ok))
    }
}
