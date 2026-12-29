package dev.droidtop.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInAttemptsTest {
    /** A fake page whose callback state is its own one-time state, as the stores' closures carry it. */
    private class FakePage(val state: String) {
        fun codeInUrl(address: String): String? {
            val query = address.substringAfter('?', "").split('&')
                .associate { it.substringBefore('=') to it.substringAfter('=', "") }
            return query["code"]?.takeIf { it.isNotEmpty() && query["state"] == state }
        }
    }

    /** The activity's URL callback: current attempt only, its own page's state, one claim. True when it consumed the address. */
    private fun urlCallback(attempts: SignInAttempts<FakePage>, attempt: SignInAttempt<FakePage>, address: String, claims: MutableList<String>): Boolean {
        val code = attempts.readCode(attempt) { page -> page.codeInUrl(address) } ?: return false
        if (attempts.claim(attempt)) claims += code
        return true
    }

    @Test fun duplicateClaimsOnOneAttemptTakeTheCodeOnce() {
        val attempts = SignInAttempts<FakePage>()
        val attempt = attempts.begin("ea", FakePage("s1"))
        val claims = mutableListOf<String>()
        assertTrue(urlCallback(attempts, attempt, "qrc:/done?code=A&state=s1", claims))
        assertTrue(urlCallback(attempts, attempt, "qrc:/done?code=A&state=s1", claims))
        assertFalse(attempts.claim(attempt))
        assertEquals(listOf("A"), claims)
        assertFalse(urlCallback(attempts, attempt, "qrc:/done?code=A&state=other", claims))
    }

    @Test fun retryReplacesTheAttemptAndStaleOldCallbacksAreRejected() {
        val attempts = SignInAttempts<FakePage>()
        val old = attempts.begin("ea", FakePage("old"))
        val claims = mutableListOf<String>()
        assertTrue(urlCallback(attempts, old, "qrc:/done?code=A&state=old", claims))
        assertTrue(attempts.fail(old))
        val fresh = attempts.retry("ea") { FakePage("new") }!!
        assertNotEquals(old.id, fresh.id)
        assertTrue(attempts.isCurrent(fresh))
        // The old page's late callbacks: URL, a second claim, completion either way.
        assertFalse(urlCallback(attempts, old, "qrc:/done?code=B&state=old", claims))
        assertFalse(urlCallback(attempts, old, "qrc:/done?code=C&state=new", claims))
        assertFalse(attempts.accepts(old))
        assertFalse(attempts.claim(old))
        assertFalse(attempts.succeed(old))
        assertFalse(attempts.fail(old))
        assertFalse(attempts.isCurrent(old))
        // The new page takes only its own state, once.
        assertFalse(urlCallback(attempts, fresh, "qrc:/done?code=D&state=old", claims))
        assertTrue(urlCallback(attempts, fresh, "qrc:/done?code=C&state=new", claims))
        assertTrue(urlCallback(attempts, fresh, "qrc:/done?code=C&state=new", claims))
        assertEquals(listOf("A", "C"), claims)
        assertTrue(attempts.succeed(fresh))
        assertFalse(attempts.succeed(fresh))
    }

    @Test fun retryIsOnlyForAFailedAttemptOfTheSameStore() {
        val attempts = SignInAttempts<FakePage>()
        var made = 0
        val first = attempts.begin("gog", FakePage("s1"))
        assertNull(attempts.retry("gog") { made++; FakePage("s2") })
        assertTrue(attempts.claim(first))
        assertNull(attempts.retry("gog") { made++; FakePage("s2") })
        assertTrue(attempts.fail(first))
        assertNull(attempts.retry("epic") { made++; FakePage("s2") })
        assertEquals(0, made)
        val second = attempts.retry("gog") { made++; FakePage("s2") }
        assertNotNull(second)
        assertEquals(1, made)
        assertEquals("gog", second!!.storeId)
        assertNull(attempts.retry("gog") { made++; FakePage("s3") })
        assertEquals(1, made)
    }

    @Test fun noFreshAttemptNeverReusesTheOldOneTimeState() {
        val attempts = SignInAttempts<FakePage>()
        val old = attempts.begin("epic", FakePage("old"))
        assertTrue(attempts.claim(old))
        assertTrue(attempts.fail(old))
        assertNull(attempts.retry("epic") { null })
        assertTrue(attempts.isCurrent(old))
        assertFalse(attempts.accepts(old))
        assertFalse(attempts.claim(old))
        val fresh = attempts.retry("epic") { FakePage("new") }
        assertNotNull(fresh)
        assertFalse(attempts.isCurrent(old))
    }

    @Test fun retireSilencesEveryCallbackAndBlocksRetry() {
        val attempts = SignInAttempts<FakePage>()
        val open = attempts.begin("ea", FakePage("s1"))
        attempts.retire()
        assertFalse(attempts.isCurrent(open))
        assertFalse(attempts.claim(open))
        assertNull(attempts.retry("ea") { FakePage("s2") })
        val claimed = attempts.begin("ea", FakePage("s3"))
        assertTrue(attempts.claim(claimed))
        attempts.retire()
        assertFalse(attempts.succeed(claimed))
        assertFalse(attempts.fail(claimed))
        assertNull(attempts.retry("ea") { FakePage("s4") })
    }
}
