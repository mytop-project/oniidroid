package dev.droidtop.library.integrations

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Read-only identity selection for the negotiated save readiness request.
 * An alias is never an admitted directory, even if another indexed row points there.
 * This is an identity observation, not a save-root or peer authorization.
 */
internal object EnginehostGameIdentity {
    fun <T> exact(games: List<T>, requestedPath: String, rootOf: (T) -> String): T? {
        val wanted = existingCanonicalDirectory(requestedPath) ?: return null
        // Detect aliases too, so a duplicate record cannot be silently selected by title/order.
        val matching = games.filter { rootOf(it).absoluteCanonicalPath() == wanted }
        val one = matching.singleOrNull() ?: return null
        return one.takeIf { existingCanonicalDirectory(rootOf(it)) == wanted }
    }

    private fun String.absoluteCanonicalPath(): String? = runCatching {
        File(this).takeIf { it.isAbsolute }?.canonicalPath
    }.getOrNull()

    private fun existingCanonicalDirectory(path: String): String? = runCatching {
        val file = File(path)
        if (!file.isAbsolute || file.canonicalPath != file.path ||
            !Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS)
        ) null else file.path
    }.getOrNull()
}
