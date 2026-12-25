package dev.droidtop.library.computers

import org.json.JSONArray
import org.json.JSONObject

/** The existing paired-library wire record. Ownership and installation are not the same fact. */
internal data class PeerLibraryInstall(
    val key: String,
    val title: String,
    val platform: String,
    val entryId: String,
    val installed: Boolean,
    val path: String?,
    val version: String?,
    val sizeBytes: Long,
    val playSeconds: Long,
    val lastPlayedMs: Long,
) {
    private fun wire(): JSONObject {
        val install = JSONObject()
            .put("installed", installed)
            .put("launcher", "droidtop")
            .put("play_seconds", playSeconds)
            .put("last_played_ms", lastPlayedMs)
        if (installed) {
            path?.takeIf(String::isNotBlank)?.let { install.put("path", it) }
            version?.takeIf(String::isNotBlank)?.let { install.put("version", it) }
            if (sizeBytes > 0) install.put("size", sizeBytes)
        }
        return JSONObject().put("key", key).put("title", title).put("platform", platform).put("install", install)
    }

    companion object {
        fun installed(missing: Boolean, storeInstalled: Boolean?): Boolean = !missing && storeInstalled != false

        /**
         * The peer stores one install record per device and key, so an owned-only row must not overwrite a
         * real local copy of the same exact key. Prefer the installed copy, then a known path and version;
         * the remaining tie is stable across scan order. Marks are still merged separately from all rows.
         */
        fun scan(facts: List<PeerLibraryInstall>): JSONArray {
            val chosen = linkedMapOf<String, PeerLibraryInstall>()
            val order = compareBy<PeerLibraryInstall>(
                { it.installed }, { !it.path.isNullOrBlank() }, { !it.version.isNullOrBlank() }, { it.lastPlayedMs }, { it.entryId },
            )
            for (fact in facts) {
                val previous = chosen[fact.key]
                if (previous == null || order.compare(fact, previous) > 0) chosen[fact.key] = fact
            }
            return JSONArray().also { array -> chosen.values.forEach { array.put(it.wire()) } }
        }
    }
}

/** Identity supplied by the actual paired source, not a title guessed from its card. */
internal data class PeerGameRef(val deviceId: String, val gameKey: String) {
    companion object {
        fun parse(entryId: String): PeerGameRef? {
            if (!entryId.startsWith("computer:")) return null
            val parts = entryId.removePrefix("computer:").split(':', limit = 2)
            if (parts.size != 2 || parts.any(String::isBlank)) return null
            return PeerGameRef(parts[0], parts[1])
        }
    }
}
