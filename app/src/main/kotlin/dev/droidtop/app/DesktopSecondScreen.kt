package dev.droidtop.app

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.droidtop.hostbridge.DesktopOutputs
import dev.droidtop.runtime.DisplayOutput
import dev.droidtop.shell.desktop.DesktopSecondOutput
import java.lang.ref.WeakReference

/**
 * The Linux desktop on a second Android display (mytop-project/tracker#908, step D3): [show] gives the display an output
 * of the desktop's ([DesktopSessionService.extendTo], step D2) and opens [DesktopSecondScreenActivity] there, which
 * draws that output with a bar of its own and takes touch for it; [hide] closes it and removes the output
 * ([DesktopSessionService.retract]).
 *
 * [DesktopScreens] calls them (step D5): the person is asked once per display whether the desktop extends to it, and
 * the answer, changeable in Settings > Displays, decides. Main thread.
 */
object DesktopSecondScreen {
    private const val TAG = "droidtop.DesktopSecond"

    /** The host open on each display, by display id. Main thread. */
    private class Host(val bridge: dev.droidtop.hostbridge.HostBridge, activity: Activity) {
        val reference = WeakReference(activity)
    }
    private val hosts = mutableMapOf<Int, Host>()
    private val pending = DisplayRequestAdmission<dev.droidtop.hostbridge.HostBridge>()

    /**
     * Extends the running desktop to [display] and opens it there. False when no desktop is running, [display] is
     * the one the desktop's primary output is on, or Android refused to open a window there. Calling it again for a
     * display already showing the desktop only sizes and places its output again.
     */
    fun show(context: Context, display: DisplayOutput): Boolean {
        val session = DesktopSessionService.state.value as? DesktopSessionState.Connected ?: return false
        if (display.androidDisplayId == session.primaryOutput.androidDisplayId) return false
        val id = display.androidDisplayId
        if (shownOn(id)) return DesktopSessionService.extendTo(display)
        val bridge = session.hostBridge
        if (pending[id]?.bridge === bridge) return true
        val request = pending.begin(id, bridge)
        val scheduled = DesktopSessionService.extendTo(display) { success ->
            val current = DesktopSessionService.state.value as? DesktopSessionState.Connected
            // Hide already queued its ordered retract; a late callback must
            // never retract a newer request's output.
            if (pending[id] !== request) return@extendTo
            if (current?.hostBridge !== bridge) {
                pending.invalidate(id)
                return@extendTo
            }
            if (!success) {
                pending.invalidate(id)
                dev.droidtop.library.settings.Notices.flash(
                    context.getString(R.string.desktop_secondary_output_failed),
                    tone = dev.droidtop.library.settings.NoticeTone.Caution,
                    context = context,
                )
                return@extendTo
            }
            val opened = runCatching {
                context.startActivity(
                    Intent(context, DesktopSecondScreenActivity::class.java)
                        .putExtra(DesktopSecondScreenActivity.EXTRA_DISPLAY_ID, id)
                        .putExtra(DesktopSecondScreenActivity.EXTRA_REQUEST_TOKEN, request.token)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
                    ActivityOptions.makeBasic().setLaunchDisplayId(id).toBundle(),
                )
                true
            }.onFailure { Log.w(TAG, "Opening the desktop on display $id was refused", it) }.getOrDefault(false)
            if (opened) {
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    if (pending[id] !== request) return@postDelayed
                    pending.invalidate(id)
                    val still = DesktopSessionService.state.value as? DesktopSessionState.Connected
                    if (still?.hostBridge === bridge) {
                        DesktopSessionService.retract(id)
                        dev.droidtop.library.settings.Notices.flash(
                            context.getString(R.string.desktop_secondary_output_failed),
                            tone = dev.droidtop.library.settings.NoticeTone.Caution,
                            context = context,
                        )
                    }
                }, 10_000L)
            } else {
                pending.invalidate(id)
                DesktopSessionService.retract(id)
                dev.droidtop.library.settings.Notices.flash(
                    context.getString(R.string.desktop_secondary_output_failed),
                    tone = dev.droidtop.library.settings.NoticeTone.Caution,
                    context = context,
                )
            }
        }
        if (!scheduled && pending[id] === request) pending.invalidate(id)
        return scheduled
    }

    /** Closes the desktop on the display [displayId] and removes its output; nothing when it is not shown there. */
    fun hide(displayId: Int) {
        pending.invalidate(displayId)
        hosts.remove(displayId)?.reference?.get()?.finish()
        DesktopSessionService.retract(displayId)
    }

    /** Whether the desktop is open on the display [displayId]. */
    fun shownOn(displayId: Int): Boolean {
        val session = DesktopSessionService.state.value as? DesktopSessionState.Connected ?: return false
        val host = hosts[displayId] ?: return false
        return host.bridge === session.hostBridge &&
            host.reference.get()?.let { !it.isFinishing && !it.isDestroyed } == true
    }

    internal fun attached(displayId: Int, token: String?, host: Activity): dev.droidtop.hostbridge.HostBridge? {
        val session = DesktopSessionService.state.value as? DesktopSessionState.Connected ?: return null
        if (DesktopOutputs.outputFor(session.outputs, displayId) == null) return null
        val admitted = pending.consume(displayId, token, session.hostBridge) ?: return null
        hosts.put(displayId, Host(admitted.bridge, host))?.reference?.get()?.finish()
        return admitted.bridge
    }

    internal fun openFailed(displayId: Int, token: String?) {
        val session = DesktopSessionService.state.value as? DesktopSessionState.Connected ?: return
        pending.consume(displayId, token, session.hostBridge) ?: return
        DesktopSessionService.retract(displayId)
    }

    internal fun detached(displayId: Int, host: Activity) {
        if (hosts[displayId]?.reference?.get() === host) hosts.remove(displayId)
    }

    /**
     * The host's surface on [displayId] is [width] x [height] pixels at [densityDpi]: its output is extended again at
     * that size (the bar takes the rest of the screen), sized as [DesktopSessionService.extendTo] sizes it from the
     * Desktop scale and resolution settings. Kept with the output, so a later re-place keeps this size too.
     */
    internal fun surfaceSized(displayId: Int, host: Activity, width: Int, height: Int, densityDpi: Int) {
        val session = DesktopSessionService.state.value as? DesktopSessionState.Connected ?: return
        if (hosts[displayId]?.reference?.get() !== host || hosts[displayId]?.bridge !== session.hostBridge) return
        val output = DesktopOutputs.outputFor(session.outputs, displayId) ?: return
        val display = output.display
        if (display.widthPx == width && display.heightPx == height && display.densityDpi == densityDpi) return
        DesktopSessionService.extendTo(display.copy(widthPx = width, heightPx = height, densityDpi = densityDpi))
    }
}

