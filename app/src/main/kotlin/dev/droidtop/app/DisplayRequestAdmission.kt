package dev.droidtop.app

import java.util.UUID
import kotlinx.coroutines.channels.Channel

/** Main-thread, one-use secondary launch admission. Session identity uses reference equality. */
internal class DisplayRequestAdmission<B : Any> {
    class Request<B : Any>(val bridge: B, val token: String = UUID.randomUUID().toString())
    private val pending = mutableMapOf<Int, Request<B>>()

    operator fun get(id: Int): Request<B>? = pending[id]

    fun begin(id: Int, bridge: B): Request<B> = Request(bridge).also { pending[id] = it }

    fun invalidate(id: Int) {
        pending.remove(id)
    }

    /** Returns the pending request only if the exact token and bridge still own it. */
    fun consume(id: Int, token: String?, bridge: B): Request<B>? {
        val request = pending[id] ?: return null
        if (request.token != token || request.bridge !== bridge) return null
        pending.remove(id)
        return request
    }
}

/** Each desktop session owns a separate queue; callers enqueue before launching any coroutine. */
internal class SessionDisplayQueue<B : Any, C>(val bridge: B) {
    val queue = Channel<C>(Channel.UNLIMITED)
    fun offer(owner: B, command: C): Boolean = owner === bridge && queue.trySend(command).isSuccess
}
