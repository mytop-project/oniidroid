package dev.droidtop.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.droidtop.library.settings.CatalogScreen
import dev.droidtop.shell.gamepad.CatalogNavigator
import dev.droidtop.shell.gamepad.LocalShellWindow
import dev.droidtop.shell.gamepad.currentShellWindow
import dev.droidtop.shell.gamepad.groundBackground
import dev.droidtop.shell.gamepad.input.FocusedHintRow
import dev.droidtop.shell.gamepad.input.FocusedHints
import dev.droidtop.shell.gamepad.input.GamepadAction
import dev.droidtop.shell.gamepad.input.HintBinding
import dev.droidtop.shell.gamepad.input.LocalFocusedHints

/** The same focused hints as the in-shell catalogs, including modal overrides. */
@Composable
internal fun StandaloneCatalogContent(
    root: CatalogScreen,
    onExit: () -> Unit,
    refreshKey: Any?,
) {
    val hints = remember { FocusedHints() }
    CompositionLocalProvider(
        LocalShellWindow provides currentShellWindow(),
        LocalFocusedHints provides hints,
    ) {
        Column(Modifier.fillMaxSize().groundBackground()) {
            Box(Modifier.weight(1f)) {
                CatalogNavigator(root = root, onExit = onExit, refreshKey = refreshKey)
            }
            FocusedHintRow(fallback = listOf(HintBinding(GamepadAction.B, stringResource(R.string.catalog_hint_back))))
        }
    }
}
