package dev.droidtop.app.settings

import android.content.Context
import android.content.Intent
import dev.droidtop.app.LibraryCore
import dev.droidtop.app.R
import dev.droidtop.app.update.AppSelfUpdate
import dev.droidtop.app.update.UpdateChecks
import dev.droidtop.app.update.UpdateKinds
import dev.droidtop.app.update.UpdateNow
import dev.droidtop.library.GameUpdates
import dev.droidtop.library.linkedSourceUpdates
import dev.droidtop.library.storeUpdateEntry
import dev.droidtop.library.SourceKey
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
import dev.droidtop.library.settings.UpdateDashboard
import dev.droidtop.library.settings.UpdateDashboardEntry
import dev.droidtop.library.settings.UpdatePhase
import dev.droidtop.library.settings.groups
import dev.droidtop.library.settings.Notice
import dev.droidtop.library.settings.NoticeItem
import dev.droidtop.library.settings.NoticeTone
import dev.droidtop.library.settings.StatusMark
import dev.droidtop.library.settings.words
import dev.droidtop.library.settings.AsyncActionItem
import dev.droidtop.library.settings.CatalogGroup
import dev.droidtop.library.settings.CatalogItem
import dev.droidtop.library.settings.CatalogScreen
import dev.droidtop.library.settings.ChoiceItem
import dev.droidtop.library.settings.ChoiceOption
import dev.droidtop.library.settings.NestedScreenItem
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One status-grouped Updates page for every shell. The platform supplies offers, job
 * state, and the existing install/review actions; the shared dashboard renders each
 * offer once. Checking is not installation and no row invents progress or success.
 */
object UpdatesPage {
    /** Install debug builds: for finding faults in droidtop itself, so it is in the Developer menu (docs/SPEC.md 7, "Developer menu"). */
    fun debugBuildsItem(context: android.content.Context): CatalogItem {
        val update = AppSelfUpdate
        return ToggleItem(
            id = "updates_debug_builds",
            title = "Include debug builds in updates",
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
            PluginJobsScreen.quickGroups(PluginJobsScreen.reviewedGames(context))
        },
        live = kotlinx.coroutines.flow.combine(UpdatesWaiting.count, dev.droidtop.pluginhost.PluginJobsCenter.entries(), dev.droidtop.pluginhost.JobHistory.count) { _, _, _ -> },
    )

    /** The page, wherever it is opened: the left menu's Updates, a notification, Settings, the Quick Menu's row. */
    fun screen() = CatalogScreen(
        id = AppSettingsCatalogs.SCREEN_UPDATES,
        title = words(R.string.updates_page_title),
        needsNetwork = true,
        layout = CatalogLayout.LIST,
        showRowSummaries = true,
        // Off the main thread as a whole: the rows read preferences and what the slow kinds last read.
        groups = { context -> withContext(Dispatchers.IO) { page(context).asGroups() } },
        // Live (mytop-project/tracker#748): a kind that finished reading, an update that started or ended, each rebuilds
        // the rows at once.
        live = kotlinx.coroutines.flow.combine(changes, PluginJobsCenter.entries(), UpdateNow.pass) { _, _, _ -> },

    )

