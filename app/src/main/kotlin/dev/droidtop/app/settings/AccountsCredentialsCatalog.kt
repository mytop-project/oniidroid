package dev.droidtop.app.settings

import android.content.Context
import dev.droidtop.app.R
import dev.droidtop.library.settings.words
import dev.droidtop.library.settings.TextBlockItem
import dev.droidtop.lib.plugins.ui.LoginDeclaration
import dev.droidtop.lib.plugins.ui.LoginOwner
import dev.droidtop.lib.plugins.ui.LoginRecord
import dev.droidtop.lib.plugins.ui.LoginState
import dev.droidtop.library.integrations.PluginStoreLibrary
import dev.droidtop.library.integrations.PluginFacets
import dev.droidtop.app.settings.AccountsCredentialsProjection.StoreFact
import dev.droidtop.app.settings.AccountsCredentialsProjection.PluginFact
import dev.droidtop.library.settings.AsyncActionItem
import dev.droidtop.library.settings.CatalogChip
import dev.droidtop.library.settings.CatalogGroup
import dev.droidtop.library.settings.CatalogIcon
import dev.droidtop.library.settings.CatalogItem
import dev.droidtop.library.settings.CatalogScreen
import dev.droidtop.library.settings.NestedScreenItem
import dev.droidtop.library.settings.SettingsScreenRegistry
import dev.droidtop.library.settings.StatusMark
import dev.droidtop.pluginhost.GrantState
import dev.droidtop.pluginhost.PluginRecord
import dev.droidtop.pluginhost.PluginStore
import dev.droidtop.pluginhost.PluginTrustState
import dev.droidtop.pluginhost.PluginWebAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Settings > Accounts' list of sign-ins droidtop itself holds: its built-in store accounts (Steam, Epic, GOG and the
 * rest, which are not plugins) and the site accounts of approved plugins, as [LoginRecord]s the host projects from
 * its own state. One account has one place: this detail page. The stores' pages and a plugin's page link here; none
 * keeps account state of its own, and this keeps none either. Everything is read from [PcStore] (and so
 * [StoreLibraries]), [PluginStore] and [PluginWebAccount]; nothing is stored, and no record holds a secret.
 *
 * A plugin's account is identified by what the host verified: its id and its installed record's archive digest and
 * approved key. What a plugin says about itself (a status, a link) is never shown as a fact. Stores a plugin provides
 * ([PluginStoreLibrary]) share the plugin's one account, so they are listed once, as the plugin.
 *
 * This page never answers the `web.session` permission. Signing in needs it already granted, read again at the
 * moment of each action; otherwise the page points to Permissions. Signing out of what is kept is always allowed.
 */
internal object AccountsCredentialsCatalog {
    /** The detail screen, registered for deep links: the argument is [storeArg] or [pluginArg]. */
    const val DETAIL_SCREEN_ID = "accounts_credentials_detail"

    /**
     * The central Permissions screen, which another change owns. Linked only while it is registered; until then the
     * plugin's own page (where its Permissions are) is the way there.
     */
    const val PERMISSIONS_SCREEN_ID = "permissions"

    fun storeArg(key: String) = "store:$key"
    fun pluginArg(pluginId: String) = "plugin:$pluginId"

    private fun mark(state: LoginState): StatusMark = when (state) {
        LoginState.SIGNED_IN -> StatusMark.SIGNED_IN
        LoginState.SIGNED_OUT -> StatusMark.SIGNED_OUT
        LoginState.NEEDS_RECONNECT, LoginState.UNAVAILABLE -> StatusMark.ATTENTION
    }

    // ---- reading the host ----

    /** Every store's facts. Reads sign-in state: off the main thread. */
    fun storeFacts(context: Context): List<StoreFact> = PcStore.entries.map { store ->
        val own = store.own
        val signedIn = store.signedIn(context)
        StoreFact(
            key = store.key,
            label = store.label,
            signInKind = own?.signInKind,
            signedIn = signedIn,
            accountName = if (signedIn) store.accountName(context) else null,
            pluginId = (own as? PluginStoreLibrary)?.pluginId,
        )
    }

