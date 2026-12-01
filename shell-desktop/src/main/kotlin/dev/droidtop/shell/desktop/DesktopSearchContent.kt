package dev.droidtop.shell.desktop

import androidx.compose.runtime.Composable
import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.settings.CatalogScreen
import dev.droidtop.ui.shared.LauncherSearchApp

typealias DesktopSearchContent = @Composable (
    initialText: String,
    games: List<LibraryEntry>?,
    findApps: suspend (String) -> List<LauncherSearchApp>,
    appResultsKey: Any?,
    onOpen: (LibraryEntry) -> Unit,
    settingsRoot: CatalogScreen?,
    onDismiss: () -> Unit,
) -> Unit
