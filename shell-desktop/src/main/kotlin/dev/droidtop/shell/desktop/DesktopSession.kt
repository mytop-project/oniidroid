package dev.droidtop.shell.desktop

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.SurfaceHolder
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.droidtop.hostbridge.DesktopWindows
import dev.droidtop.hostbridge.HiddenWindow
import dev.droidtop.hostbridge.HostBridge
import dev.droidtop.hostbridge.SwayWindow
import dev.droidtop.hostbridge.Toplevel
import dev.droidtop.input.DesktopInputRouter
import dev.droidtop.input.InputSeats
import dev.droidtop.input.PointerTransform
import dev.droidtop.library.Library
import dev.droidtop.library.LaunchResult
import dev.droidtop.library.LibraryKinds
import dev.droidtop.runtime.ContainerApp
import dev.droidtop.runtime.DesktopLaunchRequests
import dev.droidtop.runtime.DesktopScale
import dev.droidtop.runtime.DisplayOutput
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.droidtop.library.integrations.PluginHub
import dev.droidtop.library.integrations.PluginPanels
import dev.droidtop.pluginhost.PluginModes
import dev.droidtop.library.settings.DesktopPrefs
import dev.droidtop.library.settings.CatalogScreenLink
import dev.droidtop.library.settings.Place
import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.scraper.isPcOrEngineGame
import dev.droidtop.library.TaskbarPin
import dev.droidtop.library.TaskbarPins
import dev.droidtop.library.tasks.TaskActions
import dev.droidtop.runtime.systemstatus.NotificationsStore
import dev.droidtop.runtime.tasks.CloseOutcome
import dev.droidtop.runtime.tasks.RunningApp
import dev.droidtop.runtime.tasks.TaskManager
import dev.droidtop.runtime.tasks.TaskPolicy
import dev.droidtop.runtime.tasks.text
import dev.droidtop.shell.gamepad.AppIcon
import dev.droidtop.shell.gamepad.currentShellWindow
import dev.droidtop.shell.gamepad.ActionNote
import dev.droidtop.shell.gamepad.ActionRow
import dev.droidtop.shell.gamepad.ActionSheet
import dev.droidtop.shell.gamepad.MenuTokens
import dev.droidtop.shell.gamepad.StatusCluster
import dev.droidtop.shell.gamepad.hosted.HostedArt
import dev.droidtop.library.StartMenuSections
import dev.droidtop.shell.gamepad.hosted.HostedListSheet
import dev.droidtop.shell.gamepad.hosted.HostedRow
import dev.droidtop.shell.gamepad.hosted.PadLegend
import dev.droidtop.shell.gamepad.input.GamepadAction

// Desktop mode's live session (mytop-project/tracker#764, split out of DesktopShell.kt): the surface the
// compositor's output is drawn on and its input seat, the windows and Android tasks the bar lists, and the
// on-screen keyboard that follows the container's text fields.

/** Mirrors dev.droidtop.app.DesktopSessionState without :shell-desktop depending on :app. */
sealed interface DesktopSessionMessage {
    data object Idle : DesktopSessionMessage
    /**
     * [detail]: the latest line the booting container reported (a first boot installs the desktop), if any.
     * [firstStart]: this start downloads and sets up the Linux system, so the page says it takes minutes.
     * [downloading]: the Linux system is being downloaded, before its first boot.
     */
    data class Connecting(
        val detail: String? = null,
        val firstStart: Boolean = false,
        val downloading: Boolean = false,
    ) : DesktopSessionMessage
    /**
     * [stopped]: the desktop was running and stopped on its own, rather than failing to start. [lastLine]: the boot's
     * last line of output, if it printed any; [details]: the whole failure as text, for Copy details.
     */
    data class Failed(
        val reason: String,
        val stopped: Boolean = false,
        val lastLine: String? = null,
        val details: String? = null,
    ) : DesktopSessionMessage
    /** No desktop image has been chosen, so there is no session to start until Desktop setup runs. */
    data object NeedsSetup : DesktopSessionMessage
    /** Desktop setup's check found that Desktop can't run on this device; [reason] is what it said. */
    data class CantRun(val reason: String) : DesktopSessionMessage
}

