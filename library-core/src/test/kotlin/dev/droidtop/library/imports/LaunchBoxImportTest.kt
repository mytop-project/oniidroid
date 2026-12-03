package dev.droidtop.library.imports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Reading LaunchBox's platform files for an import (mytop-project/tracker#724). */
class LaunchBoxImportTest {
    private val xml = """
        <?xml version="1.0" standalone="yes"?>
        <LaunchBox>
          <Game>
            <ApplicationPath>..\Games\Super Nintendo\Chrono Trigger.sfc</ApplicationPath>
            <Favorite>true</Favorite>
            <ID>abc</ID>
            <LastPlayedDate>2024-05-01T12:00:00.0000000-04:00</LastPlayedDate>
            <PlayTime>3600</PlayTime>
            <Title>Chrono Trigger</Title>
          </Game>
          <Game>
            <ApplicationPath>D:\Roms\Tom &amp; Jerry.sfc</ApplicationPath>
            <Favorite>false</Favorite>
            <Title>Tom &amp; Jerry</Title>
          </Game>
          <Game><Title>No file</Title></Game>
        </LaunchBox>
    """.trimIndent()

    @Test
    fun `games read with their file, favourite, play time and last play`() {
        val games = LaunchBoxImport.parse(xml)
        assertEquals(2, games.size)
        assertEquals("Games/Super Nintendo/Chrono Trigger.sfc", games[0].matchPath)
        assertEquals(true, games[0].favorite)
        assertEquals(3600L, games[0].playSeconds)
        assertEquals(1714579200000L, LaunchBoxImport.lastPlayedMs(games[0]))
        assertEquals("Tom & Jerry", games[1].title)
        assertEquals("Roms/Tom & Jerry.sfc", games[1].matchPath)
        assertNull(LaunchBoxImport.lastPlayedMs(games[1]))
    }

    @Test
    fun `a LaunchBox path matches a droidtop ROM by its file name when the folders differ`() {
        val game = LaunchBoxImport.parse(xml).first()
        val match = PegasusImport.match(listOf(game.matchPath), listOf("/sd/roms/snes/Chrono Trigger.sfc"))
        assertEquals(listOf("/sd/roms/snes/Chrono Trigger.sfc"), match.ids)
    }

    @Test
    fun `blank paths are skipped and invalid optional metadata does not block later games`() {
        val games = LaunchBoxImport.parse(
            """
            <LaunchBox>
              <Game><Title>Blank path</Title><ApplicationPath>  </ApplicationPath></Game>
              <Game>
                <ID>  first  </ID>
                <Title>  &quot;Tom&quot; &amp; Jerry&apos;s &lt;game&gt;  </Title>
                <ApplicationPath>.\..\Games\Tom &amp; Jerry.sfc</ApplicationPath>
                <Favorite> TrUe </Favorite>
                <PlayTime>-1</PlayTime>
                <LastPlayedDate>not a date</LastPlayedDate>
              </Game>
              <Game>
                <ApplicationPath>D:\Roms\Second.chd</ApplicationPath>
                <Favorite>yes</Favorite>
                <PlayTime>9999999999999999999999</PlayTime>
              </Game>
            </LaunchBox>
            """.trimIndent(),
        )

        assertEquals(
            listOf(
                LaunchBoxImport.Game("first", "\"Tom\" & Jerry's <game>", ".\\..\\Games\\Tom & Jerry.sfc", true, 0L, "not a date"),
                LaunchBoxImport.Game("", "", "D:\\Roms\\Second.chd", false, 0L, null),
            ),
            games,
        )
        assertEquals(listOf("Games/Tom & Jerry.sfc", "Roms/Second.chd"), games.map { it.matchPath })
        assertNull(LaunchBoxImport.lastPlayedMs(games.first()))
    }
    @Test
    fun `matched rows retain order and history uses the source key`() {
        val first = LaunchBoxImport.Game("", "First", "roms/Game.chd", true, 2, null)
        val other = first.copy(id = "different", path = "Game.chd", playSeconds = 0)
        val missing = first.copy(path = "Missing.chd")
        val matches = LaunchBoxImport.match(
            listOf(first, missing, other, first),
            ImportPathIndex(listOf("/library/roms/Game.chd")),
        ).toList()
        assertEquals(listOf(first, other, first), matches.map { it.game })
        assertEquals(listOf("/library/roms/Game.chd"), matches.map { it.libraryPath }.distinct())
        assertEquals(
            LaunchBoxImport.PlaySession("roms/Game.chd", 3000L, 5000L),
            LaunchBoxImport.playSession(first, emptySet()) { 5000L },
        )
        assertNull(LaunchBoxImport.playSession(first, setOf(first.path)) { error("Already imported") })
        assertNull(LaunchBoxImport.playSession(other, emptySet()) { error("No play time") })
    }

