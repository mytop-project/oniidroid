package dev.droidtop.pluginhost

import org.json.JSONObject
import org.json.JSONTokener

/** A body offer describes bytes, never a file authority, page contents or replayable request. */
internal data class BrowserBodyMetadata(val sourceUrl: String, val fileName: String, val mimeType: String?, val size: Long) {
    companion object {
        const val MAX_BYTES = 64L * 1024 * 1024 * 1024
        fun parse(text: String): BrowserBodyMetadata? = runCatching {
            require(text.length <= 8192)
            val reader = JSONTokener(text)
            val json = reader.nextValue() as? JSONObject ?: return null
            while (reader.more()) {
                require(reader.next() in " \t\r\n")
            }
            require(json.keys().asSequence().toSet().all { it in setOf("sourceUrl", "fileName", "mimeType", "size") })
            val url = json.get("sourceUrl") as? String ?: return null
            require(WebSurfaceEvents.safeUrl(url))
            val name = json.get("fileName") as? String ?: return null
            require(AcquireFileName.clean(name) == name && name.none { it == '/' || it == '\\' || it.isISOControl() })
            val mime = if (json.isNull("mimeType")) null else {
                val value = json.get("mimeType") as? String ?: return null
                require(value.length <= 256 && value.none { it.isISOControl() })
                value.takeIf { it.isNotBlank() }
            }
            val rawSize = json.opt("size")
            require(rawSize == null || (rawSize is Number && rawSize.toString().matches(Regex("-1|0|[1-9][0-9]*"))))
            val size = rawSize?.toString()?.toLong() ?: -1L
            require(size in -1..MAX_BYTES)
            BrowserBodyMetadata(url, name, mime, size)
        }.getOrNull()
    }
}
