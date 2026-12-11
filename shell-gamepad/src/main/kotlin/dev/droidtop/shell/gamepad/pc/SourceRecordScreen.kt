package dev.droidtop.shell.gamepad.pc

import dev.droidtop.library.settings.words
import dev.droidtop.shell.gamepad.R
import android.content.Context
import dev.droidtop.library.GameLinks
import dev.droidtop.library.GameNaming
import dev.droidtop.library.GameUpdates
import dev.droidtop.library.Library
import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.LibraryGrouping
import dev.droidtop.library.LibraryKinds
import dev.droidtop.library.UpdateSources
import dev.droidtop.library.RecordAction
import dev.droidtop.library.RecordRow
import dev.droidtop.library.RECORD_PREFS
import dev.droidtop.library.SYSTEM_KEY_PREFIX
import dev.droidtop.library.checkRow
import dev.droidtop.library.controlRows
import dev.droidtop.library.downloadRows
import dev.droidtop.library.downloadSystems
import dev.droidtop.library.signInRow
import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.AsyncActionItem
import dev.droidtop.library.settings.CatalogGroup
import dev.droidtop.library.settings.CatalogItem
import dev.droidtop.library.settings.CatalogScreen
import dev.droidtop.library.settings.ChoiceItem
import dev.droidtop.library.settings.ChoiceOption
import dev.droidtop.library.settings.NestedScreenItem
import dev.droidtop.library.settings.Notices
import dev.droidtop.library.settings.TextBlockItem
import dev.droidtop.library.settings.ToggleItem
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * A game's update, shown where the update row is (docs/SPEC.md 7g, "Facets in place"; owner, 2026-10-24,
 * mytop-project/tracker#639: "Clicking the update should present the facet containing the downloads", and "Facets go
 * where they fit. No clunky redirects"). It is the linked source's record as a settings screen, so the Updates row
 * pushes it in place in every host that draws Updates (Gaming's places, Standard's settings, the screen host, the
 * companion), and nothing starts an activity or opens the game's page. The rows are the record page's own
 * ([recordRows], [downloadRows]) and a download is the record page's one sequence ([getDownload]).
 */
object SourceRecordScreen {
    const val ID = "update_record"

    /**
     * The update of [entryId]'s game: its Downloads first, then its changelog, overview and details. [library] is asked
     * for only when the screen is opened.
     */
    fun forUpdate(library: (Context) -> Library, entryId: String, title: String): CatalogScreen = CatalogScreen(
        id = ID,
        title = title,
        subtitle = words(R.string.gamepad_its_update),
        groups = { context -> groups(context, library(context), entryId) },
        indexGroups = { _ -> emptyList() },
    )

