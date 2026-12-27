package dev.droidtop.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.droidtop.app.ui.DroidtopTheme
import dev.droidtop.shell.gamepad.WalkApplication
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = WalkApplication::class, sdk = [34], qualifiers = "en-rUS-w960dp-h540dp-land-hdpi")
class CompanionSheetFrameTest {
    @get:Rule val compose = createComposeRule()

    @Test fun blankContentDoesNotCloseAndOnlyRealControlsHaveClickActions() {
        var closes = 0
        var presses = 0
        compose.setContent {
            DroidtopTheme {
                CompanionSheetFrame(onClose = { closes++ }) { shield ->
                    Box(shield.align(Alignment.BottomEnd).size(280.dp, 220.dp).testTag("panel")) {
                        Text("Test control", Modifier.align(Alignment.BottomEnd).clickable { presses++ })
                    }
                }
            }
        }
        val panel = compose.onNodeWithTag("panel")
        panel.assertHasNoClickAction()
        panel.performTouchInput { click(Offset(width / 2f, height / 2f)) }
        compose.runOnIdle { assertEquals(0, closes); assertEquals(0, presses) }
        compose.onNodeWithText("Test control").performClick()
        compose.runOnIdle { assertEquals(0, closes); assertEquals(1, presses) }
        compose.onNodeWithContentDescription("Close companion").assertHasClickAction()
        compose.onRoot().performTouchInput { click(Offset(10f, 10f)) }
        compose.runOnIdle { assertEquals(1, closes); assertEquals(1, presses) }
    }
}
