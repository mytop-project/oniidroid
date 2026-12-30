package dev.droidtop.library.scraper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A plugin's cover (docs/plugin-api.md 3 A3): fetched by droidtop, only from the plugin's sites, only a picture. */
class PluginImagesTest {
    private val f95 = listOf("f95zone.to", "attachments.f95zone.to", "api.f95checker.dev")

    @Test
    fun `a cover comes over https from one of the plugin's own sites only`() {
        assertTrue(PluginImages.allowed("https://attachments.f95zone.to/2024/01/cover.png", f95))
        assertFalse(PluginImages.allowed("http://attachments.f95zone.to/2024/01/cover.png", f95))
        assertFalse(PluginImages.allowed("https://images.example/cover.png", f95))
        assertFalse(PluginImages.allowed("https://evil.attachments.f95zone.to.example/cover.png", f95))
        assertTrue(PluginImages.allowed("https://cdn.example.org/a.jpg", listOf("*.example.org")))
    }

    @Test
    fun `only a png, jpeg, webp or gif is kept`() {
        assertEquals("png", PluginImages.kindOf(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10)))
        assertEquals("jpeg", PluginImages.kindOf(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals("webp", PluginImages.kindOf("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("gif", PluginImages.kindOf("GIF89a".toByteArray()))
        assertNull(PluginImages.kindOf("<html><body>Just a moment".toByteArray()))
        assertNull(PluginImages.kindOf(ByteArray(0)))
    }

    private val roots = listOf("/games")

    private fun title(path: String?, entryTitle: String, gameName: String? = null, roots: List<String> = this.roots) =
        PluginImages.pictureTitle(entryTitle, gameName, path, roots)

    @Test
    fun `a part's picture job names its game and its part from the entry, not the media file`() {
        assertEquals("Picture: Series A · Part 2", title("/games/Series A/Part2", "Series A"))
        assertEquals("Picture: Series A · Part 2", title("/games/Series A/Part_02", "Series A"))
        assertEquals("Picture: Series A · Part 2", title("/games/Series A - Part 2 - PC", "Series A"))
        assertEquals("Picture: Series · Chapter 3", title("/games/Series/Chapter_3/v1.2/windows", "Series"))
        assertEquals("Picture: Series · Episode 4", title("/games/Series/Episode 4", "Series"))
    }

    @Test
    fun `the same Part2 under different parents reads differently`() {
        assertEquals("Picture: Series A · Part 2", title("/games/a/Series A/Part2", "Series A"))
        assertEquals("Picture: Series B · Part 2", title("/games/b/Series B/Part2", "Series B"))
    }

    @Test
    fun `a parent the person gave is used, and an orphan marker is never given a guessed parent`() {
        assertEquals("Picture: Series A · Part 2", title("/games/Part2", "Unidentified folder", gameName = "Series A"))
        assertEquals("Picture: Unidentified folder · Part 2", title("/games/Part2", "Unidentified folder"))
        // The override wins over what the folders say.
        assertEquals("Picture: My Name · Part 2", title("/games/Series A/Part2", "Series A", gameName = "My Name"))
    }

    @Test
    fun `a folder outside every root has no invented ancestor`() {
        assertEquals("Picture: Unidentified folder · Part 2", title("/other/Series A/Part2", "Unidentified folder"))
        assertEquals("Picture: Series A · Part 2", title("/other/Series A/Part2", "Series A"))
        assertEquals("Picture: Unidentified folder · Part 2", title("/games/Part2", "Unidentified folder", roots = emptyList()))
    }

    @Test
    fun `ordinary titles and store rows keep the entry's title`() {
        assertEquals("Picture: Series A 2", title("/games/Series A 2", "Series A 2"))
        assertEquals("Picture: Counterpart 2", title("/games/Counterpart 2", "Counterpart 2"))
        assertEquals("Picture: Hades", title(null, "Hades"))
        assertEquals("Picture: My Hades", title(null, "Hades", gameName = "My Hades"))
    }

    @Test
    fun `what the engine fetched is moved into place only when it is a picture`() {
        val dir = java.nio.file.Files.createTempDirectory("plugin-images").toFile()
        val fetched = java.io.File(dir, "downloads/art_1.img").apply { parentFile.mkdirs(); writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)) }
        val destination = java.io.File(dir, "media/covers/Game.jpg")
        PluginImages.place(fetched, destination)
        assertTrue(destination.isFile)
        assertFalse(fetched.exists())
        val page = java.io.File(dir, "downloads/art_2.img").apply { writeText("<html>Just a moment</html>") }
        val other = java.io.File(dir, "media/covers/Other.jpg")
        try {
            PluginImages.place(page, other)
            org.junit.Assert.fail("a page is not a picture")
        } catch (e: java.io.IOException) {
            assertEquals("not a picture OniiDroid shows", e.message)
        }
        assertFalse(other.exists())
    }
}
