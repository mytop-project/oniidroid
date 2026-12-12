package dev.droidtop.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class EdgeMarginTest {
    @Test
    fun `Off and anything not offered leave no border`() {
        assertEquals(0, EdgeMargin.percentOf(EdgeMargin.OFF))
        assertEquals(0, EdgeMargin.percentOf(null))
        assertEquals(0, EdgeMargin.percentOf("50"))
        assertEquals(4, EdgeMargin.percentOf("4"))
    }

    @Test
    fun `the border is that share of the screen's width at the sides and of its height at the top and bottom`() {
        assertEquals(0 to 0, EdgeMargin.marginPx(1920, 1080, 0))
        assertEquals(38 to 22, EdgeMargin.marginPx(1920, 1080, 2))
        assertEquals(115 to 65, EdgeMargin.marginPx(1920, 1080, 6))
    }
}
