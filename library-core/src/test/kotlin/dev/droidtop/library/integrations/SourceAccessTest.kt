package dev.droidtop.library.integrations

import dev.droidtop.pluginhost.PluginErrorCode
import dev.droidtop.pluginhost.PluginWebAccount
import dev.droidtop.pluginhost.SourceFailures
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What a source last needed of the person (the UI review, owner, 2026-12-11): the saved-list search and the source's
 * page say it, with its Sign in, rather than "stopped" or nothing.
 */
class SourceAccessTest {
    @Test
    fun `a failed answer's code says what it needs`() {
        assertEquals(PluginWebAccount.Need.SIGN_IN, SourceAccess.accessOf(PluginErrorCode.SIGN_IN_REQUIRED, null))
        assertEquals(PluginWebAccount.Need.BROWSER_CHECK, SourceAccess.accessOf(PluginErrorCode.BROWSER_CHECK_REQUIRED, null))
        assertEquals(null, SourceAccess.accessOf(PluginErrorCode.OFFLINE, "Unable to resolve host"))
        assertEquals(null, SourceAccess.accessOf(null, null))
    }

    @Test
    fun `the last answer is remembered until one that needed nothing`() {
        SourceAccess.note("test.source", PluginWebAccount.Need.SIGN_IN)
        assertEquals(PluginWebAccount.Need.SIGN_IN, SourceAccess.of("test.source"))
        assertEquals(SourceFailures.NEEDS_SIGN_IN, SourceAccess.sentence(SourceAccess.of("test.source")!!))
        SourceAccess.note("test.source", null)
        assertEquals(null, SourceAccess.of("test.source"))
    }

    @Test
    fun `a need is worded as the reply it stands for`() {
        assertEquals(PluginErrorCode.SIGN_IN_REQUIRED, SourceAccess.codeOf(PluginWebAccount.Need.SIGN_IN))
        assertEquals(PluginErrorCode.BROWSER_CHECK_REQUIRED, SourceAccess.codeOf(PluginWebAccount.Need.BROWSER_CHECK))
        assertEquals(false, SourceAccess.siteKnown(null))
    }
}
