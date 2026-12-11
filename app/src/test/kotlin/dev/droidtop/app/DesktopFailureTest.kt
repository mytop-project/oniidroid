package dev.droidtop.app

import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A failed desktop start's page: the plain cause, and the details Copy details carries (docs/SPEC.md 3). */
class DesktopFailureTest {

    @Test
    fun `a cause with plain words follows the sentence`() {
        val failure = desktopFailure("Couldn't install the Linux system.", UnknownHostException("registry-1.docker.io"), "pull failed", null)
        assertEquals("Couldn't install the Linux system: there is no connection.", failure.message)
    }

    @Test
    fun `a cause with no plain words leaves the sentence as it is and goes to the details`() {
        val cause = IllegalStateException("the boot script exited with code 1")
        val failure = desktopFailure("The Linux system didn't start.", cause, "Couldn't start the primary container: ${cause.message}", "ERROR: unable to select packages")
        assertEquals("The Linux system didn't start.", failure.message)
        assertTrue(failure.details.contains("exited with code 1"))
        assertTrue(failure.details.contains("java.lang.IllegalStateException"))
        assertTrue(failure.details.contains("Last output: ERROR: unable to select packages"))
    }

    @Test
    fun `the last line is not repeated when the log already quotes it`() {
        val failure = desktopFailure("The Linux system didn't start.", null, "Last output:\nfoot: failed", "foot: failed")
        assertFalse(failure.details.contains("Last output: foot: failed"))
    }
}
