package dev.droidtop.library.theme

// The theme model itself (EsDeTheme, EsDeThemeElement, EsDeThemeValue and the typed getters) is mytop-ui's shared
// library (vendor/mytop-ui/components, dev/droidtop/library/theme), compiled into this module. What stays here asks
// Android's file system, which common code cannot.

/**
 * Whether this path is a file, asked once and kept. ES-DE checks a path exists when it applies the theme, not while
 * drawing; a theme's files do not change under a parse (a theme update drops the parse), so [ThemeAssets.loadTheme]
 * asks every path of a parse once, off the main thread, and the renderer only reads the answer.
 */
val EsDeThemeValue.Path.isFile: Boolean
    get() = exists { java.io.File(it).isFile }

/** [pathOrNull], but only when that file exists (see [EsDeThemeValue.Path.isFile]). */
fun EsDeThemeElement?.existingPathOrNull(name: String): String? =
    this?.valueOrNull<EsDeThemeValue.Path>(name)?.takeIf { it.isFile }?.resolved

/** Asks every path in this parse whether it exists, so drawing never has to; see [EsDeThemeValue.Path.isFile]. */
internal fun EsDeTheme.checkPaths() {
    for (view in views.values) {
        for (element in view.elements.values) {
            for (value in element.properties.values) (value as? EsDeThemeValue.Path)?.isFile
        }
    }
}
