package dev.droidtop.app

import android.content.Context
import dev.droidtop.library.Library
import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.LibraryKinds
import dev.droidtop.library.scanFollowingGamesRoots
import dev.mytop.gaming.GamingLibraryFeed

/** Connects the shared Gaming Mode shell to the Android library's independent scans. */
internal class DroidtopGamingLibraryFeed(
    private val context: Context,
    private val library: Library,
) : GamingLibraryFeed<LibraryEntry> {
    override val games = library.backgroundScanState(LibraryKinds.GAMES)
    override val apps = library.backgroundScanState(LibraryKinds.APPS)

    override suspend fun observeGames(rescan: Boolean) {
        library.scanFollowingGamesRoots(context, LibraryKinds.GAMES, rescan = rescan)
    }

    override suspend fun observeApps(rescan: Boolean) {
        library.scanInBackground(LibraryKinds.APPS, rescan = rescan)
    }
}
