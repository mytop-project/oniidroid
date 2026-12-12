package dev.droidtop.runtime

import android.content.Context
import dev.droidtop.library.settings.CatalogPrefs
import kotlin.math.roundToInt

/**
 * Settings > Displays > Edge margin, one for each screen role (OniiDroid plan 2026-12-11, item 15, "Lapdock and
 * external monitor"): Off, then a border of 2, 4 or 6 percent of the screen on every side. Many TVs cut off the edges
 * of the picture over HDMI, so the menus' first and last rows and the clock fall off the glass; the margin draws
 * OniiDroid's windows inside that border. Off for a screen that shows the whole picture, as a Lapdock or a monitor does.
 */
object EdgeMargin {
    const val KEY_MAIN = "pref_display_edge_margin_main"
    const val KEY_COMPANION = "pref_display_edge_margin_companion"
    const val OFF = "0"

    /** The margins offered after Off, in percent of the screen's width and height on each side. */
    val PERCENTS = listOf(2, 4, 6)

    fun key(role: DisplayRole): String = if (role == DisplayRole.MAIN) KEY_MAIN else KEY_COMPANION

    /** The stored value for [role]: [OFF] or a percent as text. */
    fun value(context: Context, role: DisplayRole): String =
        CatalogPrefs.prefs(context).getString(key(role), OFF) ?: OFF

    fun set(context: Context, role: DisplayRole, value: String) {
        CatalogPrefs.prefs(context).edit().putString(key(role), value).apply()
    }

    /** The percent [value] stands for: 0 for Off or anything not offered. Pure. */
    fun percentOf(value: String?): Int = value?.toIntOrNull()?.takeIf { it in PERCENTS } ?: 0

    /** The margin's percent for the window on [displayId], by that screen's role ([InterfaceSize.roleOf]). */
    fun percentFor(context: Context, displayId: Int): Int =
        percentOf(value(context, InterfaceSize.roleOf(context, displayId)))

    /** The border in pixels, left and right then top and bottom, for a screen of [widthPx] by [heightPx]. Pure. */
    fun marginPx(widthPx: Int, heightPx: Int, percent: Int): Pair<Int, Int> =
        (widthPx * percent / 100f).roundToInt() to (heightPx * percent / 100f).roundToInt()
}
