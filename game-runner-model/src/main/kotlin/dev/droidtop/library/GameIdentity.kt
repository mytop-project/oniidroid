package dev.droidtop.library

/**
 * Whether two records are the same game, decided on evidence rather than on the title alone.
 *
 * [TitleKeys] folds one title into one key; two different games can share that key ("DOOM" the 1993 MS-DOS game and
 * "DOOM" the 2016 one, or a PC game and a console game with the same name), and one game can carry two keys
 * ("Doom 2 (MS-DOS)", "Doom II: Hell on Earth"). This is the second step: it reads what else each record says (a store
 * id, a platform, a year, an edition, a subtitle) and answers with a [Verdict]. Search rows, the library's same-game
 * grouping and the cross-device links should all ask here, so a merge made in one place is the merge made everywhere
 * (mytop-project/tracker#870, the false merges of #988, the missed merges of #133 and #745).
 *
 * The rule is that only [Verdict.SAME] may fold records into one row or one link. [Verdict.UNCONFIRMED] is "the titles
 * agree and nothing contradicts them, but nothing confirms them either": a screen may offer it as "might be the same
 * game" and must not merge it. Pure and platform-neutral: no Android, no I/O, so Pythia and the agent can use it.
 */
object GameIdentity {
    enum class Verdict {
        /** The same game and the same edition: share a row, a link, a save. */
        SAME,

        /** The same game in another edition (a remaster, a GOTY edition): related, but a different thing to install. */
        EDITION,

        /** The titles agree and nothing contradicts them, but a platform, a year or a subtitle is missing to confirm it. */
        UNCONFIRMED,

        /** Different games: another store id, core title, subtitle, platform or release year. */
        DIFFERENT,
    }

    /**
     * What one record says about itself. [platform] is the word the record used ("Windows", "PS2", "Android"), or null.
     * [ids] are stable ids such as `steam:220` or `gog:1207658930`; a shared id settles it, two different ids from one
     * store rule it out.
     */
    data class Subject(
        val title: String,
        val platform: String? = null,
        val year: Int? = null,
        val ids: Set<String> = emptySet(),
    )

    /** A subject read apart: the title's parts and the platform family. Exposed so callers and tests can see why. */
    data class Facts(
        /** The title folded and with its subtitle, edition words, platform tag and year taken off: `doom-2`. */
        val core: String,
        /** What follows the title's colon or spaced dash, folded: `hell-on-earth`; empty when there is none. */
        val subtitle: String,
        /** Edition words found, canonical: `remastered`, `goty`. */
        val editions: Set<String>,
        /** The platform family: `pc`, `android`, `console:ps2`, `other:...`, or null when nothing says. */
        val platform: String?,
        val year: Int?,
        val ids: Set<String>,
    )

    fun facts(subject: Subject): Facts {
        val brackets = BRACKETS.findAll(subject.title).map { (it.groupValues[1].ifEmpty { it.groupValues[2] }).trim() }.toList()
        var text = BRACKETS.replace(subject.title, " ")
        var year: Int? = null
        var platform: String? = null
        val editions = LinkedHashSet<String>()
        val unknown = ArrayList<String>()
        brackets.forEach { inside ->
            val asYear = YEAR.matchEntire(inside)?.value?.toInt()
            val asPlatform = PLATFORMS[inside.lowercase().filter { it.isLetterOrDigit() }]
            val asEdition = editionOf(inside)
            when {
                asYear != null -> year = year ?: asYear
                asPlatform != null -> platform = platform ?: asPlatform
                asEdition != null -> editions += asEdition
                inside.isNotEmpty() -> unknown += inside
            }
        }
        // Edition words that close the title or its subtitle ("DOOM Remastered", "Fable: Anniversary Edition").
        // "&" reads as "and", as StoreIdentity.fold does: "Love & Sex" and "Love and Sex" are one title.
        val parts = SPLIT.split(text.replace("&", " and ").trim(), limit = 2).map { it.trim() }
        var main = parts[0]
        var sub = parts.getOrElse(1) { "" }
        fun stripEditions(s: String): String {
            var cut = s
            while (true) {
                val m = EDITION_TAIL.find(cut) ?: break
                editions += canonicalEdition(m.groupValues[1])
                cut = cut.substring(0, m.range.first)
            }
            return cut
        }
        main = stripEditions(main)
        sub = stripEditions(sub)
        if (unknown.isNotEmpty()) sub = (sub + " " + unknown.joinToString(" ")).trim()
        return Facts(
            core = tokens(main).joinToString("-"),
            subtitle = tokens(sub, dropArticle = false).joinToString("-"),
            editions = editions,
            platform = platformOf(subject.platform) ?: platform,
            year = subject.year ?: year,
            ids = subject.ids,
        )
    }

