package dev.droidtop.library.integrations

import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.JobLook
import dev.droidtop.library.settings.NestedScreenItem
import dev.droidtop.library.settings.TextBlockItem
import dev.droidtop.pluginhost.PluginJobsCenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Downloads place's sections, rows and time-left estimate (docs/SPEC.md 7j "Places"). */
class PluginJobsScreenTest {

    private fun job(id: String, percent: Int = -1, paused: Boolean = false, done: Boolean = false, status: String = "Downloading… 12 MB of 300 MB") =
        PluginJobsCenter.Entry(
            jobId = id,
            pluginId = "droidtop",
            pluginLabel = "GOG",
            capability = null,
            title = "A game",
            startedAtMs = 0L,
            percent = percent,
            statusLine = status,
            paused = paused,
            done = done,
        )

    @Test
    fun `active and paused jobs have one row each and history is always reachable`() {
        val groups = PluginJobsScreen.groupsFor(listOf(job("a", 10), job("b", 20), job("c", 5, paused = true)), nowMs = 0L)
        assertEquals(listOf("In progress (2)", "Paused (1)", null), groups.map { it.title })
        assertEquals(listOf("plugin_job_a", "plugin_job_b", "plugin_job_c", "plugin_jobs_older"), groups.flatMap { it.items }.map { it.id })
    }

    @Test
    fun `nothing running remains truthful and History is a destination even when empty`() {
        val groups = PluginJobsScreen.groupsFor(emptyList(), nowMs = 0L)
        assertEquals(listOf("plugin_jobs_none", "plugin_jobs_older"), groups.flatMap { it.items }.map { it.id })
        val guidance = groups.first().items.single() as TextBlockItem
        assertEquals("Downloads and jobs appear here.", guidance.text)
        assertEquals("", guidance.title)
        assertTrue(groups.last().items.single() is NestedScreenItem)
    }

    @Test
    fun `a running job is one row with its progress, and a finished one says how it ended`() {
        val running = PluginJobsScreen.jobRow(job("a", 42), nowMs = 0L)
        assertTrue(running is NestedScreenItem)
        assertEquals(0.42f, running.progress!!, 0.001f)
        val unknown = PluginJobsScreen.jobRow(job("u"), nowMs = 0L)
        assertTrue(unknown.progress!! < 0f)
        val failed = job("d", 100, done = true).copy(result = dev.droidtop.pluginhost.PluginResult.failure("Steam refused"))
        val done = PluginJobsScreen.jobRow(failed, nowMs = 0L)
        assertTrue(done is NestedScreenItem)
        assertNull(done.progress)
        assertTrue(done.subtitle!!.endsWith("Steam refused"))
    }

    @Test
    fun `active held paused failure and partial outcomes stay separate from recent successes`() {
        val kind = "test_ui_transfer"
        PluginJobsCenter.registerNative(kind, download = true) { _, _, _ -> "fixture" }
        val held = job("h", 10, paused = true).copy(hold = "Waiting for Wi-Fi")
        val finished = job("f", 100, done = true).copy(nativeKind = kind, finishedAtMs = 5L)
        val failed = job("x", 100, done = true).copy(result = dev.droidtop.pluginhost.PluginResult.failure("Network failed"))
        val partial = job("p2", 100, done = true).copy(report = dev.droidtop.pluginhost.JobReport(
            listOf(dev.droidtop.pluginhost.ReportItem("A", dev.droidtop.pluginhost.Outcome.NEEDS_PICK)),
        ))
        val snapshot = listOf(job("a", 10), held, job("p", 5, paused = true), finished, failed, partial)
        val groups = PluginJobsScreen.groupsFor(snapshot, nowMs = 0L)
        assertEquals(listOf("In progress (1)", "Waiting (1)", "Paused (1)", "Needs attention (2)", "Recently completed", null), groups.map { it.title })
        val ids = groups.flatMap { it.items }.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
        assertTrue(groups.first { it.title == "Needs attention (2)" }.items.any { it.id == "plugin_job_p2" })
        assertEquals(listOf("plugin_job_f"), groups.first { it.title == "Recently completed" }.items.map { it.id })
        assertTrue(PluginJobsScreen.groupsFor(snapshot, 0L, recent = false).none { it.title == "Recently completed" })
        assertEquals(dev.droidtop.library.settings.StatusMark.ATTENTION, PluginJobsScreen.jobRow(partial, 0L).statusMark)
    }

