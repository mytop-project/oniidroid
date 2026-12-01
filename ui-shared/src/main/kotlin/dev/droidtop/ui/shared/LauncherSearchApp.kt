package dev.droidtop.ui.shared

import android.graphics.Bitmap

/**
 * One installed app in the launcher's search results. The launcher owns the
 * app list (its model, its icons, its private space rules), so it hands
 * this screen only what a row needs: a name, an optional detail and icon,
 * and what opening it does.
 */
class LauncherSearchApp(
    val key: String,
    val title: String,
    val icon: Bitmap?,
    val open: () -> Unit,
    val detail: String? = null,
)
