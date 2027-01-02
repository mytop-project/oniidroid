package dev.droidtop.library.integrations

import android.content.Context
import dev.droidtop.lib.ui.format.ValueFormat
import dev.droidtop.library.consoles.RomDatabase
import dev.droidtop.library.identity.MatchQueue
import dev.droidtop.library.scraper.LibraryScrapeJob
import dev.droidtop.library.scraper.PcScraper
import dev.droidtop.library.scraper.isPcOrEngineGame
import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.AsyncActionItem
import dev.droidtop.library.settings.CatalogGroup
import dev.droidtop.library.settings.CatalogLayout
import dev.droidtop.library.settings.CatalogIcon
import dev.droidtop.library.settings.CatalogPage
import dev.droidtop.library.settings.PageHeader
import dev.droidtop.library.settings.DownloadPhase
import dev.droidtop.library.settings.DownloadsDashboard
import dev.droidtop.library.settings.DownloadsHeader
import dev.droidtop.library.settings.DownloadSummaryCount
import dev.droidtop.library.settings.StatusMark
import dev.droidtop.library.settings.TextBlockItem
import dev.droidtop.library.settings.groups
import dev.droidtop.library.settings.CatalogItem
import dev.droidtop.library.settings.CatalogScreen
import dev.droidtop.library.settings.JobIcon
import dev.droidtop.library.settings.JobLook
import dev.droidtop.library.settings.NestedScreenItem
import dev.droidtop.library.settings.Place
import dev.droidtop.net.DownloadPolicy
import dev.droidtop.pluginhost.DownloadJobs
import dev.droidtop.pluginhost.JobHistory
import dev.droidtop.pluginhost.JobNumbers
import dev.droidtop.pluginhost.JobReport
import dev.droidtop.pluginhost.JobState
import dev.droidtop.pluginhost.Outcome
import dev.droidtop.pluginhost.OpenTarget
import dev.droidtop.pluginhost.PluginJobsCenter
import dev.droidtop.pluginhost.ReportItem

/**
 * The canonical Downloads landing and its nested pages, all based on the
 * one jobs center. The shared dashboard projects native transfer bytes,
 * working/waiting/paused/attention states, and successful completions.
 * Older and recent terminal records share one History destination; only
 * live records have their original Retry/Clear actions.
 *
 * Acquisition and source standing load only when explicitly opened.
 * Updates has its own unchanged page; opening this screen never starts
 * or reprioritizes a download. A job opens its existing authoritative
 * details and controls, not another transfer follower.
 */
object PluginJobsScreen {
    const val ID = "plugin_jobs"

    /**
     * The Quick Menu's Downloads tab: the same live overview and shortcut to the full place.
     * Registered by `:app` (`UpdatesPage`), which owns the Updates page.
     */
    const val QUICK_MENU_ID = "quick_menu_downloads"

    /** The row that opens Updates ([updatesGroup]). */
    const val UPDATES_LINK_ID = "updates_open"

    /** The Download rules screen's registry id, registered by :app (`DownloadRulesCatalog`). */
    const val RULES_SCREEN_ID = "download_rules"

    /** What a download held for Wi-Fi offers, registered by :app (`MeteredConnectionCatalog`). */
    const val METERED_SCREEN_ID = "metered_connection"

    /** Single public Downloads landing, using the jobs center as its only job authority. */
    fun screen(
        lead: suspend (Context) -> List<CatalogGroup>,
        trail: suspend (Context) -> List<CatalogGroup>,
        artwork: (Context, List<PluginJobsCenter.Entry>) -> Map<String, String> = { _, _ -> emptyMap() },
    ): CatalogScreen {
        return CatalogScreen(
            id = ID,
            title = Place.DOWNLOADS.title,
            layout = CatalogLayout.DOWNLOADS_DASHBOARD,
            showRowSummaries = true,
            groups = { context ->
                val snapshot = PluginJobsCenter.entries().value
                dev.droidtop.library.settings.UpdatesWaiting.refresh?.invoke(context)
                val now = System.currentTimeMillis()
                val art = try {
                    artwork(context, snapshot)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    android.util.Log.w("droidtop.Jobs", "Could not read job artwork", error)
                    emptyMap()
                }
                val reviewed = reviewedGames(context)
                val dashboard = dashboard(snapshot, reviewed)
                CatalogPage(
                    header = dashboardHeader(dashboard),
                    groups = listOf(updatesGroup()) + groupsFor(snapshot, now, art = art, reviewed = reviewed) +
                        CatalogGroup(
                            id = "plugin_jobs_navigation",
                            title = "Manage",
                            items = listOf(
                                NestedScreenItem(
                                    id = "plugin_jobs_get_content",
                                    title = "Get content",
                                    subtitle = "Find games, apps, download links, and sources.",
                                    icon = CatalogIcon.LIBRARY,
                                    inline = contentScreen(lead, trail),
                                ),
                                NestedScreenItem(
                                    id = "plugin_jobs_rules_link",
                                    title = "Download settings",
                                    subtitle = "Choose networks, download limits, and history retention.",
                                    icon = CatalogIcon.GLOBAL,
                                    registryId = RULES_SCREEN_ID,
                                ),
                            ),
                        ),
                ).asGroups()
            },
            // No plugin source or folder scans while the landing or settings search is building.
            indexGroups = { listOf(updatesGroup()) },
            live = kotlinx.coroutines.flow.combine(PluginJobsCenter.entries(), dev.droidtop.library.settings.UpdatesWaiting.count, JobHistory.count) { _, _, _ -> },
        )
    }

    /** Acquisition and source standing are independent from the live transfer list. */
    private fun contentScreen(
        lead: suspend (Context) -> List<CatalogGroup>,
        trail: suspend (Context) -> List<CatalogGroup>,
    ): CatalogScreen {
        val refresh = kotlinx.coroutines.flow.MutableStateFlow(0)
        val sources = sourceScreen(trail)
        return CatalogScreen(
            id = "plugin_jobs_content",
            title = "Get content",
            showRowSummaries = true,
            groups = { context ->
                listOf(CatalogGroup(
                    id = "plugin_jobs_add",
                    title = null,
                    items = listOf(NestedScreenItem(
                        id = "plugin_jobs_add_link",
                        title = "Add download",
                        subtitle = "HTTPS, magnet, torrent or metalink",
                        icon = CatalogIcon.DOWNLOADS,
                        registryId = ManualDownloads.SCREEN_ID,
                    )),
                )) + readSourceGroups(context, lead, refresh, "Get games") + CatalogGroup(
                    id = "plugin_jobs_source_link",
                    title = null,
                    items = listOf(NestedScreenItem(
                        id = "plugin_jobs_sources",
                        title = "Sources",
                        subtitle = "Stores and game folders",
                        icon = CatalogIcon.GLOBAL,
                        inline = sources,
                    )),
                )
            },
            indexGroups = { emptyList() },
            live = refresh,
        )
    }

