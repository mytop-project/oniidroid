package dev.droidtop.app.update

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import dev.droidtop.net.DownloadPolicy
import dev.droidtop.net.Http
import dev.droidtop.shared.trust.Sha256
import dev.droidtop.shared.version.ReleaseSelection
import dev.droidtop.app.apps.ApkInstaller

/**
 * droidtop's own update check and self-update (docs/SPEC.md "Releases and
 * updates").
 *
 * What Android actually allows a normally-installed app: it may download a
 * new APK of itself and open a PackageInstaller session for it, and the
 * system asks the user to confirm ("install unknown apps" must be enabled
 * for droidtop the first time). Silent self-replacement exists only where
 * the system itself permits it -- droidtop being its own installer of
 * record, true after the first in-app update, on Android 12+ via
 * UPDATE_PACKAGES_WITHOUT_USER_ACTION -- and otherwise the confirmation
 * dialog appears. Signature continuity is enforced by Android: an APK not
 * signed with the persistent CI key refuses to install over this one.
 *
 * "Is this newer" is answered by versionCode, which CI sets to the number of
 * commits reachable from the built commit (a plain monotonic integer) and
 * publishes with the APK in release-info.json. Testing and Stable are each
 * one moving-pointer release (a fixed tag), read the same way as always: one
 * unauthenticated fetch of that release's release-info.json. Unstable is
 * every push to main, each its own permanent release tagged by version
 * (docs/SPEC.md 10b) -- there is no fixed tag to read any more, so that
 * channel instead asks the GitHub API which per-build release is newest and
 * reads release-info.json out of its assets (fetchNewestBuild). Either way
 * nothing about the device or its library is ever sent. Offline or failed
 * checks are silent.
 */
object AppSelfUpdate {
    internal const val LEGACY_PACKAGE = "dev.droidtop.app"
    internal const val NEW_PACKAGE = "com.oniimediaworks.oniidroid"

    /**
     * One app's update list. Both apps publish to this repository's releases (build-scripts/release_channel.py), kept
     * apart by tag: [buildTagPrefix] starts every per-build release's tag ("v" + versionName for Droidtop,
     * "oniidroid-v" + versionName for OniiDroid) and [channelTagPrefix] goes before "testing"/"stable". A Droidtop
     * takes the newest "v0.2.0-dev." tag, which no OniiDroid tag matches, so it is never offered an OniiDroid build.
     */
    internal data class FeedEndpoints(
        val downloads: String,
        val releases: String,
        val buildTagPrefix: String = "v0.2.0-dev.",
        val channelTagPrefix: String = "",
    )

    private val legacyFeed = FeedEndpoints(
        "https://github.com/mytop-project/droidtop/releases/download",
        "https://api.github.com/repos/mytop-project/droidtop/releases",
    )

    /** OniiDroid's own update list (docs/SPEC.md, "Moving to OniiDroid"): the "oniidroid-" tags of its releases. */
    internal val oniiDroidFeed = FeedEndpoints(
        "https://github.com/mytop-project/oniidroid/releases/download",
        "https://api.github.com/repos/mytop-project/oniidroid/releases",
        buildTagPrefix = "oniidroid-v0.2.0-dev.",
        channelTagPrefix = "oniidroid-",
    )

    private const val PREFS = "app_update_check"
    private const val KEY_CHECK_DAILY = "updates_check_daily"
    private const val KEY_FREQUENCY = "updates_frequency"
    /** Retired: checks follow Download rules' network rule ([migrateUnmeteredOnly], mytop-project/tracker#833). */
    private const val KEY_UNMETERED_ONLY = "updates_unmetered_only"
    private const val KEY_LAST_ATTEMPT = "last_attempt_ms"
    private const val KEY_SEEN_CODE = "newest_seen_version_code"
    private const val KEY_SEEN_NAME = "newest_seen_version_name"
    private const val KEY_LAST_FAILURE = "last_check_failure"
    private const val KEY_CHANNEL = "updates_channel"
    private const val KEY_DEBUG_BUILDS = "updates_debug_builds"
    private const val KEY_SELECTION_GENERATION = "updates_selection_generation"
    private val selectionLock = Any()

