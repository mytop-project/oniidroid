package dev.droidtop.library.integrations

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginRestoreHintsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `a legacy plugin list keeps its identity even with duplicate labels`() {
        val plugins = PluginRestoreHints.pluginsFrom(JSONArray("""
            [
              {"id":"alpha.source","origin":"alpha","label":"Source","version":"1.0","approved":true},
              {"id":"beta.source","origin":"beta","label":"Source","version":"2.0"},
              {"id":"alpha.source","origin":"alpha","label":"Repeated","version":"3.0"},
              {"id":"../bad","origin":"alpha","label":"Invalid"},
              {"id":"missing.origin"}
            ]
        """.trimIndent()))
        assertEquals(listOf("alpha.source", "beta.source"), plugins.map { it.id })
        val hints = PluginRestoreHints(plugins)
        assertEquals(listOf("beta.source"), hints.missingPlugins(setOf("alpha.source" to "alpha")).map { it.id })
        // Another publisher must not satisfy this hint merely by using the same plugin id.
        assertEquals(2, hints.missingPlugins(setOf("alpha.source" to "other")).size)
        assertFalse(hints.toJson().toString().contains("approved"))
    }

    @Test
    fun `catalog hints retain review addresses but never keys or acceptance`() {
        val catalogs = PluginRestoreHints.catalogsFrom(JSONArray("""
            [
              {"id":"alpha/catalog","name":"Alpha","indexUrl":"https://example.com/index.json",
               "masterKey":"secret","acceptedDisclaimer":8,"indexSigned":true},
              {"id":"beta/catalog","name":"Beta","indexUrl":"https://example.org/other.json"},
              {"id":"droidtop","indexUrl":"https://example.com/index.json"},
              {"id":"alpha/catalog","indexUrl":"http://example.com/index.json"},
              {"id":"user","indexUrl":"https://someone:password@example.com/index.json"},
              {"id":"query","indexUrl":"https://example.com/index.json?token=secret"},
              {"id":"fragment","indexUrl":"https://example.com/index.json#secret"},
              {"id":"bad/../path","indexUrl":"https://example.com/index.json"},
              {"id":"alpha/catalog","indexUrl":"https://example.com/index.json"}
            ]
        """.trimIndent()))
        assertEquals(listOf("alpha/catalog", "beta/catalog"), catalogs.map { it.id })
        val hints = PluginRestoreHints(catalogs = catalogs)
        assertFalse(hints.toJson().toString().contains("masterKey"))
        assertFalse(hints.toJson().toString().contains("acceptedDisclaimer"))
        assertFalse(hints.toJson().toString().contains("indexSigned"))
        assertFalse(hints.toJson().toString().contains("password"))
        assertEquals(1, hints.missingCatalogs(setOf("alpha/catalog" to "https://example.com/index.json")).size)
        assertEquals(2, hints.missingCatalogs(setOf("alpha/catalog" to "https://elsewhere.invalid/index.json")).size)
        val file = tmp.newFile("restore.json")
        PluginRestoreHints.write(file, hints)
        assertEquals(hints, PluginRestoreHints.read(file))
    }

    @Test
    fun `merging a later restore keeps identities and newer checklist values without trust`() {
        val first = PluginRestoreHints(listOf(RestoredPlugin("alpha.source", "alpha", "Source", "1.0")))
        val next = PluginRestoreHints(listOf(
            RestoredPlugin("alpha.source", "alpha", "Source", "2.0"),
            RestoredPlugin("beta.source", "beta", "Source", "3.0"),
        ))
        val merged = first.mergedWith(next)
        assertEquals(listOf("2.0", "3.0"), merged.plugins.map { it.version })
        assertEquals(merged, PluginRestoreHints.fromJson(JSONObject(merged.toJson().toString())))
        val file = tmp.newFile()
        file.writeText("broken")
        assertTrue(PluginRestoreHints.read(file).plugins.isEmpty())
    }
}
