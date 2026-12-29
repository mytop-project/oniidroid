package dev.droidtop.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.droidtop.app.settings.AppSettingsCatalogs
import dev.droidtop.app.settings.DroidtopWideSettings
import dev.droidtop.app.ui.DroidtopTheme
import dev.droidtop.library.settings.CatalogScreenLink
import dev.droidtop.library.settings.GamingSettingsCatalog
import dev.droidtop.library.settings.UiMode
import dev.droidtop.library.settings.UiModePrefs
import dev.droidtop.library.settings.UiModeRefresh
import dev.droidtop.shell.gamepad.SettingsRoot
import dev.droidtop.shell.gamepad.WalkApplication
import dev.droidtop.shell.gamepad.query.LauncherSearchScreen
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Mobile drawer's actual search renderer and registered Settings tree; synthetic empty library and app list. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = WalkApplication::class, sdk = [34], qualifiers = "en-rUS-w1280dp-h720dp-land-night-hdpi")
@OptIn(ExperimentalRoborazziApi::class)
class MobileSettingsSearchWalkTest {
    @get:Rule(order = 0) val isolation = object : ExternalResource() {
        private var previous: ProxySelector? = null
        override fun before() {
            previous = ProxySelector.getDefault()
            ProxySelector.setDefault(object : ProxySelector() {
                override fun select(uri: URI): List<Proxy> = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 9)))
                override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) = Unit
            })
        }
        override fun after() { ProxySelector.setDefault(previous) }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun fullSearchOpensCentralSettingsAndRestrictionDisposesTheOpenResult() {
        val context = RuntimeEnvironment.getApplication()
        val before = UiModePrefs.get(context)
        val query = "Review app and plugin access"
        val result = hasText(query) and hasClickAction() and !hasSetTextAction()
        val output = File("build/screen-walk/mobile-smoke").apply { mkdirs() }
        fun capture(name: String) {
            val file = File(output, "$name.png")
            captureScreenRoboImage(file)
            check(file.length() > 0)
            println("Mobile Settings search: $name")
        }
        try {
            AppSettingsCatalogs.ensureRegistered()
            UiModeRefresh.set(context, UiMode.FULL)
            assertEquals(SettingsRoot.SCREEN_ID, mobileSettingsSearchRoot(UiMode.FULL)?.id)
            compose.setContent {
                DroidtopTheme {
                    MobileSettingsSearchScope { root ->
                        LauncherSearchScreen(initialText = query, games = emptyList(), calculator = false,
                            androidPages = false, settingsRoot = root, findApps = { emptyList() },
                            onOpen = { error("No fixture game to launch") }, onDismiss = {})
                    }
                }
            }
            compose.waitUntil(30_000) { compose.onAllNodes(result).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(result).assertIsDisplayed()
            capture("full-search-result")
            compose.onNode(result).performClick()
            compose.waitUntil(15_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithText(query).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(query).assertIsDisplayed()
            capture("focused-permissions-route")
            // Restrict while the actual settings result is open, not merely before indexing.
            for (mode in listOf(UiMode.KIOSK, UiMode.KID, UiMode.GUEST)) {
                assertNull(mobileSettingsSearchRoot(mode))
                compose.runOnIdle { UiModeRefresh.set(context, mode) }
                compose.waitUntil(15_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
                compose.onAllNodes(hasSetTextAction()).onFirst().assertIsDisplayed()
                compose.onAllNodes(result).assertCountEquals(0)
                capture("restricted-${mode.name.lowercase()}")
                println("Mobile Settings search refused $mode and restored the search surface")
            }
            compose.runOnIdle { UiModeRefresh.set(context, UiMode.FULL) }
            compose.waitUntil(30_000) { compose.onAllNodes(result).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(result).assertIsDisplayed()
            capture("full-unrestricted-again")
        } catch (failure: Throwable) {
            runCatching { capture("failure") }
            throw failure
        } finally {
            UiModeRefresh.set(context, before)
        }
    }

    @Test fun directSettingsEntryPointsRemainHiddenInRestrictedModes() {
        val context = RuntimeEnvironment.getApplication()
        val before = UiModePrefs.get(context)
        try {
            for (mode in listOf(UiMode.KIOSK, UiMode.KID, UiMode.GUEST)) {
                UiModeRefresh.set(context, mode)
                for (screen in listOf(SettingsRoot.SCREEN_ID, DroidtopWideSettings.SCREEN_GLOBAL,
                    DroidtopWideSettings.SCREEN_STANDARD, GamingSettingsCatalog.PERMISSIONS_SCREEN_ID)) {
                    val controller = Robolectric.buildActivity(CatalogScreenActivity::class.java,
                        CatalogScreenLink.intent(context, screen)).create()
                    try { assertTrue("$mode must reject $screen", controller.get().isFinishing) }
                    finally { controller.destroy() }
                }
            }
        } finally {
            UiModeRefresh.set(context, before)
        }
    }
}