    /** Immutable selection used for an entire check, even if its HTTP requests outlive a preference change. */
    internal data class CheckSelection(val channel: Channel, val wantDebug: Boolean, val generation: Long)

    /** How often the background probe may run. [OFF] means only when asked. */
    enum class Frequency(val intervalMs: Long, val label: String) {
        OFF(Long.MAX_VALUE, "Never"),
        DAILY(24L * 60 * 60 * 1000, "Every day"),
        WEEKLY(7 * 24L * 60 * 60 * 1000, "Every week"),
        MONTHLY(30 * 24L * 60 * 60 * 1000, "Every month"),
    }

    /**
     * Which line of builds to follow. [STABLE] and [TESTING] are each one
     * GitHub release at a fixed tag, carrying its own `release-info.json`;
     * [tag] is that release's tag for those two. [UNSTABLE] has no fixed
     * tag -- every push to main gets its own permanent, versioned release
     * (docs/SPEC.md 10b) -- so its [tag] is unused and `fetch` finds the
     * newest one through the GitHub API instead (fetchNewestBuild).
     *
     * [UNSTABLE] is every push to main and is the default, because it is
     * the only channel droidtop has ever published; the other two exist
     * once a build has been promoted to them, and a channel with no
     * release yet simply reports that there is nothing there.
     */
    enum class Channel(val tag: String, val label: String) {
        STABLE("stable", "Stable"),
        TESTING("testing", "Testing"),
        UNSTABLE("", "Unstable (every build)"),
    }