    private suspend fun groups(context: Context, library: Library, entryId: String): List<CatalogGroup> {
        // Waiting for the library to be read is the page's loading state (the host shows a loading row meanwhile).
        val facet = when (val found = withContext(Dispatchers.IO) { lookUp(library, entryId) }) {
            is FacetLookup.Found -> found.facet
            else -> return listOf(CatalogGroup(id = "update_record_none", title = null, items = missingItems(found, library)))
        }
        val answer = library.sourceRecord(facet.source.key, facet.externalId)
        val record = answer.record
        val retry = answer.failure?.takeUnless { answer.unsupported }?.let { failure ->
            // Asks the source again and says what it answered; the catalog host rebuilds these groups after the action,
            // so the page then shows the new answer.
            AsyncActionItem(
                id = "update_record_retry",
                title = words(R.string.gamepad_try_again),
                subtitle = failure.takeIf { record != null },
                run = { _, _ -> library.sourceRecord(facet.source.key, facet.externalId).failure ?: "Done" },
            )
        }
        val signedOut = library.sourceSignedOut(facet.source.key)
        val needsCheck = library.sourceNeedsCheck(facet.source.key)
        val prefs = context.getSharedPreferences(RECORD_PREFS, Context.MODE_PRIVATE)
        val picked = prefs.getString(SYSTEM_KEY_PREFIX + facet.source.key, null)
        val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
        val versions = CatalogGroup(
            id = "update_record_versions",
            title = null,
            // Which is which, in words: the version on offer leads, the one here is under it (mytop-project/tracker#639).
            items = listOf(
                ActionItem(
                    id = "update_record_available",
                    title = GameUpdates.availableLabel(record?.version ?: facet.entry.availableUpdate ?: "a newer version"),
                    subtitle = GameUpdates.installedLabel(facet.installed),
                ),
            ),
        )
        if (record == null) {
            val check = checkRow(facet.source.label).takeIf { needsCheck && !answer.unsupported }
            val signIn = signInRow(facet.source.label, null, signedOut).takeUnless { needsCheck || answer.unsupported }
            return listOf(
                versions,
                CatalogGroup(
                    id = "update_record_missing",
                    title = null,
                    items = listOfNotNull(
                        ActionItem(
                            id = "update_record_missing_row",
                            title = if (answer.unsupported) "${facet.source.label} has no update page" else "${facet.source.label} has no page for #${facet.externalId}",
                            subtitle = answer.failure,
                        ),
                        check?.let { browserCheckItem("update_record_browser_check", it, library, facet.source.key) },
                        signIn?.let { signInItem("update_record_sign_in", it, library, facet.source.key) },
                        retry,
                    ),
                ),
            )
        }
        fun items(rows: List<RecordRow>, part: String): List<CatalogItem> = rows.mapIndexedNotNull { index, row ->
            itemOf(row, "update_record_${part}_$index", library, facet, record)
        }
        val head = listOfNotNull(checkRow(facet.source.label).takeIf { needsCheck }, signInRow(facet.source.label, record, signedOut).takeIf { !needsCheck })
        val offered = downloadSystems(record)
        val system = if (offered.size >= 2) {
            val current = dev.droidtop.library.DownloadLines.picked(offered, picked)
            ChoiceItem(
                id = "update_record_system",
                title = words(R.string.gamepad_system),
                subtitle = words(R.string.gamepad_which_system_s_links_are_listed),
                options = offered.map { ChoiceOption(it, dev.droidtop.library.DownloadLines.label(it)) },
                current = current,
                onSelect = { ctx, value ->
                    ctx.getSharedPreferences(RECORD_PREFS, Context.MODE_PRIVATE).edit().putString(SYSTEM_KEY_PREFIX + facet.source.key, value).apply()
                },
            )
        } else {
            null
        }
        // The record page's Downloads rows, less its System row: here the system is the choice above.
        val downloads = downloadRows(
            record, picked, dev.droidtop.library.DownloadPick.isSteamCopy(facet.entry), dev.droidtop.library.DownloadPick.systemsFor(facet.entry),
        ).filterNot { it.action == RecordAction.PickSystem }
        // A heading ("Extras", "Other builds") starts a group of its own, titled by it, rather than being a row
        // (mytop-project/tracker#859).
        val headed = downloads.withIndex().filter { it.value.heading }
        val firstHeading = headed.firstOrNull()?.index ?: downloads.size
        val sections = headed.mapIndexed { n, (at, heading) ->
            val end = headed.getOrNull(n + 1)?.index ?: downloads.size
            CatalogGroup(
                id = "update_record_downloads_$n",
                title = listOfNotNull(heading.title, heading.subtitle).joinToString(" \u00b7 "),
                items = items(downloads.subList(at + 1, end), "links_$n"),
            )
        }
        return listOf(
            versions,
            CatalogGroup(
                id = "update_record_downloads",
                title = RecordTab.DOWNLOADS.label,
                items = listOfNotNull(retry) + items(head, "head") + listOfNotNull(system) +
                    items(downloads.subList(0, firstHeading), "links"),
            ),
        ) + sections + listOf(
            CatalogGroup(
                id = "update_record_changelog",
                title = RecordTab.CHANGELOG.label,
                items = listOf(TextBlockItem(id = "update_record_changelog_text", text = record.changelog ?: "The source gives no changelog")),
            ),
            CatalogGroup(
                id = "update_record_overview",
                title = RecordTab.OVERVIEW.label,
                items = items(controlRows(record), "controls") +
                    TextBlockItem(id = "update_record_overview_text", text = record.overview ?: "The source gives no description"),
            ),
            CatalogGroup(
                id = "update_record_info",
                title = RecordTab.INFO.label,
                // Change link is the game page's (its sources); here only what can be read or opened.
                items = items(recordRows(record, RecordTab.INFO, picked) { ms -> dateFormat.format(Date(ms)) }.filterNot { it.action == RecordAction.Relink }, "info"),
            ),
        )
    }