/**
 * One live session's input (mytop-project/tracker#764): the seat, the router that drives it, and the router's pad chords
 * (docs/SPEC.md 6b "Pad chords", mytop-project/tracker#383), the bundled layout read off the main thread here rather than
 * by the surface's composition. Until the layout is in, the pad behaves as it always has.
 *
 * The seat comes from [InputSeats] rather than being made here: the second-screen trackpad and keyboard (docs/SPEC.md
 * 6c) reach the same container, and two seats over one bridge would break the single normalized seat :input-seat
 * exists to be.
 */
internal class DesktopInputSession(hostBridge: HostBridge, appContext: Context) {
    val router = DesktopInputRouter().also { it.seat = InputSeats.of(hostBridge) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch {
            router.chords = withContext(Dispatchers.IO) {
                runCatching {
                    appContext.resources.openRawResource(dev.droidtop.input.R.raw.desktop_pad_chords).bufferedReader().use {
                        dev.droidtop.mapping.ControllerLayout.parse(it.readText())
                    }
                }.onFailure { android.util.Log.w("DesktopSession", "The pad chord layout did not load", it) }.getOrNull()
            }
        }
    }

    /**
     * Ends the session's input. The router is inert with no seat, so clearing it releases whatever the container
     * still thinks is held.
     */
    fun close() {
        scope.cancel()
        router.seat = null
    }
}

