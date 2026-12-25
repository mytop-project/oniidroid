package dev.droidtop.library.settings

/**
 * droidtop's three UI modes. One process hosts all of them, so the whole
 * point of this file is that a mode a person has turned off contributes
 * NO running code: no Application-level initialiser, no service, no
 * bound system component, no scan (docs/SPEC.md, "Modes and what each
 * contributes").
 *
 * [id] is the wire value: it travels in
 * [dev.droidtop.shell.standard.BackButtonMenu.EXTRA_MODE] and is what the
 * last-mode/default-mode preferences store.
 */
enum class Mode(val id: String, val label: String) {
    /** The Launcher3 fork: home screen, app drawer, widgets. */
    LAUNCHER("standard", "Mobile"),

    /** The gaming shell: ES-DE theme engine, Quick Menu, PC surface, scraper. */
    GAMING("gaming", "Gaming"),

    /** Containers, the Wine/Linux desktop, window streaming. */
    DESKTOP("desktop", "Desktop"),
    ;

    companion object {
        @JvmStatic
        fun byId(id: String?): Mode? = entries.firstOrNull { it.id == id }
    }
}
