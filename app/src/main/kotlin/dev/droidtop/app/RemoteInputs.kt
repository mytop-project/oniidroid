package dev.droidtop.app

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.droidtop.library.credentials.handoff.ClipRead
import dev.droidtop.library.credentials.handoff.ClipRules
import dev.droidtop.library.credentials.handoff.ConsoleClipboard
import dev.droidtop.library.credentials.handoff.HandoffServer
import dev.droidtop.library.credentials.handoff.RemoteDebugNet
import dev.droidtop.library.credentials.handoff.RemoteInput
import dev.droidtop.library.credentials.handoff.RemoteInputEnd
import dev.droidtop.library.credentials.handoff.RemoteInputState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.pocketworkstation.pckeyboard.ClipboardHistoryStore
import org.pocketworkstation.pckeyboard.remote.RemoteTyping

/**
 * The one "Type from another device" session of this process (docs/SPEC.md, "Type from another device",
 * mytop-project/tracker#645) and the Android parts [RemoteInput] is given: the state the console shows ([state]), the
 * clipboard and the folder. Where text lands is the keyboard and input module's ([RemoteTyping.router],
 * mytop-project/tracker#903).
 * Every way in (the companion's Keys screen, the Quick Menu row, the key setup screens) opens [RemoteInputActivity],
 * which starts the session through [RemoteInputService] when none runs.
 */
object RemoteInputs {
    private val current = MutableStateFlow<RemoteInputState>(RemoteInputState.Idle)

    /** What the console shows; Idle or Closed when no session runs. */
    val state: StateFlow<RemoteInputState> = current

    @Volatile
    private var session: RemoteInput? = null

    // Include startup and shutdown until onDestroy, so a second mode cannot race the pending service.
    @Volatile private var serviceRequested = false
    val running: Boolean get() = serviceRequested

    private val debugFlag = MutableStateFlow(false)

    /**
     * True while the session is a Remote debug one (mytop-project/tracker#927): pad button taps from a browser on the
     * Tailscale network, no typing. Set when the session is started, so the screen and the notification say so from
     * the first moment; the next start sets it again.
     */
    val debug: StateFlow<Boolean> = debugFlag

    /**
     * Starts the foreground service that runs the session, unless one runs already (then it is the session that
     * runs, whichever kind it is, and [debug] says which). Main thread, with droidtop in front. [debug]: Remote debug.
     */
    @Synchronized
    fun start(context: Context, debug: Boolean = false) {
        if (running) return
        debugFlag.value = debug
        if (debug && !RemoteInputService.canShowDebugIndicator(context)) {
            current.value = RemoteInputState.Closed(RemoteInputEnd.NOTIFICATIONS_DISABLED)
            return
        }
        serviceRequested = true
        current.value = RemoteInputState.Idle
        runCatching {
            context.startForegroundService(
                Intent(context, RemoteInputService::class.java)
                    .setAction(RemoteInputService.ACTION_START)
                    .putExtra(RemoteInputService.EXTRA_DEBUG, debug),
            )
        }.onFailure {
            serviceRequested = false
            current.value = RemoteInputState.Closed(RemoteInputEnd.START_FAILED)
        }
    }

    /** True when a session of the other kind than [debug] runs, so a row that wants [debug] must not start into it. */
    fun runsOtherKind(debug: Boolean): Boolean = running && debugFlag.value != debug

    /** Binds the address and starts listening. Off the main thread, from the service. [debug]: Remote debug, Tailscale only. */
    fun begin(context: Context, debug: Boolean = false, alive: () -> Boolean = { true }) {
        if (debug) return beginDebug(context.applicationContext, alive)
        val host = HandoffServer.lanAddress()
        if (host == null) {
            failStart(RemoteInputEnd.NO_NETWORK, alive)
            return
        }
        val input = RemoteInput(
            clock = android.os.SystemClock::elapsedRealtime,
            router = RemoteTyping.router(),
            listen = { endpoint -> HandoffServer(endpoint, host) },
            host = host,
            state = current,
            clipboard = AndroidClipboard(context.applicationContext),
            files = AndroidConsoleFiles(context.applicationContext),
        )
        install(input, alive)
    }

