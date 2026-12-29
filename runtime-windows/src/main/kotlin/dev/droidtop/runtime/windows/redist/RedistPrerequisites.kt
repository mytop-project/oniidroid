package dev.droidtop.runtime.windows.redist

import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.droidtop.library.theme.RoleTokens
import dev.droidtop.runtime.windows.R

/**
 * An unresolved game-supplied prerequisite is not an admitted installer.
 * Metadata identification and a remembered licence are not execution approval.
 * Until a trusted verifier is available, this screen only lets the person
 * continue the game without installing anything, or cancel the launch.
 */
internal class RedistPrerequisites(
    private val activity: Activity,
    private val parent: FrameLayout,
    private val chrome: () -> RoleTokens.Set?,
) {
    private var sheet: View? = null
    private var buttons: List<Button> = emptyList()
    private var onAnswer: ((Boolean) -> Unit)? = null

    // All methods run on the Activity's main thread; no startup worker waits
    // on an installer or a dialog that may outlive the Activity.
    fun show(titles: List<String>, answered: (Boolean) -> Unit) {
        check(sheet == null)
        require(titles.isNotEmpty())
        val tokens = chrome()
        val ground = tokens?.color("surface") ?: Color.rgb(24, 24, 24)
        val ink = tokens?.color("onSurface") ?: Color.WHITE
        val pad = (16 * activity.resources.displayMetrics.density).toInt()
        val title = TextView(activity).apply {
            setText(R.string.redist_prerequisites_title)
            setTextColor(ink)
            textSize = 20f
        }
        val body = TextView(activity).apply {
            text = activity.getString(R.string.redist_prerequisites_body, titles.distinct().joinToString("\n"))
            setTextColor(ink)
        }
        val bodyScroll = ScrollView(activity).apply { addView(body) }
        val proceed = Button(activity).apply {
            setText(R.string.redist_prerequisites_continue)
            setOnClickListener { answer(true) }
        }
        val cancel = Button(activity).apply {
            setText(R.string.redist_prerequisites_cancel)
            setOnClickListener { answer(false) }
        }
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(proceed, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(cancel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ground)
            setPadding(pad, pad, pad, pad)
            addView(title)
            addView(bodyScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(row)
        }
        // Bounded panel height keeps the actions reachable even on a small
        // handheld or when several prerequisites are unresolved.
        val height = (activity.resources.displayMetrics.heightPixels * 0.75f).toInt()
        parent.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, height, Gravity.CENTER).apply {
            leftMargin = pad * 2
            rightMargin = pad * 2
        })
        sheet = card
        buttons = listOf(proceed, cancel)
        onAnswer = answered
        cancel.requestFocus()
    }

    private fun answer(proceed: Boolean) {
        val callback = onAnswer ?: return
        close()
        callback(proceed)
    }

    /** On Activity destruction remove the pending callback without starting anything. */
    fun close() {
        sheet?.let(parent::removeView)
        sheet = null
        buttons = emptyList()
        onAnswer = null
    }

    fun dismiss(): Boolean {
        if (sheet == null) return false
        answer(false)
        return true
    }

    /** The sheet owns confirm, back and directional focus. */
    fun onKey(event: KeyEvent): Boolean {
        if (sheet == null) return false
        if (event.action != KeyEvent.ACTION_UP) return true
        val focused = buttons.indexOfFirst { it.isFocused }.let { if (it < 0) 1 else it }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN ->
                buttons.getOrNull(1 - focused)?.requestFocus()
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER ->
                buttons.getOrNull(focused)?.performClick()
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> answer(false)
        }
        return true
    }
}
