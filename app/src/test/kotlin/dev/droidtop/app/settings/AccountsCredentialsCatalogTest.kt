package dev.droidtop.app.settings

import dev.droidtop.app.settings.AccountsCredentialsProjection.PluginFact
import dev.droidtop.app.settings.AccountsCredentialsProjection.StoreFact
import dev.droidtop.lib.plugins.ui.LoginAction
import dev.droidtop.lib.plugins.ui.LoginDeclaration
import dev.droidtop.lib.plugins.ui.LoginFacetParse
import dev.droidtop.lib.plugins.ui.LoginFacetV1
import dev.droidtop.lib.plugins.ui.LoginMethod
import dev.droidtop.lib.plugins.ui.LoginOwner
import dev.droidtop.lib.plugins.ui.LoginState
import dev.droidtop.library.stores.StoreSignInKind
import dev.droidtop.pluginhost.GrantState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the Accounts list says, projected from host facts only (no Android context, no secret in any record). */
class AccountsCredentialsCatalogTest {

    private fun store(
        key: String,
        kind: StoreSignInKind? = StoreSignInKind.WEB_PAGE,
        signedIn: Boolean = false,
        name: String? = null,
        pluginId: String? = null,
    ) = StoreFact(key, key.replaceFirstChar { it.uppercase() }, kind, signedIn, name, pluginId)

    private fun plugin(
        id: String = "site.plugin",
        label: String = "Site plugin",
        digest: String = "A".repeat(64),
        key: String = "B".repeat(64),
        approved: Boolean = true,
        runnable: Boolean = true,
        session: Boolean = false,
        grant: GrantState? = GrantState.GRANTED,
    ) = PluginFact(id, label, digest, key, approved, runnable, session, grant)

    @Test
    fun `a built-in store is a built-in owner and its sign-in methods are the ones its screen has`() {
        val records = AccountsCredentialsProjection.builtIns(
            listOf(
                store("steam", StoreSignInKind.ACCOUNT, signedIn = true, name = "gabe"),
                store("gog", StoreSignInKind.WEB_PAGE),
                store("itch", StoreSignInKind.API_KEY),
            ),
        )
        assertEquals(listOf("steam", "gog", "itch"), records.map { (it.owner as LoginOwner.BuiltIn).id })
        val steam = records[0]
        assertEquals(LoginState.SIGNED_IN, steam.state)
        assertEquals("gabe", steam.accountDisplay)
        assertEquals(setOf(LoginAction.SIGN_OUT, LoginAction.MANAGE), steam.actions)
        assertTrue(LoginMethod.APP_APPROVAL in steam.methods)
        assertFalse(LoginMethod.APP_APPROVAL in AccountsCredentialsProjection.builtIns(listOf(store("legacy", StoreSignInKind.ACCOUNT))).single().methods)
        assertEquals(setOf(LoginAction.SIGN_IN, LoginAction.MANAGE), records[1].actions)
        assertEquals(setOf(LoginMethod.HOST_API_KEY), records[2].methods)
    }

    @Test
    fun `plugin site account advertises native password manager but not a passkey`() {
        val record = AccountsCredentialsProjection.plugins(listOf(plugin())).single()
        assertTrue(LoginMethod.OS_PASSWORD_AUTOFILL in record.methods)
        assertFalse(LoginMethod.BROWSER_PASSKEY in record.methods)
    }

    @Test
    fun `no record claims a native passkey`() {
        val all = AccountsCredentialsProjection.builtIns(StoreSignInKind.entries.map { store("s_$it", it) }) +
            AccountsCredentialsProjection.plugins(listOf(plugin()))
        assertTrue(all.none { LoginMethod.BROWSER_PASSKEY in it.methods })
    }

    @Test
    fun `a signed-out store shows no account name`() {
        val record = AccountsCredentialsProjection.builtIns(listOf(store("epic", signedIn = false, name = "left over"))).single()
        assertNull(record.accountDisplay)
        assertEquals(LoginState.SIGNED_OUT, record.state)
    }

