package dev.droidtop.app.settings

import dev.droidtop.app.update.AppSelfUpdate
import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.CatalogLayout
import dev.droidtop.library.settings.UpdatePhase
import dev.droidtop.library.settings.WordsForTests
import dev.droidtop.library.settings.AsyncActionItem
import dev.droidtop.pluginhost.JobState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Before
import org.junit.Assert.assertFalse

/** The Updates page's one row shape, its state and its views (mytop-project/tracker#792). */
class UpdatesPageRowsTest {
    @Before fun installWords() = WordsForTests.install()
    @Test
    fun `a row's line is the version step, the size and where it comes from`() {
        assertEquals("Installed: v1.2 · Available: v1.3 · 12 MB · from OniiDroid's catalog", UpdatesPage.line("v1.2 → v1.3", 12L * 1024 * 1024, "OniiDroid's catalog"))
        assertEquals("Installed: v1.2 · Available: v1.3", UpdatesPage.line("v1.2 → v1.3", null, null))
        assertEquals("Installed: v1.2 · Available: v1.3 · from F-Droid", UpdatesPage.line("v1.2 → v1.3", 0L, " F-Droid "))
    }

    @Test
    fun `a row's state is its job's, and its press only covers the moments with no job running`() {
        // No job: offered, or starting while its press resolves where to download from.
        assertEquals(UpdatesPage.State.AVAILABLE, UpdatesPage.stateOf(null, pressed = false))
        assertEquals(UpdatesPage.State.STARTING, UpdatesPage.stateOf(null, pressed = true))
        // A job: its own state, whoever started it (Update all, the row, an automatic update).
        assertEquals(UpdatesPage.State.DOWNLOADING, UpdatesPage.stateOf(JobState.RUNNING, pressed = false))
        assertEquals(UpdatesPage.State.WAITING, UpdatesPage.stateOf(JobState.HELD, pressed = true))
        assertEquals(UpdatesPage.State.WAITING, UpdatesPage.stateOf(JobState.WAITING_FOR_NETWORK, pressed = false))
        assertEquals(UpdatesPage.State.PAUSED, UpdatesPage.stateOf(JobState.PAUSED, pressed = false))
        assertEquals(UpdatesPage.State.FAILED, UpdatesPage.stateOf(JobState.FAILED, pressed = false))
        assertEquals("Retry", UpdatesPage.State.FAILED.label)
        // Retry pressed: the new attempt, not the old failure.
        assertEquals(UpdatesPage.State.STARTING, UpdatesPage.stateOf(JobState.FAILED, pressed = true))
        // The download ended: installing while the press runs, then whatever the next read says.
        assertEquals(UpdatesPage.State.INSTALLING, UpdatesPage.stateOf(JobState.DONE, pressed = true))
        assertEquals(UpdatesPage.State.AVAILABLE, UpdatesPage.stateOf(JobState.DONE, pressed = false))
    }

    @Test
    fun `a downloading row draws its job's own percent, never a bar that only says busy once the size is known`() {
        assertEquals(0.38f, UpdatesPage.progressOf(UpdatesPage.State.DOWNLOADING, 38)!!, 0.0001f)
        assertEquals(-1f, UpdatesPage.progressOf(UpdatesPage.State.DOWNLOADING, -1)!!, 0f)
        assertEquals(-1f, UpdatesPage.progressOf(UpdatesPage.State.DOWNLOADING, 100)!!, 0f)
        assertEquals(-1f, UpdatesPage.progressOf(UpdatesPage.State.INSTALLING, 100)!!, 0f)
        assertNull(UpdatesPage.progressOf(UpdatesPage.State.WAITING, 10))
        assertNull(UpdatesPage.progressOf(UpdatesPage.State.AVAILABLE, -1))
    }

