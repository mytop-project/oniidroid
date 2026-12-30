package dev.droidtop.library

import org.junit.Assert.*
import org.junit.Test

class CompatibilityModelTest {
    private val evidence = PlatformRecommendation("Dedicated emulator", "https://example.org/docs")

    @Test fun `only platform evidence with an HTTPS source is recognized`() {
        assertEquals(evidence, PlatformRecommendation.checked(1, "platform", true, evidence.reason, evidence.source))
        assertNull(PlatformRecommendation.checked(1, "game", true, evidence.reason, evidence.source))
        assertNull(PlatformRecommendation.checked(1, "platform", true, "", evidence.source))
        assertNull(PlatformRecommendation.checked(1, "platform", true, evidence.reason, "https://"))
        assertNull(PlatformRecommendation.checked(1, "platform", true, evidence.reason, "https://trusted@example.org"))
    }

    @Test fun `recommendation does not imply installed or choose an emulator`() {
        val rows = CompatibilityProjection.rom(listOf(
            RomCompatibilityCandidate("recommended", "emulator.official", "Official", false, evidence),
            RomCompatibilityCandidate("selected", "emulator.other", "Other", true)
        ), "selected")
        assertEquals("selected", rows.first().id)
        assertEquals(CompatibilityAvailability.INSTALLED, rows.first().availability)
        assertEquals(CompatibilityAvailability.CATALOGUED_NOT_INSTALLED, rows.last().availability)
        assertFalse(rows.last().selected)
        assertEquals(evidence, rows.last().recommendation)
    }

    @Test fun `same package launch variants preserve exact choice without duplicate app rows`() {
        val rows = CompatibilityProjection.rom(listOf(
            RomCompatibilityCandidate("catalog", "emulator.same", "Current", true, evidence),
            RomCompatibilityCandidate("legacy", "emulator.same", "Legacy", true),
            RomCompatibilityCandidate("other", "emulator.other", "Other", false)
        ), "legacy")
        assertEquals(2, rows.size)
        assertEquals("legacy", rows.first().id)
        assertEquals("Legacy", rows.first().label)
        assertTrue(rows.first().selected)
        assertEquals(evidence, rows.first().recommendation)
    }

    @Test fun `documented requirements refuse an unavailable device but do not lie about installed packages`() {
        val modern = evidence.copy(minAndroidApi = 29, requires64Bit = true)
        val reason = modern.deviceRequirementMismatch(28, true)
        assertNotNull(reason)
        assertNotNull(modern.deviceRequirementMismatch(30, false))
        assertNull(modern.deviceRequirementMismatch(30, true))
        val candidate = RomCompatibilityCandidate("x", "emulator.x", "X", false, modern, reason)
        assertEquals(CompatibilityAvailability.NOT_ON_DEVICE, CompatibilityProjection.rom(listOf(candidate), null).single().availability)
        val installed = CompatibilityProjection.rom(listOf(candidate.copy(installed = true)), "x").single()
        assertEquals(CompatibilityAvailability.INSTALLED, installed.availability)
        assertEquals(reason, installed.reason)
    }

    @Test fun `known incompatible recommendation follows usable emulator choices`() {
        val wrongDevice = evidence.copy(minAndroidApi = 29)
        val rows = CompatibilityProjection.rom(listOf(
            RomCompatibilityCandidate("modern", "emulator.modern", "Modern", false, wrongDevice,
                wrongDevice.deviceRequirementMismatch(28, true)),
            RomCompatibilityCandidate("available", "emulator.available", "Available", true),
            RomCompatibilityCandidate("catalog", "emulator.catalog", "Catalogued", false, evidence),
        ), null)
        assertEquals(listOf("catalog", "available", "modern"), rows.map { it.id })
        assertEquals(CompatibilityAvailability.NOT_ON_DEVICE, rows.last().availability)
        assertEquals(wrongDevice, rows.last().recommendation)
        assertNotNull(rows.last().reason)
    }

    @Test fun `unsupported PC enginehost cannot become a recommended or setup action`() {
        val rows = CompatibilityProjection.pc(listOf(
            RunnerOption(GameLaunchStrategy.ENGINEHOST, RunnerState.NOT_FOR_THIS_GAME),
            RunnerOption(GameLaunchStrategy.WINE_PREFIX, RunnerState.READY)
        ), null, GameLaunchStrategy.WINE_PREFIX)
        assertEquals(CompatibilityAvailability.NOT_FOR_GAME, rows.first().availability)
        assertFalse(rows.first().recommendedByRuntime)
        assertNull(rows.first().action)
        assertTrue(rows.last().selected)
        assertTrue(rows.last().recommendedByRuntime)
    }

    @Test fun `actual detected engine support retains named setup action and caveat`() {
        val rows = CompatibilityProjection.pc(listOf(
            RunnerOption(GameLaunchStrategy.ENGINEHOST, RunnerState.NEEDS_SETUP, "Support not installed", RunnerAction.INSTALL_ENGINEHOST_PLUGIN)
        ), GameEngine.RENPY, GameLaunchStrategy.ENGINEHOST)
        assertEquals(CompatibilityAvailability.NEEDS_SETUP, rows.single().availability)
        assertEquals(RunnerAction.INSTALL_ENGINEHOST_PLUGIN, rows.single().action)
        assertTrue(rows.single().recommendedByRuntime)
    }
}