    @Test
    fun `full Downloads landing exposes attention and recent without settings categories`() {
        val kind = "test_ui_attention_landing"
        PluginJobsCenter.registerNative(kind, download = true) { _, _, _ -> "fixture" }
        val attention = (1..3).map { job("attention_$it", 100, done = true).copy(
            result = dev.droidtop.pluginhost.PluginResult.failure("Fixture unavailable")) }
        val recent = job("recent", 100, done = true).copy(nativeKind = kind, finishedAtMs = 2L)
        val groups = PluginJobsScreen.groupsFor(attention + recent, nowMs = 0L)
        assertEquals(listOf("Needs attention (3)", "Recently completed", null), groups.map { it.title })
        assertTrue(groups.all { it.category == null })
        assertEquals(3, groups.first().items.size)
        assertEquals(1, groups.count { it.id == "plugin_jobs_history_link" })
        assertEquals(dev.droidtop.library.settings.CatalogLayout.DOWNLOADS_DASHBOARD,
            PluginJobsScreen.screen(lead = { emptyList() }, trail = { emptyList() }).layout)
    }

    @Test
    fun `picture jobs of the same part under different parents read apart in active and recent rows`() {
        val kind = "test_ui_picture_parts"
        PluginJobsCenter.registerNative(kind, download = true) { _, _, _ -> "fixture" }
        val roots = listOf("/games")
        val a = dev.droidtop.library.scraper.PluginImages.pictureTitle("Series A", null, "/games/a/Series A/Part2", roots)
        val b = dev.droidtop.library.scraper.PluginImages.pictureTitle("Series B", null, "/games/b/Series B/Part2", roots)
        val named = dev.droidtop.library.scraper.PluginImages.pictureTitle("Unidentified folder", "Series C", "/games/Part2", roots)
        val orphan = dev.droidtop.library.scraper.PluginImages.pictureTitle("Unidentified folder", null, "/games/Part2", roots)
        val active = listOf(job("a", 10).copy(title = a, nativeKind = kind), job("b", 20).copy(title = b, nativeKind = kind))
        val recent = listOf(
            job("c", 100, done = true).copy(title = named, nativeKind = kind, finishedAtMs = 2L),
            job("o", 100, done = true).copy(title = orphan, nativeKind = kind, finishedAtMs = 1L),
        )
        val groups = PluginJobsScreen.groupsFor(active + recent, nowMs = 0L)
        fun titles(group: String) = groups.first { it.title == group }.items.map { it.title }
        assertEquals(listOf("Picture: Series A · Part 2", "Picture: Series B · Part 2"), titles("In progress (2)"))
        assertEquals(listOf("Picture: Series C · Part 2", "Picture: Unidentified folder · Part 2"), titles("Recently completed"))
        assertEquals("Picture: Series C · Part 2", PluginJobsScreen.jobRow(recent[0], nowMs = 0L).title)
    }

    @Test
    fun `recent preview is bounded and background completion belongs in History`() {
        val kind = "test_ui_preview"
        PluginJobsCenter.registerNative(kind, download = true) { _, _, _ -> "fixture" }
        val finished = (1..5).map { i -> job("d$i", 100, done = true).copy(nativeKind = kind, finishedAtMs = i.toLong()) }
        val scrape = job("s", 100, done = true).copy(finishedAtMs = 6L, nativeKind = "library_scrape")
        val groups = PluginJobsScreen.groupsFor(finished + scrape, nowMs = 0L)
        assertEquals(listOf("plugin_job_d5", "plugin_job_d4", "plugin_job_d3"), groups.first { it.title == "Recently completed" }.items.map { it.id })
        assertTrue(groups.flatMap { it.items }.none { it.id == "plugin_job_s" })
    }

