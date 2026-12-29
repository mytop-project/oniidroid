package dev.droidtop.pluginhost

import org.json.JSONArray
import org.json.JSONObject

/** Preserve approval only when scope equality or narrowing can be established from declarations. */
internal object PermissionScopeParameters {
    private fun canonical(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { canonical(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { canonical(value.get(it)) }
        JSONObject.NULL -> null
        else -> value
    }

    fun same(a: JSONObject, b: JSONObject): Boolean = canonical(a) == canonical(b)

    fun sameOrNarrower(id: String, oldExtra: String, newExtra: String): Boolean = runCatching {
        val before = JSONObject(oldExtra)
        val after = JSONObject(newExtra)
        if (same(before, after)) return@runCatching true
        // These arrays are union-of-allowed-targets at their actual broker call sites.
        // Missing fields can mean unrestricted (windows) and are never inferred to narrow.
        val key = when (id) {
            "apps.check", "apps.intents.out" -> "packages"
            "net.domains", "web.session" -> "domains"
            "files.shared.read", "files.shared.write" -> "paths"
            "windows.read", "windows.control" -> "apps"
            else -> return@runCatching false
        }
        fun targets(json: JSONObject): Set<String>? {
            val array = json.optJSONArray(key) ?: return null
            return (0 until array.length()).map { index ->
                val raw = array.get(index) as? String ?: return null
                when (key) {
                    "domains" -> if (id == "web.session") raw.trim().lowercase().removePrefix("*.").removePrefix(".")
                        else raw.trim().lowercase()
                    "paths" -> raw.trim().trim('/')
                    "apps" -> raw.trim()
                    else -> raw
                }
            }.toSet()
        }
        val previous = targets(before) ?: return@runCatching false
        val current = targets(after) ?: return@runCatching false
        before.remove(key)
        after.remove(key)
        // Exact subset only. Wildcard, prefix, missing-list and other changed parameter
        // semantics are not guessed; when in doubt the user reviews the scope again.
        same(before, after) && previous.containsAll(current)
    }.getOrDefault(false)
}
