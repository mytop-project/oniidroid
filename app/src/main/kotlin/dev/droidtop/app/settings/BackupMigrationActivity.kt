package dev.droidtop.app.settings

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FilterInputStream

/** Private source confirmation, reached only through the provider's immutable one-shot PendingIntent. */
class MigrationApprovalActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.data?.schemeSpecificPart
        val request = id?.let(MigrationApproval::find)
        if (request == null) {
            finish()
            return
        }
        val source = MigrationPeer.label(packageName)
        val destination = MigrationPeer.label(request.peer)
        val contents = if (request.credentials) "Includes exportable credentials." else "Excludes credentials."
        fun finishRequest(allow: Boolean) {
            val approved = allow && runCatching { MigrationPeer.verify(this, request.peer) }.isSuccess
            if (MigrationApproval.decide(request.id, approved)) setResult(RESULT_OK)
            finish()
        }
        AlertDialog.Builder(this)
            .setTitle("Approve this migration transfer?")
            .setMessage("From $source (${packageName}) to $destination (${request.peer}). $contents")
            .setNegativeButton(android.R.string.cancel) { _, _ -> finishRequest(false) }
            .setOnCancelListener { finishRequest(false) }
            .setPositiveButton(android.R.string.ok) { _, _ -> finishRequest(true) }
            .show()
    }
}

/** A user starts the receiving side in Settings. No exported endpoint can apply a restore. */
class BackupMigrationActivity : ComponentActivity() {
    private var requestId: String? = null
    private var credentials = false
    private val peer by lazy { MigrationPeer.other(packageName) }
    private val approve = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val id = requestId.also { requestId = null }
        if (result.resultCode != RESULT_OK || id == null) finish() else receive(id)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestId = savedInstanceState?.getString("request")
        credentials = savedInstanceState?.getBoolean("credentials") == true
        if (requestId != null) return
        AlertDialog.Builder(this)
            .setTitle("Import from ${MigrationPeer.label(peer)}?")
            .setMultiChoiceItems(arrayOf("Include exportable credentials"), booleanArrayOf(credentials)) { _, _, checked ->
                credentials = checked
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .setPositiveButton(android.R.string.ok) { _, _ -> request() }
            .show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("request", requestId)
        outState.putBoolean("credentials", credentials)
        super.onSaveInstanceState(outState)
    }

    @Suppress("DEPRECATION")
    private fun request() {
        lifecycleScope.launch {
            val response = withContext(Dispatchers.IO) {
                runCatching {
                    MigrationPeer.verify(applicationContext, peer)
                    contentResolver.call(MigrationPeer.uri(peer), "request", null, Bundle().apply {
                        putBoolean("credentials", credentials)
                    })
                }.getOrNull()
            }
            val consent = response?.getParcelable<PendingIntent>("consent")
            val id = response?.getString("id")
            if (consent == null || consent.creatorPackage != peer || id == null) {
                showResult("Migration is unavailable. Check that the other app has the signed migration bridge.")
                return@launch
            }
            requestId = id
            runCatching { approve.launch(IntentSenderRequest.Builder(consent.intentSender).build()) }
                .onFailure { showResult("Couldn’t open the migration approval.") }
        }
    }

    private fun receive(id: String) {
        lifecycleScope.launch {
            val restored = withContext(Dispatchers.IO) {
                runCatching {
                    MigrationPeer.verify(applicationContext, peer)
                    val uri = MigrationPeer.uri(peer).buildUpon().appendPath(id).build()
                    val fd = requireNotNull(contentResolver.openFileDescriptor(uri, "r"))
                    ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
                        DroidtopWideSettings.restoreMigration(applicationContext, object : FilterInputStream(input) {
                            override fun close() = Unit
                        }, credentials) {
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (input.read(buffer) != -1) { /* Check the reliable pipe at EOF. */ }
                            fd.checkError()
                        }
                    }
                }.isSuccess
            }
            showResult(if (restored) "Restart the app to apply the imported library." else "Couldn’t import the backup. Start a new transfer and approve it again.")
        }
    }

    private fun showResult(message: String) {
        AlertDialog.Builder(this).setMessage(message)
            .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }
}