    @Test
    fun `an offered self update exposes its real action and keeps its focus key during progress`() {
        val install: suspend (android.content.Context, (String) -> Unit) -> String = { _, _ -> "Installer opened" }
        var starting = false
        val update = UpdatesPage.Update(
            kind = UpdatesPage.Kind.DROIDTOP,
            id = "updates_droidtop",
            title = "OniiDroid",
            step = "v1 → v2",
            install = install,
            running = { starting },
            selfUpdateVersion = "v2",
        )

        val offered = UpdatesPage.rowOf(update, emptyMap()) as AsyncActionItem
        assertEquals("OniiDroid", offered.title)
        assertEquals("Update", offered.value)
        assertSame(install, offered.run)

        starting = true
        val progress = UpdatesPage.rowOf(update, emptyMap()) as ActionItem
        assertEquals(offered.id, progress.id)
        assertEquals("Starting", progress.value)
        assertEquals(-1f, progress.progress!!, 0f)
        assertTrue(progress.inert)
        val previousCheck = AppSelfUpdate.checkOutcome(availableVersion = "v2")
        assertNull(UpdatesPage.updatesCheckSummary(previousCheck))
    }

    @Test
    fun `self update fallback distinguishes an unchecked feed from empty and failed checks`() {
        assertEquals("Installed: 1 · Not checked yet", UpdatesPage.selfUpdateStatusLine("1", false, null))
        assertEquals("Installed: 1 · No newer version found", UpdatesPage.selfUpdateStatusLine("1", true, null))
        assertEquals("Installed: 1 · The last check failed: Offline", UpdatesPage.selfUpdateStatusLine("1", true, "Offline"))
    }

    @Test
    fun `the shared Downloads check outcome describes availability current version or failure`() {
        assertEquals("OniiDroid 4669 is available", AppSelfUpdate.checkOutcome(availableVersion = "4669"))
        assertEquals("OniiDroid is up to date", AppSelfUpdate.checkOutcome())
        assertEquals("OniiDroid could not check: Offline", AppSelfUpdate.checkOutcome(failure = "Offline"))
    }

    @Test
    fun `the app check line is always represented in its row and source failures remain visible`() {
        val available = AppSelfUpdate.checkOutcome(availableVersion = "4669")
        val current = AppSelfUpdate.checkOutcome()
        val failed = AppSelfUpdate.checkOutcome(failure = "Offline")
        val warning = "Could not refresh one plugin catalog"
        for (outcome in listOf(available, current, failed)) {
            assertNull(UpdatesPage.updatesCheckSummary(outcome))
            assertEquals(warning, UpdatesPage.updatesCheckSummary("$outcome\n$warning"))
        }
        assertEquals("Check cancelled", UpdatesPage.updatesCheckSummary("Check cancelled"))
        assertEquals("Could not check 1 app catalog. Try again.", UpdatesPage.updatesCheckSummary(
            "$current\nCould not check 1 app catalog. Try again.",
        ))
    }

    @Test
    fun `every shell sees a single state grouped list with versions always shown`() {
        val screen = UpdatesPage.screen()
        assertEquals(CatalogLayout.LIST, screen.layout)
        assertTrue(screen.showRowSummaries)
        assertNull(screen.onStripView)
        assertEquals("Available · 2", UpdatesPage.phaseTitle(UpdatePhase.AVAILABLE, 2))
        assertEquals("In progress · 1", UpdatesPage.phaseTitle(UpdatePhase.IN_PROGRESS, 1))
        assertEquals("Needs attention · 3", UpdatesPage.phaseTitle(UpdatePhase.NEEDS_ATTENTION, 3))
        assertEquals("Current", UpdatesPage.phaseTitle(UpdatePhase.CURRENT, 1))
    }

    private fun offer(kind: UpdatesPage.Kind, id: String, key: String = "v2", canInstall: Boolean = true) =
        UpdatesPage.Update(
            kind = kind, id = id, title = id, step = "v1 → $key", offerKey = key,
            install = if (canInstall) { _, _ -> "" } else null,
        )