    @Test
    fun `a job's numbers say how far it has got`() {
        val bytes = dev.droidtop.pluginhost.JobNumbers(bytesDone = 120_000_000, bytesTotal = 300_000_000, downloadBps = 4_000_000)
        assertEquals("120 MB of 300 MB, 4 MB/s", PluginJobsScreen.amountLine(bytes))
        assertEquals("12 of 40", PluginJobsScreen.amountLine(dev.droidtop.pluginhost.JobNumbers(itemsDone = 12, itemsTotal = 40)))
        assertNull(PluginJobsScreen.amountLine(dev.droidtop.pluginhost.JobNumbers()))
        assertNull(PluginJobsScreen.amountLine(null))
        // The figures are the detail, asked for; the row's line says only where it stands (mytop-project/tracker#643).
        val running = job("a", 40, status = "Checking files").copy(numbers = bytes)
        assertEquals("Downloading", PluginJobsScreen.progressLine(running, null))
        assertEquals("About 3 min left", PluginJobsScreen.progressLine(running, "About 3 min left"))
        assertEquals("40%, 120 MB of 300 MB, 4 MB/s", PluginJobsScreen.detailLine(running, nowMs = 0L))
    }

    @Test
    fun `a report is counted failures first`() {
        val report = dev.droidtop.pluginhost.JobReport(
            listOf(
                dev.droidtop.pluginhost.ReportItem("A", dev.droidtop.pluginhost.Outcome.DONE),
                dev.droidtop.pluginhost.ReportItem("B", dev.droidtop.pluginhost.Outcome.DONE),
                dev.droidtop.pluginhost.ReportItem("C", dev.droidtop.pluginhost.Outcome.SKIPPED, "already has a cover"),
                dev.droidtop.pluginhost.ReportItem("D", dev.droidtop.pluginhost.Outcome.FAILED, "no match"),
            ),
        )
        assertEquals("1 failed, 2 done, 1 skipped", PluginJobsScreen.reportCounts(report))
        assertNull(PluginJobsScreen.reportCounts(dev.droidtop.pluginhost.JobReport()))
    }

    @Test
    fun `the value says how long is left, never a percent, and a job's own line under it`() {
        assertEquals("About 3 min left\nDownloading… 12 MB of 300 MB", PluginJobsScreen.progressLine(job("a", 42), "About 3 min left"))
        // Before there is a time to say, a job that sends no numbers says its own line.
        assertEquals("Downloading… 12 MB of 300 MB", PluginJobsScreen.progressLine(job("a", 42), null))
        assertEquals("Paused\nDownloading… 12 MB of 300 MB", PluginJobsScreen.progressLine(job("a", 42, paused = true), null))
        assertEquals("Waiting for Wi-Fi", PluginJobsScreen.progressLine(job("a", status = "Waiting for Wi-Fi"), null))
        val held = job("h", 42, paused = true, status = "Waiting for Wi-Fi").copy(hold = "Waiting for Wi-Fi")
        // A status that repeats the first line is said once (tracker#85: "Paused Paused").
        assertEquals("Waiting for Wi-Fi", PluginJobsScreen.progressLine(held, null))
        assertEquals("Paused", PluginJobsScreen.progressLine(job("p", paused = true, status = "Paused"), null))
    }

    @Test
    fun `a row leads with the job's own name, and who runs it is the second line`() {
        val running = PluginJobsScreen.jobRow(job("a", 42).copy(title = "Love and Corruption"), nowMs = 0L)
        assertEquals("Love and Corruption", running.title)
        // Where it stands, then who runs it, under the title: never a value column (mytop-project/tracker#739).
        assertTrue(running.subtitle!!.endsWith("GOG"))
        assertNull((running as NestedScreenItem).valueLabel)
        assertTrue(running.summaryShown)
        val done = PluginJobsScreen.jobRow(job("d", 100, done = true).copy(title = "Theme pack"), nowMs = 0L)
        assertEquals("Theme pack", done.title)
        // A finished job with no error is done; only an error makes it a failure.
        assertEquals("GOG · Done", done.subtitle)
        assertNull((done as NestedScreenItem).valueLabel)
    }

