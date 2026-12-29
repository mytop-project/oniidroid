package dev.droidtop.library.stores

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SaveExitAdmissionsTest {
    @Test fun onlyActualMatchingJobCanAcquireOnceAndHoldUntilClose() {
        val registry = SaveExitAdmissions()
        var active = false
        val token = registry.register("steam:123") {
            active = true
            SaveAfterExitLease(File("/synthetic/.wine"), AutoCloseable { active = false })
        }
        assertFalse(active)
        val lease = registry.acquire(token, "steam:123")!!
        assertTrue(active)
        assertEquals(File("/synthetic/.wine"), lease.prefix)
        assertNull(registry.acquire(token, "steam:123"))
        lease.close()
        assertFalse(active)
    }

    @Test fun wrongGameRestartOrBackendRefusalCannotReuseReceipt() {
        val registry = SaveExitAdmissions()
        val token = registry.register("steam:123") { error("wrong game must not touch backend") }
        assertNull(SaveExitAdmissions().acquire(token, "steam:123"))
        assertNull(registry.acquire(token, "steam:456"))
        assertNull(registry.acquire(token, "steam:123"))
        val refused = registry.register("steam:123") { null }
        assertNull(registry.acquire(refused, "steam:123"))
        assertNull(registry.acquire(refused, "steam:123"))
    }
}
