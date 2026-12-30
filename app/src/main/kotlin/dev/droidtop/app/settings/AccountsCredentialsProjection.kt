package dev.droidtop.app.settings

import dev.droidtop.lib.plugins.ui.AdmittedOwners
import dev.droidtop.lib.plugins.ui.LoginAction
import dev.droidtop.lib.plugins.ui.LoginDeclaration
import dev.droidtop.lib.plugins.ui.LoginFacetParse
import dev.droidtop.lib.plugins.ui.LoginFacetV1
import dev.droidtop.lib.plugins.ui.LoginMethod
import dev.droidtop.lib.plugins.ui.LoginOwner
import dev.droidtop.lib.plugins.ui.LoginProjection
import dev.droidtop.lib.plugins.ui.LoginRecord
import dev.droidtop.lib.plugins.ui.LoginState
import dev.droidtop.library.stores.StoreSignInKind
import dev.droidtop.pluginhost.GrantState

/** Safe account presentation from native host facts; no Android UI or credential access. */
internal object AccountsCredentialsProjection {
    private const val BUILT_IN_CONNECTION = "store"
    private const val PLUGIN_CONNECTION = "site"
    private const val MAX_NAME = 40

    /** What the host knows of one store, with no secret in it. [pluginId] is set for a plugin's store. */
    data class StoreFact(
        val key: String,
        val label: String,
        val signInKind: StoreSignInKind?,
        val signedIn: Boolean,
        val accountName: String?,
        val pluginId: String? = null,
    )

    /** What the host knows of one installed plugin's site account: from its installed record and the vault, never its claims. */
    data class PluginFact(
        val pluginId: String,
        val label: String,
        val archiveDigest: String,
        val approvedKeySha256: String,
        val approved: Boolean,
        val runnable: Boolean,
        val hasSession: Boolean,
        val grant: GrantState?,
    )

    // ---- projection (pure) ----

    /** One built-in account per store the host has, in order; a plugin's store is the plugin's account, not listed here. */
    fun builtIns(stores: List<StoreFact>): List<LoginRecord> =
        stores.filter { it.pluginId == null }.mapNotNull { store ->
            val owner = runCatching { LoginOwner.BuiltIn(store.key) }.getOrNull() ?: return@mapNotNull null
            val state = when {
                store.signInKind == null -> LoginState.UNAVAILABLE
                store.signedIn -> LoginState.SIGNED_IN
                else -> LoginState.SIGNED_OUT
            }
            LoginRecord(
                owner = owner,
                connectionId = BUILT_IN_CONNECTION,
                providerDisplayName = clean(store.label, store.key),
                accountDisplay = store.accountName?.takeIf { state == LoginState.SIGNED_IN }?.let { clean(it, "") }?.takeIf { it.isNotEmpty() },
                state = state,
                methods = methodsOf(store.key, store.signInKind),
                actions = when (state) {
                    LoginState.SIGNED_IN -> setOf(LoginAction.SIGN_OUT, LoginAction.MANAGE)
                    LoginState.SIGNED_OUT -> setOf(LoginAction.SIGN_IN, LoginAction.MANAGE)
                    else -> emptySet()
                },
            )
        }.let { records ->
            LoginProjection.admit(emptyList(), records, AdmittedOwners(records.map { (it.owner as LoginOwner.BuiltIn).id }.toSet(), emptyMap())).records
        }

