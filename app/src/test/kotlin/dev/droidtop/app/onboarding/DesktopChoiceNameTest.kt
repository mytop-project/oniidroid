package dev.droidtop.app.onboarding

import dev.droidtop.app.desktopChoiceName
import dev.droidtop.app.desktopChoiceValue
import org.junit.Assert.assertEquals
import org.junit.Test

/** Desktop setup's rows in plain words (UI review 2026-12-11, item 19; docs/SPEC.md 7b, step 5). */
class DesktopChoiceNameTest {
    @Test
    fun `systems and desktops are named, not their catalog ids`() {
        assertEquals("Alpine Linux with the Sway desktop", desktopChoiceName("alpine", "sway"))
        assertEquals("Alpine Linux with the labwc desktop", desktopChoiceName("alpine", "labwc"))
        assertEquals("Debian with the Sway desktop", desktopChoiceName("debian", "sway"))
        assertEquals("Alpine Linux", desktopChoiceName("alpine", null))
        assertEquals("Gentoo with the Wayfire desktop", desktopChoiceName("gentoo", "wayfire"))
    }

    @Test
    fun `the recommended pick says so before where it comes from`() {
        assertEquals("Recommended · Official", desktopChoiceValue(recommended = true, official = true))
        assertEquals("Official", desktopChoiceValue(recommended = false, official = true))
        assertEquals("Community build", desktopChoiceValue(recommended = false, official = false))
    }
}
