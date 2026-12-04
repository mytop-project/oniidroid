package dev.droidtop.shell.desktop

import androidx.compose.runtime.Composable
import dev.droidtop.library.LibraryEntry

/** The app's PC launch action and the install offer it can open. */
class DesktopPcActions(val launch: (LibraryEntry) -> Unit, val offer: @Composable () -> Unit)
