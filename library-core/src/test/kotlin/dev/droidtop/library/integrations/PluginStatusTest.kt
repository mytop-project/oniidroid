package dev.droidtop.library.integrations

import dev.droidtop.library.settings.StatusMark
import dev.droidtop.pluginhost.GrantState
import dev.droidtop.pluginhost.PluginGrants
import dev.droidtop.pluginhost.PluginPermissions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A plugin's status glyph from its state (mytop-project/tracker#644: quiet when good, attention over work under way). */
class PluginStatusTest {
    @Test
    fun `a plugin that runs well has no glyph, and work under way turns a ring`() {
        assertNull(PluginStatus.markOf("Running", working = false))
        assertEquals(StatusMark.WORKING, PluginStatus.markOf("Running", working = true))
        assertEquals(StatusMark.WORKING, PluginStatus.markOf("Waiting", working = true))
    }

    @Test
    fun `what needs the person outranks work, and what cannot run is an error`() {
        listOf("Needs approval", "Needs an update", "Needs setup", "Wants new access", "Update available").forEach {
            assertEquals(it, StatusMark.ATTENTION, PluginStatus.markOf(it, working = true))
        }
        assertEquals(StatusMark.ERROR, PluginStatus.markOf("Stopped", working = false))
        assertEquals(StatusMark.ERROR, PluginStatus.markOf("Denied", working = false))
        assertNull(PluginStatus.markOf("Off", working = false))
    }

    private fun source(point: String) = dev.droidtop.pluginhost.PluginRecord(
        manifest = dev.droidtop.pluginhost.PluginManifest(
            id = "acme.source", origin = "acme", label = "Source", description = null, version = "1.0",
            kind = dev.droidtop.pluginhost.PluginKind.NATIVE_BUNDLE, capabilities = emptySet(),
            contractVersion = dev.droidtop.pluginhost.PLUGIN_MANIFEST_CONTRACT_VERSION, requestsRoot = false, abis = emptySet(),
            entryClass = "x", payload = emptyList(),
            v2 = dev.droidtop.pluginhost.V2Declarations(provides = listOf(dev.droidtop.pluginhost.ProvidedPoint(point))),
        ),
        archiveDigest = "c".repeat(64),
        trust = dev.droidtop.pluginhost.PluginTrustState.APPROVED,
        enabled = true,
        rootApproved = false,
        disabledReason = null,
    )

    private fun word(record: dev.droidtop.pluginhost.PluginRecord, state: GrantState?) = PluginStatus.of(
        record,
        PluginGrants.Snapshot(states = state?.let { mapOf(PluginPermissions.PROVIDE_PREFIX + AcquireContentSources.SOURCES_POINT to it) } ?: emptyMap()),
        runtimeNeed = null,
        updateAvailable = false,
        waiting = null,
    ).word

    @Test
    fun `a source whose Get games permission is Blocked can't get games, and is never Running`() {
        // UI review 2026-12-11 item 8.
        val record = source(AcquireContentSources.SOURCES_POINT)
        assertEquals(PluginStatus.CANT_GET_GAMES, word(record, GrantState.DENIED))
        // The person's choice: said plainly, never flagged.
        assertNull(PluginStatus.markOf(PluginStatus.CANT_GET_GAMES, working = false))
        assertEquals("Running", word(record, GrantState.GRANTED))
        // Ask first asks when a search needs it: not blocked.
        assertEquals("Running", word(record, GrantState.ASK))
        // A plugin that gives no games is never "Can't get games", whatever the stored state.
        assertEquals("Running", word(source("ui.status_tile"), GrantState.DENIED))
    }

    @Test
    fun `a status facet's state is the host's glyph, quiet when good`() {
        assertEquals(StatusMark.WORKING, PluginViews.markOf("busy"))
        assertEquals(StatusMark.ATTENTION, PluginViews.markOf("warning"))
        assertEquals(StatusMark.ERROR, PluginViews.markOf("error"))
        listOf("ok", "on", "off", null).forEach { assertNull(PluginViews.markOf(it)) }
    }
}