    fun compare(a: Subject, b: Subject): Verdict = compare(facts(a), facts(b))

    fun compare(a: Facts, b: Facts): Verdict {
        // An id settles it: the same id is one game whatever it is called; another id from the same store is another game.
        if (a.ids.any { it in b.ids }) return Verdict.SAME
        val storesA = a.ids.associateBy { it.substringBefore(':') }
        if (b.ids.any { id -> storesA[id.substringBefore(':')]?.let { it != id } == true }) return Verdict.DIFFERENT

        if (a.core.isEmpty() || b.core.isEmpty() || a.core != b.core) return Verdict.DIFFERENT
        if (a.subtitle.isNotEmpty() && b.subtitle.isNotEmpty() && a.subtitle != b.subtitle) return Verdict.DIFFERENT
        if (a.platform != null && b.platform != null && a.platform != b.platform) return Verdict.DIFFERENT
        val years = a.year != null && b.year != null
        if (years && kotlin.math.abs(a.year!! - b.year!!) > 1) return Verdict.DIFFERENT
        if (a.editions != b.editions) return Verdict.EDITION

        val platformConfirmed = a.platform != null && b.platform != null
        val subtitleConfirmed = a.subtitle == b.subtitle || (years && kotlin.math.abs(a.year!! - b.year!!) <= 1)
        return if (platformConfirmed && subtitleConfirmed) Verdict.SAME else Verdict.UNCONFIRMED
    }

    /**
     * [subjects] split into rows of records that are all [Verdict.SAME] as one another, in the order they first appear.
     * A record joins a row only if it is the same as every record already in it, so two records that merely both
     * resemble a third never chain into one row. Returns the indexes into [subjects].
     */
    fun groups(subjects: List<Subject>): List<List<Int>> {
        val facts = subjects.map { facts(it) }
        val rows = ArrayList<MutableList<Int>>()
        // A row can take a record only if its first member is SAME as it, which needs the same core title or a shared
        // id, so only the rows filed under those are tried: a search over a large library stays linear, not squared.
        val byCore = HashMap<String, MutableList<Int>>()
        val byId = HashMap<String, MutableList<Int>>()
        facts.indices.forEach { i ->
            val candidates = sortedSetOf<Int>().apply {
                byCore[facts[i].core]?.let { addAll(it) }
                facts[i].ids.forEach { id -> byId[id]?.let { addAll(it) } }
            }
            val row = candidates.firstOrNull { r -> rows[r].all { compare(facts[it], facts[i]) == Verdict.SAME } }
            if (row != null) {
                rows[row] += i
            } else {
                byCore.getOrPut(facts[i].core) { mutableListOf() } += rows.size
                facts[i].ids.forEach { id -> byId.getOrPut(id) { mutableListOf() } += rows.size }
                rows += mutableListOf(i)
            }
        }
        return rows
    }

    /**
     * The platform family a word names: every PC OS and launcher is `pc`, Android is `android`, a console is
     * `console:<system>`, any other non-blank word is `other:<folded>`; null for blank or null.
     */
    fun platformOf(word: String?): String? {
        val folded = word?.lowercase()?.filter { it.isLetterOrDigit() }.orEmpty()
        if (folded.isEmpty()) return null
        return PLATFORMS[folded] ?: if (YEAR.matches(word!!.trim())) null else "other:$folded"
    }

    private fun editionOf(word: String): String? =
        EDITION_ONLY.matchEntire(word.trim())?.let { canonicalEdition(it.groupValues[1]) }

    private fun canonicalEdition(raw: String): String {
        val folded = raw.lowercase().replace(Regex("\\s+"), " ").trim()
        return when (folded) {
            "game of the year", "the game of the year", "goty" -> "goty"
            "remaster" -> "remastered"
            "collectors" -> "collector's"
            "directors" -> "director's"
            else -> folded
        }
    }