    /** Facts of every installed plugin that declares a site account. Reads the plugin store and vault: off the main thread. */
    fun pluginFacts(context: Context): List<PluginFact> = PluginStore.installed(context).mapNotNull { record -> pluginFact(context, record) }

    private fun pluginFact(context: Context, record: PluginRecord): PluginFact? {
        val account = runCatching { PluginWebAccount.of(context, record) }.getOrNull() ?: return null
        return PluginFact(
            pluginId = record.manifest.id,
            label = record.manifest.label,
            archiveDigest = record.archiveDigest,
            approvedKeySha256 = record.approvedKeySha256,
            approved = record.trust == PluginTrustState.APPROVED,
            runnable = record.runnable(),
            hasSession = account.signedIn,
            grant = account.grant,
        )
    }

    // ---- screens ----

    /** Registers the detail screen so a deep link ([storeArg], [pluginArg]) opens the same page the rows do. */
    fun register() {
        SettingsScreenRegistry.register(
            CatalogScreen(
                id = DETAIL_SCREEN_ID,
                title = words(R.string.accounts_credential_account),
                groups = { emptyList() },
                forDeepLink = { arg -> detailFor(arg) },
                indexGroups = { emptyList() },
            ),
        )
    }

    private fun detailFor(arg: String): CatalogScreen = when {
        arg.startsWith("plugin:") -> pluginDetail(arg.removePrefix("plugin:"))
        else -> storeDetail(arg.removePrefix("store:"))
    }

    /** The central list: built-in accounts, then plugin site accounts. Off the main thread. */
    suspend fun groups(context: Context, resolveFacets: Boolean = true): List<CatalogGroup> = withContext(Dispatchers.IO) {
        val stores = AccountsCredentialsProjection.builtIns(storeFacts(context))
        val facts = pluginFacts(context)
        // Account listing and revocation remain visible without executing a plugin. Ask new declarations through
        // the normal admitted runner only when Accounts opens, not when indexing settings.
        val declarations = if (!resolveFacets) emptyList() else coroutineScope {
            val permits = Semaphore(4)
            PluginStore.installed(context).filter { it.runnable() && PluginFacets.declares(it, dev.droidtop.lib.plugins.ui.LoginFacetV1.TARGET) }
                .map { record -> async {
                    permits.withPermit {
                        val owner = runCatching { LoginOwner.Plugin(record.manifest.id, AccountsCredentialsProjection.generation(record.archiveDigest, record.approvedKeySha256)) }.getOrNull()
                            ?: return@withPermit emptyList<LoginDeclaration>()
                        PluginFacets.loginDeclarations(context, record).map { LoginDeclaration(owner, it) }
                    }
                } }.awaitAll().flatten()
        }
        val plugins = AccountsCredentialsProjection.plugins(facts, declarations)
        listOfNotNull(
            CatalogGroup(
                id = "accounts_credentials_builtin",
                title = words(R.string.accounts_credential_game_stores),
                items = stores.map(::listRow),
            ).takeIf { stores.isNotEmpty() },
            CatalogGroup(
                id = "accounts_credentials_plugins",
                title = words(R.string.accounts_credential_plugin_sites),
                items = plugins.map(::listRow),
            ).takeIf { plugins.isNotEmpty() },
        )
    }

    private fun stateWords(record: LoginRecord): String = when (record.state) {
        LoginState.SIGNED_IN -> record.accountDisplay?.let { words(R.string.accounts_credential_signed_in_as, it) } ?: words(R.string.accounts_credential_signed_in)
        LoginState.SIGNED_OUT -> words(R.string.accounts_credential_signed_out)
        LoginState.NEEDS_RECONNECT, LoginState.UNAVAILABLE -> if (record.owner is LoginOwner.Plugin) words(R.string.accounts_credential_off)
            else words(R.string.accounts_credential_unavailable)
    }

