package dev.droidtop.app

import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.LibraryEntryKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The companion's focus feed after Gaming leaves: released when it is Gaming's own, kept when another shell set it. */
class CompanionFocusReleaseTest {
    private val harbor = LibraryEntry(id = "/synthetic/Games/Harbor Lights", title = "Harbor Lights", kind = LibraryEntryKind.RENPY)
    private val garden = LibraryEntry(id = "/synthetic/Games/Quiet Garden", title = "Quiet Garden", kind = LibraryEntryKind.RENPY)

    @After fun clear() { CompanionState.focusedEntry.value = null }

    @Test fun gamingLeavingTakesBackOnlyWhatItPublished() {
        CompanionState.focusedEntry.value = harbor
        CompanionState.releaseFocus(harbor)
        assertNull(CompanionState.focusedEntry.value)

        // A shell that moved screens: the new instance published before the old one left.
        CompanionState.focusedEntry.value = garden
        CompanionState.releaseFocus(harbor)
        assertEquals(garden, CompanionState.focusedEntry.value)

        // A shell that never published anything releases nothing.
        CompanionState.releaseFocus(null)
        assertEquals(garden, CompanionState.focusedEntry.value)
    }
}
