package dev.droidtop.runtime.windows

import org.junit.Assert.*
import org.junit.Test

class WineRuntimeAuthorityTest {
    private val root = WineRuntimeAuthority.DirectoryReceipt("/synthetic/prefix", 12, 34)
    private val saves = WineRuntimeAuthority.DirectoryReceipt("/synthetic/prefix/.wine", 12, 35)
    private val game = WineRuntimeAuthority.Application("steam:123", "prefix-1", "fixture.exe", root)
    private val tool = game.copy(entryId = null)

    @Test fun launchAndSaveOwnOneRuntimeAndReceiptsAreSingleUse() {
        val authority = WineRuntimeAuthority()
        val launch = authority.begin(game)!!
        assertNull(authority.begin(tool))
        authority.spawned(launch, 42, saves) { true }
        val stopped = authority.finish(launch, true) { true }!!
        assertEquals(game, stopped.application)
        assertEquals(saves, stopped.saveRoot)
        val transfer = authority.transfer(stopped) { true }!!
        assertNull(authority.begin(game))
        assertNull(authority.begin(tool))
        assertNull(authority.transfer(stopped) { true })
        transfer.close()
        assertNull(authority.transfer(stopped) { true })
        assertNotNull(authority.begin(tool))
    }

    @Test fun actualProcessHandleMustHaveExitedBeforeReceipt() {
        val process = ProcessBuilder("/bin/sleep", "30").start()
        try {
            val authority = WineRuntimeAuthority()
            val launch = authority.begin(game)!!
            // Android test compilation lacks Java 9 Process.pid, but the host JVM supplies it.
            val pid = (java.lang.Process::class.java.getMethod("pid").invoke(process) as Number).toInt()
            authority.spawned(launch, pid, saves) { !process.isAlive }
            assertNull(authority.finish(launch, true) { true })
            assertTrue(process.isAlive)
            process.destroyForcibly().waitFor()
            val next = authority.begin(game)!!
            authority.spawned(next, pid, saves) { !process.isAlive }
            assertNotNull(authority.finish(next, true) { true })
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor()
        }
    }

    @Test fun unknownTeardownMissingWitnessOrStorageOrProcessCensusRefuse() {
        for (mode in listOf("no-witness", "bad-pid", "unknown-exit", "failed-teardown", "unknown-census", "unapproved-root", "missing-save-root", "tool")) {
            val authority = WineRuntimeAuthority()
            val app = when(mode) { "unapproved-root" -> game.copy(prefixRoot = null); "tool" -> tool; else -> game }
            val launch = authority.begin(app)!!
            if (mode != "no-witness") authority.spawned(launch, if (mode == "bad-pid") -1 else 42, if (mode == "missing-save-root") null else saves) {
                if (mode == "unknown-exit") error("lost process handle") else true
            }
            assertNull(mode, authority.finish(launch, mode != "failed-teardown") { mode != "unknown-census" })
        }
    }

    @Test fun newLaunchOrChangedCensusRevokesReceiptEvenForSameGame() {
        val authority = WineRuntimeAuthority()
        val first = authority.begin(game)!!
        authority.spawned(first, 42, saves) { true }
        val stopped = authority.finish(first, true) { true }!!
        val second = authority.begin(game.copy(prefixId = "replaced-prefix"))!!
        assertNull(authority.transfer(stopped) { true })
        // A callback from the old process cannot stop the newer game.
        assertNull(authority.finish(first, true) { true })
        authority.spawned(second, 43, saves) { true }
        val next = authority.finish(second, true) { true }!!
        assertNull(authority.transfer(next) { false })
        assertNull(authority.transfer(next) { true })
    }

    @Test fun aChangedSaveRootAcrossRealSpawnReceiptsCannotBeAdmitted() {
        val authority = WineRuntimeAuthority()
        val launch = authority.begin(game)!!
        authority.spawned(launch, 42, saves) { true }
        authority.spawned(launch, 43, saves.copy(inode = 999)) { true }
        assertNull(authority.finish(launch, true) { true })
    }


    @Test fun failedTeardownReleasesAuthorityWithoutGrantingAnyReceipt() {
        val authority = WineRuntimeAuthority()
        val launch = authority.begin(game)!!
        authority.spawned(launch, 42, saves) { true }
        assertNull(authority.finish(launch, false) { error("failed teardown must not census") })
        val next = authority.begin(game)!!
        // An obsolete failure/cleanup cannot release the newer launch.
        authority.abandon(launch)
        assertNull(authority.begin(game))
        authority.abandon(next)
        assertNotNull(authority.begin(game))
    }

}
