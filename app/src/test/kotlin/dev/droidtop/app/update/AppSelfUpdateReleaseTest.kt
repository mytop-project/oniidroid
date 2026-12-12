package dev.droidtop.app.update

import dev.droidtop.app.update.AppSelfUpdate.Channel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class AppSelfUpdateReleaseTest {
    @Test
    fun fixedChannelsReadTheirOwnMetadataAndFallBackWhenDebugIsUnadvertised() {
        for (channel in listOf(Channel.STABLE, Channel.TESTING)) {
            val releaseUrl = "https://github.com/mytop-project/droidtop/releases/download/${channel.tag}"
            val info = AppSelfUpdate.fetch(channel, wantDebug = true) { url, headers ->
                assertEquals("$releaseUrl/release-info.json", url)
                assertEquals(emptyMap<String, String>(), headers)
                metadata(" ").toString()
            }

            assertEquals(channel, info.channel)
            assertEquals("$releaseUrl/release.apk", info.apkUrl)
            assertFalse(info.debug)
            // A channel switch can expose an older build despite a higher-looking version label.
            assertEquals(UpdateNow.Verdict.ALREADY_CURRENT, UpdateNow.verdict(42L, info.versionCode))
        }
    }

    @Test
    fun unstableSelectsTheFirstNumberedPrereleaseAndUsesItsExactAssets() {
        val first = release("v0.2.0-dev.7", asset("release-info.json", "fixture:info"), asset("release.apk", "fixture:apk"))
        val later = release("v0.2.0-dev.999", asset("release-info.json", "fixture:later"))
        val feed = JSONArray().put(release("testing")).put(release("v0.2.0-dev.100-rc.1")).put(first).put(later)
        val requests = mutableListOf<String>()
        val info = AppSelfUpdate.fetch(Channel.UNSTABLE, wantDebug = false) { url, headers ->
            requests += url
            when (url) {
                feedUrl -> {
                    assertEquals(mapOf("Accept" to "application/vnd.github+json"), headers)
                    feed.toString()
                }
                "fixture:info" -> metadata().toString()
                else -> error("Unexpected request $url")
            }
        }

        assertEquals(Channel.UNSTABLE, info.channel)
        assertEquals("fixture:apk", info.apkUrl)
        assertEquals(listOf(feedUrl, "fixture:info"), requests)
    }

    @Test
    fun unstableUsesTheOriginalRuntimeDigitClass() {
        val unicodeTag = "v0.2.0-dev.٧"
        val feed = JSONArray()
            .put(release(unicodeTag, asset("release-info.json", "fixture:info"), asset("release.apk", "fixture:unicode")))
            .put(release("v0.2.0-dev.8", asset("release-info.json", "fixture:info"), asset("release.apk", "fixture:ascii")))
        val info = AppSelfUpdate.fetch(Channel.UNSTABLE, wantDebug = false) { url, _ ->
            when (url) {
                feedUrl -> feed.toString()
                "fixture:info" -> metadata().toString()
                else -> error("Unexpected request $url")
            }
        }

        val original = Regex("""^v0\.2\.0-dev\.\d+$""")
        assertEquals(if (original.matches(unicodeTag)) "fixture:unicode" else "fixture:ascii", info.apkUrl)
    }

    @Test
    fun aFixedChannelFailureDoesNotFallBackToTheUnstableFeed() {
        val unavailable = IllegalArgumentException("fixture: HTTP 404")
        val error = assertThrows(IllegalArgumentException::class.java) {
            AppSelfUpdate.fetch(Channel.STABLE, wantDebug = false) { url, _ ->
                assertEquals("https://github.com/mytop-project/droidtop/releases/download/stable/release-info.json", url)
                throw unavailable
            }
        }
        assertSame(unavailable, error)
    }

    @Test
    fun unstableReportsMissingMetadataWithoutTryingALaterRelease() {
        val feed = JSONArray()
            .put(release("v0.2.0-dev.7"))
            .put(release("v0.2.0-dev.8", asset("release-info.json", "fixture:later")))
        val error = assertThrows(IllegalStateException::class.java) {
            AppSelfUpdate.fetch(Channel.UNSTABLE, wantDebug = false) { url, _ ->
                assertEquals(feedUrl, url)
                feed.toString()
            }
        }
        assertEquals("Release v0.2.0-dev.7 carries no release-info.json", error.message)
    }

    @Test
    fun unstableReportsMissingDebugAssetWithoutSelectingTheStandardApk() {
        val feed = JSONArray()
            .put(release("v0.2.0-dev.7", asset("release-info.json", "fixture:info"), asset("release.apk", "fixture:apk")))
        val error = assertThrows(IllegalStateException::class.java) {
            AppSelfUpdate.fetch(Channel.UNSTABLE, wantDebug = true) { url, _ ->
                when (url) {
                    feedUrl -> feed.toString()
                    "fixture:info" -> metadata("debug.apk").toString()
                    else -> error("Unexpected request $url")
                }
            }
        }
        assertEquals("Release v0.2.0-dev.7 carries no asset named debug.apk", error.message)
    }

    @Test
    fun advertisedDebugWithAnInvalidDigestReportsAnError() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            AppSelfUpdate.fetch(Channel.TESTING, wantDebug = true) { _, _ ->
                metadata("debug.apk").put("debugApkSha256", "invalid").toString()
            }
        }
        assertEquals("Release info carries no valid APK digest", error.message)
    }

    @Test
    fun newIdentityUsesOnlyItsFeedForBothFixedChannelsAndUnstable() {
        val packageName = AppSelfUpdate.NEW_PACKAGE
        for (channel in Channel.entries) {
            val tagUrl = "${newFeed.downloads}/${channel.tag}"
            val infoUrl = if (channel == Channel.UNSTABLE) "fixture:new-info" else "$tagUrl/release-info.json"
            val apkUrl = if (channel == Channel.UNSTABLE) "fixture:new-apk" else "$tagUrl/release.apk"
            val requests = mutableListOf<String>()

            val info = AppSelfUpdate.fetch(channel, false, packageName, newFeed) { url, _ ->
                requests += url
                when (url) {
                    newUnstableUrl -> JSONArray().put(
                        release("v0.2.0-dev.7", asset("release-info.json", infoUrl), asset("release.apk", apkUrl)),
                    ).toString()
                    infoUrl -> metadata().put("applicationId", packageName).toString()
                    else -> error("Unexpected request $url")
                }
            }

            assertEquals(channel, info.channel)
            assertEquals(apkUrl, info.apkUrl)
            assertEquals(if (channel == Channel.UNSTABLE) listOf(newUnstableUrl, infoUrl) else listOf(infoUrl), requests)
        }
    }

    @Test
    fun newIdentityWithNoFeedNeverReadsLegacyMetadata() {
        val error = assertThrows(IllegalStateException::class.java) {
            AppSelfUpdate.fetch(Channel.UNSTABLE, false, AppSelfUpdate.NEW_PACKAGE) { _, _ ->
                error("A disabled updater must not read any feed")
            }
        }
        assertEquals("Updates are not configured for ${AppSelfUpdate.NEW_PACKAGE}", error.message)
    }

    @Test
    fun newIdentityRejectsAnEndpointSharedWithTheBridgeBeforeReadingIt() {
        val shared = newFeed.copy(releases = feedUrl.substringBefore('?'))
        val error = assertThrows(IllegalArgumentException::class.java) {
            AppSelfUpdate.fetch(Channel.UNSTABLE, false, AppSelfUpdate.NEW_PACKAGE, shared) { _, _ ->
                error("A shared feed must not be read")
            }
        }
        assertEquals("The new app requires a separate update feed", error.message)
    }

    @Test
    fun newIdentityRejectsMissingOrLegacyPackageMetadata() {
        val packageName = AppSelfUpdate.NEW_PACKAGE
        for (declared in listOf(null, AppSelfUpdate.LEGACY_PACKAGE)) {
            val body = metadata()
            if (declared != null) body.put("applicationId", declared)
            val error = assertThrows(IllegalArgumentException::class.java) {
                AppSelfUpdate.fetch(Channel.TESTING, false, packageName, newFeed) { _, _ -> body.toString() }
            }
            assertEquals("This update feed does not identify $packageName", error.message)
        }
    }

    @Test
    fun legacyBridgeRejectsExplicitNewPackageMetadata() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            AppSelfUpdate.fetch(Channel.STABLE, false, AppSelfUpdate.LEGACY_PACKAGE, newFeed) { url, _ ->
                assertEquals("https://github.com/mytop-project/droidtop/releases/download/stable/release-info.json", url)
                metadata().put("applicationId", AppSelfUpdate.NEW_PACKAGE).toString()
            }
        }
        assertEquals("This update feed does not identify ${AppSelfUpdate.LEGACY_PACKAGE}", error.message)
    }

    @Test
    fun oniiDroidAndDroidtopEachTakeOnlyTheirOwnBuilds() {
        val oniiInfo = "https://dl.fixture.invalid/onii/release-info.json"
        val droidtopInfo = "https://dl.fixture.invalid/droidtop/release-info.json"
        val list = JSONArray()
            .put(release("oniidroid-v0.2.0-dev.4700", asset("release-info.json", oniiInfo), asset("oniidroid.apk", "https://dl.fixture.invalid/onii/oniidroid.apk")))
            .put(release("v0.2.0-dev.4690", asset("release-info.json", droidtopInfo), asset("release.apk", "https://dl.fixture.invalid/droidtop/release.apk")))
            .toString()
        val onii = AppSelfUpdate.fetch(Channel.UNSTABLE, false, AppSelfUpdate.NEW_PACKAGE, AppSelfUpdate.oniiDroidFeed) { url, _ ->
            when (url) {
                "${AppSelfUpdate.oniiDroidFeed.releases}?per_page=100" -> list
                oniiInfo -> metadata().put("apkName", "oniidroid.apk").put("applicationId", AppSelfUpdate.NEW_PACKAGE).toString()
                else -> error("unexpected read of $url")
            }
        }
        assertEquals("https://dl.fixture.invalid/onii/oniidroid.apk", onii.apkUrl)
        // The Droidtop feed lists the same releases (the old repository name leads to this one) and skips OniiDroid's.
        val droidtop = AppSelfUpdate.fetch(Channel.UNSTABLE, false, AppSelfUpdate.LEGACY_PACKAGE) { url, _ ->
            when (url) {
                feedUrl -> list
                droidtopInfo -> metadata().put("applicationId", AppSelfUpdate.LEGACY_PACKAGE).toString()
                else -> error("unexpected read of $url")
            }
        }
        assertEquals("https://dl.fixture.invalid/droidtop/release.apk", droidtop.apkUrl)
    }

    @Test
    fun oniiDroidChannelsAreItsOwnTags() {
        val info = AppSelfUpdate.fetch(Channel.STABLE, false, AppSelfUpdate.NEW_PACKAGE, AppSelfUpdate.oniiDroidFeed) { url, _ ->
            assertEquals("https://github.com/mytop-project/oniidroid/releases/download/oniidroid-stable/release-info.json", url)
            metadata().put("applicationId", AppSelfUpdate.NEW_PACKAGE).toString()
        }
        assertEquals("https://github.com/mytop-project/oniidroid/releases/download/oniidroid-stable/release.apk", info.apkUrl)
    }

    private val newFeed = AppSelfUpdate.FeedEndpoints(
        "https://download.fixture.invalid/new",
        "https://api.fixture.invalid/new/releases",
    )
    private val newUnstableUrl = "${newFeed.releases}?per_page=100"

    private fun metadata(debugName: String = "") = JSONObject()
        .put("formatVersion", 1)
        .put("versionCode", 41L)
        .put("versionName", "999.0")
        .put("apkName", "release.apk")
        .put("apkSha256", "a".repeat(64))
        .put("debugApkName", debugName)
        .put("debugApkSha256", "b".repeat(64))

    private fun asset(name: String, url: String) = JSONObject().put("name", name).put("browser_download_url", url)

    private fun release(tag: String, vararg assets: JSONObject) = JSONObject()
        .put("tag_name", tag)
        .put("prerelease", true)
        .put("assets", JSONArray(assets.toList()))

    private val feedUrl = "https://api.github.com/repos/mytop-project/droidtop/releases?per_page=100"
}
