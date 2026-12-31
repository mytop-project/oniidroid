package dev.droidtop.library.consoles

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The schema 2 consumer contract (oniidroid-platforms docs/FORMAT.md "The index", mytop-project/tracker#1032) over a
 * synthetic repository tree: a cold start is one bundle per read collection, nothing changed is the root alone, a small
 * change is the manifest and the changed rows, a large one the bundle, a collection this build does not read is never
 * fetched, and a hash that does not match changes nothing.
 */
class PlatformDataIndexV2Test {
    private val sha = PlatformDatabaseTransport::sha256

    /** One collection of the synthetic tree: rows in order, each the JSON object its file holds. */
    private class Spec(val name: String, val key: String, val form: String, val idField: String?, val version: Int, val rows: List<JSONObject>)

    private val reads = mapOf(
        "platforms" to PlatformDataIndexV2.Read("platforms-database.json", 1),
        "bios" to PlatformDataIndexV2.Read("bios-database.json", 1),
        "players" to PlatformDataIndexV2.Read("players-database.json", 2),
    )

    private fun platform(id: String, name: String) = JSONObject().put("id", id).put("name", name)

    /** Builds the files `generator/build.py` publishes: rows, manifests, bundles and index/v2.json. */
    private fun tree(vararg specs: Spec): Map<String, String> {
        val files = LinkedHashMap<String, String>()
        val collections = JSONObject()
        for (spec in specs) {
            val idField = spec.idField ?: "id"
            val manifestFiles = JSONArray()
            for (row in spec.rows) {
                val text = row.toString(1) + "\n"
                val id = row.getString(idField)
                files["${spec.name}/$id.json"] = text
                manifestFiles.put(JSONArray().put(id).put(sha(text)))
            }
            val meta = JSONObject().put("source", "synthetic fixture")
            val manifest = JSONObject().put("collection", spec.name).put("version", spec.version).put("meta", meta).put("files", manifestFiles).toString()
            val bundle = JSONObject().put("collection", spec.name).put("version", spec.version).put("meta", meta)
                .put("items", JSONArray().apply { spec.rows.forEach { put(it) } }).toString()
            files["index/v2/${spec.name}.json"] = manifest
            files["bundles/${spec.name}.json"] = bundle
            collections.put(spec.name, JSONObject().put("key", spec.key).put("form", spec.form).put("version", spec.version)
                .apply { spec.idField?.let { put("idField", it) } }
                .put("count", spec.rows.size).put("digest", sha(manifest)).put("manifest", "index/v2/${spec.name}.json")
                .put("bundle", JSONObject().put("path", "bundles/${spec.name}.json").put("sha256", sha(bundle)).put("bytes", bundle.length)))
        }
        files[PlatformDataIndexV2.ROOT] = JSONObject().put("schemaVersion", 2).put("generatedAt", "2026-12-31T16:17:30Z")
            .put("collections", collections).toString()
        return files
    }

    private val platforms = listOf(platform("psx", "PlayStation"), platform("n64", "Nintendo 64"), platform("gba", "Game Boy Advance"))
    private val bios = listOf(JSONObject().put("systemId", "psx").put("files", JSONArray().put("scph1001.bin")))
    // Read by Pythia, not by this build: never fetched.
    private val systems = listOf(JSONObject().put("systemId", "psx").put("runners", JSONArray()))

    private fun repo(platformRows: List<JSONObject> = platforms, playersVersion: Int = 2) = tree(
        Spec("platforms", "platforms", "array", null, 1, platformRows),
        Spec("bios", "systems", "object", "systemId", 1, bios),
        Spec("players", "players", "array", null, playersVersion, listOf(JSONObject().put("id", "psx-duckstation").put("systemId", "psx"))),
        Spec("systems", "systems", "object", "systemId", 1, systems),
    )

    private class Fetcher(val files: Map<String, String>) {
        val asked = ArrayList<String>()
        fun fetch(path: String): String? { asked += path; return files[path] }
    }

    private fun run(files: Map<String, String>, stored: Map<String, PlatformDataIndexV2.State>): Pair<PlatformDataIndexV2.Update, List<String>> {
        val fetcher = Fetcher(files)
        val update = checkNotNull(PlatformDataIndexV2.checkIndex(fetcher::fetch, { stored[it] }, reads))
        return update to fetcher.asked
    }

    private fun PlatformDataIndexV2.Update.states() = changed.associate { it.name to it.state }

    @Test fun coldStartIsOneBundlePerReadCollectionAndComposesWhatTheParsersRead() {
        val (update, asked) = run(repo(), emptyMap())
        assertEquals(setOf("platforms", "bios", "players"), update.changed.map { it.name }.toSet())
        assertTrue("a collection this build does not read is never fetched", asked.none { it.contains("systems") })
        assertEquals(
            listOf(PlatformDataIndexV2.ROOT) + listOf("bios", "platforms", "players").flatMap { listOf("bundles/$it.json", "index/v2/$it.json") }.sorted(),
            listOf(asked.first()) + asked.drop(1).sorted(),
        )
        val composed = JSONObject(update.changed.single { it.name == "platforms" }.document)
        assertEquals(1, composed.getInt("version"))
        assertEquals("synthetic fixture", composed.getString("source"))
        assertEquals(listOf("psx", "n64", "gba"), (0 until 3).map { composed.getJSONArray("platforms").getJSONObject(it).getString("id") })
        // Object form: keyed by id, with the id field taken out of the row, as schema 1 composes it.
        val biosDoc = JSONObject(update.changed.single { it.name == "bios" }.document).getJSONObject("systems")
        assertEquals(setOf("psx"), biosDoc.keys().asSequence().toSet())
        assertTrue(!biosDoc.getJSONObject("psx").has("systemId"))
    }

    @Test fun nothingChangedCostsTheRootAlone() {
        val stored = run(repo(), emptyMap()).first.states()
        val (update, asked) = run(repo(), stored)
        assertEquals(listOf(PlatformDataIndexV2.ROOT), asked)
        assertTrue(update.changed.isEmpty())
        assertEquals(setOf("platforms", "bios", "players"), update.unchanged.toSet())
    }

    @Test fun aSmallChangeFetchesTheManifestAndTheChangedRowsOnly() {
        val stored = run(repo(), emptyMap()).first.states()
        val renamed = listOf(platforms[0], platform("n64", "Nintendo 64 (renamed)"), platforms[2])
        val (update, asked) = run(repo(renamed), stored)
        assertEquals(listOf(PlatformDataIndexV2.ROOT, "index/v2/platforms.json", "platforms/n64.json"), asked)
        val change = update.changed.single()
        assertEquals(2, change.requests)
        assertEquals("Nintendo 64 (renamed)", JSONObject(change.document).getJSONArray("platforms").getJSONObject(1).getString("name"))
        // The next check after it is the root alone again.
        val (_, again) = run(repo(renamed), stored + update.states())
        assertEquals(listOf(PlatformDataIndexV2.ROOT), again)
    }

    @Test fun aRemovedRowIsDroppedAndALargeChangeTakesTheBundle() {
        val stored = run(repo(), emptyMap()).first.states()
        val (removed, _) = run(repo(platforms.take(2)), stored)
        assertEquals(listOf("psx", "n64"), removed.states().getValue("platforms").rows.map { it.id })
        val mostlyNew = listOf(platform("psx", "PS1"), platform("n64", "N64"), platforms[2])
        val (_, asked) = run(repo(mostlyNew), stored)
        assertTrue("two of three changed: the bundle, not the rows", "bundles/platforms.json" in asked && asked.none { it.startsWith("platforms/") })
    }

    @Test fun aVersionThisBuildDoesNotParseKeepsTheCopyItHas() {
        val (update, asked) = run(repo(playersVersion = 3), emptyMap())
        assertTrue(update.changed.none { it.name == "players" })
        assertTrue(asked.none { it.contains("players") })
    }

    @Test fun aHashThatDoesNotMatchChangesNothing() {
        val stored = run(repo(), emptyMap()).first.states()
        val tampered = repo(listOf(platforms[0], platform("n64", "Nintendo 64 (renamed)"), platforms[2])).toMutableMap()
        tampered["platforms/n64.json"] = platform("n64", "not what the manifest says").toString(1) + "\n"
        try {
            run(tampered, stored)
            fail("a row whose hash does not match the manifest must refuse the update")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("does not match"))
        }
        val badBundle = repo().toMutableMap().apply { put("bundles/bios.json", "{\"items\":[]}") }
        try {
            run(badBundle, emptyMap())
            fail("a bundle whose hash does not match the index must refuse the update")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("bundle"))
        }
    }

    @Test fun aSourceWithNoV2IndexFallsBack() {
        assertNull(PlatformDataIndexV2.checkIndex({ null }, { null }, reads))
    }

    @Test fun aStoredStateRoundTrips() {
        val state = run(repo(), emptyMap()).first.states().getValue("bios")
        assertEquals(state, PlatformDataIndexV2.State.parse(state.toJson()))
    }
}