    /**
     * What a channel currently offers, and which of its two APKs this
     * device asked for.
     *
     * [debug] is true only when the debug build was both wanted and
     * published; a channel that carries no debug APK falls back to the
     * release one rather than failing, and says so through this flag so
     * the caller can tell the person what they are actually installing.
     */
    data class Info(
        val versionCode: Long,
        val versionName: String,
        val apkName: String,
        val apkSha256: String,
        val channel: Channel,
        val debug: Boolean,
        val apkUrl: String,
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // PackageInfo.longVersionCode is API 28 and droidtop's minSdk is 26;
    // PackageInfoCompat reads the same number on every release we ship to.
    fun installedVersionCode(context: Context): Long =
        PackageInfoCompat.getLongVersionCode(
            context.packageManager.getPackageInfo(context.packageName, 0),
        )

    fun installedVersionName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"

    fun frequency(context: Context): Frequency =
        prefs(context).getString(KEY_FREQUENCY, null)?.let { name -> Frequency.entries.firstOrNull { it.name == name } }
            // Before there was a frequency there was one daily switch; honour what it said.
            ?: if (prefs(context).getBoolean(KEY_CHECK_DAILY, true)) Frequency.DAILY else Frequency.OFF

    fun setFrequency(context: Context, value: Frequency) =
        prefs(context).edit().putString(KEY_FREQUENCY, value.name).remove(KEY_CHECK_DAILY).apply()

    fun channel(context: Context): Channel =
        prefs(context).getString(KEY_CHANNEL, null)?.let { name -> Channel.entries.firstOrNull { it.name == name } }
            ?: Channel.UNSTABLE

    fun setChannel(context: Context, value: Channel): Unit = synchronized(selectionLock) {
        if (channel(context) != value) {
            changeSelection(context) { putString(KEY_CHANNEL, value.name) }
        }
    }

    /**
     * Follow the debug build of the chosen channel instead of the release
     * one. A debug APK is not compiled ahead of time and Android runs it
     * without inlining, which is what made droidtop slow on the console
     * before build 558 (SPEC 10b): it is for making a build inspectable
     * (`adb shell run-as`, a debugger), never for playing on.
     */
    fun debugBuilds(context: Context): Boolean = prefs(context).getBoolean(KEY_DEBUG_BUILDS, false)

    fun setDebugBuilds(context: Context, value: Boolean): Unit = synchronized(selectionLock) {
        if (debugBuilds(context) != value) {
            changeSelection(context) { putBoolean(KEY_DEBUG_BUILDS, value) }
        }
    }

    private fun changeSelection(context: Context, change: android.content.SharedPreferences.Editor.() -> Unit) {
        val store = prefs(context)
        store.edit().apply(change)
            .putLong(KEY_SELECTION_GENERATION, store.getLong(KEY_SELECTION_GENERATION, 0L) + 1L)
            .remove(KEY_LAST_ATTEMPT).remove(KEY_SEEN_CODE).remove(KEY_SEEN_NAME).remove(KEY_LAST_FAILURE)
            .apply()
    }

    /** Old cached results predate selection tracking and have no reliable channel provenance. */
    private fun hasSelectionCache(context: Context): Boolean = prefs(context).contains(KEY_SELECTION_GENERATION)

    private fun selection(context: Context): CheckSelection =
        CheckSelection(channel(context), debugBuilds(context), prefs(context).getLong(KEY_SELECTION_GENERATION, 0L))

    internal fun selectionIsCurrent(context: Context, checked: CheckSelection): Boolean =
        synchronized(selectionLock) { selection(context) == checked }

    internal fun beginCheck(context: Context): CheckSelection = synchronized(selectionLock) {
        if (!hasSelectionCache(context)) changeSelection(context) {}
        val checked = selection(context)
        prefs(context).edit().putLong(KEY_LAST_ATTEMPT, System.currentTimeMillis()).apply()
        checked
    }

    /**
     * Whether checks stay off metered connections (mobile data, tethering): Download rules' network rule decides
     * ([DownloadPolicy.checksOnMetered]), the one place for it (mytop-project/tracker#833). Reads preferences: not for the
     * main thread.
     */
    fun unmeteredOnly(context: Context): Boolean {
        DownloadPolicy.load(context)
        return !DownloadPolicy.checksOnMetered(DownloadPolicy.settings.value)
    }

    /**
     * Retires Update settings' own "Only on Wi-Fi or unmetered networks": a device that had it on gets Download rules'
     * Wi-Fi only, the stricter of the two, and the old setting is removed. Runs once at process start, off the main
     * thread; does nothing once the setting is gone.
     */
    fun migrateUnmeteredOnly(context: Context) {
        val prefs = prefs(context)
        if (!prefs.contains(KEY_UNMETERED_ONLY)) return
        val wasOn = prefs.getBoolean(KEY_UNMETERED_ONLY, false)
        DownloadPolicy.load(context)
        val current = DownloadPolicy.settings.value.network
        val next = DownloadPolicy.migratedNetwork(current, wasOn)
        if (next != current) DownloadPolicy.update(context) { it.copy(network = next) }
        prefs.edit().remove(KEY_UNMETERED_ONLY).apply()
    }

    /** When the probe last ran, as epoch milliseconds, or null if it never has. */
    fun lastAttempt(context: Context): Long? = synchronized(selectionLock) {
        if (!hasSelectionCache(context)) null else prefs(context).getLong(KEY_LAST_ATTEMPT, 0L).takeIf { it > 0 }
    }

    /** The newest build a check has seen, when newer than what is running. */
    fun newerSeenVersionName(context: Context): String? = synchronized(selectionLock) {
        if (!hasSelectionCache(context)) return@synchronized null
        val seenCode = prefs(context).getLong(KEY_SEEN_CODE, 0L)
        if (!ReleaseSelection.isNewerBuild(installedVersionCode(context), seenCode)) return@synchronized null
        prefs(context).getString(KEY_SEEN_NAME, null)
    }

    /**
     * The one gate both update paths ask. The scheduled job ([UpdateChecks.scheduled]) calls it with
     * forced = false and obeys all three conditions the user set: the
     * frequency (OFF means no automatic traffic at all), the interval since
     * the last attempt, and the unmetered-only option. UpdateNow calls it
     * with forced = true, which is what "bypasses the schedule and any
     * consent gate" means -- one function, so the bypass cannot drift away
     * from what it is bypassing.
     */
    fun mayCheck(
        forced: Boolean,
        frequency: Frequency,
        lastAttemptMs: Long,
        nowMs: Long,
        unmeteredOnly: Boolean,
        metered: Boolean,
    ): Boolean {
        if (forced) return true
        if (frequency == Frequency.OFF) return false
        // A tenth early still counts: Android runs a periodic job anywhere in a window before its period ends.
        if (nowMs - lastAttemptMs < frequency.intervalMs - frequency.intervalMs / 10) return false
        return !(unmeteredOnly && metered)
    }

    /**
     * After an install succeeded the new process finds the build it now is: its own APK and every older
     * download are stale ([UpdateFiles]). Blocking file work, so not on the main thread.
     */
    fun cleanStaleDownloads(context: Context) {
        UpdateFiles.clean(context, installedVersionCode(context), target = null)
    }

    /**
     * What a check saw, whichever check it was (the scheduled one, the Updates page's Check now, or Update now): the
     * newest build, so the Updates page lists droidtop while it is newer than this one. Only the scheduled pass used to
     * record it, and that runs when the process starts, which a launcher's seldom does, so the page said "Up to date"
     * whatever Check now found (mytop-project/tracker#570).
     */
    internal fun recordSeen(context: Context, checked: CheckSelection, info: Info): Boolean = synchronized(selectionLock) {
        if (selection(context) != checked || info.channel != checked.channel || (info.debug && !checked.wantDebug)) {
            return@synchronized false
        }
        prefs(context.applicationContext).edit()
            .putLong(KEY_SEEN_CODE, info.versionCode)
            .putString(KEY_SEEN_NAME, info.versionName)
            .remove(KEY_LAST_FAILURE)
            .apply()
        true
    }

    /** A check that could not ask: kept so the Updates page says the last check failed instead of "up to date". */
    internal fun recordFailure(context: Context, checked: CheckSelection, error: Throwable): Boolean = synchronized(selectionLock) {
        if (selection(context) != checked) return@synchronized false
        prefs(context.applicationContext).edit()
            .putString(KEY_LAST_FAILURE, error.message ?: error.javaClass.simpleName)
            .apply()
        true
    }

    /** Why the last check failed, or null when it succeeded (or none ran). */
    fun lastFailure(context: Context): String? = synchronized(selectionLock) {
        if (!hasSelectionCache(context)) null else prefs(context).getString(KEY_LAST_FAILURE, null)
    }

    internal const val SELECTION_CHANGED = "Update settings changed. Check again."

    /**
     * Checks now and only records: no download, no install (the Updates page's Check now; Update on droidtop's row
     * installs). Blocking: call off the main thread. Returns the line to show.
     */
    fun check(context: Context): String = check(context, ::fetchText)

    internal fun check(context: Context, read: (String, Map<String, String>) -> String): String {
        val checked = beginCheck(context)
        return try {
            val info = fetch(context, checked, read)
            if (!recordSeen(context, checked, info)) return checkOutcome(failure = SELECTION_CHANGED)
            checkOutcome(
                info.versionName.takeIf { ReleaseSelection.isNewerBuild(installedVersionCode(context), info.versionCode) },
            )
        } catch (error: Exception) {
            val reason = if (recordFailure(context, checked, error)) error.message ?: error.javaClass.simpleName else SELECTION_CHANGED
            checkOutcome(failure = reason)
        }
    }

    internal fun checkOutcome(availableVersion: String? = null, failure: String? = null): String = when {
        failure != null -> "OniiDroid could not check: $failure"
        availableVersion != null -> "OniiDroid $availableVersion is available"
        else -> "OniiDroid is up to date"
    }

    /** An application's own check outcome is represented by its row, never by a separate summary item. */
    internal fun isCheckOutcome(line: String): Boolean =
        line == checkOutcome() || line.startsWith("OniiDroid could not check: ") ||
            (line.startsWith("OniiDroid ") && line.endsWith(" is available"))

    /**
     * Fetches what the chosen channel currently offers. Throws on any
     * failure, including a channel that has never been published (its
     * release-info.json is simply not there).
     */
    internal fun fetch(context: Context, checked: CheckSelection, read: (String, Map<String, String>) -> String = ::fetchText): Info =
        fetch(checked.channel, checked.wantDebug, context.packageName, newIdentityFeed = oniiDroidFeed, read = read)

    /** Whether this is the last Droidtop (the old app ID), which offers to install OniiDroid beside it. */
    fun isDroidtop(context: Context): Boolean = context.packageName == LEGACY_PACKAGE

    /** Whether OniiDroid is installed on this device (the manifest's queries name it). */
    fun oniiDroidInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(NEW_PACKAGE, 0)
    }.isSuccess