    /** One record row as a settings row: a download asks once more, then gets; the rest say what they hold. */
    private fun itemOf(row: RecordRow, id: String, library: Library, facet: UpdateFacet, record: UpdateSources.Record): CatalogItem? =
        when (val action = row.action) {
            is RecordAction.Download -> AsyncActionItem(
                id = id,
                title = row.title,
                subtitle = row.subtitle,
                confirmTitle = "Download this version? It lands beside your other versions",
                run = { _, onStatus -> getDownload(library, facet.source, record, action.download, facet.gameName, facet.entry, onStatus) },
            )
            RecordAction.GetBest -> AsyncActionItem(
                id = id,
                title = row.title,
                subtitle = row.subtitle,
                confirmTitle = "Get the update? OniiDroid picks the build and the host, and it lands beside your other versions",
                run = { ctx, onStatus -> getBest(library, facet.source, record, facet.gameName, facet.entry, dev.droidtop.library.HostOrder.get(ctx), onStatus) },
            )
            // A build's hosts to choose from, Try in order first (mytop-project/tracker#859), as on the record page.
            is RecordAction.Group -> NestedScreenItem(
                id = id,
                title = row.title,
                subtitle = row.subtitle,
                valueLabel = row.value?.let { value -> { _: Context -> value } },
                inline = CatalogScreen(
                    id = "${id}_hosts",
                    title = row.title,
                    subtitle = words(R.string.gamepad_pick_a_host_or_try_them),
                    groups = {
                        listOf(
                            CatalogGroup(
                                id = "${id}_hosts_list",
                                title = null,
                                items = dev.droidtop.library.hostChoices(action.downloads).mapIndexed { n, choice ->
                                    AsyncActionItem(
                                        id = "${id}_host_$n",
                                        title = choice.title,
                                        subtitle = choice.subtitle,
                                        run = { ctx, onStatus ->
                                            if (choice.inOrder) {
                                                getGroup(library, facet.source, record, choice.downloads, facet.gameName, facet.entry, dev.droidtop.library.HostOrder.get(ctx), onStatus)
                                            } else {
                                                getDownload(library, facet.source, record, choice.downloads.single(), facet.gameName, facet.entry, onStatus)
                                            }
                                        },
                                    )
                                },
                            ),
                        )
                    },
                ),
            )
            RecordAction.SignIn -> signInItem(id, row, library, facet.source.key)
            RecordAction.PassCheck -> browserCheckItem(id, row, library, facet.source.key)
            // A web page is the person's own pick of a row, in a browser; never the update row's A.
            is RecordAction.Open -> ActionItem(
                id = id,
                title = row.title,
                value = row.value,
                run = { ctx ->
                    dev.droidtop.library.Links.open(ctx, action.url)
                },
            )
            // Open thread (mytop-project/tracker#862): the source's page in droidtop's web view; what the person starts is placed.
            RecordAction.OpenThread -> AsyncActionItem(
                id = id,
                title = row.title,
                subtitle = row.subtitle,
                run = { _, onStatus -> library.openUpdateThread(facet.source.key, record.externalId, record.version, facet.gameName, facet.entry, onStatus) },
            )
            // The host refreshes the switch, and the plugin's message explains what the action did.
            is RecordAction.Control -> if (action.control.kind == UpdateSources.Control.Kind.TOGGLE) {
                ToggleItem(
                    id = id,
                    title = row.title,
                    subtitle = row.subtitle,
                    current = action.control.on,
                    onToggle = { ctx, on ->
                        val message = library.runSourceControl(facet.source.key, record.externalId, action.control, on)
                        if (message.isNotBlank()) Notices.flash(message, source = facet.source.label, context = ctx)
                    },
                )
            } else {
                AsyncActionItem(
                    id = id,
                    title = row.title,
                    subtitle = row.subtitle,
                    // The question names what is lost for a danger button (docs/plugin-api.md 1.10, `confirm`), not just the title.
                    confirmTitle = action.control.question,
                    run = { _, _ -> library.runSourceControl(facet.source.key, record.externalId, action.control, null).ifBlank { "Done" } },
                )
            }
            RecordAction.Relink, RecordAction.PickSystem, RecordAction.Retry -> null
            null -> ActionItem(id = id, title = row.title, subtitle = row.subtitle, value = row.value)
        }

