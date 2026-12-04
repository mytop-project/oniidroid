package dev.droidtop.shell.gamepad

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import dev.droidtop.library.settings.AsyncActionItem
import dev.droidtop.library.settings.CatalogGroup
import dev.droidtop.library.settings.CatalogScreen
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Updates row uses the real catalog input paths with a synthetic, no-install action. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalTestApi::class)
class CatalogSelfUpdateInputTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun touchInvokesTheUpdateActionOnce() {
        val calls = showOffer()
        rule.onNodeWithText("OniiDroid").performTouchInput { click() }
        assertInvokedOnce(calls)
    }

    @Test
    fun controllerConfirmInvokesTheUpdateActionOnce() {
        val calls = showOffer()
        rule.onRoot().performKeyInput { pressKey(Key.ButtonA) }
        assertInvokedOnce(calls)
    }

    private fun showOffer(): AtomicInteger {
        val calls = AtomicInteger()
        val offer = AsyncActionItem(
            id = "updates_droidtop",
            title = "OniiDroid",
            subtitle = "4092 → 4669",
            value = "Update",
            run = { _, _ ->
                calls.incrementAndGet()
                ""
            },
        )
        val screen = CatalogScreen(id = "updates-fixture", title = "Updates", groups = {
            listOf(CatalogGroup(id = "updates_view_all", title = "All · 1", items = listOf(offer)))
        })
        rule.setContent { CatalogNavigator(root = screen, onExit = {}) }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("OniiDroid").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText("OniiDroid").assertCountEquals(1)
        return calls
    }

    private fun assertInvokedOnce(calls: AtomicInteger) {
        rule.waitUntil(timeoutMillis = 5_000) { calls.get() > 0 }
        rule.runOnIdle { assertEquals(1, calls.get()) }
    }
}