    @Test
    fun `a store this build cannot sign in to is unavailable with nothing to do`() {
        val record = AccountsCredentialsProjection.builtIns(listOf(store("legacy", kind = null))).single()
        assertEquals(LoginState.UNAVAILABLE, record.state)
        assertTrue(record.actions.isEmpty())
    }

    @Test
    fun `stores a plugin provides are the plugin's account and are not listed twice`() {
        val stores = listOf(
            store("steam", StoreSignInKind.ACCOUNT),
            store("plug_a", pluginId = "site.plugin"),
            store("plug_b", pluginId = "site.plugin"),
        )
        assertEquals(listOf("steam"), AccountsCredentialsProjection.builtIns(stores).map { (it.owner as LoginOwner.BuiltIn).id })
        // Two facts of one plugin (one per store it provides) are one account.
        val plugins = AccountsCredentialsProjection.plugins(listOf(plugin(), plugin()))
        assertEquals(1, plugins.size)
    }

    @Test
    fun `a plugin's owner is its id with the installed record's digest and approved key`() {
        val record = AccountsCredentialsProjection.plugins(listOf(plugin(digest = "AB".repeat(32), key = "CD".repeat(32)))).single()
        val owner = record.owner as LoginOwner.Plugin
        assertEquals("site.plugin", owner.id)
        assertEquals("ab".repeat(32) + ":" + "cd".repeat(32), owner.generation)
        // A re-approved or updated plugin is a different owner.
        val updated = AccountsCredentialsProjection.plugins(listOf(plugin(digest = "EF".repeat(32)))).single().owner as LoginOwner.Plugin
        assertFalse(owner == updated)
    }

    @Test
    fun `a plugin's claimed account name is not shown`() {
        assertNull(AccountsCredentialsProjection.plugins(listOf(plugin(session = true))).single().accountDisplay)
    }

    @Test
    fun `an unapproved plugin, or one with no site account or no installed identity, is not listed`() {
        val facts = listOf(
            plugin(id = "pending", approved = false),
            plugin(id = "no.account", grant = null),
            plugin(id = "no.digest", digest = " "),
            plugin(id = "no.key", key = ""),
            plugin(id = "good"),
        )
        assertEquals(listOf("no.key", "good"), AccountsCredentialsProjection.plugins(facts).map { (it.owner as LoginOwner.Plugin).id })
        assertFalse(LoginAction.SIGN_IN in AccountsCredentialsProjection.plugins(listOf(plugin(id = "no.key", key = ""))).single().actions)
    }

    @Test
    fun `signing in is offered only while the permission is granted and the plugin can run`() {
        val granted = AccountsCredentialsProjection.plugins(listOf(plugin())).single()
        assertEquals(LoginState.SIGNED_OUT, granted.state)
        assertTrue(LoginAction.SIGN_IN in granted.actions)
        for (grant in listOf(GrantState.ASK, GrantState.DENIED)) {
            val blocked = AccountsCredentialsProjection.plugins(listOf(plugin(grant = grant))).single()
            assertEquals(LoginState.UNAVAILABLE, blocked.state)
            assertFalse(LoginAction.SIGN_IN in blocked.actions)
            assertTrue(LoginAction.MANAGE in blocked.actions)
        }
        val off = AccountsCredentialsProjection.plugins(listOf(plugin(runnable = false))).single()
        assertFalse(LoginAction.SIGN_IN in off.actions)
    }

    @Test
    fun `signing out of a kept session stays available when the permission is blocked or the plugin is off`() {
        for (fact in listOf(plugin(session = true, grant = GrantState.DENIED), plugin(session = true, grant = GrantState.ASK), plugin(session = true, runnable = false))) {
            val record = AccountsCredentialsProjection.plugins(listOf(fact)).single()
            assertEquals(LoginState.NEEDS_RECONNECT, record.state)
            assertTrue(LoginAction.SIGN_OUT in record.actions)
            assertFalse(LoginAction.SIGN_IN in record.actions)
            assertFalse(LoginAction.RECONNECT in record.actions)
        }
    }

