package dev.droidtop.app

import dev.droidtop.library.settings.Mode

/**
 * The steps, after the merge of 2026-10-01 (owner: "some pages should be
 * merged"): the home-screen question and the launcher list are one step,
 * the storage permission and the folders are one step, and "what to set
 * up" and "what to open into" are one step that doubles as the welcome.
 */
internal enum class OnboardingStep {
    MODE, HOME, SCREENS, GAMES, APPEARANCE, DESKTOP_SETUP, KEYBOARD, CONTROLLER, DEVICE_SETUP, DONE;

    companion object {
        /**
         * A step by name, accepting the names the flow used before the
         * merge: a saved first run, or a Settings row built against them,
         * lands on the merged step that now holds that question.
         */
        fun byName(name: String?): OnboardingStep? = when (name) {
            null, "" -> null
            "WELCOME", "CONFIGURE_MORE", "DEFAULT_MODE_CHOICE" -> MODE
            "HOME_CHOICE", "STANDARD_SETUP", "ALTERNATIVE_SETUP" -> HOME
            "STORAGE_PERMISSION", "GAMES_FOLDERS" -> GAMES
            "WHAT_NEXT" -> DONE
            else -> entries.firstOrNull { it.name == name }
        }
    }
}

/** Pending is not a failure, and declining is a deliberate answer to a failed check. */
internal enum class DesktopSetupState {
    PENDING, AVAILABLE, UNAVAILABLE, DECLINED;

    val canRun: Boolean get() = this == AVAILABLE
    val offersKeyboard: Boolean get() = this == PENDING || this == AVAILABLE
}

internal enum class DesktopForward { ADVANCE, CHOOSE_PRIMARY }

internal fun desktopForward(
    state: DesktopSetupState,
    primary: Mode,
    reEntry: Boolean,
): DesktopForward? = when (state) {
    DesktopSetupState.PENDING, DesktopSetupState.DECLINED -> null
    DesktopSetupState.AVAILABLE -> DesktopForward.ADVANCE
    DesktopSetupState.UNAVAILABLE ->
        if (primary == Mode.DESKTOP && !reEntry) DesktopForward.CHOOSE_PRIMARY else DesktopForward.ADVANCE
}

/** Do not offer or persist a primary Desktop that the device has not proved it can run. */
internal fun canFinishWithPrimary(primary: Mode, desktop: DesktopSetupState): Boolean =
    primary != Mode.DESKTOP || desktop.canRun

/**
 * The steps this run will actually present, given the answers so far.
 * Progress is stated against THIS list, so "Step 3 of 6" counts the real
 * steps (owner, 2026-10-01): a person who is not setting up Desktop is
 * never told there are steps left that they will not see. The total
 * changes with the first answer, or when Desktop capability rules out its keyboard step.
 *
 * It is also the pipeline itself: [OnboardingScreen] advances to the
 * next entry after the current one instead of carrying a second,
 * separate `when` that could disagree with the count.
 */
internal fun plannedSteps(
    opensInto: Mode,
    additionalModes: Set<Mode>,
    controllerAsks: Boolean = true,
    // Two screens connected when the run started: then which one the menus go on is asked (mytop-project/tracker#598).
    twoScreens: Boolean = false,
    // Android settings droidtop can change itself are left to change, and a shell can do it (mytop-project/tracker#816).
    deviceSetup: Boolean = false,
    desktopState: DesktopSetupState = DesktopSetupState.PENDING,
): List<OnboardingStep> = buildList {
    val gaming = opensInto == Mode.GAMING || Mode.GAMING in additionalModes
    val desktop = opensInto == Mode.DESKTOP || Mode.DESKTOP in additionalModes
    add(OnboardingStep.MODE)
    add(OnboardingStep.HOME)
    // Detection can only guess which panel is which (SPEC 4c), so a person with two says, before any mode's own pages.
    if (twoScreens) add(OnboardingStep.SCREENS)
    // Each mode's own steps together, in the order its pages are needed.
    if (gaming) {
        add(OnboardingStep.GAMES)
        add(OnboardingStep.APPEARANCE)
    }
    if (desktop) {
        add(OnboardingStep.DESKTOP_SETUP)
        // The keyboard is Desktop's: its reason is terminals and Windows
        // programs. Asked of a Gaming-only run, it was a question about
        // software the person had just said they did not want (rig,
        // dq-coordinator-24, finding 10).
        if (desktopState.offersKeyboard) add(OnboardingStep.KEYBOARD)
    }
    // The pad is how the shell itself is driven, whichever mode is set up. It is a step only when
    // there is a question: with none attached there is nothing to map, and a pad droidtop already
    // identified is a fact the last screen states (2026-10-03).
    if (controllerAsks) add(OnboardingStep.CONTROLLER)
    // Both modes': the HOME combos are Gaming's, the child-process limit Desktop's and Windows games' (SPEC "Device setup").
    if (deviceSetup) add(OnboardingStep.DEVICE_SETUP)
    add(OnboardingStep.DONE)
}

/** What the scaffold's progress line and bar show: this step's place in the plan. */
internal data class StepProgress(val number: Int, val count: Int)

/**
 * Which of the two app-hosted modes are ON once onboarding finishes
 * (docs/SPEC.md 7b, "What droidtop opens into"). The answer IS the
 * switch: a mode not set up is switched off, and a switched-off mode
 * runs no code (SPEC 2c, Rule 1). Written only at the end, so leaving
 * part-way changes no mode.
 *
 * Desktop is also left off when its capability check failed on this
 * device, even when requested as primary. Finishing is blocked until an
 * unavailable primary has been reconsidered. A Gaming primary is on.
 */
internal fun appModesOnAfterOnboarding(
    configureGaming: Boolean,
    configureDesktop: Boolean,
    desktopCapable: Boolean,
    opensInto: Mode,
): Set<Mode> = buildSet {
    if (configureGaming) add(Mode.GAMING)
    // Ticked, but the capability check said it cannot run here: switching
    // it on would only offer a mode that opens onto its own failure.
    if ((configureDesktop || opensInto == Mode.DESKTOP) && desktopCapable) add(Mode.DESKTOP)
    if (opensInto == Mode.GAMING) add(Mode.GAMING)
}


/** Only distinct app-hosted extras; Android Home is not an additional mode checkbox. */
internal fun optionalSetupModes(primary: Mode): List<Mode> =
    listOf(Mode.GAMING, Mode.DESKTOP).filter { it != primary }

internal fun primarySetupModes(): List<Mode> = listOf(Mode.LAUNCHER, Mode.GAMING, Mode.DESKTOP)

internal fun remainingSetupModes(selected: Set<Mode>, primary: Mode): Set<Mode> =
    selected.intersect(optionalSetupModes(primary).toSet())

internal fun canLeaveHome(primary: Mode, roleHeld: Boolean): Boolean =
    primary != Mode.LAUNCHER || roleHeld
