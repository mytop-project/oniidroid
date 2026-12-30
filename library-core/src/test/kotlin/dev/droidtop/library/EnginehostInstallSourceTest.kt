package dev.droidtop.library

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EnginehostInstallSourceTest {
    private fun row(
        repo: String = "Enginehost-project/enginehost",
        official: Any = true,
        asset: String = "^enginehost-latest\\.apk$",
        kind: String = "github",
        channel: String = "stable",
    ): JSONObject = JSONObject().put("runners", JSONObject().put("v", 1)
        .put("enginehost", JSONObject().put("install", JSONObject()
            .put("v", 1).put("source", "Enginehost official installation instructions")
            .put("sources", org.json.JSONArray().put(JSONObject()
                .put("kind", kind).put("repo", repo).put("official", official)
                .put("asset", asset).put("channel", channel))))))

    @Test fun `actual official repository and historical aliases open the same canonical release page`() {
        for (repo in listOf("Enginehost-project/enginehost", "Droidtop/enginehost", "mytop-project/enginehost")) {
            val source = EnginehostInstallSource.parse(row(repo = repo))
            assertEquals("https://github.com/Enginehost-project/enginehost/releases/latest", source?.releasesPage)
        }
    }

    @Test fun `unverified descriptor cannot redirect the user to arbitrary links`() {
        for (value in listOf(
            row(repo = "other/enginehost"),
            row(repo = "Enginehost-project/enginehost/../other"),
            row(repo = "https://evil.example/enginehost"),
            row(official = false), row(official = "true"),
            row(asset = ".*"), row(kind = "page"), row(channel = "nightly"),
            JSONObject(),
        )) assertNull(EnginehostInstallSource.parse(value))
    }

    @Test fun `existing database descriptor must have valid versions and provenance`() {
        val wrongVersion = row().apply { getJSONObject("runners").put("v", "1") }
        val noSource = row().apply {
            getJSONObject("runners").getJSONObject("enginehost").getJSONObject("install").remove("source")
        }
        val wrongInstallVersion = row().apply {
            getJSONObject("runners").getJSONObject("enginehost").getJSONObject("install").put("v", 2)
        }
        assertNull(EnginehostInstallSource.parse(wrongVersion))
        assertNull(EnginehostInstallSource.parse(noSource))
        assertNull(EnginehostInstallSource.parse(wrongInstallVersion))
    }
}
