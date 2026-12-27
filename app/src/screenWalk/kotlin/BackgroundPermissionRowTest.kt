package dev.droidtop.app

import dev.droidtop.app.settings.backgroundPermissionRows
import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.ToggleItem
import dev.droidtop.pluginhost.GrantState
import dev.droidtop.pluginhost.PluginGrants
import dev.droidtop.pluginhost.ProvidedPoint
import dev.droidtop.shell.gamepad.WalkApplication
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = WalkApplication::class, sdk = [34])
class BackgroundPermissionRowTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun schedule(every: String) = ProvidedPoint(
        point = "jobs.schedule", id = "refresh", label = "Refresh",
        extra = """{"every":"$every"}""",
    )

    @Test fun malformedScheduleIsUnavailableAndNoGrantCanBeEnabledThroughItsRow() {
        for (every in listOf("14m", "31d", "soon")) {
            val rows = backgroundPermissionRows(context, "fixture", "Fixture", listOf(schedule(every)), PluginGrants.Snapshot()) { _, _, _ ->
                error("Unavailable status must not mutate a grant")
            }
            val status = rows.single() as ActionItem
            assertTrue(status.inert)
            assertEquals("Unavailable", status.value)
        }
    }

    @Test fun explicitOldGrantCanBeDisabledButNotReenabledByAnInvalidSchedule() {
        val key = "entry:jobs.schedule/refresh"
        val changed = mutableListOf<Pair<String, GrantState>>()
        val rows = backgroundPermissionRows(
            context, "fixture", "Fixture", listOf(schedule("5m")),
            PluginGrants.Snapshot(states = mapOf(key to GrantState.GRANTED)),
        ) { _, entry, state -> changed += entry to state }
        assertTrue((rows[0] as ActionItem).inert)
        assertFalse(rows.any { it is ToggleItem })
        assertTrue(changed.isEmpty())
        (rows[1] as ActionItem).run(context)
        assertEquals(listOf(key to GrantState.DENIED), changed)
    }

    @Test fun validBoundaryAndServiceHaveNormalToggles() {
        val entries = listOf(schedule("15m"), schedule("30d").copy(id = "other"), ProvidedPoint(point = "jobs.service", id = "worker"))
        val rows = backgroundPermissionRows(context, "fixture", "Fixture", entries, PluginGrants.Snapshot()) { _, _, _ -> }
        assertEquals(3, rows.size)
        assertTrue(rows.all { it is ToggleItem })
    }
}
