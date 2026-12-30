package dev.droidtop.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import dev.droidtop.hostbridge.DesktopOutput
import dev.droidtop.hostbridge.DesktopOutputs
import dev.droidtop.hostbridge.DesktopWindows
import dev.droidtop.hostbridge.HostBridge
import dev.droidtop.hostbridge.SwayOutputs
import dev.droidtop.hostbridge.HostedOutputs
import dev.droidtop.hostbridge.SessionOutputController
import dev.droidtop.runtime.BundledImageRepositories
import dev.droidtop.runtime.CompositorProvisioning
import dev.droidtop.runtime.Container
import dev.droidtop.runtime.ContainerRole
import dev.droidtop.runtime.ContainerRuntime
import dev.droidtop.runtime.CraneImageCatalogResolver
import dev.droidtop.runtime.DisplayOutput
import dev.droidtop.runtime.DisplayOutputKind
import dev.droidtop.runtime.DesktopScale
import dev.droidtop.runtime.FailureText
import dev.droidtop.runtime.KnownImageRepository
import dev.droidtop.runtime.PrimaryProvisioning
import dev.droidtop.runtime.resolveCurrent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface DesktopSessionState {
    data object Idle : DesktopSessionState

    /**
     * [detail] is the latest thing the container reported while booting (a first boot installs the desktop), if any.
     * [firstStart]: this start made the Linux system, so it downloads and installs, which takes minutes; a restart or
     * a later start reuses it (mytop-project/tracker#687, #693). [downloading]: the Linux system is being downloaded,
     * before its first boot.
     */
    data class Connecting(
        val detail: String? = null,
        val firstStart: Boolean = false,
        val downloading: Boolean = false,
    ) : DesktopSessionState
    data class Connected(
        val hostBridge: HostBridge,
        /**
         * The compositor outputs the desktop has, each with the Android display it is for: the primary's first, then
         * any [DesktopSessionService.extendTo] added for another display (mytop-project/tracker#908, step D2).
         */
        val outputs: List<DesktopOutput>,
        /**
         * The taskbar's window actions for the compositor the session started
         * ([PrimaryProvisioning.compositorCommand], "sway" or "labwc" today): the Wayland
         * protocol has no way to ask a compositor what it implements, and sway ignores
         * zwlr_foreign_toplevel_handle_v1's set_minimized (mytop-project/tracker#145, #391).
         */
        val windows: DesktopWindows,
        /** The running primary container + the runtime that created it — what a native Linux game needs to run as a Wayland client sharing this same desktop (Windows games go through `:runtime-windows`'s own `WineEngine` and need neither). */
        val runtime: ContainerRuntime,
        val container: Container,
        /**
         * Whether the admitted compositor can create a named virtual output on another display.
         * The hosted protocol must be present; unsupported sessions offer no second screen.
         */
        val extendable: Boolean = false,
        val hosted: Boolean = false,
        val outputAuthorityLost: Boolean = false,
    ) : DesktopSessionState {
        /** The display the desktop's primary output is drawn for. */
        val primaryOutput: DisplayOutput get() = outputs.first().display
    }
    /**
     * [stopped]: the desktop was running and its compositor went away, rather than failing to start. [lastLine]: the
     * boot's last line of output before a failed start, if it printed any; [details]: the whole failure as text, for
     * the page's Copy details ([desktopFailure]).
     */
    data class Failed(
        val message: String,
        val stopped: Boolean = false,
        val lastLine: String? = null,
        val details: String? = null,
    ) : DesktopSessionState
}

/** What a failed start shows: the sentence, and the text Copy details puts on the clipboard. */
internal data class DesktopFailure(val message: String, val details: String)

/**
 * The failed page's words for a start that failed (docs/SPEC.md 3, "The desktop's pages speak plainly"): [message],
 * with the cause's plain clause when it has one ([FailureText.specific], the clause the terminal shows too), so
 * "Couldn't install the Linux system: there is no connection." The details hold [log], droidtop's own account of the
 * failure, the cause's class and the boot's [lastLine] when the log does not already quote it. Pure.
 */
internal fun desktopFailure(message: String, cause: Throwable?, log: String, lastLine: String?): DesktopFailure {
    val why = cause?.let(FailureText::specific)
    val shown = if (why == null) message else "${message.removeSuffix(".")}: $why."
    val details = listOfNotNull(
        shown,
        log.takeIf { it != message },
        cause?.javaClass?.name,
        lastLine?.takeIf { !log.contains(it) }?.let { "Last output: $it" },
    ).joinToString("\n")
    return DesktopFailure(shown, details)
}