    /**
     * Remote debug's session: the device's Tailscale address on [RemoteDebugNet.PORT] only, peers in Tailscale's range
     * only, taps to the Gaming shell ([RemoteDebugPad]). No clipboard, no folder and no keyboard route is given to it.
     * Without a Tailscale address it ends in words; with the port taken it ends saying so ([RemoteInputEnd.PORT_IN_USE]).
     */
    private fun beginDebug(context: Context, alive: () -> Boolean) {
        val host = RemoteDebugNet.localAddress()
        if (host == null) {
            failStart(RemoteInputEnd.NO_TAILSCALE, alive)
            return
        }
        val input = RemoteInput(
            clock = android.os.SystemClock::elapsedRealtime,
            router = RemoteTyping.router(),
            listen = { endpoint ->
                HandoffServer(endpoint, host, fixedPort = RemoteDebugNet.PORT, admit = RemoteDebugNet::admitPeer)
            },
            host = host,
            state = current,
            debugPad = RemoteDebugPad,
            log = { android.util.Log.i("droidtop.RemoteDebug", it) },
            debugAllowed = { alive() && RemoteInputService.canShowDebugIndicator(context) },
        )
        install(input, alive)
    }

    /**
     * Offers the file [uri] names (the document picker's result) to the phone's page (docs/SPEC.md, "Type from another
     * device", file transfer). Reads the file's name and size, so off the main thread. False when no session runs or the
     * URI is not one droidtop may hand out.
     */
    fun offer(context: Context, uri: Uri): Boolean {
        val file = AndroidConsoleFiles.offered(context.applicationContext, uri) ?: return false
        return session?.offer(file) ?: false
    }

    /** Takes the offered file away. */
    fun withdrawOffer() {
        session?.withdrawOffer()
    }

    fun confirm() {
        session?.confirm()
    }

    fun refuse() {
        session?.refuse()
    }

    /**
     * Makes [input] the session and starts it, unless the service that asked for it is already gone ([alive] false): the
     * service starts it from a thread, and its destruction may have come first, which must not leave a listener behind.
     * Exclusive with [close], so one of them always comes second and sees the other.
     */
    @Synchronized
    private fun install(input: RemoteInput, alive: () -> Boolean) {
        if (!alive() || !serviceRequested || current.value is RemoteInputState.Closed) return
        session = input
        input.start()
    }

    @Synchronized
    private fun failStart(reason: RemoteInputEnd, alive: () -> Boolean) {
        if (alive() && serviceRequested && current.value !is RemoteInputState.Closed) {
            current.value = RemoteInputState.Closed(reason)
        }
    }

    /** Ends the session and its listener, including a pending start. */
    @Synchronized
    fun close() {
        session?.close()
        session = null
        if (serviceRequested && current.value !is RemoteInputState.Closed) {
            current.value = RemoteInputState.Closed(RemoteInputEnd.PERSON)
        }
    }

    /** Only the service destruction clears its slot; earlier closes must not allow a competing start. */
    @Synchronized
    fun serviceEnded() {
        close()
        serviceRequested = false
    }
}

/**
 * The console's clipboard for the shared clipboard (docs/SPEC.md, "Type from another device", mytop-project/tracker#645),
 * both calls on the main thread. What a paired device writes (the phone page, KDE Connect) is also kept in the
 * keyboard's clipboard history ([ClipboardHistoryStore.fromPairedDevice]). Reading follows what Android allows: only
 * the app in front or the active input method gets the clip, so from the background it is [ClipRead.Unavailable]. A
 * clip marked sensitive
 * (`ClipDescription.EXTRA_IS_SENSITIVE`) is classified before any of its content is read, and only plain text
 * is read (`ClipData.Item.text`, never `coerceToText`, which would query a content provider).
 */
internal class AndroidClipboard(private val context: Context) : ConsoleClipboard {
    private val manager get() = context.getSystemService(ClipboardManager::class.java)

    override fun write(text: String): Boolean = RemoteTyping.MainThread.call {
        val clipboard = manager ?: return@call false
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("OniiDroid shared clipboard", text))
        } catch (e: SecurityException) {
            return@call false
        }
        // The paired device's clip also lands on the keyboard's clipboard panel, under its rules (mytop-project/tracker#903).
        ClipboardHistoryStore.fromPairedDevice(context, text)
        true
    }

    override fun read(): ClipRead = RemoteTyping.MainThread.call {
        val clipboard = manager ?: return@call ClipRead.Unavailable
        try {
            if (!clipboard.hasPrimaryClip()) return@call ClipRead.Empty
            val clip = clipboard.primaryClip ?: return@call ClipRead.Unavailable
            val description = clip.description
            ClipRules.classify(
                present = clip.itemCount > 0,
                sensitive = ClipboardHistoryStore.markedSensitive(description),
                isText = description?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true ||
                    description?.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML) == true,
                text = { clip.getItemAt(0).text },
            )
        } catch (e: SecurityException) {
            ClipRead.Unavailable
        }
    }
}
