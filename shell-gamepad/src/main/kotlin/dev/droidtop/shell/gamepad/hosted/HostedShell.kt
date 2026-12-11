package dev.droidtop.shell.gamepad.hosted

import dev.droidtop.library.settings.words
import dev.droidtop.shell.gamepad.R
import dev.droidtop.shell.gamepad.input.GatePadInThisDialog
import dev.droidtop.shell.gamepad.input.HideSystemBarsInThisDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.droidtop.library.Library
import dev.droidtop.library.settings.CatalogScreenLink
import dev.droidtop.library.settings.Place
import dev.droidtop.library.settings.UiModePrefs
import dev.droidtop.shell.gamepad.LocalShellWindow
import dev.droidtop.shell.gamepad.QuickMenu
import dev.droidtop.shell.gamepad.QuickSection
import dev.droidtop.shell.gamepad.currentShellWindow
import kotlinx.coroutines.launch
import dev.droidtop.shell.gamepad.ShellDialog
import dev.droidtop.library.itemName
import dev.droidtop.library.message
import dev.droidtop.runtime.tasks.text
import dev.droidtop.shell.gamepad.groundBackground
import dev.droidtop.library.scraper.isPcOrEngineGame
import androidx.compose.ui.window.DialogProperties

/**
 * The Quick Menu outside Gaming (docs/SPEC.md 7j, mytop-project/tracker#350): Desktop's tray opens the same
 * sheet Gaming's R2 does, with its running apps, notifications, system, audio, display, performance,
 * downloads and plugin sections, instead of a second control panel of its own. No game is running in it
 * (a game launched from Desktop is an Android task, listed under Running apps); the places open in
 * droidtop's screen host.
 */
@Composable
fun QuickMenuStandalone(
    onOpenStartMenu: () -> Unit,
    onDismiss: () -> Unit,
    // The tab it opens on (OverlayQuickMenuRigTest opens each one); null for the menu's own choice.
    startSection: QuickSection? = null,
    // Power and mode's Search tile (mytop-project/tracker#621 M4), where the host has the one search (over a game); null
    // for none (Desktop's tray). Kiosk and Kid never get it, as in Gaming.
    onSearch: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val uiMode by dev.droidtop.library.settings.UiModeRefresh.mode.collectAsState()
    val searchable = onSearch != null && dev.droidtop.shell.gamepad.menuSectionsFor(uiMode).any { it.managesDevice }
    CompositionLocalProvider(LocalShellWindow provides currentShellWindow()) {
        QuickMenu(
            runningEntry = null,
            onOpenLeftMenu = onOpenStartMenu,
            openPlace = { screenId ->
                context.startActivity(CatalogScreenLink.intent(context, screenId))
                true
            },
            placeAvailable = { screenId ->
                val place = Place.byScreenId(screenId)
                place == null || place in Place.reachable(UiModePrefs.get(context))
            },
            onDismiss = onDismiss,
            startSection = startSection,
            onSearch = onSearch?.takeIf { searchable },
        )
    }
}

/**
 * What Android's accessibility button opens (mytop-project/tracker#839; the owner: "We should probably add an accessibility
 * button that lets the user pick what menu to open"): the touch route to the menus the HOME chords open, for a person
 * with no pad. Four rows, each opening the same menu its chord does, not a copy: the Quick Menu (HOME + R2), the menu of
 * what is in front (HOME + L2; [contextTitle] names it), the Start menu (HOME + Start), and the mode switcher.
 */
@Composable
fun MenuPickerStandalone(
    contextTitle: String,
    onQuickMenu: () -> Unit,
    onContextMenu: () -> Unit,
    onStartMenu: () -> Unit,
    onSwitchMode: () -> Unit,
    onDismiss: () -> Unit,
) {
    CompositionLocalProvider(LocalShellWindow provides currentShellWindow()) {
        dev.droidtop.shell.gamepad.ActionSheet(
            title = "droidtop",
            rows = listOf(
                dev.droidtop.shell.gamepad.ActionRow("Quick Menu", "What R2 opens: running apps, notifications, settings", onSelect = onQuickMenu),
                dev.droidtop.shell.gamepad.ActionRow(contextTitle, "What L2 opens for what is on screen", onSelect = onContextMenu),
                dev.droidtop.shell.gamepad.ActionRow("Start menu", "What Start opens: OniiDroid's places", onSelect = onStartMenu),
                dev.droidtop.shell.gamepad.ActionRow("Switch mode", "Gaming, Mobile or Desktop", onSelect = onSwitchMode),
            ),
            onDismiss = onDismiss,
        )
    }
}

