package dev.droidtop.library

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class SourceUpdateFolderNameTest {
    @Test fun `direct and nested part installs keep the part and new version`() {
        for (path in listOf("/synthetic/Series/Part_2", "/synthetic/Series/Part_2/v1.0", "/synthetic/Series - Part 2 v1.0")) {
            val previous = File(path)
            val name = SourceUpdateFolderName.forInstall("Series", "2.0", previous)
            assertNotNull(path, name)
            val placed = GameNaming.derive(File(previous.parentFile, name!!).path)
            assertEquals("Series", placed.name)
            assertEquals(2, placed.segment?.order)
            assertEquals("2.0", placed.version)
        }
    }

    @Test fun `whole game directory naming remains unchanged`() {
        assertEquals("Series v2.0", SourceUpdateFolderName.forInstall("Series", "v2.0", File("/synthetic/Series v1.0")))
    }

    @Test fun `unparseable part release is refused rather than mis-filed`() {
        assertNull(SourceUpdateFolderName.forInstall("Series", "opaque label", File("/synthetic/Series/Part_2/v1.0")))
        assertNull(SourceUpdateFolderName.forInstall("Series", null, File("/synthetic/Series/Part_2/v1.0")))
    }
}
