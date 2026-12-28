package dev.droidtop.shell.desktop

/**
 * The one piece of Desktop chrome that is showing over the desktop: the Start menu, the Quick Menu, the windows
 * sheet, the search or a game's page. Only one is current at a time, so a pad button, a key, the taskbar or a launch
 * request can never leave two of them stacked.
 */
internal sealed interface DesktopDestination {
    data object None : DesktopDestination
    data object Start : DesktopDestination
    data object Quick : DesktopDestination
    data object Windows : DesktopDestination
    data class Search(val initialText: String = "") : DesktopDestination
    data class GamePage(val id: String) : DesktopDestination
}

/**
 * The current [destination] and the [generation] of the open that made it current. Every [open] advances the
 * generation, even to the same destination, so a dismiss made by an older instance ([dismiss] with its generation)
 * cannot close a newer one. Pure and immutable: the shell keeps one of these in a single mutable state.
 */
internal data class DesktopChromeState(
    val destination: DesktopDestination = DesktopDestination.None,
    val generation: Long = 0L,
) {
    /** [next] replaces whatever is current, as a new instance. */
    fun open(next: DesktopDestination): DesktopChromeState = DesktopChromeState(next, generation + 1)

    /** A handoff belongs only to the still-current originating instance. */
    fun handoff(forGeneration: Long, next: DesktopDestination): DesktopChromeState =
        if (isCurrent(forGeneration)) open(next) else this

    /** Closes the instance opened as [forGeneration]; any other generation (older or newer) is left as it is. */
    fun dismiss(forGeneration: Long): DesktopChromeState =
        if (forGeneration == generation && destination != DesktopDestination.None) {
            copy(destination = DesktopDestination.None)
        } else {
            this
        }

    fun isCurrent(forGeneration: Long): Boolean = forGeneration == generation && destination != DesktopDestination.None
}
