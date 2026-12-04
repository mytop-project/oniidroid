package dev.droidtop.library

import java.io.File

/** Outcome of a real PC-runtime launch attempt. */
data class PcLaunchResult(val succeeded: Boolean, val detail: String)

/**
 * Outcome of setting up the Windows environment. Separate from
 * [PcLaunchResult] despite the same shape because it answers a different
 * question -- "is there something to launch into" rather than "did this
 * game start" -- and a caller that conflates the two reports the wrong
 * thing to the user.
 */
data class PcProvisionResult(val succeeded: Boolean, val detail: String)

/**
 * The seam through which `library-core` reaches droidtop's real PC
 * runtimes: Wine/Box64 for Windows executables (`runtime-windows`'
 * `WineEngine`) and the container runtime for native Linux builds
 * (`runtime-common`'s `NativeLinuxGameSession`).
 *
 * It exists because `library-core` cannot depend on either module, and
 * the native-Linux half needs a live container session that only `:app`
 * knows how to obtain. Rather than duplicate that knowledge, `:app` installs an
 * implementation into [PcGameRuntimeRegistry] at startup and every
 * caller here goes through this interface -- the same swappable-seam
 * pattern [LaunchDisplay.chooser] and GameNative's own
 * `LinuxContainerBackend` already use.
 *
 * Real gap this closed: [GameLaunchStrategy.WINE_PREFIX] and
 * [GameLaunchStrategy.LINUX_CONTAINER] were both dead `error()` stubs
 * ("isn't wired to a running session yet"), so a detected engine game
 * with a perfectly good Windows build could be *offered* Wine and then
 * fail on activation. Now the strategy either really launches or reports
 * a specific, actionable reason it can't.
 */
interface PcGameRuntime {
    /**
     * Whether a Windows launch could succeed right now: a Wine prefix exists. A native Linux build has its own
     * container and never waits for one here ([launchLinux] names what is missing, "set up Linux games first").
     * Deliberately not "is a container session live": Windows games run through droidtop's Wine engine, which
     * needs no root and no container session (docs/SPEC.md 5b), and Linux games run in a container of their own
     * (docs/SPEC.md 3c).
     */
    val isAvailable: Boolean

    /**
     * Whether a Windows environment has actually been set up yet: the
     * one precondition a Windows launch has. A Wine launch needs no
     * container session (docs/SPEC.md 5b); a native Linux build has its own
     * container, made by [setUpLinuxGames] (docs/SPEC.md 3c).
     */
    val isProvisioned: Boolean

    /**
     * Creates the Wine container and installs the Windows environment
     * into it, reporting progress through [onStatus].
     *
     * [gamesRoots] are mapped as Wine drives at creation rather than
     * afterwards. That is the whole point of doing this here: upstream's
     * default drive list hardcodes its own package's private storage, so
     * a container made from it cannot see a games folder on an SD card
     * at all -- which is exactly the "arbitrary storage locations"
     * problem, and matches what a Winlator investigation found (no SD
     * drive mapping existed; adding one made the path resolve).
     *
     * Idempotent: an existing container is reported as already set up
     * rather than duplicated. These environments are hundreds of
     * megabytes and silently making a second one would be a real cost.
     */
    suspend fun provision(gamesRoots: List<File>, onStatus: (String) -> Unit): PcProvisionResult

    /**
     * Runs a Windows executable under Wine/Box64 from [workingDir] (the
     * game's folder unless the game's own settings name another inside
     * it), with [arguments] handed to it one by one, never through a
     * shell. Which program, folder and arguments is
     * [WindowsLaunchResolver]'s answer. [entryId] is the game's library
     * id: a game with Wine settings of its own starts in its own prefix,
     * every other game in the shared one, the same rule [prefixState]
     * and the game's Wine settings resolve with.
     */
    suspend fun launchWindows(
        executable: File,
        gameRoot: File,
        workingDir: File = gameRoot,
        arguments: List<String> = emptyList(),
        entryId: String? = null,
        /** Store-provided variables for this launch only, never persisted as prefix settings. */
        storeEnvironment: Map<String, String> = emptyMap(),
    ): PcLaunchResult