    @Test
    fun `only directly executable idle non launcher offers can join a batch`() {
        val ready = offer(UpdatesPage.Kind.GAMES, "ready")
        val manual = offer(UpdatesPage.Kind.GAMES, "manual", canInstall = false)
        val launcher = offer(UpdatesPage.Kind.DROIDTOP, "self")
        assertEquals(UpdatePhase.AVAILABLE, UpdatesPage.phaseOf(ready, UpdatesPage.State.AVAILABLE))
        assertTrue(UpdatesPage.batchReady(ready, UpdatesPage.State.AVAILABLE))
        assertEquals(UpdatePhase.NEEDS_ATTENTION, UpdatesPage.phaseOf(manual, UpdatesPage.State.AVAILABLE))
        assertFalse(UpdatesPage.batchReady(manual, UpdatesPage.State.AVAILABLE))
        assertFalse(UpdatesPage.batchReady(launcher, UpdatesPage.State.AVAILABLE))
        assertEquals(UpdatePhase.NEEDS_ATTENTION, UpdatesPage.phaseOf(ready, UpdatesPage.State.FAILED))
        assertFalse(UpdatesPage.batchReady(ready, UpdatesPage.State.FAILED))
        for (state in listOf(UpdatesPage.State.WAITING, UpdatesPage.State.PAUSED, UpdatesPage.State.STARTING,
            UpdatesPage.State.DOWNLOADING, UpdatesPage.State.INSTALLING)) {
            assertEquals(UpdatePhase.IN_PROGRESS, UpdatesPage.phaseOf(ready, state))
            assertFalse(UpdatesPage.batchReady(ready, state))
        }
    }

    @Test
    fun `batch revalidation never starts an offer added or changed after rendering`() {
        val a = offer(UpdatesPage.Kind.PLUGINS, "a")
        val b = offer(UpdatesPage.Kind.GAMES, "b")
        val now = listOf(offer(UpdatesPage.Kind.PLUGINS, "a", "v3"), b, offer(UpdatesPage.Kind.APPS, "c"))
        assertEquals(listOf("b"), UpdatesPage.stillOffered(listOf(a, b), now).map { it.id })
        assertEquals(listOf("a", "b"), UpdatesPage.stillOffered(listOf(a, b), listOf(a, b, b)).map { it.id })
    }

    /** A running callback that answers [answers] in order (the last one after that) and counts every read in [counter]. */
    private fun flipping(counter: IntArray, vararg answers: Boolean): () -> Boolean = {
        val answer = answers[minOf(counter[0], answers.lastIndex)]
        counter[0] += 1
        answer
    }

    @Test
    fun `a running callback that turns off after its first read still renders one inert Starting row`() {
        for (kind in listOf(UpdatesPage.Kind.GAMES, UpdatesPage.Kind.PLUGINS)) {
            val install: suspend (android.content.Context, (String) -> Unit) -> String = { _, _ -> "" }
            val counter = IntArray(1)
            val update = UpdatesPage.Update(
                kind = kind, id = "flip_off_${kind.name}", title = "Flip off", step = "v1 → v2",
                install = install, running = flipping(counter, true, false),
            )

            val entry = UpdatesPage.dashboardEntry(update, emptyMap())

            assertEquals(UpdatePhase.IN_PROGRESS, entry.phase)
            assertFalse(entry.batchReady)
            val row = entry.value as ActionItem
            assertEquals("Starting", row.value)
            assertTrue(row.inert)
            assertEquals(1, counter[0])
        }
    }

    @Test
    fun `a running callback that turns on after its first read still renders one real batch ready Update row`() {
        for (kind in listOf(UpdatesPage.Kind.GAMES, UpdatesPage.Kind.PLUGINS)) {
            val install: suspend (android.content.Context, (String) -> Unit) -> String = { _, _ -> "" }
            val counter = IntArray(1)
            val update = UpdatesPage.Update(
                kind = kind, id = "flip_on_${kind.name}", title = "Flip on", step = "v1 → v2",
                install = install, running = flipping(counter, false, true),
            )

            val entry = UpdatesPage.dashboardEntry(update, emptyMap())

            assertEquals(UpdatePhase.AVAILABLE, entry.phase)
            assertTrue(entry.batchReady)
            val row = entry.value as AsyncActionItem
            assertEquals("Update", row.value)
            assertSame(install, row.run)
            assertEquals(1, counter[0])
        }
    }

    @Test
    fun `an engine core's row opens its app, which installs it`() {
        // UI review 2026-12-11 item 24: engines.cores@1 has no install operation, so the row is never an Update.
        val row = UpdatesPage.coreRow("updates_core_x", "Ren'Py 8", "v8.2 → v8.3", "Enginehost", null, null)
        assertTrue(row is AsyncActionItem)
        assertEquals("Installed: v8.2 · Available: v8.3 · from Enginehost", row.subtitle)
        assertEquals("Open Enginehost", (row as AsyncActionItem).value)
        assertEquals("Engine cores", UpdatesPage.Kind.CORES.label)
    }
}