@Composable
internal fun BoxScope.DesktopViewport(
    hostBridge: HostBridge?,
    primaryOutput: DisplayOutput?,
    sessionMessage: DesktopSessionMessage,
    onStartSession: () -> Unit,
    onOpenSetup: () -> Unit,
    prefs: DesktopPrefs.Values,
    outputNames: List<String> = emptyList(),
    onPrimarySized: suspend (width: Int, height: Int, scale: Double) -> Boolean = { _, _, _ -> false },
    /** The session's window actions, for the title-bar buttons over the surface (mytop-project/tracker#910); null with none. */
    windows: DesktopWindows? = null,
) {
    if (hostBridge != null && primaryOutput != null) {
        var presentFailed by remember { mutableStateOf(false) }

        // One input session per live HostBridge: a session that goes away and comes back does not leave the old
        // connection's held buttons behind ([DesktopInputSession]).
        val context = LocalContext.current
        val input = remember(hostBridge) { DesktopInputSession(hostBridge, context.applicationContext) }
        DisposableEffect(input) {
            onDispose { input.close() }
        }
        val router = input.router
        // The primary's touch takes the unnamed call while it is the only output, and its own output's name once
        // the desktop has another (PointerTarget.choose, mytop-project/tracker#908 step D3): the unnamed call would spread
        // it over both.
        // A hosted layout always names the primary, even before its first secondary
        // has finished admission. Capability is selected once for this connection,
        // so losing layout authority never turns into whole-layout touch.
        val hostedNamedOutput = remember(hostBridge) { hostBridge.hasHostedOutputProtocol() }
        androidx.compose.runtime.SideEffect {
            router.pointerTarget = if (hostedNamedOutput) {
                outputNames.firstOrNull()?.takeIf { it.isNotEmpty() }?.let { dev.droidtop.input.PointerTarget.Output(it) }
                    ?: dev.droidtop.input.PointerTarget.Nowhere
            } else {
                dev.droidtop.input.PointerTarget.choose(
                    primary = true,
                    surfaceOutput = outputNames.firstOrNull(),
                    outputCount = outputNames.size,
                )
            }
        }
        val primarySized by rememberUpdatedState(onPrimarySized)
        // The keys Android keeps (Super, Alt+Tab, Ctrl+Space) come to this session through droidtop's accessibility
        // service while it is in front, and to nothing at any other time (mytop-project/tracker#697, docs/SPEC.md 6b).
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        DisposableEffect(router, lifecycle) {
            val give: (android.view.KeyEvent) -> Boolean = { event -> router.onKeyEvent(event) }
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                when (event) {
                    androidx.lifecycle.Lifecycle.Event.ON_RESUME -> dev.droidtop.runtime.keyboard.DesktopSystemKeys.sink = give
                    androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> dev.droidtop.runtime.keyboard.DesktopSystemKeys.sink = null
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                if (dev.droidtop.runtime.keyboard.DesktopSystemKeys.sink === give) dev.droidtop.runtime.keyboard.DesktopSystemKeys.sink = null
            }
        }

        // The output is sized from the surface and the scale and resolution settings; the latest settings are read
        // here, so a change made while the desktop shows applies at once, not at the next surface change.
        val currentPrefs by rememberUpdatedState(prefs)
        var surfaceSize by remember(hostBridge) { mutableStateOf<Pair<Int, Int>?>(null) }
        // The density of the screen the desktop's surface is on (mytop-project/tracker#386): the one source the scale is
        // worked out from, here and in Settings, rather than whichever screen the activity or Settings is on.
        var surfaceDpi by remember(hostBridge) { mutableStateOf<Int?>(null) }
        val scope = rememberCoroutineScope()
        data class Resize(val viewWidth: Int, val viewHeight: Int, val width: Int, val height: Int, val scale: Double)
        val resizeQueue = remember(hostBridge) { Channel<Resize>(Channel.CONFLATED) }
        // Serialize requests instead of cancelling a request already accepted by the compositor.
        LaunchedEffect(hostBridge, resizeQueue) {
            for (resize in resizeQueue) {
                if (surfaceSize != (resize.viewWidth to resize.viewHeight)) continue
                val sized = primarySized(resize.width, resize.height, resize.scale)
                if (surfaceSize != (resize.viewWidth to resize.viewHeight)) continue
                val actual = hostBridge.outputPlacements().firstOrNull { it.enabled && it.name == outputNames.firstOrNull() }
                router.transform = PointerTransform(
                    viewWidth = resize.viewWidth,
                    viewHeight = resize.viewHeight,
                    outputWidth = actual?.modeWidth?.takeIf { it > 0 } ?: if (sized) resize.width else primaryOutput.widthPx,
                    outputHeight = actual?.modeHeight?.takeIf { it > 0 } ?: if (sized) resize.height else primaryOutput.heightPx,
                )
            }
        }
        fun applySize(width: Int, height: Int) {
            val dpi = surfaceDpi ?: context.resources.displayMetrics.densityDpi
            val scale = DesktopScale.resolve(currentPrefs.scale, dpi)
            // Below full resolution the output is asked for fewer pixels than the view
            // has and SurfaceFlinger scales the buffer up (mytop-project/tracker#426); the
            // scale shrinks with it so the layout keeps its size.
            val factor = DesktopScale.resolutionFactor(currentPrefs.resolution)
            val (outW, outH) = DesktopScale.outputSize(width, height, factor)
            val outputScale = DesktopScale.outputScale(scale, factor)
            // Keep input valid on the old captured geometry while the requested size is pending.
            val actual = hostBridge.outputPlacements().firstOrNull { it.enabled && it.name == outputNames.firstOrNull() }
            router.transform = PointerTransform(
                viewWidth = width,
                viewHeight = height,
                outputWidth = actual?.modeWidth?.takeIf { it > 0 } ?: primaryOutput.widthPx,
                outputHeight = actual?.modeHeight?.takeIf { it > 0 } ?: primaryOutput.heightPx,
            )
            resizeQueue.trySend(Resize(width, height, outW, outH, outputScale))
        }
        LaunchedEffect(prefs.scale, prefs.resolution) {
            surfaceSize?.let { (width, height) -> applySize(width, height) }
        }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                dev.droidtop.input.DesktopSurfaceView(ctx, router).apply {
                    router.attachTo(this)
                    DesktopKeyboardTarget.surface = java.lang.ref.WeakReference(this)
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            // Paced to the display this view is on (mytop-project/tracker#950).
                            presentFailed = !hostBridge.presentOutput(primaryOutput, holder.surface, this@apply.display?.refreshRate ?: 0f)
                        }

                        // The only place the view's real size is known:
                        // width/height here are the surface's, which is not
                        // the panel size (the bar's height is laid out beside it, #682). The
                        // compositor is asked to make its output exactly
                        // this size, so a frame lands 1:1 on the view rather
                        // than being stretched, and the input transform is
                        // rebuilt with it. Both on every change, so a
                        // rotation or a lapdock resize cannot leave a stale
                        // size behind. Until the compositor has applied the
                        // new size the frame is scaled to fit, which the
                        // STRETCH transform already accounts for (it only
                        // hands the compositor ratios).
                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int,
                        ) {
                            surfaceSize = width to height
                            surfaceDpi = screenDpi(this@apply)?.also { dpi ->
                                scope.launch(Dispatchers.IO) { DesktopPrefs.setScreenDpi(context.applicationContext, dpi) }
                            }
                            applySize(width, height)
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            surfaceSize = null
                            router.transform = null
                            router.releaseHeldInput()
                            hostBridge.stopPresenting()
                        }
                    })
                }
            },
        )
        // Close, minimise and maximise on sway's title bars, and the resize band (docs/SPEC.md 2b "Window controls").
        WindowControlsOverlay(windows, router, outputNames.firstOrNull(), primary = true)

        if (presentFailed) {
            Column(modifier = Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.desktop_output_failed), color = MaterialTheme.colorScheme.onSurface)
                Text(
                    stringResource(R.string.desktop_output_failed_hint),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    } else {
        Column(
            modifier = Modifier.align(Alignment.Center).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (sessionMessage) {
                is DesktopSessionMessage.Connecting -> {
                    Text(stringResource(R.string.desktop_starting), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleLarge)
                    // What is going on and how long it takes, nothing about root or the machinery (mytop-project/tracker#693):
                    // droidtop never asks for root itself, and the line under it is the boot's own progress. The
                    // minutes-long download is said only on the start that makes the Linux system: a restart or a
                    // later start reuses it and is back in seconds (rig 2026-11-04, mytop-project/tracker#687).
                    if (sessionMessage.firstStart) {
                        Text(
                            stringResource(R.string.desktop_starting_detail),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    // The phase in plain words (UI review 2026-12-11, item 19): the download, then the first boot's
                    // install. A later start has no phase to name.
                    val phase = when {
                        sessionMessage.downloading -> R.string.desktop_phase_downloading
                        sessionMessage.firstStart -> R.string.desktop_phase_installing
                        else -> null
                    }
                    phase?.let {
                        Text(
                            stringResource(it),
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 16.dp),
                        )
                    }
                    // The boot's own latest line (raw apk or apt output), small and cut to two lines under the phase.
                    sessionMessage.detail?.let { detail ->
                        Text(
                            detail,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = if (phase != null) 4.dp else 16.dp),
                        )
                    }
                }
                is DesktopSessionMessage.Failed -> {
                    Text(stringResource(if (sessionMessage.stopped) R.string.desktop_stopped else R.string.desktop_start_failed), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleLarge)
                    Text(
                        sessionMessage.reason,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    // The boot's last line, small: what a failed install or compositor said last (UI review
                    // 2026-12-11, item 2). The rest is behind Copy details.
                    sessionMessage.lastLine?.let { line ->
                        Text(
                            stringResource(R.string.desktop_last_output, line),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    // The failure may be the setup itself (an image the catalog no longer has), so the
                    // way to fix it sits beside the retry rather than in the sentence (mytop-project/tracker#370).
                    val context = LocalContext.current
                    Row(modifier = Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = onStartSession) { Text(stringResource(R.string.desktop_try_again)) }
                        androidx.compose.material3.OutlinedButton(onClick = onOpenSetup) { Text(stringResource(R.string.desktop_setup)) }
                        sessionMessage.details?.let { details ->
                            androidx.compose.material3.TextButton(onClick = { copyFailureDetails(context, details) }) {
                                Text(stringResource(R.string.desktop_copy_details))
                            }
                        }
                    }
                }
                is DesktopSessionMessage.NeedsSetup -> {
                    // Nothing to start yet: the one next step is choosing the Linux system the
                    // desktop runs, so the page offers exactly that (mytop-project/tracker#370).
                    Text(stringResource(R.string.desktop_set_up), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Choose the Linux system it runs.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Button(onClick = onOpenSetup, modifier = Modifier.padding(top = 16.dp)) { Text(stringResource(R.string.desktop_setup)) }
                }
                is DesktopSessionMessage.CantRun -> {
                    // Not "Set up the desktop" again: setup ran its check, said no and offered "Continue without
                    // Desktop", and its button would only loop back there. The reason is the answer; Check again
                    // runs the check once more, for a device that has since been rooted (UI review 2026-12-11, item 3).
                    Text(stringResource(R.string.desktop_cant_run), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleLarge)
                    Text(
                        sessionMessage.reason,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    androidx.compose.material3.OutlinedButton(onClick = onOpenSetup, modifier = Modifier.padding(top = 16.dp)) {
                        Text(stringResource(R.string.desktop_check_again))
                    }
                }
                is DesktopSessionMessage.Idle -> {
                    // The one thing to do here is start it, so the screen
                    // offers exactly that (rig, dq-desk2-02: the taskbar's
                    // "Start" is the Start menu, not the session).
                    Text(stringResource(R.string.desktop_not_running), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleLarge)
                    Text(
                        "It was stopped. Start it to see your desktop here.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Button(onClick = onStartSession, modifier = Modifier.padding(top = 16.dp)) { Text(stringResource(R.string.desktop_start)) }
                }
            }
        }
    }
}

/** Puts a failed start's [details] on the clipboard, for a bug report, and says so. */
private fun copyFailureDetails(context: Context, details: String) {
    context.getSystemService(android.content.ClipboardManager::class.java)
        ?.setPrimaryClip(android.content.ClipData.newPlainText(context.getString(R.string.desktop_failure_clip_label), details))
    dev.droidtop.library.settings.Notices.flash(context.getString(R.string.desktop_details_copied), context = context)
}

/**
 * The on-screen keyboard comes up when a text field in the container takes the focus, and goes when it loses it
 * (mytop-project/tracker#685); the bar's Keyboard button still shows and hides it by hand.
 */
@Composable
internal fun FollowTextFields(hostBridge: HostBridge?) {
    DisposableEffect(hostBridge) {
        val mainHandler = Handler(Looper.getMainLooper())
        hostBridge?.textFieldListener = { focused ->
            // Fires from a native worker thread (see HostBridge.kt).
            mainHandler.post { DesktopKeyboardTarget.surface?.get()?.followTextField(focused) }
        }
        onDispose { hostBridge?.textFieldListener = null }
    }
}

/**
 * The container's windows as the bridge reports them, re-read at each of the bridge's change ticks (the taskbar and
 * the windows sheet share this list). Empty with no bridge.
 */
@Composable
internal fun rememberToplevels(hostBridge: HostBridge?): List<Toplevel> {
    var toplevels by remember(hostBridge) { mutableStateOf(hostBridge?.toplevels() ?: emptyList()) }
    LaunchedEffect(hostBridge) {
        hostBridge?.toplevelChanges?.collect { toplevels = hostBridge.toplevels() }
    }
    return toplevels
}

/**
 * The Android apps and games droidtop started and that are still running ([TaskManager.snapshot], the one
 * task list the Quick Menu, the companion and Standard's home read too), kept current while Desktop is
 * showing and only then. A game launched from the Start menu is a fullscreen Activity over the desktop,
 * which the compositor's window list cannot show, so without this the bar listed neither it nor any
 * Android app (mytop-project/tracker#352). Without Shizuku the list holds just the apps droidtop opened itself.
 */
@Composable
internal fun rememberAndroidApps(): List<RunningApp> {
    val context = LocalContext.current
    LaunchedEffect(Unit) { TaskManager.watch(context) }
    val snapshot by TaskManager.snapshot.collectAsState()
    return remember(snapshot) { snapshot?.apps.orEmpty() }
}

internal fun openAndroidApp(context: Context, app: RunningApp) {
    TaskActions.bringTo(context, app.packageName, app.displayId)?.let {
        dev.droidtop.library.settings.Notices.flash(it, context = context)
    }
}

/** Brings one of droidtop's own screens back to the front, and says so when Android no longer has it. */
internal fun openOwnScreen(context: Context, screen: dev.droidtop.runtime.tasks.OwnScreen) {
    if (!dev.droidtop.runtime.tasks.OwnScreens.bringToFront(context, screen)) {
        dev.droidtop.library.settings.Notices.flash("${screen.title} is no longer open", context = context)
    }
}

/** Closes through the task manager's strongest path and says so only when that did not end it. */
internal suspend fun closeAndroidApp(context: Context, app: RunningApp) {
    val outcome = TaskManager.close(context, app.packageName)
    if (outcome !is CloseOutcome.Closed) dev.droidtop.library.settings.Notices.flash(outcome.text, context = context)
}

/** The desktop's surface, for the bar's Keyboard button (mytop-project/tracker#685). Main thread. */
internal object DesktopKeyboardTarget {
    var surface: java.lang.ref.WeakReference<dev.droidtop.input.DesktopSurfaceView>? = null
}

/** Android's density for the screen [view] is on, or null before it is attached to one (mytop-project/tracker#386). */
@Suppress("DEPRECATION")
internal fun screenDpi(view: android.view.View): Int? {
    val display = view.display ?: return null
    val metrics = android.util.DisplayMetrics()
    display.getRealMetrics(metrics)
    return metrics.densityDpi.takeIf { it > 0 }
}
