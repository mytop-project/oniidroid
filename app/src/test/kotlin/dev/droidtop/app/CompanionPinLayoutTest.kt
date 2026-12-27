package dev.droidtop.app

import org.junit.Assert.assertEquals
import org.junit.Test

class CompanionPinLayoutTest {
    @Test fun narrowHandheldAndLargeTextKeepEnoughWidthForStatus() {
        assertEquals(2, companionPinColumns(360f, 1f))
        assertEquals(1, companionPinColumns(280f, 1f))
        assertEquals(1, companionPinColumns(360f, 1.3f))
        assertEquals(2, companionPinColumns(480f, 1.3f))
    }

    @Test fun widerScenesKeepCompactTilesWithoutExceedingFourColumns() {
        assertEquals(3, companionPinColumns(600f, 1f))
        assertEquals(4, companionPinColumns(640f, 1f))
        assertEquals(4, companionPinColumns(1920f, 1f))
        assertEquals(1, companionPinColumns(100f, 2f))
    }
}
