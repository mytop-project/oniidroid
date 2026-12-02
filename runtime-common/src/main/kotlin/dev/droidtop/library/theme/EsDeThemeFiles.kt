package dev.droidtop.library.theme

import java.io.File

/** Resolves an existing theme asset using the Android host filesystem. */
fun EsDeThemeElement?.existingPathOrNull(name: String): String? =
    this?.valueOrNull<EsDeThemeValue.Path>(name)?.takeIf { it.exists(::isThemeFile) }?.resolved

/** Warms the path answers off the main thread before the theme is composed. */
internal fun EsDeTheme.checkPaths() {
    for (view in views.values) {
        for (element in view.elements.values) {
            for (value in element.properties.values) (value as? EsDeThemeValue.Path)?.exists(::isThemeFile)
        }
    }
}

internal fun isThemeFile(path: String): Boolean = File(path).isFile