/**
 * The window [DesktopSecondScreen.show] opens on a second display: the desktop's output for that display
 * ([DesktopSecondOutput]). Touch-only, as the companion's window is (SecondScreenWindowFlags): a tap here never takes
 * the system's focused display from the primary, so the pad and the keys stay with the primary surface, which feeds
 * the same seat. It finishes when the session ends, when its output is removed, and, as the companion does, when its
 * display goes (CompanionSurfaceLifetime).
 */
class DesktopSecondScreenActivity : ComponentActivity() {
    private var displayId = android.view.Display.INVALID_DISPLAY

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        displayId = intent.getIntExtra(EXTRA_DISPLAY_ID, android.view.Display.INVALID_DISPLAY)
        val token = intent.getStringExtra(EXTRA_REQUEST_TOKEN)
        val here = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            display?.displayId
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay?.displayId
        }
        // Android put it somewhere else (the display went while it opened): it has nothing to show there.
        if (here != displayId) {
            Log.w("droidtop.DesktopSecond", "Opened on display $here, not $displayId: closing")
            DesktopSecondScreen.openFailed(displayId, token)
            finish()
            return
        }
        val bridge = DesktopSecondScreen.attached(displayId, token, this)
        if (bridge == null) {
            DesktopSecondScreen.openFailed(displayId, token)
            finish()
            return
        }
        window.addFlags(dev.droidtop.display.SecondScreenWindowFlags.touchOnly())
        dev.droidtop.display.CompanionSurfaceLifetime.bind(this, secondaryOnly = true)
        // Back has nothing to go back to here; closing the desktop's second screen is [DesktopSecondScreen.hide].
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = Unit
        })
        val shownDisplay = displayId
        setContent {
            val state by DesktopSessionService.state.collectAsState()
            val session = (state as? DesktopSessionState.Connected)?.takeIf { it.hostBridge === bridge }
            val outputName = session?.let { DesktopOutputs.surfaceOutput(it.outputs, shownDisplay) }
            // The window is opened only after output admission; if it goes away, close the window.
            LaunchedEffect(session == null || outputName == null) {
                if (session == null || outputName == null) finish()
            }
            if (session != null) {
                DesktopSecondOutput(
                    hostBridge = session.hostBridge,
                    outputName = outputName,
                    outputs = session.outputs,
                    windows = session.windows,
                    onSurfaceSize = { width, height, dpi -> DesktopSecondScreen.surfaceSized(shownDisplay, this@DesktopSecondScreenActivity, width, height, dpi) },
                )
            }
        }
    }

    // Touch-only, except while Android has made it the top activity: then the pad goes back to the shell
    // (TouchOnlySurfaceFocus), as from the companion.
    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        dev.droidtop.display.TouchOnlySurfaceFocus.onTopResumedChanged(this, isTopResumedActivity, displayId)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        dev.droidtop.display.TouchOnlySurfaceFocus.consumesKey(event) || super.dispatchKeyEvent(event)

    override fun onDestroy() {
        DesktopSecondScreen.detached(displayId, this)
        super.onDestroy()
    }

    companion object {
        /** The display this window is for: it closes when Android opens it anywhere else. */
        const val EXTRA_DISPLAY_ID = "dev.droidtop.app.extra.DESKTOP_DISPLAY_ID"
        const val EXTRA_REQUEST_TOKEN = "dev.droidtop.app.extra.DESKTOP_REQUEST_TOKEN"
    }
}
