// The pinned shell's composables are internal. Keep access here instead of
// exporting test entry points from the shared Android library.
@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package dev.droidtop.shell.gamepad

import android.app.Application
import android.content.Context
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.droidtop.app.settings.AppSettingsCatalogs
import dev.droidtop.library.Library
import dev.droidtop.library.GameNaming
import dev.droidtop.library.gameinfo.GameInfoPrefs
import dev.droidtop.library.gameinfo.EmulatorCompat
import dev.droidtop.library.gameinfo.HltbMatch
import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.LibraryEntryKind
import dev.droidtop.library.PcInfo
import dev.droidtop.library.settings.GamingSettingsCatalog
import dev.droidtop.library.settings.UiMode
import dev.droidtop.library.settings.Words
import dev.droidtop.library.settings.Modes
import dev.droidtop.shell.gamepad.pc.PcGamesSection
import dev.droidtop.shell.gamepad.pc.PcGamePage
import dev.droidtop.shell.gamepad.pc.PcGamesState
import dev.droidtop.shell.gamepad.pc.PcView
import dev.droidtop.shell.gamepad.query.LibraryQuery
import dev.droidtop.shell.gamepad.query.LibrarySearchDialog
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import dev.mytop.gaming.GameLauncher
import dev.mytop.gaming.GamingLibraryFeed
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.rules.ExternalResource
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
    // Bound the test's default HTTP transport after Robolectric has started. The fixture has no real provider,
    // credentials or executable plugin; even an unrelated cache miss cannot reach an external HTTP endpoint.
    @get:Rule(order = 0) val fixtureIsolation = object : ExternalResource() {
        private var previous: ProxySelector? = null
        override fun before() {
            previous = ProxySelector.getDefault()
            ProxySelector.setDefault(object : ProxySelector() {
                override fun select(uri: URI): List<Proxy> = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 9)))
                override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) = Unit
            })
        }
        override fun after() {
            try { AndroidScreenWalkFixtures.cleanup(RuntimeEnvironment.getApplication()) }
            finally { ProxySelector.setDefault(previous) }
        }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-night-hdpi")
    fun dark() = walk("dark")

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-notnight-hdpi")
    fun light() = walk("light")

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-night-hdpi")
    fun populatedDownloadsDark() = populatedDownloads("dark")

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-notnight-hdpi")
    fun populatedDownloadsLight() = populatedDownloads("light")

    /** Real Downloads destination with typed values from the ordinary native job center. No network or real downloads. */
    private fun populatedDownloads(theme: String) {
        val jobs = dev.droidtop.pluginhost.PluginJobsCenter
        val kind = "screenwalk_transfer_$theme"
        val ids = mutableListOf<String>()
        AppSettingsCatalogs.ensureRegistered()
        GamingTheme.setAppearance(theme == "light")
        jobs.registerNative(kind, download = true) { args, _, report ->
            val done = args.getValue("done").toLong()
            val total = args.getValue("total").toLong()
            report((done * 100 / total).toInt(), "Downloading", null)
            requireNotNull(dev.droidtop.pluginhost.JobHandle.current()).numbers(
                dev.droidtop.pluginhost.JobNumbers(bytesDone = done, bytesTotal = total),
            )
            kotlinx.coroutines.awaitCancellation()
        }
        try {
            ids += requireNotNull(jobs.startNative(null, kind, "Fixture transfer A", mapOf("done" to "2000000000", "total" to "5000000000"), owner = "Fixture source"))
            ids += requireNotNull(jobs.startNative(null, kind, "Fixture transfer B", mapOf("done" to "1200000000", "total" to "3000000000"), owner = "Fixture source"))
            runBlocking { kotlinx.coroutines.withTimeout(10_000) {
                while (!ids.all { jobs.find(it)?.numbers?.bytesTotal != null }) kotlinx.coroutines.delay(20)
            } }
            compose.setContent {
                GamingTheme {
                    Surface(Modifier.fillMaxSize()) {
                        OverlayLayerHost(Modifier.fillMaxSize()) {
                            PlaceCatalogView(requireNotNull(GamingSection.DOWNLOADS.placeScreenId), {})
                        }
                    }
                }
            }
            compose.waitUntil(15000) {
                compose.onAllNodesWithText("Fixture transfer A").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Fixture transfer B").fetchSemanticsNodes().isNotEmpty()
            }
            val updates = compose.onNodeWithText("Updates").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
            val first = compose.onNodeWithText("Fixture transfer A").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
            val second = compose.onNodeWithText("Fixture transfer B").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
            check(updates < minOf(first, second)) { "Updates must be above active jobs, not below history" }
            compose.onNodeWithText("In progress (2)").assertIsDisplayed()
            compose.onAllNodesWithText("transferred", substring = true).onFirst().assertIsDisplayed()
            val output = File("build/screen-walk/downloads-active").apply { mkdirs() }
            val image = File(output, "$theme.png")
            captureScreenRoboImage(image)
            check(image.length() > 0)
        } finally {
            ids.forEach { jobs.cancel(it) }
        }
    }

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-night-hdpi")
    fun gameDetailDark() = gameDetail("dark")

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-notnight-hdpi")
    fun gameDetailLight() = gameDetail("light")

    private fun gameDetail(theme: String) {
        val context = RuntimeEnvironment.getApplication()
        AppSettingsCatalogs.ensureRegistered()
        GameInfoPrefs.setLookups(context, false)
        GamingTheme.setAppearance(theme == "light")
        val output = File("build/screen-walk/game-detail/$theme").apply { mkdirs() }
        val folder = File(context.cacheDir, "Starfall Atlas").apply { mkdirs() }
        val summary = "Chart forgotten routes through the stars."
        val game = AndroidScreenWalkFixtures.artwork(context, listOf(
            LibraryEntry(id = folder.absolutePath, title = folder.name, kind = LibraryEntryKind.WINE_PROFILE,
                pcInfo = PcInfo(installed = true, installPath = folder.absolutePath),
                filesVersion = "1.4.2", description = summary, lastPlayedEpochMs = System.currentTimeMillis() - 60_000L),
        )).single()
        val feed = object : GamingLibraryFeed<LibraryEntry> {
            override val games = MutableStateFlow<List<LibraryEntry>?>(listOf(game))
            override val apps = MutableStateFlow<List<LibraryEntry>?>(emptyList())
            override suspend fun observeGames(rescan: Boolean) = Unit
            override suspend fun observeApps(rescan: Boolean) = Unit
        }
        var launches = 0
        compose.setContent {
            GamepadShell(library = library, launcher = GameLauncher { launches++; Unit },
                libraryFeed = feed, startSectionName = GamingSection.HOME.name)
        }
        val card = (hasText(game.title) or hasAnyDescendant(hasText(game.title))) and isSelected()
        compose.waitUntil(15000) { compose.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(card).performKeyInput { pressKey(Key.ButtonA) }
        val page = isDialog() and hasAnyDescendant(hasText("Options"))
        val overview = hasText("Overview", ignoreCase = true) and hasAnyAncestor(isDialog())
        compose.waitUntil(15000) { compose.onAllNodesWithText(summary).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(summary).assertIsDisplayed()
        val first = compose.onNode(overview).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val bounds = compose.onNode(page).fetchSemanticsNode().boundsInRoot
        check(first.left - bounds.left < bounds.width / 6) { "Overview must start beside the leading shoulder hint" }
        captureScreenRoboImage(File(output, "overview.png"))
        compose.onNode(page).performKeyInput { pressKey(Key.ButtonR1) }
        compose.waitUntil(15000) { compose.onAllNodesWithText(summary).fetchSemanticsNodes().isEmpty() }
        captureScreenRoboImage(File(output, "versions.png"))
        compose.onNode(overview).performTouchInput { click() }
        compose.waitUntil(15000) { compose.onAllNodesWithText(summary).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(page).performKeyInput { pressKey(Key.ButtonB) }
        compose.waitUntil(15000) { compose.onAllNodes(page).fetchSemanticsNodes().isEmpty() }
        compose.onNode(card).assertIsDisplayed()
        check(launches == 0)
    }

    /** Drive the actual shared GamepadShell entry, rather than mounting the page in isolation. */
    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-night-hdpi")
    fun homeActivityDark() = homeActivity("dark")

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-notnight-hdpi")
    fun homeActivityLight() = homeActivity("light")

    private fun homeActivity(theme: String) {
        val context = RuntimeEnvironment.getApplication()
        AppSettingsCatalogs.ensureRegistered()
        GameInfoPrefs.setLookups(context, false)
        GamingTheme.setAppearance(theme == "light")
        val output = File("build/screen-walk/home-activity/$theme").apply { mkdirs() }
        val now = System.currentTimeMillis()
        val titles = listOf("Starfall Atlas", "Glass Forest", "Ember Circuit", "Moonbound", "Terra Relay")
        val entries = AndroidScreenWalkFixtures.artwork(context, titles.mapIndexed { index, title ->
            val folder = File(context.cacheDir, title).apply { mkdirs() }
            LibraryEntry(id = folder.absolutePath, title = title, kind = LibraryEntryKind.WINE_PROFILE,
                pcInfo = PcInfo(installed = true, installPath = folder.absolutePath),
                filesVersion = "1.4.2", lastPlayedEpochMs = now - (index + 1) * 60_000L)
        })
        val feed = object : GamingLibraryFeed<LibraryEntry> {
            override val games = MutableStateFlow<List<LibraryEntry>?>(entries)
            override val apps = MutableStateFlow<List<LibraryEntry>?>(emptyList())
            override suspend fun observeGames(rescan: Boolean) = Unit
            override suspend fun observeApps(rescan: Boolean) = Unit
        }
        var launches = 0
        compose.setContent {
            GamepadShell(library = library, launcher = GameLauncher { launches++; Unit },
                libraryFeed = feed, startSectionName = GamingSection.HOME.name)
        }
        val card = (hasText(titles.first()) or hasAnyDescendant(hasText(titles.first()))) and isSelected()
        compose.waitUntil(15000) { compose.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
        val empty = compose.onNodeWithText("Nothing new here").assertIsDisplayed()
        val height = empty.fetchSemanticsNode().boundsInRoot.height
        check(height < 80 * context.resources.displayMetrics.density) { "Empty activity reserved a full card" }
        captureScreenRoboImage(File(output, "empty.png"))
        compose.onNode(card).performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("Nothing new here").performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNode(card).assertIsDisplayed()
        feed.games.value = entries.map { it.copy(firstSeenEpochMs = now) }
        compose.waitUntil(15000) { compose.onAllNodesWithText("Nothing new here").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("5 games added to PC Games").assertIsDisplayed()
        captureScreenRoboImage(File(output, "added.png"))
        check(launches == 0)
    }

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-night-hdpi")
    fun shellRouteDoesNotCarryRunnerPickerAcrossLibraryRefresh() {
        val context = RuntimeEnvironment.getApplication()
        AppSettingsCatalogs.ensureRegistered()
        GameInfoPrefs.setLookups(context, false)
        GamingTheme.setAppearance(false)
        val output = File("build/screen-walk/shell-route").apply { mkdirs() }
        fun game(name: String, age: Long): LibraryEntry {
            // Empty, real fixture folders: no executable, no recognized engine and no launch.
            val folder = File(context.cacheDir, name).apply { mkdirs() }
            return LibraryEntry(id = folder.absolutePath, title = name, kind = LibraryEntryKind.WINE_PROFILE,
                pcInfo = PcInfo(installed = true, installPath = folder.absolutePath),
                lastPlayedEpochMs = System.currentTimeMillis() - age)
        }
        val first = game("Route Orchard", 60_000L)
        val second = game("Route Ferry", 120_000L)
        val fixtureGames = MutableStateFlow<List<LibraryEntry>?>(listOf(first, second))
        val feed = object : GamingLibraryFeed<LibraryEntry> {
            override val games = fixtureGames
            override val apps = MutableStateFlow<List<LibraryEntry>?>(emptyList())
            override suspend fun observeGames(rescan: Boolean) = Unit
            override suspend fun observeApps(rescan: Boolean) = Unit
        }
        var launches = 0
        compose.setContent {
            GamepadShell(
                library = library,
                launcher = GameLauncher { launches++; Unit },
                libraryFeed = feed,
                startSectionName = GamingSection.HOME.name,
            )
        }
        val firstCapsule = (hasText(first.title) or hasAnyDescendant(hasText(first.title))) and isSelected()
        compose.waitUntil(15000) { compose.onAllNodes(firstCapsule).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(firstCapsule).assertIsDisplayed()
        captureScreenRoboImage(File(output, "home.png"))
        compose.onNode(firstCapsule).performKeyInput { pressKey(Key.ButtonA) }
        val firstPage = isDialog() and hasAnyDescendant(hasText(first.title)) and hasAnyDescendant(hasText("Options"))
        compose.waitUntil(15000) { compose.onAllNodes(firstPage).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(firstPage).assertIsDisplayed()
        captureScreenRoboImage(File(output, "game-page.png"))
        // The footer repeats the action with its A keycap; select the actual button, then use the controller.
        val runnerButton = hasText("Choose a runner") and !hasText("A") and hasClickAction()
        compose.waitUntil(15000) { compose.onAllNodes(runnerButton).fetchSemanticsNodes().size == 1 }
        compose.onNode(runnerButton).assertIsDisplayed().performKeyInput { pressKey(Key.ButtonA) }
        val runnerChoice = hasText("Treat this folder as", substring = true)
        compose.waitUntil(15000) { compose.onAllNodes(runnerChoice).fetchSemanticsNodes().isNotEmpty() }
        // The bundled database has six different RPG Maker identities; a generic repeated
        // name in the choice screen is not enough to identify which engine will be pinned.
        for (label in listOf("RPG Maker MV", "RPG Maker MZ", "RPG Maker VX Ace", "RPG Maker VX", "RPG Maker XP", "RPG Maker 2000 / 2003")) {
            compose.onNodeWithText(label).assertIsDisplayed()
        }
        compose.onAllNodesWithText("RPG Maker").assertCountEquals(0)
        captureScreenRoboImage(File(output, "runner-picker.png"))

        // A live library refresh drops the game with the picker open. Both the page and
        // the picker must go, while a remaining game's ordinary Options still opens normally.
        compose.runOnIdle { fixtureGames.value = listOf(second) }
        compose.waitUntil(15000) {
            compose.onAllNodes(firstPage).fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodes(runnerChoice).fetchSemanticsNodes().isEmpty()
        }
        val secondCapsule = (hasText(second.title) or hasAnyDescendant(hasText(second.title))) and isSelected()
        compose.waitUntil(15000) { compose.onAllNodes(secondCapsule).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(secondCapsule).performKeyInput { pressKey(Key.ButtonL2) }
        val normalOptions = isDialog() and hasAnyDescendant(hasText(second.title)) and hasAnyDescendant(hasText("Close"))
        compose.waitUntil(15000) { compose.onAllNodes(normalOptions).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(normalOptions).assertIsDisplayed()
        compose.onAllNodes(runnerChoice).assertCountEquals(0)
        captureScreenRoboImage(File(output, "ordinary-options.png"))
        compose.onNode(normalOptions).performKeyInput { pressKey(Key.ButtonB) }
        compose.waitUntil(15000) { compose.onAllNodes(normalOptions).fetchSemanticsNodes().isEmpty() }
        compose.onNode(secondCapsule).assertIsDisplayed()
        check(launches == 0) { "Opening a game page or options launched a fixture" }
    }

    private val hidden = settingsHiddenPlaceScreens(UiMode.FULL)
    private val library = Library(emptyList())

    // Exercise the shelves and system carousel, not the common empty-library prompt.
    private val pc = listOf("Star Orchard", "Night Ferry", "Cloud Harbor", "Slate Garden", "Hollow Tide", "Silver Arch", "Amber Vale", "Quiet Moon").mapIndexed { index, title ->
        LibraryEntry(id = "folder:sample$index", title = title, kind = LibraryEntryKind.WINE_PROFILE,
            pcInfo = PcInfo(installed = true), lastPlayedEpochMs = System.currentTimeMillis() - (index + 1) * 60_000L)
    }
    private val retro = listOf(
        LibraryEntry("/roms/snes/Peak.sfc", "Peak", LibraryEntryKind.CONSOLE_ROM, systemId = "snes"),
        LibraryEntry("/roms/nes/Moon.nes", "Moon", LibraryEntryKind.CONSOLE_ROM, systemId = "nes"),
    )
    private val apps = listOf(LibraryEntry("org.example.reader", "Reader", LibraryEntryKind.NATIVE_ANDROID_APP))

    // A deliberately non-playable cartridge header, with a made-up identity and a cached title rating.
    // Both online game-info providers read local fixture caches; no real game or remote lookup is needed.
    private lateinit var compatibilityRom: LibraryEntry
    private val fixtureRating = "Fixture rating from synthetic title list"
    private var pcMenuOpened = 0
    private var initialGrants = emptyMap<String, dev.droidtop.pluginhost.GrantState>()


    private fun prepareCompatibilityFixtures() {
        val context = RuntimeEnvironment.getApplication()
        AndroidScreenWalkFixtures.registerStore(context)
        AndroidScreenWalkFixtures.installPlugin(context)
        initialGrants = AndroidScreenWalkFixtures.grants(context)
        val directory = File(context.cacheDir, "gameinfo").apply { mkdirs() }
        val rom = File(directory, "compatibility-fixture.3ds")
        val bytes = ByteArray(0x200)
        "NCSD".toByteArray().copyInto(bytes, 0x100)
        val id = 0x1234567890ABCDEFL
        for (i in 0..7) bytes[0x108 + i] = (id ushr (8 * i)).toByte()
        rom.writeBytes(bytes)
        check(EmulatorCompat.nintendo3dsTitleId(rom) == "1234567890ABCDEF")
        File(directory, "compat-azahar.tsv").writeText("1234567890ABCDEF\t$fixtureRating")
        compatibilityRom = LibraryEntry(rom.absolutePath, "Fixture cartridge", LibraryEntryKind.CONSOLE_ROM, systemId = "n3ds")
        val hltb = File(directory, "hltb").apply { mkdirs() }
        for (entry in listOf(compatibilityRom, pc.first())) {
            val title = entry.gameName ?: GameNaming.displayName(entry.title)
            val wanted = HltbMatch.normalize(title).take(80)
            File(hltb, "$wanted.json").writeText(JSONObject().put("at", System.currentTimeMillis()).put("state", "missing").toString())
        }
        GameInfoPrefs.setLookups(context, true)
    }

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
        add(Page("game-compatibility-rom"))
        add(Page("game-compatibility-pc"))
        add(Page("pc-games-all", GamingSection.PC_GAMES))
        add(Page("quick-menu-plugins"))
        add(Page("quick-menu-plugin-detail"))
        add(Page("permissions-review"))
        add(Page("accounts-connected-detail"))
    }

    private fun walk(theme: String) {
        val output = File("build/screen-walk/$theme").apply { mkdirs() }
        val stages = File(output, "stages.txt")
        stages.writeText("fixtures starting\n")
        fun stage(message: String) = stages.appendText("$message\n")
        // The main navigation walk intentionally uses the real no-art route. Artwork decoding is a
        // separate native process: a Robolectric JNI abort must not erase navigation evidence.
        prepareCompatibilityFixtures()
        stage("signed plugin, store and compatibility fixtures ready")
        val pages = inventory()
        val rows = pages.map { page ->
            JSONObject().put("id", page.id).put("section", page.section?.name ?: page.id)
                .put("label", page.category?.label ?: page.id)
                .put("file", page.id.replace('/', '-') + ".png").put("shown", false)
        }
        fun save() = File(output, "inventory.json").writeText(JSONArray(rows).toString(2))
        save()
        stage("inventory saved")
        check(pages.distinctBy { it.id }.size == pages.size)
        val current = mutableStateOf(pages.first())
        GamingTheme.setAppearance(theme == "light")
        stage("compose content starting")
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
        stage("compose content set")
        for ((index, page) in pages.withIndex()) {
            stage("opening ${page.id}")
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
            if (page.id.startsWith("game-compatibility-")) openCompatibility(page.id.endsWith("rom"))
            when (page.id) {
                "pc-games-all" -> openAllGames()
                "quick-menu-plugins" -> openPluginFeature(detail = false)
                "quick-menu-plugin-detail" -> openPluginFeature(detail = true)
                "permissions-review" -> openPermissionReview()
                "accounts-connected-detail" -> openConnectedAccount()
            }
            val file = File(output, rows[index].getString("file"))
            stage("capturing ${page.id}")
            captureScreenRoboImage(file)
            check(file.length() > 0)
            rows[index].put("shown", true)
            save()
            stage("captured ${page.id}")
            println("screen: ${page.id} shown ($theme)")
            if (page.id.startsWith("game-compatibility-")) leaveCompatibility(page.id.endsWith("rom"))
            when (page.id) {
                "quick-menu-plugin-detail" -> {
                    compose.onNode(isDialog() and hasAnyDescendant(hasText("Version"))).performKeyInput { pressKey(Key.ButtonB) }
                    compose.waitUntil(15000) { compose.onAllNodesWithText("Manage plugins").fetchSemanticsNodes().isNotEmpty() }
                    check(AndroidScreenWalkFixtures.grants(RuntimeEnvironment.getApplication()) == initialGrants)
                }
                "permissions-review" -> {
                    check(AndroidScreenWalkFixtures.grants(RuntimeEnvironment.getApplication()) == initialGrants)
                    compose.onRoot().performKeyInput { pressKey(Key.ButtonB) }
                    compose.waitUntil(15000) { compose.onAllNodesWithText("Review app and plugin access").fetchSemanticsNodes().isNotEmpty() }
                }
                "accounts-connected-detail" -> {
                    compose.onRoot().performKeyInput { pressKey(Key.ButtonB) }
                    compose.waitUntil(15000) { compose.onAllNodesWithText("Sign out").fetchSemanticsNodes().isEmpty() }
                }
            }
        }
    }

    private fun openAllGames() {
        val all = hasText("All games", substring = true, ignoreCase = true)
        compose.waitUntil(15000) { compose.onAllNodes(all).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(all).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Star Orchard").assertIsDisplayed()
    }

    private fun openPluginFeature(detail: Boolean) {
        compose.waitUntil(15000) { compose.onAllNodesWithText(AndroidScreenWalkFixtures.pluginLabel).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(AndroidScreenWalkFixtures.pluginLabel).assertIsDisplayed()
        compose.onNodeWithText("Manage plugins").assertIsDisplayed()
        if (detail) {
            compose.onNodeWithText(AndroidScreenWalkFixtures.pluginLabel).performClick()
            compose.waitUntil(15000) { compose.onAllNodesWithText("Version").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Version").assertIsDisplayed()
        }
    }

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-night-hdpi")
    fun permissionChoicesDark() = permissionChoices("dark")

    @Test @Config(qualifiers = "en-rUS-w1280dp-h720dp-land-notnight-hdpi")
    fun permissionChoicesLight() = permissionChoices("light")

    private fun permissionChoices(theme: String) {
        AppSettingsCatalogs.ensureRegistered()
        val context = RuntimeEnvironment.getApplication()
        prepareCompatibilityFixtures()
        inventory()
        GamingTheme.setAppearance(theme == "light")
        val output = File("build/screen-walk/permission-choices").apply { mkdirs() }
        compose.setContent {
            GamingTheme {
                Surface(Modifier.fillMaxSize()) {
                    OverlayLayerHost(Modifier.fillMaxSize()) {
                        SettingsCatalogView(onBack = {}, placeScreenIds = hidden)
                    }
                }
            }
        }
        val review = "Review app and plugin access"
        val column = hasScrollToIndexAction() and hasAnyDescendant(hasText("Search settings"))
        compose.waitUntil(30000) { compose.onAllNodesWithText("Modes").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(column).performScrollToNode(hasText("Permissions"))
        compose.onNodeWithText("Permissions").performTouchInput { click() }
        compose.waitUntil(15000) { compose.onAllNodesWithText(review).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(review).performTouchInput { click() }
        compose.waitUntil(15000) { compose.onAllNodesWithText(AndroidScreenWalkFixtures.pluginLabel, substring = true).fetchSemanticsNodes().isNotEmpty() }
        captureScreenRoboImage(File(output, "$theme.png"))
        fun verifyChoices() {
            for (choice in listOf("Ask first", "Blocked")) {
                compose.onNodeWithText("${AndroidScreenWalkFixtures.pluginLabel} · Unavailable · Set to $choice").assertIsDisplayed()
            }
            check(AndroidScreenWalkFixtures.grants(context) == initialGrants)
        }
        verifyChoices()
        compose.onRoot().performKeyInput { pressKey(Key.ButtonB) }
        compose.waitUntil(15000) { compose.onAllNodesWithText(review).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(review).performKeyInput { pressKey(Key.ButtonA) }
        compose.waitUntil(15000) { compose.onAllNodesWithText(AndroidScreenWalkFixtures.pluginLabel, substring = true).fetchSemanticsNodes().isNotEmpty() }
        verifyChoices()
    }

    private fun openPermissionReview() {
        compose.waitUntil(15000) { compose.onAllNodesWithText("Permissions").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Permissions").onFirst().performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithText("Review app and plugin access").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Review app and plugin access").performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithText(AndroidScreenWalkFixtures.pluginLabel, substring = true).fetchSemanticsNodes().isNotEmpty() }
        check(AndroidScreenWalkFixtures.grants(RuntimeEnvironment.getApplication()) == initialGrants)
    }

    private fun openConnectedAccount() {
        compose.waitUntil(15000) { compose.onAllNodesWithText("Accounts & Credentials").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Accounts & Credentials").onFirst().performClick()
        val fixture = hasText(AndroidScreenWalkFixtures.storeLabel)
        compose.waitUntil(15000) { compose.onAllNodesWithText("Steam").fetchSemanticsNodes().isNotEmpty() }
        if (compose.onAllNodes(fixture).fetchSemanticsNodes().isEmpty()) {
            // Resolve the actual list once. Steam is a lazy row and goes out of composition while
            // scrolling, so a selector that requires it to stay visible loses the scroll owner.
            val list = compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Steam"))).fetchSemanticsNode()
            compose.onNode(SemanticsMatcher("Accounts list ${list.id}") { it.id == list.id }).performScrollToNode(fixture)
        }
        compose.onNode(fixture).performClick()
        // The Home/header can also contain the same account name. The detail's own signed-in
        // chip and action must both be visible, not just a matching name behind the pane.
        // StatusChip renders the full label in the active theme's case (caps or sentence case).
        val signedIn = hasText("Signed in as ${AndroidScreenWalkFixtures.accountName}", ignoreCase = true)
        try {
            compose.waitUntil(15000) { compose.onAllNodes(signedIn).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("Sign out").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(signedIn).assertIsDisplayed()
            compose.onNodeWithText("Sign out").assertIsDisplayed()
        } catch (failure: Throwable) {
            // Preserve the real synthetic detail on failure rather than trying another blind selector.
            runCatching {
                val directory = File("build/screen-walk/account-detail-failure").apply { mkdirs() }
                val file = File.createTempFile("detail-", ".png", directory)
                captureScreenRoboImage(file)
                println(compose.onAllNodes(isRoot()).fetchSemanticsNodes().map { it.toString() })
            }
            throw failure
        }
    }

    /** Drive the actual Options row and its real CatalogSheet, not a preview of the compatibility model. */
    private fun openCompatibility(isRom: Boolean) {
        compose.waitUntil(15000) { compose.onAllNodesWithText("Options").fetchSemanticsNodes().isNotEmpty() }
        // The rating is cached, but no automatic title lookup is shown on the game detail page.
        compose.onAllNodesWithText(fixtureRating, substring = true).assertCountEquals(0)
        compose.onNodeWithText("Options").performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithText("Compatibility").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Compatibility").performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithText("Players and runners", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText(fixtureRating, substring = true).assertCountEquals(0)
        if (isRom) {
            val check = hasText("Check game compatibility")
            if (compose.onAllNodes(check).fetchSemanticsNodes().isEmpty()) {
                compose.onAllNodes(hasScrollToIndexAction() and hasAnyAncestor(isDialog())).onFirst().performScrollToNode(check)
            }
            compose.onNode(check).performClick()
            compose.waitUntil(15000) { compose.onAllNodesWithText(fixtureRating, substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(fixtureRating, substring = true).performScrollTo().assertIsDisplayed()
        } else {
            compose.onAllNodesWithText("Check game compatibility").assertCountEquals(0)
        }
    }

    private fun leaveCompatibility(isRom: Boolean) {
        // The catalog owns B. It must close only the sheet and return input to the game page.
        val compatibilityDialog = isDialog() and hasAnyDescendant(hasText("Compatibility"))
        compose.onNode(compatibilityDialog).performKeyInput { pressKey(Key.ButtonB) }
        compose.waitUntil(15000) { compose.onAllNodes(compatibilityDialog).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Options").assertIsDisplayed()
        // ROM's L2 opens scoped Options. PC detail deliberately delegates L2 to its full PcGameMenu.
        val previousMenus = pcMenuOpened
        compose.onNodeWithText("Options").performKeyInput { pressKey(Key.ButtonL2) }
        if (!isRom) {
            compose.waitUntil(15000) { pcMenuOpened == previousMenus + 1 }
            check(pcMenuOpened == previousMenus + 1)
            compose.onNodeWithText("Options").performClick()
        }
        compose.waitUntil(15000) { compose.onAllNodesWithText("Compatibility").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Compatibility").assertIsDisplayed()
        compose.onNodeWithText("Compatibility").performKeyInput { pressKey(Key.ButtonB) }
        compose.waitUntil(15000) { compose.onAllNodesWithText("Compatibility").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Options").assertIsDisplayed()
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
                "quick-menu-plugins", "quick-menu-plugin-detail" -> Box(Modifier.fillMaxSize()) {
                    val homeState = remember { PcGamesState().apply { view = PcView.HOME } }
                    PcGamesSection(entries = pc, kidGamesOnly = false, retro = retro, apps = apps,
                        library = library, state = homeState, onLaunch = {}, onToggleFavorite = {}, onShowDetail = {},
                        onFocusedEntryChanged = {}, onHelpRowClaim = {}, onCanGoBackChanged = {},
                        onRequestRescan = {}, onOpenSection = {})
                    QuickMenu(null, {}, { false }, { true }, {}, startSection = QuickSection.PLUGINS)
                }
                "permissions-review", "accounts-connected-detail" -> SettingsCatalogView(onBack = {}, placeScreenIds = hidden)
                "search" -> LibrarySearchDialog(LibraryQuery(), 0, 0, {}, {}, settingsRoot = SettingsRoot.screen(hidden))
                "game-compatibility-rom" -> EntryDetailScreen(compatibilityRom, library, onLaunch = { error("Fixture must not launch") }, onClose = { error("Back must return to the game page") })
                "game-compatibility-pc" -> PcGamePage(pc.first(), listOf(pc.first()),
                    onPlay = { error("Fixture must not launch") }, onOpenDownloads = {}, onToggleFavorite = {},
                    onOpenOptions = { pcMenuOpened++ }, onClose = { error("Back must return to the game page") }, library = library)
                else -> error(page.id)
            }
            else -> PlaceCatalogView(requireNotNull(section.placeScreenId), {})
        }
    }
}