/**
 * Owns the primary container's lifecycle and the host-bridge connection to
 * it — kept alive independent of whether MainActivity (or any other
 * Activity presenting a DisplayOutput) is in the foreground, since the
 * "desktop" should keep running when, e.g., the user is only interacting
 * via the second-screen trackpad.
 *
 * The session, in order: pick the backend ([ContainerRuntimeFactory]: root
 * gives droidspaces, anything else proot), prove the device can run it
 * ([ContainerRuntime.checkSystemRequirements]), find or create the PRIMARY
 * container from the user's Desktop-setup choice, boot it (a first boot
 * provisions the compositor, see [CompositorProvisioning]; progress lands
 * in [DesktopSessionState.Connecting.detail]), and connect [HostBridge] to
 * its compositor's socket.
 *
 * The primary container is made once and then reused, session after
 * session: it is the user's desktop, with whatever they installed in it.
 * It is only recreated when the user has since chosen a different image in
 * Desktop setup. Re-resolving the catalog's `latest` on every start (the
 * previous behaviour) meant a registry publishing a new `latest` silently
 * replaced the whole container on the next session.
 *
 * [state] is how `:shell-desktop`'s `DesktopShell` and `:app`'s
 * `MainActivity` observe the session.
 *
 * The session is Desktop mode's (docs/SPEC.md §3, "Stopping is a stop").
 * It ends when the person leaves Desktop for Gaming, turns Desktop mode
 * off, stops the primary in Containers or presses the notification's
 * Stop, and ending it stops the primary container with everything running
 * on the desktop, whether it had finished booting or not. It is not
 * sticky: a process Android killed does not come back as a desktop nobody
 * opened.
 */
class DesktopSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    /** The primary being booted, before the session is [DesktopSessionState.Connected]; stopped with the service all the same. */
    @Volatile
    private var booting: Pair<ContainerRuntime, Container>? = null

    /** The library inside the desktop (docs/SPEC.md 2a), from the moment the session is up. */
    @Volatile
    private var libraryEntries: DesktopLibraryEntries? = null

    /** The session's windows for plugins (docs/plugin-api.md 1.12, mytop-project/tracker#221), while it is connected. */
    private var pluginWindows: DesktopPluginWindows? = null

    /** Why the session is ending on its own (its compositor went away), for the page shown after it; null when it was stopped. */
    @Volatile
    private var endedBecause: String? = null

    /** The boot's latest line of output in this session, for the failed page ([fail]); null before it printed any. */
    @Volatile
    private var lastBootLine: String? = null

    /** Whether this session made its primary container ([findOrCreatePrimary]): its start is the long first one. */
    @Volatile
    private var firstStart = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, buildNotification())
        sessionScope = scope
        appContext = applicationContext
        _stateHolder.value = DesktopSessionState.Connecting()
        scope.launch { connect() }
    }

    override fun onDestroy() {
        // Real fix for a confirmed on-device leak: droidspaces child
        // processes survived past app force-stop because nothing ever
        // stopped the container. The stop is an `su` process plus a
        // droidspaces stop, seconds long, so it runs in [reaperScope],
        // which outlives this service, rather than blocking the main
        // thread here (audit 2026-09-24, C4: an ANR risk); scope.cancel()
        // below cannot reach it. A session started before it finishes
        // waits for it (see connect).
        // A primary still booting is stopped too: cancelling the boot's
        // wait alone would leave its compositor coming up with nobody to
        // stop it.
        DesktopKeyboardLayout.stopWatching(applicationContext)
        displayListener?.let { getSystemService(android.hardware.display.DisplayManager::class.java)?.unregisterDisplayListener(it) }
        displayListener = null
        displayCommands?.queue?.close()
        displayCommands = null
        sessionOutputs = null
        libraryEntries?.stop()
        libraryEntries = null
        pluginWindows?.stop()
        pluginWindows = null
        EngineApiServer.stop(applicationContext)
        val connected = _stateHolder.value as? DesktopSessionState.Connected
        connected?.hostBridge?.disconnect()
        val live = connected?.let { it.runtime to it.container } ?: booting
        live?.let { (runtime, container) ->
            pendingStop = reaperScope.launch {
                runCatching { runtime.stop(container) }
                    .onFailure { android.util.Log.w(TAG, "Stopping primary container on destroy failed", it) }
            }
        }
        booting = null
        _stateHolder.value = endedBecause?.let { DesktopSessionState.Failed(it, stopped = true) } ?: DesktopSessionState.Idle
        sessionScope = null
        // The seat belongs to the bridge that has just gone away. Dropped
        // here so no surface -- the desktop viewport or the second screen
        // -- can be handed one pointing at a dead connection.
        dev.droidtop.input.InputSeats.clear()
        scope.cancel()
        super.onDestroy()
        // Restart desktop (mytop-project/tracker#687): the new session starts once this one has ended; its connect()
        // waits for the container stop launched above.
        if (restartAfterStop) {
            restartAfterStop = false
            start(applicationContext)
        }
    }

    private suspend fun connect() {
        android.util.Log.i(TAG, "Desktop session connecting")
        // The last session's container stop, if it is still running.
        pendingStop?.join()
        val runtime: ContainerRuntime = ContainerRuntimeFactory.select(applicationContext)
        android.util.Log.i(TAG, "Runtime selected: ${runtime.javaClass.simpleName}")

        val check = runtime.checkSystemRequirements()
        if (!check.succeeded) {
            val detail = check.stderr.ifBlank { check.stdout }.trim()
            // A kernel that refuses ptrace has one way that works, said as onboarding says it (mytop-project/tracker#555).
            fail(
                if (runtime !is dev.droidtop.runtime.linux.root.DroidSpacesRuntime && detail.contains("ptrace", ignoreCase = true)) {
                    desktopCheckMessage(false, rooted = false, error = detail)
                } else {
                    "This device can't run the desktop."
                },
                log = "This device can't run ${runtime.javaClass.simpleName}: $detail",
            )
            return
        }
        android.util.Log.i(TAG, "${runtime.javaClass.simpleName} system check passed")

        val repository = try {
            chosenRepository()
        } catch (t: Throwable) {
            val reason = if (DesktopSetupPrefs.preferredPrimaryImageId(applicationContext) == null) {
                "No Linux system is chosen yet. Choose one in Desktop setup."
            } else {
                "The Linux system chosen for the desktop isn't offered any more. Choose another in Desktop setup."
            }
            fail(reason, t, log = t.message ?: "No desktop image chosen")
            return
        }
        val provisioning = try {
            provisioningFor(repository, runtime)
        } catch (t: Throwable) {
            fail("This Linux system has no desktop OniiDroid can set up. Choose another in Desktop setup.", t,
                log = "Couldn't determine how to provision a compositor: ${t.message}")
            return
        }

        val primary = try {
            findOrCreatePrimary(runtime, repository, provisioning)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // The session was stopped while the primary was still being
            // made (the notification's Stop during the image download,
            // the one phase long enough to press it in): that is not a
            // failure to report either.
            throw e
        } catch (t: Throwable) {
            // Plain on the page; the runtime's own text (paths, ids, the compositor) goes to logcat only (SPEC 2b, #693).
            fail("Couldn't install the Linux system.", t, log = "Couldn't create the primary container: ${t.message}")
            return
        }
        android.util.Log.i(TAG, "Primary container: ${primary.id}")

        try {
            runtime.validatePrimaryProvisioning(primary, provisioning)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            fail("The existing Linux system is not supported by this desktop review.", t,
                log = "Primary compatibility check failed: ${t.message}")
            return
        }
        booting = runtime to primary
        // The panel's files are read by sway as it starts; written every time, so an update reaches them.
        // The desktop dark or light as droidtop is, and its background (docs/SPEC.md 2b "Desktop appearance", #694).
        val dark = !dev.droidtop.library.settings.AppearancePrefs.light(applicationContext)
        dev.droidtop.runtime.DesktopAppearance.dark = dark
        val backgroundChoice = DesktopSetupPrefs.background(applicationContext)
        val background = backgroundChoice.color(dark)
        if (!provisioning.requiresPrivateHost) runCatching { dev.droidtop.runtime.DesktopPanel.writeConfigs(
                filesDir, DesktopSetupPrefs.panel(applicationContext), DesktopSetupPrefs.tileWindows(applicationContext), background,
                picture = backgroundChoice == dev.droidtop.runtime.DesktopAppearance.Background.PICTURE,
            ) }
            .onFailure { android.util.Log.w(TAG, "Writing the desktop panel's config failed", it) }
        try {
            runtime.start(primary, provisioning) { line ->
                lastBootLine = line
                _stateHolder.value = DesktopSessionState.Connecting(line, firstStart)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // The session was stopped while booting (the notification's
            // Stop, leaving Desktop): that is not a failure to report.
            throw e
        } catch (t: Throwable) {
            fail("The Linux system didn't start.", t, log = "Couldn't start the primary container: ${t.message}")
            return
        }
        android.util.Log.i(TAG, "Primary container started")
        logContainerIdentity(runtime, primary)

        val hostBridge = HostBridge()
        val connectionDescription = if (provisioning.requiresPrivateHost) "private compositor endpoint" else runtime.primaryWaylandSocketPath()
        val connected = if (provisioning.requiresPrivateHost) {
            runtime.takePrimaryHostEndpoint()?.let { hostBridge.connect(it) } ?: false
        } else {
            hostBridge.connect(connectionDescription)
        }
        if (!connected) {
            fail("The desktop started, but OniiDroid couldn't show it.", log = "HostBridge couldn't connect to $connectionDescription")
            return
        }
        android.util.Log.i(TAG, "HostBridge connected to $connectionDescription — desktop session up")

        val windows = DesktopWindows(hostBridge, provisioning.compositorCommand, runtime.hostSocketDir())
        // Select the one controller that the admitted compositor actually offers.
        // Hosted Carabiner never falls back to Sway IPC or to a public output control.
        val hosted = provisioning.requiresPrivateHost
        sessionOutputs = when {
            hosted && hostBridge.supportsHostedOutputs() -> HostedOutputs(hostBridge)
            !hosted && provisioning.compositorCommand.substringBefore(' ') == "sway" -> SwayOutputs(hostBridge, runtime.hostSocketDir())
            else -> null
        }
        val extendable = sessionOutputs != null
        if (extendable) {
            val commands = SessionDisplayQueue<HostBridge, DisplayCommand>(hostBridge)
            displayCommands = commands
            scope.launch {
                for (command in commands.queue) {
                    when (command) {
                        is DisplayCommand.Extend -> {
                            val result = extendNow(commands.bridge, command.display)
                            val callback = command.completed
                            if (callback != null) {
                                kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
                                    val live = _stateHolder.value as? DesktopSessionState.Connected
                                    if (live?.hostBridge === commands.bridge) callback(result)
                                }
                            }
                        }
                        is DisplayCommand.Retract -> retractNow(commands.bridge, command.displayId)
                    }
                }
            }
        }
        _stateHolder.value = DesktopSessionState.Connected(
            hostBridge,
            listOf(DesktopOutput(primaryDisplayOutput(), hostBridge.outputNames().firstOrNull().orEmpty())),
            windows,
            runtime,
            primary,
            extendable,
            hosted,
        )
        if (hosted && !extendable && provisioning.carabinerAlpineSeries == "3.23") {
            dev.droidtop.library.settings.Notices.flash(
                getString(R.string.desktop_fixed_alpine_output),
                tone = dev.droidtop.library.settings.NoticeTone.Caution,
                context = applicationContext,
            )
        }
        pluginWindows = DesktopPluginWindows(applicationContext, hostBridge, windows).also { it.start(scope) }
        scope.launch { watchCompositor(hostBridge) }
        if (extendable) watchDisplayRemovals(hostBridge)
        libraryEntries = DesktopLibraryEntries(applicationContext, LibraryCore.library(applicationContext)).also { it.start(scope) }
        // The Docker Engine API on docker.sock and the libpod API on podman.sock, for clients that talk to a daemon
        // (docs/SPEC.md 3d, D14, D15).
        EngineApiServer.start(applicationContext, scope)
        // App containers whose program starts with the desktop (docs/SPEC.md 3, "The image's own program").
        scope.launch { runCatching { ContainerPrograms.startWithDesktop(applicationContext, runtime) } }
        // The physical keyboard's layout, compiled in the container (docs/SPEC.md 6b, mytop-project/tracker#387).
        DesktopKeyboardLayout.startWatching(applicationContext)
        // Fonts for all languages are a Downloads job, not part of the boot (mytop-project/tracker#390): started only
        // when this desktop does not have them yet, which one cheap test in the container answers.
        if (DesktopSetupPrefs.allLanguageFonts(applicationContext)) {
            scope.launch {
                val installed = runCatching {
                    runtime.exec(primary, listOf("test", "-f", dev.droidtop.runtime.DesktopFonts.MARKER), emptyMap()).exitCode == 0
                }.getOrDefault(true)
                if (!installed) DesktopFontsJob.ensure(applicationContext)
            }
        }
    }

    /**
     * Ends the session when its compositor goes away (docs/SPEC.md 6b "When the desktop stops",
     * mytop-project/tracker#688): sway crashed, or something in the container killed it. Nothing reaches the desktop
     * after that, yet the session read "Connected" and the viewport kept its last frame with input going nowhere.
     * The session ends as a stop does, so the container's leftovers are stopped and Try again boots it afresh,
     * and the page says the desktop stopped.
     */
    private suspend fun watchCompositor(hostBridge: HostBridge) {
        while (!hostBridge.connectionLost()) {
            if (hostBridge.hostedOutputAuthorityLost()) {
                _stateHolder.update { state ->
                    if (state is DesktopSessionState.Connected && state.hostBridge === hostBridge && !state.outputAuthorityLost) {
                        state.copy(extendable = false, outputAuthorityLost = true)
                    } else state
                }
            }
            kotlinx.coroutines.delay(COMPOSITOR_CHECK_MS)
        }
        android.util.Log.e(TAG, "The compositor closed the connection; ending the desktop session")
        endedBecause = "It closed unexpectedly, and the windows that were open on it closed with it."
        stopSelf()
    }

    /**
     * Retracts the desktop's output for a display Android removes (mytop-project/tracker#908, step D2). The callback runs on
     * the main thread and only queues the retract, which talks to sway, on the session's IO scope; a display with no
     * output of the desktop's makes it a no-op.
     */
    private fun watchDisplayRemovals(bridge: HostBridge) {
        val displays = getSystemService(android.hardware.display.DisplayManager::class.java) ?: return
        val listener = object : android.hardware.display.DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) {
                val live = _stateHolder.value as? DesktopSessionState.Connected
                if (live?.hostBridge === bridge) retract(displayId)
            }
        }
        displays.registerDisplayListener(listener, android.os.Handler(android.os.Looper.getMainLooper()))
        displayListener = listener
        // The session ended while this was registering: onDestroy has already run, so undo it here.
        if (!scope.isActive) {
            displays.unregisterDisplayListener(listener)
            displayListener = null
            if (displayCommands?.bridge === bridge) {
                displayCommands?.queue?.close()
                displayCommands = null
                sessionOutputs = null
            }
        }
    }

    /** The listener [watchDisplayRemovals] registered, unregistered with the session. */
    @Volatile
    private var displayListener: android.hardware.display.DisplayManager.DisplayListener? = null

    /**
     * The existing PRIMARY when it was made from the image the user still
     * has chosen; otherwise a new one from that image, resolved against the
     * live registry now (docs/SPEC.md §3a).
     */
    private suspend fun findOrCreatePrimary(
        runtime: ContainerRuntime,
        repository: KnownImageRepository,
        provisioning: PrimaryProvisioning,
    ): Container {
        val existing = runtime.listContainers().firstOrNull { it.container.role == ContainerRole.PRIMARY }?.container
        if (existing != null && DesktopSetupPrefs.primaryCreatedFrom(applicationContext) == repository.id) {
            android.util.Log.i(TAG, "Reusing the primary container made from ${repository.id}")
            return existing
        }
        if (existing != null && provisioning.requiresPrivateHost) {
            error("The existing Linux system belongs to another selection. It has not been replaced.")
        }
        firstStart = true
        // The page names the phase in plain words; the repository's path ("library/alpine") is for the log.
        _stateHolder.value = DesktopSessionState.Connecting(firstStart = true, downloading = true)
        val resolver = CraneImageCatalogResolver(applicationContext)
        val image = if (provisioning.requiresPrivateHost) resolver.resolve(repository, checkNotNull(provisioning.carabinerImageTag))
            else resolver.resolveCurrent(repository)
        android.util.Log.i(
            TAG,
            "Creating the primary container from ${image.repository.registry}/${image.repository.repository}:${image.tag} " +
                "(pull + unpack can take a while)",
        )
        val created = runtime.createPrimary(image.toRootfsImage(), provisioning)
        DesktopSetupPrefs.setPrimaryCreatedFrom(applicationContext, repository.id)
        return created
    }

    /**
     * The USER-chosen primary repository (onboarding's `DESKTOP_SETUP`
     * step, or its Settings re-entry point, via [DesktopSetupPrefs]).
     * There is deliberately NO fallback pick: droidtop never chooses an
     * image the user didn't (per direction — an earlier "first PRIMARY-role
     * entry" fallback silently selected alpine on the first live run). No
     * choice, or a stale choice a catalog edit removed, fails with guidance.
     */
    private fun chosenRepository(): KnownImageRepository {
        val repositories = BundledImageRepositories.load(applicationContext).repositories
        val preferredId = DesktopSetupPrefs.preferredPrimaryImageId(applicationContext)
        return repositories.firstOrNull { it.id == preferredId }
            ?: error(
                if (preferredId == null) {
                    "No desktop image chosen yet. Pick one in Desktop setup."
                } else {
                    "The chosen desktop image ('$preferredId') is no longer in the catalog — pick one in Desktop setup"
                }
            )
    }

    private suspend fun provisioningFor(repository: KnownImageRepository, runtime: ContainerRuntime): PrimaryProvisioning {
        if (CarabinerReviewPackage.enabled(applicationContext)) {
            val existing = runtime.listContainers().firstOrNull { it.container.role == ContainerRole.PRIMARY }?.container
            if (existing != null) check(DesktopSetupPrefs.primaryCreatedFrom(applicationContext) == repository.id) {
                "The existing Linux system belongs to another selection; it has not been replaced."
            }
            val series = when (repository.os) {
                "debian" -> if (existing == null) "13" else checkNotNull(
                    CompositorProvisioning.carabinerDebianSeriesOf(runtime.primaryDebianRelease(existing).orEmpty())) {
                    "The existing Linux system is not qualified Debian 13; it has not been replaced."
                }
                "alpine" -> if (existing == null) "3.24" else checkNotNull(
                    CompositorProvisioning.carabinerSeriesOf(runtime.primaryAlpineRelease(existing).orEmpty())) {
                    "The existing Linux system is not a qualified Alpine series; it has not been replaced."
                }
                else -> error("The selected Linux system has no qualified Carabiner package.")
            }
            return CarabinerReviewPackage.prepare(applicationContext, repository, series)
        }
        val desktopEnvironment = repository.desktopEnvironment
            ?: error("PRIMARY entry ${repository.id} has no desktopEnvironment set")
        return CompositorProvisioning.plan(
            repository.os,
            desktopEnvironment,
            printing = DesktopSetupPrefs.printing(applicationContext),
            panel = DesktopSetupPrefs.panel(applicationContext),
        )
            ?: error("No known compositor provisioning for ${repository.os}/$desktopEnvironment")
    }

    /**
     * One exec into the booted container, logged: which system is actually
     * running, and proof that [ContainerRuntime.exec] works before anything
     * (the terminal, the Start menu) depends on it.
     */
    private suspend fun logContainerIdentity(runtime: ContainerRuntime, primary: Container) {
        val probe = runCatching {
            runtime.exec(primary, listOf("/bin/sh", "-c", "uname -m; . /etc/os-release && echo \"\$PRETTY_NAME\"; id -u"))
        }
        // runCatching would also swallow the session's own cancellation
        // (the notification's Stop while the probe ran) as an exec
        // failure, and connect() would walk on to the host bridge of a
        // session that is being stopped. That is not a failure to report.
        probe.exceptionOrNull()?.let { failure ->
            if (failure is kotlinx.coroutines.CancellationException) throw failure
        }
        probe.onSuccess { result ->
            android.util.Log.i(
                TAG,
                "Container identity (exec exit ${result.exitCode}): ${result.stdout.lines().filter { it.isNotBlank() }.joinToString(" | ")}" +
                    if (result.stderr.isNotBlank()) " stderr: ${result.stderr.trim()}" else "",
            )
        }.onFailure { android.util.Log.w(TAG, "Container identity exec failed", it) }
    }

    private fun primaryDisplayOutput(): DisplayOutput {
        @Suppress("DEPRECATION") // minSdk 26; WindowMetrics needs API 30+
        val metrics = resources.displayMetrics
        return DisplayOutput(
            id = "primary",
            androidDisplayId = android.view.Display.DEFAULT_DISPLAY,
            kind = DisplayOutputKind.PRIMARY_SCREEN,
            widthPx = metrics.widthPixels,
            heightPx = metrics.heightPixels,
            densityDpi = metrics.densityDpi,
        )
    }

    // Failures used to render ONLY in the Desktop shell's own UI text --
    // debugging the first real on-device pipeline run meant screenshotting
    // the shell to read error strings. Every failure now also lands in
    // logcat with its stack trace.
    // [message] is what the page says, in plain words with the one thing to do (mytop-project/tracker#693); [log] is the
    // same failure in droidtop's own terms (the container, the compositor, the socket) for logcat. The page adds the
    // cause's plain clause and the boot's last line, and Copy details carries the rest ([desktopFailure]).
    private fun fail(message: String, cause: Throwable? = null, log: String = message) {
        android.util.Log.e(TAG, "Desktop session failed: $log", cause)
        val shown = desktopFailure(message, cause, log, lastBootLine)
        _stateHolder.value = DesktopSessionState.Failed(shown.message, lastLine = lastBootLine, details = shown.details)
    }

    private fun buildNotification(): Notification {
        val channelId = "desktop_session"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(channelId, "Desktop session", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val stop = android.app.PendingIntent.getService(
            this,
            0,
            Intent(this, DesktopSessionService::class.java).setAction(ACTION_STOP),
            android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, channelId)
            .setContentTitle("OniiDroid desktop")
            .setContentText("Running the shared desktop session")
            // droidtop's own mark, not a generic system glyph: the adaptive
            // icon's monochrome layer doubles as the notification silhouette
            // (one icon shape, see mipmap-anydpi-v26/ic_launcher.xml).
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        private const val TAG = "droidtop.DesktopSession"
        private const val ACTION_STOP = "dev.droidtop.app.action.STOP_DESKTOP_SESSION"

        /** Starts the desktop session (a no-op while one runs). */
        fun start(context: android.content.Context) {
            context.startForegroundService(Intent(context, DesktopSessionService::class.java))
        }

        /** Ends the desktop session, stopping the primary container and everything on the desktop. */
        fun stop(context: android.content.Context) {
            context.stopService(Intent(context, DesktopSessionService::class.java))
        }

        /**
         * Stops the desktop session and starts it again (Start > System > Restart desktop, mytop-project/tracker#687),
         * so the settings that apply "when the desktop next starts" apply now. Keep the desktop running and its
         * answer are untouched. With no session running it is a plain start.
         */
        fun restart(context: android.content.Context) {
            if (_stateHolder.value is DesktopSessionState.Idle) {
                start(context)
                return
            }
            restartAfterStop = true
            stop(context)
        }

        /** Set by [restart]: the destroyed service starts the next session itself, after its own teardown. */
        @Volatile
        private var restartAfterStop = false

        /** Where a destroyed service's container stop runs; process-lifetime, never cancelled. */
        private val reaperScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile
        private var pendingStop: kotlinx.coroutines.Job? = null
        private const val NOTIFICATION_ID = 1

        /** How often a running session asks whether its compositor is still there; one cheap native call. */
        private const val COMPOSITOR_CHECK_MS = 1_000L
        private val _stateHolder = MutableStateFlow<DesktopSessionState>(DesktopSessionState.Idle)

        /** Observed by DesktopShell/MainActivity instead of a null/null placeholder. */
        val state: StateFlow<DesktopSessionState> = _stateHolder.asStateFlow()

        init {
            // Home and droidtop's icon go back to a running desktop (SPEC 2c, mytop-project/tracker#352). Nothing reads
            // the session before this class loads, and before then none is running.
            dev.droidtop.library.settings.Modes.desktopLive = { _stateHolder.value is DesktopSessionState.Connected }
        }

        @Volatile
        private var sessionScope: CoroutineScope? = null

        /** The application, for the Desktop settings [extendTo] sizes an output by. */
        @Volatile
        private var appContext: android.content.Context? = null

        /** What adds and removes the session's outputs; null without an admitted output lifecycle. */
        @Volatile
        private var sessionOutputs: SessionOutputController? = null

        /** One output change at a time: each reads the session, asks the compositor, then records its result. */
        private val outputsLock = Mutex()

        private sealed interface DisplayCommand {
            data class Extend(val display: DisplayOutput, val completed: ((Boolean) -> Unit)?) : DisplayCommand
            data class Retract(val displayId: Int) : DisplayCommand
        }

        /** Session identity and FIFO queue are published together, before Connected. */
        @Volatile
        private var displayCommands: SessionDisplayQueue<HostBridge, DisplayCommand>? = null


        /**
         * Gives the Android display [display] its own output in the desktop (mytop-project/tracker#908, step D2): a new
         * sway headless output, sized to the display's pixels at the scale the primary's output would have on it
         * (the Desktop scale and resolution settings with the display's own density, [DesktopScale]), placed right
         * of the outputs already there. [DesktopSecondScreen] shows it there (D3) and calls this again with the size of
         * the surface it is shown on; nothing decides to show it yet (D5).
         *
         * Idempotent: a display that already has an output keeps it, sized and placed again. The primary's own
         * display is never given a second one. Runs on the session's IO scope; returns false when no session is up or
         * its compositor cannot make another output ([DesktopSessionState.Connected.extendable]: it used to return
         * true under labwc, and the other screen opened a window with no desktop in it).
         */
        fun extendTo(display: DisplayOutput, completed: ((Boolean) -> Unit)? = null): Boolean {
            val session = _stateHolder.value as? DesktopSessionState.Connected ?: return false
            if (!session.extendable) return false
            val commands = displayCommands ?: return false
            return commands.offer(session.hostBridge, DisplayCommand.Extend(display, completed))
        }

        /**
         * Removes the output [extendTo] gave the Android display [displayId] (sway's `output <name> unplug`) and
         * forgets it; a no-op when it has none. The session calls it itself when Android removes the display. Runs
         * on the session's IO scope; returns false when no session is up.
         */
        fun retract(displayId: Int): Boolean {
            val session = _stateHolder.value as? DesktopSessionState.Connected ?: return false
            if (session.outputAuthorityLost) return false
            val commands = displayCommands ?: return false
            return commands.offer(session.hostBridge, DisplayCommand.Retract(displayId))
        }

        /**
         * Resize the actual primary and then reflow extra displays in the same
         * serialized session. Never claim a hosted resize from a fallback.
         */
        suspend fun resizePrimary(width: Int, height: Int, scale: Double): Boolean {
            val session = _stateHolder.value as? DesktopSessionState.Connected ?: return false
            val scope = sessionScope ?: return false
            // Surface disposal may cancel the waiting UI, but not an admitted
            // native output operation while this desktop session remains alive.
            return scope.async(Dispatchers.IO) { resizePrimaryNow(session.hostBridge, width, height, scale) }.await()
        }

        private suspend fun resizePrimaryNow(bridge: HostBridge, width: Int, height: Int, scale: Double): Boolean =
            outputsLock.withLock {
                val session = _stateHolder.value as? DesktopSessionState.Connected ?: return@withLock false
                if (session.hostBridge !== bridge || session.outputAuthorityLost || bridge.hostedOutputAuthorityLost()) return@withLock false
                val controller = sessionOutputs
                val primaryName = session.outputs.first().outputName
                val sized = if (controller != null) {
                    controller.resizePrimary(primaryName, width, height, scale)
                } else {
                    !session.hosted && session.hostBridge.setOutputSize(width, height, scale)
                }
                if (!sized) return@withLock false
                if (!isCurrentSession(session)) return@withLock false
                if (controller != null) {
                    reflow(session, controller, session.outputs.drop(1))
                }
                true
            }

        private fun isCurrentSession(session: DesktopSessionState.Connected): Boolean =
            (_stateHolder.value as? DesktopSessionState.Connected)?.hostBridge === session.hostBridge

        /** The hosted layout is left-to-right in Android's session display order. */
        private fun placementX(session: DesktopSessionState.Connected, target: String?): Int? {
            if (!session.hosted) return 0 // the transitional Sway controller owns legacy placement
            val preceding = session.outputs.takeWhile { it.outputName != target }.map { it.outputName }
            return DesktopOutputs.nextPosition(session.hostBridge.outputPlacements(), preceding)
        }

        private data class DisplayGeometry(val width: Int, val height: Int, val scale: Double)

        private fun displayGeometry(context: android.content.Context, display: DisplayOutput): DisplayGeometry {
            val prefs = dev.droidtop.library.settings.DesktopPrefs.read(context)
            val factor = DesktopScale.resolutionFactor(prefs.resolution)
            val (width, height) = DesktopScale.outputSize(display.widthPx, display.heightPx, factor)
            val scale = DesktopScale.outputScale(DesktopScale.resolve(prefs.scale, display.densityDpi), factor)
            return DisplayGeometry(width, height, scale)
        }

        // Called with outputsLock held. Stop at the first unacknowledged geometry, so
        // no following output is laid out based on a guessed preceding mode.
        private suspend fun reflow(
            session: DesktopSessionState.Connected,
            controller: SessionOutputController,
            entries: List<DesktopOutput>,
        ) {
            val context = appContext ?: return
            for (entry in entries) {
                if (!isCurrentSession(session) || session.hostBridge.hostedOutputAuthorityLost()) break
                val x = placementX(session, entry.outputName) ?: break
                val (w, h, scale) = displayGeometry(context, entry.display)
                if (!controller.place(entry.outputName, w, h, scale, x)) {
                    android.util.Log.w(TAG, "Could not reflow ${entry.outputName}")
                    break
                }
            }
        }

        private suspend fun extendNow(bridge: HostBridge, display: DisplayOutput): Boolean = outputsLock.withLock {
            val session = _stateHolder.value as? DesktopSessionState.Connected ?: return@withLock false
            if (session.hostBridge !== bridge || !session.extendable || session.outputAuthorityLost || bridge.hostedOutputAuthorityLost()) return@withLock false
            if (display.androidDisplayId == session.primaryOutput.androidDisplayId) return@withLock false
            val controller = sessionOutputs ?: return@withLock false
            val context = appContext ?: return@withLock false
            val existing = DesktopOutputs.outputFor(session.outputs, display.androidDisplayId)?.outputName
            val x = placementX(session, existing) ?: return@withLock false
            val (width, height, scale) = displayGeometry(context, display)
            val name = if (existing == null) {
                // Hosted create includes placement and is only recorded after the admitted result.
                controller.create(width, height, scale, x) ?: return@withLock false
            } else {
                if (!controller.place(existing, width, height, scale, x)) return@withLock false
                existing
            }
            if (!isCurrentSession(session) || session.outputs.any { it.outputName == name && it.display.androidDisplayId != display.androidDisplayId }) {
                return@withLock false
            }
            recordOutputs(session.hostBridge) { DesktopOutputs.extended(it, display, name) }
            val updated = _stateHolder.value as? DesktopSessionState.Connected ?: return@withLock false
            if (updated.hostBridge !== session.hostBridge) return@withLock false
            if (session.hosted && existing != null) {
                reflow(updated, controller, updated.outputs.dropWhile { it.outputName != name }.drop(1))
            }
            true
        }

        private suspend fun retractNow(bridge: HostBridge, displayId: Int) = outputsLock.withLock {
            val session = _stateHolder.value as? DesktopSessionState.Connected ?: return@withLock
            if (session.hostBridge !== bridge || session.outputAuthorityLost || bridge.hostedOutputAuthorityLost()) return@withLock
            val output = DesktopOutputs.outputFor(session.outputs, displayId) ?: return@withLock
            val controller = sessionOutputs ?: return@withLock
            if (!controller.unplug(output.outputName)) return@withLock
            val following = session.outputs.dropWhile { it.outputName != output.outputName }.drop(1)
            recordOutputs(session.hostBridge) { DesktopOutputs.retracted(it, displayId) }
            val updated = _stateHolder.value as? DesktopSessionState.Connected ?: return@withLock
            if (session.hosted && updated.hostBridge === session.hostBridge) reflow(updated, controller, following)
        }

        /** Changes the outputs of the session on [hostBridge], if it is still the one up. */
        private fun recordOutputs(hostBridge: HostBridge, change: (List<DesktopOutput>) -> List<DesktopOutput>) {
            _stateHolder.update { state ->
                if (state is DesktopSessionState.Connected && state.hostBridge === hostBridge) state.copy(outputs = change(state.outputs)) else state
            }
        }

        private val _launchFailure = MutableStateFlow<String?>(null)

        /** Why the last program started with [runInPrimary] did not run (or exited badly), until dismissed. */
        val launchFailure: StateFlow<String?> = _launchFailure.asStateFlow()

        fun dismissLaunchFailure() {
            _launchFailure.value = null
        }

        /** A launch that failed somewhere other than [runInPrimary] (the Start menu's library games), for the same banner. */
        fun reportLaunchFailure(message: String) {
            _launchFailure.value = message
        }

        /**
         * Runs a program in the desktop session's containers (the primary
         * handed to [block], or a sibling through the same runtime, which
         * is how "Open with droidtop" installs a package) for as long as
         * the desktop session lives. A program's `exec` lasts as long as its
         * window, and ending that wait ends the program (under proot the
         * session is killed), so the wait belongs to the session, not to a
         * screen: waiting in the desktop shell's own composition would have
         * killed every open window on a rotation. [block] returns a failure
         * message or null; a message lands in [launchFailure]. Returns false
         * when there is no connected session to run in.
         */
        fun runInPrimary(block: suspend (ContainerRuntime, Container) -> String?): Boolean {
            val session = _stateHolder.value as? DesktopSessionState.Connected ?: return false
            val scope = sessionScope ?: return false
            _launchFailure.value = null
            scope.launch {
                val failure = try {
                    block(session.runtime, session.container)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    android.util.Log.w(TAG, "Running a program in the primary container failed", t)
                    t.message ?: t.toString()
                }
                if (failure != null) _launchFailure.value = failure
            }
            return true
        }
    }
}
