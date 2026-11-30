package dev.droidtop.shell.gamepad

import dev.droidtop.library.settings.words
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.droidtop.library.EnginehostRunOption
import dev.droidtop.library.EngineHost
import dev.droidtop.shell.gamepad.input.GamepadAction
import dev.droidtop.shell.gamepad.input.GatePadInThisDialog

private class EnginehostChoiceRequest(
    val game: String,
    val options: List<EnginehostRunOption>,
    val onChosen: (EnginehostRunOption) -> Unit,
)

@Composable
fun EnginehostChoiceHost(onCancel: () -> Unit = {}) {
    var pending by remember { mutableStateOf<EnginehostChoiceRequest?>(null) }
    DisposableEffect(Unit) {
        val chooser: (java.io.File, List<EnginehostRunOption>, (EnginehostRunOption) -> Unit) -> Unit =
            { folder, options, onChosen -> pending = EnginehostChoiceRequest(folder.name, options, onChosen) }
        EngineHost.runOptionChooser = chooser
        onDispose {
            if (EngineHost.runOptionChooser === chooser) EngineHost.runOptionChooser = null
        }
    }
    pending?.let { request ->
        key(request) {
            EnginehostChoiceDialog(
                request,
                onPick = { option ->
                    if (pending === request) {
                        pending = null
                        request.onChosen(option)
                    }
                },
                onCancel = {
                    if (pending === request) {
                        pending = null
                        onCancel()
                    }
                },
            )
        }
    }
}

@Composable
private fun EnginehostChoiceDialog(
    request: EnginehostChoiceRequest,
    onPick: (EnginehostRunOption) -> Unit,
    onCancel: () -> Unit,
) {
    var selected by remember { mutableIntStateOf(request.options.indexOfFirst { !it.needsApproval }.coerceAtLeast(0)) }
    val options = request.options.map {
        DialogChoice(it.label, detail = if (it.needsApproval) "Approval required in Enginehost" else null)
    }
    val groups = listOf(options, listOf(DialogChoice("Cancel")))
    fun choose(index: Int) {
        val option = request.options.getOrNull(index)
        if (option == null) onCancel() else onPick(option)
    }

    val window = currentShellWindow()
    CompositionLocalProvider(LocalShellWindow provides window) {
        ShellDialog(onDismissRequest = onCancel) {
            GatePadInThisDialog()
            MenuPanel(
                modifier = Modifier.width(window.panelWidth(440.dp)),
                title = words(R.string.gamepad_choose_enginehost_runtime),
                focusLabel = "Enginehost runtime chooser",
                onPad = { press ->
                    when (press.action) {
                        GamepadAction.UP, GamepadAction.DOWN -> selected = menuMove(selected, request.options.size + 1, press)
                        GamepadAction.A -> choose(selected)
                        GamepadAction.B -> onCancel()
                        else -> Unit
                    }
                    true
                },
            ) {
                Text(request.game, color = MenuTokens.OnSurfaceMuted, style = TypeRole.supporting)
                DialogChoices(groups, selected) { choose(it) }
            }
        }
    }
}
