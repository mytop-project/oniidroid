package dev.droidtop.runtime

import dev.droidtop.shared.archives.TarPaths as SharedTarPaths

/**
 * The one rule for what an archive member's name may be. The rule now lives in mytop-archives (vendor/mytop-archives,
 * mytop-project/tracker#960 step 1.7); this object keeps the name [OciFlattener] and the in-process extractor use.
 */
object TarPaths {
    fun relative(name: String): String? = SharedTarPaths.relative(name)

    fun ancestors(path: String): List<String> = SharedTarPaths.ancestors(path)

    fun parent(path: String): String = SharedTarPaths.parent(path)

    fun child(parent: String, name: String): String = SharedTarPaths.child(parent, name)
}
