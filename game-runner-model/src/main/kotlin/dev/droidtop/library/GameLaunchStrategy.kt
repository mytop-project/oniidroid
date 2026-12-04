package dev.droidtop.library

/** Which engine a game folder was built with — decoupled from how it gets launched (see [GameLaunchStrategy]): several launch paths can exist for the same engine. */
enum class GameEngine {
    RENPY, RPG_MAKER_MV, RPG_MAKER_MZ, RPG_MAKER_VX_ACE, RPG_MAKER_VX, RPG_MAKER_XP,
    RPG_MAKER_2000_2003, KIRIKIRI,
    AUGUST, BURIKO, CATSYSTEM2, CMVS, FLASH_AIR, GODOT, HTML, UNREAL, UNITY,
    // Rows engines-database.json already carries that the library did not name: a game with no program (a LOVE folder or
    // .love file, an AGS .ags data file) was not detected at all (docs/SPEC.md 7e2b).
    LOVE2D, AGS,
}

/**
 * Ways droidtop knows of to actually run a detected game — deliberately
 * plural per direction ("we don't really want to hardcode limited paths
 * ... as wide a list of variety as possible"): the same [GameEngine] can
 * be reachable through more than one of these depending on what's
 * actually on disk and what's actually installed, and droidtop should
 * offer all of them, not assume one.
 */
enum class GameLaunchStrategy {
    /**
     * Hand off to `dev.enginehost` — using its launch API. The real default
     * for the engines it covers (the engines database's enginehost mappings).
     */
    ENGINEHOST,

    /** Hand off to the third-party Kirikiroid2/krkr2 interpreter — using its app entry point. Real, wired today, but generic-open-only (opens the app, not a specific game — per-game launch is unavailable). */
    KIRIKIROID2,

    /** Run inside a Wine prefix (`:runtime-windows`'s `WineEngine`) — works for any engine's Windows/.exe export. Really launches, through the `PcGameRuntime` seam `:app` fills in (see `launchOnPcRuntime`) -- `library-core` reaches a live prefix without needing a Wine engine of its own. */
    WINE_PREFIX,

    /** Run as a native process inside a Linux container (`runtime-common`'s `NativeLinuxGameSession`) — only meaningful for an engine/export that actually has a Linux build. Really launches, through the same `PcGameRuntime` seam as [WINE_PREFIX]. */
    LINUX_CONTAINER,
}

/** Display name for the launch route. */
fun GameLaunchStrategy.displayName(): String = when (this) {
    GameLaunchStrategy.ENGINEHOST -> "Enginehost"
    GameLaunchStrategy.KIRIKIROID2 -> "Kirikiroid2"
    GameLaunchStrategy.WINE_PREFIX -> "Wine"
    GameLaunchStrategy.LINUX_CONTAINER -> "Linux container"
}