    private fun tokens(text: String, dropArticle: Boolean = true): List<String> {
        val spaced = text.replace('_', ' ')
        val latin = TitleKeys.latinSlug(spaced).split('-').filter { it.isNotEmpty() }
        var list = latin.ifEmpty { listOf(TitleKeys.compact(spaced)).filter { it.isNotEmpty() } }
        if (dropArticle && list.size > 1 && list.first() == "the") list = list.drop(1)
        // "Doom II" and "Doom 2" are one title. The first word is never read as a numeral ("I Am Alive", "X-Men"), and a bare V or X stays a letter ("Mega Man X", "Far Cry V" would otherwise equal "Mega Man 10").
        return list.mapIndexed { i, token -> if (i > 0) ROMAN[token] ?: token else token }
    }

    private val BRACKETS = Regex("\\(([^)]*)\\)|\\[([^\\]]*)]")
    private val YEAR = Regex("(?:19|20)\\d\\d")
    private val SPLIT = Regex("\\s*(?::|\\s[-\\u2013\\u2014]\\s)\\s*")
    private const val EDITION_WORDS =
        "(game of the year|the game of the year|goty|remastered|remaster|definitive|deluxe|anniversary|hd|" +
            "(?:gold|special|complete|premium|digital|enhanced|ultimate|collector's|collectors|director's|directors)" +
            "(?: edition| cut| collection)|(?:remastered|definitive|deluxe|anniversary|goty)(?: edition| cut| collection))"
    private val EDITION_TAIL = Regex("[\\s,\\-]*\\b$EDITION_WORDS\\s*$", RegexOption.IGNORE_CASE)
    private val EDITION_ONLY = Regex(EDITION_WORDS, RegexOption.IGNORE_CASE)

    private val ROMAN = mapOf(
        "ii" to "2", "iii" to "3", "iv" to "4", "vi" to "6", "vii" to "7", "viii" to "8", "ix" to "9", "xi" to "11", "xii" to "12", "xiii" to "13", "xiv" to "14", "xv" to "15",
    )

    private val PLATFORMS: Map<String, String> = buildMap {
        listOf(
            "pc", "windows", "win", "win32", "win64", "windows7", "windows10", "windowspc", "pcwindows", "msdos", "dos", "linux", "mac", "macos", "osx",
            "steam", "gog", "epic", "epicgames", "itch", "itchio",
        ).forEach { put(it, "pc") }
        listOf("android", "apk").forEach { put(it, "android") }
        mapOf(
            "ps1" to listOf("ps1", "psx", "playstation", "playstation1", "psone"),
            "ps2" to listOf("ps2", "playstation2"), "ps3" to listOf("ps3", "playstation3"),
            "ps4" to listOf("ps4", "playstation4"), "ps5" to listOf("ps5", "playstation5"),
            "psp" to listOf("psp", "playstationportable"), "vita" to listOf("vita", "psvita", "playstationvita"),
            "xbox" to listOf("xbox", "xboxoriginal"), "xbox360" to listOf("xbox360", "x360"),
            "xboxone" to listOf("xboxone", "xone"), "switch" to listOf("switch", "nintendoswitch", "nsw"),
            "wii" to listOf("wii"), "wiiu" to listOf("wiiu"), "gamecube" to listOf("gamecube", "gc", "ngc"),
            "3ds" to listOf("3ds", "nintendo3ds"), "nds" to listOf("nds", "ds", "nintendods"),
            "gba" to listOf("gba", "gameboyadvance"), "gbc" to listOf("gbc", "gameboycolor"),
            "gb" to listOf("gb", "gameboy"), "nes" to listOf("nes", "famicom"), "snes" to listOf("snes", "superfamicom", "supernintendo"),
            "n64" to listOf("n64", "nintendo64"), "genesis" to listOf("genesis", "megadrive", "segagenesis"),
            "saturn" to listOf("saturn", "segasaturn"), "dreamcast" to listOf("dreamcast", "dc", "segadreamcast"),
        ).forEach { (system, names) -> names.forEach { put(it, "console:$system") } }
    }
}
