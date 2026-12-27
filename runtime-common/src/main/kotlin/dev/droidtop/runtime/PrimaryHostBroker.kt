package dev.droidtop.runtime

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.ParcelFileDescriptor
import android.system.Os
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.thread

/** Transfer one private Wayland endpoint only to the exact launched primary PID.
 * This authenticates the connection; it does not turn PRoot into kernel isolation.
 */
class PrimaryHostBroker(cacheDir: File) : Closeable {
    val directory = File(cacheDir, "desktop-host-" + UUID.randomUUID().toString().take(8))
    private val socket = File(directory, "broker")
    private val bound = LocalSocket(LocalSocket.SOCKET_STREAM)
    private val listener: LocalServerSocket
    private val pair = ParcelFileDescriptor.createSocketPair()
    private var host: ParcelFileDescriptor? = pair[0]
    private val sent = CompletableDeferred<Unit>()
    private var authorized = false
    @Volatile private var closed = false
    @Volatile var failure: Throwable? = null
        private set

    init {
        try {
            check(directory.mkdir()) { "Could not create private desktop broker directory" }
            Os.chmod(directory.absolutePath, 0x1c0)
            bound.bind(LocalSocketAddress(socket.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
            Os.chmod(socket.absolutePath, 0x180)
            listener = LocalServerSocket(bound.fileDescriptor)
        } catch (t: Throwable) {
            runCatching { bound.close() }
            pair.forEach { runCatching { it.close() } }
            socket.delete()
            directory.delete()
            throw t
        }
    }

    @Synchronized fun authorize(pid: Int, uid: Int) {
        check(!closed && !authorized)
        val expected = PrimaryHostIdentity(pid, uid)
        authorized = true
        thread(name = "desktop-host-broker", isDaemon = true) {
            try {
                while (!closed) {
                    listener.accept().use { peer ->
                        val identity = peer.peerCredentials
                        if (!expected.matches(identity.pid, identity.uid)) return@use
                        peer.setFileDescriptorsForSend(arrayOf(pair[1].fileDescriptor))
                        peer.outputStream.write('W'.code)
                        peer.outputStream.flush()
                        sent.complete(Unit)
                        return@thread
                    }
                }
            } catch (t: Throwable) {
                if (!closed) {
                    failure = t
                    sent.completeExceptionally(t)
                }
            } finally {
                runCatching { pair[1].close() }
                closeListener()
            }
        }
    }

    /** Transfer the app endpoint once; the caller owns its lifetime. */
    suspend fun takeEndpoint(timeoutMillis: Long = 15_000): ParcelFileDescriptor {
        withTimeout(timeoutMillis) { sent.await() }
        return synchronized(this) { checkNotNull(host) { "Private endpoint already consumed" }.also { host = null } }
    }

    private fun closeListener() {
        runCatching { listener.close() }
        runCatching { bound.close() }
        socket.delete()
        directory.delete()
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        sent.completeExceptionally(IOException("Desktop host broker closed"))
        closeListener()
        runCatching { pair[1].close() }
        host?.let { runCatching { it.close() } }
        host = null
    }

    companion object {
        const val GUEST_DIRECTORY = "/run/oniidroid-host"
        const val GUEST_SOCKET = "$GUEST_DIRECTORY/broker"
        const val ASSET_DIRECTORY = "/run/oniidroid-host-assets"
        const val PID_PREFIX = "OniiDroid: primary-host-pid="
    }
}


// Pure policy tested independently of Android's LocalSocket implementation.
internal data class PrimaryHostIdentity(val pid: Int, val uid: Int) {
    init { require(pid > 1 && uid >= 0) }
    fun matches(peerPid: Int, peerUid: Int): Boolean = peerPid == pid && peerUid == uid
}