    @Test
    fun `play history rejects durations or dates that underflow the start time`() {
        val game = LaunchBoxImport.Game("game", "Game", "Game.chd", true, Long.MAX_VALUE, null)
        assertNull(LaunchBoxImport.playSession(game, emptySet()) { error("Invalid duration") })
        assertNull(LaunchBoxImport.playSession(game.copy(playSeconds = 1), emptySet()) { Long.MIN_VALUE + 999 })
        assertEquals(
            LaunchBoxImport.PlaySession("game", Long.MIN_VALUE, Long.MIN_VALUE + 1000),
            LaunchBoxImport.playSession(game.copy(playSeconds = 1), emptySet()) { Long.MIN_VALUE + 1000 },
        )
    }

    @Test
    fun `a missing closing tag cannot attach a later game to the broken row`() {
        val games = LaunchBoxImport.parse(
            """
            <LaunchBox>
              <Game><ID>broken</ID><ApplicationPath>Wrong.chd</ApplicationPath><Favorite>true</Favorite>
              <Game><ID>complete</ID><ApplicationPath>Right.chd</ApplicationPath></Game>
              <Game><ID>truncated</ID><ApplicationPath>AlsoWrong.chd</ApplicationPath>
            </LaunchBox>
            """.trimIndent(),
        )

        assertEquals(listOf(LaunchBoxImport.Game("complete", "", "Right.chd", false, 0L, null)), games)
    }

    @Test
    fun `numeric XML references decode once and preserve invalid references`() {
        val game = LaunchBoxImport.parse(
            "<Game><ApplicationPath>Roms/&#67;af&#xE9;.chd</ApplicationPath>" +
                "<Title>&#x1F680; &amp;#65; &#0; &#xD800; &#x110000;</Title></Game>",
        ).single()

        assertEquals("🚀 &#65; &#0; &#xD800; &#x110000;", game.title)
        assertEquals(
            "/library/Roms/Café.chd",
            ImportPathIndex(listOf("/library/Roms/Café.chd")).find(game.matchPath),
        )
    }

    @Test
    fun `comments and CDATA cannot contribute game record boundaries`() {
        val games = LaunchBoxImport.parse(
            """
            <LaunchBox>
              <!-- <Game><ApplicationPath>Comment.chd</ApplicationPath></Game> -->
              <Game>
                <!-- <ApplicationPath>Old.chd</ApplicationPath> -->
                <Notes><![CDATA[Example: <Game></Game>]]></Notes>
                <ApplicationPath>Current.chd</ApplicationPath>
              </Game>
            </LaunchBox>
            """.trimIndent(),
        )

        assertEquals(listOf("Current.chd"), games.map { it.path })
    }

    @Test
    fun `CDATA notes cannot replace the path and CDATA fields retain literal text`() {
        val game = LaunchBoxImport.parse(
            "<Game><Notes><![CDATA[<ApplicationPath>Wrong.chd</ApplicationPath>]]></Notes>" +
                "<ApplicationPath><![CDATA[Rock & Roll.chd]]></ApplicationPath>" +
                "<Title>Rock &amp; <![CDATA[Roll &amp; </Title>]]></Title></Game>",
        ).single()

        assertEquals("Rock & Roll.chd", game.path)
        assertEquals("Rock & Roll &amp; </Title>", game.title)
    }

    @Test
    fun `whitespace before XML tag endings is accepted`() {
        val game = LaunchBoxImport.parse(
            "<Game \r\n><ApplicationPath \t>Game.chd</ApplicationPath \n>" +
                "<Favorite >true</Favorite ></Game \t>",
        ).single()

        assertEquals("Game.chd", game.path)
        assertEquals(true, game.favorite)
    }
}
