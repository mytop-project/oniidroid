package dev.droidtop.library.consoles

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class GamelistXmlTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `file import keeps game order and interprets gamelist metadata`() {
        val gamelist = folder.newFile("gamelist.xml")
        gamelist.writeText(
            """
            <gameList>
              <folder><path>./Extras</path><name>Extras</name></folder>
              <game>
                <path> ./First.chd </path>
                <name> First &amp; Second </name>
                <desc><![CDATA[Arcade <classic>]]></desc>
                <rating>0.75</rating>
                <releasedate>19930101T000000</releasedate>
                <developer>Studio</developer>
                <publisher>Label</publisher>
                <genre>Action</genre>
                <players>1-2</players>
                <favorite>TRUE</favorite>
                <completed>true</completed>
                <image> ./media/first.png </image>
                <video>./media/first.mp4</video>
              </game>
              <game><name>Missing path</name></game>
              <game>
                <path>./Second.chd</path>
                <name>unknown</name>
                <rating>0</rating>
                <releasedate>19700101T000000</releasedate>
                <favorite>yes</favorite>
                <image> </image>
              </game>
            </gameList>
            """.trimIndent(),
        )

        val entries = GamelistXml.parse(gamelist)

        assertEquals(
            listOf(
                GamelistXml.Entry(
                    path = "./First.chd",
                    name = "First & Second",
                    description = "Arcade <classic>",
                    rating = 0.75f,
                    releaseDate = "19930101T000000",
                    developer = "Studio",
                    publisher = "Label",
                    genre = "Action",
                    players = "1-2",
                    favorite = true,
                    completed = true,
                    imagePath = "./media/first.png",
                    videoPath = "./media/first.mp4",
                ),
                GamelistXml.Entry(
                    path = "./Second.chd",
                    name = null,
                    description = null,
                    rating = null,
                    releaseDate = null,
                    developer = null,
                    publisher = null,
                    genre = null,
                    players = null,
                    favorite = false,
                    completed = false,
                    imagePath = null,
                    videoPath = null,
                ),
            ),
            entries,
        )
        assertEquals(File(folder.root, "First.chd"), GamelistXml.resolve(folder.root, entries.first().path))
    }

    @Test
    fun `non-finite ratings are ignored and a valid rating still imports`() {
        val gamelist = folder.newFile("ratings.xml")
        gamelist.writeText(
            "<gameList>" + listOf("Infinity", "1e999", "NaN", "0.75").mapIndexed { index, rating ->
                "<game><path>Game$index.chd</path><rating>$rating</rating></game>"
            }.joinToString("") + "</gameList>",
        )

        assertEquals(listOf(null, null, null, 0.75f), GamelistXml.parse(gamelist).map { it.rating })
    }

    @Test
    fun `nested extension fields cannot supply a path or replace game metadata`() {
        val gamelist = folder.newFile("extensions.xml")
        gamelist.writeText(
            """
            <gameList>
              <game><name>No ROM</name><extension><path>Wrong.chd</path></extension></game>
              <game>
                <path>Right.chd</path><name>Right game</name>
                <extension><path>Wrong.chd</path><name>Wrong game</name><game><path>Nested.chd</path></game></extension>
              </game>
              <folder><game><path>Nested folder game.chd</path></game></folder>
            </gameList>
            """.trimIndent(),
        )

        assertEquals(listOf("Right.chd" to "Right game"), GamelistXml.parse(gamelist).map { it.path to it.name })
    }

    @Test
    fun `UTF-16 gamelists preserve non-ASCII ROM paths`() {
        val gamelist = folder.newFile("utf16.xml")
        gamelist.writeText(
            """
            <?xml version="1.0" encoding="UTF-16"?>
            <gameList><game><path>./Café.chd</path><name>Café</name></game></gameList>
            """.trimIndent(),
            Charsets.UTF_16,
        )

        val game = GamelistXml.parse(gamelist).single()
        assertEquals("./Café.chd", game.path)
        assertEquals("Café", game.name)
    }

    @Test
    fun `repeated fields keep the first nonblank value and retain text within it`() {
        val gamelist = folder.newFile("repeated.xml")
        gamelist.writeText(
            "<gameList><game><path> </path><path>Rock &amp; Roll.chd</path><path>Other.chd</path>" +
                "<name>Rock <![CDATA[& Roll]]></name><name>Other</name></game></gameList>",
        )

        val game = GamelistXml.parse(gamelist).single()
        assertEquals("Rock & Roll.chd", game.path)
        assertEquals("Rock & Roll", game.name)
    }
}
