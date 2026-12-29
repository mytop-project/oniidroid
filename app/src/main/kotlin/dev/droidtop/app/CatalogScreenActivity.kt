package dev.droidtop.app

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.droidtop.app.settings.AppSettingsCatalogs
import dev.droidtop.library.settings.CatalogScreenLink
import dev.droidtop.library.settings.Place
import dev.droidtop.library.settings.SettingsScreenRegistry
import dev.droidtop.library.settings.UiModePrefs
import dev.droidtop.shell.gamepad.CatalogNavigator

/**
 * droidtop's host for one registered catalog screen outside any shell ([CatalogScreenLink]): the
 * places (Stores, Social, Downloads and installs, Updates, Plugins; docs/SPEC.md 7j "Places") for
 * Standard and Desktop, which have no left menu, and the container manager for the Desktop taskbar.
 * The screen is drawn by the same [CatalogNavigator] Gaming's places and Settings use, in droidtop's
 * dark look, with the shell's hint row (the touch route to A, B and Y), so a place looks and behaves
 * the same whichever mode opened it. Everything a screen shows and does lives in its catalog.
 *
 * It was `ContainersActivity`, hard-wired to the container manager; one host for every screen
 * replaces a host per screen (mytop-project/tracker#346).
 */
class CatalogScreenActivity : AppCompatActivity() {
    // Re-read when the screen comes back to the front: the desktop may have
    // started or stopped, or a store signed in, while another screen was on top.
    private var resumed by mutableStateOf(0)

    // Opened from Standard's home screen (a long press on droidtop's icon, a notification) in a task of
    // its own: leaving it must land back on that home screen. Left to Android, the task's end resumes
    // the HOME component, droidtop's trampoline, which forwards to the default mode, so B from Social
    // landed in Gaming (rig, build 1535, mytop-project/tracker#346).
    private var returnToStandard = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        returnToStandard = isTaskRoot &&
            dev.droidtop.library.settings.Modes.lastMode(this) == dev.droidtop.library.settings.Mode.LAUNCHER.id
        AppSettingsCatalogs.ensureRegistered()
        val screenId = intent?.getStringExtra(CatalogScreenLink.EXTRA_SCREEN_ID)
        // Kiosk and Kid hide the places in every mode, as Gaming's left menu does: a shortcut or a
        // notification must not be a way around that.
        val legacyPermissionLink = screenId == Place.ID_PLUGINS &&
            intent?.getStringExtra(CatalogScreenLink.EXTRA_DEEP_LINK)
                ?.startsWith(dev.droidtop.library.integrations.AcquireContentSources.PERMISSIONS_LINK) == true
        if ((screenId == dev.droidtop.shell.gamepad.SettingsRoot.SCREEN_ID ||
            screenId == dev.droidtop.app.settings.DroidtopWideSettings.SCREEN_GLOBAL ||
            screenId == dev.droidtop.app.settings.DroidtopWideSettings.SCREEN_STANDARD ||
            screenId == dev.droidtop.library.settings.GamingSettingsCatalog.PERMISSIONS_SCREEN_ID ||
            legacyPermissionLink || screenId == "launcher_places")
            && UiModePrefs.get(this).hidesSettings) {
            dev.droidtop.library.settings.Notices.flash("Settings are hidden in this UI mode", context = this)
            finish()
            return
        }
        val place = Place.byScreenId(screenId)
        if (place != null && place !in Place.reachable(UiModePrefs.get(this))) {
            dev.droidtop.library.settings.Notices.flash("${place.title} is hidden in this UI mode", context = this)
            finish()
            return
        }
        val screen = screenId?.let { SettingsScreenRegistry.get(it, intent?.getStringExtra(CatalogScreenLink.EXTRA_DEEP_LINK)) }
        if (screen == null) {
            android.util.Log.w("droidtop.Screen", "No catalog screen registered as '$screenId'")
            finish()
            return
        }
        // On Desktop's bar while it is open (mytop-project/tracker#750): droidtop is otherwise left out of the running list.
        @Suppress("DEPRECATION")
        dev.droidtop.runtime.tasks.OwnScreens.opened(
            dev.droidtop.runtime.tasks.OwnScreen(taskId, screen.title, windowManager.defaultDisplay.displayId),
        )
        setContent {
            val session by DesktopSessionService.state.collectAsState()
            dev.droidtop.app.ui.DroidtopTheme(gamingThemed = dev.droidtop.app.ui.rememberGamingThemed()) {
                StandaloneCatalogContent(root = screen, onExit = { finish() }, refreshKey = session::class to resumed)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed++
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) dev.droidtop.runtime.tasks.OwnScreens.closed(taskId)
        super.onDestroy()
    }

    /** Every way out (B at the root, Back, a refused place) goes back to where the person came from. */
    override fun finish() {
        if (returnToStandard && !isChangingConfigurations) {
            returnToStandard = false
            dev.droidtop.shell.standard.BackButtonMenu.openHome(
                this,
                dev.droidtop.shell.standard.HomeRolePrefs.activeHomeImplementation(this),
            )
        }
        super.finish()
    }
}
