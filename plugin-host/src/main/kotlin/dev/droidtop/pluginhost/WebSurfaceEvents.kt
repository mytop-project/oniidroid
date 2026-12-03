package dev.droidtop.pluginhost

import org.json.JSONObject
import org.json.JSONTokener

/** Surface control messages carry no page text, script, form data or credentials. */
internal object WebSurfaceEvents {
    fun safeUrl(url: String): Boolean = runCatching {
        val uri = java.net.URI(url)
        url.length <= 4096 && uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null && url.none { it.isISOControl() }
    }.getOrDefault(false)
    data class Event(val kind: String, val url: String? = null, val title: String? = null, val back: Boolean = false, val loading: Boolean = false, val message: String? = null, val code: String? = null)

    fun parse(text: String): Event? = runCatching {
        require(text.length <= 8192)
        val reader = JSONTokener(text)
        val json = reader.nextValue() as? JSONObject ?: return null
        while (reader.more()) {
            require(reader.next() in " \t\r\n")
        }
        when (val kind = json.get("type") as? String ?: return null) {
            "navigation" -> {
                val url = json.get("url") as? String ?: return null
                require(safeUrl(url))
                val title = (json.opt("title") as? String).orEmpty().take(512).replace(Regex("[\\p{Cntrl}]"), " ")
                Event(kind, url, title, json.opt("canGoBack") as? Boolean ?: false)
            }
            "loading" -> Event(kind, loading = json.get("loading") as? Boolean ?: return null)
            "error" -> {
                val code = json.get("code") as? String ?: return null
                val message = (json.opt("message") as? String).orEmpty().take(512).replace(Regex("[\\p{Cntrl}]"), " ")
                Event(kind, message = message, code = code.take(64))
            }
            else -> null
        }
    }.getOrNull()
}
