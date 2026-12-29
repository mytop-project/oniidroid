package dev.droidtop.pluginhost

/** A completed sign-in dialog cannot restore a session the person explicitly forgot while it was open. */
internal class LoginSessionEpochs {
    private val epochs = HashMap<String, Long>()

    @Synchronized
    fun current(owner: String): Long = epochs.getOrPut(owner) { 0L }

    @Synchronized
    fun begin(owner: String): Long = (epochs[owner] ?: 0L).inc().also { epochs[owner] = it }

    @Synchronized
    fun <T> commit(owner: String, epoch: Long, write: () -> T): T? =
        if (epochs[owner] == epoch) write() else null

    @Synchronized
    fun <T> forget(owner: String, remove: () -> T): T {
        begin(owner)
        return remove()
    }
}