    private fun sourceScreen(trail: suspend (Context) -> List<CatalogGroup>): CatalogScreen {
        val refresh = kotlinx.coroutines.flow.MutableStateFlow(0)
        return CatalogScreen(
            id = "plugin_jobs_sources",
            title = "Sources",
            groups = { context -> readSourceGroups(context, trail, refresh, "Sources") },
            showRowSummaries = true,
            live = refresh,
        )
    }

    private suspend fun readSourceGroups(
        context: Context,
        load: suspend (Context) -> List<CatalogGroup>,
        refresh: kotlinx.coroutines.flow.MutableStateFlow<Int>,
        title: String,
    ): List<CatalogGroup> = try {
        load(context)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        android.util.Log.w("droidtop.Jobs", "Could not read $title", error)
        listOf(CatalogGroup(
            id = "plugin_jobs_sources_error",
            title = title,
            items = listOf(ActionItem(
                id = "plugin_jobs_sources_retry",
                title = "Retry loading sources",
                subtitle = "Could not read $title",
                run = { refresh.value++ },
            )),
        ))
    }

    /**
     * The way to Updates from Downloads and Updates and the Quick Menu's Downloads tab: one row, "Updates · N
     * available", opening the page (the owner, 2026-10-30, mytop-project/tracker#792: "An updates link should be in the
     * Downloads and Updates tab. Not there directly, but a shortcut"). The updates are only on their own page.
     */
    fun updatesGroup() = CatalogGroup(
        id = "updates_link",
        title = null,
        items = listOf(
            dev.droidtop.library.settings.NestedScreenItem(
                id = UPDATES_LINK_ID,
                title = Place.UPDATES.title,
                subtitle = "What has a newer version",
                valueLabel = { dev.droidtop.library.settings.UpdatesWaiting.line(dev.droidtop.library.settings.UpdatesWaiting.count.value) },
                registryId = Place.ID_UPDATES,
            ),
        ),
    )

    /** Quick menu reuses the active/attention projection; completed and source details live in the full place. */
    fun quickGroups(reviewed: List<MetadataReviewGame>? = null): List<CatalogGroup> =
        listOf(updatesGroup()) + groupsFor(PluginJobsCenter.entries().value, System.currentTimeMillis(), recent = false, reviewed = reviewed) +
            CatalogGroup(
                id = "plugin_jobs_open_full",
                title = null,
                items = listOf(NestedScreenItem(
                    id = "plugin_jobs_full_link",
                    title = Place.DOWNLOADS.title,
                    subtitle = "Get content, history and settings",
                    registryId = Place.ID_DOWNLOADS,
                    icon = CatalogIcon.DOWNLOADS,
                )),
            )

    /**
     * Which kind of finished job the History page shows (owner, 2026-11-15, mytop-project/tracker#940: "can
     * we provide filters for that download history, to sort by scrapes and stuff"); null shows every kind.
     */
    val shownKind = kotlinx.coroutines.flow.MutableStateFlow<JobHistory.Kind?>(null)

    /** The Show filter: every kind, or one ([JobHistory.Kind]). */
    private fun showItem(kind: JobHistory.Kind?): CatalogItem = dev.droidtop.library.settings.ChoiceItem(
        id = "plugin_jobs_show",
        title = "Show",
        options = listOf(dev.droidtop.library.settings.ChoiceOption(SHOW_ALL, "All")) +
            JobHistory.Kind.entries.map { dev.droidtop.library.settings.ChoiceOption(it.name, it.label) },
        current = kind?.name ?: SHOW_ALL,
        onSelect = { _, value -> shownKind.value = JobHistory.Kind.entries.firstOrNull { it.name == value } },
    )

    private const val SHOW_ALL = "ALL"

    private fun historyItem(): CatalogItem = NestedScreenItem(
        id = "plugin_jobs_older",
        title = "History",
        subtitle = "Review completed and failed downloads.",
        icon = CatalogIcon.LIBRARY,
        inline = historyScreen(),
    )

