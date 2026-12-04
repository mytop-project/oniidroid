package dev.droidtop.app

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.droidtop.shell.gamepad.requestFocusWhenAttached

@Composable
internal fun ThemeRecoveryNotice(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val safeMode by dev.droidtop.library.theme.ThemeSafeMode.activeFlow.collectAsState()
    val bannerFocus = remember { FocusRequester() }
    if (safeMode) {
        val retry = { dev.droidtop.library.diagnostics.CrashRecovery.retryTheme(context) }
        var bannerFocused by remember { mutableStateOf(false) }
        dev.droidtop.ui.shared.NoticeCard(
            notice = dev.droidtop.library.settings.Notice(
                tone = dev.droidtop.library.settings.NoticeTone.Caution,
                title = "Safe mode",
                body = "The theme is off after repeated failed starts. Your theme choice is saved.",
                action = dev.droidtop.library.settings.NoticeAction("Use theme") { retry() },
            ),
            placement = dev.droidtop.library.settings.NoticePlacement.Page,
            onAction = retry,
            modifier = modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .then(
                    if (bannerFocused) {
                        Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                    } else {
                        Modifier
                    },
                )
                .onFocusChanged { bannerFocused = it.isFocused }
                .focusRequester(bannerFocus)
                .onPreviewKeyEvent { event ->
                    val confirm = org.pocketworkstation.pckeyboard.FaceKeys.isConfirm(event.nativeKeyEvent.keyCode)
                    if (confirm && event.type == KeyEventType.KeyUp) retry()
                    confirm
                },
        )
        LaunchedEffect(Unit) {
            requestFocusWhenAttached(bannerFocus, "Safe mode notice")
        }
    }
}
