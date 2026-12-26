package dev.droidtop.library.integrations

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginCatalogDiscoveryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val added = PluginCatalogSource(id = "someone/catalog", name = "Someone", indexUrl = "https://example.com/index.json", acceptedDisclaimer = 1)

    @Test
    fun `a clean install has only the official catalog and manual addresses still work`() {
        val file = tmp.newFile("catalogs-new.json")
        assertEquals(listOf(PluginCatalogSources.OFFICIAL), PluginCatalogSources.all(file))
        val address = "https://github.com/independent/catalog"
        val url = PluginCatalogSources.indexUrlFor(address)
        assertEquals("https://raw.githubusercontent.com/independent/catalog/HEAD/index.json", url)
        assertEquals(address, PluginCatalogSources.addressFromLink(
            "droidtop://add-catalog?address=https%3A%2F%2Fgithub.com%2Findependent%2Fcatalog",
        ))
        // Parsing an address or link never adds it. Only the reviewed accept path writes the store.
        assertEquals(listOf(PluginCatalogSources.OFFICIAL), PluginCatalogSources.all(file))
        val manual = added.copy(id = "independent/catalog", indexUrl = url)
        PluginCatalogSources.put(file, manual)
        assertEquals(listOf(PluginCatalogSources.OFFICIAL, manual), PluginCatalogSources.all(file))
    }
}
