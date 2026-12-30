package dev.droidtop.app

import android.view.KeyEvent
import dev.droidtop.library.credentials.handoff.DebugButton
import dev.droidtop.library.credentials.handoff.DebugPad
import dev.droidtop.library.credentials.handoff.DebugTapResult
import org.pocketworkstation.pckeyboard.remote.RemoteTyping

/**
 * Where a Remote debug tap lands (mytop-project/tracker#927, first slice): the Gaming shell's own window, through the
 * same `dispatchKeyEvent` a real pad's key takes ([MainActivity.remoteDebugTap], from [ForegroundShell.current]), as a
 * key down and key up with the gamepad as source. Nothing else is reached: no other window, no shell command, no
 * key code from the peer (the table in [keyCode] is the console's, and a [DebugButton] is a closed list).
 *
 * Everything is decided on the main thread, in one step with the dispatch: the session is still the paired one, the
 * current shell is alive, in Gaming mode, the top resumed activity and the window with focus. A game, any other app or
 * any other screen of droidtop in front means a refusal that says so, and nothing is dispatched.
 */
internal object RemoteDebugPad : DebugPad {
    const val NOT_SHELL = "The Gaming shell is not in front on the console. Leave the Remote debug screen and close any game or app"
    const val SESSION_OVER = "The Remote debug session has ended"
    const val NO_ANSWER = "The console did not answer in time"

    override fun tap(button: DebugButton, live: () -> Boolean): DebugTapResult =
        try {
            RemoteTyping.MainThread.call { tapOnMain(button, live) }
        } catch (e: java.io.IOException) {
            DebugTapResult.Refused(NO_ANSWER)
        }

    private fun tapOnMain(button: DebugButton, live: () -> Boolean): DebugTapResult {
        if (!live()) return DebugTapResult.Refused(SESSION_OVER)
        val shell = ForegroundShell.current() as? MainActivity
        if (shell == null || !shell.remoteDebugReady()) return DebugTapResult.Refused(NOT_SHELL)
        return DebugTapResult.Accepted(shell.remoteDebugTap(button))
    }

    /** A tap through the actual Gaming window's key dispatch. The release is always delivered, even when down is unhandled. */
    fun dispatchTap(button: DebugButton, dispatch: (KeyEvent) -> Boolean): Boolean {
        val code = keyCode(button)
        val downTime = android.os.SystemClock.uptimeMillis()
        fun event(action: Int) = KeyEvent(
            downTime, android.os.SystemClock.uptimeMillis(), action, code, 0, 0,
            android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_GAMEPAD,
        )
        return try {
            dispatch(event(KeyEvent.ACTION_DOWN))
        } finally {
            dispatch(event(KeyEvent.ACTION_UP))
        }
    }

    /** Physical Android pad button positions; the shell applies its own layout and routing normally. */
    private fun keyCode(button: DebugButton): Int = when (button) {
        DebugButton.A -> KeyEvent.KEYCODE_BUTTON_A
        DebugButton.B -> KeyEvent.KEYCODE_BUTTON_B
        DebugButton.X -> KeyEvent.KEYCODE_BUTTON_X
        DebugButton.Y -> KeyEvent.KEYCODE_BUTTON_Y
        DebugButton.UP -> KeyEvent.KEYCODE_DPAD_UP
        DebugButton.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
        DebugButton.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
        DebugButton.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
        DebugButton.START -> KeyEvent.KEYCODE_BUTTON_START
        DebugButton.SELECT -> KeyEvent.KEYCODE_BUTTON_SELECT
        DebugButton.L1 -> KeyEvent.KEYCODE_BUTTON_L1
        DebugButton.R1 -> KeyEvent.KEYCODE_BUTTON_R1
        DebugButton.L2 -> KeyEvent.KEYCODE_BUTTON_L2
        DebugButton.R2 -> KeyEvent.KEYCODE_BUTTON_R2
        DebugButton.L3 -> KeyEvent.KEYCODE_BUTTON_THUMBL
        DebugButton.R3 -> KeyEvent.KEYCODE_BUTTON_THUMBR
    }
}
