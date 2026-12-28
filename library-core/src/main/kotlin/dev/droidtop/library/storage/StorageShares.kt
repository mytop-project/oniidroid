package dev.droidtop.library.storage

import android.content.Context
import dev.droidtop.library.credentials.CredentialStore
import dev.droidtop.net.DownloadPolicy
import dev.droidtop.net.NetworkClass
import dev.droidtop.net.peer.AgentNative
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * One of the person's own network shares or cloud storages (docs/SPEC.md "Network and cloud storage",
 * mytop-project/tracker#573). droidtop reaches it through mytop-net's share client in its native library. The
 * password is never here: it is in the [CredentialStore] vault under [passwordKey].
 *
 * [trusted] is the person's answer to "Do you trust this share?" (owner, 2026-11-05: "That depends on their
 * contents, I suppose, and if the user trusts the share. Encryption should probably be toggleable"). On a trusted
 * share droidtop writes plain files; on one that is not, everything droidtop writes there is sealed.
 */
data class StorageShare(
    val id: String,
    val name: String,
    val kind: String,
    val url: String,
    val user: String,
    val allowPlainHttp: Boolean,
    val trusted: Boolean,
    val state: String = StorageShares.NOT_TESTED,
    /** The share's own words for the last failure, shown under the state. */
    val stateDetail: String? = null,
    val testedAtMs: Long = 0,
    /** S3: the bucket, its region, and the folder inside it the share starts at. [url] is the service's address. */
    val bucket: String = "",
    val region: String = "",
    val folder: String = "",
    /** S3: address the bucket as `<bucket>.<server>` (AWS's way) instead of `<server>/<bucket>` (most others). */
    val bucketInHost: Boolean = false,
    /** SFTP and SMB: the port when it isn't the kind's own (22, 445); 0 for that. [url] is the server's name. */
    val port: Int = 0,
    /** SMB: the share's name on the server (`\\server\<share>`), and the sign-in's domain or workgroup. */
    val shareName: String = "",
    val domain: String = "",
    /** SMB: insist on SMB 3 encryption. */
    val requireEncryption: Boolean = false,
    /** SFTP: the server key's SHA-256 fingerprint the person accepted. Empty until they do. */
    val hostKey: String = "",
    /** SFTP: the key the server showed at the last Test when it wasn't the accepted one, waiting for the person. */
    val offeredHostKey: String = "",
    /** When a Test last connected, in ms since the epoch; 0 when it never has. Shown while the share can't be reached. */
    val lastConnectedMs: Long = 0,
    /** Rotated when the destination/account changes. Legacy records have the original key until their first change. */
    val credentialEpoch: String = "",
    /** Only a test of this exact target or explicit first SSH-key approval sets this. */
    val credentialTargetVerified: Boolean = false,
) {
    val passwordKey: String get() = if (credentialEpoch.isBlank()) "droidtop_share_${id}_password"
        else "droidtop_share_${id}_${credentialEpoch}_password"

    /** Exact destination and account, not its display name or last observed status. */
    internal fun credentialTarget(): ShareCredentialTarget = ShareCredentialTarget(
        kind, url, port, user, domain, shareName, bucket, bucketInHost, allowPlainHttp, requireEncryption, hostKey,
    )

    internal fun sameCredential(other: StorageShare): Boolean =
        id == other.id && credentialEpoch == other.credentialEpoch && credentialTarget() == other.credentialTarget()

    internal fun sameRoute(other: StorageShare): Boolean =
        sameCredential(other) && folder == other.folder && region == other.region && trusted == other.trusted

    /** Existing, independently verified encrypted destination; no automatic offer for arbitrary or plaintext hosts. */
    fun canUsePasswordManager(): Boolean = credentialTargetVerified && user.isNotBlank() && when (kind) {
        StorageShares.SFTP -> hostKey.startsWith("SHA256:") && offeredHostKey.isBlank()
        StorageShares.SMB -> requireEncryption && lastConnectedMs > 0
        StorageShares.WEBDAV -> !allowPlainHttp && ShareCredentialTarget.isHttps(url) && lastConnectedMs > 0
        else -> false
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("kind", kind).put("url", url).put("user", user)
        .put("allow_plain_http", allowPlainHttp).put("trusted", trusted)
        .put("state", state).put("state_detail", stateDetail).put("tested_at", testedAtMs)
        .put("bucket", bucket).put("region", region).put("folder", folder).put("bucket_in_host", bucketInHost)
        .put("port", port).put("share_name", shareName).put("domain", domain).put("require_encryption", requireEncryption)
        .put("host_key", hostKey).put("offered_host_key", offeredHostKey).put("last_connected", lastConnectedMs)
        .put("credential_epoch", credentialEpoch).put("credential_target_verified", credentialTargetVerified)

    companion object {
        fun fromJson(o: JSONObject): StorageShare? {
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
            val url = o.optString("url").takeIf { it.isNotBlank() } ?: return null
            val epoch = o.optString("credential_epoch")
            if (epoch.isNotBlank() && !epoch.matches(Regex("[0-9a-f]{32}"))) return null
            return StorageShare(
                id = id,
                name = o.optString("name").ifBlank { url },
                kind = o.optString("kind").ifBlank { StorageShares.WEBDAV },
                url = url,
                user = o.optString("user"),
                allowPlainHttp = o.optBoolean("allow_plain_http"),
                // A share whose answer is missing is not trusted: nothing is written there in plain by accident.
                trusted = o.optBoolean("trusted", false),
                state = o.optString("state").ifBlank { StorageShares.NOT_TESTED },
                stateDetail = o.optString("state_detail").takeIf { it.isNotBlank() && it != "null" },
                testedAtMs = o.optLong("tested_at"),
                bucket = o.optString("bucket"),
                region = o.optString("region"),
                folder = o.optString("folder"),
                bucketInHost = o.optBoolean("bucket_in_host"),
                port = o.optInt("port"),
                shareName = o.optString("share_name"),
                domain = o.optString("domain"),
                requireEncryption = o.optBoolean("require_encryption"),
                hostKey = o.optString("host_key"),
                offeredHostKey = o.optString("offered_host_key"),
                lastConnectedMs = o.optLong("last_connected"),
                credentialEpoch = epoch,
                credentialTargetVerified = o.optBoolean("credential_target_verified", false),
            )
        }
    }
}

/**
 * The person's shares (Settings > Accounts and sources > "Network and cloud storage"). Preferences and the
 * vault: never on the main thread. A share is added only by the person, with an address and sign-in they type,
 * and nothing is read from or written to it until they press Test or turn on something that uses it.
 */
object StorageShares {
    private const val PREFS = "droidtop_storage_shares"
    private const val KEY = "shares"

    const val WEBDAV = "webdav"
    const val S3 = "s3"
    const val SFTP = "sftp"
    const val SMB = "smb"

    const val NOT_TESTED = "not_tested"
    const val CONNECTED = "connected"
    const val UNREACHABLE = "unreachable"
    const val SIGN_IN_REFUSED = "sign_in_refused"
    const val NOT_ENCRYPTED = "not_encrypted"
    const val BAD_ADDRESS = "bad_address"
    const val REFUSED = "refused"
    const val HOST_KEY_UNKNOWN = "host_key_unknown"
    const val HOST_KEY_CHANGED = "host_key_changed"
    const val NOT_FOUND = "not_found"
    const val NO_NETWORK = "no_network"

    /** The words for a share's state, as its row's value. */
    fun stateLabel(state: String): String = when (state) {
        CONNECTED -> "Connected"
        UNREACHABLE -> "Can't reach it"
        SIGN_IN_REFUSED -> "Sign-in refused"
        NOT_ENCRYPTED -> "Not encrypted"
        BAD_ADDRESS -> "Address not valid"
        REFUSED -> "Refused"
        HOST_KEY_UNKNOWN -> "Check the server's key"
        HOST_KEY_CHANGED -> "Server's key changed"
        NOT_FOUND -> "Folder not there"
        NO_NETWORK -> "No network"
        else -> "Not tested"
    }

    fun all(context: Context): List<StorageShare> = read(context)

    fun get(context: Context, id: String): StorageShare? = read(context).firstOrNull { it.id == id }

    sealed interface Added {
        data class Share(val share: StorageShare) : Added
        data class Refused(val reason: String) : Added
    }

    /**
     * Why [url] can't be a share's address, or null when it can (pure, so it is unit tested). The address must be
     * https, or http when the person allowed unencrypted for this share, and must carry no user, password, query
     * or fragment: a sign-in goes in its own fields, never in an address that logs and history keep.
     */
    fun addressProblem(url: String, allowPlainHttp: Boolean): String? {
        val trimmed = url.trim()
        val scheme = trimmed.substringBefore("://", missingDelimiterValue = "").lowercase()
        val rest = trimmed.substringAfter("://", missingDelimiterValue = "")
        val host = rest.substringBefore('/')
        return when {
            scheme.isEmpty() || rest.isEmpty() -> "Type the whole address, starting with https://"
            scheme == "http" && !allowPlainHttp -> "That address is not encrypted (http). Use https, or allow unencrypted for this share"
            scheme != "https" && scheme != "http" -> "A WebDAV address starts with https://"
            host.isEmpty() -> "The address has no server name"
            '@' in host -> "Put the user name and password in their own fields, not in the address"
            '?' in rest || '#' in rest -> "The address can't have ? or # in it"
            else -> null
        }
    }

    /** Adds a WebDAV share; its password goes to the vault. */
    @Synchronized
    fun addWebDav(
        context: Context,
        name: String,
        url: String,
        user: String,
        password: String,
        allowPlainHttp: Boolean,
        trusted: Boolean,
    ): Added {
        addressProblem(url, allowPlainHttp)?.let { return Added.Refused(it) }
        val share = StorageShare(
            id = UUID.randomUUID().toString().replace("-", "").take(12),
            credentialEpoch = newCredentialEpoch(),
            name = name.trim().ifBlank { url.trim().substringAfter("://").substringBefore('/') },
            kind = WEBDAV,
            url = url.trim(),
            user = user.trim(),
            allowPlainHttp = allowPlainHttp,
            trusted = trusted,
        )
        if (password.isNotEmpty()) CredentialStore.put(context, share.passwordKey, password)
        write(context, read(context) + share)
        return Added.Share(share)
    }

    /**
     * Adds an S3-compatible share (AWS, Backblaze B2, Wasabi, Cloudflare R2, MinIO, Garage): the service's address, a
     * bucket and the person's own access key, whose secret goes to the vault.
     */
    @Synchronized
    fun addS3(
        context: Context,
        name: String,
        endpoint: String,
        bucket: String,
        region: String,
        accessKey: String,
        secretKey: String,
        folder: String,
        bucketInHost: Boolean,
        allowPlainHttp: Boolean,
        trusted: Boolean,
    ): Added {
        addressProblem(endpoint, allowPlainHttp)?.let { return Added.Refused(it.replace("A WebDAV address", "An S3 address")) }
        bucketProblem(bucket)?.let { return Added.Refused(it) }
        if (accessKey.isBlank() || secretKey.isBlank()) return Added.Refused("Type the access key and its secret")
        val share = StorageShare(
            id = UUID.randomUUID().toString().replace("-", "").take(12),
            credentialEpoch = newCredentialEpoch(),
            name = name.trim().ifBlank { bucket.trim() },
            kind = S3,
            url = endpoint.trim(),
            user = accessKey.trim(),
            allowPlainHttp = allowPlainHttp,
            trusted = trusted,
            bucket = bucket.trim(),
            region = region.trim(),
            folder = folder.trim().trim('/'),
            bucketInHost = bucketInHost,
        )
        CredentialStore.put(context, share.passwordKey, secretKey)
        write(context, read(context) + share)
        return Added.Share(share)
    }

    /**
     * Why [host] can't be an SFTP or SMB server's name, or null when it can. A name or address only: no `https://`,
     * no path, no user name in it (a sign-in goes in its own fields). Pure.
     */
    fun hostProblem(host: String): String? {
        val h = host.trim()
        return when {
            h.isEmpty() -> "Type the server's name or address"
            "://" in h -> "Type the server's name or address only, without ://"
            h.any { it == '/' || it == '\\' || it == ' ' } -> "Type the server's name or address only, without a path"
            '@' in h -> "Put the user name in its own field, not in the server's name"
            else -> null
        }
    }

    /** Adds an SFTP share: an SSH server, the person's own user name and password, and a folder on it. */
    @Synchronized
    fun addSftp(
        context: Context,
        name: String,
        host: String,
        port: Int,
        user: String,
        password: String,
        folder: String,
        trusted: Boolean,
    ): Added {
        hostProblem(host)?.let { return Added.Refused(it) }
        if (user.isBlank()) return Added.Refused("Type your user name on that server")
        if (port !in 0..65535) return Added.Refused("A port is a number up to 65535")
        val share = StorageShare(
            id = UUID.randomUUID().toString().replace("-", "").take(12),
            credentialEpoch = newCredentialEpoch(),
            name = name.trim().ifBlank { host.trim() },
            kind = SFTP,
            url = host.trim(),
            user = user.trim(),
            allowPlainHttp = false,
            trusted = trusted,
            folder = folder.trim().trimEnd('/'),
            port = port,
        )
        if (password.isNotEmpty()) CredentialStore.put(context, share.passwordKey, password)
        write(context, read(context) + share)
        return Added.Share(share)
    }

    /** Adds an SMB share (Windows, Samba, a NAS): the server, the share's name and the person's own sign-in. */
    @Synchronized
    fun addSmb(
        context: Context,
        name: String,
        server: String,
        shareName: String,
        user: String,
        password: String,
        domain: String,
        folder: String,
        requireEncryption: Boolean,
        trusted: Boolean,
    ): Added {
        val cleanServer = server.trim().removePrefix("\\\\").removePrefix("//").substringBefore('\\').substringBefore('/')
        hostProblem(cleanServer)?.let { return Added.Refused(it) }
        val cleanShare = shareName.trim().trim('/', '\\')
        if (cleanShare.isEmpty() || cleanShare.any { it == '/' || it == '\\' }) return Added.Refused("Type the share's name, the part after the server")
        val share = StorageShare(
            id = UUID.randomUUID().toString().replace("-", "").take(12),
            credentialEpoch = newCredentialEpoch(),
            name = name.trim().ifBlank { "$cleanShare on $cleanServer" },
            kind = SMB,
            url = cleanServer,
            user = user.trim(),
            allowPlainHttp = false,
            trusted = trusted,
            folder = folder.trim().trim('/', '\\'),
            shareName = cleanShare,
            domain = domain.trim(),
            requireEncryption = requireEncryption,
        )
        if (password.isNotEmpty()) CredentialStore.put(context, share.passwordKey, password)
        write(context, read(context) + share)
        return Added.Share(share)
    }

    /**
     * Accepts the SFTP server key [id]'s last Test showed: it becomes the pinned key, and the share is tested again
     * with it. The person's own act, after comparing the fingerprint with the server's.
     */
    @Synchronized
    fun acceptHostKey(context: Context, expected: StorageShare): Boolean {
        val current = get(context, expected.id) ?: return false
        if (!current.sameCredential(expected) || current.offeredHostKey.isBlank() || current.offeredHostKey != expected.offeredHostKey) return false
        update(context, expected.id) { it.copy(hostKey = it.offeredHostKey, offeredHostKey = "", state = NOT_TESTED, stateDetail = null, testedAtMs = 0) }
        return true
    }

    /** Why [bucket] can't be an S3 bucket's name, or null when it can (S3's naming rules, loosely). Pure. */
    fun bucketProblem(bucket: String): String? {
        val b = bucket.trim()
        return when {
            b.isEmpty() -> "Type the bucket's name"
            b.length < 3 || b.length > 63 -> "A bucket's name is 3 to 63 characters long"
            !b.all { it.isLowerCase() || it.isDigit() || it == '-' || it == '.' } -> "A bucket's name has only small letters, digits, - and ."
            else -> null
        }
    }

    private fun newCredentialEpoch(): String = UUID.randomUUID().toString().replace("-", "")

    /** A newly chosen destination gets a fresh vault slot; old credentials cannot follow an edited address/account. */
    internal fun rebind(old: StorageShare, requested: StorageShare, epoch: () -> String): StorageShare {
        var new = requested.copy(id = old.id, credentialEpoch = old.credentialEpoch)
        // An SSH fingerprint belongs to that endpoint, not the share id.
        if (old.kind == SFTP && (new.kind != old.kind || new.url != old.url || new.port != old.port)) {
            new = new.copy(hostKey = "", offeredHostKey = "")
        }
        val targetChanged = new.credentialTarget() != old.credentialTarget()
        // The first host-key approval binds the previously entered credential to the explicitly checked same endpoint.
        val firstPin = old.kind == SFTP && old.hostKey.isBlank() && old.offeredHostKey.isNotBlank() &&
            new.hostKey == old.offeredHostKey && new.credentialTarget().copy(hostKey = "") == old.credentialTarget()
        if (targetChanged && !firstPin) new = new.copy(credentialEpoch = epoch(), lastConnectedMs = 0, credentialTargetVerified = false)
        if (firstPin) new = new.copy(credentialTargetVerified = true)
        val reached = targetChanged || new.folder != old.folder || new.region != old.region
        return if (reached) new.copy(state = NOT_TESTED, stateDetail = null, testedAtMs = 0) else new
    }

    /** Changes [id] with [change]; new credential authority is established before any old slot is forgotten. */
    @Synchronized
    fun update(context: Context, id: String, change: (StorageShare) -> StorageShare) {
        var retiredKey: String? = null
        val updated = read(context).map { old ->
            if (old.id != id) return@map old
            rebind(old, change(old), ::newCredentialEpoch).also {
                if (old.passwordKey != it.passwordKey) retiredKey = old.passwordKey
            }
        }
        write(context, updated)
        retiredKey?.let { CredentialStore.put(context, it, "") }
    }

    /** Set only for the exact share the user saw; a delayed field editor cannot update a replacement host. */
    @Synchronized
    fun setPassword(context: Context, expected: StorageShare, password: String): Boolean {
        val current = get(context, expected.id) ?: return false
        if (!current.sameCredential(expected)) return false
        CredentialStore.put(context, current.passwordKey, password)
        update(context, current.id) { it.copy(state = NOT_TESTED, stateDetail = null, testedAtMs = 0) }
        return true
    }

    /** Recheck the immutable editor target before asking the system password manager. */
    @Synchronized
    fun canUsePasswordManager(context: Context, expected: StorageShare): Boolean =
        get(context, expected.id)?.let { it.sameCredential(expected) && it.canUsePasswordManager() } == true

    /** Recheck after the password manager returns. No credential from an obsolete target can be committed. */
    @Synchronized
    fun setPasswordFromManager(context: Context, expected: StorageShare, password: String): Boolean {
        val current = get(context, expected.id) ?: return false
        return current.sameCredential(expected) && current.canUsePasswordManager() && password.isNotEmpty() &&
            setPassword(context, expected, password)
    }

    /** Whether [id] has a password or secret key kept in the vault. Reads the vault: off the main thread. */
    @Synchronized
    fun hasPassword(context: Context, id: String): Boolean {
        val share = get(context, id) ?: return false
        return CredentialStore.get(context, share.passwordKey).isNotEmpty()
    }

    /** Takes [id] off the list and forgets its password. Nothing on the share is touched. */
    @Synchronized
    fun remove(context: Context, id: String) {
        val share = get(context, id) ?: return
        write(context, read(context).filterNot { it.id == id })
        CredentialStore.put(context, share.passwordKey, "")
    }

    /** Read the current route and key under one lock. An obsolete snapshot must not send credentials or files. */
    @Synchronized
    fun nativeArgs(context: Context, share: StorageShare): JSONObject? {
        val current = get(context, share.id) ?: return null
        if (!current.sameRoute(share)) return null
        return nativeArgsFor(current, CredentialStore.get(context, current.passwordKey))
    }

    /** [nativeArgs] with the password or secret given. Pure. */
    fun nativeArgsFor(share: StorageShare, secret: String): JSONObject = when (share.kind) {
        S3 -> JSONObject()
            .put("kind", S3)
            .put("endpoint", share.url)
            .put("bucket", share.bucket)
            .put("region", share.region.ifBlank { "us-east-1" })
            .put("access_key", share.user)
            .put("secret_key", secret)
            .put("folder", share.folder)
            .put("path_style", !share.bucketInHost)
            .put("allow_plain_http", share.allowPlainHttp)
        SFTP -> JSONObject()
            .put("kind", SFTP)
            .put("host", share.url)
            .put("port", if (share.port in 1..65535) share.port else 22)
            .put("user", share.user)
            .put("password", secret)
            .put("folder", share.folder)
            .put("host_key", share.hostKey)
        SMB -> JSONObject()
            .put("kind", SMB)
            .put("server", if (share.port in 1..65535 && share.port != 445) "${share.url}:${share.port}" else share.url)
            .put("share", share.shareName)
            .put("user", share.user)
            .put("password", secret)
            .put("domain", share.domain)
            .put("folder", share.folder)
            .put("require_encryption", share.requireEncryption)
        else -> JSONObject()
            .put("kind", WEBDAV)
            .put("url", share.url)
            .put("user", share.user)
            .put("password", secret)
            .put("allow_plain_http", share.allowPlainHttp)
    }

    /**
     * Asks [share] whether it answers with its sign-in (its top folder is listed), keeps the state, and returns the
     * line to show. Network work: never on the main thread.
     */
    fun test(context: Context, share: StorageShare): String {
        val args = nativeArgs(context, share) ?: return "The share changed. Open it again and test the current address"
        // With no network at all, say so at once rather than wait out the share's timeout.
        if (DownloadPolicy.networkNow(context) == NetworkClass.OFFLINE) {
            update(context, share.id) { if (it.sameRoute(share)) it.copy(state = NO_NETWORK, stateDetail = null, testedAtMs = System.currentTimeMillis()) else it }
            return "No network: connect this device, then press Test"
        }
        val reply = AgentNative.call("remote_test", JSONObject().put("share", args))
        val (state, detail) = outcome(reply)
        val offered = offeredKey(reply)
        val now = System.currentTimeMillis()
        var currentAtResult = false
        update(context, share.id) {
            if (!it.sameRoute(share)) return@update it
            currentAtResult = true
            it.copy(
                state = state,
                stateDetail = detail,
                testedAtMs = now,
                offeredHostKey = offered.orEmpty(),
                lastConnectedMs = if (state == CONNECTED) now else it.lastConnectedMs,
                credentialTargetVerified = if (state == HOST_KEY_CHANGED || state == HOST_KEY_UNKNOWN || state == NOT_ENCRYPTED) false
                    else it.credentialTargetVerified || state == CONNECTED,
            )
        }
        if (!currentAtResult) return "The share changed during the test. Test the current address"
        return when (state) {
            CONNECTED -> "Connected to ${share.name}"
            HOST_KEY_UNKNOWN -> "Check the server's key before accepting it: $offered"
            HOST_KEY_CHANGED -> "The server's key has changed to $offered. Check the server before accepting it"
            else -> "${stateLabel(state)}: ${detail ?: share.name}"
        }
    }

    /** A `remote_test` reply as a state and the share's own words. Pure. */
    fun outcome(reply: JSONObject): Pair<String, String?> = when {
        reply.has("unreachable") -> UNREACHABLE to reply.optString("unreachable")
        reply.has("error") -> when (reply.optString("code")) {
            SIGN_IN_REFUSED -> SIGN_IN_REFUSED
            NOT_ENCRYPTED -> NOT_ENCRYPTED
            BAD_ADDRESS -> BAD_ADDRESS
            HOST_KEY_UNKNOWN -> HOST_KEY_UNKNOWN
            HOST_KEY_CHANGED -> HOST_KEY_CHANGED
            NOT_FOUND -> NOT_FOUND
            else -> REFUSED
        } to reply.optString("error")
        else -> CONNECTED to null
    }

    /**
     * Whether [state] means the share couldn't be reached, as opposed to answering and refusing: then the row says
     * when it last connected, and nothing that uses the share waits on it. Pure.
     */
    fun unreachable(state: String): Boolean = state == UNREACHABLE || state == NO_NETWORK

    /** The SFTP server key a `remote_test` reply showed when it wasn't the accepted one, or null. Pure. */
    fun offeredKey(reply: JSONObject): String? =
        reply.optString("fingerprint").takeIf { it.startsWith("SHA256:") && reply.optString("code").startsWith("host_key_") }

    private fun read(context: Context): List<StorageShare> {
        val text = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return runCatching { parse(text) }.getOrDefault(emptyList())
    }

    /** The stored list. Pure. */
    fun parse(text: String): List<StorageShare> {
        val array = JSONArray(text)
        return (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let(StorageShare::fromJson) }
    }

    private fun write(context: Context, shares: List<StorageShare>) {
        val array = JSONArray().apply { shares.forEach { put(it.toJson()) } }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }
}
