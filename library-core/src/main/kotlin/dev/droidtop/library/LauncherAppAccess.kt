package dev.droidtop.library

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.graphics.drawable.Drawable
import kotlinx.coroutines.CoroutineDispatcher

/** Android launcher integration supplied by the host application. */
interface LauncherAppAccess {
    val iconDispatcher: CoroutineDispatcher

    fun hiddenComponents(): Set<String>
    fun setHidden(component: ComponentName, hidden: Boolean)

    /** Called on [iconDispatcher]. Only create a drawable when its cache file is missing. */
    fun presentation(activity: LauncherActivityInfo, updatedAt: Long, cachedNames: Set<String>): Presentation

    data class Presentation(val title: String, val iconName: String, val icon: Drawable?)

    interface Host {
        val launcherAppAccess: LauncherAppAccess
    }

    companion object {
        internal fun from(context: Context): LauncherAppAccess =
            (context.applicationContext as Host).launcherAppAccess
    }
}
