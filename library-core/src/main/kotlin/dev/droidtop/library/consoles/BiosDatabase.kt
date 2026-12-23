package dev.droidtop.library.consoles

import android.content.Context
import java.io.File

/**
 * Per-system BIOS requirements -- the EmuDeck-style "does this system
 * have the firmware it needs" half of droidtop's emulator setup helpers.
 * Data-driven exactly like [KnownPlayers] (docs/SPEC.md §7e2): a bundled
 * seed asset generated from Batocera's real, maintained BIOS registry
 * (batocera-systems -- the same md5/path data Batocera's own missing-bios
 * checker runs on; see droidtop-platforms/generator/from_batocera.py),
 * refreshable from the droidtop-platforms repository, with the same
 * validate-before-replace / ignore-unparseable defenses.
 *
 * File paths in the database are relative to a games root (Batocera's
 * own layout, "bios/scph5501.bin"), which matches droidtop's ES-DE-style
 * `<gamesRoot>/<system>/` ROM layout: the shared `bios` folder sits
 * beside the system folders.
 */
// BiosFileSpec, SystemBiosSpec and BiosFileStatus, the format and the check are mytop-library's :consoles
// (BiosDatabaseFile, BiosCheck; mytop-project/tracker#1002 B1). This object keeps the Android loading and refresh.
object BiosDatabase {
    private const val DB_FILE_NAME = "bios-database.json"

    @Volatile
    private var cached: Map<String, SystemBiosSpec>? = null

    /**
     * The file names (lower case, without their folder) of every BIOS image the database knows, for any system: a ROM
     * walk never makes one a game ([RomScanWalk.walk]), so a PS2 BIOS dropped beside the games is not "ps2 0230a
     * 20080220" on Home (mytop-project/tracker#665). Empty until [all] has loaded.
     */
    @Volatile
    var fileNames: Set<String> = emptySet()
        private set

    fun forSystem(context: Context, systemId: String): SystemBiosSpec? = all(context)[systemId]

    fun all(context: Context): Map<String, SystemBiosSpec> {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val updated = PlatformDatabaseSnapshot.refreshedCopy(context, DB_FILE_NAME)
                ?.let { runCatching { parse(it.readText()) }.getOrNull() }
            val loaded = updated
                ?: runCatching { parse(context.assets.open(DB_FILE_NAME).bufferedReader().use { it.readText() }) }
                    .getOrElse { emptyMap() }
            cached = loaded
            fileNames = BiosDatabaseFile.fileNames(loaded)
            return loaded
        }
    }

    fun invalidate() {
        cached = null
    }

    private fun parse(text: String): Map<String, SystemBiosSpec> = BiosDatabaseFile.parse(text)

    /**
     * Checks [spec]'s files under [gamesRoot] -- present-by-name, plus a
     * real md5 verification when the registry knows hashes (BIOS files
     * are small; hashing them is cheap and catches the classic
     * "right name, wrong dump" failure EmuDeck's own checker exists for).
     */
    fun check(gamesRoot: File, spec: SystemBiosSpec): List<BiosFileStatus> = BiosCheck.check(JavaFileConsoleFiles, gamesRoot.path, spec)

    /**
     * Refreshes the database from droidtop-platforms -- same
     * validate-before-replace atomic-write contract
     * [PlayersDatabaseUpdater] established. Returns the system count.
     */
    fun update(context: Context, url: String = PlatformDatabaseSource.urlFor(context, DB_FILE_NAME)): Int =
        install(context, PlatformDatabaseTransport.get(url))

    /** Validates [text] and only then replaces the current copy; see [dev.droidtop.library.EnginesDatabase.install]. */
    fun install(context: Context, text: String): Int {
        val count = validate(text)
        PlatformDatabaseTransport.replace(context, DB_FILE_NAME, text)
        invalidate()
        return count
    }

    /** The check [install] makes, without writing anything. Returns the entry count. */
    fun validate(text: String): Int = parse(text).size
}
