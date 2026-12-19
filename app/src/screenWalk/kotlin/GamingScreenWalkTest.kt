// The pinned shell's composables are internal. Keep access here instead of
// exporting test entry points from the shared Android library.
@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package dev.droidtop.shell.gamepad

import android.app.Application
import android.content.Context
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.droidtop.app.settings.AppSettingsCatalogs
import dev.droidtop.library.Library
import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.LibraryEntryKind
import dev.droidtop.library.PcInfo
import dev.droidtop.library.settings.GamingSettingsCatalog
import dev.droidtop.library.settings.UiMode
import dev.droidtop.library.settings.Words
import dev.droidtop.library.settings.Modes
import dev.droidtop.shell.gamepad.pc.PcGamesSection
import dev.droidtop.shell.gamepad.pc.PcGamesState
import dev.droidtop.shell.gamepad.pc.PcView
import dev.droidtop.shell.gamepad.query.LibraryQuery
import dev.droidtop.shell.gamepad.query.LibrarySearchDialog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class WalkApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // The Network catalog inspects the installation for native helpers.
        // Robolectric has no APK lib directory, so model an empty one.
        applicationInfo.nativeLibraryDir = getDir("lib", MODE_PRIVATE).absolutePath
        // App unit tests use the target manifest. Register the Compose host
        // only in Robolectric, before the rule launches the activity.
        shadowOf(packageManager).addActivityIfNotPresent(ComponentName(this, ComponentActivity::class.java))
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Words.init(base)
        Modes.load(base)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = WalkApplication::class, sdk = [34])
@OptIn(ExperimentalRoborazziApi::class)
class GamingScreenWalkTest {
    @get:Rule val compose = createComposeRule()

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-night-hdpi")
    fun dark() = walk("dark")

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-notnight-hdpi")
    fun light() = walk("light")

    private val hidden = settingsHiddenPlaceScreens(UiMode.FULL)
    private val library = Library(emptyList())

    // Exercise the shelves and system carousel, not the common empty-library prompt.
    private val pc = listOf("Star Orchard", "Night Ferry", "Cloud Harbor").mapIndexed { index, title ->
        LibraryEntry(id = "folder:sample$index", title = title, kind = LibraryEntryKind.WINE_PROFILE,
            pcInfo = PcInfo(installed = true), lastPlayedEpochMs = 1700000000000L + index)
    }
    private val retro = listOf(
        LibraryEntry("/roms/snes/Peak.sfc", "Peak", LibraryEntryKind.CONSOLE_ROM, systemId = "snes"),
        LibraryEntry("/roms/nes/Moon.nes", "Moon", LibraryEntryKind.CONSOLE_ROM, systemId = "nes"),
    )
    private val apps = listOf(LibraryEntry("org.example.reader", "Reader", LibraryEntryKind.NATIVE_ANDROID_APP))

    private data class Page(val id: String, val section: GamingSection? = null, val category: SettingsCategory? = null)

    private fun inventory(): List<Page> = buildList {
        AppSettingsCatalogs.ensureRegistered()
        for (section in menuSectionsFor(UiMode.FULL)) {
            if (section == GamingSection.SETTINGS) {
                val root = SettingsRoot.screen(hidden)
                val context = RuntimeEnvironment.getApplication()
                val groups = runBlocking(Dispatchers.IO) {
                    mergeShortScreens(root.groups(context)) { it.groups(context) }
                }
                val native = setOf(GamingSettingsCatalog.ID_BROWSE_THEMES, GamingSettingsCatalog.ID_SCREENSAVER_PAGE)
                val categories = settingsCategories(groups, root.title, native, root.categoryOrder)
                check(categories.isNotEmpty())
                for (category in categories) {
                    val slug = category.key.substringAfter(':').lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
                    add(Page("settings/$slug", section, category))
                }
            } else {
                val id = if (section == GamingSection.GAMES) "retro-games" else section.name.lowercase().replace('_', '-')
                add(Page(id, section))
            }
        }
        add(Page("quick-menu"))
        add(Page("search"))
    }

