package dev.droidtop.library.storage

import java.net.URI

/** Exact recipient of a saved share credential; equality is deliberately conservative. */
internal data class ShareCredentialTarget(
    val kind: String, val url: String, val port: Int, val user: String, val domain: String,
    val shareName: String, val bucket: String, val bucketInHost: Boolean,
    val allowPlainHttp: Boolean, val requireEncryption: Boolean, val hostKey: String,
) {
    companion object {
        fun isHttps(address: String): Boolean {
            val uri = runCatching { URI(address) }.getOrNull() ?: return false
            return uri.scheme.equals("https", ignoreCase = true) && uri.host != null && uri.userInfo == null &&
                uri.rawQuery == null && uri.rawFragment == null && (uri.port == -1 || uri.port in 1..65535)
        }
    }
}
