package dev.droidtop.app.apps

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import dev.droidtop.net.peer.AgentNative
import dev.droidtop.net.peer.Computer
import dev.droidtop.net.peer.Computers
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * Android apps following the person between paired devices (mytop-project/tracker#1012, convergence step C2;
 * mytop-sync docs/APPS.md). OniiDroid sends one of its installed apps to a paired computer (Lavender, Lilac or any
 * computer whose agent takes apps), which asks its person before anything is sent; and it fetches the apps a
 * computer offers it, asking here first and then through Android's own installer.
 *
 * Only the app travels from OniiDroid: Android does not let one app read or write another app's data, and handheld
 * features never need root (AGENTS.md, "Non-root first"). An offer from a computer that carries data installs the app
 * and leaves the data behind, said on the screen (docs/SPEC.md 7o-apps).
 *
 * Every call here blocks on the network: run it on Dispatchers.IO.
 */
object AppTransfer {
    private const val TAG = "AppTransfer"
    const val CHANNEL_ID = "app_offers"
    private const val PREFS = "app_offers"
    private const val KEY_SEEN = "seen"

    /** An app installed here that can be sent. */
    data class Installed(val packageName: String, val label: String, val versionName: String?, val versionCode: Long, val bytes: Long, val icon: Drawable?)

    /** An offer a computer keeps for this device, as its JSON and the computer it came from. */
    data class Offer(val computer: Computer, val json: JSONObject) {
        val id: String get() = json.optString("id")
        val label: String get() = json.optString("label")
        val packageName: String get() = json.optString("package")
        val versionName: String? get() = json.optString("version_name").takeIf { json.has("version_name") && it.isNotBlank() }
        val withData: Boolean get() = json.optBoolean("with_data")
        val bytes: Long get() = json.optJSONArray("files")?.let { a -> (0 until a.length()).sumOf { a.optJSONObject(it)?.optLong("size") ?: 0L } } ?: 0L
        val splits: Boolean get() = json.optJSONArray("files")?.let { a -> (0 until a.length()).any { a.optJSONObject(it)?.optString("path")?.startsWith("split_") == true } } ?: false
        val signer: String? get() = json.optJSONArray("signers")?.optString(0)?.takeIf { it.length == 64 }
    }

    /** What happened to an offer, in words to show. */
    data class Result(val done: Boolean, val line: String)

