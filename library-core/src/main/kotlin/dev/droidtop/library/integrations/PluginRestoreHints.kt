package dev.droidtop.library.integrations

import dev.droidtop.net.AtomicWrite
import java.io.File
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

/**
 * A reinstallation checklist from a backup or migration. These are names and addresses ONLY.
 * They never enter the catalog trust store, authorize a publisher, install code, grant permissions
 * or restore sign-ins. The normal catalog review and plugin approval flows are still required.
 */
data class RestoredPlugin(val id: String, val origin: String, val label: String, val version: String)

data class RestoredCatalog(val id: String, val name: String, val indexUrl: String)

data class PluginRestoreHints(
    val plugins: List<RestoredPlugin> = emptyList(),
    val catalogs: List<RestoredCatalog> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("plugins", JSONArray(plugins.map {
            JSONObject().put("id", it.id).put("origin", it.origin).put("label", it.label).put("version", it.version)
        }))
        .put("catalogs", JSONArray(catalogs.map {
            JSONObject().put("id", it.id).put("name", it.name).put("indexUrl", it.indexUrl)
        }))

    fun missingPlugins(installed: Set<Pair<String, String>>): List<RestoredPlugin> =
        plugins.filter { (it.id to it.origin) !in installed }

    fun missingCatalogs(added: Set<Pair<String, String>>): List<RestoredCatalog> =
        catalogs.filter { (it.id to it.indexUrl) !in added }

    fun mergedWith(incoming: PluginRestoreHints): PluginRestoreHints = PluginRestoreHints(
        (incoming.plugins + plugins).distinctBy { it.id to it.origin }.take(MAX_HINTS),
        (incoming.catalogs + catalogs).distinctBy { it.id to it.indexUrl }.take(MAX_HINTS),
    )

    companion object {
        const val FILE_NAME = "plugin-restore-hints.json"
        const val MAX_ARCHIVE_BYTES = 512 * 1024
        private const val MAX_HINTS = 128
        private val pluginId = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
        private val catalogId = Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,127}")
        private val originId = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")

        private fun text(json: JSONObject, key: String, limit: Int = 160): String? =
            (json.opt(key) as? String)?.takeIf { it.length in 1..limit && it.none(Char::isISOControl) }

        /** Both the old plugins.json array and new backups use the same id/origin/label/version shape. */
        fun pluginsFrom(json: JSONArray): List<RestoredPlugin> = (0 until minOf(json.length(), MAX_HINTS)).mapNotNull { i ->
            val row = json.optJSONObject(i) ?: return@mapNotNull null
            val id = text(row, "id")?.takeIf(pluginId::matches) ?: return@mapNotNull null
            val origin = text(row, "origin")?.takeIf(originId::matches) ?: return@mapNotNull null
            RestoredPlugin(id, origin, text(row, "label") ?: id, text(row, "version").orEmpty())
        }.distinctBy { it.id to it.origin }

        fun catalogsFrom(json: JSONArray): List<RestoredCatalog> = (0 until minOf(json.length(), MAX_HINTS)).mapNotNull { i ->
            val row = json.optJSONObject(i) ?: return@mapNotNull null
            val id = text(row, "id")?.takeIf { catalogId.matches(it) && it != PluginCatalogSources.OFFICIAL_ID && ".." !in it.split('/') }
                ?: return@mapNotNull null
            val url = text(row, "indexUrl", 2048) ?: return@mapNotNull null
            val uri = runCatching { URI(url) }.getOrNull() ?: return@mapNotNull null
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.host == null || uri.userInfo != null ||
                uri.query != null || uri.fragment != null || !uri.path.orEmpty().endsWith(".json", ignoreCase = true)) return@mapNotNull null
            RestoredCatalog(id, text(row, "name") ?: id, url)
        }.distinctBy { it.id to it.indexUrl }

        fun fromJson(json: JSONObject): PluginRestoreHints = PluginRestoreHints(
            pluginsFrom(json.optJSONArray("plugins") ?: JSONArray()),
            catalogsFrom(json.optJSONArray("catalogs") ?: JSONArray()),
        )

        fun read(file: File): PluginRestoreHints = if (file.isFile && file.length() <= MAX_ARCHIVE_BYTES) {
            runCatching { fromJson(JSONObject(file.readText())) }.getOrDefault(PluginRestoreHints())
        } else PluginRestoreHints()

        fun write(file: File, hints: PluginRestoreHints) = AtomicWrite.text(file, hints.toJson().toString())
    }
}
