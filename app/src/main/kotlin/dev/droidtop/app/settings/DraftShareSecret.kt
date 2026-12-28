package dev.droidtop.app.settings

/** A draft credential never follows the address/account after the password field was opened. */
internal class DraftShareSecret {
    private var target: List<Any>? = null
    private var secret: String = ""

    @Synchronized
    fun capture(expected: List<Any>, current: List<Any>, value: String) {
        if (expected != current) { clear(); return }
        target = current.toList()
        secret = value
    }

    @Synchronized
    fun forTarget(current: List<Any>): String {
        if (target != current) clear()
        return secret
    }

    @Synchronized
    fun clear() {
        target = null
        secret = ""
    }
}
