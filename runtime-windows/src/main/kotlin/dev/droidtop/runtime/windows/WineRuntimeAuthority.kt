package dev.droidtop.runtime.windows

/**
 * One native Wine runtime owns the launcher, including tools and precache runs.
 * A real process witness is recorded by the backend at spawn, not by the UI.
 * A stopped receipt never survives a new guest, uncertain teardown or a transfer.
 */
internal class WineRuntimeAuthority {
    data class DirectoryReceipt(val path: String, val device: Long, val inode: Long)
    data class Application(val entryId: String?, val prefixId: String, val target: String, val prefixRoot: DirectoryReceipt?)

    class Launch internal constructor(val application: Application, internal val generation: Long) {
        internal val witnesses = mutableListOf<Witness>()
        internal var saveRoot: DirectoryReceipt? = null
        internal var invalidSaveRoot = false
    }

    class Stopped internal constructor(val application: Application, val saveRoot: DirectoryReceipt, internal val generation: Long)
    internal data class Witness(val pid: Int, val exited: () -> Boolean)

    private var generation = 0L
    private var launch: Launch? = null
    private var stopped: Stopped? = null
    private var transferring: Stopped? = null

    @Synchronized fun begin(application: Application): Launch? {
        if (launch != null || transferring != null) return null
        stopped = null
        return Launch(application, ++generation).also { launch = it }
    }

    @Synchronized fun spawned(current: Launch, pid: Int, saveRoot: DirectoryReceipt?, exited: () -> Boolean) {
        if (launch !== current) return
        current.witnesses.add(Witness(pid, exited))
        if (saveRoot == null || (current.saveRoot != null && current.saveRoot != saveRoot)) current.invalidSaveRoot = true
        current.saveRoot = saveRoot
    }

    /** A failed/abandoned startup is unknown, never evidence of a stopped game. */
    @Synchronized fun abandon(current: Launch) {
        if (launch === current) {
            launch = null
            stopped = null
        }
    }

    /** Require observed actual process exit and an affirmative current backend census. */
    @Synchronized fun finish(current: Launch, teardownComplete: Boolean, noGuestProcesses: () -> Boolean): Stopped? {
        if (launch !== current) return null
        launch = null
        stopped = null
        if (current.application.entryId.isNullOrBlank() || current.application.prefixRoot == null || !teardownComplete || current.witnesses.isEmpty()) return null
        val saveRoot = current.saveRoot ?: return null
        if (current.invalidSaveRoot || current.witnesses.any { it.pid <= 0 || !runCatching(it.exited).getOrDefault(false) }) return null
        if (!runCatching(noGuestProcesses).getOrDefault(false)) return null
        return Stopped(current.application, saveRoot, current.generation).also { stopped = it }
    }

    /** One transfer may consume the exact latest stopped receipt, keeping new launches out. */
    @Synchronized fun transfer(receipt: Stopped, noGuestProcesses: () -> Boolean): AutoCloseable? {
        if (launch != null || transferring != null || stopped !== receipt) return null
        stopped = null
        if (!runCatching(noGuestProcesses).getOrDefault(false)) return null
        transferring = receipt
        return AutoCloseable {
            synchronized(this) {
                if (transferring === receipt) transferring = null
            }
        }
    }
}
