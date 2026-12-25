package dev.droidtop.app

import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.lifecycleScope
import dev.droidtop.app.settings.ComputersCatalog
import dev.droidtop.app.ui.DroidtopTheme
import dev.droidtop.app.ui.qrImage
import dev.droidtop.library.computers.ComputerLaunch
import dev.droidtop.library.credentials.handoff.HandoffServer
import dev.droidtop.net.peer.AgentNative
import dev.droidtop.net.peer.Computer
import dev.droidtop.net.peer.Computers
import dev.droidtop.net.peer.DeviceIdentity
import dev.droidtop.net.peer.PairedDevices
import dev.droidtop.runtime.util.AppScopes
import dev.droidtop.shell.gamepad.DeviceKind
import dev.droidtop.shell.gamepad.DevicePeer
import dev.droidtop.shell.gamepad.DevicesAction
import dev.droidtop.shell.gamepad.DevicesHost
import dev.droidtop.shell.gamepad.DevicesScreen
import dev.droidtop.shell.gamepad.DevicesState
import dev.droidtop.shell.gamepad.ForgetState
import dev.droidtop.shell.gamepad.PairEnd
import dev.droidtop.shell.gamepad.PairStep
import dev.droidtop.shell.gamepad.groundBackground
import dev.droidtop.shell.gamepad.input.GamepadAction
import dev.droidtop.shell.gamepad.input.HintBinding
import dev.droidtop.shell.gamepad.input.HintRow
import dev.droidtop.shell.gamepad.input.PadGate
import dev.droidtop.shell.gamepad.input.ControllerLayouts
import dev.droidtop.shell.gamepad.input.ownPadButtons
import dev.droidtop.shell.gamepad.LocalShellWindow
import dev.droidtop.shell.gamepad.currentShellWindow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

/**
 * Devices (docs/SPEC.md 7o "Devices"; PRD-049, mytop-project/tracker#999, #1000, #1015): the computers and handhelds
 * this device is paired with, drawn by mytop-ui's shared [DevicesScreen], the same screen Pythia draws. It lists both
 * kinds, shows a device's security fingerprint, forgets one (Windowcast forgets it too), and pairs a new one: Invite
 * shows this device's address, a temporary code and the same invitation as a QR code; Join types the other device's.
 * It replaced the Computers page's pairing screen. Computer sync's own settings (a computer's games, Show screen, away
 * from home) stay in Settings > Network > Computer sync ([ComputersCatalog]).
 */
class DevicesActivity : AppCompatActivity() {
    private var multicast: WifiManager.MulticastLock? = null
    private val padGate = PadGate(deliver = { deliverKey(it) }, window = { window })
    private lateinit var devices: OniiDroidDevices

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        devices = OniiDroidDevices(applicationContext, lifecycleScope, exit = ::finish, holdMulticast = ::holdMulticast)
        ControllerLayouts.attach(this)
        setContent {
            BackHandler { devices.back() }
            DroidtopTheme(gamingThemed = dev.droidtop.app.ui.rememberGamingThemed()) {
                // No Surface sets the text colour here: without this every Text is black on the ground's black
                // (mytop-project/tracker#527).
                CompositionLocalProvider(
                    LocalContentColor provides MaterialTheme.colorScheme.onBackground,
                    LocalShellWindow provides currentShellWindow(),
                ) {
                    Column(Modifier.fillMaxSize().groundBackground().ownPadButtons { devices.back() }) {
                        Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                            val state by devices.state.collectAsState()
                            DevicesScreen(state, devices)
                        }
                        HintRow(
                            bindings = listOf(
                                HintBinding(GamepadAction.A, stringResource(R.string.pair_computer_hint_select)),
                                HintBinding(GamepadAction.B, stringResource(R.string.pair_computer_hint_back)),
                            ),
                        )
                    }
                }
            }
        }
    }

    /** The computer finds this device by a broadcast while it invites; some Wi-Fi drivers drop those without the lock. */
    private fun holdMulticast() {
        if (multicast != null) return
        multicast = runCatching {
            (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).createMulticastLock("droidtop-pairing").apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
    }

    // One front of the input pipeline, exactly as onboarding: A and the d-pad
    // reach the shared focused control; B, Back and the hint take one back path.
    private fun deliverKey(event: KeyEvent): Boolean = super.dispatchKeyEvent(event)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = padGate.dispatchKey(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        padGate.dispatchMotion(event) || super.dispatchGenericMotionEvent(event)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        padGate.noteTouch(event)
        return super.dispatchTouchEvent(event)
    }

    override fun onPause() {
        padGate.cancel()
        super.onPause()
    }

    override fun onDestroy() {
        // Nothing listens once the screen is gone.
        devices.close()
        runCatching { multicast?.release() }
        multicast = null
        super.onDestroy()
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, DevicesActivity::class.java)
    }
}

