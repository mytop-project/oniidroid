package dev.droidtop.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import app.murinelauncher.settings.hiddenapps.HiddenAppsRepository
import com.android.launcher3.LauncherAppState
import com.android.launcher3.icons.cache.CacheLookupFlag
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.util.Executors
import dev.droidtop.library.AppIconFiles
import dev.droidtop.library.AppLabels
import dev.droidtop.library.LauncherAppAccess
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher

internal class StandardLauncherAppAccess(private val context: Context) : LauncherAppAccess {
    private val appState by lazy { LauncherAppState.getInstance(context) }
    private val modelDispatcher by lazy { Executors.MODEL_EXECUTOR.asCoroutineDispatcher() }

    override val iconDispatcher: CoroutineDispatcher
        get() {
            // Initialize before dispatching to the model thread, as the app scan did previously.
            appState
            return modelDispatcher
        }

    override fun hiddenComponents() = HiddenAppsRepository.getHiddenComponents(context)

    override fun setHidden(component: ComponentName, hidden: Boolean) {
        HiddenAppsRepository.setHidden(context, component, hidden)
    }

    override fun presentation(
        activity: LauncherActivityInfo,
        updatedAt: Long,
        cachedNames: Set<String>,
    ): LauncherAppAccess.Presentation {
        val appInfo = AppInfo(context, activity, activity.user)
        appState.iconCache.getTitleAndIcon(appInfo, activity, CacheLookupFlag.DEFAULT_LOOKUP_FLAG)
        val packageName = activity.componentName.packageName
        val iconName = AppIconFiles.fileName(
            packageName, updatedAt, appState.iconProvider.getStateForApp(activity.applicationInfo),
        )
        return LauncherAppAccess.Presentation(
            AppLabels.labelFor(appInfo.title ?: activity.label, packageName),
            iconName,
            if (iconName in cachedNames) null else appInfo.bitmap.newIcon(context),
        )
    }
}
