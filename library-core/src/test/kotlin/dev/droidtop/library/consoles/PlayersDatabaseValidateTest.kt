package dev.droidtop.library.consoles

import dev.droidtop.library.SeedAssets
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * An installed players database is validated with the parser that reads it,
 * so a document that parses as JSON but carries a row [KnownPlayers] would
 * reject is refused, instead of being written and then silently replaced by
 * the seed on every read.
 */
class PlayersDatabaseValidateTest {
    @Test
    fun `the shipped seed validates`() {
        assertTrue(PlayersDatabaseUpdater.validate(SeedAssets.read("players-database.json")) > 0)
    }

    @Test
    fun `optional compatibility metadata does not alter the launch preset`() {
        val legacy = """{"players":[{"id":"x","systemId":"psx","label":"X","pkg":"org.example.runner","argumentsTemplate":"-n org.example.runner/.Main"}]}"""
        val current = legacy.replace("\"argumentsTemplate\"", """"compatibility":{"v":1,"scope":"platform","recommended":true,"reason":"Dedicated emulator","source":"https://example.org/docs"},"argumentsTemplate"""")
        val old = KnownPlayers.parse(legacy).single()
        val newer = KnownPlayers.parse(current).single()
        assertNull(old.recommendation)
        assertEquals(old.player, newer.player)
        assertEquals("Dedicated emulator", newer.recommendation?.reason)
        assertNull(KnownPlayers.parse(current.replace("\"platform\"", "\"game\"")).single().recommendation)
    }

    @Test(expected = Exception::class)
    fun `a row without a package is refused`() {
        PlayersDatabaseUpdater.validate(
            """{"players":[{"id":"x","systemId":"psx","label":"X","argumentsTemplate":"-n a/.B"}]}""",
        )
    }

    @Test(expected = IllegalStateException::class)
    fun `an empty database is refused`() {
        PlayersDatabaseUpdater.validate("""{"players":[]}""")
    }
}
