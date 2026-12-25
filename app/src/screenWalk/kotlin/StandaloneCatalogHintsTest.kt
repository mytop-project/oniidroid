package dev.droidtop.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import dev.droidtop.app.ui.DroidtopTheme
import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.CatalogGroup
import dev.droidtop.library.settings.CatalogScreen
import dev.droidtop.shell.gamepad.WalkApplication
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = WalkApplication::class, sdk = [34], qualifiers = "en-rUS-w960dp-h540dp-land-hdpi")
class StandaloneCatalogHintsTest {
    @get:Rule val compose = createComposeRule()

    private fun show(item: ActionItem) {
        val screen = CatalogScreen("test-plugins", "Plugins", groups = {
            listOf(CatalogGroup("plugins", null, listOf(item)))
        })
        compose.setContent {
            DroidtopTheme { StandaloneCatalogContent(screen, onExit = {}, refreshKey = null) }
        }
        compose.waitUntil(5000) {
            compose.onAllNodesWithText(item.title).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    @Test fun inertRowDoesNotPromiseSelectOrInfo() {
        show(ActionItem("empty", "No plugins installed"))
        compose.onNodeWithText("Select").assertDoesNotExist()
        compose.onNodeWithText("Info").assertDoesNotExist()
        compose.onNodeWithText("Back").assertExists()
    }

    @Test fun actionableRowOffersItsActualHints() {
        show(ActionItem("review", "Review plugin", subtitle = "Inspect requested access", run = {}))
        compose.onNodeWithText("Select").assertExists()
        compose.onNodeWithText("Info").assertExists()
        compose.onNodeWithText("Back").assertExists()
    }
}
