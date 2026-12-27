package dev.droidtop.app.onboarding

import dev.droidtop.app.OnboardingStep
import dev.droidtop.app.plannedSteps
import dev.droidtop.library.settings.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The plan is the pipeline: every step the run presents comes out of it,
 * and "Step N of M" is counted against it (docs/SPEC.md 7b). Only the
 * steps the answers need are in it.
 */
class OnboardingPlanTest {

    @Test
    fun `a gaming-only run with no controller is five steps`() {
        assertEquals(
            listOf(OnboardingStep.MODE, OnboardingStep.HOME, OnboardingStep.GAMES, OnboardingStep.APPEARANCE, OnboardingStep.DONE),
            plannedSteps(Mode.GAMING, additionalModes = emptySet(), controllerAsks = false),
        )
    }

    @Test
    fun `two screens add the screens question after Home, and one screen does not`() {
        val two = plannedSteps(Mode.GAMING, additionalModes = emptySet(), controllerAsks = false, twoScreens = true)
        assertEquals(two.indexOf(OnboardingStep.HOME) + 1, two.indexOf(OnboardingStep.SCREENS))
        assertTrue(OnboardingStep.SCREENS !in plannedSteps(Mode.GAMING, additionalModes = emptySet(), controllerAsks = false))
    }

    @Test
    fun `desktop brings its own two steps and nothing of gaming`() {
        val steps = plannedSteps(Mode.DESKTOP, additionalModes = emptySet(), controllerAsks = false)
        assertTrue(OnboardingStep.GAMES !in steps)
        assertTrue(OnboardingStep.APPEARANCE !in steps)
        assertTrue(OnboardingStep.DESKTOP_SETUP in steps)
        // The keyboard's reason is terminals and Windows programs (rig,
        // dq-coordinator-24, finding 10).
        assertTrue(OnboardingStep.KEYBOARD in steps)
    }

    @Test
    fun `setting up both keeps each mode's steps together`() {
        val steps = plannedSteps(Mode.GAMING, additionalModes = setOf(Mode.DESKTOP))
        assertEquals(steps.indexOf(OnboardingStep.GAMES) + 1, steps.indexOf(OnboardingStep.APPEARANCE))
        assertEquals(steps.indexOf(OnboardingStep.DESKTOP_SETUP) + 1, steps.indexOf(OnboardingStep.KEYBOARD))
        assertTrue(steps.indexOf(OnboardingStep.APPEARANCE) < steps.indexOf(OnboardingStep.DESKTOP_SETUP))
    }

    @Test
    fun `the controller is asked only when there is a question, after the modes`() {
        val with = plannedSteps(Mode.GAMING, additionalModes = setOf(Mode.DESKTOP), controllerAsks = true)
        assertEquals(OnboardingStep.CONTROLLER, with[with.size - 2])
        assertTrue(OnboardingStep.CONTROLLER !in plannedSteps(Mode.GAMING, additionalModes = setOf(Mode.DESKTOP), controllerAsks = false))
    }

    @Test
    fun `device setup is asked only when something is left to change, right before the summary`() {
        val with = plannedSteps(Mode.GAMING, additionalModes = setOf(Mode.DESKTOP), controllerAsks = true, deviceSetup = true)
        assertEquals(listOf(OnboardingStep.CONTROLLER, OnboardingStep.DEVICE_SETUP, OnboardingStep.DONE), with.takeLast(3))
        assertTrue(OnboardingStep.DEVICE_SETUP !in plannedSteps(Mode.DESKTOP, additionalModes = emptySet(), deviceSetup = false))
    }

    @Test
    fun `every plan starts with the two questions and ends with the summary`() {
        listOf(
            plannedSteps(Mode.GAMING, additionalModes = emptySet()),
            plannedSteps(Mode.DESKTOP, additionalModes = setOf(Mode.GAMING), controllerAsks = false),
        ).forEach { steps ->
            assertEquals(listOf(OnboardingStep.MODE, OnboardingStep.HOME), steps.take(2))
            assertEquals(OnboardingStep.DONE, steps.last())
        }
    }

    @Test
    fun `all three real modes are selectable and optional modes are distinct`() {
        assertEquals(listOf(Mode.LAUNCHER, Mode.GAMING, Mode.DESKTOP), dev.droidtop.app.primarySetupModes())
        assertEquals(listOf(Mode.GAMING, Mode.DESKTOP), dev.droidtop.app.optionalSetupModes(Mode.LAUNCHER))
        assertEquals(listOf(Mode.DESKTOP), dev.droidtop.app.optionalSetupModes(Mode.GAMING))
        assertEquals(listOf(Mode.GAMING), dev.droidtop.app.optionalSetupModes(Mode.DESKTOP))
        assertEquals(setOf(Mode.DESKTOP), dev.droidtop.app.remainingSetupModes(setOf(Mode.GAMING, Mode.DESKTOP), Mode.GAMING))
    }

    @Test
    fun `Standard can be primary alone or with independently enabled app modes`() {
        val alone = plannedSteps(Mode.LAUNCHER, emptySet(), controllerAsks = false)
        assertEquals(listOf(OnboardingStep.MODE, OnboardingStep.HOME, OnboardingStep.DONE), alone)
        val gaming = plannedSteps(Mode.LAUNCHER, setOf(Mode.GAMING), controllerAsks = false)
        assertTrue(OnboardingStep.GAMES in gaming)
        assertTrue(OnboardingStep.DESKTOP_SETUP !in gaming)
        val desktop = plannedSteps(Mode.LAUNCHER, setOf(Mode.DESKTOP), controllerAsks = false)
        assertTrue(OnboardingStep.GAMES !in desktop)
        assertTrue(OnboardingStep.DESKTOP_SETUP in desktop)
        val all = plannedSteps(Mode.LAUNCHER, setOf(Mode.GAMING, Mode.DESKTOP), controllerAsks = false)
        assertTrue(OnboardingStep.GAMES in all && OnboardingStep.DESKTOP_SETUP in all)
    }

    @Test
    fun `Standard never advances without Android granting Home`() {
        assertTrue(!dev.droidtop.app.canLeaveHome(Mode.LAUNCHER, false))
        assertTrue(dev.droidtop.app.canLeaveHome(Mode.LAUNCHER, true))
        assertTrue(dev.droidtop.app.canLeaveHome(Mode.GAMING, false))
        assertTrue(dev.droidtop.app.canLeaveHome(Mode.DESKTOP, false))
    }

    @Test
    fun `old step names land on the merged step that holds the question`() {
        // A saved first run, or a Settings row built before the merge.
        assertEquals(OnboardingStep.HOME, OnboardingStep.byName("HOME_CHOICE"))
        assertEquals(OnboardingStep.HOME, OnboardingStep.byName("STANDARD_SETUP"))
        assertEquals(OnboardingStep.GAMES, OnboardingStep.byName("STORAGE_PERMISSION"))
        assertEquals(OnboardingStep.GAMES, OnboardingStep.byName("GAMES_FOLDERS"))
        assertEquals(OnboardingStep.MODE, OnboardingStep.byName("DEFAULT_MODE_CHOICE"))
        assertEquals(OnboardingStep.DONE, OnboardingStep.byName("WHAT_NEXT"))
        assertEquals(OnboardingStep.CONTROLLER, OnboardingStep.byName("CONTROLLER"))
        assertEquals(null, OnboardingStep.byName(null))
        assertEquals(null, OnboardingStep.byName("NOT_A_STEP"))
    }
}