    /**
     * Runs a native Linux executable directly inside the container. [entryId] is the game's library id: a
     * game that keeps its saves in a home of its own ([LinuxGameOptionsPrefs]) starts with that home.
     */
    suspend fun launchLinux(executable: File, gameRoot: File, entryId: String? = null): PcLaunchResult

    /**
     * Runs [program], a file inside [gameRoot], in the container in the environment [entryId]'s game
     * starts in, and returns when it ends (docs/SPEC.md 7c, "Prefix tools for Linux games").
     */
    suspend fun runLinuxProgram(program: File, gameRoot: File, entryId: String): PcLaunchResult =
        PcLaunchResult(false, "this build cannot run Linux programs")

    /**
     * Whether [entryId]'s game can run x86 Linux programs: its Linux games container (its own or the shared one) has
     * FEX, and FEX's x86 rootfs is unpacked (docs/SPEC.md 3c). Reads small files; off the main thread.
     */
    fun linuxGameReady(entryId: String?): Boolean = false

    /** Whether this game has a registered container for native Linux programs. */
    fun linuxContainerReady(entryId: String?): Boolean = linuxGameReady(entryId)

    /**
     * "Set up Linux games" (docs/SPEC.md 3c): makes [entryId]'s Linux games container, installs FEX in it and fetches
     * FEX's x86 rootfs, saying each step through [onStatus]. [gameTitle] names a game's own container.
     */
    suspend fun setUpLinuxGames(entryId: String?, gameTitle: String?, onStatus: (String) -> Unit): PcProvisionResult =
        PcProvisionResult(false, "this build cannot run Linux games")

    suspend fun setUpLinuxGames(
        entryId: String?,
        gameTitle: String?,
        needsTranslation: Boolean,
        onStatus: (String) -> Unit,
    ): PcProvisionResult = setUpLinuxGames(entryId, gameTitle, onStatus)

    /** Ends the processes in the container that were started from [gameRoot]; returns the line to show. */
    suspend fun stopLinuxProcesses(gameRoot: File): String = "this build cannot run Linux programs"

    /**
     * Empties the home [entryId]'s game keeps its saves and settings in (only a game with a home of its
     * own has one); the shared container is never touched. Returns the line to show.
     */
    suspend fun resetLinuxHome(entryId: String): String = "this build cannot run Linux programs"

    /**
     * What the Wine prefix [entryId] runs in is set to -- the same
     * prefix its "Wine and graphics" row opens -- or null when no prefix
     * exists yet. Disk work.
     */
    fun prefixState(entryId: String?): PcPrefixState?

    /**
     * Writes [changes] into that prefix, through the same save path the
     * prefix's own configuration screen uses. Only an import's preview
     * calls this, with the changes it showed (docs/SPEC.md 7e3).
     */
    suspend fun applyPrefixChanges(entryId: String?, changes: dev.droidtop.library.lutris.WinePrefixChanges): PcProvisionResult
}

/**
 * The settings of one Wine prefix an import can touch, read back for its
 * preview (docs/SPEC.md 7e3). [shared] is true when other Windows games
 * run in this prefix too -- droidtop's one provisioned prefix (§5b) --
 * which the preview says before anything prefix-wide is written.
 */
data class PcPrefixState(
    val name: String,
    val shared: Boolean,
    val dxvk: Boolean,
    val esync: Boolean,
    /** gamenative component ids switched on (`direct3d`, `directsound`, ...). */
    val components: Set<String>,
    val env: Map<String, String>,
    val dllOverrides: Map<String, String>,
)

/** Set once by `:app` at startup; read by every `library-core` launch path. */
object PcGameRuntimeRegistry {
    @Volatile
    var runtime: PcGameRuntime? = null
}
