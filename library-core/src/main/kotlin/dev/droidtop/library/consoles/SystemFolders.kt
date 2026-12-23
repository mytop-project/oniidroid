package dev.droidtop.library.consoles

import android.content.Context
import dev.droidtop.library.GamesRoots
import dev.droidtop.library.ScanPrune
import dev.droidtop.library.ScanSkips
import java.io.File

/**
 * Where the console system folders are: the ONE walk that answers it.
 *
 * The library's scan, the Console systems settings page, "Scrape all
 * systems" (in Settings and in the gamelist menu), a gamelist's own
 * scrape and the orphaned-media check all need this answer. Each of the
 * others used to walk one level below each root by itself, so on a
 * library laid out as `<root>/roms/<system>` they found no system at all,
 * and the settings page, guessing from file extensions instead, listed
 * every store folder as "Unrecognized" (UI pass 2026-09-24, H6).
 */
object SystemFolders {

    /** The system folders under one root, and the folders the walk refused and why. */
    class Scan(val found: List<Pair<File, ConsoleSystemDef>>, val skipped: ScanSkips)

    /**
     * Every console system folder under [root].
     *
     * Two levels deep ([SystemFolderWalk.MAX_DEPTH]), because a real root is
     * often the user's whole library, stores and ROMs side by side, with
     * the ROMs at `<root>/roms/<system>`. Not deeper, deliberately:
     * platform ids are ordinary words (`android`, `pc`, `windows`,
     * `flash`), and a folder three levels down is inside a game, where a
     * subfolder named like a platform would invent a system that does not
     * exist. A folder the person assigned a system to explicitly
     * ([SystemOverridePrefs]) counts wherever it sits.
     */
    fun under(context: Context, root: File, systemsById: Map<String, ConsoleSystemDef>): Scan {
        val result = SystemFolderWalk.under(JavaFileConsoleFiles, root.absolutePath, systemsById, rules(context, systemsById))
        val skipped = ScanSkips()
        for ((path, reason) in result.skipped) skipped.add(File(path), reason)
        return Scan(result.found.map { (path, system) -> File(path) to system }, skipped)
    }

    /**
     * The system folder a reported [path] is in, as the walk of [under] would
     * have found it, without walking: the games root above it, the system
     * folder and the system. Only the folders on the way from the root to
     * [path] are asked, by the same prune, store and system rules, so the
     * answer is the walk's for this path. Null when the walk would not read
     * [path] as part of a system (a folder pruned on the way, a store's
     * tree, no system folder within [SystemFolderWalk.MAX_DEPTH] levels of the
     * root, and no folder the person assigned that contains it).
     */
    fun systemFolderFor(
        context: Context,
        roots: List<File>,
        path: File,
        systemsById: Map<String, ConsoleSystemDef>,
    ): Triple<File, File, ConsoleSystemDef>? {
        val (root, folder, system) = SystemFolderWalk.systemFolderFor(
            JavaFileConsoleFiles, roots.map { it.path }, path.path, systemsById, rules(context, systemsById),
        ) ?: return null
        return Triple(roots.first { it.path == root }, File(folder), system)
    }

    /**
     * droidtop's rules for the shared walk (mytop-library :consoles [SystemFolderWalk], mytop-project/tracker#1002 B1):
     * the scan's prune rules, a store's install tree (the PC library's, whatever the folder is called; see
     * [ScanPrune.storeRootOwner]), and the person's own folder assignments ([SystemOverridePrefs]) before the name.
     */
    private fun rules(context: Context, systemsById: Map<String, ConsoleSystemDef>) = object : SystemFolderRules {
        override fun skipReason(path: String, name: String): String? {
            val folder = File(path)
            ScanPrune.skipReason(folder)?.let { return it }
            return ScanPrune.storeRootOwner(folder)?.let { "$it owns this tree — its games are the PC library's, not a ROM system" }
        }

        override fun systemFor(path: String, name: String): ConsoleSystemDef? =
            SystemOverridePrefs.resolveForFolder(context, File(path), systemsById)

        override fun assigned(): Map<String, String> = SystemOverridePrefs.assigned(context)
    }

    /** [under] for every games root, system folders only. */
    fun all(context: Context, systemsById: Map<String, ConsoleSystemDef>): List<Pair<File, ConsoleSystemDef>> =
        GamesRoots.current(context).flatMap { root -> under(context, root, systemsById).found }

    /**
     * The folders the person picked to choose a system for and has not
     * chosen yet ([SystemOverridePrefs.NOT_SET]), under any games root.
     */
    fun awaitingSystem(context: Context): List<File> {
        val roots = GamesRoots.current(context).map { it.absolutePath.trimEnd('/') + "/" }
        return SystemOverridePrefs.assigned(context)
            .filter { (path, systemId) -> systemId == SystemOverridePrefs.NOT_SET && roots.any { path.startsWith(it) } }
            .map { (path, _) -> File(path) }
            .filter { it.isDirectory }
    }
}
