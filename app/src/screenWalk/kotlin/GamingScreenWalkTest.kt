// The pinned shell's composables are internal. Keep access here instead of
// exporting test entry points from the shared Android library.
@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package dev.droidtop.shell.gamepad

import android.app.Application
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
import dev.droidtop.library.settings.GamingSettingsCatalog
import dev.droidtop.library.settings.UiMode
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
@OptIn(ExperimentalRoborazziApi::class)
class GamingScreenWalkTest {
    @get:Rule val compose = createComposeRule()

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-night-hdpi")
    fun dark() = walk("dark")

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-notnight-hdpi")
    fun light() = walk("light")

    private val hidden = settingsHiddenPlaceScreens(UiMode.FULL)
    private val library = Library(emptyList())

    private data class Page(val id: String, val section: GamingSection? = null, val category: SettingsCategory? = null)

    private fun inventory(): List<Page> = buildList {
        AppSettingsCatalogs.ensureRegistered()
        for (section in menuSectionsFor(UiMode.FULL)) {
            if (section == GamingSection.SETTINGS) {
                val root = SettingsRoot.screen(hidden)
                val groups = runBlocking(Dispatchers.IO) { root.groups(RuntimeEnvironment.getApplication()) }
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
                val column = hasScrollToIndexAction() and hasAnyDescendant(hasText("Search settings"))
                compose.waitUntil(15000) { compose.onAllNodes(column).fetchSemanticsNodes().isNotEmpty() }
                val list = compose.onNode(column)
                // Search occupies index zero. Scroll by index as the search row
                // itself leaves composition once the column scrolls.
                list.performScrollToIndex(pages.take(index).count { it.category != null } + 1)
                compose.onAllNodesWithText(category.label).onFirst().performClick()
            }
            compose.mainClock.advanceTimeBy(800)
            compose.waitForIdle()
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
                    entries = emptyList(), kidGamesOnly = false, retro = emptyList(), apps = emptyList(),
                    library = library, state = state, onLaunch = {}, onToggleFavorite = {}, onShowDetail = {},
                    onFocusedEntryChanged = {}, onHelpRowClaim = {}, onCanGoBackChanged = {},
                    onRequestRescan = {}, onOpenSection = {},
                )
            }
            GamingSection.GAMES -> GamesSection(emptyList(), library, remember { ShellBackStack(GamingSection.GAMES) }, {}, {}, {}, {})
            GamingSection.APPS -> AppsSection(emptyList(), {}, {}, {})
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
