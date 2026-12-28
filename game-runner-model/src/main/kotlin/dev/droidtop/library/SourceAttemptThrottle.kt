package dev.droidtop.library

/** Track failed as well as successful attempts without inventing a provider answer. Caller serializes access. */
class SourceAttemptThrottle<K : Any> {
    private val attempts = HashMap<K, Long>()

    fun retain(linked: Set<K>) {
        attempts.keys.retainAll(linked)
    }

    fun attempted(keys: Collection<K>, at: Long) {
        for (key in keys) attempts[key] = at
    }

    fun due(key: K, answeredAt: Long?, at: Long, interval: Long): Boolean {
        val last = listOfNotNull(answeredAt, attempts[key]).maxOrNull()
        return last == null || at - last >= interval
    }
}