    private const val HISTORY_PAGE = 100
    private val historyLimit = kotlinx.coroutines.flow.MutableStateFlow(HISTORY_PAGE)
    private val historyChanges = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** One history destination: live terminal records retain their real actions; archived records remain read-only. */
    fun historyScreen(): CatalogScreen = CatalogScreen(
        id = "plugin_jobs_history",
        title = "History",
        showRowSummaries = true,
        groups = { context ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val kind = shownKind.value
                val limit = historyLimit.value
                val current = PluginJobsCenter.entries().value.filter { it.done && (kind == null || JobHistory.Kind.of(it) == kind) }
                    .sortedByDescending { it.finishedAtMs ?: it.startedAtMs }
                val recentIds = current.mapTo(mutableSetOf()) { it.jobId }
                val now = System.currentTimeMillis()
                val archive = try {
                    val counts = JobHistory.counts(context)
                    val total = if (kind == null) counts.values.sum() else counts[kind] ?: 0
                    total to JobHistory.page(context, kind, limit)
                } catch (error: android.database.sqlite.SQLiteException) {
                    android.util.Log.w("droidtop.jobs", "Could not read older jobs", error)
                    null
                }
                // A trim/archive can race this read. Prefer the live record while we hold it;
                // never show the same job twice in one view.
                val archivedRows = archive?.second.orEmpty().filter { it.jobId !in recentIds }.distinctBy { it.jobId }
                buildList {
                    add(CatalogGroup("plugin_jobs_history_filter", null, listOf(showItem(kind))))
                    if (current.isNotEmpty()) {
                        add(CatalogGroup(
                            id = "plugin_jobs_history_recent",
                            title = "Recent (${current.size})",
                            items = listOf(clearFinishedItem(recentIds)) + current.map { jobRow(it, now) },
                        ))
                    }
                    if (archive == null) {
                        add(CatalogGroup(
                            id = "plugin_jobs_history_retry_group",
                            title = "Older jobs",
                            items = listOf(ActionItem(
                                id = "plugin_jobs_history_retry",
                                title = "Retry",
                                subtitle = "Could not read older jobs",
                                run = { historyChanges.value++ },
                            )),
                        ))
                    } else {
                        val (total, fetched) = archive
                        val items = buildList<CatalogItem> {
                            archivedRows.forEach { entry ->
                                add(NestedScreenItem(
                                    id = "plugin_jobs_history_${entry.jobId}",
                                    title = entry.title,
                                    subtitle = listOfNotNull(jobSource(entry), reportCounts(entry.report) ?: outcome(entry)).joinToString(" · "),
                                    valueLabel = ValueFormat.ago(now, entry.finishedAtMs ?: entry.startedAtMs).let { ago -> { _: Context -> ago } },
                                    inline = archivedPage(entry),
                                    icon = jobGlyph(entry),
                                    summaryShown = true,
                                ))
                            }
                            if (total > fetched.size) {
                                add(ActionItem(id = "plugin_jobs_history_more", title = "Show older jobs", value = "${total - fetched.size} more", run = { historyLimit.value = limit + HISTORY_PAGE }))
                            }
                            if (total > 0) {
                                add(AsyncActionItem(
                                    id = "plugin_jobs_history_clear",
                                    title = if (kind == null) "Clear older jobs" else "Clear older ${kind.label.lowercase()}",
                                    confirmTitle = "Clear older jobs?",
                                    run = { ctx, _ ->
                                        val removed = try {
                                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { JobHistory.clear(ctx, kind) }
                                        } catch (error: android.database.sqlite.SQLiteException) {
                                            android.util.Log.w("droidtop.jobs", "Could not clear older jobs", error)
                                            null
                                        }
                                        historyChanges.value++
                                        when (removed) {
                                            null -> "Could not clear older jobs. Try again."
                                            0 -> "No older jobs to clear."
                                            1 -> "Cleared 1 older job."
                                            else -> "Cleared $removed older jobs."
                                        }
                                    },
                                ))
                            }
                        }
                        if (items.isNotEmpty()) add(CatalogGroup("plugin_jobs_history_list", "Older jobs ($total)", items))
                        else if (current.isEmpty()) add(CatalogGroup(
                            "plugin_jobs_history_empty", null,
                            listOf(ActionItem(id = "plugin_jobs_history_none", title = "No finished jobs", subtitle = "Completed jobs appear here.")),
                        ))
                    }
                }
            }
        },
        onLeave = { historyLimit.value = HISTORY_PAGE },
        live = kotlinx.coroutines.flow.combine(shownKind, historyLimit, historyChanges, JobHistory.count, PluginJobsCenter.entries()) { _, _, _, _, _ -> },
    )

    /**
     * An archived job's page, read only: how it ended, Open (what it made, when that is still there), and what it did.
     * A job in history is not one the jobs center runs any more, so it has no Retry and no Clear (Clear older jobs
     * clears history).
     */
    private fun archivedPage(entry: PluginJobsCenter.Entry): CatalogScreen = CatalogScreen(
        id = "plugin_jobs_history_page_${entry.jobId}",
        title = entry.title,
        groups = { _ ->
            val jobId = entry.jobId
            val items = buildList<CatalogItem> {
                add(
                    ActionItem(
                        id = "plugin_job_${jobId}_outcome",
                        title = if (entry.state == JobState.FAILED) "Failed" else if (phaseOf(entry) == DownloadPhase.NEEDS_ATTENTION) "Needs attention" else "Finished",
                        subtitle = listOfNotNull(outcome(entry), reportCounts(entry.report)).joinToString("\n"),
                    ),
                )
                entry.open?.takeIf { JobOpen.available }?.let { target ->
                    add(ActionItem(id = "plugin_job_${jobId}_open", title = JobOpen.label(target), run = { ctx -> JobOpen.open(ctx, target) }))
                }
                reportItems(jobId, entry.report).forEach(::add)
            }
            listOf(CatalogGroup(id = "plugin_jobs_history_page_${entry.jobId}", title = null, items = items))
        },
        indexGroups = { emptyList() },
    )

    /** The currently unresolved PC games (queued or legacy needs-pick, not Local only), deduplicated by id; null when unreadable. */
    suspend fun reviewedGames(context: Context): List<MetadataReviewGame>? = try {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val dao = RomDatabase.get(context).romDao()
            val queued = MatchQueue.items(context).associateBy { it.gameId }
            val localOnly = dao.matchQueueRows(MatchQueue.LOCAL_ONLY).mapTo(HashSet()) { it.gameId }
            val older = dao.idsWithScrapeConfidence(PcScraper.NEEDS_PICK)
            val waiting = (queued.keys + older) - localOnly
            if (waiting.isEmpty()) return@withContext emptyList()
            MetadataReviewProjection.distinctGames(LibraryScrapeJob.libraryGames(context)
                .filter { it.id in waiting && it.isPcOrEngineGame && !it.missing }
                .map { MetadataReviewGame(it.id, it.title, queued[it.id]?.tab == MatchQueue.Tab.NOT_FOUND) })
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        android.util.Log.w("droidtop.Jobs", "Could not read games to review", error)
        null
    }

    /** Terminal partial failures and undecided reports are attention, not a successful completion. */
    private fun reportNeedsAttention(entry: PluginJobsCenter.Entry, reviewed: List<MetadataReviewGame>? = null): Boolean {
        return MetadataReviewProjection.reportNeedsAttention(
            entry.report?.items.orEmpty(),
            hasAuthoritativeReview = reviewed != null,
            completedLibraryScrape = entry.state == JobState.DONE && entry.nativeKind == LibraryScrapeJob.KIND,
        )
    }

    internal fun phaseOf(entry: PluginJobsCenter.Entry, reviewed: List<MetadataReviewGame>? = null): DownloadPhase = downloadPhase(entry.state, reportNeedsAttention(entry, reviewed))

    private fun reviewRow(game: MetadataReviewGame): CatalogItem {
        val id = "plugin_review_${game.id}"
        val target = OpenTarget.Game(game.id)
        val detail = if (game.noMatch) "No match found" else "Choose a match"
        return if (!JobOpen.available) ActionItem(id = id, title = game.title, subtitle = detail)
        else ActionItem(id = id, title = game.title, subtitle = detail, run = { ctx -> JobOpen.open(ctx, target) })
    }

    private fun transfer(entry: PluginJobsCenter.Entry): Boolean = PluginJobsCenter.isDownloadKind(entry.nativeKind)

    internal fun dashboard(snapshot: List<PluginJobsCenter.Entry>, reviewed: List<MetadataReviewGame>? = null): DownloadsDashboard<PluginJobsCenter.Entry> =
        DownloadsDashboard(snapshot.sortedWith(
            compareBy<PluginJobsCenter.Entry> { if (transfer(it)) 0 else 1 }
                .thenBy { it.startedAtMs }.thenBy { it.jobId },
        ).map { entry ->
            downloadEntry(entry.jobId, entry.state, reportNeedsAttention(entry, reviewed), entry, transfer(entry), entry.numbers)
        })

    private fun summary(dashboard: DownloadsDashboard<PluginJobsCenter.Entry>): String =
        when (val count = dashboard.activeTransferCount) {
            0 -> "No active transfers"
            1 -> "1 active transfer"
            else -> "$count active transfers"
        }

    /** Only measured, nonzero counters; idle pages do not reserve room for a rich transfer summary. */
    internal fun dashboardHeader(dashboard: DownloadsDashboard<PluginJobsCenter.Entry>): PageHeader {
        val bytes = dashboard.activeTransferBytes
        val label = bytes?.let { "${ValueFormat.size(it.done)} of ${ValueFormat.size(it.total)} transferred" }
        val counts = listOf(
            DownloadPhase.ACTIVE to "In progress",
            DownloadPhase.WAITING to "Waiting",
            DownloadPhase.PAUSED to "Paused",
            DownloadPhase.NEEDS_ATTENTION to "Attention",
        ).mapNotNull { (phase, name) ->
            dashboard.inPhase(phase).size.takeIf { it > 0 }?.let { DownloadSummaryCount(phase, name, it) }
        }
        val byline = summary(dashboard).takeUnless { bytes != null }
        return if (bytes != null || counts.isNotEmpty()) PageHeader(
            title = Place.DOWNLOADS.title,
            byline = byline,
            icon = CatalogIcon.DOWNLOADS,
            downloads = DownloadsHeader(bytes, label, counts = counts),
        ) else PageHeader(title = Place.DOWNLOADS.title, byline = byline, icon = CatalogIcon.DOWNLOADS)
    }

    /** One live row per real job; successful recent transfers only as a small preview, with complete history one level down. */
    internal fun groupsFor(
        snapshot: List<PluginJobsCenter.Entry>,
        nowMs: Long,
        art: Map<String, String> = emptyMap(),
        recent: Boolean = true,
        reviewed: List<MetadataReviewGame>? = null,
    ): List<CatalogGroup> {
        JobPace.forget(snapshot.mapTo(HashSet()) { it.jobId })
        val dashboard = dashboard(snapshot, reviewed)
        val groups = dashboard.groups(
            category = null,
            title = { phase, count -> when (phase) {
                DownloadPhase.ACTIVE -> "In progress ($count)"
                DownloadPhase.WAITING -> "Waiting ($count)"
                DownloadPhase.PAUSED -> "Paused ($count)"
                DownloadPhase.NEEDS_ATTENTION -> "Needs attention ($count)"
                DownloadPhase.FINISHED -> "Completed ($count)"
            } },
            item = { entry -> jobRow(entry, nowMs, art[entry.jobId], overview = true) },
            history = null,
        )
        val completed = dashboard.finished.filter { transfer(it.value) }
            .sortedByDescending { it.value.finishedAtMs ?: it.value.startedAtMs }.take(3)
        val review = MetadataReviewProjection.distinctGames(reviewed.orEmpty())
        return buildList {
            if (groups.isEmpty() && review.isEmpty()) {
                add(CatalogGroup(
                    id = "plugin_jobs_list", title = null,
                    items = listOf(TextBlockItem(id = "plugin_jobs_none", text = "Downloads and jobs appear here.")),
                ))
            }
            addAll(groups)
            if (review.isNotEmpty()) add(CatalogGroup(
                id = "plugin_jobs_review", title = "Review matches (${review.size})",
                items = review.map { reviewRow(it) },
            ))
            if (recent && completed.isNotEmpty()) {
                add(CatalogGroup(
                    id = "plugin_jobs_recent", title = "Recently completed",
                    items = completed.map { jobRow(it.value, nowMs, art[it.id]) },
                ))
            }
            add(CatalogGroup(id = "plugin_jobs_history_link", title = null, items = listOf(historyItem())))
        }
    }

    private fun clearFinishedItem(jobIds: Set<String>): CatalogItem = ActionItem(
        // A confirmation belongs to this exact displayed set, not another set
        // of the same size which arrived while the dialog was open.
        id = "plugin_jobs_clear_finished_" + java.security.MessageDigest.getInstance("SHA-256")
            .digest(jobIds.sorted().joinToString("\n").toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xff) },
        title = "Clear recent jobs",
        confirmTitle = if (jobIds.size == 1) "Clear this finished job?" else "Clear these ${jobIds.size} finished jobs?",
        run = { PluginJobsCenter.clearFinished(jobIds) },
    )

    private fun jobGlyph(entry: PluginJobsCenter.Entry): CatalogIcon = when (HappeningNow.kindOf(entry)) {
        HappeningNow.Kind.DOWNLOAD -> CatalogIcon.DOWNLOADS
        HappeningNow.Kind.SCAN, HappeningNow.Kind.SCRAPE -> CatalogIcon.LIBRARY
        HappeningNow.Kind.UPDATE_CHECK -> CatalogIcon.SYSTEM_UPDATES
        else -> CatalogIcon.INTEGRATIONS
    }

    /**
     * Who runs a job, for a row's second line: the plugin and the launcher it came through. A row's title is the job's
     * own name, so a list of jobs from one plugin is not ten rows that all read "Downloads: ..." once cut to the
     * row's width (mytop-project/tracker#85, rig 2026-10-14).
     */
    private fun jobSource(entry: PluginJobsCenter.Entry): String? =
        // Not when it is the row's own title: a service named after its plugin read "Syncthing" over "Syncthing · 1
        // failed" (rig, AVD dev.3354).
        if (entry.via == null && entry.pluginLabel == entry.title) null else entry.pluginLabel + (entry.via?.let { " (via $it)" } ?: "")

    private fun outcome(entry: PluginJobsCenter.Entry): String =
        if (entry.state != JobState.FAILED) entry.result?.values?.get("summary") ?: "Done" else (entry.result?.error ?: "Failed")

    /**
     * How far a job has got, in its own numbers: "120 MB of 300 MB, 4.2 MB/s" for a transfer, "12 of 40" for work
     * counted in things; null when the job reports only a percent. Pure.
     */
    internal fun amountLine(numbers: JobNumbers?, speedBps: Long? = numbers?.downloadBps): String? {
        numbers ?: return null
        val bytes = when {
            numbers.bytesDone >= 0 && numbers.bytesTotal > 0 -> "${ValueFormat.size(numbers.bytesDone)} of ${ValueFormat.size(numbers.bytesTotal)}"
            numbers.bytesDone >= 0 -> ValueFormat.size(numbers.bytesDone)
            else -> null
        }
        val speed = speedBps?.takeIf { it > 0 }?.let { "${ValueFormat.size(it)}/s" }
        val items = if (numbers.itemsDone >= 0 && numbers.itemsTotal > 0) "${numbers.itemsDone} of ${numbers.itemsTotal}" else null
        return listOfNotNull(bytes, speed, items).joinToString(", ").ifEmpty { null }
    }

    /** What a report holds, counted: "3 done, 1 skipped, 2 failed". Null for an empty report. Pure. */
    internal fun reportCounts(report: JobReport?): String? {
        report ?: return null
        return OUTCOME_ORDER.mapNotNull { outcome -> report.count(outcome).takeIf { it > 0 }?.let { "$it ${outcomeWord(outcome)}" } }
            .joinToString(", ").ifEmpty { null }
    }

    /** True when [report] has items and every one of them failed. Pure. */
    private fun allFailed(report: JobReport?): Boolean =
        report != null && report.items.isNotEmpty() && report.items.all { it.outcome == Outcome.FAILED }

    private val OUTCOME_ORDER = listOf(Outcome.FAILED, Outcome.NEEDS_PICK, Outcome.DONE, Outcome.SKIPPED)

    private fun outcomeWord(outcome: Outcome): String = when (outcome) {
        Outcome.DONE -> "done"
        Outcome.SKIPPED -> "skipped"
        Outcome.NEEDS_PICK -> "need your pick"
        Outcome.FAILED -> "failed"
    }

    private fun outcomeHeading(outcome: Outcome): String = when (outcome) {
        Outcome.DONE -> "Done"
        Outcome.SKIPPED -> "Skipped"
        Outcome.NEEDS_PICK -> "Needs your pick"
        Outcome.FAILED -> "Failed"
    }

    /**
     * What a running job's row says in its value column: where it stands ("Paused", "Waiting for the connection") or,
     * while it moves, roughly how long is left ([timeLeft], from [JobPace]), never a number that changes with every
     * report (owner, 2026-10-24, mytop-project/tracker#643: "The current 'flickery numbers for download progress', for
     * instance, is bad"). The bar beside it shows how far; the percent, amounts and speed are [detailLine], on demand.
     * A job that sends only a percent and a line keeps its line under it. Pure.
     */
    internal fun progressLine(entry: PluginJobsCenter.Entry, timeLeft: String?): String {
        val moving = entry.shownPercent >= 0 || amountLine(entry.numbers, speedBps = null) != null
        // A job's own line, said only by a job that sends no numbers: with numbers, its figures are the detail.
        val own = entry.statusLine.takeIf { entry.numbers == null && it.isNotBlank() }
        val first = when {
            entry.hold != null -> entry.hold!!
            entry.paused -> pausedStatus(entry)
            entry.state == JobState.WAITING_FOR_NETWORK -> "Waiting for the connection"
            entry.state == JobState.WAITING_TO_RETRY -> "Waiting to try again"
            moving && timeLeft != null -> timeLeft
            moving && own != null -> return own
            moving -> return if ((entry.numbers?.bytesDone ?: -1L) >= 0) "Downloading" else "Working"
            else -> entry.statusLine
        }
        // The status line is said once: a paused job whose status is "Paused" read "Paused Paused" (tracker#85).
        val second = own?.takeIf { !it.equals(first, ignoreCase = true) }
        return if ((entry.shownPercent >= 0 || entry.paused) && second != null) "$first\n$second" else first
    }

    /**
     * How far a running job has got in figures, for where the person asked (its page; a focused row): "42%, 120 MB of
     * 300 MB, 4 MB/s", the speed smoothed ([JobPace]). Null when the job gives no figures. Pure but for the pace.
     */
    fun detailLine(entry: PluginJobsCenter.Entry, nowMs: Long): String? {
        val percent = entry.shownPercent.takeIf { it in 0..100 }?.let { "$it%" }
        val speed = if (entry.state == JobState.RUNNING) JobPace.speed(entry, nowMs) ?: entry.numbers?.downloadBps else null
        val amount = amountLine(entry.numbers, speedBps = speed)
        return listOfNotNull(percent, amount).joinToString(", ").ifEmpty { null }
    }

    /**
     * How [entry]'s bar moves (mytop-project/tracker#643): waiting its turn or for a connection is queued, stopped by the
     * person is paused, under way with no fraction is checking, and a finished job is done or failed. A job that ran
     * to its end with every item of its report failed is failed: the done check over "Library · 3 failed" read as
     * success (rig, AVD dev.3347, mytop-project/tracker#940). Pure.
     */
    fun lookOf(entry: PluginJobsCenter.Entry): JobLook = when (entry.state) {
        JobState.FAILED -> JobLook.FAILED
        JobState.DONE -> if (allFailed(entry.report)) JobLook.FAILED else JobLook.DONE
        JobState.HELD, JobState.WAITING_FOR_NETWORK, JobState.WAITING_TO_RETRY -> JobLook.QUEUED
        JobState.PAUSED -> JobLook.PAUSED
        JobState.RUNNING -> if (entry.shownPercent >= 0) JobLook.ACTIVE else JobLook.CHECKING
    }

    /**
     * What [entry] is doing, as the icon its status starts with (owner, 2026-11-05, mytop-project/tracker#886): ↓ a
     * download, the install icon for a store's install, ↑ a sync's push, a check, a scan, else work. Pure.
     */
    fun iconOf(entry: PluginJobsCenter.Entry): JobIcon = when {
        entry.nativeKind == dev.droidtop.library.stores.StoreInstallJob.KIND -> JobIcon.INSTALL
        else -> when (HappeningNow.kindOf(entry)) {
            HappeningNow.Kind.DOWNLOAD -> JobIcon.DOWNLOAD
            HappeningNow.Kind.SYNC -> JobIcon.SYNC
            HappeningNow.Kind.SCAN -> JobIcon.SCAN
            HappeningNow.Kind.UPDATE_CHECK -> JobIcon.VERIFY
            HappeningNow.Kind.SCRAPE, HappeningNow.Kind.PLUGIN, HappeningNow.Kind.OTHER -> JobIcon.WORK
        }
    }

    /**
     * How much of [entry] is done, compact (mytop-project/tracker#886: "a fraction display (downloaded over total)"):
     * "1.2/3.4 GB" for bytes ("640 MB" while the total is unknown), "12/40" for items, "42%" for a job that sends only
     * a percent; null for one that sends nothing to count. Pure.
     */
    fun compactValue(entry: PluginJobsCenter.Entry): String? {
        val numbers = entry.numbers
        return when {
            numbers != null && numbers.itemsTotal > 1 && numbers.itemsDone >= 0 -> "${numbers.itemsDone}/${numbers.itemsTotal}"
            numbers != null && numbers.bytesDone >= 0 -> compactTransfer(numbers.bytesDone, numbers.bytesTotal)
            numbers != null && numbers.itemsTotal > 0 && numbers.itemsDone >= 0 -> "${numbers.itemsDone}/${numbers.itemsTotal}"
            entry.shownPercent >= 0 -> "${entry.shownPercent}%"
            else -> null
        }
    }

    private fun compactTransfer(done: Long, total: Long): String {
        val doneLabel = ValueFormat.size(done)
        if (total <= 0L) return doneLabel
        val totalLabel = ValueFormat.size(total)
        if (done == 0L) return "0/$totalLabel"
        val shownDone = if (doneLabel.substringAfter(' ') == totalLabel.substringAfter(' ')) {
            doneLabel.substringBefore(' ')
        } else {
            doneLabel
        }
        return "$shownDone/$totalLabel"
    }

    /**
     * The words under a running job's title, which do not change while it counts (mytop-project/tracker#886: "the text
     * constantly changes as progress updates"): where it stands only when it is not moving (Paused, Waiting for Wi-Fi,
     * Waiting for the connection), then who runs it. How far, how much and how long are the bar, the value and the
     * job's page. Pure.
     */
    internal fun standingLine(entry: PluginJobsCenter.Entry): String? = when {
        entry.hold != null -> entry.hold
        entry.paused -> pausedStatus(entry)
        entry.state == JobState.WAITING_FOR_NETWORK -> "Waiting for the connection"
        entry.state == JobState.WAITING_TO_RETRY -> "Waiting to try again"
        // A job with nothing to count says its own line, as the only sign of what it does.
        compactValue(entry) == null -> entry.statusLine.takeIf { it.isNotBlank() }
        else -> null
    }

    private fun pausedStatus(entry: PluginJobsCenter.Entry): String =
        if (entry.statusLine == "Plugin is unavailable" || entry.statusLine == "Resume failed") entry.statusLine else "Paused"

    /** How many parts [entry] is counted in, for a segmented bar: its things to do when it counts 2 or more, else 0. Pure. */
    fun partsOf(entry: PluginJobsCenter.Entry): Int = entry.numbers?.itemsTotal?.takeIf { it >= 2 } ?: 0

    /**
     * A job said in one line, for a place with room for one: a game's button and its menu row (docs/SPEC.md 12a,
     * "Jobs and their results"). The same words as the job's row here ([progressLine]), joined, so the game page cannot
     * say less than the Downloads place; a failed job says why.
     */
    fun oneLine(entry: PluginJobsCenter.Entry, nowMs: Long = System.currentTimeMillis()): String = when {
        entry.done -> outcome(entry).lineSequence().first()
        // Moving: the icon's sign and the amount, the compact status (mytop-project/tracker#886), where text is all there is.
        // Only an amount: a job that sends just a percent keeps its words, as the bar says how far and a bare
        // percent in a line that has no fixed width is the flicker #643 removed.
        standingLine(entry) == null && entry.numbers != null -> compactValue(entry)?.let { "${iconSign(iconOf(entry))} $it" }
            ?: progressLine(entry, JobPace.line(entry, nowMs)).replace("\n", " · ")
        else -> progressLine(entry, JobPace.line(entry, nowMs)).replace("\n", " · ")
    }

    /** The sign that stands for [icon] where only text can be drawn: an arrow for a transfer, else the icon's word. Pure. */
    fun iconSign(icon: JobIcon): String = when (icon) {
        JobIcon.DOWNLOAD -> "↓"
        JobIcon.UPLOAD -> "↑"
        else -> icon.words
    }

    private fun overviewStatus(entry: PluginJobsCenter.Entry, nowMs: Long, overview: Boolean): String? {
        standingLine(entry)?.let { return it }
        if (!overview) return null
        if (!transfer(entry) || entry.state != JobState.RUNNING) return progressLine(entry, null).replace("\n", " · ")
        val numbers = entry.numbers
        if (entry.shownPercent == 100 || (numbers != null && numbers.bytesTotal > 0 && numbers.bytesDone >= numbers.bytesTotal)) {
            return entry.statusLine.takeIf { it.isNotBlank() }
        }
        return JobPace.line(entry, nowMs) ?: progressLine(entry, null)
    }

    /**
     * One job as one row, wherever a list of jobs is drawn (this screen, a store's page): a running
     * or paused job is its name, its progress bar and [progressLine] under it, and A opens its page; a
     * finished one is its name, its mark (a check or a cross) and how it ended under it.
     *
     * Show, then say (owner, 2026-10-29, mytop-project/tracker#738: "we need to use visual indicators instead of words
     * whenever possible. Numbers and words can be in ADDITION to them"): the bar and the mark are the state; the words
     * are the line under the title, never a value column, which took the title's width in a narrow pane and broke it
     * mid-word ("Synct / hing", mytop-project/tracker#739).
     */
    fun jobRow(entry: PluginJobsCenter.Entry, nowMs: Long = System.currentTimeMillis(), artwork: String? = null, overview: Boolean = false): CatalogItem {
        if (entry.done) {
            // A finished job opens what it did (its report), with Open, Retry and Clear.
            val said = reportCounts(entry.report) ?: outcome(entry).lineSequence().first()
            return NestedScreenItem(
                id = "plugin_job_${entry.jobId}",
                title = entry.title,
                subtitle = listOfNotNull(jobSource(entry), said).joinToString(" · "),
                inline = jobPage(entry.jobId, entry.title, artwork),
                progressLook = if (phaseOf(entry) == DownloadPhase.NEEDS_ATTENTION && lookOf(entry) == JobLook.DONE) null else lookOf(entry),
                statusMark = StatusMark.ATTENTION.takeIf { phaseOf(entry) == DownloadPhase.NEEDS_ATTENTION && lookOf(entry) == JobLook.DONE },
                icon = jobGlyph(entry),
                iconFile = artwork,
                summaryShown = true,
            )
        }
        // ↓ ▬▬▬▭ 1.2/3.4 GB under the title, and words that stay put while it counts (mytop-project/tracker#886).
        return NestedScreenItem(
            id = "plugin_job_${entry.jobId}",
            title = entry.title,
            subtitle = listOfNotNull(overviewStatus(entry, nowMs, overview), jobSource(entry)).filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { null },
            inline = jobPage(entry.jobId, entry.title, artwork),
            progress = entry.fraction,
            progressLook = lookOf(entry),
            progressParts = partsOf(entry),
            progressIcon = iconOf(entry),
            progressValue = compactValue(entry),
            icon = jobGlyph(entry),
            iconFile = artwork,
            summaryShown = true,
        )
    }

    /**
     * A job's own page: where it has got, then Pause or Resume and Cancel where the job supports them. Live, and it
     * follows its job (tracker#577, rig on 0.2.0-dev.2194: a page left open said "This job is no longer tracked" when
     * its job finished or was retried): after Retry it shows the new run ([PluginJobsCenter.followed]), and while the
     * list does not hold the job for a moment it keeps showing what it last saw. Only a job the person cleared is gone.
     */
    /** [jobId]'s own page, for a press on its flash (JobNotices): what it did, with Open, Retry and Clear. */
    fun pageOf(jobId: String, title: String): CatalogScreen = jobPage(jobId, title)

    private fun jobPage(jobId: String, title: String, artwork: String? = null): CatalogScreen {
        var lastSeen: PluginJobsCenter.Entry? = null
        return CatalogScreen(
            id = "plugin_job_page_$jobId",
            title = title,
            showRowSummaries = true,
            groups = { _ ->
                val current = PluginJobsCenter.followed(jobId)
                val entry = PluginJobsCenter.find(current)?.also { lastSeen = it }
                    ?: lastSeen?.takeIf { it.jobId == current && !PluginJobsCenter.wasCleared(current) }
                val now = System.currentTimeMillis()
                val bytes = entry?.takeIf { it.state == JobState.RUNNING && transfer(it) }?.numbers?.let {
                    dev.droidtop.library.settings.DownloadTransferBytes.knownOrNull(it.bytesDone, it.bytesTotal)
                }
                // One visual progress bar per job detail: the rich transfer
                // hero when actual bytes are known, otherwise existing status.
                val header = entry?.let {
                    if (bytes != null) {
                        PageHeader(
                            title = title,
                            byline = listOfNotNull(jobSource(it), progressLine(it, JobPace.line(it, now))).joinToString(" · "),
                            icon = jobGlyph(it),
                            imagePath = artwork,
                            downloads = DownloadsHeader(bytes, amountLine(it.numbers, speedBps = JobPace.speed(it, now) ?: it.numbers?.downloadBps)),
                        )
                    } else PageHeader(title = title, byline = jobSource(it), icon = jobGlyph(it), imagePath = artwork)
                }
                CatalogPage(
                    header = header,
                    groups = listOf(CatalogGroup(
                        id = "plugin_job_page_$jobId",
                        title = null,
                        items = jobControls(current, entry, heroProgress = bytes != null),
                    )),
                ).asGroups()
            },
            // A job is not a setting: search has nothing to find here.
            indexGroups = { emptyList() },
            live = PluginJobsCenter.entries(),
        )
    }

    /** The real configured destination, not the temporary engine directory or a guessed final filename. */
    internal fun destination(entry: PluginJobsCenter.Entry): String? {
        val args = PluginJobsCenter.argsOf(entry.jobId)
        val path = when (entry.nativeKind) {
            DownloadJobs.KIND -> args?.get("destinationPath") ?: args?.get(DownloadJobs.ARG_TARGET_PATH)
            dev.droidtop.library.stores.StoreInstallJob.KIND -> args?.get("root")
            else -> null
        }
        return path?.takeIf { it.startsWith("/") }
    }

    private fun jobControls(jobId: String, entry: PluginJobsCenter.Entry?, heroProgress: Boolean = false): List<CatalogItem> {
        if (entry == null) {
            val said = if (PluginJobsCenter.wasCleared(jobId)) "Cleared" else "Gone"
            return listOf(ActionItem(id = "plugin_job_${jobId}_gone", title = said))
        }
        if (entry.done) return finishedControls(jobId, entry)
        val unavailable = dev.droidtop.library.stores.StoreInstallJob.installUnavailableReason(entry)
        val nowMs = System.currentTimeMillis()
        val progress = progressLine(entry, JobPace.line(entry, nowMs))
        val extraStatus = entry.statusLine.takeIf { status ->
            status.isNotBlank() && !progress.equals(status, ignoreCase = true) &&
                progress.lineSequence().none { it.equals(status, ignoreCase = true) }
        }
        return buildList {
            if (!heroProgress) add(
                ActionItem(
                    id = "plugin_job_${jobId}_progress",
                    title = "Progress",
                    // The page is where the person asked: the figures are here, as well as the calm line.
                    subtitle = listOfNotNull(detailLine(entry, nowMs), extraStatus).joinToString("\n").ifEmpty { null },
                    value = progress,
                    progress = entry.fraction,
                    progressLook = lookOf(entry),
                    progressParts = partsOf(entry),
                    progressIcon = iconOf(entry),
                    progressValue = compactValue(entry),
                ),
            )
            if (heroProgress && extraStatus != null) {
                add(ActionItem(id = "plugin_job_${jobId}_status", title = extraStatus))
            }
            destination(entry)?.let { path ->
                add(ActionItem(id = "plugin_job_${jobId}_destination", title = "Destination", subtitle = path))
            }
            // A native job with no checkpoint yet pauses to a fresh start, so it may always be paused.
            // Download now on a held download, even a single file that has no Pause, puts it first in line and starts it,
            // except past the connection: it waits for that like every download, first (docs/SPEC.md 12a). On a metered
            // connection the person allows the connection, never this one download.
            val networkHold = DownloadPolicy.isNetworkHold(entry.hold)
            if (unavailable != null) {
                add(ActionItem(id = "plugin_job_${jobId}_unavailable", title = "Install unavailable", subtitle = unavailable))
            }
            if (unavailable == null && entry.hold == DownloadPolicy.WAITING_FOR_WIFI) {
                add(
                    NestedScreenItem(
                        id = "plugin_job_${jobId}_metered",
                        title = "Downloads on this connection",
                        subtitle = "Metered connection",
                        registryId = METERED_SCREEN_ID,
                    ),
                )
            }
            if (unavailable == null && (entry.hold != null ||
                    (entry.pausable && entry.resumable && (entry.paused || entry.resumePayload != null || entry.nativeKind != null)))) {
                add(
                    ActionItem(
                        id = "plugin_job_${jobId}_transfer_control",
                        title = if (entry.hold != null) "Download now" else if (entry.paused) "Resume" else "Pause",
                        subtitle = if (networkHold) "Goes first when connected" else null,
                        run = { ctx ->
                            val changed = if (entry.paused) PluginJobsCenter.resume(jobId) else PluginJobsCenter.pause(jobId)
                            if (!changed) {
                                val message = when {
                                    entry.hold != null -> "Could not start this download now."
                                    entry.paused -> "Could not resume this job."
                                    else -> "Could not pause this job."
                                }
                                dev.droidtop.library.settings.Notices.flash(message, tone = dev.droidtop.library.settings.NoticeTone.Caution, context = ctx)
                            }
                        },
                    ),
                )
            }
            // A store download that stopped (a crash left it Paused with an empty bar, mytop-project/tracker#313) can be started
            // over: Resume continues from the files on disk, Start over deletes them first, and asks.
            if (unavailable == null && entry.nativeKind == dev.droidtop.library.stores.StoreInstallJob.KIND && entry.paused) {
                add(
                    AsyncActionItem(
                        id = "plugin_job_${jobId}_restart",
                        title = "Start over",
                        confirmTitle = "Start over? The partial download is deleted.",
                        run = { ctx, _ -> if (dev.droidtop.library.stores.StoreInstallJob.restart(ctx, jobId)) "Starting over" else "Couldn't start over" },
                    ),
                )
            }
            reportItems(jobId, entry.report).forEach(::add)
            add(
                ActionItem(
                    id = "plugin_job_${jobId}_cancel",
                    // Named for what it stops, and its question's safe answer for what it keeps (the owner on the
                    // console: both buttons said "Cancel", the first meaning keep downloading).
                    title = if (dev.droidtop.pluginhost.PluginJobsCenter.isDownloadKind(entry.nativeKind)) "Cancel download" else "Cancel job",
                    confirmKeep = if (dev.droidtop.pluginhost.PluginJobsCenter.isDownloadKind(entry.nativeKind)) "Keep downloading" else "Keep it running",
                    subtitle = when (entry.nativeKind) {
                        null -> "The plugin may not stop"
                        // A store install's cancel deletes its partial files too (StoreInstallJob.discard).
                        DownloadJobs.KIND, dev.droidtop.library.stores.StoreInstallJob.KIND -> "Deletes the partial download"
                        else -> "Stops at the next game"
                    },
                    confirmTitle = if (dev.droidtop.pluginhost.PluginJobsCenter.isDownloadKind(entry.nativeKind)) "Cancel this download?" else "Cancel this job?",
                    run = { ctx ->
                        if (!PluginJobsCenter.cancel(jobId)) {
                            dev.droidtop.library.settings.Notices.flash("This job has already ended.", context = ctx)
                        }
                    },
                ),
            )
        }
    }

    /**
     * A finished job's page: how it ended, then Open (what it made), another way through when the job offered one
     * (Open thread, [PluginJobsCenter.offerInstead]), Retry (a native job, with the same arguments) and Clear, then what it did, a section per outcome, failures first (docs/SPEC.md "Jobs and their results").
     */
    private fun finishedControls(jobId: String, entry: PluginJobsCenter.Entry): List<CatalogItem> = buildList {
        add(
            ActionItem(
                id = "plugin_job_${jobId}_outcome",
                title = if (entry.state == JobState.FAILED) "Failed" else if (phaseOf(entry) == DownloadPhase.NEEDS_ATTENTION) "Needs attention" else "Finished",
                subtitle = listOfNotNull(outcome(entry), reportCounts(entry.report)).joinToString("\n"),
            ),
        )
        entry.open?.takeIf { JobOpen.available }?.let { target ->
            add(ActionItem(id = "plugin_job_${jobId}_open", title = JobOpen.label(target), run = { ctx -> JobOpen.open(ctx, target) }))
        }
        PluginJobsCenter.instead(jobId)?.let { instead ->
            add(ActionItem(id = "plugin_job_${jobId}_instead", title = instead.title, subtitle = instead.subtitle, run = { ctx -> instead.run(ctx) }))
        }
        val unavailable = dev.droidtop.library.stores.StoreInstallJob.installUnavailableReason(entry)
        if (entry.retryable && unavailable != null) {
            add(ActionItem(id = "plugin_job_${jobId}_unavailable", title = "Install unavailable", subtitle = unavailable))
        } else if (entry.retryable) {
            add(
                ActionItem(
                    id = "plugin_job_${jobId}_retry",
                    title = if (entry.state == JobState.FAILED) "Retry" else "Run again",
                    run = { ctx ->
                        if (PluginJobsCenter.retry(ctx, jobId) == null) {
                            dev.droidtop.library.settings.Notices.flash("Could not retry this job.", tone = dev.droidtop.library.settings.NoticeTone.Caution, context = ctx)
                        }
                    },
                ),
            )
        }
        add(
            ActionItem(
                id = "plugin_job_${jobId}_clear",
                title = "Clear",
                run = { PluginJobsCenter.clear(jobId) },
            ),
        )
        reportItems(jobId, entry.report).forEach(::add)
    }

    /** A report's lines, grouped by outcome with a heading row each; a line with somewhere to go opens it. */
    private fun reportItems(jobId: String, report: JobReport?): List<CatalogItem> {
        report ?: return emptyList()
        return OUTCOME_ORDER.flatMap { outcome ->
            val lines = report.items.filter { it.outcome == outcome }
            if (lines.isEmpty()) return@flatMap emptyList()
            listOf<CatalogItem>(
                ActionItem(id = "plugin_job_${jobId}_head_${outcome.name}", title = "${outcomeHeading(outcome)} (${lines.size})"),
            ) + lines.mapIndexed { index, line -> reportRow(jobId, outcome, index, line) }
        }
    }

    private fun reportRow(jobId: String, outcome: Outcome, index: Int, line: ReportItem): CatalogItem {
        val target = line.open?.takeIf { JobOpen.available }
        val id = "plugin_job_${jobId}_${outcome.name}_$index"
        return if (target == null) ActionItem(id = id, title = line.title, subtitle = line.detail)
        else ActionItem(id = id, title = line.title, subtitle = line.detail, run = { ctx -> JobOpen.open(ctx, target) })
    }
}
