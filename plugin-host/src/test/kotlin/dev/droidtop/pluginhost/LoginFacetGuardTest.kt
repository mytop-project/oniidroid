package dev.droidtop.pluginhost

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginFacetGuardTest {
    private fun raw() = JSONObject().put("id", "site-login").put("kind", "login").put("v", 1)
        .put("subject", JSONObject().put("type", "plugin"))
        .put("targets", JSONArray().put("accounts.credentials")).put("connection", "site")

    @Test fun onlyHostAccountTargetAndDeclaredSiteSessionAreAdmitted() {
        val parsed = Facets.parse(raw())!!
        val body = parsed.body as FacetBody.Login
        assertEquals("site", body.declaration.connection)
        val plugin = FacetGuards.Plugin("fixture", setOf("accounts.credentials"), listOf("example.invalid"), permissions = setOf("web.session"))
        assertEquals(listOf(parsed), FacetGuards.admit(listOf(parsed), "accounts.credentials", plugin))
        assertTrue(FacetGuards.admit(listOf(parsed), "accounts.credentials", plugin.copy(permissions = emptySet())).isEmpty())
        assertTrue(FacetGuards.admit(listOf(parsed), "accounts.credentials", plugin.copy(declaredTargets = emptySet())).isEmpty())
        assertTrue(FacetGuards.admit(listOf(parsed.copy(targets = listOf("plugin.page"))), "plugin.page", plugin.copy(declaredTargets = setOf("plugin.page"))).isEmpty())
    }

    @Test fun loginIsNotAGenericFormAndCannotSupplyStatusOrAction() {
        for (key in listOf("signedIn", "password", "account", "token", "url", "action", "needs")) {
            assertNull(Facets.parse(raw().put(key, "synthetic")))
        }
        assertNull(Facets.parse(raw(), depth = 1))
        assertNull(Facets.parse(raw(), inForm = true))
        assertNull(Facets.parse(raw().put("subject", JSONObject().put("type", "device"))))
        assertNull(FacetViews.node(Facets.parse(raw())!!))
    }
}
