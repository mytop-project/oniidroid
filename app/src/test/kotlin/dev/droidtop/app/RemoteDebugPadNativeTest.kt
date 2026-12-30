package dev.droidtop.app

import android.app.Application
import android.view.InputDevice
import android.view.KeyEvent
import dev.droidtop.library.credentials.handoff.DebugButton
import dev.droidtop.shell.gamepad.input.GamepadAction
import dev.droidtop.shell.gamepad.input.GamepadKeyMap
import dev.droidtop.shell.gamepad.input.PadGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The actual Android source/press/release pair goes through the same PadGate as Gaming, with no real device input. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RemoteDebugPadNativeTest {
    @Test fun triggersAndStickClicksReachNativePadGateAsTheirRealActions() {
        val received = mutableListOf<KeyEvent>()
        val gate = PadGate(deliver = { received += it; true })
        val actions = listOf(
            DebugButton.L2 to GamepadAction.L2,
            DebugButton.R2 to GamepadAction.R2,
            DebugButton.L3 to GamepadAction.L3,
            DebugButton.R3 to GamepadAction.R3,
        )
        try {
            for ((button, action) in actions) {
                received.clear()
                assertTrue(RemoteDebugPad.dispatchTap(button, gate::dispatchKey))
                assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), received.map { it.action })
                received.forEach { event ->
                    assertEquals(InputDevice.SOURCE_GAMEPAD, event.source)
                    assertEquals(action, GamepadKeyMap.physicalAction(event.keyCode))
                }
                assertEquals(received.first().downTime, received.last().downTime)
            }
        } finally {
            gate.cancel()
        }
    }

    @Test fun unhandledDownStillDeliversRelease() {
        val received = mutableListOf<KeyEvent>()
        assertFalse(RemoteDebugPad.dispatchTap(DebugButton.R2) { received += it; false })
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), received.map { it.action })
        assertTrue(received.all { it.keyCode == KeyEvent.KEYCODE_BUTTON_R2 })
    }
}
