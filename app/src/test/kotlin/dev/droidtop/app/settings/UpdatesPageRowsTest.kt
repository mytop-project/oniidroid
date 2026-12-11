package dev.droidtop.app.settings

import dev.droidtop.app.update.AppSelfUpdate
import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.AsyncActionItem
import dev.droidtop.pluginhost.JobState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Updates page's one row shape, its state and its views (mytop-project/tracker#792). */
class UpdatesPageRowsTest {
    @Test
    fun `a row's line is the version step, the size and where it comes from`() {
        assertEquals("v1.2 → v1.3 · 12 MB · from OniiDroid's catalog", UpdatesPage.line("v1.2 → v1.3", 12L * 1024 * 1024, "OniiDroid's catalog"))
        assertEquals("v1.2 → v1.3", UpdatesPage.line("v1.2 → v1.3", null, null))
        assertEquals("v1.2 → v1.3 · from F-Droid", UpdatesPage.line("v1.2 → v1.3", 0L, " F-Droid "))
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
        assertEquals("Failed · Retry", UpdatesPage.State.FAILED.label)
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
        assertNull(UpdatesPage.updatesCheckSummary(previousCheck, displayedVersion = update.selfUpdateVersion))
    }

    @Test
    fun `self update fallback distinguishes an unchecked feed from empty and failed checks`() {
        assertEquals("v1 · Not checked yet", UpdatesPage.selfUpdateStatusLine("1", false, null))
        assertEquals("v1 · No newer version found", UpdatesPage.selfUpdateStatusLine("1", true, null))
        assertEquals("v1 · The last check failed: Offline", UpdatesPage.selfUpdateStatusLine("1", true, "Offline"))
    }

    @Test
    fun `the shared Downloads check outcome describes availability current version or failure`() {
        assertEquals("OniiDroid 4669 is available", AppSelfUpdate.checkOutcome(availableVersion = "4669"))
        assertEquals("OniiDroid is up to date", AppSelfUpdate.checkOutcome())
        assertEquals("OniiDroid could not check: Offline", AppSelfUpdate.checkOutcome(failure = "Offline"))
    }

    @Test
    fun `Updates hides only the availability line for the matching displayed version`() {
        val available = AppSelfUpdate.checkOutcome(availableVersion = "4669")
        val current = AppSelfUpdate.checkOutcome()
        val failed = AppSelfUpdate.checkOutcome(failure = "Offline")
        val warning = "Could not refresh one plugin catalog"

        assertNull(UpdatesPage.updatesCheckSummary(available, displayedVersion = "4669"))
        assertEquals(warning, UpdatesPage.updatesCheckSummary("$available\n$warning", displayedVersion = "4669"))
        assertEquals(available, UpdatesPage.updatesCheckSummary(available, displayedVersion = null))
        assertEquals(available, UpdatesPage.updatesCheckSummary(available, displayedVersion = "4670"))
        assertEquals(current, UpdatesPage.updatesCheckSummary(current, displayedVersion = "4669"))
        assertEquals(failed, UpdatesPage.updatesCheckSummary(failed, displayedVersion = "4669"))
    }

    @Test
    fun `the views are All, then each kind with updates, each with its count`() {
        val titles = UpdatesPage.viewTitles(mapOf(UpdatesPage.Kind.PLUGINS to 3, UpdatesPage.Kind.GAMES to 1)).map { it.second }
        assertEquals(listOf("All · 4", "Plugins · 3", "Games · 1"), titles)
        assertEquals(listOf("All · 0"), UpdatesPage.viewTitles(emptyMap()).map { it.second })
        assertEquals(
            listOf("All · 2", "Plugins · 1"),
            UpdatesPage.viewTitles(mapOf(UpdatesPage.Kind.DROIDTOP to 1, UpdatesPage.Kind.PLUGINS to 1)).map { it.second },
        )
    }

    @Test
    fun `Update all takes the open view's rows only, and says which`() {
        // UI review 2026-12-11 item 9: Update all on Games also updated plugins.
        fun update(kind: UpdatesPage.Kind, id: String) = UpdatesPage.Update(kind = kind, id = id, title = id, step = "v1 → v2", install = { _, _ -> "" })
        val rows = listOf(update(UpdatesPage.Kind.PLUGINS, "p"), update(UpdatesPage.Kind.GAMES, "g"), update(UpdatesPage.Kind.APPS, "a"))
        assertEquals(listOf("g"), UpdatesPage.updateAllTakes(rows, UpdatesPage.Kind.GAMES).map { it.id })
        assertEquals(listOf("p", "g", "a"), UpdatesPage.updateAllTakes(rows, null).map { it.id })
        assertEquals("Update all", UpdatesPage.updateAllLabel(null))
        assertEquals("Update all games", UpdatesPage.updateAllLabel(UpdatesPage.Kind.GAMES))
        // The renderer names a view by its group's id; an id the page did not draw is All.
        UpdatesPage.Kind.entries.forEach { assertEquals(it, UpdatesPage.kindOfView(UpdatesPage.viewId(it))) }
        assertNull(UpdatesPage.kindOfView(UpdatesPage.viewId(null)))
        assertNull(UpdatesPage.kindOfView("something_else"))
    }

    @Test
    fun `an engine core's row opens its app, which installs it`() {
        // UI review 2026-12-11 item 24: engines.cores@1 has no install operation, so the row is never an Update.
        val row = UpdatesPage.coreRow("updates_core_x", "Ren'Py 8", "v8.2 → v8.3", "Enginehost", null, null)
        assertTrue(row is AsyncActionItem)
        assertEquals("v8.2 → v8.3 · from Enginehost", row.subtitle)
        assertEquals("Open Enginehost", (row as AsyncActionItem).value)
        assertEquals("Engine cores", UpdatesPage.Kind.CORES.label)
    }
}