    /**
     * Why there is no update page, and the way on (the UI review, owner, 2026-12-11: "No source page for this update"
     * with nothing to press): the library still being read waits again, a game gone from the library leads to Game
     * folders, a source that is gone leads to Plugins, and a game that links no source now says where it is linked.
     */
    private fun missingItems(found: FacetLookup, library: Library): List<CatalogItem> = when (found) {
        FacetLookup.StillReading -> listOf(
            ActionItem(id = "update_record_reading", title = words(R.string.gamepad_update_library_still_read), subtitle = words(R.string.gamepad_update_opens_once_read)),
            AsyncActionItem(
                id = "update_record_reading_retry",
                title = words(R.string.gamepad_try_again),
                // The host builds the page again after this, and that waits for the library once more.
                run = { _, _ -> if (waitForLibrary(library) != null) words(R.string.gamepad_update_library_read) else words(R.string.gamepad_update_library_still_read) },
            ),
        )
        FacetLookup.NotInLibrary -> listOf(
            ActionItem(id = "update_record_gone", title = words(R.string.gamepad_update_game_gone), subtitle = words(R.string.gamepad_update_game_gone_line)),
            NestedScreenItem(id = "update_record_folders", title = words(R.string.gamepad_game_folders), registryId = dev.droidtop.library.settings.GamingSettingsCatalog.GAME_FOLDERS_SCREEN),
        )
        FacetLookup.SourceGone -> listOf(
            ActionItem(id = "update_record_no_page", title = words(R.string.gamepad_no_source_page_for_this_update), subtitle = words(R.string.gamepad_update_source_gone)),
            NestedScreenItem(id = "update_record_plugins", title = words(R.string.gamepad_open_plugins), registryId = dev.droidtop.library.integrations.AcquireContentSources.PLUGINS_SCREEN_ID),
        )
        FacetLookup.NoLink -> listOf(
            ActionItem(id = "update_record_no_page", title = words(R.string.gamepad_no_source_page_for_this_update), subtitle = words(R.string.gamepad_the_source_naming_the_newer_version)),
            AsyncActionItem(id = "update_record_relook", title = words(R.string.gamepad_try_again), run = { _, _ -> words(R.string.gamepad_update_looked_again) }),
        )
        is FacetLookup.Found -> emptyList()
    }

    private fun signInItem(id: String, row: RecordRow, library: Library, sourceKey: String) = AsyncActionItem(
        id = id,
        title = row.title,
        subtitle = row.subtitle,
        run = { _, _ -> if (library.signInToSource(sourceKey)) "Signed in" else "Not signed in" },
    )

    private fun browserCheckItem(id: String, row: RecordRow, library: Library, sourceKey: String) = AsyncActionItem(
        id = id,
        title = row.title,
        subtitle = row.subtitle,
        run = { _, _ -> if (library.passSourceCheck(sourceKey)) "Browser check completed" else "The check was not completed" },
    )
}

/** What the update screen is for: the game, the source its update comes from and the record, and the version here. */
internal class UpdateFacet(
    val entry: LibraryEntry,
    val gameName: String,
    val source: UpdateSources.Source,
    val externalId: String,
    val installed: String?,
)

/** What [lookUp] found for an update's page: the page's facts, or why there is none. */
internal sealed interface FacetLookup {
    class Found(val facet: UpdateFacet) : FacetLookup

    /** The library was not read within [LIBRARY_WAIT_MS]. */
    data object StillReading : FacetLookup

    /** The game is not in the library now (removed, or its folder moved). */
    data object NotInLibrary : FacetLookup

    /** The game links no source with an update page now. */
    data object NoLink : FacetLookup

    /** The source the game links is not installed or not on. */
    data object SourceGone : FacetLookup
}

/** How long the update page waits for the library to be read before it says so. */
private const val LIBRARY_WAIT_MS = 20_000L

/** The library's games, read first when no read has finished yet (it joins a read already running); null when it took too long. */
private suspend fun waitForLibrary(library: Library): List<LibraryEntry>? {
    val state = library.backgroundScanState(LibraryKinds.GAMES)
    return state.value ?: run {
        library.scanInBackground(LibraryKinds.GAMES)
        kotlinx.coroutines.withTimeoutOrNull(LIBRARY_WAIT_MS) { state.filterNotNull().first() }
    }
}

/**
 * [entryId]'s game, the source its update comes from and the record, or why no source page can show it. Waits for the
 * library when it is still being read, as Computers does: an update opened before the read finished said "No source
 * page for this update" (the UI review, 2026-12-11). IO.
 */
internal suspend fun lookUp(library: Library, entryId: String): FacetLookup {
    val entries = waitForLibrary(library) ?: return FacetLookup.StillReading
    val group = LibraryGrouping.group(entries).firstOrNull { group -> group.displayEntry.id == entryId || entryId in group.entriesByPath }
        ?: return FacetLookup.NotInLibrary
    val links: GameLinks = library.gameLinks(group.entriesByPath.keys) ?: return FacetLookup.NoLink
    val link = links.updateLink ?: return FacetLookup.NoLink
    val source = library.updateSources().firstOrNull { it.key == link.source } ?: return FacetLookup.SourceGone
    return FacetLookup.Found(
        UpdateFacet(group.displayEntry, GameNaming.displayName(group.game.name), source, link.externalId, group.game.defaultVersion?.version),
    )
}
