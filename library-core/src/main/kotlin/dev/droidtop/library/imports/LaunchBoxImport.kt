package dev.droidtop.library.imports

/**
 * LaunchBox's per-platform files (`Data/Platforms/<platform>.xml`), read for an import (mytop-project/tracker#724): each
 * game's file, whether it is a favourite, its play time and when it was last played. Only read, never written. A
 * small extractor of the `<Game>` blocks rather than an XML library, so it runs the same in a JVM test. Pure.
 */
object LaunchBoxImport {
    data class Game(
        val id: String,
        val title: String,
        /** The game's file as LaunchBox stores it, relative to LaunchBox's folder (`..\Games\...`) or absolute. */
        val path: String,
        val favorite: Boolean,
        val playSeconds: Long,
        /** When it was last played, as LaunchBox wrote it (ISO 8601); null if never. */
        val lastPlayed: String?,
    ) {
        /** [path] in the form the matcher takes: forward slashes, no leading `..` steps, no drive letter. */
        val matchPath: String
            get() = path.withImportSlashes().split('/').dropWhile { it == ".." || it == "." || it.matches(Regex("[A-Za-z]:")) }
                .joinToString("/")
    }

    data class MatchedGame(val game: Game, val libraryPath: String)

    data class PlaySession(val importKey: String, val startMs: Long, val endMs: Long)

    /** Resolve rows in source order. Several LaunchBox rows can refer to the same library game. */
    fun match(games: List<Game>, index: ImportPathIndex): Sequence<MatchedGame> =
        games.asSequence().mapNotNull { game -> index.find(game.matchPath)?.let { MatchedGame(game, it) } }

    /**
     * Turn a row into one session if its source key has not been imported. Record the key only after
     * the caller has written the session, so subsequent rows in the same import see the same rule.
     */
    fun playSession(game: Game, importedKeys: Set<String>, nowMs: () -> Long): PlaySession? {
        val key = game.id.ifEmpty { game.path }
        if (game.playSeconds !in 1L..(Long.MAX_VALUE / 1000L) || key in importedKeys) return null
        val durationMs = game.playSeconds * 1000L
        val end = lastPlayedMs(game) ?: nowMs()
        if (end < Long.MIN_VALUE + durationMs) return null
        return PlaySession(key, end - durationMs, end)
    }

    private const val CDATA = """<!\[CDATA\[.*?]]>"""
    private val CDATA_SECTION = Regex(CDATA, RegexOption.DOT_MATCHES_ALL)
    private val COMMENT_OR_CDATA = Regex("<!--.*?-->|$CDATA", RegexOption.DOT_MATCHES_ALL)
    private val GAME_BOUNDARY = Regex("""$CDATA|</?Game[ \t\r\n]*>""", RegexOption.DOT_MATCHES_ALL)

    private fun gameBodies(xml: String): Sequence<String> = sequence {
        var start: Int? = null
        val document = COMMENT_OR_CDATA.replace(xml) { token ->
            if (token.value.startsWith("<!--")) "" else token.value
        }
        for (boundary in GAME_BOUNDARY.findAll(document)) {
            if (boundary.value.startsWith("<![CDATA[")) continue
            if (!boundary.value.startsWith("</")) {
                // A new row after a missing closing tag must not inherit the broken row's fields.
                start = boundary.range.last + 1
            } else {
                val bodyStart = start
                if (bodyStart != null) yield(document.substring(bodyStart, boundary.range.first))
                start = null
            }
        }
    }

    fun parse(xml: String): List<Game> = gameBodies(xml).mapNotNull { body ->
        fun tag(name: String): String? {
            // Scan past standalone CDATA, and consume CDATA inside a field as a single token.
            val pattern = Regex(
                """$CDATA|<$name[ \t\r\n]*>((?:$CDATA|[^<]++|<(?!/$name[ \t\r\n]*>|!\[CDATA\[))*+)</$name[ \t\r\n]*>""",
                RegexOption.DOT_MATCHES_ALL,
            )
            val raw = pattern.findAll(body).firstNotNullOfOrNull { it.groups[1]?.value } ?: return null
            return buildString {
                var offset = 0
                for (literal in CDATA_SECTION.findAll(raw)) {
                    append(unescape(raw.substring(offset, literal.range.first)))
                    append(literal.value.removePrefix("<![CDATA[").removeSuffix("]]>"))
                    offset = literal.range.last + 1
                }
                append(unescape(raw.substring(offset)))
            }.trim()
        }
        val path = tag("ApplicationPath")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        Game(
            id = tag("ID").orEmpty(),
            title = tag("Title").orEmpty(),
            path = path,
            favorite = tag("Favorite").equals("true", ignoreCase = true),
            playSeconds = tag("PlayTime")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
            lastPlayed = tag("LastPlayedDate")?.takeIf { it.isNotEmpty() },
        )
    }.toList()

    private val XML_REFERENCE = Regex("&(lt|gt|quot|apos|amp|#[0-9]+|#x[0-9a-fA-F]+);")

    private fun unescape(text: String): String = XML_REFERENCE.replace(text) { reference ->
        when (val name = reference.groupValues[1]) {
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            "amp" -> "&"
            else -> {
                val codePoint = if (name.startsWith("#x")) name.substring(2).toIntOrNull(16)
                    else name.substring(1).toIntOrNull()
                if (codePoint == null) return@replace reference.value
                when (codePoint) {
                    9, 10, 13, in 0x20..0xD7FF, in 0xE000..0xFFFD, in 0x10000..0x10FFFF ->
                        String(Character.toChars(codePoint))
                    else -> reference.value
                }
            }
        }
    }

    /** [Game.lastPlayed] as epoch ms, or null when it is missing or not ISO 8601. Pure. */
    fun lastPlayedMs(game: Game): Long? = game.lastPlayed?.let { text ->
        runCatching { java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.LocalDateTime.parse(text).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
    }
}