    /**
     * One account per approved plugin that has a site account, whatever number of stores it provides. The owner's
     * generation is the installed record's digest and approved key, so a changed or re-approved plugin is a new owner.
     */
    fun plugins(facts: List<PluginFact>, declarations: List<LoginDeclaration> = emptyList()): List<LoginRecord> =
        facts.filter { it.approved && it.grant != null && it.archiveDigest.matches(Regex("[A-Fa-f0-9]{64}")) }
            .mapNotNull { fact ->
                val owner = runCatching { LoginOwner.Plugin(fact.pluginId, generation(fact.archiveDigest, fact.approvedKeySha256)) }.getOrNull() ?: return@mapNotNull null
                val canSignIn = fact.runnable && fact.grant == GrantState.GRANTED && fact.approvedKeySha256.matches(Regex("[A-Fa-f0-9]{64}"))
                val state = when {
                    fact.hasSession && canSignIn -> LoginState.SIGNED_IN
                    fact.hasSession -> LoginState.NEEDS_RECONNECT
                    canSignIn -> LoginState.SIGNED_OUT
                    else -> LoginState.UNAVAILABLE
                }
                LoginRecord(
                    owner = owner,
                    connectionId = PLUGIN_CONNECTION,
                    providerDisplayName = clean(fact.label, fact.pluginId),
                    // The plugin may tell a name for the account; that is its claim, so it is not shown here.
                    accountDisplay = null,
                    state = state,
                    // Native visible sign-in uses the actual verified site origin; plugin declarations cannot invent this capability.
                    methods = setOf(LoginMethod.HOST_WEB_FORM, LoginMethod.OS_PASSWORD_AUTOFILL),
                    actions = buildSet {
                        if (state == LoginState.SIGNED_OUT) add(LoginAction.SIGN_IN)
                        // Forgetting what the host kept is the owner's, whatever the permission says now.
                        if (fact.hasSession) add(LoginAction.SIGN_OUT)
                        add(LoginAction.MANAGE)
                    },
                )
            }.let { records ->
                val live = records.map { it.owner as LoginOwner.Plugin }.groupBy { it.id }
                    .mapNotNull { (id, owners) -> owners.distinct().singleOrNull()?.let { id to it.generation } }.toMap()
                // Existing manifest-defined web.session is a host adapter. Keep management visible for legacy
                // plugins. New Login declarations are admitted by the same model, with no new credential record.
                val facetIdsByOwner = declarations.groupBy({ it.owner }, { it.facet.id })
                    .mapValues { (_, ids) -> ids.toSet() }
                val legacy = records.map { it.owner as LoginOwner.Plugin }.distinct().mapNotNull { owner ->
                    // The host's adapter is not a plugin declaration. Give its projection an unused facet ID
                    // for this exact owner and generation, without reserving any ID in the plugin's namespace.
                    val used = facetIdsByOwner[owner].orEmpty()
                    // N occupied IDs cannot exhaust N+1 distinct candidates.
                    val facetId = (0..used.size).asSequence()
                        .map { if (it == 0) "host-site" else "host-site-$it" }
                        .first { it !in used }
                    val parsed = LoginFacetV1.parse(mapOf(
                        "id" to facetId, "kind" to "login", "v" to 1, "subject" to mapOf("type" to "plugin"),
                        "targets" to listOf("accounts.credentials"), "connection" to PLUGIN_CONNECTION,
                    )) as? LoginFacetParse.Accepted ?: return@mapNotNull null
                    LoginDeclaration(owner, parsed.facet)
                }
                LoginProjection.admit(legacy + declarations, records, AdmittedOwners(emptySet(), live)).records
            }

    /** The owner generation of an installed plugin record: its archive digest and approved key, both public. */
    fun generation(archiveDigest: String, approvedKeySha256: String): String =
        archiveDigest.trim().lowercase() + ":" + approvedKeySha256.trim().lowercase()

    /** How each kind of store sign-in is done, as the host's own screens do it. No passkey is claimed. */
    private fun methodsOf(key: String, kind: StoreSignInKind?): Set<LoginMethod> = when (kind) {
        StoreSignInKind.API_KEY -> setOf(LoginMethod.HOST_API_KEY)
        StoreSignInKind.WEB_PAGE -> setOf(LoginMethod.HOST_WEB_FORM, LoginMethod.OS_PASSWORD_AUTOFILL)
        StoreSignInKind.ACCOUNT -> setOf(LoginMethod.OS_PASSWORD_AUTOFILL) + if (key == "steam") setOf(LoginMethod.APP_APPROVAL) else emptySet()
        null -> emptySet()
    }

    /**
     * A name for a row from text another party may have written: control and direction-changing characters out, runs
     * of space made one, at most [MAX_NAME] characters; [fallback] when nothing is left.
     */
    fun clean(text: String, fallback: String): String {
        val kept = buildString {
            for (c in text) {
                val format = Character.getType(c) == Character.FORMAT.toInt()
                if (Character.isISOControl(c) || format || c in '\u2028'..'\u2029') append(' ') else append(c)
            }
        }.trim().replace(Regex("\\s+"), " ")
        return kept.take(MAX_NAME).trim().ifEmpty { fallback.take(MAX_NAME) }
    }

}
