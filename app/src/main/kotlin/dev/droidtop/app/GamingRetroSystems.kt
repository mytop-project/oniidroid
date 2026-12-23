package dev.droidtop.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.droidtop.app.settings.EmulatorsCatalog
import dev.droidtop.lib.ui.contract.Answer
import dev.droidtop.library.GamesRoots
import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.consoles.BiosDatabase
import dev.droidtop.library.consoles.ConsoleSystemsRepository
import dev.droidtop.library.consoles.KnownPlayers
import dev.droidtop.library.consoles.PlatformsDatabase
import dev.droidtop.library.consoles.PlayerOverridePrefs
import dev.droidtop.library.consoles.loadSystemEmulators
import dev.droidtop.library.scraper.LibraryScrapeJob
import dev.droidtop.library.scraper.isPcOrEngineGame
import dev.droidtop.shell.gamepad.host.GamingBios
import dev.droidtop.shell.gamepad.host.GamingBiosFile
import dev.droidtop.shell.gamepad.host.GamingBiosFolder
import dev.droidtop.shell.gamepad.host.GamingBiosState
import dev.droidtop.shell.gamepad.host.GamingEmulator
import dev.droidtop.shell.gamepad.host.GamingEmulators
import dev.droidtop.shell.gamepad.host.GamingRetroLaunchProblem
import dev.droidtop.shell.gamepad.host.GamingRetroScraper
import dev.droidtop.shell.gamepad.host.GamingRomFolder
import dev.droidtop.shell.gamepad.host.GamingRomFolders
import dev.droidtop.shell.gamepad.host.GamingSystemBios
import dev.droidtop.shell.gamepad.host.GamingSystemEmulators
import dev.droidtop.shell.gamepad.host.GamingSystems
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * OniiDroid's answers to mytop-ui's Retro Games contract (API.md "Retro Games", mytop-project/tracker#1002 Design B
 * step B5), from library-core and mytop-library's `:consoles`: the same rules, preferences and jobs OniiDroid's own
 * Retro Games screens and Settings > Console systems use, so a choice made on either side is the same choice.
 *
 * Not drawn yet: OniiDroid's Retro Games stays on its ES-DE themed screens in mytop-ui `gaming-ui` until the shared
 * screen can draw ES-DE themes; this is what the shell hands the shared screen then. [gamesById] answers the library's
 * games by id (the scraper's collection case), [openFolders] opens Game sources.
 */
internal class OniiDroidRetroSystems(
    private val context: Context,
    private val gamesById: () -> Map<String, LibraryEntry>,
    private val openFolders: () -> Unit,
) : GamingSystems {
    /** OniiDroid's one tab rule (gaming-ui `onPcGamesTab`): a game is Retro unless it is a PC, engine or Windows game. */
    override fun isRetro(entry: LibraryEntry): Boolean {
        val system = entry.systemId ?: return false
        return !entry.isPcOrEngineGame && system != PC_SYSTEM && system != WINDOWS_SYSTEM
    }

    override fun systemName(systemId: String): String = PlatformsDatabase.displayNameOrNull(systemId) ?: systemId

    override val emulators: GamingEmulators = object : GamingEmulators {
        override suspend fun forSystem(systemId: String): GamingSystemEmulators? {
            val loaded = loadSystemEmulators(context, systemId) ?: return null
            val own = withContext(Dispatchers.IO) { PlayerOverridePrefs.get(context, systemId) }
            val chosen = loaded.withoutGameChoice?.player
            val installed = loaded.candidates.map { player ->
                GamingEmulator(player.id, player.name, installed = true, isDefault = player.id == chosen?.id && own == null)
            }
            val installedPackages = loaded.candidates.map { it.packageName }.toSet()
            val known = withContext(Dispatchers.IO) { KnownPlayers.forSystem(context, systemId) }
                .filter { it.pkg !in installedPackages }
                .distinctBy { it.pkg }
                .map { GamingEmulator(it.id, it.label, installed = false, installHint = "Install ${it.label}") }
            return GamingSystemEmulators(
                systemId = systemId,
                chosen = chosen?.id,
                chosenByPerson = own != null && own == chosen?.id,
                ready = chosen != null,
                choices = installed + known,
            )
        }

        // Through Settings > Console systems' own Emulator row, so plugins hear of the choice the same way.
        override suspend fun choose(systemId: String, emulatorId: String?): Answer = withContext(Dispatchers.IO) {
            val system = ConsoleSystemsRepository.allSystems(context).firstOrNull { it.id == systemId }
                ?: return@withContext Answer.Unavailable("OniiDroid doesn't know this system.")
            val item = EmulatorsCatalog.systemPlayerChoiceItem(context, system)
            if (emulatorId != null && item.options.none { it.value == emulatorId }) {
                return@withContext Answer.Unavailable("Install it first, then choose it here.")
            }
            item.onSelect(context, emulatorId.orEmpty())
            Answer.Ok()
        }
    }

    override val bios: GamingBios = object : GamingBios {
        override suspend fun forSystem(systemId: String): GamingSystemBios? = withContext(Dispatchers.IO) {
            val spec = BiosDatabase.forSystem(context, systemId) ?: return@withContext null
            if (spec.files.isEmpty()) return@withContext null
            val roots = GamesRoots.current(context)
            // A file counts as there when any game folder has it, and wrong only when every copy found is wrong, as
            // Home's BIOS notice counts it.
            val byFile = roots.flatMap { root -> BiosDatabase.check(root, spec).map { root to it } }.groupBy { it.second.spec.file }
            val files = spec.files.map { file ->
                val found = byFile[file.file].orEmpty().filter { it.second.present }
                val good = found.firstOrNull { it.second.md5Ok != false }
                when {
                    found.isEmpty() -> GamingBiosFile(file.file, GamingBiosState.MISSING)
                    good == null -> GamingBiosFile(file.file, GamingBiosState.WRONG_CHECKSUM, found.first().first.path)
                    good.second.md5Ok == null -> GamingBiosFile(file.file, GamingBiosState.UNCHECKED, good.first.path)
                    else -> GamingBiosFile(file.file, GamingBiosState.OK, good.first.path)
                }
            }
            GamingSystemBios(systemId, spec.name, ready = files.none { it.state == GamingBiosState.MISSING || it.state == GamingBiosState.WRONG_CHECKSUM }, files = files)
        }

        override suspend fun searchFolders(): List<GamingBiosFolder> = withContext(Dispatchers.IO) {
            GamesRoots.current(context).map { GamingBiosFolder(it.path, it.isDirectory) }
        }
    }

    override val scraper: GamingRetroScraper = object : GamingRetroScraper {
        override suspend fun scrapeSystem(systemId: String): Answer = start(listOf(systemId))

        // A collection's ROMs are got system by system: the scrape job walks a system's folders.
        override suspend fun scrapeGames(ids: List<String>): Answer {
            val games = gamesById()
            return start(ids.mapNotNull { games[it]?.systemId }.distinct())
        }

        private fun start(systemIds: List<String>): Answer {
            if (systemIds.isEmpty()) return Answer.Unavailable("Nothing here to get artwork for.")
            val started = systemIds.mapNotNull { id -> LibraryScrapeJob.start(context, "Scrape ${systemName(id)}", systemId = id) }
            return if (started.isEmpty()) {
                Answer.Unavailable("Scraping isn't available.")
            } else {
                Answer.Ok()
            }
        }
    }

    override val romFolders: GamingRomFolders = object : GamingRomFolders {
        override suspend fun folders(): List<GamingRomFolder> = withContext(Dispatchers.IO) {
            GamesRoots.current(context).map { GamingRomFolder(it.path, it.isDirectory) }
        }

        override suspend fun setUp(): Answer {
            openFolders()
            return Answer.Ok()
        }
    }

    /** No installed emulator can run the game's system: the launch would fail with NoEmulatorInstalled. */
    override suspend fun launchProblem(entry: LibraryEntry): GamingRetroLaunchProblem? {
        val systemId = entry.systemId ?: return null
        val loaded = loadSystemEmulators(context, systemId) ?: return null
        if (loaded.candidates.isNotEmpty()) return null
        val names = withContext(Dispatchers.IO) { KnownPlayers.forSystem(context, systemId) }.map { it.label }.distinct()
        val base = "No emulator for ${loaded.system.displayName} is installed"
        val message = if (names.isEmpty()) "$base." else "$base. OniiDroid can use ${names.take(3).joinToString(", ")}."
        return GamingRetroLaunchProblem(message, fix = "Get an emulator")
    }

    /** The players database's own package for the system, straight to the store, as the launch failure dialog does. */
    override suspend fun fixLaunchProblem(entry: LibraryEntry): Answer {
        val systemId = entry.systemId ?: return Answer.Unavailable("This game names no system.")
        val pkg = withContext(Dispatchers.IO) { KnownPlayers.forSystem(context, systemId) }.firstOrNull()?.player?.packageName
        val uri = if (pkg != null) {
            Uri.parse("market://details?id=$pkg")
        } else {
            Uri.parse("market://search?q=${Uri.encode("${systemName(systemId)} emulator")}")
        }
        return runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Answer.Ok()
        }.getOrElse { Answer.Unavailable("No app store is installed to get an emulator from.") }
    }

    private companion object {
        const val PC_SYSTEM = "pc"
        const val WINDOWS_SYSTEM = "windows"
    }
}
