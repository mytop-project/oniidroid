package dev.droidtop.pluginhost

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSignInAutofillTest {
    private val start = "https://login.example.invalid/start"
    private val committed = "https://login.example.invalid/form"

    @Test fun explicitCommittedLoginMayUseAutofill() {
        assertTrue(SignInCredentialOrigin.visibleLogin(true, start, committed, committed, false))
    }

    @Test fun checkBrowseAndDownloadAreNotExplicitLogins() {
        assertFalse(SignInCredentialOrigin.visibleLogin(false, start, committed, committed, false))
    }

    @Test fun oldAndFailedPageNeverExposeCredentials() {
        assertFalse(SignInCredentialOrigin.visibleLogin(true, start, committed, null, false))
        assertFalse(SignInCredentialOrigin.visibleLogin(true, start, committed, start, false))
        assertFalse(SignInCredentialOrigin.visibleLogin(true, start, committed, committed, true))
    }

    @Test fun actualDifferentOriginIsNotTheLogin() {
        for (url in listOf("http://login.example.invalid/form", "https://login.example.invalid:8443/form",
            "https://login.example.invalid.other.invalid/form", "https://login.example.invalid@other.invalid/form")) {
            assertFalse(SignInCredentialOrigin.visibleLogin(true, start, url, url, false))
        }
    }
}
