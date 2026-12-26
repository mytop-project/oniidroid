package dev.droidtop.app.settings

import dev.droidtop.library.SourceKey
import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.AsyncActionItem
import dev.droidtop.library.settings.NestedScreenItem
import dev.droidtop.shell.gamepad.pc.SourceRecordScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import dev.droidtop.library.settings.WordsForTests

/**
 * A folder game's update row shows the update in place (docs/SPEC.md 7g, "Facets in place"; mytop-project/tracker#639): on
 * the console its A opened the game's page and Android fell to the Standard launcher. The row is a nested screen, so A
 * pushes the update's own screen wherever Updates is drawn and has nothing of its own to run: no activity can start.
 */
class UpdateRowInPlaceTest {
    // The rows read words(R.string.x); a plain JVM test reads them from the modules' strings.xml (mytop-project/tracker#177).
    @Before
    fun installWords() = WordsForTests.install()

    // Built after installWords: a property initializer runs before @Before.
    private val rowItem by lazy {
        UpdatesPage.sourceUpdateRow(
            library = { error("the library is asked for only when the update's screen is opened") },
            entryId = "/games/Example Game 0.37",
            title = "Example Game",
            step = "v0.37 → v0.38",
            offeredVersion = "0.38",
            sourceKey = SourceKey("example-source", "42"),
            sourceLabel = "Example source",
            sourceAvailable = true,
        )
    }

    @Test
    fun `A on a game's update row pushes the update's own screen and runs nothing`() {
        val row = rowItem
        assertTrue(row is NestedScreenItem)
        assertFalse(row is ActionItem || row is AsyncActionItem)
        val screen = (row as NestedScreenItem).resolve()
        assertEquals(SourceRecordScreen.ID, screen?.id)
        assertEquals(null, row.registryId)
    }

    @Test
    fun `a missing source is identified before opening it, without promising downloads`() {
        val row = UpdatesPage.sourceUpdateRow(
            library = { error("deferred") }, entryId = "/fixture/game", title = "Example game",
            step = "v0.37 → v0.38", offeredVersion = "0.38",
            sourceKey = SourceKey("example-source", "42"), sourceLabel = "example-source", sourceAvailable = false,
        ) as NestedScreenItem
        assertTrue(row.subtitle!!.contains("from example-source"))
        assertTrue(row.subtitle!!.contains("The linked source is unavailable"))
        assertTrue(row.resolve()?.id == SourceRecordScreen.ID)
    }

    @Test
    fun `an opaque release label stays reviewable without claiming it is newer`() {
        val row = UpdatesPage.sourceUpdateRow(
            library = { error("deferred") }, entryId = "/fixture/game", title = "Example game",
            step = "v0.5 → Studio Edition", offeredVersion = "Studio Edition",
            sourceKey = SourceKey("example-source", "42"), sourceLabel = "Example source", sourceAvailable = true,
            unordered = true,
        ) as NestedScreenItem
        assertTrue(row.subtitle!!.startsWith("Installed: v0.5 · Reported: Studio Edition"))
        assertTrue(row.subtitle!!.contains("Version order is unknown"))
        assertFalse(row.subtitle!!.contains("Available:"))
    }

    @Test
    fun `the row says both versions, installed first, in the one row line`() {
        val row = rowItem
        val nested = row as NestedScreenItem
        assertEquals("Installed: v0.37 · Available: v0.38 · from Example source", nested.subtitle)
        assertFalse(nested.subtitle!!.contains("Choose a download"))
        assertTrue(nested.summaryShown)
        // The value column's line; the label needs no context, but a JVM test has no Android to give it one.
        assertTrue(nested.valueLabel != null)
    }
}
