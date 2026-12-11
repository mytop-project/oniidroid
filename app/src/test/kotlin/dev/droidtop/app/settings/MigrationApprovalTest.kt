package dev.droidtop.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MigrationApprovalTest {
    private val peer = "com.oniimediaworks.oniidroid"
    private var now = 0L
    private val approvals = MigrationApprovalStore { now }

    @Test
    fun eitherCredentialModeRequiresFreshApprovalFromTheExactPeer() {
        for (credentials in listOf(false, true)) {
            val request = approvals.begin(17, peer, credentials)
            assertNull(approvals.consume(request.id, 17, peer))
            assertTrue(approvals.decide(request.id, true))
            assertNull(approvals.consume(request.id, 18, peer))
            assertNull(approvals.consume(request.id, 17, "example.same.signer"))
            assertEquals(credentials, approvals.consume(request.id, 17, peer)?.credentials)
            assertNull(approvals.consume(request.id, 17, peer))
            assertFalse(approvals.decide(request.id, true))
        }
    }

    @Test
    fun cancelledSupersededAndStaleApprovalsCannotStream() {
        val cancelled = approvals.begin(17, peer, false)
        assertFalse(approvals.decide(cancelled.id, false))
        assertNull(approvals.consume(cancelled.id, 17, peer))

        val superseded = approvals.begin(17, peer, true)
        assertTrue(approvals.decide(superseded.id, true))
        val expired = approvals.begin(17, peer, false)
        assertNull(approvals.consume(superseded.id, 17, peer))
        assertTrue(approvals.decide(expired.id, true))
        now = expired.expiresAt
        assertNull(approvals.consume(expired.id, 17, peer))
    }

    @Test
    fun aDifferentKeyRequestSaysSoAllTheWayToTheStream() {
        val request = approvals.begin(17, peer, credentials = false, differentKey = true)
        assertTrue(approvals.decide(request.id, true))
        assertEquals(true, approvals.consume(request.id, 17, peer)?.differentKey)
        assertFalse(approvals.begin(17, peer, false).differentKey)
    }
}
