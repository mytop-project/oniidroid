package dev.droidtop.pluginhost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoginSessionEpochsTest {
    @Test fun forgottenSessionCannotBeRestoredByLateDialog() {
        val epochs = LoginSessionEpochs()
        val opening = epochs.begin("one")
        assertEquals("removed", epochs.forget("one") { "removed" })
        assertNull(epochs.commit("one", opening) { error("stale login wrote a session") })
        val later = epochs.begin("one")
        assertEquals("current", epochs.commit("one", later) { "current" })
    }

    @Test fun newSignInOnlyInvalidatesSameOwner() {
        val epochs = LoginSessionEpochs()
        val a = epochs.begin("a")
        val b = epochs.begin("b")
        val a2 = epochs.begin("a")
        assertNull(epochs.commit("a", a) { error("old dialog restored state") })
        assertEquals("b", epochs.commit("b", b) { "b" })
        assertEquals("a", epochs.commit("a", a2) { "a" })
    }

    @Test fun routineRenewalDoesNotReviveClearedCredentials() {
        val epochs = LoginSessionEpochs()
        val renewal = epochs.current("site")
        assertEquals("forgot", epochs.forget("site") { "forgot" })
        assertNull(epochs.commit("site", renewal) { error("stale renewal wrote cookies") })
    }
}
