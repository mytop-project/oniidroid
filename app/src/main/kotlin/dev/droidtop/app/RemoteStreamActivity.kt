package dev.droidtop.app

import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import dev.droidtop.library.LaunchDisplay
import dev.droidtop.library.OwnGameScreens
import dev.droidtop.library.computers.ComputerLaunch
import dev.windowcast.AudioPlayer
import dev.windowcast.ConnectRequest
import dev.windowcast.Event
import dev.windowcast.Gamepads
import dev.windowcast.Input
import dev.windowcast.InputAdapter
import dev.windowcast.Keys
import dev.windowcast.Letterbox
import dev.windowcast.SessionHolder
import dev.windowcast.SessionListener
import dev.windowcast.WantedWindow
import dev.windowcast.WatchSet
import dev.windowcast.WindowDecoder
import dev.windowcast.WindowInfo
import dev.windowcast.WindowRenderer
import dev.windowcast.WindowRenderers
import dev.windowcast.WindowcastClient
import dev.windowcast.WindowcastSession
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Shows one window of a computer's windowcast host, full screen (docs/SPEC.md 7a, "Remote streaming is
 * windowcast's library"). droidtop writes no streaming code: this is a client of windowcast's Android library,
 * making the same calls as the reference viewer: [SessionHolder] starts the session, [WantedWindow] waits for the
 * window a launch named, [WatchSet] says what showing it means, [WindowRenderers] draws it, and [InputAdapter] and
 * [Gamepads] turn touches, keys and pads into the host's input.
 *
 * It is asked for by [ComputerLaunch.stream] or [ComputerLaunch.watch] (a game the computer started
 * with `stream: windowcast`) and by opening a computer's application in the library. The request is the computer's
 * device id, its windowcast address and, optionally, part of a window's title. A computer this device has not
 * paired with Windowcast can enter the PIN the computer shows.
 *
 * Opened for a library entry, it is that entry's running game (mytop-project/tracker#428), registered as droidtop's own game
 * screen ([OwnGameScreens]) the way a Windows game's screen is: the companion's Game and Input tabs show while it runs,
 * Quit (Disconnect) ends it, and opening the entry again returns to it. Leaving it ends the running game.
 *
 * Not built: switching a window's carrier while watching (the library's automatic switching is turned off, so the
 * window stays on the carrier it started on), the host's pointer, popups and extra windows, the soft keyboard, and
 * starting a program that is not running.
 */
class RemoteStreamActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())

    /** Library calls block: they never run on the main thread. */
    private val worker = Executors.newSingleThreadExecutor()
    private val inputWorker = Executors.newSingleThreadExecutor()
    @Volatile private var streamEnded = false
    private val startTimeout = Runnable { end("The Windowcast stream did not start in time") }
    private val windowListTimeout = Runnable { end("The computer did not answer the window list request") }
    private val windowSearchRetry = Runnable {
        if (!streamEnded && wanted != null) {
            val session = sessions.session
            if (session != null && session.isOpen) refreshWindows(session)
            else end("Disconnected while looking for the remote window")
        }
    }
    private val sessions = SessionHolder<WindowcastSession>()
    private val watchSet = WatchSet()
    private val gamepads = Gamepads { send(it) }
    private val heldRemoteKeys = mutableSetOf<Int>()
    private var remoteTouchCancels = emptyList<Input>()
    private var resumedForInput = false

    private lateinit var stage: FrameLayout
    private lateinit var surface: SurfaceView
    private lateinit var status: TextView

    private var client: WindowcastClient? = null
    private var request: ConnectRequest? = null
    private var wanted: WantedWindow? = null
    private var watching: WindowInfo? = null
    private var renderer: WindowRenderer? = null
    private var activeStream: Event.StreamStarted? = null
    private var rendererToken: Any? = null
    private var rendererStopping = false
    private var surfaceReady = false
    private var audio: AudioPlayer? = null
    private var dialog: AlertDialog? = null

    /** The library entry this stream runs as; null when it was opened for none. */
    private var entryId: String? = null

    /** What the Quick Menu's and the companion's Quit reaches: Disconnect, which closes this screen. */
    private val ownScreen = object : OwnGameScreens.Screen {
        override val entryId: String? get() = this@RemoteStreamActivity.entryId
        override fun stop() {
            main.post { finish() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        entryId = intent?.getStringExtra(ComputerLaunch.EXTRA_ENTRY_ID)
        if (entryId != null) OwnGameScreens.register(ownScreen)
        val asked = ConnectRequest.of(
            intent?.getStringExtra(ComputerLaunch.EXTRA_HOST_ID),
            intent?.getStringExtra(ComputerLaunch.EXTRA_ADDRESS),
            intent?.getStringExtra(ComputerLaunch.EXTRA_WINDOW),
        )
        if (asked == null) {
            end("No computer to show a window of")
            return
        }
        request = asked

        surface = SurfaceView(this).apply {
            visibility = View.GONE
            setOnTouchListener { v, event -> touch(v, event) }
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    surfaceReady = true
                    startRenderer()
                }

                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    surfaceReady = false
                    detachRenderer()
                }
            })
        }
        status = TextView(this).apply {
            setTextColor(android.graphics.Color.WHITE)
            setPadding(24, 16, 24, 16)
            textSize = 16f
        }
        stage = FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            addView(surface, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
            addView(status, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
            // A new screen size (rotation, split screen) changes the room the picture is fitted in.
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitSurface() }
        }
        setContentView(stage)

        client = try {
            WindowcastClient(File(filesDir, "windowcast"))
        } catch (e: IOException) {
            Log.w(TAG, "no identity", e)
            end("Could not open this device's windowcast identity: ${e.message}")
            return
        }
        connect(null)
    }

    private class DifferentHost : IOException(
        "Another computer answered at the saved address. Check the paired computer’s address and try again.",
    )

    /** Connects to the computer, with the PIN it showed when this device is not paired with it yet. */
    private fun connect(pin: String?) {
        val c = client ?: return
        val asked = request ?: return
        say("Connecting to ${asked.address}…")
        worker.execute {
            if (streamEnded) return@execute
            try {
                sessions.start(listener(), opened = { s ->
                    // Switching a window's carrier while watching is not built here: it stays on the one it started on.
                    s.autoSwitch(false)
                    main.post {
                        if (!streamEnded && sessions.session === s) {
                            wanted = asked.window?.let { WantedWindow(it, SystemClock.elapsedRealtime()) }
                            armWindowListTimeout()
                        }
                    }
                }) {
                    val s = c.connect(asked.address, pin)
                    if (streamEnded) {
                        s.close()
                        throw IOException("The remote stream screen closed")
                    }
                    if (s.hostId != asked.hostId) {
                        s.close()
                        throw DifferentHost()
                    }
                    s
                }
            } catch (e: IOException) {
                Log.w(TAG, "connect failed", e)
                main.post {
                    if (e is DifferentHost) {
                        end(e.message.orEmpty())
                    } else {
                        connectFailed(e.message)
                    }
                }
            }
        }
    }

    private fun connectFailed(reason: String?) {
        if (streamEnded || isFinishing || isDestroyed) return
        main.removeCallbacks(windowListTimeout)
        val detail = reason?.takeIf { it.isNotBlank() }?.let { "\n\n$it" }.orEmpty()
        say("Could not connect")
        dialog = AlertDialog.Builder(this)
            .setTitle("Could not connect")
            .setMessage("Check that Windowcast is running on the paired computer and try again. If it shows a pairing PIN, you can enter it here.$detail")
            .setPositiveButton("Retry") { _, _ -> connect(null) }
            .setNeutralButton("Enter PIN") { _, _ -> requestPairingPin(reason) }
            .setNegativeButton("Cancel") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun requestPairingPin(reason: String?) {
        val field = EditText(this).apply {
            hint = "PIN"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val pairing = AlertDialog.Builder(this)
            .setTitle("Pair with this computer")
            .setMessage("Enter the PIN shown by Windowcast on the paired computer.")
            .setView(field)
            .setPositiveButton("Pair", null)
            .setNegativeButton("Back") { _, _ -> connectFailed(reason) }
            .setOnCancelListener { connectFailed(reason) }
            .show()
        dialog = pairing
        pairing.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val pin = field.text.toString().trim()
            if (pin.isEmpty()) {
                field.error = "Enter the PIN shown on the computer"
            } else {
                pairing.dismiss()
                connect(pin)
            }
        }
    }

    /** What this screen does with each event of the session, on the main thread. */
    private fun listener() = object : SessionListener {
        override fun onWindows(windows: List<WindowInfo>) {
            main.post { windowsListed(windows) }
        }

        override fun onStreamStarted(event: Event.StreamStarted) {
            main.post { if (event.window == watching?.id) render(event) }
        }

        override fun onStreamRefused(event: Event.StreamRefused) {
            main.post { if (event.window == watching?.id) end("The computer would not stream it: ${event.reason}") }
        }

        override fun onStreamStopped(event: Event.StreamStopped) {
            main.post { if (event.window == watching?.id) end("The stream ended") }
        }

        override fun onWindowResized(event: Event.WindowResized) {
            main.post {
                val window = watching ?: return@post
                if (streamEnded || event.window != window.id || event.width <= 0 || event.height <= 0) return@post
                watching = window.copy(width = event.width, height = event.height)
                fitSurface()
            }
        }

        override fun onClosed() {
            main.post { end("Disconnected") }
        }
    }

    private fun windowsListed(list: List<WindowInfo>) {
        if (streamEnded || isFinishing || isDestroyed || watching != null) return
        main.removeCallbacks(windowListTimeout)
        val want = wanted
        main.removeCallbacks(windowSearchRetry)
        if (want == null) {
            choose(list)
            return
        }
        when (val step = want.next(list, SystemClock.elapsedRealtime())) {
            is WantedWindow.Step.Found -> {
                wanted = null
                watch(step.window)
            }
            WantedWindow.Step.GiveUp -> {
                wanted = null
                say("No window titled “${want.title}” appeared.")
                choose(list)
            }
            is WantedWindow.Step.Wait -> {
                say("Waiting for a window titled “${want.title}”…")
                main.postDelayed(windowSearchRetry, step.retryInMs)
            }
        }
    }

    /** No window was asked for, or none appeared: the person picks the whole desktop or one of the computer's windows. */
    private fun choose(list: List<WindowInfo>) {
        val capturable = RemoteChoices.offered(list)
        val requestedTitle = request?.window
        dialog?.dismiss()
        when {
            capturable.isEmpty() -> {
                say("This computer has no window to show.")
                dialog = AlertDialog.Builder(this)
                    .setMessage("Open a window on the computer, then refresh the list.")
                    .setPositiveButton("Refresh") { _, _ ->
                        val session = sessions.session ?: return@setPositiveButton end("Disconnected")
                        say("Looking for windows…")
                        refreshWindows(session)
                    }
                    .setNegativeButton("Close") { _, _ -> finish() }
                    .setOnCancelListener { finish() }
                    .show()
            }
            capturable.size == 1 && requestedTitle == null -> watch(capturable.single())
            else -> dialog = AlertDialog.Builder(this)
                .setTitle(if (requestedTitle == null) "Show what?" else "Choose another window")
                .setItems(capturable.map { RemoteChoices.label(it, capturable) }.toTypedArray()) { _, which -> watch(capturable[which]) }
                .setNegativeButton("Cancel") { _, _ -> finish() }
                .setCancelable(false)
                .show()
        }
    }

    private fun armWindowListTimeout() {
        main.removeCallbacks(windowListTimeout)
        main.postDelayed(windowListTimeout, 15_000L)
    }

    private fun refreshWindows(session: WindowcastSession) {
        if (streamEnded) return
        armWindowListTimeout()
        worker.execute {
            if (streamEnded) return@execute
            try {
                if (sessions.session !== session) throw IOException("Disconnected")
                session.requestWindows()
            } catch (error: IOException) {
                main.post { end("Could not refresh remote windows: ${error.message}") }
            }
        }
    }

    private fun watch(window: WindowInfo) {
        if (streamEnded || isFinishing || isDestroyed) return
        val session = sessions.session ?: return end("Disconnected before the stream could start")
        if (watchSet.begin(window.id) != WatchSet.Plan.PRIMARY) return
        watching = window
        say("Starting ${window.title.ifEmpty { window.appId }}…")
        main.postDelayed(startTimeout, 15_000L)
        val codecs = WindowDecoder.decodableCodecs()
        worker.execute {
            if (streamEnded) return@execute
            try {
                if (sessions.session !== session) {
                    main.post { end("Disconnected before the stream could start") }
                } else {
                    session.startWindow(window.id, codecs)
                }
            } catch (e: IOException) {
                Log.w(TAG, "start failed", e)
                main.post { end("Could not start the window: ${e.message}") }
            }
        }
    }

    private fun render(event: Event.StreamStarted) {
        if (sessions.session == null || streamEnded || isFinishing || isDestroyed || activeStream != null) return
        activeStream = event
        surface.visibility = View.VISIBLE
        fitSurface()
        startRenderer()
    }

    private fun startRenderer() {
        val event = activeStream ?: return
        val session = sessions.session ?: return
        val window = watching?.takeIf { it.id == event.window } ?: return
        if (streamEnded || isFinishing || isDestroyed || renderer != null || rendererStopping ||
            !surfaceReady || surface.holder.surface?.isValid != true
        ) return
        val token = Any()
        rendererToken = token
        renderer = WindowRenderers.create(session, window, event.backend, event.codec, surface.holder) { progress ->
            if (progress.ended) main.post {
                if (rendererToken === token) end("The stream ended" + (progress.error?.let { ": $it" } ?: ""))
            }
        }.also { it.start() }
        if (audio == null) audio = AudioPlayer(session, event.window).also { it.start() }
        main.removeCallbacks(startTimeout)
        status.visibility = View.GONE
    }

    private fun detachRenderer() {
        val detached = renderer ?: return
        rendererToken = null
        renderer = null
        rendererStopping = true
        releaseRemoteInputs()
        worker.execute {
            runCatching { detached.stop() }.onFailure { Log.w(TAG, "Could not stop the detached stream renderer", it) }
            main.post {
                rendererStopping = false
                startRenderer()
            }
        }
    }

    /** The picture keeps the window's shape, centred, with bars around it. */
    private fun fitSurface() {
        if (!::surface.isInitialized) return
        val w = watching
        val fit = if (w == null) null else Letterbox.fit(w.width, w.height, stage.width, stage.height)
        val params = FrameLayout.LayoutParams(fit?.first ?: MATCH_PARENT, fit?.second ?: MATCH_PARENT, Gravity.CENTER)
        if (surface.layoutParams.let { it.width != params.width || it.height != params.height }) surface.layoutParams = params
    }

    private fun say(text: String) {
        status.text = text
        status.visibility = View.VISIBLE
    }

    /** Says why the screen is over, and leaves when the person has read it. */
    private fun end(message: String) {
        if (streamEnded || isFinishing || isDestroyed) return
        stopStreaming()
        main.removeCallbacks(startTimeout)
        main.removeCallbacks(windowListTimeout)
        main.removeCallbacks(windowSearchRetry)
        dialog?.dismiss()
        dialog = AlertDialog.Builder(this)
            .setMessage(message)
            .setPositiveButton("OK") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun send(input: Input) {
        val session = sessions.session ?: return
        try {
            inputWorker.execute {
                if (sessions.session === session) session.send(input)
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // A late input event can arrive after the activity shuts down the queue.
        }
    }

    private fun canSendRemoteInput(): Boolean =
        resumedForInput && hasWindowFocus() && !streamEnded && renderer != null

    private fun touch(view: View, event: MotionEvent): Boolean {
        if (!canSendRemoteInput()) return false
        val window = watching ?: return false
        val action = event.actionMasked
        if (action != MotionEvent.ACTION_DOWN && remoteTouchCancels.isEmpty()) return false
        for (input in InputAdapter.touches(window.id, view, event)) send(input)
        remoteTouchCancels = when (action) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> emptyList()
            else -> (0 until event.pointerCount).mapNotNull { index ->
                if (action == MotionEvent.ACTION_POINTER_UP && index == event.actionIndex) return@mapNotNull null
                Input.touch(
                    window.id, event.getPointerId(index),
                    event.getX(index) / view.width.coerceAtLeast(1),
                    event.getY(index) / view.height.coerceAtLeast(1),
                    Input.Touch.Cancel,
                )
            }
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!canSendRemoteInput() || event.keyCode == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
        if (gamepads.onKey(event)) return true
        val (input, handled) = InputAdapter.key(event)
        if (input != null) {
            Keys.evdev(event.keyCode)?.let { code ->
                if (event.action == KeyEvent.ACTION_DOWN) heldRemoteKeys.add(code)
                else if (!heldRemoteKeys.remove(code)) return handled
            }
            send(input)
        }
        return handled || super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (canSendRemoteInput() && gamepads.onMotion(event)) return true
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onResume() {
        super.onResume()
        resumedForInput = true
    }

    override fun onPause() {
        resumedForInput = false
        releaseRemoteInputs()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus) releaseRemoteInputs()
        super.onWindowFocusChanged(hasFocus)
    }

    private fun releaseRemoteInputs() {
        gamepads.releaseAll()
        heldRemoteKeys.forEach { send(Input.key(it, false)) }
        heldRemoteKeys.clear()
        remoteTouchCancels.forEach(::send)
        remoteTouchCancels = emptyList()
    }

    override fun onDestroy() {
        stopStreaming()
        OwnGameScreens.unregister(ownScreen)
        // Leaving the stream ends its running game; a rotation does not (configChanges keeps this screen).
        if (isFinishing && entryId != null && LaunchDisplay.runningGame?.gameId == entryId) LaunchDisplay.clearRunning()
        dialog?.dismiss()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun stopStreaming() {
        if (streamEnded) return
        streamEnded = true
        val shown = renderer
        val sound = audio
        val window = watching
        val c = client
        watching = null
        activeStream = null
        rendererToken = null
        renderer = null
        audio = null
        client = null
        // The host is told every pad is gone, then the input queue drains before the session closes.
        releaseRemoteInputs()
        inputWorker.shutdown()
        // Close on the connection worker so client shutdown cannot race a native connect.
        worker.execute {
            runCatching { shown?.stop() }.onFailure { Log.w(TAG, "Could not stop the stream renderer", it) }
            runCatching { sound?.stop() }.onFailure { Log.w(TAG, "Could not stop stream audio", it) }
            runCatching { inputWorker.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS) }
            runCatching { window?.let { sessions.session?.stopWindow(it.id) } }
            try {
                sessions.end()
            } finally {
                c?.close()
            }
        }
        worker.shutdown()
    }

    private companion object {
        const val TAG = "RemoteStream"
    }
}