    @Test
    fun `a job counted in parts draws a segment per part`() {
        val parts = job("p", 40).copy(numbers = dev.droidtop.pluginhost.JobNumbers(itemsDone = 1, itemsTotal = 4))
        assertEquals(4, PluginJobsScreen.partsOf(parts))
        assertEquals(4, PluginJobsScreen.jobRow(parts, nowMs = 0L).progressParts)
        assertEquals(0, PluginJobsScreen.partsOf(job("a", 40)))
        assertEquals(0, PluginJobsScreen.partsOf(job("one", 40).copy(numbers = dev.droidtop.pluginhost.JobNumbers(itemsTotal = 1))))
    }

    @Test
    fun `a job's bar moves as it stands`() {
        assertEquals(JobLook.ACTIVE, PluginJobsScreen.lookOf(job("a", 42)))
        assertEquals(JobLook.CHECKING, PluginJobsScreen.lookOf(job("u")))
        assertEquals(JobLook.PAUSED, PluginJobsScreen.lookOf(job("p", 42, paused = true)))
        assertEquals(JobLook.QUEUED, PluginJobsScreen.lookOf(job("h", 42, paused = true).copy(hold = "Waiting for Wi-Fi")))
        assertEquals(JobLook.DONE, PluginJobsScreen.lookOf(job("d", 100, done = true)))
        val failed = job("f", 100, done = true).copy(result = dev.droidtop.pluginhost.PluginResult.failure("Steam refused"))
        assertEquals(JobLook.FAILED, PluginJobsScreen.lookOf(failed))
        // A finished row has no bar, but says how it ended by its mark.
        assertEquals(JobLook.FAILED, PluginJobsScreen.jobRow(failed, nowMs = 0L).progressLook)
    }

    @Test
    fun `a job that ran to its end with every item failed looks failed`() {
        fun report(vararg outcomes: dev.droidtop.pluginhost.Outcome) =
            dev.droidtop.pluginhost.JobReport(outcomes.mapIndexed { i, o -> dev.droidtop.pluginhost.ReportItem("game $i", o) })
        val allFailed = job("s", 100, done = true).copy(
            report = report(dev.droidtop.pluginhost.Outcome.FAILED, dev.droidtop.pluginhost.Outcome.FAILED),
        )
        assertEquals(JobLook.FAILED, PluginJobsScreen.lookOf(allFailed))
        val someDone = job("s", 100, done = true).copy(
            report = report(dev.droidtop.pluginhost.Outcome.FAILED, dev.droidtop.pluginhost.Outcome.DONE),
        )
        assertEquals(JobLook.DONE, PluginJobsScreen.lookOf(someDone))
        assertEquals(JobLook.DONE, PluginJobsScreen.lookOf(job("e", 100, done = true).copy(report = report())))
    }

    @Test
    fun `a download that sends only its bytes draws a filling bar, not a spinner`() {
        // mytop-project/tracker#877: "Droidtop still shows text, with a spinner for downloads, not a progress bar".
        val bytes = job("b").copy(numbers = dev.droidtop.pluginhost.JobNumbers(bytesDone = 120_000_000, bytesTotal = 300_000_000))
        assertEquals(JobLook.ACTIVE, PluginJobsScreen.lookOf(bytes))
        assertEquals(0.4f, PluginJobsScreen.jobRow(bytes, nowMs = 0L).progress!!, 0.001f)
        // With no total yet it is the moving track, and its line says it is downloading.
        val noTotal = job("n").copy(numbers = dev.droidtop.pluginhost.JobNumbers(bytesDone = 5_000_000))
        assertEquals(JobLook.CHECKING, PluginJobsScreen.lookOf(noTotal))
        assertEquals(-1f, PluginJobsScreen.jobRow(noTotal, nowMs = 0L).progress!!, 0.001f)
        assertEquals("Downloading", PluginJobsScreen.progressLine(noTotal, null))
    }

