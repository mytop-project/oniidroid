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

    @Suppress("DEPRECATION")
    fun verify(context: Context, peer: String) {
        val own = context.packageName
        val pm = context.packageManager
        fun signers(pkg: String) =
            if (Build.VERSION.SDK_INT >= 28) {
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners.orEmpty().toSet()
            } else {
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures.orEmpty().toSet()
            }
        check(peer == other(own)) { "Unexpected migration peer" }
        val ownSigners = signers(own)
        check(ownSigners.isNotEmpty() && ownSigners == signers(peer)) { "Migration signer differs" }
        val provider = pm.resolveContentProvider(authority(peer), 0)
        check(provider != null && provider.packageName == peer && provider.name == MigrationTransferProvider::class.java.name) {
            "Migration provider unavailable"
        }
    }
}

internal class MigrationApprovalStore(private val now: () -> Long) {
    data class Request(val id: String, val uid: Int, val peer: String, val credentials: Boolean, val expiresAt: Long)

    private var pending: Request? = null
    private var approved = false

    @Synchronized
    fun begin(uid: Int, peer: String, credentials: Boolean): Request {
        val request = Request(UUID.randomUUID().toString(), uid, peer, credentials, now() + 120_000L)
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

class MigrationTransferProvider : ContentProvider() {
    override fun onCreate() = true

    private fun caller(): Pair<Int, String> {
        val app = requireNotNull(context)
        app.enforceCallingPermission("${app.packageName}.migration", "Migration permission required")
        val uid = Binder.getCallingUid()
        val peer = MigrationPeer.other(app.packageName)
        check(app.packageManager.getPackagesForUid(uid)?.toSet() == setOf(peer)) { "Unexpected migration caller" }
        MigrationPeer.verify(app, peer)
        return uid to peer
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val (uid, peer) = caller()
        require(method == "request") { "Unknown migration operation" }
        val app = requireNotNull(context)
        val request = migrationApproval.begin(uid, peer, extras?.getBoolean("credentials") == true)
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