/** A hosted list sheet's width where the window allows: four hint pills fit on one line. */

/**
 * The left menu's launcher content over a game (HOME + Start, docs/SPEC.md "In-game overlays: HOME chords",
 * mytop-project/tracker#740): the shell's own [dev.droidtop.shell.gamepad.LeftMenu], with the destinations the UI mode
 * allows, Resume first while a game runs and the cursor on it. A destination is opened by the host
 * ([onOpenSection], a Gaming section's name, and its place's screen id when it is a place), which leaves the game
 * for droidtop; R2 swaps to the Quick Menu, as it does in Gaming.
 */
@Composable
fun LeftMenuStandalone(
    // Whether Gaming is the mode in use: only then are Gaming's own sections offered, since they open Gaming; the places
    // (Downloads and the rest) open in every mode.
    gamingSections: Boolean,
    runningTitle: String?,
    onResume: () -> Unit,
    onOpenSection: (section: String, placeScreenId: String?) -> Unit,
    onOpenQuickMenu: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Read from storage before anything is drawn: over a game the shell may never have loaded the live mode, and Kiosk
    // and Kid must not show the places for a frame.
    val context = LocalContext.current
    val stored by androidx.compose.runtime.produceState<dev.droidtop.library.settings.UiMode?>(null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { UiModePrefs.get(context) }
    }
    val uiMode = stored ?: return
    val all = dev.droidtop.shell.gamepad.menuSectionsFor(uiMode)
    val sections = if (gamingSections) all else all.filter { it.placeScreenId != null }
    CompositionLocalProvider(LocalShellWindow provides currentShellWindow()) {
        dev.droidtop.shell.gamepad.LeftMenu(
            entries = dev.droidtop.shell.gamepad.leftMenuEntries(sections),
            current = null,
            runningTitle = runningTitle,
            onResume = onResume,
            onSelect = { entry -> onOpenSection(entry.section.name, entry.section.placeScreenId) },
            onOpenQuickMenu = onOpenQuickMenu,
            onDismiss = onDismiss,
        )
    }
}

/**
 * The running game's own overlay (HOME + L2, docs/SPEC.md "In-game overlays: HOME chords", mytop-project/tracker#740): its
 * own surface, not the Quick Menu (the owner, 2026-10-29: "You shouldn't be adding to tbe quick menu. The pause goes in
 * the overlay, which is supposed to be different"). It is the running game's sheet ([RunningGameSheet][dev.droidtop.shell.gamepad.RunningGameSheet]),
 * the same one L2 opens on the running game in Gaming: Resume closes the overlay (the game never left), Restart starts
 * the game again with [onLaunch] once it really ended, and Game options is what L2 opens on the game in Gaming
 * ([dev.droidtop.shell.gamepad.pc.PcGameMenu] with its page for a PC or engine game, the game menu with Gaming's detail
 * screen for a console game).
 */
@Composable
fun GameOptionsStandalone(
    library: Library,
    entry: dev.droidtop.library.LibraryEntry,
    onResume: () -> Unit,
    onLaunch: (dev.droidtop.library.LibraryEntry) -> Unit,
    onOpenDownloads: () -> Unit,
    onDismiss: () -> Unit,
) {
    var optionsOpen by remember(entry.id) { mutableStateOf(false) }
    CompositionLocalProvider(
        LocalShellWindow provides currentShellWindow(),
        dev.droidtop.shell.gamepad.LocalRunningGameHost provides remember(library) { dev.droidtop.shell.gamepad.RunningGameHost(library, onLaunch) },
    ) {
        if (optionsOpen) {
            dev.droidtop.shell.gamepad.GameOptionsOfRunningGame {
                RunningGameOptions(library, entry, onResume, onOpenDownloads, onClose = { optionsOpen = false })
            }
            return@CompositionLocalProvider
        }
        dev.droidtop.shell.gamepad.RunningGameSheet(
            entry = entry,
            onResume = onResume,
            onGameOptions = { optionsOpen = true },
            onDismiss = onDismiss,
            resumeDetail = "Back to the game; it never stopped",
        )
    }
}

/**
 * The running game's Game options: what L2 opens on [entry] in Gaming, drawn over the game or over Gaming on coming back
 * to it. [onClose] goes back to the running game's sheet.
 */
