package dev.droidtop.library.computers

import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.LibraryEntryKind
import dev.droidtop.library.PcInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Actual Android library rows into the existing peer payload, without accessing a real device. */
class ComputerLibraryAdvertisementTest {
    @Test
    fun onlyActualInstallsCarryPathsAndVersionsAndRemoteCardsAreNeverReAdvertised() {
        val ownedOnly = LibraryEntry("steam:440", "Owned fixture", LibraryEntryKind.WINE_PROFILE,
            pcInfo = PcInfo(storeId = "steam:440", installed = false, installPath = "/stale", sizeBytes = 123))
        val missing = LibraryEntry("/games/Missing", "Missing fixture", LibraryEntryKind.UNITY, missing = true)
        val installed = LibraryEntry("/games/Installed", "Installed fixture", LibraryEntryKind.UNITY)
        val remote = LibraryEntry("computer:peer1:steam:440", "Remote display title", LibraryEntryKind.COMPUTER_GAME,
            pcInfo = PcInfo(storeId = "steam:440", installed = false))
        val scan = ComputerLibrary.advertisedScan(listOf(ownedOnly, missing, installed, remote)) { "1" }

        assertEquals(3, scan.length())
        val byTitle = (0 until scan.length()).associate { index ->
            val item = scan.getJSONObject(index)
            item.getString("title") to item.getJSONObject("install")
        }
        for (title in listOf("Owned fixture", "Missing fixture")) {
            val item = byTitle.getValue(title)
            assertFalse(item.getBoolean("installed"))
            assertFalse(item.has("path"))
            assertFalse(item.has("version"))
        }
        assertTrue(byTitle.getValue("Installed fixture").getBoolean("installed"))
        assertEquals("/games/Installed", byTitle.getValue("Installed fixture").getString("path"))
        assertEquals("steam:440", PeerGameRef.parse(remote.id)?.gameKey)
    }

    @Test
    fun aStoreInstallStateChangeAloneSchedulesTheNextLibraryExchange() {
        val owned = LibraryEntry("steam:440", "Fixture", LibraryEntryKind.WINE_PROFILE,
            pcInfo = PcInfo(storeId = "steam:440", installed = false))
        val installed = owned.copy(pcInfo = owned.pcInfo!!.copy(installed = true))
        assertNotEquals(ComputerLibraryCycle.fingerprint(listOf(owned)), ComputerLibraryCycle.fingerprint(listOf(installed)))
    }
}
