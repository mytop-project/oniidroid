package dev.droidtop.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a "Restore droidtop" archive may put where (mytop-project/tracker#625): only its own files, never outside them. */
class DroidtopBackupTest {
    @Test
    fun `the archive's own files go where they came from`() {
        assertEquals("files/library/games/ab/cd.json", DroidtopBackup.destinationOf("files/library/games/ab/cd.json"))
        assertEquals("files/play-log.json", DroidtopBackup.destinationOf("files/play-log.json"))
        assertEquals("databases/droidtop-play-history.db", DroidtopBackup.destinationOf("databases/droidtop-play-history.db"))
        assertEquals("databases/droidtop-rom-cache.db", DroidtopBackup.destinationOf("databases/droidtop-rom-cache.db"))
    }

    @Test
    fun `anything else, and anything climbing out, is skipped`() {
        assertNull(DroidtopBackup.destinationOf("files/library/games/../../shared_prefs/x.xml"))
        assertNull(DroidtopBackup.destinationOf("../evil"))
        assertNull(DroidtopBackup.destinationOf("/data/data/x"))
        assertNull(DroidtopBackup.destinationOf("files/plugins/some/plugin.bin"))
        assertNull(DroidtopBackup.destinationOf("files/library/games/"))
        assertNull(DroidtopBackup.destinationOf("databases/droidtop-library-index.db"))
        assertNull(DroidtopBackup.destinationOf("databases/../shared_prefs/x.xml"))
        assertNull(DroidtopBackup.destinationOf("files\\library\\games\\x"))
        assertNull(DroidtopBackup.destinationOf(DroidtopBackup.SETTINGS))
    }

    @Test
    fun `the remote desktop pairing goes only into windowcast's own folder`() {
        assertEquals("files/windowcast/client-identity.key", DroidtopBackup.pairingDestinationOf("windowcast/client-identity.key"))
        assertEquals("files/windowcast/client-trusted-hosts", DroidtopBackup.pairingDestinationOf("windowcast/client-trusted-hosts"))
        assertNull(DroidtopBackup.pairingDestinationOf("windowcast/../shared_prefs/x.xml"))
        assertNull(DroidtopBackup.pairingDestinationOf("windowcast/"))
        assertNull(DroidtopBackup.pairingDestinationOf("windowcast"))
        assertNull(DroidtopBackup.pairingDestinationOf("windowcast\\x"))
        assertNull(DroidtopBackup.pairingDestinationOf("files/windowcast/client-identity.key"))
        // An ordinary archive entry never names the pairing, so a file backup can't carry or plant one.
        assertNull(DroidtopBackup.destinationOf("windowcast/client-identity.key"))
        assertNull(DroidtopBackup.destinationOf("files/windowcast/client-identity.key"))
    }
}
