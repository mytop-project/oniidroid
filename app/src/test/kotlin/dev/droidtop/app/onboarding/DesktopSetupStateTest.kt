package dev.droidtop.app.onboarding

import dev.droidtop.app.DesktopForward
import dev.droidtop.app.DesktopSetupState
import dev.droidtop.app.OnboardingStep
import dev.droidtop.app.appModesOnAfterOnboarding
import dev.droidtop.app.canFinishWithPrimary
import dev.droidtop.app.desktopForward
import dev.droidtop.app.plannedSteps
import dev.droidtop.library.settings.Mode
import org.junit.Assert.*
import org.junit.Test

class DesktopSetupStateTest {
    @Test fun `unknown capability never offers a forward transition`() {
        for (mode in Mode.entries) {
            for (reEntry in listOf(false, true)) {
                assertNull(desktopForward(DesktopSetupState.PENDING, mode, reEntry))
                assertNull(desktopForward(DesktopSetupState.DECLINED, mode, reEntry))
                assertEquals(DesktopForward.ADVANCE, desktopForward(DesktopSetupState.AVAILABLE, mode, reEntry))
            }
        }
    }

    @Test fun `failed Desktop primary needs deliberate selection but optional and reentry can continue`() {
        assertEquals(DesktopForward.CHOOSE_PRIMARY, desktopForward(DesktopSetupState.UNAVAILABLE, Mode.DESKTOP, false))
        assertEquals(DesktopForward.ADVANCE, desktopForward(DesktopSetupState.UNAVAILABLE, Mode.DESKTOP, true))
        assertEquals(DesktopForward.ADVANCE, desktopForward(DesktopSetupState.UNAVAILABLE, Mode.GAMING, false))
        assertEquals(DesktopForward.ADVANCE, desktopForward(DesktopSetupState.UNAVAILABLE, Mode.LAUNCHER, false))
    }

    @Test fun `a failed optional Desktop leaves its setup page in history but removes irrelevant keyboard`() {
        for (state in DesktopSetupState.entries) {
            val steps = plannedSteps(
                Mode.GAMING, setOf(Mode.DESKTOP), controllerAsks = false, desktopState = state,
            )
            val desktopIndex = steps.indexOf(OnboardingStep.DESKTOP_SETUP)
            assertTrue(desktopIndex > 0)
            assertEquals(
                if (state == DesktopSetupState.PENDING || state == DesktopSetupState.AVAILABLE)
                    OnboardingStep.KEYBOARD else OnboardingStep.DONE,
                steps[desktopIndex + 1],
            )
        }
    }

    @Test fun `primary and enabled modes cannot advertise a failed or pending Desktop`() {
        for (state in DesktopSetupState.entries) {
            val available = state == DesktopSetupState.AVAILABLE
            assertEquals(available, canFinishWithPrimary(Mode.DESKTOP, state))
            assertEquals(
                if (available) setOf(Mode.DESKTOP) else emptySet<Mode>(),
                appModesOnAfterOnboarding(false, true, state.canRun, Mode.DESKTOP),
            )
            assertEquals(
                if (available) setOf(Mode.DESKTOP) else emptySet<Mode>(),
                appModesOnAfterOnboarding(false, false, state.canRun, Mode.DESKTOP),
            )
            assertTrue(canFinishWithPrimary(Mode.GAMING, state))
            assertTrue(canFinishWithPrimary(Mode.LAUNCHER, state))
            assertEquals(
                if (available) setOf(Mode.GAMING, Mode.DESKTOP) else setOf(Mode.GAMING),
                appModesOnAfterOnboarding(true, true, state.canRun, Mode.GAMING),
            )
        }
    }
}