    private fun ownerOf(id: String) = LoginOwner.Plugin(
        id,
        AccountsCredentialsProjection.generation("A".repeat(64), "B".repeat(64)),
    )

    private fun declare(pluginId: String, facetId: String, connection: String) = LoginDeclaration(
        ownerOf(pluginId),
        (LoginFacetV1.parse(mapOf(
            "id" to facetId, "kind" to "login", "v" to 1, "subject" to mapOf("type" to "plugin"),
            "targets" to listOf("accounts.credentials"), "connection" to connection,
        )) as LoginFacetParse.Accepted).facet,
    )

    @Test
    fun `declarations occupying host-site and host-site-1 do not hide a retained site session`() {
        val records = AccountsCredentialsProjection.plugins(
            listOf(plugin(id = "plug.a", session = true, grant = GrantState.DENIED)),
            listOf(
                declare("plug.a", "host-site", "other"),
                declare("plug.a", "host-site-1", "another"),
            ),
        )
        assertEquals("the host account remains visible", 1, records.size)
        val record = records.single()
        assertEquals(ownerOf("plug.a"), record.owner)
        assertEquals("site", record.connectionId)
        assertEquals(LoginState.NEEDS_RECONNECT, record.state)
        assertEquals(setOf(LoginAction.SIGN_OUT, LoginAction.MANAGE), record.actions)
        assertFalse(LoginAction.SIGN_IN in record.actions)
    }

    @Test
    fun `non-colliding declarations and declarations without a host fact stay normal`() {
        val records = AccountsCredentialsProjection.plugins(
            listOf(
                plugin(id = "plug.a", session = true, grant = GrantState.DENIED),
                plugin(id = "plug.b"),
            ),
            listOf(
                declare("plug.a", "host-site", "other"),
                declare("plug.a", "host-site-1", "another"),
                declare("plug.b", "site-login", "site"),
                declare("plug.c", "host-site", "site"), // no host fact for plug.c
            ),
        )
        assertEquals(listOf("plug.a", "plug.b"), records.map { (it.owner as LoginOwner.Plugin).id })
        assertTrue(records.all { it.connectionId == "site" })
        assertEquals(setOf(LoginAction.SIGN_OUT, LoginAction.MANAGE), records[0].actions)
        assertEquals(LoginState.SIGNED_OUT, records[1].state)
        assertEquals(setOf(LoginAction.SIGN_IN, LoginAction.MANAGE), records[1].actions)
    }

    @Test
    fun `names from outside lose control and direction characters and stay within the budget`() {
        assertEquals("Evil Site", AccountsCredentialsProjection.clean("Evil‮ \u0000 Site", "x"))
        assertEquals("x", AccountsCredentialsProjection.clean(" ​\n ", "x"))
        assertEquals(40, AccountsCredentialsProjection.clean("a".repeat(100), "x").length)
        val record = AccountsCredentialsProjection.plugins(listOf(plugin(label = "Name‮gnp\n" + "z".repeat(80)))).single()
        assertTrue(record.providerDisplayName.length <= 40)
        assertFalse(record.providerDisplayName.any { it == '‮' || it == '\n' })
    }

    @Test fun conflictingHostAccountRecordsAreNotSilentlyCollapsed() {
        assertTrue(AccountsCredentialsProjection.builtIns(listOf(store("steam"), store("steam", signedIn = true))).isEmpty())
        assertTrue(AccountsCredentialsProjection.plugins(listOf(plugin(), plugin(session = true))).isEmpty())
        assertTrue(AccountsCredentialsProjection.plugins(listOf(plugin(), plugin(digest = "C".repeat(64)))).isEmpty())
    }
}
