package dev.droidtop.app

import dev.windowcast.WindowInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteChoicesTest {
    private fun window(id: Long, title: String, kind: String = "normal", width: Int = 800) =
        WindowInfo(id, title, "app$id", width, 600, false, "", kind = kind)

    @Test
    fun wholeScreensComeFirstAndPartsOfAWindowAreLeftOut() {
        val list = listOf(
            window(1, "Editor"),
            window(2, "Save as", kind = "dialog"),
            window(3, "", kind = "display"),
            window(4, "Menu", kind = "menu"),
            window(5, "Tooltip", kind = "popup"),
            window(6, "Hidden", width = 0),
        )
        assertEquals(listOf(3L, 1L), RemoteChoices.offered(list).map { it.id })
    }

    @Test
    fun oneScreenIsTheWholeDesktopAndSeveralAreNamed() {
        val one = RemoteChoices.offered(listOf(window(1, "DP-1", kind = "display"), window(2, "Editor")))
        assertEquals(listOf("Whole desktop", "Editor"), one.map { RemoteChoices.label(it, one) })
        val two = RemoteChoices.offered(listOf(window(1, "DP-1", kind = "display"), window(2, "", kind = "display")))
        assertEquals(listOf("Whole desktop: DP-1", "Whole desktop: Screen 2"), two.map { RemoteChoices.label(it, two) })
    }

    @Test
    fun aWindowWithNoTitleShowsItsProgram() {
        val list = RemoteChoices.offered(listOf(window(7, "")))
        assertEquals("app7", RemoteChoices.label(list.single(), list))
    }
}
