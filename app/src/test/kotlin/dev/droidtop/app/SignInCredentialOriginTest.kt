package dev.droidtop.app

import dev.droidtop.pluginhost.SignInCredentialOrigin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInCredentialOriginTest {
    @Test fun exactHttpsOriginAcceptsPathsAndExplicitDefaultPort() {
        assertTrue(SignInCredentialOrigin.sameOrigin("https://login.example.invalid/start", "https://LOGIN.example.invalid:443/signin?step=2"))
        assertTrue(SignInCredentialOrigin.sameOrigin("https://login.example.invalid:8443", "https://login.example.invalid:8443/account"))
    }

    @Test fun anotherOriginOrDowngradeDoesNotGetCredentialFields() {
        val expected = "https://login.example.invalid/start"
        listOf(
            "http://login.example.invalid/signin",
            "https://login.example.invalid:444/signin",
            "https://sub.login.example.invalid/signin",
            "https://login.example.invalid.attacker.invalid/signin",
            "https://login.example.invalid@attacker.invalid/signin",
            "https://somebody@login.example.invalid/signin",
            "https://login.example.invalid./signin",
            "file:///login.example.invalid",
            "javascript:void(0)",
            "",
            "https://login.example.invalid:99999/signin",
        ).forEach { assertFalse(it, SignInCredentialOrigin.sameOrigin(expected, it)) }
    }

    @Test fun malformedConfiguredOriginNeverGrants() {
        assertFalse(SignInCredentialOrigin.sameOrigin("http://example.invalid/", "http://example.invalid/"))
        assertFalse(SignInCredentialOrigin.sameOrigin("not a URL", "not a URL"))
        assertFalse(SignInCredentialOrigin.sameOrigin("https://user@example.invalid/", "https://example.invalid/"))
    }
}
