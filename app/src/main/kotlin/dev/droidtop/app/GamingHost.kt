package dev.droidtop.app

import android.content.Context
import dev.droidtop.library.Library
import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.LibraryKinds
import dev.droidtop.library.scanFollowingGamesRoots
import dev.mytop.gaming.GameLauncher
import dev.mytop.gaming.GamingLibraryFeed
import kotlinx.coroutines.flow.StateFlow

/**
 * What OniiDroid hands mytop-ui's shared Gaming shell (docs/SPEC.md, "Gaming Mode from mytop-ui"): A dispatches
 * through the library's own launch, and the Games and Apps streams are the library's two background scans.
 */
internal fun gamingLauncher(library: Library): GameLauncher<LibraryEntry, Unit> =
    GameLauncher { entry -> library.launch(entry) }

/**
 * Two independent streams, not one: Apps would otherwise wait for the much slower Games walk (Library.scanKinds).
 * Library owns one background job per section, so leaving Gaming cancels neither scan.
 */
internal class LibraryGamingFeed(private val context: Context, private val library: Library) : GamingLibraryFeed<LibraryEntry> {
    override val games: StateFlow<List<LibraryEntry>?> = library.backgroundScanState(LibraryKinds.GAMES)
    override val apps: StateFlow<List<LibraryEntry>?> = library.backgroundScanState(LibraryKinds.APPS)

    // Follows the games roots while Gaming is open, so a changed root set is walked (scanFollowingGamesRoots).
    override suspend fun observeGames(rescan: Boolean) {
        library.scanFollowingGamesRoots(context, LibraryKinds.GAMES, rescan = rescan)
    }

    override suspend fun observeApps(rescan: Boolean) {
        library.scanInBackground(LibraryKinds.APPS, rescan = rescan)
    }
}