    /** OniiDroid's newest build on the channel this Droidtop follows: what Install OniiDroid fetches. */
    fun fetchOniiDroid(context: Context): Info =
        fetch(channel(context), debugBuilds(context), NEW_PACKAGE, newIdentityFeed = oniiDroidFeed, read = ::fetchText)

    internal fun fetch(
        channel: Channel,
        wantDebug: Boolean,
        packageName: String = LEGACY_PACKAGE,
        newIdentityFeed: FeedEndpoints? = null,
        read: (String, Map<String, String>) -> String,
    ): Info {
        val endpoints = when (packageName) {
            LEGACY_PACKAGE -> legacyFeed
            NEW_PACKAGE -> checkNotNull(newIdentityFeed) { "Updates are not configured for $packageName" }.also {
                require(it.downloads != legacyFeed.downloads && it.releases != legacyFeed.releases) {
                    "The new app requires a separate update feed"
                }
            }
            else -> error("Updates are not configured for $packageName")
        }
        if (channel == Channel.UNSTABLE) return fetchNewestBuild(wantDebug, packageName, endpoints, read)
        val releaseUrl = "${endpoints.downloads}/${endpoints.channelTagPrefix}${channel.tag}"
        return parseReleaseInfo(channel, wantDebug, packageName, JSONObject(read("$releaseUrl/release-info.json", emptyMap()))) { name ->
            "$releaseUrl/$name"
        }
    }