    /** The apps a person installed here (not system apps), by name. */
    fun installedApps(context: Context): List<Installed> {
        val pm = context.packageManager
        return pm.getInstalledApplications(0)
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 && it.packageName != context.packageName && File(it.sourceDir).canRead() }
            .mapNotNull { info ->
                val pkg = runCatching { pm.getPackageInfo(info.packageName, 0) }.getOrNull() ?: return@mapNotNull null
                val bytes = File(info.sourceDir).length() + (info.splitSourceDirs?.sumOf { File(it).length() } ?: 0L)
                Installed(info.packageName, pm.getApplicationLabel(info).toString(), pkg.versionName, versionCode(pkg), bytes, runCatching { pm.getApplicationIcon(info) }.getOrNull())
            }
            .sortedBy { it.label.lowercase() }
    }

    @Suppress("DEPRECATION")
    private fun versionCode(pkg: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) pkg.longVersionCode else pkg.versionCode.toLong()

    /** The SHA-256 of each signing certificate of [packageName], as Android reports them. */
    @Suppress("DEPRECATION")
    private fun signers(pm: PackageManager, packageName: String): List<String> {
        val certs = if (Build.VERSION.SDK_INT >= 28) {
            val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return emptyList()
            if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory?.takeLast(1)?.toTypedArray() ?: emptyArray()
        } else {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures ?: emptyArray()
        }
        val sha = MessageDigest.getInstance("SHA-256")
        return certs.map { sig -> sha.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) } }
    }

    /** The native ABIs the APK carries (`lib/<abi>/` entries). */
    private fun abis(apk: File): List<String> = runCatching {
        ZipFile(apk).use { zip -> zip.entries().asSequence().mapNotNull { e -> e.name.split('/').takeIf { it.size >= 3 && it[0] == "lib" }?.get(1) }.toSortedSet().toList() }
    }.getOrDefault(emptyList())

    /**
     * Offers [packageName] to [computer] and, once its person accepts, sends it. Blocks until the offer ends: up to
     * half an hour waiting for an answer. Creating [cancel] withdraws it. [progress] is a file the native side
     * writes `{"done": n, "total": n}` into while the files go.
     */
    fun send(context: Context, computer: Computer, packageName: String, cancel: File, progress: File): Result {
        val pm = context.packageManager
        val info = runCatching { pm.getApplicationInfo(packageName, 0) }.getOrNull() ?: return Result(false, "That app is no longer installed.")
        val pkg = pm.getPackageInfo(packageName, 0)
        val label = pm.getApplicationLabel(info).toString()
        val apks = JSONArray().put(JSONObject().put("name", "base.apk").put("path", info.sourceDir))
        info.splitSourceDirs?.forEachIndexed { i, path ->
            val name = info.splitNames?.getOrNull(i)?.replace(Regex("[^A-Za-z0-9_.-]"), "_") ?: "part$i"
            apks.put(JSONObject().put("name", "split_$name.apk").put("path", path))
        }
        val dir = File(context.cacheDir, "app-send/${System.nanoTime()}")
        val args = JSONObject()
            .put("package", packageName)
            .put("label", label)
            .put("version_name", pkg.versionName ?: "")
            .put("version_code", versionCode(pkg))
            .put("signers", JSONArray(signers(pm, packageName)))
            .put("abis", JSONArray(abis(File(info.sourceDir))))
            .put("apks", apks)
            .put("dir", dir.path)
            .put("cancel", cancel.path)
            .put("progress", progress.path)
        val reply = Computers.call(context, computer, "app_send", args)
        dir.deleteRecursively()
        AgentNative.failure(reply)?.let { return Result(false, "$label was not sent: $it") }
        if (reply.optString("result") == "agent_too_old") return Result(false, "${computer.name} does not take apps yet: update its agent.")
        val state = reply.optJSONObject("state") ?: JSONObject()
        return when (state.optString("state")) {
            "installed" -> Result(true, "$label is installed on ${computer.name}.")
            "declined" -> Result(true, "${computer.name} declined $label.")
            "expired" -> Result(true, "Nobody answered on ${computer.name} in time.")
            "withdrawn" -> Result(true, "You withdrew $label.")
            "failed" -> Result(true, "$label was not installed on ${computer.name}: ${state.optString("message")}")
            else -> Result(false, "${computer.name} answered something OniiDroid does not know.")
        }
    }

    /** The offers [computer] keeps for this device. */
    fun offers(context: Context, computer: Computer): List<Offer> {
        val reply = Computers.call(context, computer, "app_offers")
        if (AgentNative.failure(reply) != null) return emptyList()
        val a = reply.optJSONArray("offers") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Offer(computer, it) }
    }

    /** Asks [computer] for offers and shows each new one as a notification; called after a sync with it. */
    fun checkOffers(context: Context, computer: Computer) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = prefs.getStringSet(KEY_SEEN, emptySet()).orEmpty()
        val fresh = runCatching { offers(context, computer) }.getOrDefault(emptyList()).filter { it.id !in seen }
        if (fresh.isEmpty()) return
        fresh.forEach { notify(context, it) }
        prefs.edit().putStringSet(KEY_SEEN, (seen + fresh.map { it.id }).toList().takeLast(200).toSet()).apply()
    }

    private fun notify(context: Context, offer: Offer) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Apps from your devices", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = Intent(context, ReceiveAppActivity::class.java)
            .putExtra(ReceiveAppActivity.EXTRA_COMPUTER, offer.computer.id)
            .putExtra(ReceiveAppActivity.EXTRA_OFFER, offer.json.toString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(context, offer.id.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("${offer.computer.name} wants to send you ${offer.label}")
            .setContentText("Open to see it and choose whether to install it.")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(offer.id.hashCode(), notification) }.onFailure { Log.w(TAG, "could not show the offer of ${offer.label}", it) }
    }

    /**
     * Fetches [offer]'s files and hands the APK to Android's installer, which asks again; tells the computer how it
     * ended. Blocks until Android answers, up to ten minutes.
     */
    fun install(context: Context, offer: Offer, progress: File): Result {
        if (offer.splits) {
            done(context, offer, JSONObject().put("outcome", "failed").put("message", "OniiDroid cannot install an app that comes in several parts yet"))
            return Result(true, "${offer.label} comes in several parts, which OniiDroid cannot install yet.")
        }
        val dir = File(context.cacheDir, "app-receive")
        val fetched = Computers.call(context, offer.computer, "app_fetch", JSONObject().put("offer", offer.json).put("dir", dir.path).put("progress", progress.path))
        AgentNative.failure(fetched)?.let { return Result(false, "${offer.label} could not be fetched: $it") }
        val folder = File(fetched.optString("folder"))
        val apk = File(folder, "base.apk")
        val outcome = try {
            val session = ApkInstaller.commit(context, apk, offer.packageName, offer.label, silent = false, requestOwnership = false)
            ApkInstaller.awaitOutcome(session, 10 * 60 * 1000L)
        } catch (e: Exception) {
            "failed: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            folder.deleteRecursively()
        }
        val installed = runCatching { context.packageManager.getPackageInfo(offer.packageName, 0) }.getOrNull()?.let { versionCode(it) == offer.json.optLong("version_code") } == true
        val dataLine = if (offer.withData) " Its data stayed on ${offer.computer.name}: Android needs root to restore it." else ""
        return if (installed) {
            done(context, offer, JSONObject().put("outcome", "installed"))
            Result(true, "${offer.label} is installed.$dataLine")
        } else {
            val why = outcome ?: "Android did not answer"
            done(context, offer, JSONObject().put("outcome", "failed").put("message", why))
            Result(true, "${offer.label} was not installed: $why")
        }
    }

    /** Tells the computer the person declined [offer]. */
    fun decline(context: Context, offer: Offer) {
        done(context, offer, JSONObject().put("outcome", "declined"))
    }

    private fun done(context: Context, offer: Offer, outcome: JSONObject) {
        val reply = Computers.call(context, offer.computer, "app_done", JSONObject().put("id", offer.id).put("outcome", outcome))
        AgentNative.failure(reply)?.let { Log.w(TAG, "could not tell ${offer.computer.name} how ${offer.label} ended: $it") }
    }

    /** A size in words. */
    fun size(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
        else -> "${(bytes + 1023) / 1024} KB"
    }
}