    private fun settingsRow() = NestedScreenItem(
        id = "updates_settings",
        title = words(R.string.updates_settings_label),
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

    private const val SELF_UPDATE_ROW_ID = "updates_droidtop"

    internal enum class Kind(val labelRes: Int) {
        DROIDTOP(R.string.updates_kind_oniidroid), PLUGINS(R.string.updates_kind_plugins),
        CORES(R.string.updates_kind_cores), APPS(R.string.updates_kind_apps), GAMES(R.string.updates_kind_games);
        val label: String get() = words(labelRes)
    }

    /** The real state of an update, from the newest matching job or its active request. */
    internal enum class State(val labelRes: Int) {
        AVAILABLE(R.string.updates_action_update),
        STARTING(R.string.updates_state_starting),
        DOWNLOADING(R.string.updates_state_downloading),
        WAITING(R.string.updates_state_waiting),
        PAUSED(R.string.updates_state_paused),
        INSTALLING(R.string.updates_state_installing),
        FAILED(R.string.updates_action_retry);
        val label: String get() = words(labelRes)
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
        // A running job can report 100 after transfer while still verifying/installing. It is not done.
        State.DOWNLOADING -> if (percent in 0 until 100) percent / 100f else -1f
        State.STARTING, State.INSTALLING -> -1f
        else -> null
    }

    /** Versions are always labelled; source and size follow, without repeating transfer figures. */
    internal fun line(step: String, sizeBytes: Long?, from: String?): String {
        val versions = step.split(" → ", limit = 2)
        val versionLine = if (versions.size == 2) words(
            R.string.updates_versions, versions[0], versions[1],
        ) else step
        return listOfNotNull(
            versionLine,
            sizeBytes?.takeIf { it > 0 }?.let(ValueFormat::size),
            from?.trim()?.takeIf { it.isNotEmpty() }?.let { words(R.string.updates_from, it) },
        ).joinToString(" · ")
    }

    internal fun phaseOf(update: Update, state: State): UpdatePhase = when {
        state == State.STARTING || state == State.DOWNLOADING || state == State.WAITING ||
            state == State.PAUSED || state == State.INSTALLING -> UpdatePhase.IN_PROGRESS
        state == State.FAILED || update.install == null -> UpdatePhase.NEEDS_ATTENTION
        else -> UpdatePhase.AVAILABLE
    }

    internal fun batchReady(update: Update, state: State): Boolean =
        state == State.AVAILABLE && update.kind != Kind.DROIDTOP && update.install != null && update.own == null

    /** Recheck the exact visible offers before starting a batch. New or changed offers require another press. */
    internal fun stillOffered(requested: List<Update>, fresh: List<Update>): List<Update> {
        val wanted = requested.associateBy { it.id }
        return fresh.filter { current ->
            wanted[current.id]?.let { it.kind == current.kind && it.offerKey == current.offerKey && it.step == current.step && it.from == current.from } == true
        }.distinctBy { it.id }
    }

    internal fun phaseTitle(phase: UpdatePhase, count: Int): String = when (phase) {
        UpdatePhase.AVAILABLE -> words(R.string.updates_section_available, count)
        UpdatePhase.IN_PROGRESS -> words(R.string.updates_section_progress, count)
        UpdatePhase.NEEDS_ATTENTION -> words(R.string.updates_section_attention, count)
        UpdatePhase.CURRENT -> words(R.string.updates_section_current)
    }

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
        val offerKey: String = step,
    )

    /**
     * Where the rows come from. The quick ones (droidtop's own build, the plugins, the library's games) are read each
     * time the rows are; the slow one (the package manager's apps) is read in the background and kept, so the page shows
     * at once and it fills in its own rows when it is ready (mytop-project/tracker#748). Plugins are read the way Settings >
     * Plugins reads them, from the catalogs on file each time: a kept copy missed updates the Plugins list showed
     * (mytop-project/tracker#837). The trusted plugin repositories are the plugins' second source, read the same way from
     * what their last check found ([PluginRepoUpdates.pendingUpdates]).
     */
    private enum class Section(val kind: Kind) { APPS(Kind.APPS) }

    /** Each slow section's last updates and when they were read. */
    private val kept = ConcurrentHashMap<Section, Pair<Long, List<Update>>>()
    private val reading: MutableSet<Section> = ConcurrentHashMap.newKeySet()
    private val readFailedAt = ConcurrentHashMap<Section, Long>()

    /**
     * Rows whose press is still running, by row id: the one thing a job cannot say, the moments before its job starts
     * and after its download while it installs. Where the update stands is its job's (#833).
     */
    private val pressed = ConcurrentHashMap<String, Long>()
    // The job is authoritative once it exists. A refusal/exception before a job must still be
    // reviewable and retryable; key it to the version requested, not every later offer for the app.
    private data class Attempt(val line: String, val startedOrInstalled: Boolean? = null)
    private data class AttemptIssue(val offerKey: String, val detail: String)
    private val attemptIssues = ConcurrentHashMap<String, AttemptIssue>()
    private val changes = MutableStateFlow(0)

