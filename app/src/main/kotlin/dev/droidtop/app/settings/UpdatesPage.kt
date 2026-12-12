package dev.droidtop.app.settings

import android.content.Context
import android.content.Intent
import dev.droidtop.app.LibraryCore
import dev.droidtop.app.update.AppSelfUpdate
import dev.droidtop.app.update.UpdateChecks
import dev.droidtop.app.update.UpdateKinds
import dev.droidtop.app.update.UpdateNow
import dev.droidtop.library.GameUpdates
import dev.droidtop.library.LibraryGrouping
import dev.droidtop.library.LibraryKinds
import dev.droidtop.lib.ui.format.ValueFormat
import dev.droidtop.library.integrations.AppCatalogs
import dev.droidtop.library.integrations.EngineCoreList
import dev.droidtop.library.integrations.GetGamesEntry
import dev.droidtop.library.integrations.PluginCatalog
import dev.droidtop.library.integrations.PluginCatalogScreen
import dev.droidtop.library.integrations.PluginJobsScreen
import dev.droidtop.library.integrations.PluginRepoUpdates
import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.ButtonRole
import dev.droidtop.library.settings.CatalogLayout
import dev.droidtop.library.settings.CatalogPage
import dev.droidtop.library.settings.PageButton
import dev.droidtop.library.settings.PageHeader
import dev.droidtop.library.settings.UpdatesWaiting
import dev.droidtop.library.settings.AsyncActionItem
import dev.droidtop.library.settings.CatalogGroup
import dev.droidtop.library.settings.CatalogItem
import dev.droidtop.library.settings.CatalogScreen
import dev.droidtop.library.settings.ChoiceItem
import dev.droidtop.library.settings.ChoiceOption
import dev.droidtop.library.settings.NestedScreenItem
import dev.droidtop.library.settings.TextBlockItem
import dev.droidtop.library.settings.ToggleItem
import dev.droidtop.library.integrations.UpdateTags
import dev.droidtop.library.stores.StoreAutoUpdates
import dev.droidtop.library.stores.StoreInstallJob
import dev.droidtop.pluginhost.DownloadJobs
import dev.droidtop.pluginhost.JobState
import dev.droidtop.pluginhost.PluginJobsCenter
import dev.droidtop.pluginhost.PluginStore
import dev.droidtop.pluginhost.UserOriginKeys
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Updates: one first-class page for everything that has a newer version (docs/SPEC.md 10b "The Updates page",
 * mytop-project/tracker#792; the owner, 2026-10-30: "We need a cleaner and more uniform updates page that covers everything
 * (plugins, games, etc)"). Its header says when droidtop last checked; its bar is Check now and Update all; its views,
 * on the shell's strip (L1 and R1), are All and each kind that has updates, each with its count. Every update is one
 * row of one shape: its picture, its name, "installed → available · size · from where", and its state in the value
 * column (Update, its percent while it downloads, Waiting, Failed · Retry), A starting it. A row's state is its
 * download job's, read from the jobs center (mytop-project/tracker#833): the page keeps none of its own. It reads only what
 * checks already recorded; Check now is what asks. The page is its own: the Quick Menu's Downloads and Updates tab, the
 * left menu (with its badge) and the companion reach it, each saying how many are waiting ([UpdatesWaiting]); none
 * draws its rows.
 */
object UpdatesPage {
    /** Install debug builds: for finding faults in droidtop itself, so it is in the Developer menu (docs/SPEC.md 7, "Developer menu"). */
    fun debugBuildsItem(context: android.content.Context): CatalogItem {
        val update = AppSelfUpdate
        return ToggleItem(
            id = "updates_debug_builds",
            title = "Install debug builds",
            // A device can be ON a debug build while this stays Off: both variants are signed with the same
            // key, so Check now finds and installs the faster release build either way.
            subtitle = when {
                update.debugBuilds(context) ->
                    "Debug builds are much slower"
                AppSettingsCatalogs.ctxIsDebuggable(context) ->
                    "Running a debug build"
                else -> "Much slower. For finding OniiDroid bugs"
            },
            current = update.debugBuilds(context),
            onToggle = { ctx, value -> update.setDebugBuilds(ctx, value) },
        )
    }

    /**
     * The Quick Menu's Downloads tab (mytop-project/tracker#749): the running and recent jobs, under one row that opens
     * Updates and says how many are waiting (the owner, 2026-10-30: "An updates link should be in the Downloads and
     * Updates tab. Not there directly, but a shortcut"). The updates themselves are only on their page.
     */
    fun quickMenuScreen() = CatalogScreen(
        id = PluginJobsScreen.QUICK_MENU_ID,
        title = "Downloads",
        groups = { context ->
            UpdatesWaiting.refresh?.invoke(context)
            listOf(PluginJobsScreen.updatesGroup()) + PluginJobsScreen.jobGroups()
        },
        live = kotlinx.coroutines.flow.combine(UpdatesWaiting.count, dev.droidtop.pluginhost.PluginJobsCenter.entries()) { _, _ -> },
    )

    /** The page, wherever it is opened: the left menu's Updates, a notification, Settings, the Quick Menu's row. */
    fun screen() = CatalogScreen(
        id = AppSettingsCatalogs.SCREEN_UPDATES,
        title = "Updates",
        needsNetwork = true,
        layout = CatalogLayout.STRIP,
        // Off the main thread as a whole: the rows read preferences and what the slow kinds last read.
        groups = { context -> withContext(Dispatchers.IO) { page(context).asGroups() } },
        // Live (mytop-project/tracker#748): a kind that finished reading, an update that started or ended, each rebuilds
        // the rows at once.
        live = kotlinx.coroutines.flow.combine(changes, dev.droidtop.pluginhost.PluginJobsCenter.entries()) { _, _ -> },
        // The view on the strip decides what Update all takes (UI review 2026-12-11 item 9); the page opens on All.
        onStripView = { id ->
            if (id != openView) {
                openView = id
                changes.value++
            }
        },
        onLeave = { openView = null },
    )

    private fun settingsRow() = NestedScreenItem(
        id = "updates_settings",
        title = "Update settings",
        inline = settingsScreen(),
    )

    /**
     * Get new games, in every mode (owner, 2026-12-11, "Yes to 1, 2 and 3" to the declutter pick "Get new games row on
     * Updates in every mode"). Gaming opens its page in place by the row's id; anywhere else the row opens the same page
     * over the screen in front ([dev.droidtop.app.LauncherSearchActivity.newGamesIntent]), so it never switches the mode
     * (mytop-project/tracker#639). Under Downloads and Updates' Get games (mytop-project/tracker#749).
     */
    fun getNewGamesRow(): CatalogItem = ActionItem(
        id = GetGamesEntry.UPDATES_ROW_ID,
        title = GetGamesEntry.NEW_GAMES,
        run = { ctx -> ctx.startActivity(dev.droidtop.app.LauncherSearchActivity.newGamesIntent(ctx)) },
    )

    /** The kinds the page's strip names after All, in this order. */
    private const val SELF_UPDATE_ROW_ID = "updates_droidtop"

    internal enum class Kind(val label: String) { DROIDTOP("OniiDroid"), PLUGINS("Plugins"), CORES("Engine cores"), APPS("Apps"), GAMES("Games") }

    /** Where one update stands, the value its row shows: one model for every kind. */
    internal enum class State(val label: String) {
        AVAILABLE("Update"),
        /** Pressed, and its job not started yet (an address is being resolved, a plugin asked for the download). */
        STARTING("Starting"),
        DOWNLOADING("Updating"),
        /** Its job waits: in its pool's queue, held by a download rule, for the network, or to try again. */
        WAITING("Waiting"),
        PAUSED("Paused"),
        /** Its download ended and the install step after it is still running. */
        INSTALLING("Installing"),
        FAILED("Failed · Retry"),
    }

    /**
     * One row's state from its job (mytop-project/tracker#833): [job] is the state of the newest job for the update, null
     * when it has none; [pressed] is whether its press is still running (before the job starts, and through any install
     * step after it). Pure.
     */
    internal fun stateOf(job: JobState?, pressed: Boolean): State = when (job) {
        JobState.RUNNING -> State.DOWNLOADING
        JobState.HELD, JobState.WAITING_FOR_NETWORK, JobState.WAITING_TO_RETRY -> State.WAITING
        JobState.PAUSED -> State.PAUSED
        // A press that is running again after a failure is the new attempt, not the old failure.
        JobState.FAILED -> if (pressed) State.STARTING else State.FAILED
        // Once a job ended well and its press is over, the row is what the last read says: gone, or offered again when
        // the install did not keep the update (its press said why), or a store game the library has not read again yet.
        JobState.DONE -> if (pressed) State.INSTALLING else State.AVAILABLE
        null -> if (pressed) State.STARTING else State.AVAILABLE
    }

    /** The bar a row draws for [state]: the job's own percent while it downloads (indeterminate before it knows), else none. Pure. */
    internal fun progressOf(state: State, percent: Int): Float? = when (state) {
        State.DOWNLOADING -> if (percent in 0..100) percent / 100f else -1f
        State.STARTING, State.INSTALLING -> -1f
        else -> null
    }

    /** A row's one line: the version step, the size, where it comes from. Pure. */
    internal fun line(step: String, sizeBytes: Long?, from: String?): String = listOfNotNull(
        step,
        sizeBytes?.takeIf { it > 0 }?.let(ValueFormat::size),
        from?.trim()?.takeIf { it.isNotEmpty() }?.let { "from $it" },
    ).joinToString(" · ")

    /** The strip's views: All with every update, then each kind that has any, each titled with its count. Pure. */
    internal fun viewTitles(counts: Map<Kind, Int>, withStatus: Set<Kind> = emptySet()): List<Pair<Kind?, String>> =
        listOf<Pair<Kind?, String>>(null to "All · ${counts.values.sum()}") +
            Kind.entries.filter { it != Kind.DROIDTOP }.mapNotNull { kind ->
                val count = counts[kind] ?: 0
                when {
                    count > 0 -> kind to "${kind.label} · $count"
                    kind in withStatus -> kind to kind.label
                    else -> null
                }
            }

    /** The id of [kind]'s view on the strip; All's for null. */
    internal fun viewId(kind: Kind?): String = "updates_view_${kind?.name?.lowercase() ?: "all"}"

    /** The kind whose view has [id], or null for All (and for an id the page did not draw). */
    internal fun kindOfView(id: String?): Kind? = Kind.entries.firstOrNull { viewId(it) == id }

    /**
     * What Update all starts from the view of [kind]: the [installable] updates of that kind, every kind on All. It
     * took every row from every view, so Update all on Games also updated plugins (UI review 2026-12-11 item 9).
     */
    internal fun updateAllTakes(installable: List<Update>, kind: Kind?): List<Update> =
        installable.filter { kind == null || it.kind == kind }

    /** Update all's label in the view of [kind]: it names what it updates when that is one kind. */
    internal fun updateAllLabel(kind: Kind?): String = if (kind == null) "Update all" else "Update all ${kind.label.lowercase()}"

    /**
     * One update. [install] runs it (Update, Retry and Update all) and returns its line; null for a row that opens a page
     * instead (a folder game's source) or explains why it cannot be installed ([own] draws those). [job] finds the
     * update's newest job in the jobs center, given the download jobs by their update tag ([DownloadJobs.updateJobs]).
     * [running] is true while droidtop itself is running it without a press (droidtop's own pass).
     */
    internal class Update(
        val kind: Kind,
        val id: String,
        val title: String,
        val step: String,
        val sizeBytes: Long? = null,
        val from: String? = null,
        val iconFile: String? = null,
        val install: (suspend (Context, (String) -> Unit) -> String)? = null,
        val own: CatalogItem? = null,
        val job: (Map<String, PluginJobsCenter.Entry>) -> PluginJobsCenter.Entry? = { null },
        val running: () -> Boolean = { false },
        val selfUpdateVersion: String? = null,
    )

    /**
     * Where the rows come from. The quick ones (droidtop's own build, the plugins, the library's games) are read each
     * time the rows are; the slow one (the package manager's apps) is read in the background and kept, so the page shows
     * at once and it fills in its own rows when it is ready (mytop-project/tracker#748). Plugins are read the way Settings >
     * Plugins reads them, from the catalogs on file each time: a kept copy missed updates the Plugins list showed
     * (mytop-project/tracker#837). The trusted plugin repositories are the plugins' second source, read the same way from
     * what their last check found ([PluginRepoUpdates.pendingUpdates]).
     */
    private enum class Section(val kind: Kind, val checking: String) {
        APPS(Kind.APPS, "Checking your apps"),
    }

    /** Each slow section's last updates and when they were read. */
    private val kept = ConcurrentHashMap<Section, Pair<Long, List<Update>>>()
    private val reading: MutableSet<Section> = ConcurrentHashMap.newKeySet()
    private val readFailedAt = ConcurrentHashMap<Section, Long>()

    /**
     * Rows whose press is still running, by row id: the one thing a job cannot say, the moments before its job starts
     * and after its download while it installs. Where the update stands is its job's (#833).
     */
    private val pressed: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val changes = MutableStateFlow(0)

    /** Check now's line, drawn in place at the top of the page: its live status while it runs, then what it found (#837). */
    @Volatile private var checkLine: String? = null
    /** The id of the view the strip shows ([viewId]); null before the renderer said, which is All. */
    @Volatile private var openView: String? = null
    @Volatile private var checkRunning = false
    @Volatile private var checkFailed = false
    private val scope = dev.droidtop.runtime.util.AppScopes.io

    /** Reads [section] in the background unless it is being read or was read within [FRESH_MS] ([force] reads it anyway). */
    private fun refresh(context: Context, section: Section, force: Boolean = false) {
        val at = maxOf(kept[section]?.first ?: 0L, readFailedAt[section] ?: 0L)
        if (!force && at != 0L && System.currentTimeMillis() - at < FRESH_MS) return
        if (!reading.add(section)) return
        val app = context.applicationContext
        scope.launch {
            try {
                // Stamped when the read starts: a check that ends while it runs leaves the kept rows older than the
                // check, so the next look reads them again.
                val startedAt = System.currentTimeMillis()
                val found = when (section) {
                    Section.APPS -> apps(app)
                }
                kept[section] = startedAt to found
                readFailedAt.remove(section)
            } catch (e: Exception) {
                readFailedAt[section] = System.currentTimeMillis()
                android.util.Log.w("droidtop.Updates", "reading ${section.name.lowercase()} failed: ${e.message}")
            } finally {
                reading.remove(section)
                changes.value++
                publishCount(app)
            }
        }
    }

    /**
     * [install] for the row [id], marked as pressed while it runs; once it returns its section is read again, so the row
     * goes (or says what is left) at once. What it said is the press's answer line, a failure before any job included.
     */
    private fun pressing(
        id: String,
        section: Section?,
        install: suspend (Context, (String) -> Unit) -> String,
    ): suspend (Context, (String) -> Unit) -> String = { ctx, onStatus ->
        pressed.add(id)
        changes.value++
        try {
            runCatching { install(ctx, onStatus) }.getOrElse { it.message ?: "it failed" }
        } finally {
            pressed.remove(id)
            if (section != null) refresh(ctx, section, force = true) else changes.value++
        }
    }

    /** Every update known now, and the slow sections still being read. */
    private fun collect(context: Context): Pair<List<Update>, List<Section>> {
        val checkedAt = UpdateChecks.lastCheck(context) ?: 0L
        // A section read before the last check ended is read again: the check fetched newer catalogs.
        Section.entries.forEach { section ->
            val attemptedAt = maxOf(kept[section]?.first ?: 0L, readFailedAt[section] ?: 0L)
            refresh(context, section, force = attemptedAt < checkedAt)
        }
        val slow = Section.entries.associateWith { kept[it]?.second }
        val updates = droidtop(context) + plugins(context) + cores(context) + slow[Section.APPS].orEmpty() + games(context)
        return updates to Section.entries.filter { slow[it] == null && (it !in readFailedAt.keys || it in reading) }
    }

    /** Lists the updates and publishes how many there are ([UpdatesWaiting]), for an entry drawn before the page. */
    fun publishCount(context: Context) {
        UpdatesWaiting.publish(collect(context).first.size)
    }

    /** Where [update] stands, from its job and its press. */
    private fun stateOf(update: Update, jobs: Map<String, PluginJobsCenter.Entry>): Pair<State, PluginJobsCenter.Entry?> {
        val job = update.job(jobs)
        return stateOf(job?.state, update.id in pressed || update.running()) to job
    }

    /**
     * One update's row: the one shape for every kind. While its job runs or waits, the row is that job: its percent and
     * bar, or its own reason for waiting; a failed job's line is said beside Retry.
     */
    internal fun rowOf(update: Update, jobs: Map<String, PluginJobsCenter.Entry>): CatalogItem {
        update.own?.let { return it }
        val (state, job) = stateOf(update, jobs)
        val versionLine = line(update.step, update.sizeBytes, update.from)
        val jobLine = job?.takeIf { state != State.AVAILABLE && state != State.STARTING }?.let { PluginJobsScreen.oneLine(it) }
        val subtitle = listOfNotNull(versionLine, jobLine).joinToString(" · ")
        // The compact status while it downloads ("1.2/3.4 GB"), else the state's word (mytop-project/tracker#886).
        val value = if (state == State.DOWNLOADING && job != null) PluginJobsScreen.compactValue(job) ?: state.label else state.label
        val progress = progressOf(state, job?.shownPercent ?: -1)
        // Pressing a row that is already under way would only join its job: it is drawn, not offered.
        return if (state == State.AVAILABLE || state == State.FAILED) {
            AsyncActionItem(
                id = update.id,
                title = update.title,
                subtitle = subtitle,
                value = value,
                iconFile = update.iconFile,
                run = update.install ?: { _, _ -> "" },
            )
        } else {
            ActionItem(id = update.id, title = update.title, subtitle = subtitle, value = value, iconFile = update.iconFile, progress = progress)
        }
    }

    private suspend fun page(context: Context): CatalogPage {
        // Opening the page checks again when the last check is old, so it shows what is out now (mytop-project/tracker#792).
        UpdateChecks.refreshIfStale(context)
        val (updates, unread) = collect(context)
        UpdatesWaiting.publish(updates.size)
        val failure = AppSelfUpdate.lastFailure(context)
        val checked = UpdateChecks.lastCheck(context)
        val lastLine = checked?.let { "Last checked " + ValueFormat.ago(System.currentTimeMillis(), it).replaceFirstChar { c -> c.lowercase() } }
        val jobs = DownloadJobs.updateJobs()
        // What Update all starts: every row that is not already under way, except droidtop's own. Installing droidtop
        // replaces it and ends every other update mid-way, and on the Plugins tab it updated droidtop although no row
        // there named it (mytop-project/tracker#506); droidtop's row keeps its own Update.
        val installable = updates.filter { update ->
            update.install != null && update.kind != Kind.DROIDTOP && stateOf(update, jobs).first.let { it == State.AVAILABLE || it == State.FAILED }
        }
        val openKind = kindOfView(openView)
        val takes = updateAllTakes(installable, openKind)
        val checkingRows = unread.associate { section ->
            section.kind to ActionItem(id = "updates_checking_${section.name.lowercase()}", title = section.checking, progress = -1f)
        }
        val failedReads = readFailedAt.keys.filter { it !in reading }
        val heldBack = heldBackRows(context, updates.map { it.id }.toSet())
        val upToDate = !checkRunning && !checkFailed && checked != null && failure == null && updates.isEmpty() &&
            unread.isEmpty() && readFailedAt.isEmpty() && heldBack.isEmpty()
        val selfUpdate = updates.firstOrNull { it.kind == Kind.DROIDTOP }
        val selfUpdateRow = selfUpdate?.let { rowOf(it, jobs) } ?: droidtopStatusRow(context, failure)
        val checkInProgress = checkRunning
        val displayedCheckLine = checkLine?.let { summary ->
            if (checkInProgress) summary else updatesCheckSummary(summary, displayedVersion = selfUpdate?.selfUpdateVersion)
        }
        val counts = updates.groupingBy { it.kind }.eachCount()
        val withStatus = buildSet {
            addAll(checkingRows.keys)
            failedReads.forEach { add(it.kind) }
            if (heldBack.isNotEmpty()) add(Kind.PLUGINS)
        }
        val views = viewTitles(counts, withStatus).map { (kind, title) ->
            val shown = updates.filter { it.kind != Kind.DROIDTOP && (kind == null || it.kind == kind) }
            CatalogGroup(
                id = viewId(kind),
                title = title,
                items = buildList {
                    if (kind == null) {
                        add(selfUpdateRow)
                        oniiDroidRow(context)?.let(::add)
                        displayedCheckLine?.let { line ->
                            add(
                                if (checkInProgress) {
                                    ActionItem(id = "updates_check_now", title = line, progress = -1f)
                                } else {
                                    TextBlockItem(id = "updates_check_now", text = line)
                                },
                            )
                        }
                    }
                    if (kind == null && upToDate) {
                        add(TextBlockItem(id = "updates_none", text = "Up to date"))
                    }
                    shown.forEach { add(rowOf(it, jobs)) }
                    // What is out but held back, and why (mytop-project/tracker#882): never an update, so not counted and not in
                    // Update all.
                    if (kind == null || kind == Kind.PLUGINS) addAll(heldBack)
                    checkingRows.filterKeys { kind == null || it == kind }.values.forEach(::add)
                    failedReads.filter { kind == null || it.kind == kind }.forEach { section ->
                        add(ActionItem(
                            id = "updates_read_failed_${section.name.lowercase()}",
                            title = "Retry reading app updates",
                            subtitle = "The last refresh failed",
                            run = { ctx -> refresh(ctx, section, force = true) },
                        ))
                    }
                    if (kind == null) add(settingsRow())
                },
            )
        }
        return CatalogPage(
            header = PageHeader(
                title = "Updates",
                byline = listOfNotNull(lastLine ?: "Not checked yet", failure?.let { "Couldn't check: $it" }).joinToString(". "),
            ),
            buttons = listOf(
                // Its progress and its answer are a line at the top of the page, in place: the press was easy to miss when
                // the answer was a flash, and it said nothing at all while the check it joined was stuck (#837).
                PageButton(
                    id = "updates_check",
                    label = "Check now",
                    role = ButtonRole.PRIMARY,
                    enabled = !checkRunning,
                    disabledReason = "Checking",
                ) { ctx ->
                    if (checkRunning) return@PageButton
                    checkRunning = true
                    checkLine = "Checking"
                    changes.value++
                    scope.launch {
                        try {
                            val said = UpdateChecks.checkAll(ctx) { line ->
                                checkLine = line
                                changes.value++
                            }
                            Section.entries.forEach { refresh(ctx, it, force = true) }
                            checkFailed = false
                            checkLine = said.ifBlank { "Checked" }
                        } catch (cancelled: CancellationException) {
                            checkLine = null
                            throw cancelled
                        } catch (error: Exception) {
                            android.util.Log.w("droidtop.Updates", "Update check failed", error)
                            checkFailed = true
                            checkLine = "Could not check for updates. Try again."
                        } finally {
                            checkRunning = false
                            changes.value++
                        }
                    }
                },
                PageButton(
                    id = "updates_all",
                    label = updateAllLabel(openKind),
                    enabled = takes.isNotEmpty(),
                    // Short, or nothing (owner, 2026-11-15, mytop-project/tracker#153): the rows say the rest.
                    disabledReason = if (updates.any { it.install != null && it.kind != Kind.DROIDTOP && (openKind == null || it.kind == openKind) }) "Updating" else null,
                ) { ctx ->
                    // Every update starts at once as its own job; their pools decide the order, and each row shows its
                    // job's place in it (Waiting, then its bar) (#833). Not one after the other from here.
                    // One word at the press (owner, 2026-11-15: "it should be simple, like 'updating all'"); each row shows
                    // its own progress and result.
                    dev.droidtop.library.settings.Notices.flash("Updating all", context = ctx)
                    // An update that failed before any job existed (a store this build cannot update, a refused plugin)
                    // has no row of its own to say so: once the batch is done, its line is flashed (review of #153).
                    scope.launch {
                        val said = takes.map { update -> async { update to update.install!!(ctx) { } } }.awaitAll()
                        val now = DownloadJobs.updateJobs()
                        val failed = said.filter { (update, line) -> line.isNotBlank() && update.job(now) == null && update.id !in pressed }
                            .map { it.second }
                        if (failed.isNotEmpty()) dev.droidtop.library.settings.Notices.flash(failed.joinToString(". "), context = ctx)
                    }
                },
            ),
            groups = views,
        )
    }


    /** droidtop itself, while a check has seen a newer build: Update installs it (Android asks). */
    private fun droidtop(context: Context): List<Update> {
        val newer = AppSelfUpdate.newerSeenVersionName(context) ?: return emptyList()
        val id = SELF_UPDATE_ROW_ID
        return listOf(
            Update(
                kind = Kind.DROIDTOP,
                id = id,
                title = "OniiDroid",
                step = GameUpdates.step(AppSelfUpdate.installedVersionName(context), newer),
                from = "OniiDroid releases",
                install = pressing(id, null) { ctx, onStatus -> UpdateNow.startAndAwait(ctx, onStatus) },
                job = { dev.droidtop.app.update.UpdateDownload.liveJob() },
                // A pass droidtop started itself (an automatic update) is this row's too.
                running = { UpdateNow.pass.value.running },
                selfUpdateVersion = newer,
            ),
        )
    }

    /**
     * droidtop's row while no newer build is known: the installed version, and why the last check failed if it did, with
     * the one action that can change that, checking droidtop's releases again. When the check finds a newer build the
     * page reads again and [droidtop] gives the Update row in its place.
     */
    private fun droidtopStatusRow(context: Context, failure: String?): CatalogItem = AsyncActionItem(
        id = SELF_UPDATE_ROW_ID,
        title = "OniiDroid",
        subtitle = selfUpdateStatusLine(
            AppSelfUpdate.installedVersionName(context), AppSelfUpdate.lastAttempt(context) != null, failure,
        ),
        value = if (failure != null) "Try again" else "Check",
        run = { ctx, onStatus ->
            onStatus("Checking")
            // A network call: never on the main thread.
            val result = withContext(Dispatchers.IO) {
                val summary = AppSelfUpdate.check(ctx)
                val displayedVersion = droidtop(ctx).firstOrNull()?.selfUpdateVersion
                updatesCheckSummary(summary, displayedVersion).orEmpty()
            }
            changes.value++
            result
        },
    )

    /**
     * On the last Droidtop only: the way to OniiDroid (docs/SPEC.md, "Moving to OniiDroid"). Install OniiDroid until it
     * is installed beside Droidtop, then Open OniiDroid, where Import from the other installation brings the data over.
     * OniiDroid itself shows neither.
     */
    private fun oniiDroidRow(context: Context): CatalogItem? {
        if (!AppSelfUpdate.isDroidtop(context)) return null
        if (AppSelfUpdate.oniiDroidInstalled(context)) {
            return ActionItem(
                id = "updates_open_oniidroid",
                title = "Open OniiDroid",
                subtitle = "Then bring your data: Settings > Data > Import from the other installation",
                value = "Open",
                run = { ctx -> dev.droidtop.app.update.OniiDroidHandoff.open(ctx) },
            )
        }
        return AsyncActionItem(
            id = "updates_install_oniidroid",
            title = "Install OniiDroid",
            subtitle = "Droidtop's next version. It installs beside Droidtop, then takes your data",
            value = "Install",
            run = { ctx, onStatus ->
                val line = dev.droidtop.app.update.OniiDroidHandoff.installAndAwait(ctx, onStatus)
                changes.value++
                line
            },
        )
    }

    internal fun updatesCheckSummary(summary: String, displayedVersion: String?): String? {
        if (displayedVersion == null) return summary
        val duplicate = AppSelfUpdate.checkOutcome(availableVersion = displayedVersion)
        return summary.lineSequence().filterNot { it == duplicate }.joinToString("\n").ifBlank { null }
    }

    internal fun selfUpdateStatusLine(version: String, attempted: Boolean, failure: String?): String =
        "v$version · " + when {
            failure != null -> "The last check failed: $failure"
            !attempted -> "Not checked yet"
            else -> "No newer version found"
        }

    /**
     * Installed plugins with a newer version, from both of their sources as last read: a catalog (what Settings > Plugins
     * reads) and a trusted plugin repository (what its screen under Plugin repositories reads), mytop-project/tracker#837. A
     * plugin both offer is one row, the higher version's, the catalog's on a tie ([PluginRepoUpdates.pendingUpdates]).
     */
    private fun plugins(context: Context): List<Update> {
        val installed = PluginStore.installed(context)
        val userKeys = UserOriginKeys.load(UserOriginKeys.storeFile(context))
        val offers = PluginCatalog.offersFor(installed, PluginCatalog.listings(context), userKeys)
        val fromRepos = PluginRepoUpdates.pendingUpdates(
            context,
            installed,
            userKeys,
            catalogVersions = offers.associate { (record, offer) -> record.manifest.id to offer.release.version },
        ).associateBy { it.installed.manifest.id }
        val fromCatalogs = offers.filter { (record, _) -> record.manifest.id !in fromRepos }.associateBy { (record, _) -> record.manifest.id }
        return installed.mapNotNull { record ->
            val id = "updates_plugin_${record.manifest.id}"
            val label = record.manifest.label
            fromCatalogs[record.manifest.id]?.let { (_, offer) ->
                Update(
                    kind = Kind.PLUGINS,
                    id = id,
                    title = label,
                    step = GameUpdates.step(record.manifest.version, offer.release.version),
                    sizeBytes = offer.release.bundle.size,
                    from = if (offer.source.official) "OniiDroid catalog" else "${offer.source.name}, unofficial",
                    iconFile = PluginStore.iconFile(context, record),
                    install = pressing(id, null) { ctx, onStatus ->
                        val outcome = PluginCatalog.installOutcome(ctx, offer.plugin, offer.release) { status -> onStatus("$label: $status") }
                        "$label: ${outcome.line}"
                    },
                    job = { jobs -> jobs[UpdateTags.plugin(record.manifest.id, offer.release.version)] },
                )
            } ?: fromRepos[record.manifest.id]?.let { update ->
                Update(
                    kind = Kind.PLUGINS,
                    id = id,
                    title = label,
                    step = GameUpdates.step(record.manifest.version, update.version),
                    sizeBytes = update.bundle.sizeBytes,
                    from = "${update.repo.repo} on GitHub",
                    iconFile = PluginStore.iconFile(context, record),
                    // The repository's own install, the one its screen's rows run: the latest release's bundle, verified again.
                    install = pressing(id, null) { ctx, onStatus ->
                        onStatus("$label: downloading...")
                        val tag = UpdateTags.plugin(record.manifest.id, update.version)
                        val outcome = withContext(Dispatchers.IO) { PluginRepoUpdates.installFromRepo(ctx, update.repo, update.bundle.assetName, updateFor = tag) }
                        if (outcome.installed) outcome.line else "$label: ${outcome.line}"
                    },
                    job = { jobs -> jobs[UpdateTags.plugin(record.manifest.id, update.version)] },
                )
            }
        }
    }

    /**
     * Plugin updates droidtop knows are out and will not take, each with why and where to look (mytop-project/tracker#882):
     * F95zone sat at 0.4.0-22 with 0.7.3-54 out, and Updates showed no row and no reason. A newer bundle a trusted
     * repository carries under another key than the one trusted for its origin, and a catalog whose refresh is refused
     * (its master key changed since it was accepted, say), so that its plugins are offered from an older copy. Neither
     * is updated here: that would skip the person's own trust decision. [shown] are the update rows already on the page.
     */
    private fun heldBackRows(context: Context, shown: Set<String>): List<CatalogItem> {
        val installed = PluginStore.installed(context)
        val held = PluginRepoUpdates.heldUpdates(context, installed).filter { "updates_plugin_${it.installed.manifest.id}" !in shown }.map { held ->
            NestedScreenItem(
                id = "updates_plugin_held_${held.installed.manifest.id}",
                title = held.installed.manifest.label,
                subtitle = "${held.installed.manifest.version} → ${held.version} · Held back: ${held.reason}",
                iconFile = PluginStore.iconFile(context, held.installed),
                registryId = AppSettingsCatalogs.SCREEN_PLUGIN_KEYS,
                valueLabel = { "Review keys" },
            )
        }
        val listings = PluginCatalog.listings(context)
        val userKeys = dev.droidtop.pluginhost.UserOriginKeys.load(dev.droidtop.pluginhost.UserOriginKeys.storeFile(context))
        val newKey = installed.mapNotNull { record ->
            if ("updates_plugin_${record.manifest.id}" in shown) return@mapNotNull null
            val held = PluginCatalog.heldOfferFor(listings, record, userKeys) ?: return@mapNotNull null
            NestedScreenItem(
                id = "updates_plugin_newkey_${record.manifest.id}",
                title = record.manifest.label,
                subtitle = "${record.manifest.version} → ${held.release.version} · ${held.source.name} uses a new key for \"${held.origin}\" " +
                    "(${held.namedFingerprint}; you trust ${held.trustedFingerprint})",
                iconFile = PluginStore.iconFile(context, record),
                inline = PluginCatalogScreen.catalogScreen(held.source.id, held.source.name),
                valueLabel = { "Review catalog" },
            )
        }
        val catalogs = PluginCatalog.refreshProblems(context).map { (source, problem) ->
            NestedScreenItem(
                id = "updates_catalog_refused_${source.id.hashCode().toUInt()}",
                title = "Couldn't check ${source.name}",
                subtitle = "$problem. Its plugins' newest versions may be missing here until it can be read again",
                inline = PluginCatalogScreen.catalogScreen(source.id, source.name),
            )
        }
        return held + newKey + catalogs
    }

    /**
     * Engine cores with a newer version, as each app (Enginehost) last listed them ([EngineCoreList], docs/plugin-api.md 3
     * A7b; mytop-project/tracker#792 names "Enginehost and its cores"). `engines.cores@1` has no install operation, so a
     * core's row opens its app, which installs it; it is not part of Update all.
     */
    private fun cores(context: Context): List<Update> {
        val installed = PluginStore.installed(context).associateBy { it.manifest.id }
        return EngineCoreList.answers(context).flatMap { (pluginId, answer) ->
            val record = installed[pluginId] ?: return@flatMap emptyList()
            answer.cores.filter { it.installed && it.updateAvailable }.map { core ->
                val id = "updates_core_${pluginId}_${core.id}"
                val step = GameUpdates.step(core.installedVersion, core.availableVersion ?: GameUpdates.NEWER_BUILD)
                Update(
                    kind = Kind.CORES,
                    id = id,
                    title = core.label,
                    step = step,
                    own = coreRow(id, core.label, step, record.manifest.label, record.manifest.app?.packageName, PluginStore.iconFile(context, record)),
                )
            }
        }.sortedBy { it.title.lowercase() }
    }

    /** An engine core's row ([cores]): the one row line, and A opens [appLabel], where the core is updated. */
    internal fun coreRow(id: String, title: String, step: String, appLabel: String, packageName: String?, iconFile: String?): CatalogItem =
        AsyncActionItem(
            id = id,
            title = title,
            subtitle = line(step, null, appLabel),
            value = "Open $appLabel",
            iconFile = iconFile,
            run = { ctx, _ ->
                val launch = packageName?.let { ctx.packageManager.getLaunchIntentForPackage(it) }
                if (launch == null) {
                    "Couldn't open $appLabel"
                } else {
                    withContext(Dispatchers.Main) { ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    "Update $title in $appLabel"
                }
            },
        )

    /** Android apps (emulators among them) with a newer version in an app catalog, as last fetched. */
    private fun apps(context: Context): List<Update> {
        val cached = AppCatalogs.cachedOffers(context)
        if (cached.isEmpty()) return emptyList()
        val states = AppCatalogs.updates(cached, dev.droidtop.library.integrations.AppPackages.allInstalledFacts(context), context.packageName)
        return states.take(MAX_APP_ROWS).map { state ->
            when (state) {
                is AppCatalogs.UpdateState.Available -> {
                    val id = "updates_app_${state.offer.id}"
                    Update(
                        kind = Kind.APPS,
                        id = id,
                        title = state.offer.name,
                        step = GameUpdates.step(state.installed.versionName ?: state.installed.versionCode.toString(), state.offer.version),
                        from = state.offer.source ?: state.pluginLabel,
                        install = pressing(id, Section.APPS) { ctx, onStatus -> updateApp(ctx, state, onStatus) },
                        job = { jobs -> jobs[UpdateTags.app(state.offer.id, state.offer.versionCode)] },
                    )
                }
                // Android would refuse it, so it is said, not offered: Update explains instead of failing at install.
                is AppCatalogs.UpdateState.KeyDiffers -> Update(
                    kind = Kind.APPS,
                    id = "updates_app_${state.offer.id}",
                    title = state.offer.name,
                    step = state.offer.version,
                    own = AsyncActionItem(
                        id = "updates_app_${state.offer.id}",
                        title = state.offer.name,
                        subtitle = "${state.offer.version} from ${state.offer.source ?: state.pluginLabel} is signed by a different key than the installed app",
                        value = "Different key",
                        run = { _, _ -> "Signed with a different key. Uninstall it first" },
                    ),
                )
            }
        }
    }

    /** The one app update start, shared with an app's page ([AppCatalogs.update]): its line for the row. */
    private suspend fun updateApp(context: Context, state: AppCatalogs.UpdateState.Available, onStatus: (String) -> Unit): String {
        return AppCatalogs.update(context, state, onStatus).first
    }

    /**
     * Games with a newer version: a store game its store named one for (Update starts the store's download in place, as
     * the automatic updates do), and a folder game whose linked source names one (its row opens the source's own
     * screen, with its downloads and changelog; droidtop does not replace a folder's files by itself).
     */
    private fun games(context: Context): List<Update> {
        val published = LibraryCore.library(context).backgroundScanState(LibraryKinds.GAMES).value ?: return emptyList()
        return LibraryGrouping.group(published)
            .mapNotNull { group -> group.displayEntry.let { entry -> entry.availableUpdate?.let { Triple(entry, it, group) } } }
            // One row per game: a game with a linked copy is one group, but its entry can appear in two (#745, #837).
            .distinctBy { it.first.id }
            .sortedBy { it.first.title.lowercase() }
            .take(MAX_GAME_ROWS)
            .map { (entry, version, group) ->
                val pc = entry.pcInfo
                // What is here: the store's installed build, else the newest version folder of the game.
                val installedVersion = pc?.installedVersion ?: group.game.defaultVersion?.version
                val id = "updates_game_${entry.id}"
                val path = pc?.installPath
                if (pc != null && pc.installed && path != null && GameUpdates.forStore(pc) != null) {
                    val key = pc.storeId ?: entry.id
                    Update(
                        kind = Kind.GAMES,
                        id = id,
                        title = entry.title,
                        step = GameUpdates.step(installedVersion, version),
                        sizeBytes = pc.sizeBytes,
                        from = "its store",
                        iconFile = entry.artworkUri?.toString(),
                        install = pressing(id, null) { ctx, _ ->
                            if (StoreAutoUpdates.startUpdate(ctx, key, entry.title, path, pc.sizeBytes)) {
                                "${entry.title}: updating. It is listed under Downloads"
                            } else {
                                "${entry.title}: no store in this build updates it"
                            }
                        },
                        // The store's own job is the update: the row follows it to its end, its automatic ones included.
                        job = { StoreInstallJob.lastFor(key) },
                    )
                } else {
                    Update(
                        kind = Kind.GAMES,
                        id = id,
                        title = entry.title,
                        step = GameUpdates.step(installedVersion, version),
                        own = sourceUpdateRow(
                            { ctx -> LibraryCore.library(ctx) },
                            entry.id,
                            entry.title,
                            GameUpdates.step(installedVersion, version),
                        ),
                    )
                }
            }
    }

    /**
     * A folder game whose linked source names a newer version: the update's own screen, pushed in place by whatever
     * draws Updates (owner, 2026-10-24, mytop-project/tracker#639: "Clicking the update should present the facet containing
     * the downloads"; "Facets go where they fit. No clunky redirects"). It is a nested screen, so A has nothing to run:
     * no activity starts and no game page opens from this row, in any mode.
     */
    internal fun sourceUpdateRow(
        library: (Context) -> dev.droidtop.library.Library,
        entryId: String,
        title: String,
        step: String,
    ): CatalogItem =
        NestedScreenItem(
            id = "updates_game_$entryId",
            title = title,
            // The one row line ("installed → available · from where"), and the state a row that opens a page has.
            subtitle = line(step, null, "its source: its downloads and changelog"),
            valueLabel = { "Open" },
            inline = dev.droidtop.shell.gamepad.pc.SourceRecordScreen.forUpdate(library, entryId, title),
        )

    /** droidtop's own update settings and the apps' install-without-asking, one screen under the list. */
    private fun settingsScreen() = CatalogScreen(
        id = "updates_settings",
        title = "Update settings",
        groups = { context ->
            withContext(Dispatchers.IO) {
                val update = AppSelfUpdate
                listOf(
                    // What each kind does once a check finds an update (mytop-project/tracker#570).
                    CatalogGroup(
                        id = "updates_settings_kinds",
                        title = null,
                        items = UpdateKinds.Kind.entries.map { kind ->
                            ChoiceItem(
                                id = "updates_policy_${kind.name.lowercase()}",
                                title = kind.label,
                                subtitle = when (kind) {
                                    UpdateKinds.Kind.DROIDTOP -> "Android asks to confirm"
                                    UpdateKinds.Kind.PLUGINS -> "New access waits for you"
                                    UpdateKinds.Kind.APPS -> "Android may ask"
                                    UpdateKinds.Kind.GAMES -> "Follows Download rules"
                                },
                                options = UpdateKinds.Policy.entries.map { ChoiceOption(it.name, it.label) },
                                current = UpdateKinds.policy(context, kind).name,
                                onSelect = { ctx, value -> UpdateKinds.setPolicy(ctx, kind, UpdateKinds.Policy.valueOf(value)) },
                            )
                        },
                    ),
                    // When automatic updates run (Download rules kept these until mytop-project/tracker#964 step 6). Stored in
                    // DownloadPolicy, as before, so nothing changes for anyone who set them.
                    whenGroup(dev.droidtop.net.DownloadPolicy.also { it.load(context) }.settings.value),
                    CatalogGroup(
                        id = "updates_settings_main",
                        title = null,
                        items = listOf(
                            ChoiceItem(
                                id = "updates_frequency",
                                title = "Check for updates",
                                subtitle = "Nothing about you is sent",
                                options = AppSelfUpdate.Frequency.entries.map { ChoiceOption(it.name, it.label) },
                                current = update.frequency(context).name,
                                onSelect = { ctx, value ->
                                    update.setFrequency(ctx, AppSelfUpdate.Frequency.valueOf(value))
                                    UpdateChecks.schedule(ctx)
                                },
                            ),
                            ChoiceItem(
                                id = "updates_channel",
                                title = "Build channel",
                                subtitle = "Unstable gets every build first",
                                options = AppSelfUpdate.Channel.entries.map { ChoiceOption(it.name, it.label) },
                                current = update.channel(context).name,
                                onSelect = { ctx, value -> update.setChannel(ctx, AppSelfUpdate.Channel.valueOf(value)) },
                            ),
                            ToggleItem(
                                id = "updates_apps_silent",
                                title = "Update apps without asking",
                                subtitle = "Android 12 and later",
                                current = dev.droidtop.app.apps.ApkInstaller.silentUpdates(context),
                                onToggle = { ctx, value -> dev.droidtop.app.apps.ApkInstaller.setSilentUpdates(ctx, value) },
                            ),
                        ),
                    ),
                )
            }
        },
    )

    /** The hours a window may start and end on. */
    private val HOURS = (0..23).map { ChoiceOption(it.toString(), dev.droidtop.net.DownloadPolicy.clock(it * 60)) }

    /** When automatic updates may run: a time window, and whether while a game is running. Ids kept from Download rules. */
    private fun whenGroup(s: dev.droidtop.net.DownloadSettings): CatalogGroup = CatalogGroup(
        id = "updates_settings_when",
        title = "When",
        items = buildList {
            add(
                ToggleItem(
                    id = "download_rules_window_on",
                    title = "Update only during a set time",
                    current = s.windowEnabled,
                    onToggle = { ctx, value -> dev.droidtop.net.DownloadPolicy.update(ctx) { it.copy(windowEnabled = value) } },
                ),
            )
            if (s.windowEnabled) {
                add(
                    ChoiceItem(
                        id = "download_rules_window_start",
                        title = "From",
                        options = HOURS,
                        current = (s.windowStartMinute / 60).toString(),
                        onSelect = { ctx, value -> dev.droidtop.net.DownloadPolicy.update(ctx) { it.copy(windowStartMinute = value.toInt() * 60) } },
                    ),
                )
                add(
                    ChoiceItem(
                        id = "download_rules_window_end",
                        title = "Until",
                        options = HOURS,
                        current = (s.windowEndMinute / 60).toString(),
                        onSelect = { ctx, value -> dev.droidtop.net.DownloadPolicy.update(ctx) { it.copy(windowEndMinute = value.toInt() * 60) } },
                    ),
                )
            }
            add(
                ToggleItem(
                    id = "download_rules_while_playing",
                    title = "Update while a game is running",
                    subtitle = "Off: updates wait until you stop",
                    current = s.whilePlaying,
                    onToggle = { ctx, value -> dev.droidtop.net.DownloadPolicy.update(ctx) { it.copy(whilePlaying = value) } },
                ),
            )
        },
    )

    /** How long a slow section's rows stand before opening the page reads them again. */
    private const val FRESH_MS = 30_000L

    private const val MAX_APP_ROWS = 50
    private const val MAX_GAME_ROWS = 30
}
