package dev.droidtop.app.update

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The last Droidtop's way to OniiDroid (docs/SPEC.md, "Moving to OniiDroid"; the owner, 2026-12-12: "pop it in the
 * droidtop updater and swap over"). OniiDroid is another app (its own app ID), so Droidtop can't update into it:
 * Install OniiDroid fetches OniiDroid's newest build from OniiDroid's own update list, through the same download
 * runner as a self-update, and asks Android to install it beside Droidtop. Android always asks. The person's data
 * then moves in OniiDroid, through Import from the other installation, which this Droidtop approves; nothing here
 * opens or applies a transfer.
 */
internal object OniiDroidHandoff {
    /** Fetches and installs OniiDroid, and returns the line to report. Only a Droidtop offers this. */
    suspend fun installAndAwait(context: Context, onStatus: (String) -> Unit): String {
        check(AppSelfUpdate.isDroidtop(context)) { "Only Droidtop installs OniiDroid" }
        onStatus("Checking OniiDroid's releases")
        val info = try {
            withContext(Dispatchers.IO) { AppSelfUpdate.fetchOniiDroid(context) }
        } catch (error: Exception) {
            return "Couldn't find an OniiDroid build: " + (error.message ?: error.javaClass.simpleName)
        }
        return try {
            AppSelfUpdate.requireInstallAllowed(context)
            when (val found = withContext(Dispatchers.IO) { UpdateDownload.find(context, info, oniiDroid = true) }) {
                is UpdateDownload.Found.Ready -> {
                    val session = AppSelfUpdate.installOniiDroid(context, found.apk, info.versionName, info.apkSha256)
                    onStatus("Waiting for you to confirm the install in Android's installer")
                    withContext(Dispatchers.IO) { AppSelfUpdate.awaitOutcome(session, INSTALL_WAIT_MS) }
                        ?: "Waiting for you to confirm the install in Android's installer"
                }
                is UpdateDownload.Found.Downloading -> UpdateDownload.await(found.jobId, onStatus)
                UpdateDownload.Found.Missing -> {
                    onStatus("Downloading OniiDroid ${info.versionName}")
                    UpdateDownload.download(context, info, onStatus, oniiDroid = true)
                }
            }
        } catch (error: Exception) {
            "Couldn't install OniiDroid: " + (error.message ?: error.javaClass.simpleName)
        }
    }

    /** Opens OniiDroid, once it is installed. */
    fun open(context: Context) {
        val launch = context.packageManager.getLaunchIntentForPackage(AppSelfUpdate.NEW_PACKAGE) ?: return
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private const val INSTALL_WAIT_MS = 10 * 60 * 1000L
}