    /**
     * Unstable has no fixed tag any more: every push to main publishes its
     * own permanent release (docs/SPEC.md 10b), so "the newest build" is
     * answered by asking the GitHub API which per-build release is newest,
     * the same list release-promote.yml reads to find a commit to promote.
     * The API's default order for this endpoint is newest-created-first, so
     * the first tag matching the per-build pattern is Unstable's current
     * build; testing/stable never match it. release-info.json and the APK
     * both come from that one release's own assets, never a fixed URL.
     */
    private fun fetchNewestBuild(
        wantDebug: Boolean,
        packageName: String,
        endpoints: FeedEndpoints,
        read: (String, Map<String, String>) -> String,
    ): Info {
        val feed = read("${endpoints.releases}?per_page=100", mapOf("Accept" to "application/vnd.github+json"))
        val releases = JSONArrayCompat(org.json.JSONArray(feed))
        val release = ReleaseSelection.discoverNumberedBuild(
            releases,
            endpoints.buildTagPrefix,
            tagOf = { it.getString("tag_name") },
            assetsOf = ::releaseAssets,
        ) ?: throw IllegalStateException("No per-build release found on the Unstable channel")
        val infoUrl = release.assetUrls["release-info.json"]
            ?: throw IllegalStateException("Release ${release.tag} carries no release-info.json")
        return parseReleaseInfo(Channel.UNSTABLE, wantDebug, packageName, JSONObject(read(infoUrl, emptyMap()))) { name ->
            release.assetUrls[name] ?: throw IllegalStateException("Release ${release.tag} carries no asset named $name")
        }
    }