    private fun listRow(record: LoginRecord): CatalogItem {
        val (id, screen) = when (val owner = record.owner) {
            is LoginOwner.BuiltIn -> "accounts_credentials_store_${owner.id}" to storeDetail(owner.id)
            is LoginOwner.Plugin -> "accounts_credentials_plugin_${owner.id}" to pluginDetail(owner.id)
        }
        return NestedScreenItem(
            id = id,
            title = record.providerDisplayName,
            valueLabel = { stateWords(record) },
            statusMark = mark(record.state),
            icon = CatalogIcon.GLOBAL,
            inline = screen,
        )
    }

    /**
     * Where the old pages go: the row on a store's page that leads to this store's account. A plugin's store leads to
     * the plugin's one account.
     */
    fun accountLink(store: PcStore): CatalogItem {
        val pluginId = (store.own as? PluginStoreLibrary)?.pluginId
        return NestedScreenItem(
            id = "store_${store.key}_account_link",
            title = words(R.string.accounts_credential_account),
            inline = if (pluginId != null) pluginDetail(pluginId) else storeDetail(store.key),
            icon = CatalogIcon.GLOBAL,
        )
    }

    /** A plugin page's row for its site account: the same detail page. */
    fun pluginLink(id: String, title: String, pluginId: String, value: String): CatalogItem =
        NestedScreenItem(id = id, title = title, valueLabel = { value }, inline = pluginDetail(pluginId))

    /** A built-in store account's page: its state, and the store's own sign-in and sign-out rows. */
    fun storeDetail(key: String): CatalogScreen {
        val store = PcStore(key)
        return CatalogScreen(
            id = "${DETAIL_SCREEN_ID}_store_$key",
            title = AccountsCredentialsProjection.clean(store.label, key),
            indexGroups = { emptyList() },
            groups = { context ->
                withContext(Dispatchers.IO) {
                    val signedIn = store.signedIn(context)
                    val name = store.accountName(context)?.let { AccountsCredentialsProjection.clean(it, "") }?.takeIf { signedIn && it.isNotEmpty() }
                    val rows = if (store.own == null) {
                        listOf(TextBlockItem(id = "store_${key}_unavailable", text = words(R.string.accounts_credential_unavailable)))
                    } else if (store.own is PluginStoreLibrary) {
                        // Not reached from the rows above; a link made by hand still lands on the plugin's one account.
                        listOf(AccountsCredentialsCatalog.pluginPageRow(store))
                    } else {
                        StoresCatalog.accountRows(context, store)
                    }
                    listOf(
                        CatalogGroup(
                            id = "accounts_credentials_store_${key}_group",
                            title = null,
                            chips = listOf(
                                if (signedIn) CatalogChip(name?.let { words(R.string.accounts_credential_signed_in_as, it) } ?: words(R.string.accounts_credential_signed_in), ok = true) else CatalogChip(words(R.string.accounts_credential_signed_out)),
                            ),
                            items = rows,
                        ),
                    )
                }
            },
        )
    }

    private fun pluginPageRow(store: PcStore): CatalogItem {
        val plugin = store.own as PluginStoreLibrary
        return NestedScreenItem(id = "store_${store.key}_plugin_account", title = words(R.string.accounts_credential_plugin_account), inline = pluginDetail(plugin.pluginId))
    }

