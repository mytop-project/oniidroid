package dev.droidtop.library.computers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerLibraryInstallTest {
    private val owned = PeerLibraryInstall(
        key = "steam:440", title = "Fixture", platform = "pc", entryId = "owned",
        installed = false, path = "/stale/path", version = "stale", sizeBytes = 1024,
        playSeconds = 17, lastPlayedMs = 1000,
    )

    @Test
    fun ownershipDoesNotAdvertiseAnInstallationOrItsStalePath() {
        val record = PeerLibraryInstall.scan(listOf(owned)).getJSONObject(0)
        val install = record.getJSONObject("install")
        assertFalse(install.getBoolean("installed"))
        assertFalse(install.has("path"))
        assertFalse(install.has("version"))
        assertFalse(install.has("size"))
        assertEquals(17L, install.getLong("play_seconds"))
    }

    @Test
    fun actualInstallWinsOverTheOwnedOnlyRowInEitherOrder() {
        val here = owned.copy(entryId = "/games/Fixture", installed = true, path = "/games/Fixture",
            version = "2", sizeBytes = 4096, lastPlayedMs = 0)
        for (facts in listOf(listOf(here, owned), listOf(owned, here))) {
            val scan = PeerLibraryInstall.scan(facts)
            assertEquals(1, scan.length())
            val actual = scan.getJSONObject(0).getJSONObject("install")
            assertTrue(actual.getBoolean("installed"))
            assertEquals("/games/Fixture", actual.getString("path"))
            assertEquals("2", actual.getString("version"))
            assertEquals(4096L, actual.getLong("size"))
        }
    }

    @Test
    fun missingFoldersAndUninstalledStoresAreNeverAdvertisedAsInstalled() {
        assertFalse(PeerLibraryInstall.installed(missing = true, storeInstalled = null))
        assertFalse(PeerLibraryInstall.installed(missing = true, storeInstalled = true))
        assertFalse(PeerLibraryInstall.installed(missing = false, storeInstalled = false))
        assertTrue(PeerLibraryInstall.installed(missing = false, storeInstalled = null))
        assertTrue(PeerLibraryInstall.installed(missing = false, storeInstalled = true))
    }

    @Test
    fun pairedCardPreservesTheWholeAgentKeyAndRefusesIncompleteIdentity() {
        assertEquals(PeerGameRef("peer1", "steam:440"), PeerGameRef.parse("computer:peer1:steam:440"))
        assertEquals(PeerGameRef("peer1", "rom:snes/fixture"), PeerGameRef.parse("computer:peer1:rom:snes/fixture"))
        assertNull(PeerGameRef.parse("computer:peer1:"))
        assertNull(PeerGameRef.parse("computer::steam:440"))
        assertNull(PeerGameRef.parse("steam:440"))
    }
}
