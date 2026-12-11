package dev.droidtop.app.settings

import android.app.PendingIntent
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import java.io.FileNotFoundException
import java.io.FilterOutputStream
import java.util.UUID
import java.util.concurrent.Executors

internal object MigrationPeer {
    private const val LEGACY = "dev.droidtop.app"
    private const val NEW = "com.oniimediaworks.oniidroid"

    fun other(packageName: String): String = when (packageName) {
        LEGACY -> NEW
        NEW -> LEGACY
        else -> error("Unsupported migration package")
    }

    fun label(packageName: String): String = if (packageName == LEGACY) "Droidtop" else "OniiDroid"
    fun authority(packageName: String) = "$packageName.migration"
    fun uri(packageName: String): Uri = Uri.Builder().scheme("content").authority(authority(packageName)).build()

    /** The different-key bridge's own authority: a second, normally disabled provider ([DifferentKeyMigrationProvider]). */
    fun differentKeyAuthority(packageName: String) = "$packageName.migration.differentkey"
    fun differentKeyUri(packageName: String): Uri =
        Uri.Builder().scheme("content").authority(differentKeyAuthority(packageName)).build()

    @Suppress("DEPRECATION")
    private fun signers(pm: PackageManager, pkg: String): Set<android.content.pm.Signature> =
        if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners.orEmpty().toSet()
        } else {
            pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures.orEmpty().toSet()
        }

    /**
     * The two apps share a signer: the same current signing certificates, or (Android 9 and later) one app's signing
     * lineage vouches for the other's certificate, as APK key rotation leaves it. Either way Android itself
     * recognises them as one signer.
     */
    fun sharesSigner(context: Context, peer: String): Boolean {
        val pm = context.packageManager
        val own = signers(pm, context.packageName)
        val theirs = signers(pm, peer)
        if (own.isNotEmpty() && own == theirs) return true
        if (Build.VERSION.SDK_INT < 28) return false
        return theirs.any { pm.hasSigningCertificate(context.packageName, it.toByteArray(), PackageManager.CERT_INPUT_RAW_X509) } ||
            own.any { pm.hasSigningCertificate(peer, it.toByteArray(), PackageManager.CERT_INPUT_RAW_X509) }
    }

    /** The SHA-256 of [pkg]'s signing certificates, as colon-separated hex, for a person to compare. */
    fun keyFingerprint(context: Context, pkg: String): String =
        signers(context.packageManager, pkg).joinToString(" + ") { signature ->
            java.security.MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                .joinToString(":") { "%02X".format(it) }
        }.ifEmpty { "none" }

    /**
     * Every check but the key: [peer] is the other one of the two known apps, and its migration provider is that
     * app's own ([providerClass] at [authority]).
     */
    private fun verifyIdentity(context: Context, peer: String, authority: String, providerClass: String) {
        val pm = context.packageManager
        check(peer == other(context.packageName)) { "Unexpected migration peer" }
        val provider = pm.resolveContentProvider(authority, 0)
        check(provider != null && provider.packageName == peer && provider.name == providerClass) {
            "Migration provider unavailable"
        }
    }

    fun verify(context: Context, peer: String) {
        verifyIdentity(context, peer, authority(peer), MigrationTransferProvider::class.java.name)
        check(sharesSigner(context, peer)) { "Migration signer differs" }
    }

    /**
     * The different-key path (owner, 2026-12-11): the same checks as [verify] but the signer. Only reached when the
     * signer check has already failed and the person confirmed the red warnings on both apps.
     */
    fun verifyDifferentKey(context: Context, peer: String) {
        verifyIdentity(context, peer, differentKeyAuthority(peer), DifferentKeyMigrationProvider::class.java.name)
    }

    /** The receiving side's check of the sender for the different-key path, without resolving a provider. */
    fun isKnownPeer(context: Context, peer: String): Boolean =
        peer == other(context.packageName) &&
            runCatching { context.packageManager.getPackageInfo(peer, 0) }.isSuccess
}

internal class MigrationApprovalStore(private val now: () -> Long) {
    data class Request(
        val id: String,
        val uid: Int,
        val peer: String,
        val credentials: Boolean,
        val expiresAt: Long,
        val differentKey: Boolean = false,
    )

    private var pending: Request? = null
    private var approved = false

    @Synchronized
    fun begin(uid: Int, peer: String, credentials: Boolean, differentKey: Boolean = false): Request {
        val request = Request(UUID.randomUUID().toString(), uid, peer, credentials, now() + 120_000L, differentKey)
        pending = request
        approved = false
        return request
    }

    @Synchronized
    fun find(id: String): Request? = pending?.takeIf { it.id == id && now() < it.expiresAt }

    @Synchronized
    fun decide(id: String, allow: Boolean): Boolean {
        if (find(id) == null || approved) return false
        approved = allow
        if (!allow) pending = null
        return allow
    }