    /**
     * A plugin's one site account page. The record is read when the page is drawn; every action then checks that the
     * installed record is still that exact one ([currentPluginRecord]) and, to sign in, that `web.session` is granted
     * now. Nothing here changes a permission.
     */
    fun pluginDetail(pluginId: String): CatalogScreen = CatalogScreen(
        id = "${DETAIL_SCREEN_ID}_plugin_$pluginId",
        title = words(R.string.accounts_credential_plugin_account),
        indexGroups = { emptyList() },
        groups = { context ->
            withContext(Dispatchers.IO) {
                val record = PluginStore.installed(context).firstOrNull { it.manifest.id == pluginId && it.trust == PluginTrustState.APPROVED }
                val account = record?.let { runCatching { PluginWebAccount.of(context, it) }.getOrNull() }
                if (record == null || account == null) {
                    return@withContext listOf(
                        CatalogGroup(
                            id = "accounts_credentials_plugin_${pluginId}_none",
                            title = null,
                            items = listOf(TextBlockItem(id = "accounts_credentials_plugin_${pluginId}_gone", text = words(R.string.accounts_credential_no_site))),
                        ),
                    )
                }
                val label = AccountsCredentialsProjection.clean(record.manifest.label, pluginId)
                val granted = account.grant == GrantState.GRANTED && record.runnable() && record.approvedKeySha256.matches(Regex("[A-Fa-f0-9]{64}"))
                listOf(
                    CatalogGroup(
                        id = "accounts_credentials_plugin_${pluginId}_group",
                        title = label,
                        chips = listOf(if (!granted) CatalogChip(words(R.string.accounts_credential_off)) else if (account.signedIn) CatalogChip(words(R.string.accounts_credential_signed_in), ok = true) else CatalogChip(words(R.string.accounts_credential_signed_out))),
                        items = buildList {
                            if (account.signedIn) {
                                add(
                                    AsyncActionItem(
                                        id = "accounts_credentials_plugin_${pluginId}_sign_out",
                                        title = words(R.string.accounts_credential_sign_out),
                                        subtitle = words(R.string.accounts_credential_forget),
                                        confirmTitle = words(R.string.accounts_credential_sign_out_label, label),
                                        run = { ctx, _ -> AppSettingsCatalogs.signOutFromCentral(ctx, record) },
                                    ),
                                )
                            }
                            if (granted && !account.signedIn) {
                                add(
                                    AsyncActionItem(
                                        id = "accounts_credentials_plugin_${pluginId}_sign_in",
                                        title = words(R.string.accounts_credential_sign_in),
                                        subtitle = words(R.string.accounts_credential_password_boundary),
                                        run = { ctx, _ -> signInChecked(ctx, record, switch = false) },
                                    ),
                                )
                            }
                            if (granted && account.signedIn && account.canSwitch) {
                                add(
                                    AsyncActionItem(
                                        id = "accounts_credentials_plugin_${pluginId}_switch",
                                        title = words(R.string.accounts_credential_switch),
                                        run = { ctx, _ -> signInChecked(ctx, record, switch = true) },
                                    ),
                                )
                            }
                            if (!granted) add(permissionsRow(pluginId, label))
                        },
                    ),
                )
            }
        },
    )

    /** Signs in after the exact record is checked again; the central page never turns the permission on. */
    private suspend fun signInChecked(ctx: Context, record: PluginRecord, switch: Boolean): String {
        val current = withContext(Dispatchers.IO) { currentPluginRecord(ctx, record) }
            ?: return words(R.string.accounts_credential_changed)
        return AppSettingsCatalogs.signInFromRow(ctx, current, switch, strict = true)
    }

    /** Where to answer the sign-in permission: the central Permissions when it exists, else the plugin's page. */
    private fun permissionsRow(pluginId: String, label: String): CatalogItem =
        if (SettingsScreenRegistry.get(PERMISSIONS_SCREEN_ID) != null) {
            NestedScreenItem(
                id = "accounts_credentials_plugin_${pluginId}_permissions",
                title = words(R.string.accounts_credential_off),
                subtitle = words(R.string.accounts_credential_permission, label),
                registryId = PERMISSIONS_SCREEN_ID,
            )
        } else {
            dev.droidtop.library.integrations.AcquireContentSources.pluginPageRow("accounts_credentials_plugin_${pluginId}_permissions", words(R.string.accounts_credential_permission_fallback, label), pluginId)
        }
}