/**
 * OniiDroid's [DevicesHost]: the shared screen sends actions, this answers with the next [DevicesState]. The agent core
 * ([AgentNative]) pairs; [Computers] keeps the paired devices. Dispatch runs on the main thread; files and the agent
 * run on IO. One piece of work at a time ([job]) and at most one pairing session, whose id is the agent's `owner`.
 *
 * The agent core at mytop-sync v0.2.3 trusts the person typing the one-time 6-digit code (three wrong ones end the
 * attempt); it has no comparison value, so this host never shows Compare. Compare comes with the commit-and-reveal
 * exchange (mytop-project/tracker#801) when the sync family moves.
 */
internal class OniiDroidDevices(
    private val app: Context,
    private val scope: CoroutineScope,
    private val exit: () -> Unit,
    private val holdMulticast: () -> Unit,
) : DevicesHost {
    private val current = MutableStateFlow<DevicesState>(DevicesState.Loading)
    val state: StateFlow<DevicesState> = current.asStateFlow()
    private var job: Job? = null
    private var session: String? = null
    private var paired: List<Computer> = emptyList()

    init {
        refresh()
    }

    override fun dispatch(source: DevicesState, action: DevicesAction) {
        val now = current.value
        // Typing echoes at once (leading zeroes kept); any other action must come from the snapshot on screen.
        if (action is DevicesAction.AddressChanged || action is DevicesAction.CodeChanged) {
            if (now !is DevicesState.Pairing || source !is DevicesState.Pairing || source.sessionId != now.sessionId) return
            val choose = now.step as? PairStep.Choose ?: return
            current.value = now.copy(
                step = when (action) {
                    is DevicesAction.AddressChanged -> PairStep.Choose(choose.nearby, action.value.trim(), choose.code, choose.canScan)
                    is DevicesAction.CodeChanged -> PairStep.Choose(choose.nearby, choose.address, action.value.filter { it in '0'..'9' }.take(CODE_LENGTH), choose.canScan)
                    else -> choose
                },
            )
            return
        }
        if (source != now) return
        when (action) {
            DevicesAction.Refresh -> refresh()
            DevicesAction.Back -> back()
            is DevicesAction.Open -> paired.firstOrNull { it.id == action.id }?.let { current.value = details(it) }
            DevicesAction.AskForget -> (now as? DevicesState.Details)?.takeIf { it.forget !is ForgetState.Busy }?.let { current.value = it.copy(forget = ForgetState.Confirm) }
            is DevicesAction.Forget -> (now as? DevicesState.Details)?.takeIf { it.forget == ForgetState.Confirm && it.peer.id == action.id }?.let { forget(it) }
            DevicesAction.Pair, DevicesAction.Retry -> pair()
            DevicesAction.Acknowledge -> if (now is DevicesState.Network) {
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ACKNOWLEDGED, true).apply()
                choose()
            }
            DevicesAction.Invite -> (now as? DevicesState.Pairing)?.takeIf { it.step is PairStep.Choose }?.let { invite(it.sessionId) }
            DevicesAction.Join -> (now as? DevicesState.Pairing)?.let { pairing -> (pairing.step as? PairStep.Choose)?.let { join(pairing.sessionId, it) } }
            DevicesAction.Cancel -> if (now is DevicesState.Pairing) end(PairEnd.Cancelled)
            DevicesAction.Reject -> if (now is DevicesState.Pairing) end(PairEnd.Rejected)
            // No nearby list, no camera and no Compare from this agent core (see the class comment).
            is DevicesAction.Select, DevicesAction.Scan, DevicesAction.Accept -> Unit
            is DevicesAction.AddressChanged, is DevicesAction.CodeChanged -> Unit
        }
    }

    override fun disposeSession(sessionId: String) {
        if (session == sessionId) {
            job?.cancel()
            session = null
        }
        cancelOnAgent(sessionId)
    }

    /** The cancel key: Back, which inside a pairing attempt is Cancel. */
    fun back() {
        when (val now = current.value) {
            is DevicesState.Details -> current.value = when (now.forget) {
                ForgetState.Confirm -> now.copy(forget = ForgetState.Idle)
                ForgetState.Busy -> now
                else -> DevicesState.Paired(paired.map { it.peer() })
            }
            is DevicesState.Pairing -> end(PairEnd.Cancelled)
            is DevicesState.Network, is DevicesState.Ended, is DevicesState.Success -> refresh()
            DevicesState.Loading, DevicesState.Disconnected, is DevicesState.ReadFailed, is DevicesState.Paired -> exit()
        }
    }

    fun close() {
        job?.cancel()
        session?.let(::cancelOnAgent)
        session = null
    }

    private fun refresh() {
        job?.cancel()
        current.value = DevicesState.Loading
        job = scope.launch {
            current.value = try {
                paired = withContext(Dispatchers.IO) { Computers.devices(app) }
                DevicesState.Paired(paired.map { it.peer() })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                DevicesState.ReadFailed("OniiDroid couldn’t read its list of paired devices. Try again.")
            }
        }
    }

    private fun details(device: Computer) = DevicesState.Details(
        peer = device.peer(),
        fingerprint = device.fingerprint?.lowercase()?.chunked(4)?.joinToString(" ")
            ?: "Not recorded: this device was paired before fingerprints were kept. Forget it and pair again to see one.",
    )

    /** Forgets [shown]'s device, once: the paired list, its folder, and Windowcast's trust in it. */
    private fun forget(shown: DevicesState.Details) {
        val device = paired.firstOrNull { it.id == shown.peer.id } ?: return refresh()
        current.value = shown.copy(forget = ForgetState.Busy)
        job?.cancel()
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    Computers.remove(app, device.id)
                    ComputerLaunch.untrustHost(app, device.id)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                current.value = shown.copy(forget = ForgetState.Failed(app.getString(R.string.pair_computer_forget_failed)))
                return@launch
            }
            changed(refreshLibrary = !device.handheld)
            refresh()
        }
    }

    private fun pair() {
        if (!AgentNative.available) {
            current.value = DevicesState.Ended(PairEnd.Failed, "This build of OniiDroid has no pairing library.")
            return
        }
        val acknowledged = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ACKNOWLEDGED, false)
        if (acknowledged) choose() else current.value = DevicesState.Network(NETWORK_EXPLANATION)
    }

    private fun choose() {
        job?.cancel()
        session?.let(::cancelOnAgent)
        val id = UUID.randomUUID().toString()
        session = id
        current.value = DevicesState.Pairing(id, PairStep.Choose(nearby = emptyList()))
    }

    /** Shows a code and listens for the other device, only now and only until it answers, the code expires or it ends. */
    private fun invite(id: String) {
        current.value = DevicesState.Pairing(id, PairStep.Progress("Getting a code…"))
        job?.cancel()
        job = scope.launch {
            holdMulticast()
            val started = try {
                withContext(Dispatchers.IO) {
                    val seed = DeviceIdentity.seed(app) ?: return@withContext Result.failure(IllegalStateException("This device's key could not be made."))
                    val lan = HandoffServer.lanAddress()
                    val reply = synchronized(agentLock) {
                        if (session != id) null else AgentNative.call(
                            "pair_start",
                            JSONObject().put("seed", seed).put("name", Computers.deviceName(app)).put("address", lan ?: "").put("owner", id),
                        )
                    } ?: return@withContext Result.failure(CancellationException())
                    AgentNative.failure(reply)?.let { return@withContext Result.failure(IllegalStateException(it)) }
                    val code = reply.optString("code")
                    if (code.length != CODE_LENGTH || code.any { it !in '0'..'9' }) {
                        return@withContext Result.failure(IllegalStateException(app.getString(R.string.pair_computer_code_failed)))
                    }
                    val port = reply.optInt("port")
                    val address = lan?.takeIf { port > 0 }?.let { "$it:$port" } ?: "Not on a network: the other device can’t type it"
                    val qr = reply.optString("uri").takeIf { it.isNotBlank() }?.let { qrImage(it) }
                    Result.success(PairStep.Invite(address, code, qr))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Result.failure(IllegalStateException(app.getString(R.string.pair_computer_code_failed)))
            }
            if (session != id) return@launch
            val invitation = started.getOrElse { return@launch end(PairEnd.Failed, it.message.orEmpty()) }
            current.value = DevicesState.Pairing(id, invitation)
            val since = System.currentTimeMillis()
            val waited = runAgent { AgentNative.call("pair_wait", JSONObject().put("owner", id).put("timeout_ms", WAIT_MS)) }
            if (session != id) return@launch
            waited.fold(
                onSuccess = { succeed(it) },
                onFailure = { failure ->
                    if (System.currentTimeMillis() - since >= WAIT_MS) end(PairEnd.Expired, "The code expired. Retry for a new one.")
                    else end(PairEnd.Failed, failure.message.orEmpty())
                },
            )
        }
    }

    /** Pairs with the device whose address and code the person typed. */
    private fun join(id: String, typed: PairStep.Choose) {
        if (typed.code.length != CODE_LENGTH) return end(PairEnd.Failed, app.getString(R.string.pair_computer_code_length))
        if (typed.address.isBlank()) return end(PairEnd.Failed, app.getString(R.string.pair_computer_address_required))
        current.value = DevicesState.Pairing(id, PairStep.Progress(app.getString(R.string.pair_computer_connecting)))
        job?.cancel()
        job = scope.launch {
            val joined = runAgent {
                val seed = DeviceIdentity.seed(app) ?: error("This device's key could not be made.")
                AgentNative.call(
                    "pair_connect",
                    JSONObject().put("seed", seed).put("name", Computers.deviceName(app)).put("address", typed.address).put("code", typed.code),
                )
            }
            if (session != id) return@launch
            joined.fold(onSuccess = { succeed(it) }, onFailure = { end(PairEnd.Failed, it.message.orEmpty()) })
        }
    }

    /** Runs one agent call on IO: its reply, or its failure in words. */
    private suspend fun runAgent(call: () -> JSONObject): Result<JSONObject> = try {
        withContext(Dispatchers.IO) {
            val reply = call()
            AgentNative.failure(reply)?.let { Result.failure(IllegalStateException(it.replaceFirstChar { c -> c.uppercase() })) } ?: Result.success(reply)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(IllegalStateException(failure.message ?: app.getString(R.string.pair_computer_retry)))
    }

    private suspend fun succeed(reply: JSONObject) {
        val device = try {
            withContext(Dispatchers.IO) { keep(reply) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            return end(PairEnd.Failed, failure.message ?: app.getString(R.string.pair_computer_retry))
        }
        session?.let(::cancelOnAgent)
        session = null
        changed(refreshLibrary = false)
        paired = paired.filterNot { it.id == device.id } + device
        current.value = DevicesState.Success(device.peer())
    }

    private fun end(reason: PairEnd, message: String = "") {
        job?.cancel()
        session?.let(::cancelOnAgent)
        session = null
        current.value = DevicesState.Ended(reason, message)
    }

    /** Ends the agent's listener and code for [owner]; nothing happens when it has none. */
    private fun cancelOnAgent(owner: String) {
        AppScopes.io.launch {
            runCatching { synchronized(agentLock) { AgentNative.call("pair_cancel", JSONObject().put("owner", owner)) } }
        }
    }

    /**
     * Keeps the device a pairing reply names, with its kind and certificate fingerprint. A computer's games and apps stay
     * out of the library until the person turns them on in Computer sync. Files: not on the main thread.
     */
    private fun keep(reply: JSONObject): Computer {
        val peer = reply.optString("peer")
        require(peer.length == 64 && peer.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            "Pairing did not return a valid device ID."
        }
        val handheld = reply.optString("kind") == Computers.KIND_HANDHELD
        return Computers.put(
            app,
            Computer(
                id = peer,
                name = reply.optString("name").ifBlank { if (handheld) "Handheld" else "Computer" },
                addresses = listOfNotNull(reply.optString("address").takeIf { it.isNotBlank() }),
                pairedAtMs = System.currentTimeMillis(),
                kind = if (handheld) Computers.KIND_HANDHELD else Computers.KIND_COMPUTER,
                fingerprint = reply.optString("fingerprint").takeIf { it.isNotBlank() },
            ),
        )
    }

    /** Settings redraw, plugins that work with paired devices hear of it, and a forgotten computer's games leave. */
    private fun changed(refreshLibrary: Boolean) {
        ComputersCatalog.pairingsChanged()
        if (refreshLibrary) ComputersCatalog.refreshLibrary(app)
        AppScopes.io.launch { runCatching { PairedDevices.changed(app) } }
    }

    private fun Computer.peer() = DevicePeer(id, name, if (handheld) DeviceKind.Handheld else DeviceKind.Computer)

    private companion object {
        const val CODE_LENGTH = 6
        const val WAIT_MS = 10 * 60 * 1000L
        const val PREFS = "devices"
        const val KEY_ACKNOWLEDGED = "network_acknowledged"
        val agentLock = Any()
        const val NETWORK_EXPLANATION =
            "Pairing lets this device and the other one recognise each other from now on. While you invite, and only " +
                "then, OniiDroid listens on this network for the other device; the temporary code works once, and three " +
                "wrong tries end it. Both devices need to be on the same network, or you type the other device's address. " +
                "A computer needs Pythia or droidtop-agent (github.com/mytop-project/droidtop-agent)."
    }
}
