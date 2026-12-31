package dev.droidtop.library.integrations

import dev.droidtop.pluginhost.PluginCapability
import dev.droidtop.pluginhost.PluginKind
import dev.droidtop.pluginhost.PluginManifest
import dev.droidtop.pluginhost.PluginRecord
import dev.droidtop.pluginhost.PluginTrustState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The discovery sources group of Game sources and Downloads' Sources: one row per plugin, ready or blocked, no store duplicates. */
class DiscoverySourcesTest {
    private fun listing(id: String, label: String, state: SourceState = SourceState.READY) = SourceListing(
        PluginRecord(
            manifest = PluginManifest(
                id = id,
                origin = "acme",
                label = label,
                description = null,
                version = "1.0",
                kind = PluginKind.NATIVE_BUNDLE,
                capabilities = setOf(PluginCapability.ACQUIRE_CONTENT),
                contractVersion = 2,
                requestsRoot = false,
                abis = emptySet(),
                entryClass = "x",
                payload = emptyList(),
            ),
            archiveDigest = "a".repeat(64),
            trust = PluginTrustState.APPROVED,
            enabled = true,
            rootApproved = false,
            disabledReason = null,
        ),
        state,
    )

    @Test
    fun `every listed plugin is one row in label order, blocked ones with their state`() {
        val rows = DiscoverySources.rows(
            listOf(listing("b.src", "Beta", SourceState.WAITING_FOR_APPROVAL), listing("a.src", "alpha"), listing("c.src", "Gamma", SourceState.DENIED)),
            emptyMap(),
        )
        assertEquals(listOf("alpha", "Beta", "Gamma"), rows.map { it.label })
        assertEquals(listOf(true, false, false), rows.map { it.ready })
        assertEquals("Waiting for your approval", rows[1].value)
        assertEquals("Denied", rows[2].value)
    }

    @Test
    fun `a plugin that is a source and a store is one row that says it is also a store`() {
        val rows = DiscoverySources.rows(listOf(listing("both", "Both"), listing("both", "Both")), mapOf("bothshop" to "both", "bothalt" to "both"))
        val row = rows.single()
        assertEquals(listOf("bothalt", "bothshop"), row.storeIds)
        assertEquals("Ready · also a store", row.value)
    }

    @Test
    fun `a plugin that is only a store has no discovery row`() {
        val rows = DiscoverySources.rows(listOf(listing("src", "Source")), mapOf("shop" to "store.only"))
        assertEquals(listOf("src"), rows.map { it.pluginId })
        assertTrue(rows.single().storeIds.isEmpty())
        assertFalse(rows.single().value.contains("store"))
    }

    @Test
    fun `the summary counts ready and blocked sources and says so when there are none`() {
        assertEquals("No search source installed", DiscoverySources.summary(emptyList()))
        val one = DiscoverySources.rows(listOf(listing("a", "A")), emptyMap())
        assertEquals("1 source ready", DiscoverySources.summary(one))
        val mixed = DiscoverySources.rows(listOf(listing("a", "A"), listing("b", "B", SourceState.TURNED_OFF), listing("c", "C")), emptyMap())
        assertEquals("2 ready · 1 blocked", DiscoverySources.summary(mixed))
        assertEquals("2 sources ready", DiscoverySources.summary(DiscoverySources.rows(listOf(listing("a", "A"), listing("b", "B")), emptyMap())))
    }
}
