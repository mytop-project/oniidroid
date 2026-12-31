package dev.droidtop.library.consoles

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * The schema 2 platform data index (oniidroid-platforms docs/FORMAT.md "The index", mytop-project/tracker#1032): the
 * refresh fetches `index/v2.json`, a few KB, and then only what the collections this build reads need. A collection
 * whose digest is the one stored costs nothing more; one with no stored copy is one bundle; one that changed is its
 * manifest and the changed rows, or its bundle when more than half changed. The repository's reference client
 * (`tools/platform_index.py`) is the model this follows step for step.
 *
 * Collections arrive as rows and are composed into the same monolithic documents the parsers read
 * ([PlatformDatabaseIndex.compose]), validated by each database's own parser, and installed only when every
 * collection that changed has validated, so a failure anywhere leaves every database as it was. The schema 1
 * `index.json` and the whole-file downloads stay behind this as fallbacks for a source that has no v2 index.
 */
object PlatformDataIndexV2 {
    const val ROOT = "index/v2.json"
    private const val SCHEMA = 2

    /** Each stored collection's rows, digest, version and meta, under the platform data cache. */
    private const val STATE_DIR = "platform-db/v2"

    /** A collection this build reads: the document it composes into ([PlatformDatabaseIndex.CONSUMERS]) and the version its parser takes. */
    internal data class Read(val document: String, val version: Int)

    /** The collections this build reads, by their v2 name. Controllers and the cross-platform maps have no reader here. */
    internal val READS: Map<String, Read> = mapOf(
        "engines" to Read("engines-database.json", 5),
        "platforms" to Read("platforms-database.json", 1),
        "players" to Read("players-database.json", 2),
        "bios" to Read("bios-database.json", 1),
        "hardware" to Read("hardware-database.json", 1),
    )

    /** One row as stored: its id, the SHA-256 the manifest gave for its file, and its JSON text. */
    data class Row(val id: String, val sha256: String, val text: String)

    /** A stored collection: what the next refresh compares against, and what it composes from. */
    data class State(val digest: String, val version: Int, val meta: Map<String, String>, val rows: List<Row>) {
        fun toJson(): String = JSONObject()
            .put("digest", digest)
            .put("version", version)
            .put("meta", JSONObject(meta))
            .put("rows", JSONArray().apply { rows.forEach { put(JSONArray().put(it.id).put(it.sha256).put(it.text)) } })
            .toString()

        companion object {
            fun parse(text: String): State {
                val json = JSONObject(text)
                val rows = json.getJSONArray("rows")
                return State(
                    digest = json.getString("digest"),
                    version = json.getInt("version"),
                    meta = metaOf(json.optJSONObject("meta")),
                    rows = (0 until rows.length()).map { i ->
                        val row = rows.getJSONArray(i)
                        Row(row.getString(0), row.getString(1), row.getString(2))
                    },
                )
            }
        }
    }

    /** A collection that changed: its new state, the document composed from it, and how many requests it took. */
    data class Change(val name: String, val state: State, val document: String, val requests: Int)

    /** What one check found: the collections that changed, and those that did not. */
    data class Update(val generatedAt: String, val changed: List<Change>, val unchanged: List<String>)

    /**
     * Steps 1 to 4 of the consumer contract, with no disk: [fetch] reads one repository file (null when the source has
     * none), [stored] is this device's copy of a collection. Returns null when the source publishes no v2 index. Any
     * hash that does not match throws, and nothing has been written.
     */
    internal fun checkIndex(fetch: (String) -> String?, stored: (String) -> State?, reads: Map<String, Read> = READS): Update? {
        val rootText = fetch(ROOT) ?: return null
        val root = JSONObject(rootText)
        check(root.optInt("schemaVersion") == SCHEMA) { "$ROOT has schemaVersion ${root.opt("schemaVersion")}" }
        val collections = root.getJSONObject("collections")
        val changed = ArrayList<Change>()
        val unchanged = ArrayList<String>()
        for ((name, read) in reads) {
            // A collection the source does not publish, or at a version this build's parser does not take, keeps the copy it has.
            val entry = collections.optJSONObject(name) ?: continue
            if (entry.optInt("version", -1) != read.version) continue
            val digest = entry.getString("digest")
            val previous = stored(name)
            if (previous != null && previous.digest == digest) {
                unchanged += name
                continue
            }
            val (state, requests) = if (previous == null) fromBundle(fetch, name, entry) else fromManifest(fetch, name, entry, previous)
            val collection = PlatformDatabaseIndex.Collection(
                name = name,
                key = entry.getString("key"),
                form = entry.optString("form", "array"),
                idField = entry.optString("idField", "").ifEmpty { null },
                version = state.version,
                meta = state.meta,
                legacy = read.document,
            )
            val files = state.rows.map { PlatformDatabaseIndex.Entry("$name/${it.id}.json", name, it.sha256) to it.text }
            changed += Change(name, state, PlatformDatabaseIndex.compose(collection, files), requests)
        }
        return Update(root.optString("generatedAt", ""), changed, unchanged)
    }

    private fun fromBundle(fetch: (String) -> String?, name: String, entry: JSONObject): Pair<State, Int> {
        val bundleEntry = entry.getJSONObject("bundle")
        val bundleText = fetch(bundleEntry.getString("path")) ?: error("$name: the bundle is missing")
        check(PlatformDatabaseTransport.sha256(bundleText) == bundleEntry.getString("sha256")) { "$name: the bundle does not match its sha256" }
        // The bundle carries the rows; the manifest carries each row file's hash, which the next refresh compares.
        // Both are checked against the same index, so they describe the same build.
        val manifest = manifestOf(fetch, name, entry)
        val bundle = JSONObject(bundleText)
        val items = bundle.getJSONArray("items")
        val idField = entry.optString("idField", "").ifEmpty { "id" }
        val shas = manifest.files.toMap()
        val rows = (0 until items.length()).map { i ->
            val item = items.getJSONObject(i)
            val id = item.getString(idField)
            Row(id, shas[id] ?: error("$name: $id is in the bundle and not in the manifest"), item.toString())
        }
        check(rows.map { it.id } == manifest.files.map { it.first }) { "$name: the bundle and the manifest list different rows" }
        return State(entry.getString("digest"), bundle.getInt("version"), metaOf(bundle.optJSONObject("meta")), rows) to 2
    }

    private fun fromManifest(fetch: (String) -> String?, name: String, entry: JSONObject, previous: State): Pair<State, Int> {
        val manifest = manifestOf(fetch, name, entry)
        val had = previous.rows.associateBy { it.id }
        val changedIds = manifest.files.filter { (id, sha) -> had[id]?.sha256 != sha }
        if (changedIds.size * 2 > maxOf(manifest.files.size, 1)) return fromBundle(fetch, name, entry).let { (state, n) -> state to n + 1 }
        var requests = 1
        val rows = manifest.files.map { (id, sha) ->
            had[id]?.takeIf { it.sha256 == sha } ?: run {
                val text = fetch("$name/$id.json") ?: error("$name/$id.json is missing")
                requests++
                check(PlatformDatabaseTransport.sha256(text) == sha) { "$name/$id.json does not match the manifest" }
                Row(id, sha, text)
            }
        }
        return State(entry.getString("digest"), manifest.version, manifest.meta, rows) to requests
    }

    private class Manifest(val version: Int, val meta: Map<String, String>, val files: List<Pair<String, String>>)

    private fun manifestOf(fetch: (String) -> String?, name: String, entry: JSONObject): Manifest {
        val text = fetch(entry.getString("manifest")) ?: error("$name: the manifest is missing")
        check(PlatformDatabaseTransport.sha256(text) == entry.getString("digest")) { "$name: the manifest does not match the index's digest" }
        val json = JSONObject(text)
        val files = json.getJSONArray("files")
        return Manifest(
            version = json.getInt("version"),
            meta = metaOf(json.optJSONObject("meta")),
            files = (0 until files.length()).map { i -> files.getJSONArray(i).let { it.getString(0) to it.getString(1).lowercase() } },
        )
    }

    private fun metaOf(json: JSONObject?): Map<String, String> =
        json?.let { m -> buildMap { m.keys().forEach { put(it, m.getString(it)) } } } ?: emptyMap()

    /**
     * Step 5 and the refresh the settings row and the scheduled pass run: checks, validates every changed collection with
     * its database's own parser, then installs them and stores their state. Null when the source has no v2 index.
     */
    fun refresh(context: Context, baseUrl: String, onStatus: (String) -> Unit): PlatformDatabaseIndex.Refreshed? {
        onStatus("Checking platform data\u2026")
        val stateDir = File(context.filesDir, STATE_DIR)
        val update = checkIndex(
            fetch = { path -> PlatformDatabaseTransport.getOrNull("$baseUrl/$path") },
            stored = { name ->
                // A stored state whose installed document is gone is no copy at all: the bundle brings it back.
                val document = READS[name]?.document
                File(stateDir, "$name.json").takeIf { it.isFile && document != null && File(context.filesDir, document).isFile }
                    ?.let { runCatching { State.parse(it.readText()) }.getOrNull() }
            },
        ) ?: return null
        if (update.changed.isEmpty()) {
            // The stored copy is the published data, so it is at least as new as this build's seed.
            PlatformDatabaseSnapshot.noteRefreshed(context, update.generatedAt)
            onStatus("Platform data is up to date")
            return PlatformDatabaseIndex.Refreshed(0, update.unchanged.size, emptyMap())
        }
        onStatus("Updating " + update.changed.joinToString(", ") { it.name } + " (" + update.changed.sumOf { it.requests } + " files)")
        val consumers = update.changed.map { change ->
            val consumer = PlatformDatabaseIndex.CONSUMERS.getValue(READS.getValue(change.name).document)
            try {
                consumer.validate(change.document)
            } catch (e: Exception) {
                throw IllegalStateException(change.name + " did not validate: " + e.message, e)
            }
            change to consumer
        }
        // Stamped first, so the loaders never take this data for older than the bundled seed.
        PlatformDatabaseSnapshot.noteRefreshed(context, update.generatedAt)
        val counts = LinkedHashMap<String, Int>()
        for ((change, consumer) in consumers) {
            counts[change.name] = consumer.install(context, change.document)
            PlatformDatabaseTransport.write(File(stateDir, change.name + ".json"), change.state.toJson())
        }
        return PlatformDatabaseIndex.Refreshed(update.changed.sumOf { it.requests }, update.unchanged.size, counts)
    }
}
