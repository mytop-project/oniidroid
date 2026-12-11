package dev.droidtop.app

import dev.windowcast.WindowInfo

/**
 * What the stream screen offers when no window was asked for (docs/SPEC.md 7a, "Whole desktop"): the
 * computer's whole screens first, then its program windows. A dialog, popup or menu is part of its
 * program's window and is not offered on its own. Plain Kotlin, so it is tested off the device.
 */
internal object RemoteChoices {
    /** windowcast's kind for a whole display (protocol 17 and later); older hosts list none. */
    const val DISPLAY = "display"

    private val PARTS = setOf("dialog", "popup", "menu")

    /** The windows to offer, whole screens first, each with a picture to show. */
    fun offered(list: List<WindowInfo>): List<WindowInfo> {
        val shown = list.filter { it.width > 0 && it.height > 0 && it.kind !in PARTS }
        val (screens, windows) = shown.partition { it.kind == DISPLAY }
        return screens + windows
    }

    /** The line a choice shows: "Whole desktop" (numbered when there are more screens), else the window's title. */
    fun label(window: WindowInfo, offered: List<WindowInfo>): String {
        if (window.kind != DISPLAY) return window.title.ifEmpty { window.appId }
        val screens = offered.filter { it.kind == DISPLAY }
        if (screens.size < 2) return "Whole desktop"
        val name = window.title.takeIf { it.isNotBlank() } ?: "Screen ${screens.indexOf(window) + 1}"
        return "Whole desktop: $name"
    }
}
