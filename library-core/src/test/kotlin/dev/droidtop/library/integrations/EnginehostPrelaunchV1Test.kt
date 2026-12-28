package dev.droidtop.library.integrations

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EnginehostPrelaunchV1Test {
    @Test fun onlyExplicitIntegerVersionIsSupportedAndLegacyIsSeparate() {
        assertFalse(EnginehostPrelaunchV1.requested(JSONObject()))
        for (bad in listOf("1", 1.0, true, 0, 2, JSONObject.NULL)) {
            val args = JSONObject().put(EnginehostPrelaunchV1.FIELD, bad)
            assertTrue(EnginehostPrelaunchV1.requested(args))
            assertFalse(EnginehostPrelaunchV1.supported(args))
        }
        assertTrue(EnginehostPrelaunchV1.supported(JSONObject().put(EnginehostPrelaunchV1.FIELD, 1)))
        assertTrue(EnginehostPrelaunchV1.supported(JSONObject().put(EnginehostPrelaunchV1.FIELD, 1L)))
    }

    @Test fun knownManagedWithoutExactBackendReceiptBlocksRatherThanReturnsLegacyRoot() {
        val out = EnginehostPrelaunchV1.unavailable(true, true, "No admitted launch", "steam:123")
        assertEquals(1, out.getInt("prelaunchVersion"))
        assertEquals("blocked", out.getString("prelaunchStatus"))
        assertTrue(out.getBoolean("known"))
        assertTrue(out.getBoolean("synced"))
        assertTrue(out.isNull("saveRoot"))
        assertFalse(out.has("launchReceipt"))
    }

    @Test fun unknownGameIsNotAffirmativelyUnmanagedAndNoVersionedFinishCanSucceed() {
        val missing = EnginehostPrelaunchV1.unavailable(false, false, "No known game")
        assertEquals("blocked", missing.getString("prelaunchStatus"))
        assertFalse(missing.getBoolean("known"))
        val unmanaged = EnginehostPrelaunchV1.unmanaged("local:fixture")
        assertTrue(unmanaged.getBoolean("known"))
        assertFalse(unmanaged.getBoolean("synced"))
        assertEquals("unmanaged", unmanaged.getString("prelaunchStatus"))
        assertTrue(unmanaged.isNull("saveRoot"))
        assertFalse(EnginehostPrelaunchV1.rejectedFinish().getBoolean("accepted"))
    }
}