    @Test
    fun `a running row is an icon, its bar and a fraction, and its words stay put while it counts`() {
        // mytop-project/tracker#886: "a fraction display (downloaded over total)"; "the text constantly changes".
        val gb = 1_000_000_000L
        val bytes = job("b", 35).copy(nativeKind = "download", numbers = dev.droidtop.pluginhost.JobNumbers(bytesDone = 12 * gb / 10, bytesTotal = 34 * gb / 10))
        val row = PluginJobsScreen.jobRow(bytes, nowMs = 0L)
        assertEquals("1.2/3.4 GB", row.progressValue)
        assertEquals("GOG", row.subtitle)
        val later = PluginJobsScreen.jobRow(bytes.copy(numbers = bytes.numbers!!.copy(bytesDone = 2 * gb), statusLine = "Downloading… 2.0 GB of 3.4 GB"), nowMs = 0L)
        assertEquals(row.subtitle, later.subtitle)
        assertEquals("12/40", PluginJobsScreen.compactValue(job("i").copy(numbers = dev.droidtop.pluginhost.JobNumbers(itemsDone = 12, itemsTotal = 40))))
        val transfer = bytes.numbers!!
        assertEquals("640 MB/3.4 GB", PluginJobsScreen.compactValue(bytes.copy(numbers = transfer.copy(bytesDone = 640_000_000L))))
        assertEquals("0/3.4 GB", PluginJobsScreen.compactValue(bytes.copy(numbers = transfer.copy(bytesDone = 0L))))
        assertEquals("640 MB", PluginJobsScreen.compactValue(bytes.copy(numbers = transfer.copy(bytesDone = 640_000_000L, bytesTotal = -1L))))
        assertEquals("42%", PluginJobsScreen.compactValue(job("p", 42)))
        assertNull(PluginJobsScreen.compactValue(job("n")))
        // Standing still says why; a job with nothing to count keeps its own line.
        assertEquals("Paused · GOG", PluginJobsScreen.jobRow(job("s", 40, paused = true), nowMs = 0L).subtitle)
        assertEquals("Downloading… 12 MB of 300 MB · GOG", PluginJobsScreen.jobRow(job("n"), nowMs = 0L).subtitle)
        // Where only text fits (a game's button, a menu row), the icon's sign and the value.
        assertEquals("${PluginJobsScreen.iconSign(PluginJobsScreen.iconOf(bytes))} 1.2/3.4 GB", PluginJobsScreen.oneLine(bytes, nowMs = 0L))
        assertEquals("↓", PluginJobsScreen.iconSign(dev.droidtop.library.settings.JobIcon.DOWNLOAD))
    }

    private fun scrape(id: String, vararg items: dev.droidtop.pluginhost.ReportItem, kind: String = "library_scrape") =
        job(id, 100, done = true).copy(nativeKind = kind, finishedAtMs = 1L, report = dev.droidtop.pluginhost.JobReport(items.toList()))

    private fun pick(title: String, game: String?) = dev.droidtop.pluginhost.ReportItem(
        title, dev.droidtop.pluginhost.Outcome.NEEDS_PICK, open = game?.let { dev.droidtop.pluginhost.OpenTarget.Game(it) },
    )

    @Test
    fun `four duplicate scans give one neutral review row per game id`() {
        val scans = (1..4).map { scrape("s$it", pick("Same", "g1"), pick("Same", "g2")) }
        assertEquals(listOf("Needs attention (4)", null), PluginJobsScreen.groupsFor(scans, 0L).map { it.title })
        val reviewed = listOf(
            MetadataReviewGame("g1", "Same"), MetadataReviewGame("g2", "Same"), MetadataReviewGame("g1", "Same"),
        )
        val groups = PluginJobsScreen.groupsFor(scans, 0L, reviewed = reviewed)
        assertEquals(listOf("Review matches (2)", null), groups.map { it.title })
        val ids = groups.flatMap { it.items }.map { it.id }
        assertEquals(listOf("plugin_review_g1", "plugin_review_g2", "plugin_jobs_older"), ids)
        assertTrue(PluginJobsScreen.dashboard(scans, reviewed).inPhase(dev.droidtop.library.settings.DownloadPhase.NEEDS_ATTENTION).isEmpty())
    }

