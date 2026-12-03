package dev.droidtop.library.imports

import dev.droidtop.library.consoles.GamelistXml
import org.xmlpull.v1.XmlPullParser

/** Reads gamelist fields from a configured XML pull parser, independent of file and parser setup. */
internal object GamelistXmlReader {
    fun read(parser: XmlPullParser): List<GamelistXml.Entry> {
        val entries = mutableListOf<GamelistXml.Entry>()
        var gameDepth: Int? = null
        var tag: String? = null
        val fieldText = StringBuilder()
        val fields = mutableMapOf<String, String>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            val depth = parser.depth
            when (event) {
                XmlPullParser.START_TAG -> {
                    if (gameDepth == null && depth <= 2 && parser.name == "game") {
                        gameDepth = depth
                        fields.clear()
                    } else if (gameDepth?.plus(1) == depth) {
                        tag = parser.name
                        fieldText.clear()
                    }
                }
                XmlPullParser.TEXT -> {
                    if (tag != null && gameDepth?.plus(1) == depth) fieldText.append(parser.text.orEmpty())
                }
                XmlPullParser.END_TAG -> {
                    when {
                        depth == gameDepth -> {
                            fields["path"]?.takeIf { it.isNotBlank() }?.let { entries += toEntry(it, fields) }
                            gameDepth = null
                        }
                        gameDepth?.plus(1) == depth -> {
                            // Keep the first usable value rather than joining separate elements.
                            tag?.let { field ->
                                if (field !in fields && fieldText.isNotBlank()) fields[field] = fieldText.toString()
                            }
                            tag = null
                        }
                    }
                }
            }
            event = parser.next()
        }
        return entries
    }

    private fun toEntry(path: String, fields: Map<String, String>): GamelistXml.Entry {
        fun value(key: String): String? = fields[key]?.trim()?.takeIf { it.isNotBlank() && it != "unknown" }
        val rating = value("rating")?.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }
        val releaseDate = value("releasedate")?.takeIf { !it.startsWith("19700101") }
        return GamelistXml.Entry(
            path = path.trim(),
            name = value("name"),
            description = value("desc"),
            rating = rating,
            releaseDate = releaseDate,
            developer = value("developer"),
            publisher = value("publisher"),
            genre = value("genre"),
            players = value("players"),
            favorite = value("favorite")?.equals("true", ignoreCase = true) == true,
            completed = value("completed")?.equals("true", ignoreCase = true) == true,
            imagePath = value("image"),
            videoPath = value("video"),
        )
    }
}
