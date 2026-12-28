package dev.droidtop.app

import java.net.URI
import java.util.Locale

/** An app-owned web login may expose Autofill only on its configured HTTPS origin. */
internal object SignInCredentialOrigin {
    private fun origin(url: String): Pair<String, Int>? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val port = if (uri.port == -1) 443 else uri.port
        if (port !in 1..65535) return null
        return host to port
    }

    fun sameOrigin(configured: String, candidate: String): Boolean {
        val expected = origin(configured) ?: return false
        return origin(candidate) == expected
    }
}
