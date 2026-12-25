package dev.droidtop.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import dev.droidtop.app.ui.DroidtopTheme
import dev.droidtop.shell.gamepad.WalkApplication
import dev.droidtop.shell.gamepad.query.LauncherSearchScreen
import dev.droidtop.ui.shared.LauncherSearchApp
import java.util.concurrent.atomic.AtomicReference
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The actual Standard search screen's existing appResultsKey, without resetting its query or opening another screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = WalkApplication::class, sdk = [34], qualifiers = "en-rUS-w960dp-h540dp-land-hdpi")
class LauncherSearchRefreshTest {
    @get:Rule val compose = createComposeRule()

    @Test fun heldQueryUpdatesOnInstallUpdateAndRemoval() {
        var revision by mutableStateOf(0L)
        val apps = AtomicReference(listOf("Example One"))
        compose.setContent {
            DroidtopTheme {
                LauncherSearchScreen(
                    initialText = "Example", games = emptyList(), calculator = false, androidPages = false,
                    appResultsKey = revision,
                    findApps = { query -> apps.get().filter { it.contains(query, ignoreCase = true) }
                        .map { LauncherSearchApp(it, it, icon = null, open = {}) } },
                    onOpen = {}, onDismiss = {},
                )
            }
        }
        fun waitFor(title: String) = compose.waitUntil(10_000) {
            compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
        }
        waitFor("Example One")
        compose.runOnIdle { apps.set(listOf("Example One", "Example Two")); revision++ }
        waitFor("Example Two")
        compose.runOnIdle { apps.set(listOf("Example One", "Example Updated")); revision++ }
        waitFor("Example Updated")
        compose.onNodeWithText("Example Two").assertDoesNotExist()
        compose.runOnIdle { apps.set(listOf("Example Updated")); revision++ }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Example One").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Example").assertExists()
    }
}
