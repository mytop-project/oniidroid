package dev.droidtop.library.consoles

import java.io.File
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.Assert.assertEquals

/**
 * The app composes the monolithic databases out of the per-file tree; the
 * platform repository's own generator composes the same documents in Python.
 * Two implementations of one format is exactly the arrangement that drifts
 * silently -- a refreshed database that parses but is subtly not what the repo
 * published -- so this runs both against the real pinned snapshot and demands
 * they agree.
 *
 * It also verifies the hashes: the index's sha256 for every file is recomputed
 * with the same helper the refresh uses to decide what to download, so a
 * mismatch in digest or encoding fails here rather than making every refresh
 * re-download the whole tree forever.
 */
class PlatformDatabaseIndexTest {
    private val repo = File("../vendor/droidtop-platforms")

    private fun index(): PlatformDatabaseIndex.Index =
        PlatformDatabaseIndex.parse(File(repo, "index.json").readText())

    @Test
    fun `composes every legacy database exactly as the repository generator does`() {
        assumeTrue("vendor/droidtop-platforms is not checked out", File(repo, "index.json").isFile)
        val index = index()
        val composedCollections = index.collections.values.filter { it.legacy != null }
        assertEquals("every consumed collection is present", 5, composedCollections.size)
        for (collection in composedCollections) {
            val entries = index.files.filter { it.collection == collection.name }
            val composed = PlatformDatabaseIndex.compose(
                collection,
                entries.map { it to File(repo, it.path).readText() },
            )
            val published = File(repo, "legacy/" + collection.legacy).readText()
            assertEquals(
                collection.name + " composes differently in Kotlin than in the generator",
                JSONObject(published).toString(),
                JSONObject(composed).toString(),
            )
        }
    }

    @Test
    fun `every file matches the sha256 the index published`() {
        assumeTrue("vendor/droidtop-platforms is not checked out", File(repo, "index.json").isFile)
        val index = index()
        assertEquals(
            "no file in the index is missing or mis-hashed",
            emptyList<String>(),
            index.files.filterNot { entry ->
                PlatformDatabaseTransport.sha256(File(repo, entry.path).readText()) == entry.sha256
            }.map { it.path },
        )
    }

    @Test
    fun `a refresh fetches only the collections this build reads`() {
        // The shape oniidroid-platforms 141b2c4 publishes: two consumed databases beside the cross-platform maps.
        val index = PlatformDatabaseIndex.parse("""
            {"schemaVersion":1,"generatedAt":"2026-12-31T00:00:00Z",
             "collections":{
               "engines":{"version":5,"key":"engines","form":"array","legacy":"engines-database.json"},
               "players":{"version":1,"key":"players","form":"array","legacy":"players-database.json"},
               "emulators":{"version":1,"key":"emulators","form":"object"},
               "systems":{"version":1,"key":"systems","form":"object"},
               "controllers":{"version":1,"key":"controllers","form":"array"}},
             "files":[
               {"path":"engines/renpy.json","collection":"engines","sha256":"a"},
               {"path":"emulators/duckstation.json","collection":"emulators","sha256":"b"},
               {"path":"systems/psx.json","collection":"systems","sha256":"c"},
               {"path":"players/psx-duckstation.json","collection":"players","sha256":"d"},
               {"path":"controllers/xbox.json","collection":"controllers","sha256":"e"}]}
        """.trimIndent())
        assertEquals(
            listOf("engines/renpy.json", "players/psx-duckstation.json"),
            PlatformDatabaseIndex.consumedFiles(index, setOf("engines-database.json", "players-database.json")).map { it.path },
        )
        // The build's own reader list: every consumed database, and nothing from the maps.
        val built = PlatformDatabaseIndex.consumedFiles(index).map { it.path }
        assertEquals(listOf("engines/renpy.json", "players/psx-duckstation.json"), built)
    }
}
