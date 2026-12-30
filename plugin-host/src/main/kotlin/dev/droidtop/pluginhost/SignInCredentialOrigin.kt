package dev.droidtop.pluginhost

import java.net.URI
import java.util.Locale

/** A visible web login may expose Autofill only on its configured HTTPS origin. */
object SignInCredentialOrigin {
    private fun origin(url: String): Pair<String, Int>? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val port = if (uri.port == -1) 443 else uri.port
        if (port !in 1..65535) return null
        return host to port
    }

    /** A committed, visible explicit sign-in is the only plugin page eligible for native Autofill. */
    fun visibleLogin(explicitSignIn: Boolean, configured: String, committed: String?, current: String?, failed: Boolean): Boolean =
        explicitSignIn && !failed && committed != null && committed == current && sameOrigin(configured, committed)

    fun sameOrigin(configured: String, candidate: String): Boolean {
        val expected = origin(configured) ?: return false
        return origin(candidate) == expected
    }
}
