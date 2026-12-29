package dev.droidtop.app.update

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageInfo
import dev.droidtop.app.update.AppSelfUpdate.Channel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, manifest = Config.NONE)
class UpdateSelectionCacheTest {
    private lateinit var context: Context

    @Before fun setup() {
        val app = RuntimeEnvironment.getApplication()
        context = object : ContextWrapper(app) {
            override fun getPackageName() = AppSelfUpdate.NEW_PACKAGE
            override fun getApplicationContext(): Context = this
        }
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = AppSelfUpdate.NEW_PACKAGE
            setLongVersionCode(4888)
        })
        context.getSharedPreferences("app_update_check", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun metadata(build: Long): String = JSONObject()
        .put("formatVersion", 1)
        .put("applicationId", AppSelfUpdate.NEW_PACKAGE)
        .put("versionCode", build)
        .put("versionName", "0.2.0-dev.$build")
        .put("apkName", "oniidroid.apk")
        .put("apkSha256", "a".repeat(64))
        .toString()

    private fun numbered(build: Long): JSONObject {
        val base = "https://fixture.invalid/$build"
        fun asset(name: String) = JSONObject().put("name", name).put("browser_download_url", "$base/$name")
        return JSONObject().put("tag_name", "oniidroid-v0.2.0-dev.$build")
            .put("prerelease", true).put("assets", JSONArray().put(asset("release-info.json")).put(asset("oniidroid.apk")))
    }

    @Test fun switchingChannelDropsOldOfferAndRejectsLateResponses() {
        val old = AppSelfUpdate.beginCheck(context)
        val oldInfo = AppSelfUpdate.fetch(context, old) { url, _ ->
            when (url) {
                "${AppSelfUpdate.oniiDroidFeed.releases}?per_page=100" ->
                    JSONArray().put(numbered(4890)).put(numbered(4809)).toString()
                "https://fixture.invalid/4890/release-info.json" -> metadata(4890)
                else -> error("Unexpected fetch $url")
            }
        }
        assertTrue(AppSelfUpdate.recordSeen(context, old, oldInfo))
        assertEquals("0.2.0-dev.4890", AppSelfUpdate.newerSeenVersionName(context))
        AppSelfUpdate.setChannel(context, Channel.STABLE)
        assertNull(AppSelfUpdate.lastAttempt(context))
        assertNull(AppSelfUpdate.newerSeenVersionName(context))
        assertFalse(AppSelfUpdate.recordSeen(context, old, oldInfo))
        assertFalse(AppSelfUpdate.recordFailure(context, old, IllegalStateException("late unstable failure")))
        assertNull(AppSelfUpdate.lastFailure(context))

        val requests = mutableListOf<String>()
        val result = AppSelfUpdate.check(context) { url, _ ->
            requests.add(url)
            metadata(4809)
        }
        assertEquals(listOf("${AppSelfUpdate.oniiDroidFeed.downloads}/oniidroid-stable/release-info.json"), requests)
        assertEquals(AppSelfUpdate.checkOutcome(), result)
        assertNull(AppSelfUpdate.newerSeenVersionName(context))
        assertNotNull(AppSelfUpdate.lastAttempt(context))
        AppSelfUpdate.setChannel(context, Channel.UNSTABLE)
        assertFalse(AppSelfUpdate.recordSeen(context, old, oldInfo)) // A -> B -> A is still a new selection.
    }

    @Test fun debugChangeRejectsInFlightReadAndNextManualCheckUsesCurrentVariant() {
        AppSelfUpdate.setChannel(context, Channel.TESTING)
        val old = AppSelfUpdate.beginCheck(context)
        val late = AppSelfUpdate.check(context) { _, _ ->
            AppSelfUpdate.setDebugBuilds(context, true)
            metadata(4890)
        }
        assertEquals(AppSelfUpdate.checkOutcome(failure = AppSelfUpdate.SELECTION_CHANGED), late)
        assertFalse(AppSelfUpdate.selectionIsCurrent(context, old))
        assertNull(AppSelfUpdate.lastFailure(context))
        assertNull(AppSelfUpdate.lastAttempt(context))
        assertNull(AppSelfUpdate.newerSeenVersionName(context))
        // No debug asset was advertised, so the existing explicit fallback to a release APK still applies.
        assertEquals(AppSelfUpdate.checkOutcome(availableVersion = "0.2.0-dev.4891"),
            AppSelfUpdate.check(context) { url, _ ->
                assertEquals("${AppSelfUpdate.oniiDroidFeed.downloads}/oniidroid-testing/release-info.json", url)
                metadata(4891)
            })
        assertEquals("0.2.0-dev.4891", AppSelfUpdate.newerSeenVersionName(context))
        val current = AppSelfUpdate.beginCheck(context)
        val currentInfo = AppSelfUpdate.fetch(context, current) { _, _ -> metadata(4891) }
        AppSelfUpdate.setDebugBuilds(context, true) // same setting preserves cache and active check
        assertTrue(AppSelfUpdate.recordSeen(context, current, currentInfo))
        assertTrue(AppSelfUpdate.recordFailure(context, current, IllegalStateException("check failed")))
        assertEquals("check failed", AppSelfUpdate.lastFailure(context))
        AppSelfUpdate.setDebugBuilds(context, false)
        assertNull(AppSelfUpdate.lastFailure(context))
        assertNull(AppSelfUpdate.newerSeenVersionName(context))
    }

    @Test fun olderUnscopedCacheIsNotMistakenForASelectedFeed() {
        context.getSharedPreferences("app_update_check", Context.MODE_PRIVATE).edit()
            .putLong("newest_seen_version_code", 4890)
            .putString("newest_seen_version_name", "old")
            .putLong("last_attempt_ms", 1000L)
            .putString("last_check_failure", "old failure").commit()
        assertNull(AppSelfUpdate.newerSeenVersionName(context))
        assertNull(AppSelfUpdate.lastAttempt(context))
        assertNull(AppSelfUpdate.lastFailure(context))
        val checked = AppSelfUpdate.beginCheck(context)
        val info = AppSelfUpdate.fetch(context, checked) { url, _ ->
            when (url) {
                "${AppSelfUpdate.oniiDroidFeed.releases}?per_page=100" -> JSONArray().put(numbered(4891)).toString()
                "https://fixture.invalid/4891/release-info.json" -> metadata(4891)
                else -> error("Unexpected fetch $url")
            }
        }
        assertTrue(AppSelfUpdate.recordSeen(context, checked, info))
        assertEquals("0.2.0-dev.4891", AppSelfUpdate.newerSeenVersionName(context))
    }
}
