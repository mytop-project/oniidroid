package dev.droidtop.app.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A same-signed migration caller can request one interactive archive operation. */
class BackupMigrationActivity : ComponentActivity() {
    private var archive: android.net.Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val caller = callingPackage
        val action = intent.action
        if (caller == null || caller !in MIGRATION_PACKAGES ||
            packageManager.checkSignatures(caller, packageName) != PackageManager.SIGNATURE_MATCH ||
            (action != EXPORT && action != RESTORE)
        ) {
            finish()
            return
        }
        archive = savedInstanceState?.getString(ARCHIVE)?.let(android.net.Uri::parse)
        if (archive != null) {
            confirmRestore()
        } else if (savedInstanceState == null) {
            val export = action == EXPORT
            val picker = Intent(if (export) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip")
            if (export) picker.putExtra(Intent.EXTRA_TITLE, "droidtop-migration.zip")
            runCatching { startActivityForResult(picker, PICK_ARCHIVE) }.onFailure { finish() }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        archive?.let { outState.putString(ARCHIVE, it.toString()) }
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Uses the Android document picker result.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_ARCHIVE) return
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri?.scheme != "content") {
            finish()
            return
        }
        if (intent.action == EXPORT) {
            transfer { DroidtopWideSettings.exportMigration(applicationContext, uri) }
        } else {
            archive = uri
            confirmRestore()
        }
    }

    private fun confirmRestore() {
        val uri = requireNotNull(archive)
        AlertDialog.Builder(this)
            .setTitle("Restore library and settings?")
            .setMessage("This replaces library data in this installation. Keep the legacy app and your backup until you verify the move.")
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                archive = null
                transfer { DroidtopWideSettings.restoreMigration(applicationContext, uri) }
            }
            .show()
    }

    private fun transfer(run: () -> Unit) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(run) }
            if (result.isSuccess) {
                setResult(Activity.RESULT_OK)
                if (intent.action == EXPORT) {
                    finish()
                    return@launch
                }
            }
            AlertDialog.Builder(this@BackupMigrationActivity)
                .setMessage(if (result.isSuccess) "Restart OniiDroid to apply the restored library."
                    else "Backup transfer failed. Check the selected file and try again.")
                .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
                .setOnCancelListener { finish() }
                .show()
        }
    }

    companion object {
        const val EXPORT = "dev.droidtop.app.action.EXPORT_MIGRATION_BACKUP"
        const val RESTORE = "dev.droidtop.app.action.RESTORE_MIGRATION_BACKUP"
        private const val ARCHIVE = "picked_archive"
        private const val PICK_ARCHIVE = 1
        private val MIGRATION_PACKAGES = setOf("dev.droidtop.app", "com.oniimediaworks.oniidroid")
    }
}
