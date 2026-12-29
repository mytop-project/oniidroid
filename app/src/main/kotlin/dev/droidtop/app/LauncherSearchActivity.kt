package dev.droidtop.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import dev.droidtop.shell.gamepad.LocalShellWindow
import dev.droidtop.shell.gamepad.currentShellWindow
import dev.droidtop.shell.gamepad.groundBackground
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.droidtop.library.LibraryKinds
import dev.droidtop.library.settings.CatalogScreen
import dev.droidtop.library.settings.SettingsScreenRegistry
import dev.droidtop.library.settings.UiMode
import dev.droidtop.library.settings.UiModeRefresh
import dev.droidtop.shell.gamepad.SettingsRoot
import dev.droidtop.library.scanFollowingGamesRoots
import dev.droidtop.library.hasGamePage
import dev.droidtop.ui.shared.LauncherSearchApp
import dev.droidtop.shell.gamepad.query.LauncherSearchScreen
import dev.droidtop.shell.standard.LauncherSearch
import kotlinx.coroutines.launch

/**
 * Standard mode's search (docs/SPEC.md 12a "Launcher search"): what the
 * launcher's drawer search field opens. It draws the shared library search
 * ([LauncherSearchScreen], the same dialog the PC library and the console
 * lists use) over the launcher: the installed apps, the library's games and
 * the download sources answer in its one ranked list, and droidtop's
 * Recommendations come from the shared dialog itself. A translucent
 * window, so the drawer stays visible behind it.
 *
 * The launcher reaches it by the action [LauncherSearch.ACTION_SEARCH]
 * because `:shell-default` cannot depend on `:app`.
 */
class LauncherSearchActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val library = LibraryCore.library(applicationContext)
        // The library this search reads is the one every surface reads: while
        // this window is up the games roots are followed, as the Games grid does.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                library.scanFollowingGamesRoots(applicationContext, LibraryKinds.GAMES)
            }
        }
        val games = library.backgroundScanState(LibraryKinds.GAMES)
        // Get games, outside Gaming (Downloads and Updates' row, mytop-project/tracker#825): the same one search Gaming opens,
        // with the source filter and what the sources feature.
        if (intent?.getBooleanExtra(EXTRA_GET_GAMES, false) == true) {
            setContent {
                dev.droidtop.app.ui.DroidtopTheme {
                    dev.droidtop.shell.gamepad.GetGamesSearch(onDismiss = { finish() })
                }
            }
            return
        }
        // Get new games, outside Gaming (Downloads and Updates' row in every mode; owner, 2026-12-11): the same page Gaming
        // opens in place, over the screen in front, on the library as first read, so the sources are asked once.
        // Updates, its one link, opens in the screen host.
        if (intent?.getBooleanExtra(EXTRA_NEW_GAMES, false) == true) {
            setContent {
                dev.droidtop.app.ui.DroidtopTheme(gamingThemed = dev.droidtop.app.ui.rememberGamingThemed()) {
                    val firstRead by androidx.compose.runtime.produceState<List<dev.droidtop.library.LibraryEntry>?>(null) {
                        value = games.filterNotNull().first()
                    }
                    CompositionLocalProvider(LocalShellWindow provides currentShellWindow()) {
                        Box(Modifier.fillMaxSize().groundBackground()) {
                            val entries = firstRead
                            if (entries == null) {
                                dev.droidtop.shell.gamepad.ShellLoading()
                            } else {
                                dev.droidtop.shell.gamepad.GetNewGamesPage(
                                    entries = entries,
                                    onOpenUpdates = {
                                        startActivity(PlaceLinks.intent(this@LauncherSearchActivity, dev.droidtop.library.settings.Place.UPDATES))
                                        finish()
                                    },
                                    onBack = { finish() },
                                )
                            }
                        }
                    }
                }
            }
            return
        }
        val initialText = intent?.getStringExtra(LauncherSearch.EXTRA_TEXT).orEmpty()
        UiModeRefresh.load(applicationContext)
        val appResultsRevision = MutableStateFlow(0L)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                LauncherSearch.changes(applicationContext).collect { appResultsRevision.update { it + 1 } }
            }
        }
        setContent {
            dev.droidtop.app.ui.DroidtopTheme {
                val entries by games.collectAsStateWithLifecycle()
                val appResultsKey by appResultsRevision.collectAsStateWithLifecycle()
                // Wait for Settings > Search bar preferences before showing optional provider results (tracker#704).
                val providers by androidx.compose.runtime.produceState(false to false) {
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.android.launcher3.LauncherPrefs.SEARCH_CALCULATOR.get(applicationContext) to
                            com.android.launcher3.LauncherPrefs.SEARCH_ANDROID_PAGES.get(applicationContext)
                    }
                }
                MobileSettingsSearchScope { settings ->
                    LauncherSearchScreen(
                        initialText = initialText,
                        games = entries,
                        calculator = providers.first,
                        androidPages = providers.second,
                        appResultsKey = appResultsKey,
                        findApps = { query ->
                            LauncherSearch.findApps(applicationContext, query).map { hit ->
                                LauncherSearchApp(
                                    key = "${hit.component.flattenToShortString()}/${hit.user}",
                                    title = hit.title,
                                    icon = hit.icon,
                                    open = {
                                        if (!LauncherSearch.launch(this@LauncherSearchActivity, hit)) {
                                            dev.droidtop.library.settings.Notices.flash(getString(R.string.launcher_search_app_unavailable), tone = dev.droidtop.library.settings.NoticeTone.Caution, context = applicationContext)
                                        }
                                    },
                                )
                            } +
                                // The apps' own shortcuts (mytop-project/tracker#704), read off the main thread.
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    if (com.android.launcher3.LauncherPrefs.SEARCH_SHORTCUTS.get(applicationContext)) {
                                        LauncherSearch.findShortcuts(applicationContext, query)
                                    } else {
                                        emptyList()
                                    }
                                }.map { hit ->
                                    LauncherSearchApp(
                                        key = "shortcut:${hit.info.`package`}/${hit.info.id}/${hit.info.userHandle}",
                                        title = hit.title,
                                        icon = hit.icon,
                                        open = {
                                            if (!LauncherSearch.launch(this@LauncherSearchActivity, hit)) {
                                                dev.droidtop.library.settings.Notices.flash(getString(R.string.launcher_search_shortcut_unavailable), tone = dev.droidtop.library.settings.NoticeTone.Caution, context = applicationContext)
                                            }
                                        },
                                        detail = "Shortcut · ${hit.appTitle}",
                                    )
                                }
                        },
                        // The game's page on the Games screen, where Play or Install is (docs/SPEC.md 12a). Standard gives
                        // Every supported library game uses the shared page, including console ROMs.
                        onOpen = { entry ->
                            if (hasGamePage(entry)) {
                                startActivity(LauncherGamesActivity.pageIntent(this@LauncherSearchActivity, entry.id))
                                finish()
                            } else {
                                GameLaunchActivity.dispatch(this@LauncherSearchActivity, entry)
                            }
                        },
                        // Mobile indexes the same actual Settings tree its Settings button opens.
                        settingsRoot = settings,
                        // The web, with the search bar's provider, as one row (mytop-project/tracker#564).
                        webSearch = { query -> app.murinelauncher.widget.search.WebSearch.open(this@LauncherSearchActivity, query) },
                        onDismiss = { finish() },
                    )
                }
            }
        }
    }

    companion object {
        private const val EXTRA_GET_GAMES = "dev.droidtop.app.extra.GET_GAMES"
        private const val EXTRA_NEW_GAMES = "dev.droidtop.app.extra.NEW_GAMES"

        /** Get new games over whatever is in front: what the sources have for the person, with Search first. */
        fun newGamesIntent(context: android.content.Context): android.content.Intent =
            android.content.Intent(context, LauncherSearchActivity::class.java)
                .putExtra(EXTRA_NEW_GAMES, true)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Get games over whatever is in front: the one search, opened on what the sources feature. */
        fun getGamesIntent(context: android.content.Context): android.content.Intent =
            android.content.Intent(context, LauncherSearchActivity::class.java)
                .putExtra(EXTRA_GET_GAMES, true)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/** The drawer's search follows the same Settings authority and visibility as the Settings entry point. */
internal fun mobileSettingsSearchRoot(mode: UiMode): CatalogScreen? =
    if (mode.hidesSettings) null else SettingsScreenRegistry.get(SettingsRoot.SCREEN_ID)

@Composable
internal fun MobileSettingsSearchScope(content: @Composable (CatalogScreen?) -> Unit) {
    val mode by UiModeRefresh.mode.collectAsStateWithLifecycle()
    val root = remember(mode) { mobileSettingsSearchRoot(mode) }
    // A mode restriction also disposes any already-open settings result. App/model refreshes
    // do not re-key the search; only a change in the owner's UI-mode authority does.
    key(mode) { content(root) }
}
