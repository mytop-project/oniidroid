package dev.droidtop.library.stores

import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** An actual managed backend's one-use stopped-game admission, acquired where the save job runs. */
fun interface SaveAfterExitAdmission {
    fun acquire(): SaveAfterExitLease?
}

/** In-process receipts do not survive restart and cannot authorize another game's persisted job. */
class SaveAfterExitLease(val prefix: File, private val lease: AutoCloseable) : AutoCloseable {
    override fun close() = lease.close()
}

internal class SaveExitAdmissions {
    private data class Pending(val entryId: String, val admission: SaveAfterExitAdmission)
    private val pending = ConcurrentHashMap<String, Pending>()

    fun register(entryId: String, admission: SaveAfterExitAdmission): String {
        val token = UUID.randomUUID().toString()
        pending[token] = Pending(entryId, admission)
        return token
    }

    fun acquire(token: String, entryId: String): SaveAfterExitLease? =
        pending.remove(token)?.takeIf { it.entryId == entryId }?.admission?.acquire()

    fun discard(token: String) { pending.remove(token) }
}
