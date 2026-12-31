package dev.droidtop.shell.gamepad

import android.view.KeyEvent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.droidtop.library.Library
import dev.droidtop.shell.desktop.DesktopPadRoutes
import dev.droidtop.shell.desktop.DesktopPcActions
import dev.droidtop.shell.desktop.DesktopShell
import dev.droidtop.shell.gamepad.hosted.QuickMenuStandalone
import dev.droidtop.shell.gamepad.pc.PcLaunchOfferSheet
import dev.droidtop.shell.gamepad.pc.rememberPcLaunch
import dev.droidtop.shell.gamepad.query.LauncherSearchScreen
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Same DesktopShell and real injected renderers as MainActivity, with no guest session or game data. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = WalkApplication::class, sdk = [34], qualifiers = "en-rUS-w1280dp-h720dp-land-night-hdpi")
@OptIn(ExperimentalRoborazziApi::class, ExperimentalTestApi::class)
class DesktopChromeWalkTest {
    @get:Rule(order = 0) val networkIsolation = object : ExternalResource() {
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

    @Test fun padReplacesChromeAndOldSearchDismissCannotCloseQuickMenu() {
        val library = Library(emptyList())
        // Capture an actual search instance's supplied dismissal, not a reconstructed callback.
        var searchDismiss: (() -> Unit)? = null
        compose.setContent {
            Surface(Modifier.fillMaxSize()) {
                OverlayLayerHost(Modifier.fillMaxSize()) {
                    DesktopShell(
                        library = library,
                        hostBridge = null,
                        primaryOutput = null,
                        quickMenu = { openStart, dismiss ->
                            QuickMenuStandalone(onOpenStartMenu = openStart, onDismiss = dismiss, startSection = QuickSection.APPS)
                        },
                        gamePage = { desktopLibrary, id, launch, downloads, close ->
                            GamePageStandalone(desktopLibrary, id, launch, downloads, close)
                        },
                        rememberPcActions = { launch, downloads ->
                            val actions = rememberPcLaunch(launch, downloads)
                            DesktopPcActions(actions.launch) { PcLaunchOfferSheet(actions) }
                        },
                        search = { text, games, findApps, appResultsKey, open, settings, dismiss ->
                            SideEffect { searchDismiss = dismiss }
                            LauncherSearchScreen(text, games, findApps, open, dismiss, settingsRoot = settings, appResultsKey = appResultsKey)
                        },
                        onStartSession = { error("Test must not start a desktop session") },
                        onOpenSetup = { error("Test must not open desktop setup") },
                    )
                }
            }
        }
        // Quick Menu also has a START keycap. Identify the actual Start sheet by its
        // title and distinctive real Search row, not that shared controller label.
        val start = isDialog() and hasAnyDescendant(hasText("Start", ignoreCase = true)) and
            hasAnyDescendant(hasText("Apps, games and download sources"))
        val startSearch = hasText("Search", ignoreCase = true) and hasAnyAncestor(start)
        val windows = isDialog() and hasAnyDescendant(hasText("Windows", ignoreCase = true))
        val search = hasSetTextAction()
        val quick = isDialog() and hasAnyDescendant(hasText("Running apps", ignoreCase = true))
        val output = File("build/screen-walk/desktop-smoke").apply { mkdirs() }
        fun visible(matcher: SemanticsMatcher) {
            compose.waitUntil(15_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(matcher).onFirst().assertIsDisplayed()
        }
        fun capture(name: String) {
            val file = File(output, "$name.png")
            captureScreenRoboImage(file)
            check(file.length() > 0)
            println("Desktop chrome: $name")
        }
        fun route(code: Int) {
            compose.runOnIdle {
                check(DesktopPadRoutes.claim(KeyEvent(KeyEvent.ACTION_DOWN, code), sessionLive = false))
                check(DesktopPadRoutes.claim(KeyEvent(KeyEvent.ACTION_UP, code), sessionLive = false))
            }
        }
        fun absent(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).assertCountEquals(0)
        fun onlyDialog() = compose.onAllNodes(isDialog()).assertCountEquals(1)
        visible(hasText("The desktop is not running"))
        route(KeyEvent.KEYCODE_BUTTON_START)
        visible(start)
        capture("start")
        onlyDialog()
        route(KeyEvent.KEYCODE_BUTTON_L1)
        visible(windows)
        capture("windows")
        onlyDialog()
        absent(start)
        route(KeyEvent.KEYCODE_BUTTON_R1)
        visible(search)
        capture("search")
        onlyDialog()
        absent(start)
        absent(windows)
        val stale = compose.runOnIdle { checkNotNull(searchDismiss) }
        route(KeyEvent.KEYCODE_BUTTON_R2)
        visible(quick)
        capture("quick")
        onlyDialog()
        absent(search)
        absent(start)
        absent(windows)
        compose.runOnIdle { stale() }
        visible(quick)
        capture("quick-after-stale-dismiss")
        onlyDialog()
        // The real Quick Menu's B path dismisses only this generation.
        compose.onNode(quick).performKeyInput { pressKey(Key.ButtonB) }
        compose.waitUntil(15_000) { compose.onAllNodes(quick).fetchSemanticsNodes().isEmpty() }
        absent(start)
        absent(windows)
        absent(search)
        visible(hasText("The desktop is not running"))
        capture("back-to-desktop")
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        // The visible taskbar Start button and Start row handoff use the same real owner.
        compose.onNodeWithText("Start").performClick()
        visible(start)
        onlyDialog()
        compose.onNode(startSearch).assertIsDisplayed().performClick()
        visible(search)
        absent(start)
        absent(windows)
        capture("touch-start-search")
        onlyDialog()
    }

    /**
     * Gaming to Desktop and back in one window, as MainActivity switches them: the focus Gaming published for the
     * companion is released when Gaming leaves (GamingFocusPublisher), the desktop that replaces it answers the pad
     * and touch at once, and Gaming coming back publishes again. Run at this class's large landscape viewport and,
     * below, at a compact portrait one.
     */
    @Test fun leavingGamingReleasesTheCompanionFocusAndTheDesktopAnswersAtOnce() = modeSwitchWalk("large")

    @Config(qualifiers = "en-rUS-w411dp-h891dp-port-night-xhdpi")
    @Test fun leavingGamingReleasesTheCompanionFocusOnACompactScreen() = modeSwitchWalk("compact")

    private fun modeSwitchWalk(viewport: String) {
        val library = Library(emptyList())
        val focused = dev.droidtop.library.LibraryEntry(
            id = "/synthetic/Games/Visual novels/Harbor Lights",
            title = "Harbor Lights",
            kind = dev.droidtop.library.LibraryEntryKind.RENPY,
        )
        dev.droidtop.app.CompanionState.focusedEntry.value = null
        val gaming = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            Surface(Modifier.fillMaxSize()) {
                OverlayLayerHost(Modifier.fillMaxSize()) {
                    if (gaming.value) {
                        dev.droidtop.app.GamingFocusPublisher { publish ->
                            SideEffect { publish(focused) }
                            androidx.compose.material3.Text("Gaming shell stand-in")
                        }
                    } else {
                        DesktopShell(
                            library = library,
                            hostBridge = null,
                            primaryOutput = null,
                            quickMenu = { openStart, dismiss ->
                                QuickMenuStandalone(onOpenStartMenu = openStart, onDismiss = dismiss, startSection = QuickSection.APPS)
                            },
                            gamePage = { desktopLibrary, id, launch, downloads, close ->
                                GamePageStandalone(desktopLibrary, id, launch, downloads, close)
                            },
                            rememberPcActions = { launch, downloads ->
                                val actions = rememberPcLaunch(launch, downloads)
                                DesktopPcActions(actions.launch) { PcLaunchOfferSheet(actions) }
                            },
                            search = { text, games, findApps, appResultsKey, open, settings, dismiss ->
                                LauncherSearchScreen(text, games, findApps, open, dismiss, settingsRoot = settings, appResultsKey = appResultsKey)
                            },
                            onStartSession = { error("Test must not start a desktop session") },
                            onOpenSetup = { error("Test must not open desktop setup") },
                        )
                    }
                }
            }
        }
        val start = isDialog() and hasAnyDescendant(hasText("Start", ignoreCase = true)) and
            hasAnyDescendant(hasText("Apps, games and download sources"))
        val output = File("build/screen-walk/desktop-smoke").apply { mkdirs() }
        fun visible(matcher: SemanticsMatcher) {
            compose.waitUntil(15_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(matcher).onFirst().assertIsDisplayed()
        }
        fun capture(name: String) {
            val file = File(output, "mode-switch-$viewport-$name.png")
            captureScreenRoboImage(file)
            check(file.length() > 0)
            println("Mode switch ($viewport): $name")
        }
        fun route(code: Int) {
            compose.runOnIdle {
                check(DesktopPadRoutes.claim(KeyEvent(KeyEvent.ACTION_DOWN, code), sessionLive = false))
                check(DesktopPadRoutes.claim(KeyEvent(KeyEvent.ACTION_UP, code), sessionLive = false))
            }
        }

        visible(hasText("Gaming shell stand-in"))
        compose.runOnIdle { check(dev.droidtop.app.CompanionState.focusedEntry.value == focused) }

        compose.runOnIdle { gaming.value = false }
        visible(hasText("The desktop is not running"))
        capture("desktop")
        compose.runOnIdle {
            check(dev.droidtop.app.CompanionState.focusedEntry.value == null) { "the companion still shows Gaming's focus" }
        }
        // The pad reaches the desktop straight after the switch, with nothing left of Gaming in front.
        route(KeyEvent.KEYCODE_BUTTON_START)
        visible(start)
        capture("pad-start")
        compose.onAllNodes(isDialog()).assertCountEquals(1)
        compose.onNode(start).performKeyInput { pressKey(Key.ButtonB) }
        compose.waitUntil(15_000) { compose.onAllNodes(start).fetchSemanticsNodes().isEmpty() }
        // Touch reaches it too.
        compose.onNodeWithText("Start").performClick()
        visible(start)
        compose.onNode(start).performKeyInput { pressKey(Key.ButtonB) }
        compose.waitUntil(15_000) { compose.onAllNodes(start).fetchSemanticsNodes().isEmpty() }

        compose.runOnIdle { gaming.value = true }
        visible(hasText("Gaming shell stand-in"))
        compose.onAllNodes(hasText("The desktop is not running")).assertCountEquals(0)
        compose.runOnIdle { check(dev.droidtop.app.CompanionState.focusedEntry.value == focused) }
        capture("gaming-again")

        // A focus another shell instance set (a shell moved to the other screen) is not taken back by this one.
        val moved = focused.copy(id = "/synthetic/Games/Visual novels/Quiet Garden", title = "Quiet Garden")
        compose.runOnIdle {
            dev.droidtop.app.CompanionState.focusedEntry.value = moved
            gaming.value = false
        }
        visible(hasText("The desktop is not running"))
        compose.runOnIdle { check(dev.droidtop.app.CompanionState.focusedEntry.value == moved) }
        dev.droidtop.app.CompanionState.focusedEntry.value = null
    }
}
