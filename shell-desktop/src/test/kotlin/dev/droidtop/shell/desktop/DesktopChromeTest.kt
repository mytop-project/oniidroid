package dev.droidtop.shell.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopChromeTest {
    private val start = DesktopDestination.Start

    @Test
    fun staleHandoffCannotReplaceTheCurrentRoute() {
        val first = DesktopChromeState().open(start)
        val next = first.open(DesktopDestination.Windows)
        assertSame(next, next.handoff(first.generation, DesktopDestination.Search("old")))
        val closed = first.dismiss(first.generation)
        assertSame(closed, closed.handoff(first.generation, DesktopDestination.GamePage("old")))
    }

    @Test
    fun startsWithNothingOpen() {
        val s = DesktopChromeState()
        assertEquals(DesktopDestination.None, s.destination)
        assertFalse(s.isCurrent(s.generation))
    }

    @Test
    fun openingAnotherRouteReplacesTheCurrentOne() {
        val s = DesktopChromeState().open(start).open(DesktopDestination.Quick).open(DesktopDestination.Windows)
        assertEquals(DesktopDestination.Windows, s.destination)
        assertEquals(3L, s.generation)
    }

    @Test
    fun staleDismissDoesNotCloseReplacement() {
        val a = DesktopChromeState().open(start)
        val b = a.open(DesktopDestination.Quick)
        val after = b.dismiss(a.generation)
        assertSame(b, after)
        assertEquals(DesktopDestination.Quick, after.destination)
    }

    @Test
    fun staleDismissDoesNotCloseSameRouteReopened() {
        val first = DesktopChromeState().open(start)
        val second = first.open(start)
        assertTrue(second.generation > first.generation)
        val after = second.dismiss(first.generation)
        assertEquals(start, after.destination)
        assertTrue(after.isCurrent(second.generation))
        assertFalse(after.isCurrent(first.generation))
    }

    @Test
    fun currentDismissCloses() {
        val s = DesktopChromeState().open(DesktopDestination.Windows)
        val closed = s.dismiss(s.generation)
        assertEquals(DesktopDestination.None, closed.destination)
        // A second dismiss of the same instance changes nothing.
        assertSame(closed, closed.dismiss(s.generation))
    }

    @Test
    fun gamePageOpenedBeforeStartDismissIsRetained() {
        val startState = DesktopChromeState().open(start)
        val page = startState.handoff(startState.generation, DesktopDestination.GamePage("g1"))
        val after = page.dismiss(startState.generation)
        assertEquals(DesktopDestination.GamePage("g1"), after.destination)
    }

    @Test
    fun searchResultOpeningGamePageSurvivesOldSearchDismiss() {
        val search = DesktopChromeState().open(DesktopDestination.Search("ha"))
        val page = search.handoff(search.generation, DesktopDestination.GamePage("g2"))
        assertEquals(page, page.dismiss(search.generation))
        assertEquals(DesktopDestination.None, page.dismiss(page.generation).destination)
    }

    @Test
    fun searchCarriesItsInitialText() {
        val s = DesktopChromeState().open(DesktopDestination.Search("fire"))
        assertEquals("fire", (s.destination as DesktopDestination.Search).initialText)
        val again = s.open(DesktopDestination.Search(""))
        assertEquals("", (again.destination as DesktopDestination.Search).initialText)
    }

    @Test
    fun startHandsOffToSearchWithoutStacking() {
        val startState = DesktopChromeState().open(start)
        val search = startState.handoff(startState.generation, DesktopDestination.Search("x"))
        assertEquals(DesktopDestination.Search("x"), search.destination)
        // Start's late dismiss callback cannot close the search it handed off to.
        assertEquals(search, search.dismiss(startState.generation))
    }
}