    @Test
    fun `stale resolved scans stop being attention and leave no empty review group`() {
        val groups = PluginJobsScreen.groupsFor(listOf(scrape("s", pick("Gone", "g9"))), 0L, reviewed = emptyList())
        assertEquals(listOf("plugin_jobs_none", "plugin_jobs_older"), groups.flatMap { it.items }.map { it.id })
    }

    @Test
    fun `unknown targets failures and other kinds stay attention`() {
        val other = dev.droidtop.pluginhost.ReportItem("Y", dev.droidtop.pluginhost.Outcome.NEEDS_PICK, open = dev.droidtop.pluginhost.OpenTarget.Place("downloads"))
        val failedItem = dev.droidtop.pluginhost.ReportItem("Z", dev.droidtop.pluginhost.Outcome.FAILED, open = dev.droidtop.pluginhost.OpenTarget.Game("g1"))
        val snapshot = listOf(
            scrape("unknown", pick("X", null)),
            scrape("place", other),
            scrape("failed_item", failedItem),
            scrape("failed_job", pick("A", "g1")).copy(result = dev.droidtop.pluginhost.PluginResult.failure("boom")),
            scrape("other_kind", pick("A", "g1"), kind = "other_scan"),
            scrape("settled", pick("A", "g1")),
        )
        val reviewed = listOf(MetadataReviewGame("g1", "A"))
        val groups = PluginJobsScreen.groupsFor(snapshot, 0L, reviewed = reviewed)
        assertEquals(listOf("Needs attention (5)", "Review matches (1)", null), groups.map { it.title })
        assertTrue(groups.first().items.none { it.id == "plugin_job_settled" })
    }

    @Test
    fun `history rows stay truthful without the review projection`() {
        val entry = scrape("h", pick("A", "g1"))
        val said = PluginJobsScreen.jobRow(entry, 0L).subtitle
        assertEquals(dev.droidtop.library.settings.StatusMark.ATTENTION, PluginJobsScreen.jobRow(entry, 0L).statusMark)
        assertTrue(said!!.endsWith("1 need your pick"))
        assertEquals(dev.droidtop.library.settings.DownloadPhase.FINISHED, PluginJobsScreen.phaseOf(entry, emptyList()))
        assertEquals(said, PluginJobsScreen.jobRow(entry, 0L).subtitle)
        assertEquals(dev.droidtop.pluginhost.Outcome.NEEDS_PICK, entry.report!!.items.single().outcome)
    }
    @Test
    fun `idle header has no empty transfer panel and active header has no zero counters`() {
        val idle = PluginJobsScreen.dashboardHeader(PluginJobsScreen.dashboard(emptyList()))
        assertNull(idle.downloads)
        assertEquals("No active transfers", idle.byline)
        val kind = "test_ui_review_header"
        PluginJobsCenter.registerNative(kind, download = true) { _, _, _ -> "fixture" }
        val transfer = job("transfer", 25).copy(nativeKind = kind, numbers = dev.droidtop.pluginhost.JobNumbers(bytesDone = 25, bytesTotal = 100))
        val review = scrape("scan", pick("Needs metadata", "game1"))
        val header = PluginJobsScreen.dashboardHeader(PluginJobsScreen.dashboard(listOf(transfer, review), listOf(MetadataReviewGame("game1", "Needs metadata"))))
        assertNull(header.byline)
        assertEquals(listOf(dev.droidtop.library.settings.DownloadPhase.ACTIVE), header.downloads!!.counts.map { it.phase })
        assertEquals(listOf(1), header.downloads!!.counts.map { it.count })
        assertEquals(25L, header.downloads!!.transferBytes!!.done)
    }

}
