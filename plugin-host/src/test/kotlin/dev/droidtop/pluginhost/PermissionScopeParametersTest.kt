package dev.droidtop.pluginhost

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionScopeParametersTest {
    @Test fun `object field order has no permission meaning and unknown changes ask`() {
        assertTrue(PermissionScopeParameters.sameOrNarrower("custom.read", """{"scope":"a","future":1}""", """{"future":1,"scope":"a"}"""))
        assertFalse(PermissionScopeParameters.sameOrNarrower("custom.read", """{"scope":"a"}""", """{"scope":"b"}"""))
        assertFalse(PermissionScopeParameters.sameOrNarrower("custom.read", "{bad", "{}"))
    }

    @Test fun `domain scope only preserves exact subset using the broker normalization`() {
        val old = """{"domains":["API.Example.com", "*.cdn.example"]}"""
        assertTrue(PermissionScopeParameters.sameOrNarrower("net.domains", old, """{"domains":["api.example.com"]}"""))
        assertFalse(PermissionScopeParameters.sameOrNarrower("net.domains", old, """{"domains":["api.example.com", "more.example"]}"""))
        assertFalse(PermissionScopeParameters.sameOrNarrower("net.domains", old, """{"domains":["cdn.example"]}"""))
        assertTrue(PermissionScopeParameters.sameOrNarrower("web.session", """{"domains":["*.Example.com"]}""", """{"domains":["example.com"]}"""))
        assertFalse(PermissionScopeParameters.sameOrNarrower("web.session", """{"domains":["example.com"]}""", """{"domains":["example.com", "other.example"]}"""))
    }

    @Test fun `file app and package lists keep only proven narrower access`() {
        assertTrue(PermissionScopeParameters.sameOrNarrower("files.shared.read", """{"paths":["Games/One","Games/Two"]}""", """{"paths":["/Games/One/"]}"""))
        assertFalse(PermissionScopeParameters.sameOrNarrower("files.shared.read", """{"paths":["Games/One"]}""", """{"paths":["Games"]}"""))
        assertFalse(PermissionScopeParameters.sameOrNarrower("windows.control", """{"apps":["app.one"]}""", "{}"))
        assertTrue(PermissionScopeParameters.sameOrNarrower("windows.read", """{"apps":["app.one","app.two"]}""", """{"apps":["app.one"]}"""))
        assertFalse(PermissionScopeParameters.sameOrNarrower("apps.intents.out", """{"packages":["one"]}""", """{"packages":["one"],"scope":"any"}"""))
        assertFalse(PermissionScopeParameters.sameOrNarrower("apps.check", """{"packages":["one"]}""", """{"packages":["*"]}"""))
        assertFalse(PermissionScopeParameters.sameOrNarrower("apps.check", """{"packages":["one"]}""", """{"packages":[1]}"""))
    }
}
