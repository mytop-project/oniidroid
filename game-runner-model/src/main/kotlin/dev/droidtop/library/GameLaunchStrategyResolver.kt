package dev.droidtop.library

import java.io.File

/**
 * Determines which [GameLaunchStrategy] options are actually plausible for
 * one detected game folder — real per-entry facts, not a fixed table keyed
 * only on [GameEngine]. Two games of the same engine can have different
 * available strategies (one shipped a Linux build, the other didn't).
 */
object GameLaunchStrategyResolver {
    /**
     * The caller supplies the engine host and interpreter facts from its
     * platform. This resolver combines them with evidence from the folder.
     */
    fun resolve(
        engine: GameEngine,
        folder: File,
        kirikiroid2Installed: Boolean = false,
        engineHostInstalled: Boolean = false,
        engineHostEngineVersion: String? = null,
        // Whether enginehost's own UID can actually read the game folder
        // -- see EngineHost.canReachGameFolder. Defaults true so the pure
        // JVM tests, which model real readable game folders, stay
        // unchanged.
        engineHostCanReachFolder: Boolean = true,
        // Database-declared priority (EnginesDatabase, docs/SPEC.md 7e2):
        // AVAILABILITY stays [RunnerAvailability]'s own real checks -- the
        // order only decides which available strategy wins. Null keeps the
        // historical append order (and the pure-JVM unit tests untouched).
        preferredOrder: List<GameLaunchStrategy>? = null,
        // Whether the engines database declares an enginehost mapping
        // for [engine]. Defaults true so the pure JVM tests, which model
        // registry-covered engines, stay unchanged (same convention as
        // engineHostCanReachFolder above).
        enginehostSupported: Boolean = true,
    ): List<GameLaunchStrategy> = RunnerAvailability.evaluate(
        facts(
            engine = engine,
            folder = folder,
            kirikiroid2Installed = kirikiroid2Installed,
            engineHostInstalled = engineHostInstalled,
            engineHostEngineVersionKnown = engineHostEngineVersion != null,
            engineHostCanReachFolder = engineHostCanReachFolder,
            preferredOrder = preferredOrder,
            enginehostSupported = enginehostSupported,
        ),
    ).filter { it.state == RunnerState.READY }.map { it.strategy }

    /**
     * The folder half of [RunnerFacts] -- the one place a game folder is
     * read for "does this offer Windows / Linux at all", shared by the
     * launch path above and by the PC surface's availability rows, so the
     * two can never disagree about the same folder.
     *
     * The device-side parameters are left at their [RunnerFacts] defaults
     * unless a caller passes them; see that class for why "not measured"
     * is an honest answer rather than a guess.
     */
    fun facts(
        engine: GameEngine?,
        folder: File,
        kirikiroid2Installed: Boolean = false,
        engineHostInstalled: Boolean = false,
        engineHostEngineVersionKnown: Boolean = false,
        engineHostCanReachFolder: Boolean = true,
        enginehostSupported: Boolean = true,
        enginehostBundleCovers: Boolean? = null,
        enginehostCoreLabel: String? = null,
        windowsEnvironmentReady: Boolean = true,
        wineRendererWired: Boolean = true,
        x86TranslationRegistered: Boolean = true,
        preferredOrder: List<GameLaunchStrategy>? = null,
        linuxContainerRegistered: Boolean = true,
        linuxHostSupported: Boolean = true,
        linuxBuildSupported: Boolean = true,
    ): RunnerFacts = RunnerFacts(
        engine = engine,
        hasWindowsExecutable = GameExecutableResolver.hasWindowsCandidate(folder),
        hasLinuxBuild = hasLinuxBuild(folder),
        enginehostSupported = enginehostSupported,
        enginehostInstalled = engineHostInstalled,
        enginehostCanReachFolder = engineHostCanReachFolder,
        // Only offered when there's an actual engineVersion to launch
        // with -- a folder with no enginehost.json of its own and no
        // per-folder override set isn't a real available option yet, see
        // resolveEngineVersion's own doc comment.
        enginehostEngineVersionKnown = engineHostEngineVersionKnown || File(folder, "enginehost.json").isFile,
        enginehostBundleCovers = enginehostBundleCovers,
        enginehostCoreLabel = enginehostCoreLabel,
        kirikiroid2Installed = kirikiroid2Installed,
        windowsEnvironmentReady = windowsEnvironmentReady,
        wineRendererWired = wineRendererWired,
        x86TranslationRegistered = x86TranslationRegistered,
        linuxContainerRegistered = linuxContainerRegistered,
        linuxHostSupported = linuxHostSupported,
        linuxBuildSupported = linuxBuildSupported,
        preferredOrder = preferredOrder.orEmpty(),
    )

    /**
     * Real, checkable evidence that this folder contains a native Linux
     * build -- never assumed present just because an engine generally
     * supports Linux: the launcher [GameExecutableResolver.linuxExecutable]
     * would run, a `.sh` (Ren'Py's own launcher) or a `.x86_64` / `.x86`
     * ELF. The resolver is the one rule, so the runner row and the launch
     * agree. A `lib/<prefix>linux-<arch>/` folder alone is not one: a
     * Ren'Py game's Windows download ships `lib/py2-linux-x86_64/` holding
     * only `libsteam_api.so`, and offering the Linux container for it
     * ended at "no single obvious Linux launcher" (console, Projekt:
     * Passion's `_win` copy, 2026-11-23). The bare extensionless
     * executables the resolver falls back to are not counted here: on a
     * FAT or exFAT card every file reads as executable.
     */
    private fun hasLinuxBuild(folder: File): Boolean {
        if (folder.isFile) return GameExecutableResolver.hasLinuxElfExtension(folder.extension)
        val launcher = GameExecutableResolver.linuxExecutable(folder) ?: return false
        return launcher.extension.equals("sh", ignoreCase = true) || GameExecutableResolver.hasLinuxElfExtension(launcher.extension)
    }
}