    private fun walk(theme: String) {
        val output = File("build/screen-walk/$theme").apply { mkdirs() }
        val pages = inventory()
        val rows = pages.map { page ->
            JSONObject().put("id", page.id).put("section", page.section?.name ?: page.id)
                .put("label", page.category?.label ?: page.id)
                .put("file", page.id.replace('/', '-') + ".png").put("shown", false)
        }
        fun save() = File(output, "inventory.json").writeText(JSONArray(rows).toString(2))
        save()
        check(pages.distinctBy { it.id }.size == pages.size)
        val current = mutableStateOf(pages.first())
        GamingTheme.setAppearance(theme == "light")
        compose.setContent {
            GamingTheme {
                Surface(Modifier.fillMaxSize()) {
                    OverlayLayerHost(Modifier.fillMaxSize()) {
                        val page = current.value
                        key(page.id) { content(page) }
                    }
                }
            }
        }
        for ((index, page) in pages.withIndex()) {
            println("screen: ${page.id} opening ($theme)")
            compose.runOnIdle { current.value = page }
            compose.waitForIdle()
            page.category?.let { category ->
                check(category.link == null || category.link?.resolve() != null) { "Missing ${category.key}" }
                // Before the catalog finishes loading, a single-row list
                // already contains Search settings. Wait for a real category.
                val first = pages.firstNotNullOf { it.category }.label
                val column = hasScrollToIndexAction() and hasAnyDescendant(hasText("Search settings")) and
                    hasAnyDescendant(hasText(first))
                compose.waitUntil(15000) { compose.onAllNodes(column).fetchSemanticsNodes().isNotEmpty() }
                val list = compose.onNode(column)
                // Search occupies index zero. Scroll by index as the search row
                // itself leaves composition once the column scrolls.
                list.performScrollToIndex(pages.take(index).count { it.category != null } + 1)
                compose.onAllNodesWithText(category.label).onFirst().assertIsDisplayed().performClick()
            }
            compose.mainClock.advanceTimeBy(800)
            compose.waitForIdle()
            if (page.category != null || page.section?.isPlace == true) {
                // Linked catalogs build on IO after the column cursor settles.
                compose.waitUntil(15000) {
                    compose.onAllNodesWithText("Loading", substring = true).fetchSemanticsNodes().isEmpty()
                }
            }
            val file = File(output, rows[index].getString("file"))
            captureScreenRoboImage(file)
            check(file.length() > 0)
            rows[index].put("shown", true)
            save()
            println("screen: ${page.id} shown ($theme)")
        }
    }

    @Composable
    private fun content(page: Page) {
        when (val section = page.section) {
            GamingSection.HOME, GamingSection.PC_GAMES -> {
                val state = remember {
                    PcGamesState().apply { view = if (section == GamingSection.HOME) PcView.HOME else PcView.OVERVIEW }
                }
                PcGamesSection(
                    entries = pc, kidGamesOnly = false, retro = retro, apps = apps,
                    library = library, state = state, onLaunch = {}, onToggleFavorite = {}, onShowDetail = {},
                    onFocusedEntryChanged = {}, onHelpRowClaim = {}, onCanGoBackChanged = {},
                    onRequestRescan = {}, onOpenSection = {},
                )
            }
            GamingSection.GAMES -> GamesSection(retro, library, remember { ShellBackStack(GamingSection.GAMES) }, {}, {}, {}, {})
            GamingSection.APPS -> AppsSection(apps, {}, {}, {})
            GamingSection.SETTINGS -> SettingsCatalogView(onBack = {}, placeScreenIds = hidden)
            null -> when (page.id) {
                "quick-menu" -> QuickMenu(null, {}, { false }, { true }, {}, onSearch = {})
                "search" -> LibrarySearchDialog(LibraryQuery(), 0, 0, {}, {}, settingsRoot = SettingsRoot.screen(hidden))
                else -> error(page.id)
            }
            else -> PlaceCatalogView(requireNotNull(section.placeScreenId), {})
        }
    }
}
