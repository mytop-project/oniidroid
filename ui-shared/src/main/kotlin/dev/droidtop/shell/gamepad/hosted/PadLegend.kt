package dev.droidtop.shell.gamepad.hosted

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.droidtop.shell.gamepad.Keycap
import dev.droidtop.shell.gamepad.MenuTokens
import dev.droidtop.shell.gamepad.input.GamepadAction
import dev.droidtop.shell.gamepad.input.GamepadKeyMap

/**
 * The buttons a surface answers, named and not tappable: a legend for chrome whose presses arrive from
 * the activity rather than from a window of its own (Desktop's taskbar), where a tap on a real hint
 * pill would have nowhere to go. [labelColor] is the host's ink, since the host is not always dark.
 */
@Composable
fun PadLegend(
    items: List<Pair<GamepadAction, String>>,
    modifier: Modifier = Modifier,
    labelColor: Color = MenuTokens.OnSurfaceMuted,
) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        items.forEach { (action, label) ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Keycap(GamepadKeyMap.labelFor(action))
                Text(label, color = labelColor, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
            }
        }
    }
}