@Composable
internal fun RunningGameOptions(
    library: Library,
    entry: dev.droidtop.library.LibraryEntry,
    onResume: () -> Unit,
    onOpenDownloads: () -> Unit,
    onClose: () -> Unit,
) {
    var pageOpen by remember(entry.id) { mutableStateOf(false) }
    var detailOpen by remember(entry.id) { mutableStateOf(false) }
    GameOptions(library, entry, onResume, onOpenDownloads, onClose, pageOpen, { pageOpen = it }, detailOpen, { detailOpen = it })
}

@Composable
private fun GameOptions(
    library: Library,
    entry: dev.droidtop.library.LibraryEntry,
    onResume: () -> Unit,
    onOpenDownloads: () -> Unit,
    onClose: () -> Unit,
    pageOpen: Boolean,
    setPageOpen: (Boolean) -> Unit,
    detailOpen: Boolean,
    setDetailOpen: (Boolean) -> Unit,
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    if (entry.isPcOrEngineGame) {
        if (pageOpen) {
            dev.droidtop.shell.gamepad.pc.PcGameStandalone(
                library = library,
                entryId = entry.id,
                onLaunch = { onResume() },
                onOpenDownloads = onOpenDownloads,
                onClose = { setPageOpen(false) },
            )
        } else {
            dev.droidtop.shell.gamepad.pc.PcGameMenu(
                entry = entry,
                library = library,
                onLaunch = onResume,
                onClose = onClose,
                onOpenPage = { setPageOpen(true) },
                onOpenDownloads = onOpenDownloads,
            )
        }
        return
    }
    if (detailOpen) {
        ShellDialog(
            onDismissRequest = { setDetailOpen(false) },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            GatePadInThisDialog()
            HideSystemBarsInThisDialog()
            Box(Modifier.fillMaxSize().groundBackground()) {
                dev.droidtop.shell.gamepad.EntryDetailScreen(
                    entry = entry,
                    library = library,
                    onLaunch = onResume,
                    onClose = { setDetailOpen(false) },
                )
            }
        }
        return
    }
    dev.droidtop.shell.gamepad.AppOptionsMenu(
        entry = entry,
        detailsLabel = "Game details",
        onDetails = { setDetailOpen(true) },
        onToggleFavorite = {
            // Back to the overlay once it is written: the scope ends with this menu.
            scope.launch {
                library.toggleFavorite(entry)
                onClose()
            }
        },
        onDismiss = onClose,
    )
}

/**
 * HOME + L2 over an app droidtop did not launch, Android's Settings included (docs/SPEC.md "In-game overlays: HOME
 * chords", mytop-project/tracker#740): that app's menu over it. Its name, then Resume (closes the overlay; the app never
 * left), Close the app on a second press (the task manager's one way, [dev.droidtop.runtime.tasks.TaskManager.close],
 * its outcome said on the row) and App info (Android's page for the app, [onAppInfo]).
 */
@Composable
fun AppInFrontStandalone(
    packageName: String,
    onResume: () -> Unit,
    onAppInfo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val label by androidx.compose.runtime.produceState(packageName, packageName) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val pm = context.packageManager
                pm.getApplicationInfo(packageName, 0).loadLabel(pm).toString()
            }.getOrDefault(packageName)
        }
    }
    var asking by remember(packageName) { mutableStateOf(false) }
    var said by remember(packageName) { mutableStateOf<String?>(null) }
    CompositionLocalProvider(LocalShellWindow provides currentShellWindow()) {
        dev.droidtop.shell.gamepad.ActionSheet(
            title = label,
            rows = listOf(
                dev.droidtop.shell.gamepad.ActionRow("Resume", "Back to the app; it never stopped") { onResume() },
                dev.droidtop.shell.gamepad.ActionRow(
                    title = words(R.string.gamepad_close_the_app),
                    detail = said ?: "Ends it the way the task manager does",
                    danger = true,
                ) { asking = true },
                dev.droidtop.shell.gamepad.ActionRow("App info", "Android's page for the app") { onAppInfo() },
            ),
            onDismiss = onDismiss,
        )
        if (asking) {
            dev.droidtop.shell.gamepad.ConfirmDialog(
                question = "Close $label?",
                action = "Close the app",
                onConfirm = {
                    asking = false
                    scope.launch {
                        val outcome = dev.droidtop.runtime.tasks.TaskManager.close(context, packageName)
                        said = outcome.text
                        if (outcome == dev.droidtop.runtime.tasks.CloseOutcome.Closed) onDismiss()
                    }
                },
                onCancel = { asking = false },
            )
        }
    }
}
