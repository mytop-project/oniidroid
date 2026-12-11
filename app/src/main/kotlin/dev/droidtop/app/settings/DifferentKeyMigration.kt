package dev.droidtop.app.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The state of the emergency different-key transfer on the sending app (owner, 2026-12-11; see
 * [DifferentKeyMigrationProvider]). Off by default. Turning it on enables the bridge's provider for [WINDOW_MS], with a
 * six-digit code the person types into the receiving app; the code works once, three wrong codes turn the option off,
 * and so do a finished stream, the person, or the window running out. Kept in a preferences file of its own, never
 * in a backup.
 */
internal object DifferentKeyMigration {
    const val WINDOW_MS = 10 * 60_000L
    const val MAX_ATTEMPTS = 3
    private const val PREFS = "migration_different_key"

    /** What the option holds while it is on. Pure, so the rules are tested without Android. */
    data class State(
        val until: Long = 0L,
        val salt: String = "",
        val codeHash: String = "",
        val attempts: Int = 0,
        val credentials: Boolean = false,
    ) {
        /** Also off if the clock was set back far enough to stretch the window past [WINDOW_MS]. */
        fun isOn(now: Long): Boolean = now < until && until - now <= WINDOW_MS

        /** The state after the person entered [code] at [now], and whether it was right. */
        fun check(code: String, now: Long): Pair<State, Boolean> {
            if (!isOn(now) || codeHash.isEmpty()) return OFF to false
            if (code.length == CODE_LENGTH && MessageDigest.isEqual(hash(salt, code).toByteArray(), codeHash.toByteArray())) {
                // Right: the code is spent, so one approval request is all it opens.
                return copy(codeHash = "", attempts = 0) to true
            }
            val attempts = attempts + 1
            return (if (attempts >= MAX_ATTEMPTS) OFF else copy(attempts = attempts)) to false
        }

        companion object {
            val OFF = State()
            const val CODE_LENGTH = 6

            /** A fresh state at [now] for [code]. */
            fun on(now: Long, code: String, salt: String, credentials: Boolean) =
                State(now + WINDOW_MS, salt, hash(salt, code), 0, credentials)

            fun hash(salt: String, code: String): String =
                MessageDigest.getInstance("SHA-256").digest("$salt:$code".toByteArray())
                    .joinToString("") { "%02x".format(it) }
        }
    }

    private val random = SecureRandom()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    private fun read(context: Context): State = prefs(context).let {
        State(
            it.getLong("until", 0L),
            it.getString("salt", "").orEmpty(),
            it.getString("code", "").orEmpty(),
            it.getInt("attempts", 0),
            it.getBoolean("credentials", false),
        )
    }

    @Synchronized
    private fun write(context: Context, state: State) {
        prefs(context).edit()
            .putLong("until", state.until)
            .putString("salt", state.salt)
            .putString("code", state.codeHash)
            .putInt("attempts", state.attempts)
            .putBoolean("credentials", state.credentials)
            .commit()
        setBridge(context, state.isOn(System.currentTimeMillis()))
    }

    private fun setBridge(context: Context, enabled: Boolean) {
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, DifferentKeyMigrationProvider::class.java),
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    /** Turns the option on and returns the code to show. Sign-ins travel only if [credentials]. */
    @Synchronized
    fun turnOn(context: Context, credentials: Boolean): String {
        val code = (0 until State.CODE_LENGTH).joinToString("") { random.nextInt(10).toString() }
        val salt = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        write(context, State.on(System.currentTimeMillis(), code, salt, credentials))
        return code
    }

    @Synchronized
    fun turnOff(context: Context) = write(context, State.OFF)

    /** On and unexpired; an expired option is turned off here. */
    @Synchronized
    fun isOn(context: Context): Boolean {
        val state = read(context)
        if (state.isOn(System.currentTimeMillis())) return true
        if (state != State.OFF) turnOff(context)
        return false
    }

    /** At start: an option left on past its window (the process died) is turned off and its bridge disabled. */
    fun expire(context: Context) {
        runCatching { if (!isOn(context)) setBridge(context, false) }
    }

    fun remainingMs(context: Context): Long = (read(context).until - System.currentTimeMillis()).coerceAtLeast(0L)

    fun allowsCredentials(context: Context): Boolean = read(context).let { it.isOn(System.currentTimeMillis()) && it.credentials }

    @Synchronized
    fun checkCode(context: Context, code: String): Boolean {
        val (next, ok) = read(context).check(code, System.currentTimeMillis())
        write(context, next)
        return ok
    }
}
