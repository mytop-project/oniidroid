package dev.droidtop.stores

import dev.droidtop.stores.steam.SteamInstalls
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamUpdateEvidenceTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun `committed installed manifests win over an interrupted download's cached manifest`() {
        val root = temp.newFolder("game")
        val depot = File(root, SteamInstalls.CONFIG_DIR).apply { mkdirs() }
        File(depot, "1_10.manifest").writeText("previous cached manifest")
        File(depot, "1_11.manifest").writeText("new cached manifest")
        File(depot, "depot.config").writeText("""{"installedManifestIDs":{"1":10}}""")
        assertEquals(mapOf(1 to 10L), SteamInstalls.confirmedBuilds(root))
        assertEquals(true, SteamInstalls.compareConfirmed(SteamInstalls.confirmedBuilds(root)!!, setOf(1), mapOf(1 to 11L)))
        File(root, ".download_in_progress").createNewFile()
        assertNull(SteamInstalls.confirmedBuilds(root))
    }

    @Test fun `unsigned manifest ids are identities not display versions`() {
        val builds = SteamInstalls.confirmedBuilds("""{"installedManifestIDs":{"1":"18446744073709551615","2":2}}""")!!
        assertEquals(mapOf(1 to -1L, 2 to 2L), builds)
        assertEquals(false, SteamInstalls.compareConfirmed(builds, setOf(1, 2), mapOf(1 to -1L, 2 to 2L)))
        assertEquals(true, SteamInstalls.compareConfirmed(builds, setOf(1, 2), mapOf(1 to 1L, 2 to 2L)))
    }

    @Test fun `partial or absent live manifests cannot prove current or available`() {
        val builds = mapOf(1 to 10L, 2 to 20L)
        assertNull(SteamInstalls.compareConfirmed(builds, setOf(1, 2), mapOf(1 to 10L)))
        assertNull(SteamInstalls.compareConfirmed(builds, setOf(1, 2), mapOf(1 to 11L, 2 to null)))
        assertNull(SteamInstalls.compareConfirmed(builds, setOf(1, 2), mapOf(1 to 10L, 2 to 0L)))
        assertNull(SteamInstalls.compareConfirmed(mapOf(1 to 10L), setOf(1, 2), mapOf(1 to 10L, 2 to 20L)))
        assertNull(SteamInstalls.compareConfirmed(builds, emptySet(), mapOf(1 to 10L, 2 to 20L)))
    }

    @Test fun `missing invalid or uncommitted installed proof is unknown`() {
        val root = temp.newFolder("partial")
        val depot = File(root, SteamInstalls.CONFIG_DIR).apply { mkdirs() }
        File(depot, "1_11.manifest").writeText("only a cached manifest")
        assertNull(SteamInstalls.confirmedBuilds(root))
        for (invalid in listOf("", "{}", """{"installedManifestIDs":{}}""",
            """{"installedManifestIDs":{"1":"invalid"}}""",
            """{"installedManifestIDs":{"1":0}}""", """{"installedManifestIDs":{"-1":1}}""",
            """{"installedManifestIDs":{"1":1,"01":2}}""")) {
            assertNull(SteamInstalls.confirmedBuilds(invalid))
        }
    }
}
