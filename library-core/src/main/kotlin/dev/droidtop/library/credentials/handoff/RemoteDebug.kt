package dev.droidtop.library.credentials.handoff

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * The pad buttons a Remote debug page may tap (mytop-project/tracker#927, first slice): a closed list of names. The peer
 * sends a [wire] name and nothing else; what Android key it becomes is the console's own table (`RemoteDebugPad`), never
 * a key code from the peer.
 */
enum class DebugButton(val wire: String) {
    A("A"),
    B("B"),
    X("X"),
    Y("Y"),
    UP("UP"),
    DOWN("DOWN"),
    LEFT("LEFT"),
    RIGHT("RIGHT"),
    START("START"),
    SELECT("SELECT"),
    L1("L1"),
    R1("R1"),
    L2("L2"),
    R2("R2"),
    L3("L3"),
    R3("R3"),
    ;

    companion object {
        /** The button a peer named, exactly as [wire] spells it; null for anything else. */
        fun fromWire(name: String): DebugButton? = values().firstOrNull { it.wire == name }
    }
}

/** What one tap came to: delivered to the Gaming shell (and whether its key pipeline consumed it), or refused with the reason in words. */
sealed interface DebugTapResult {
    data class Accepted(val handled: Boolean) : DebugTapResult

    data class Refused(val notice: String) : DebugTapResult
}

/**
 * Where an accepted tap goes: the app's Gaming shell, through its ordinary key path. [live] says whether the session
 * that asked is still the paired one; the pad asks it on the main thread just before it dispatches, so a session that
 * ended on the way delivers nothing. A pad returns [DebugTapResult.Refused] rather than throwing.
 */
fun interface DebugPad {
    fun tap(button: DebugButton, live: () -> Boolean): DebugTapResult
}

/**
 * The network rules of Remote debug: one fixed port, on this device's Tailscale IPv4 address only, for peers in
 * Tailscale's own range only. There is no wildcard bind, no other interface and no other port to fall back to.
 */
object RemoteDebugNet {
    /** The one port Remote debug listens on. A collision is a visible failure, never a different port. */
    const val PORT = 49327

    /** Tailscale hands out 100.64.0.0/10 (the CGNAT range): first byte 100, second 64..127. */
    fun inTailscaleRange(address: InetAddress?): Boolean {
        if (address !is Inet4Address) return false
        val bytes = address.address
        return (bytes[0].toInt() and 0xff) == 100 && (bytes[1].toInt() and 0xff) in 64..127
    }

    /** A peer Remote debug serves: an IPv4 address in [inTailscaleRange], and nothing else (not loopback, not the LAN). */
    fun admitPeer(address: InetAddress?): Boolean = inTailscaleRange(address)

    /** One address of one network interface, as [pickAddress] judges it. */
    class Candidate(val interfaceName: String, val address: InetAddress)

    /**
     * This device's Tailscale address: an IPv4 in [inTailscaleRange] on a tunnel interface (`tailscale*` or `tun*`).
     * The range alone is not enough, because mobile carriers also use it on their own interfaces. Null when there is none,
     * or more than one candidate. This is a tunnel-address heuristic, not VPN-provider attestation. The pairing screen
     * shows the selected address; no LAN or wildcard fallback.
     */
    fun pickAddress(candidates: List<Candidate>): String? =
        candidates
            .filter { inTailscaleRange(it.address) && (it.interfaceName.startsWith("tailscale") || it.interfaceName.startsWith("tun")) }
            .mapNotNull { it.address.hostAddress }
            .distinct()
            .singleOrNull()

    /** [pickAddress] over the interfaces that are up now. */
    fun localAddress(): String? = pickAddress(
        runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { net -> net.inetAddresses.toList().map { Candidate(net.name, it) } }
        }.getOrDefault(emptyList()),
    )
}