    /** Check now's line, drawn in place at the top of the page: its live status while it runs, then what it found (#837). */
    @Volatile private var checkLine: String? = null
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
                changes.update { it + 1 }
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
        offerKey: String,
        install: suspend (Context, (String) -> Unit) -> Attempt,
    ): suspend (Context, (String) -> Unit) -> String = { ctx, onStatus ->
        if (pressed.putIfAbsent(id, System.currentTimeMillis()) != null) {
            words(R.string.updates_already_running)
        } else try {
            attemptIssues.remove(id)
            changes.update { it + 1 }
            val outcome = install(ctx, onStatus)
            if (outcome.startedOrInstalled == false) attemptIssues[id] = AttemptIssue(offerKey, outcome.line)
            outcome.line
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val detail = error.message ?: words(R.string.updates_action_failed)
            attemptIssues[id] = AttemptIssue(offerKey, detail)
            detail
        } finally {
            pressed.remove(id)
            if (section != null) refresh(ctx, section, force = true)
            changes.update { it + 1 }
        }
    }

    /** Every update known now, and the slow sections still being read. */
    private suspend fun collect(context: Context): Pair<List<Update>, List<Section>> {
        val checkedAt = UpdateChecks.lastCheck(context) ?: 0L
        // A section read before the last check ended is read again: the check fetched newer catalogs.
        Section.entries.forEach { section ->
            val attemptedAt = maxOf(kept[section]?.first ?: 0L, readFailedAt[section] ?: 0L)
            refresh(context, section, force = attemptedAt < checkedAt)
        }
        val slow = Section.entries.associateWith { kept[it]?.second }
        val updates = (droidtop(context) + plugins(context) + cores(context) + slow[Section.APPS].orEmpty() + games(context))
            .distinctBy { it.id }
        val currentKeys = updates.associate { it.id to it.offerKey }
        attemptIssues.entries.removeIf { currentKeys[it.key] != it.value.offerKey }
        return updates to Section.entries.filter { it in reading || (slow[it] == null && it !in readFailedAt.keys) }
    }

    /** Lists the updates and publishes how many there are ([UpdatesWaiting]), for an entry drawn before the page. */
    suspend fun publishCount(context: Context) {
        val jobs = DownloadJobs.updateJobs()
        UpdatesWaiting.publish(pendingCount(collect(context).first, jobs))
    }

    private fun pendingCount(updates: List<Update>, jobs: Map<String, PluginJobsCenter.Entry>): Int =
        updates.count { phaseOf(it, stateOf(it, jobs).first) != UpdatePhase.IN_PROGRESS }

    /** Where [update] stands, from its job and its press. */
    private fun stateOf(update: Update, jobs: Map<String, PluginJobsCenter.Entry>): Pair<State, PluginJobsCenter.Entry?> {
        val start = pressed[update.id]
        val job = update.job(jobs)?.takeUnless { entry ->
            start != null && entry.done && (entry.finishedAtMs ?: entry.startedAtMs) < start
        }
        val pending = start != null || update.running()
        val state = stateOf(job?.state, pending)
        val issue = attemptIssues[update.id]?.takeIf { it.offerKey == update.offerKey }
        return (if (state == State.AVAILABLE && issue != null) State.FAILED else state) to job
    }

    /**
     * One update's row: the one shape for every kind. While its job runs or waits, the row is that job: its percent and
     * bar, or its own reason for waiting; a failed job's line is said beside Retry.
     */
    internal fun rowOf(update: Update, jobs: Map<String, PluginJobsCenter.Entry>): CatalogItem {
        update.own?.let { return it }
        val (state, job) = stateOf(update, jobs)
        return rowOf(update, state, job)
    }

    /**
     * One offer's dashboard entry from a single read of its state and job: the phase, the row and whether it can join a
     * batch all come from the same snapshot, so a press or run that changes meanwhile cannot split them.
     */
    internal fun dashboardEntry(update: Update, jobs: Map<String, PluginJobsCenter.Entry>): UpdateDashboardEntry<CatalogItem> {
        val (state, job) = stateOf(update, jobs)
        return UpdateDashboardEntry(
            id = update.id, phase = phaseOf(update, state), value = rowOf(update, state, job),
            batchReady = batchReady(update, state),
        )
    }

    private fun rowOf(update: Update, state: State, job: PluginJobsCenter.Entry?): CatalogItem {
        update.own?.let { return it }
        val versionLine = line(update.step, update.sizeBytes.takeUnless { state == State.DOWNLOADING }, update.from)
        // Droidtop's own pass only describes a state that is already real work, never an offered or failed snapshot.
        val selfPass = UpdateNow.pass.value.takeIf {
            update.kind == Kind.DROIDTOP && it.running && state != State.AVAILABLE && state != State.FAILED
        }
        val jobLine = when {
            state == State.FAILED -> attemptIssues[update.id]?.takeIf { it.offerKey == update.offerKey }?.detail
                ?: job?.let { PluginJobsScreen.oneLine(it) }
            job == null -> selfPass?.line?.takeIf { it.isNotBlank() }
            state == State.DOWNLOADING -> job.statusLine.takeIf { it.isNotBlank() } ?: words(R.string.updates_state_working)
            state in listOf(State.AVAILABLE, State.STARTING) -> null
            else -> PluginJobsScreen.oneLine(job)
        }
        // Keep the essential version and status in view even with Info text disabled.
        val subtitle = listOfNotNull(versionLine, jobLine).joinToString("\n")
        val value = when {
            state == State.DOWNLOADING && job != null && job.shownPercent != 100 ->
                PluginJobsScreen.compactValue(job) ?: words(R.string.updates_state_working)
            state == State.DOWNLOADING || selfPass != null -> words(R.string.updates_state_working)
            else -> state.label
        }
        val progress = progressOf(state, job?.shownPercent ?: -1)
        val install = update.install
        return when {
            install != null && (state == State.AVAILABLE || state == State.FAILED) -> AsyncActionItem(
                id = update.id, title = update.title, subtitle = subtitle, value = value, iconFile = update.iconFile,
                statusMark = if (state == State.FAILED) StatusMark.ERROR else null,
                run = install,
            )
            job != null && !job.done -> NestedScreenItem(
                id = update.id, title = update.title, subtitle = subtitle, valueLabel = { value },
                iconFile = update.iconFile, inline = PluginJobsScreen.pageOf(job.jobId, update.title),
                progress = progress, summaryShown = true,
            )
            else -> ActionItem(
                id = update.id, title = update.title, subtitle = subtitle, value = value,
                iconFile = update.iconFile, progress = progress,
                statusMark = if (state == State.FAILED) StatusMark.ERROR else null,
            )
        }
    }

    private suspend fun page(context: Context): CatalogPage {
        UpdateChecks.refreshIfStale(context)
        val (updates, unread) = collect(context)
        val entries = PluginJobsCenter.entries().value
        val jobs = DownloadJobs.updateJobs(entries)
        val updateEntries = updates.map { dashboardEntry(it, jobs) }
        UpdatesWaiting.publish(updateEntries.count { it.phase != UpdatePhase.IN_PROGRESS })
        val failure = AppSelfUpdate.lastFailure(context)
        val checked = UpdateChecks.lastCheck(context)
        val lastLine = checked?.let { words(R.string.updates_last_checked, ValueFormat.ago(System.currentTimeMillis(), it)) }
            ?: words(R.string.updates_not_checked)
        val activeCheck = entries.firstOrNull { it.nativeKind == UpdateChecks.JOB_KIND && !it.done && !it.paused }
        val checking = checkRunning || activeCheck != null
        val lastJob = entries.filter { it.nativeKind == UpdateChecks.JOB_KIND && it.done }.maxByOrNull { it.startedAtMs }
        val selfUpdate = updates.firstOrNull { it.kind == Kind.DROIDTOP }
        val failedReads = readFailedAt.keys.filter { it !in reading }
        val heldBack = heldBackRows(context, updates.map { it.id }.toSet())

        fun itemEntry(item: CatalogItem, phase: UpdatePhase) = UpdateDashboardEntry(item.id, phase, item)
        val otherEntries = buildList {
            // The installer's own row is never repeated in the check summary.
            if (selfUpdate == null) {
                val selfPhase = when {
                    checking -> UpdatePhase.IN_PROGRESS
                    failure != null || AppSelfUpdate.lastAttempt(context) == null -> UpdatePhase.NEEDS_ATTENTION
                    else -> UpdatePhase.CURRENT
                }
                add(itemEntry(droidtopStatusRow(context, failure, checking), selfPhase))
            }
            oniiDroidRow(context)?.let { add(itemEntry(it, UpdatePhase.NEEDS_ATTENTION)) }
            heldBack.forEach { add(itemEntry(it, UpdatePhase.NEEDS_ATTENTION)) }
            unread.forEach { section ->
                add(itemEntry(ActionItem(
                    id = "updates_checking_${section.name.lowercase()}", title = words(R.string.updates_checking_apps),
                    progress = -1f,
                ), UpdatePhase.IN_PROGRESS))
            }
            failedReads.forEach { section ->
                add(itemEntry(ActionItem(
                    id = "updates_read_failed_${section.name.lowercase()}",
                    title = words(R.string.updates_read_failed),
                    subtitle = words(R.string.updates_read_failed_detail),
                    run = { ctx -> refresh(ctx, section, force = true) },
                    value = words(R.string.updates_action_retry),
                    statusMark = StatusMark.ERROR,
                ), UpdatePhase.NEEDS_ATTENTION))
            }
            // A known update job may outlive the offer (e.g. a catalog changed during its download).
            // Never hide that job or show it twice. Its existing detail screen owns Pause/Resume/Cancel.
            val seenJobs = updates.mapNotNull { it.job(jobs)?.jobId }.toSet()
            jobs.values.filter { !it.done && it.jobId !in seenJobs }.distinctBy { it.jobId }.forEach {
                add(itemEntry(PluginJobsScreen.jobRow(it), UpdatePhase.IN_PROGRESS))
            }
            if (!checking) {
                val summary = lastJob?.result?.values?.get("summary") ?: checkLine
                val remaining = summary?.let(::updatesCheckSummary)
                val failed = lastJob?.result?.ok == false || (lastJob == null && checkFailed)
                if (!remaining.isNullOrBlank() && remaining != words(R.string.updates_check_finished)) {
                    add(itemEntry(NoticeItem(
                        id = "updates_check_details",
                        notice = Notice(
                            tone = if (failed) NoticeTone.Caution else NoticeTone.Info,
                            title = words(R.string.updates_check_details),
                            body = remaining.lineSequence().first().take(Notice.BODY_MAX),
                            details = remaining,
                        ),
                    ), UpdatePhase.NEEDS_ATTENTION))
                } else if (failed) {
                    add(itemEntry(NoticeItem(
                        id = "updates_check_details",
                        notice = Notice(NoticeTone.Caution, words(R.string.updates_check_failed), details = lastJob?.result?.error),
                    ), UpdatePhase.NEEDS_ATTENTION))
                }
            }
        }
        val dashboard = UpdateDashboard(updateEntries + otherEntries)
        val readyIds = dashboard.batch.map { it.id }.toSet()
        val ready = updates.filter { it.id in readyIds }
        val shownGroups = dashboard.groups(words(R.string.updates_page_title), ::phaseTitle) { it }
        val emptyOffers = if (dashboard.inPhase(UpdatePhase.AVAILABLE).isEmpty() &&
            dashboard.inPhase(UpdatePhase.NEEDS_ATTENTION).isEmpty() &&
            dashboard.inPhase(UpdatePhase.IN_PROGRESS).isEmpty()) {
            listOf(CatalogGroup(
                id = "updates_empty", title = null, category = words(R.string.updates_page_title),
                items = listOf(NoticeItem(
                    id = "updates_none", notice = Notice(
                        NoticeTone.Info, words(R.string.updates_no_listed), words(R.string.updates_no_listed_detail),
                    ),
                )),
            ))
        } else emptyList()
        val count = dashboard.batch.size
        val batchButton = if (count >= 2 && !checking) listOf(PageButton(
            id = "updates_all",
            label = words(R.string.updates_batch, count),
        ) { ctx ->
            if (!checkRunning) scope.launch {
                // The check may have started after the bar was drawn; do not act on a stale ready set.
                if (PluginJobsCenter.entries().value.any { it.nativeKind == UpdateChecks.JOB_KIND && !it.done && !it.paused }) return@launch
                val latestJobs = DownloadJobs.updateJobs()
                val latest = collect(ctx).first.filter { batchReady(it, stateOf(it, latestJobs).first) }
                val takes = stillOffered(ready, latest)
                if (takes.size != ready.size || takes.size < 2) {
                    dev.droidtop.library.settings.Notices.flash(words(R.string.updates_batch_changed), context = ctx)
                } else {
                    dev.droidtop.library.settings.Notices.flash(words(R.string.updates_batch_started), context = ctx)
                    val said = takes.map { update -> async { update to update.install!!(ctx) {} } }.awaitAll()
                    val now = DownloadJobs.updateJobs()
                    val outcomes = said.filter { (update, line) -> line.isNotBlank() && update.job(now) == null && !pressed.containsKey(update.id) }
                        .map { it.second }
                    if (outcomes.isNotEmpty()) dev.droidtop.library.settings.Notices.flash(outcomes.joinToString(". "), context = ctx)
                }
                changes.update { it + 1 }
            }
        }) else emptyList()
        return CatalogPage(
            header = PageHeader(
                title = words(R.string.updates_page_title),
                byline = if (checking) words(
                    R.string.updates_checking_since, activeCheck?.statusLine?.takeIf { it.isNotBlank() }
                        ?: checkLine ?: words(R.string.updates_state_checking), lastLine,
                ) else lastLine,
            ),
            buttons = listOf(PageButton(
                id = "updates_check", label = words(R.string.updates_check_now),
                role = ButtonRole.PRIMARY, enabled = !checking, disabledReason = words(R.string.updates_state_checking),
            ) { ctx ->
                if (checkRunning) return@PageButton
                checkRunning = true
                checkLine = null
                changes.update { it + 1 }
                scope.launch {
                    try {
                        val said = UpdateChecks.checkAll(ctx) { line ->
                            checkLine = line
                            changes.update { it + 1 }
                        }
                        Section.entries.forEach { refresh(ctx, it, force = true) }
                        checkFailed = false
                        checkLine = said.ifBlank { words(R.string.updates_check_finished) }
                    } catch (cancelled: CancellationException) {
                        checkLine = null
                        throw cancelled
                    } catch (error: Exception) {
                        android.util.Log.w("droidtop.Updates", "Update check failed", error)
                        checkFailed = true
                        checkLine = words(R.string.updates_check_failed_detail)
                    } finally {
                        checkRunning = false
                        changes.update { it + 1 }
                    }
                }
            }) + batchButton,
            groups = emptyOffers + shownGroups + CatalogGroup(
                id = "updates_settings_section", title = null, category = words(R.string.updates_page_title),
                items = listOf(settingsRow()),
            ),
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
                install = pressing(id, null, newer) { ctx, onStatus ->
                    val line = UpdateNow.startAndAwait(ctx, onStatus)
                    Attempt(line, if (AppSelfUpdate.lastFailure(ctx) != null) false else null)
                },
                job = { dev.droidtop.app.update.UpdateDownload.liveJob() },
                // A pass droidtop started itself (an automatic update) is this row's too.
                running = { UpdateNow.pass.value.running },
                selfUpdateVersion = newer,
                offerKey = newer,
            ),
        )
    }

    /**
     * droidtop's row while no newer build is known: the installed version, and why the last check failed if it did, with
     * the one action that can change that, checking droidtop's releases again. When the check finds a newer build the
     * page reads again and [droidtop] gives the Update row in its place.
     */
    private fun droidtopStatusRow(context: Context, failure: String?, checking: Boolean): CatalogItem {
        val installed = AppSelfUpdate.installedVersionName(context)
        val attempted = AppSelfUpdate.lastAttempt(context) != null
        if (checking) return ActionItem(
            id = SELF_UPDATE_ROW_ID, title = words(R.string.updates_kind_oniidroid),
            subtitle = words(R.string.updates_installed, installed), value = words(R.string.updates_state_checking), progress = -1f,
        )
        return ActionItem(
            id = SELF_UPDATE_ROW_ID,
            title = words(R.string.updates_kind_oniidroid),
            subtitle = selfUpdateStatusLine(installed, attempted, failure),
            value = when {
                failure != null -> words(R.string.updates_check_failed)
                !attempted -> words(R.string.updates_not_checked)
                else -> words(R.string.updates_state_current)
            },
            statusMark = if (failure != null) StatusMark.ERROR else null,
        )
    }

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
                changes.update { it + 1 }
                line
            },
        )
    }

    internal fun updatesCheckSummary(summary: String): String? =
        summary.lineSequence().filterNot(AppSelfUpdate::isCheckOutcome).joinToString("\n").ifBlank { null }

    internal fun selfUpdateStatusLine(version: String, attempted: Boolean, failure: String?): String =
        words(R.string.updates_installed, version) + " · " + when {
            failure != null -> words(R.string.updates_self_failed, failure)
            !attempted -> words(R.string.updates_self_not_checked)
            else -> words(R.string.updates_self_current)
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
                    offerKey = offer.release.version,
                    install = pressing(id, null, offer.release.version) { ctx, onStatus ->
                        val outcome = PluginCatalog.installOutcome(ctx, offer.plugin, offer.release) { status -> onStatus("$label: $status") }
                        Attempt("$label: ${outcome.line}", outcome.installed)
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
                    offerKey = update.version,
                    install = pressing(id, null, update.version) { ctx, onStatus ->
                        onStatus("$label: downloading...")
                        val tag = UpdateTags.plugin(record.manifest.id, update.version)
                        val outcome = withContext(Dispatchers.IO) { PluginRepoUpdates.installFromRepo(ctx, update.repo, update.bundle.assetName, updateFor = tag) }
                        Attempt(if (outcome.installed) outcome.line else "$label: ${outcome.line}", outcome.installed)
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
            value = words(R.string.updates_open_app, appLabel),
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
        return states.map { state ->
            when (state) {
                is AppCatalogs.UpdateState.Available -> {
                    val id = "updates_app_${state.offer.id}"
                    Update(
                        kind = Kind.APPS,
                        id = id,
                        title = state.offer.name,
                        step = GameUpdates.step(state.installed.versionName ?: state.installed.versionCode.toString(), state.offer.version),
                        from = state.offer.source ?: state.pluginLabel,
                        offerKey = state.offer.versionCode.toString(),
                        install = pressing(id, Section.APPS, state.offer.versionCode.toString()) { ctx, onStatus -> updateApp(ctx, state, onStatus) },
                        job = { jobs -> jobs[UpdateTags.app(state.offer.id, state.offer.versionCode)] },
                    )
                }
                // Android would refuse it, so it is said, not offered: Update explains instead of failing at install.
                is AppCatalogs.UpdateState.KeyDiffers -> Update(
                    kind = Kind.APPS,
                    id = "updates_app_${state.offer.id}",
                    title = state.offer.name,
                    step = state.offer.version,
                    own = ActionItem(
                        id = "updates_app_${state.offer.id}",
                        title = state.offer.name,
                        subtitle = words(R.string.updates_different_key_detail, state.offer.version, state.offer.source ?: state.pluginLabel),
                        value = words(R.string.updates_different_key),
                        statusMark = StatusMark.ATTENTION,
                    ),
                )
            }
        }
    }

    /** The one app update start, shared with an app's page ([AppCatalogs.update]): its line for the row. */
    private suspend fun updateApp(context: Context, state: AppCatalogs.UpdateState.Available, onStatus: (String) -> Unit): Attempt {
        val (line, ok) = AppCatalogs.update(context, state, onStatus)
        return Attempt(line, ok)
    }

    /**
     * Games with a newer version: a store game its store named one for (Update starts the store's download in place, as
     * the automatic updates do), and a folder game whose linked source names one (its row opens the source's own
     * screen, with its downloads and changelog; droidtop does not replace a folder's files by itself).
     */
    private suspend fun games(context: Context): List<Update> {
        val library = LibraryCore.library(context)
        val published = library.backgroundScanState(LibraryKinds.GAMES).value ?: return emptyList()
        val groups = LibraryGrouping.group(published, roots = dev.droidtop.library.GamesRoots.current(context).map { it.absolutePath })
        val linkedOffers = library.gameUpdateLinks(groups.flatMap { it.entriesByPath.keys }.distinct())
        val sources = library.updateSources().associateBy { it.key }
        return buildList {
            for (group in groups) {
                val shown = group.displayEntry
                if (shown.hidden) continue

                // A native store offer stays on its actual installed store copy. A linked part has its own row and authority.
                val store = group.storeUpdateEntry()
                val pc = store?.pcInfo
                val version = GameUpdates.forStore(pc)
                val path = pc?.installPath
                if (store != null && pc != null && version != null && path != null) {
                    val id = "updates_game_${store.id}"
                    val key = pc.storeId ?: store.id
                    add(Update(
                        kind = Kind.GAMES,
                        id = id,
                        title = store.title,
                        step = GameUpdates.step(pc.installedVersion, version),
                        from = words(R.string.updates_game_store),
                        iconFile = store.artworkUri?.toString(),
                        offerKey = version,
                        install = pressing(id, null, version) { ctx, _ ->
                            val started = StoreAutoUpdates.startUpdate(ctx, key, store.title, path, pc.sizeBytes)
                            Attempt(
                                if (started) words(R.string.updates_game_started, store.title)
                                else words(R.string.updates_game_unavailable, store.title),
                                started,
                            )
                        },
                        job = { StoreInstallJob.lastFor(key) },
                    ))
                }

                for (offer in group.linkedSourceUpdates(linkedOffers).offers) {
                    val entry = group.entriesByPath[offer.targetEntryId] ?: continue
                    val source = sources[offer.sourceKey.source]
                    val title = offer.segmentLabel?.let { "${shown.title} · $it" } ?: shown.title
                    // Entry and exact record form the stable row identity, even for different records at the same source.
                    val key = offer.sourceKey
                    val id = "updates_source_${entry.id.length}:${entry.id}${key.source.length}:${key.source}${key.externalId}"
                    val step = GameUpdates.step(offer.installedVersion, offer.offeredVersion)
                    add(Update(
                        kind = Kind.GAMES,
                        id = id,
                        title = title,
                        step = step,
                        own = sourceUpdateRow(
                            { ctx -> LibraryCore.library(ctx) },
                            entry.id,
                            title,
                            step,
                            offeredVersion = offer.offeredVersion,
                            sourceKey = key,
                            sourceLabel = source?.label ?: key.source,
                            sourceAvailable = source != null,
                            unordered = GameUpdates.relation(offer.offeredVersion, offer.installedVersion) == GameUpdates.Relation.UNORDERED,
                            iconFile = entry.artworkUri?.toString(),
                            rowId = id,
                        ),
                    ))
                }
            }
        }.distinctBy { it.id }.sortedWith(compareBy({ it.title.lowercase() }, { it.id }))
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
        offeredVersion: String,
        sourceKey: SourceKey?,
        sourceLabel: String?,
        sourceAvailable: Boolean,
        unordered: Boolean = false,
        iconFile: String? = null,
        rowId: String = "updates_game_$entryId",
    ): CatalogItem {
        val from = sourceLabel ?: words(R.string.updates_game_source)
        val versions = step.split(" → ", limit = 2)
        val description = if (unordered && versions.size == 2) {
            words(R.string.updates_reported_versions, versions[0], versions[1]) + " · " + words(R.string.updates_from, from)
        } else line(step, null, from)
        val reason = when {
            sourceKey == null -> words(R.string.updates_game_link_missing)
            !sourceAvailable -> words(R.string.updates_game_source_unavailable)
            unordered -> words(R.string.updates_game_order_unknown)
            else -> null // The action already explains that the user must pick a download.
        }
        return NestedScreenItem(
            id = rowId,
            title = title,
            subtitle = listOfNotNull(description, reason).joinToString("\n"),
            valueLabel = { words(if (sourceAvailable && sourceKey != null) R.string.updates_review_downloads else R.string.updates_review_source) },
            iconFile = iconFile,
            summaryShown = true,
            inline = dev.droidtop.shell.gamepad.pc.SourceRecordScreen.forUpdate(library, entryId, title, offeredVersion, sourceKey),
        )
    }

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
                                subtitle = "Choose how often to check automatically.",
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
                                subtitle = "Choose a release channel. Unstable receives every build.",
                                options = AppSelfUpdate.Channel.entries.map { ChoiceOption(it.name, it.label) },
                                current = update.channel(context).name,
                                onSelect = { ctx, value -> update.setChannel(ctx, AppSelfUpdate.Channel.valueOf(value)) },
                            ),
                            ToggleItem(
                                id = "updates_apps_silent",
                                title = "Update apps without asking",
                                subtitle = "Allow supported app updates without a prompt on Android 12 or later.",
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
                    title = "Use an update schedule",
                    subtitle = "Limit automatic updates to the hours below.",
                    current = s.windowEnabled,
                    onToggle = { ctx, value -> dev.droidtop.net.DownloadPolicy.update(ctx) { it.copy(windowEnabled = value) } },
                ),
            )
            val timeHint = if (s.windowEnabled) null else "Turn on the update schedule to change this time."
            add(
                ChoiceItem(
                    id = "download_rules_window_start",
                    title = "Start time",
                    subtitle = timeHint,
                    options = HOURS,
                    current = (s.windowStartMinute / 60).toString(),
                    enabled = s.windowEnabled,
                    onSelect = { ctx, value -> dev.droidtop.net.DownloadPolicy.update(ctx) { it.copy(windowStartMinute = value.toInt() * 60) } },
                ),
            )
            add(
                ChoiceItem(
                    id = "download_rules_window_end",
                    title = "End time",
                    subtitle = timeHint,
                    options = HOURS,
                    current = (s.windowEndMinute / 60).toString(),
                    enabled = s.windowEnabled,
                    onSelect = { ctx, value -> dev.droidtop.net.DownloadPolicy.update(ctx) { it.copy(windowEndMinute = value.toInt() * 60) } },
                ),
            )
            add(
                ToggleItem(
                    id = "download_rules_while_playing",
                    title = "Update while a game is running",
                    subtitle = "If off, updates wait until you stop playing.",
                    current = s.whilePlaying,
                    onToggle = { ctx, value -> dev.droidtop.net.DownloadPolicy.update(ctx) { it.copy(whilePlaying = value) } },
                ),
            )
        },
    )

    /** How long a slow section's rows stand before opening the page reads them again. */
    private const val FRESH_MS = 30_000L
}