    private fun releaseAssets(release: JSONObject): Sequence<Pair<String, String>> = sequence {
        val assets = release.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            yield(asset.getString("name") to asset.getString("browser_download_url"))
        }
    }

    private fun parseReleaseInfo(
        channel: Channel,
        wantDebug: Boolean,
        packageName: String,
        json: JSONObject,
        urlFor: (String) -> String,
    ): Info {
        require(json.getInt("formatVersion") == 1) { "Unsupported release info" }
        // Existing bridge releases predate the optional applicationId field. New-ID releases must declare it.
        if (packageName != LEGACY_PACKAGE || json.has("applicationId")) {
            require(json.opt("applicationId") == packageName) {
                "This update feed does not identify $packageName"
            }
        }
        // The debug APK is an added key, not a new format: a build from
        // before it existed reads the same document and sees the release
        // APK it always did.
        val variant = ReleaseSelection.preferredVariant(wantDebug) { json.optString("debugApkName") }
        val debug = variant == ReleaseSelection.Variant.ALTERNATE
        val name = if (debug) json.getString("debugApkName") else json.getString("apkName")
        val digest = (if (debug) json.getString("debugApkSha256") else json.getString("apkSha256")).uppercase()
        require(digest.matches(Regex("[A-F0-9]{64}"))) { "Release info carries no valid APK digest" }
        // A bare file name, never a path: it only ever selects an asset.
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]*\\.apk"))) { "Release info names no valid APK file" }
        return Info(
            json.getLong("versionCode"),
            json.getString("versionName"),
            name,
            digest,
            channel,
            debug,
            urlFor(name),
        )
    }

    private fun fetchText(url: String, headers: Map<String, String>): String {
        val answer = Http.request(url, headers = headers)
        require(answer.status in 200..299) { "$url returned HTTP ${answer.status}" }
        return answer.text()
    }

    /** A thin, allocation-free view over a JSONArray of JSONObjects so callers can use firstOrNull. */
    private class JSONArrayCompat(private val array: org.json.JSONArray) : Iterable<JSONObject> {
        override fun iterator(): Iterator<JSONObject> = object : Iterator<JSONObject> {
            private var index = 0
            override fun hasNext() = index < array.length()
            override fun next(): JSONObject = array.getJSONObject(index++)
        }
    }

    /**
     * Throws (with [UNKNOWN_APPS_BLOCKED]) when Android does not yet let
     * droidtop install its own update, after opening the one screen that
     * fixes it. The forced pass asks before it downloads anything.
     */
    fun requireInstallAllowed(context: Context) {
        // Android 8 and later install an app's own download only once the
        // person has allowed that app under "Install unknown apps"; without
        // it the installer stops at "not allowed to install unknown apps
        // from this source" and droidtop never learned why (rig,
        // dq-shell2-01). Ask first, and open the one screen that fixes it.
        if (!context.packageManager.canRequestPackageInstalls()) {
            val allow = Intent(
                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                android.net.Uri.parse("package:" + context.packageName),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // In front (the Check now row) the screen opens. From the background (the UPDATE_NOW broadcast, the
            // scheduled pass) Android refuses to start it, so a notification opens it instead (mytop-project/tracker#951).
            runCatching { dev.droidtop.runtime.systemstatus.SettingsLaunch.start(context, allow) }
            notifyAllowInstalls(context, allow)
            throw IllegalStateException(UNKNOWN_APPS_BLOCKED)
        }
    }

    /** One notification whose tap opens droidtop's "Install unknown apps" screen; quietly none without the grant. */
    private fun notifyAllowInstalls(context: Context, allow: Intent) {
        runCatching {
            val manager = context.getSystemService(android.app.NotificationManager::class.java) ?: return
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) return
            manager.createNotificationChannel(
                android.app.NotificationChannel(ALLOW_CHANNEL_ID, "Updates", android.app.NotificationManager.IMPORTANCE_DEFAULT),
            )
            val open = android.app.PendingIntent.getActivity(
                context, ALLOW_NOTIFICATION_ID, allow,
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
            manager.notify(
                ALLOW_NOTIFICATION_ID,
                android.app.Notification.Builder(context, ALLOW_CHANNEL_ID)
                    .setContentTitle("Allow OniiDroid to install updates")
                    .setContentText("Turn on Allow from this source")
                    .setSmallIcon(dev.droidtop.app.R.drawable.ic_launcher_monochrome)
                    .setAutoCancel(true)
                    .setContentIntent(open)
                    .build(),
            )
        }
    }

    private const val ALLOW_CHANNEL_ID = "updates_available" // the same Updates channel as UpdateChecks
    private const val ALLOW_NOTIFICATION_ID = 4711

    /**
     * Verifies [apk] against the digest published in release-info.json and
     * hands it to the system installer; returns the installer session.
     * Blocking; call from a worker context. Throws on failure, including
     * bytes that do not match the digest, whatever served them. The system
     * takes over from the commit: either a silent update where it allows
     * one, or its confirmation UI. The APK itself comes from droidtop's own
     * download runner ([UpdateDownload]).
     */
    suspend fun install(context: Context, apk: File, versionCode: Long, versionName: String, digest: String): Int {
        requireInstallAllowed(context)
        verifyDownloadedApk(apk, digest, context.packageName) { path ->
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(path, 0)?.packageName
        }
        // Installing ends this process. Every running job is written down first with its last checkpoint, so the new
        // version runs it again from there instead of losing up to a second of it (mytop-project/tracker#842).
        try {
            dev.droidtop.pluginhost.PluginJobsCenter.flushNow()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Checkpoint flushing is best effort.
        }
        return submitVerifiedUpdate(versionCode, { installedVersionCode(context) }) {
            commitSession(context, apk, "$versionName (build $versionCode)")
        }
    }

    /**
     * Installs OniiDroid beside this Droidtop (docs/SPEC.md, "Moving to OniiDroid"): a separate app, so Android always
     * asks, and nothing of Droidtop's changes. The person's data moves afterwards, in OniiDroid, through Import from
     * the other installation, which this Droidtop approves.
     */
    suspend fun installOniiDroid(context: Context, apk: File, versionName: String, digest: String): Int {
        requireInstallAllowed(context)
        verifyDownloadedApk(apk, digest, NEW_PACKAGE) { path ->
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(path, 0)?.packageName
        }
        currentCoroutineContext().ensureActive()
        return ApkInstaller.commit(context, apk, NEW_PACKAGE, "OniiDroid $versionName", silent = false, requestOwnership = false)
    }

    internal suspend fun submitVerifiedUpdate(build: Long, installedCode: () -> Long, submit: () -> Int): Int {
        currentCoroutineContext().ensureActive()
        require(ReleaseSelection.isNewerBuild(installedCode(), build)) {
            "This update is no longer newer than the installed app."
        }
        currentCoroutineContext().ensureActive()
        return submit()
    }

    internal fun verifyDownloadedApk(apk: File, digest: String, packageName: String, archivePackage: (String) -> String?) {
        require(apk.isFile) { "the downloaded APK is missing" }
        require(sha256(apk) == digest.uppercase()) { "the downloaded APK does not match the published digest" }
        require(archivePackage(apk.absolutePath) == packageName) {
            "This update is for a different Android app. Choose a build for the app you have installed."
        }
    }

    /** What the person reads when Android has not allowed droidtop to install its own updates. */
    const val UNKNOWN_APPS_BLOCKED =
        "Couldn't install: Android doesn't allow OniiDroid to install updates yet. Turn on Allow from this source, " +
            "from the notification or Android's Install unknown apps, then check again."

    /**
     * The installer's answer on [sessionId] (installed, cancelled, refused), so the Check now row reports what
     * really happened instead of "handed to the installer" after the person had already cancelled (rig,
     * dq-shell2-01). The session itself is [ApkInstaller]'s, the one install path for every APK.
     */
    fun awaitOutcome(sessionId: Int, timeoutMs: Long): String? = ApkInstaller.awaitOutcome(sessionId, timeoutMs)

    private fun commitSession(context: Context, apk: File, label: String): Int =
        // Silent only when the system itself decides droidtop is eligible (its own installer of record, and so on)
        // and "Update apps without asking" is on; otherwise the normal confirmation dialog appears.
        ApkInstaller.commit(context, apk, context.packageName, "OniiDroid $label", silent = ApkInstaller.silentUpdates(context), requestOwnership = false)

    private fun sha256(file: File): String = Sha256.hex(file).uppercase()
}