    @Synchronized
    fun consume(id: String, uid: Int, peer: String): Request? {
        val request = find(id)?.takeIf { approved && it.uid == uid && it.peer == peer } ?: return null
        approved = false
        pending = null
        return request
    }
}

internal val migrationApproval = MigrationApprovalStore(SystemClock::elapsedRealtime)

open class MigrationTransferProvider : ContentProvider() {
    override fun onCreate() = true

    /** Who is calling: the other app, holding this app's signature permission and sharing its signer. */
    protected open fun caller(): Pair<Int, String> {
        val app = requireNotNull(context)
        app.enforceCallingPermission("${app.packageName}.migration", "Migration permission required")
        val uid = Binder.getCallingUid()
        val peer = MigrationPeer.other(app.packageName)
        check(app.packageManager.getPackagesForUid(uid)?.toSet() == setOf(peer)) { "Unexpected migration caller" }
        MigrationPeer.verify(app, peer)
        return uid to peer
    }

    /** Opens a request; the different-key provider checks the person's code first. */
    protected open fun begin(uid: Int, peer: String, extras: Bundle?): MigrationApprovalStore.Request =
        migrationApproval.begin(uid, peer, extras?.getBoolean("credentials") == true)

    /** After a stream was handed out. */
    protected open fun streamed() = Unit

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val (uid, peer) = caller()
        require(method == "request") { "Unknown migration operation" }
        val app = requireNotNull(context)
        val request = begin(uid, peer, extras)
        val target = Intent(app, MigrationApprovalActivity::class.java)
            .setData(Uri.parse("migration-approval:${request.id}"))
        val consent = PendingIntent.getActivity(app, 0, target, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
        return Bundle().apply {
            putString("id", request.id)
            putParcelable("consent", consent)
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val (uid, peer) = caller()
        val id = uri.pathSegments.singleOrNull()
        if (mode != "r" || id == null) throw FileNotFoundException("Invalid migration stream")
        val slot = streamSlot.tryAcquire()
        if (!slot) throw FileNotFoundException("A migration is already streaming")
        val request = migrationApproval.consume(id, uid, peer)
        if (request == null) {
            streamSlot.release()
            throw FileNotFoundException("Migration approval is missing, expired, or already used")
        }
        val app = requireNotNull(context).applicationContext
        val pipe = try {
            ParcelFileDescriptor.createReliablePipe()
        } catch (failure: Exception) {
            streamSlot.release()
            throw failure
        }
        streamed()
        writer.execute {
            val output = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
            try {
                DroidtopWideSettings.exportMigration(app, object : FilterOutputStream(output) {
                    override fun write(bytes: ByteArray, offset: Int, length: Int) = output.write(bytes, offset, length)
                    override fun close() = flush()
                }, request.credentials)
                output.close()
            } catch (_: Exception) {
                runCatching { pipe[1].closeWithError("Migration export failed") }
            } finally {
                runCatching { output.close() }
                streamSlot.release()
            }
        }
        return pipe[0]
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    companion object {
        private val streamSlot = java.util.concurrent.Semaphore(1)
        private val writer = Executors.newSingleThreadExecutor()
    }
}

/**
 * The emergency different-key bridge (owner, 2026-12-11: an "allow different key" option "in case an agent nukes my
 * keys again"; "It presents a big warning box with scary bright red letters that makes you confirm multiple times
 * before allowing an app with a different key to accept the transfer"). Disabled in the manifest and enabled only
 * while [DifferentKeyMigration] is on, so with the option off there is no endpoint at all. With no signature
 * permission to lean on, the caller must be the other known app by its UID, the option must be on and unexpired, and
 * the request must carry the code this app is showing; three wrong codes turn the option off. Every request still
 * goes through [MigrationApprovalActivity], which warns again. One stream turns the option off.
 */
class DifferentKeyMigrationProvider : MigrationTransferProvider() {
    override fun caller(): Pair<Int, String> {
        val app = requireNotNull(context)
        check(DifferentKeyMigration.isOn(app)) { "Different-key migration is off" }
        val uid = Binder.getCallingUid()
        val peer = MigrationPeer.other(app.packageName)
        check(app.packageManager.getPackagesForUid(uid)?.toSet() == setOf(peer)) { "Unexpected migration caller" }
        check(MigrationPeer.isKnownPeer(app, peer)) { "Unexpected migration peer" }
        return uid to peer
    }

    override fun begin(uid: Int, peer: String, extras: Bundle?): MigrationApprovalStore.Request {
        val app = requireNotNull(context)
        check(DifferentKeyMigration.checkCode(app, extras?.getString("code").orEmpty())) { "Wrong or expired code" }
        val credentials = extras?.getBoolean("credentials") == true && DifferentKeyMigration.allowsCredentials(app)
        return migrationApproval.begin(uid, peer, credentials, differentKey = true)
    }

    override fun streamed() = DifferentKeyMigration.turnOff(requireNotNull(context))
}
