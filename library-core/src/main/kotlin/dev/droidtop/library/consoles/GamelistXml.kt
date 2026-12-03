package dev.droidtop.library.consoles

import android.util.Xml
import dev.droidtop.library.imports.GamelistXmlReader
import java.io.File
import org.xmlpull.v1.XmlPullParser

/**
 * gamelist.xml reader -- the de-facto interchange format every
 * third-party scraper in this ecosystem writes (Skraper, Skyscraper,
 * ARRM, EmulationStation family, ES-DE itself), and the concrete first
 * half of docs/SPEC.md §7b's ES-DE data-level sync (directed
 * 2026-08-31: offload scraping to any external tool the user likes;
 * droidtop ingests its output instead of owning credentials).
 *
 * Field set transcribed from real ES-DE's MetaData.cpp GAME_METADATA
 * table (name/desc/rating/releasedate/developer/publisher/genre/
 * players/favorite/completed), plus the classic EmulationStation
 * media tags (`image`/`video`/`marquee`) ES-DE itself no longer writes
 * but every external scraper still does. `<path>` is relative to the
 * gamelist's own directory (GamelistFileParser.cpp resolves against the
 * system's start path). ES-DE's own "unset" defaults ("unknown", rating
 * 0, the 1970 epoch date) are treated as absent, not imported as data.
 */
object GamelistXml {

    data class Entry(
        val path: String,
        val name: String?,
        val description: String?,
        val rating: Float?,
        val releaseDate: String?,
        val developer: String?,
        val publisher: String?,
        val genre: String?,
        val players: String?,
        val favorite: Boolean,
        val completed: Boolean,
        val imagePath: String?,
        val videoPath: String?,
    )

    fun fileFor(systemFolder: File): File = File(systemFolder, "gamelist.xml")

    fun parse(gamelist: File): List<Entry> = gamelist.inputStream().buffered().use { input ->
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(input, null)
        }
        GamelistXmlReader.read(parser)
    }

    /** Resolves a gamelist-relative path (`./Game.chd`, `media/x.png`) against the gamelist's directory. */
    fun resolve(systemFolder: File, raw: String): File {
        val cleaned = raw.trim().removePrefix("./")
        val candidate = File(cleaned)
        return if (candidate.isAbsolute) candidate else File(systemFolder, cleaned)
    }
}
