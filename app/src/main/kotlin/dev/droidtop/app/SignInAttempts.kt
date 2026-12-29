package dev.droidtop.app

/** One try at a web sign-in: the page it was made for, and the identity its callbacks must still hold. */
internal class SignInAttempt<P : Any> internal constructor(val id: Long, val storeId: String, val page: P)

/**
 * The one active web sign-in attempt of a store sign-in screen (docs/SPEC.md 7g). Every page callback, whether it
 * comes from the WebView client or from a script or body answer that arrives later, belongs to the attempt that
 * made it and may only act while that attempt is still current. Pure, so it is tested without Android.
 *
 * An attempt is OPEN until one callback claims its code (one claim, so a duplicate finds it taken), then CLAIMED
 * while the store finishes the sign-in, then RETIRED on success or FAILED on failure. Only a FAILED attempt of the
 * same store can be retried, and a retry replaces it: the old attempt's claims, successes and failures are
 * rejected from then on. Closing the screen retires everything.
 */
internal class SignInAttempts<P : Any> {
    private enum class Phase { OPEN, CLAIMED, FAILED, RETIRED }

    private var serial = 0L
    private var current: SignInAttempt<P>? = null
    private var phase = Phase.RETIRED

    /** The screen's first attempt. Anything before it is retired. */
    @Synchronized
    fun begin(storeId: String, page: P): SignInAttempt<P> =
        SignInAttempt(++serial, storeId, page).also {
            current = it
            phase = Phase.OPEN
        }

    /** Whether [attempt] is still the screen's attempt, whatever it has reached (not replaced, not retired). */
    @Synchronized
    fun isCurrent(attempt: SignInAttempt<P>): Boolean = current === attempt && phase != Phase.RETIRED

    /** Whether [attempt] may still read a code from its page. */
    @Synchronized
    fun accepts(attempt: SignInAttempt<P>): Boolean = current === attempt && phase == Phase.OPEN

    /** Reads a return address using this attempt's own page. Duplicate matching returns can still be
     * consumed by the WebView; [claim] separately admits only one exchange. */
    @Synchronized
    fun readCode(attempt: SignInAttempt<P>, read: (P) -> String?): String? =
        if (current === attempt && phase != Phase.RETIRED) read(attempt.page) else null

    /** Takes the one claim on [attempt]'s code; false for a stale attempt and for every later duplicate. */
    @Synchronized
    fun claim(attempt: SignInAttempt<P>): Boolean = move(attempt, Phase.OPEN, Phase.CLAIMED)

    /** The claimed attempt's sign-in succeeded; false when it was replaced or retired meanwhile. */
    @Synchronized
    fun succeed(attempt: SignInAttempt<P>): Boolean = move(attempt, Phase.CLAIMED, Phase.RETIRED)

    /** The claimed attempt's sign-in failed, so it may be retried; false when it was replaced or retired meanwhile. */
    @Synchronized
    fun fail(attempt: SignInAttempt<P>): Boolean = move(attempt, Phase.CLAIMED, Phase.FAILED)

    /**
     * A retry of the failed attempt of the same store, as a new attempt on the fresh page [create] makes; null when
     * the attempt has not failed, is another store's, or [create] has no fresh page (the old state is never reused).
     */
    @Synchronized
    fun retry(storeId: String, create: () -> P?): SignInAttempt<P>? {
        val old = current ?: return null
        if (phase != Phase.FAILED || old.storeId != storeId) return null
        val page = create() ?: return null
        return begin(storeId, page)
    }

    /** The screen closed: no callback of any attempt acts any more. */
    @Synchronized
    fun retire() {
        current = null
        phase = Phase.RETIRED
    }

    private fun move(attempt: SignInAttempt<P>, from: Phase, to: Phase): Boolean {
        if (current !== attempt || phase != from) return false
        phase = to
        return true
    }
}
