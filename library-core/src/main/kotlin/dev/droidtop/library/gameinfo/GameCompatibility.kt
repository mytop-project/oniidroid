package dev.droidtop.library.gameinfo

import android.content.Context
import android.os.Build
import dev.droidtop.library.CompatibilityProjection
import dev.droidtop.library.CompatibilityRow
import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.LibraryEntryKind
import dev.droidtop.library.PcRunnerOptions
import dev.droidtop.library.RomCompatibilityCandidate
import dev.droidtop.library.consoles.ConsoleSystemsRepository
import dev.droidtop.library.consoles.KnownPlayers
import dev.droidtop.library.consoles.availablePlayers
import dev.droidtop.library.consoles.isPackageInstalled
import dev.droidtop.library.consoles.resolveEmulator
import dev.droidtop.library.scraper.isPcOrEngineGame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class GameCompatibilityPage(val rows: List<CompatibilityRow>, val titleEvidence: CompatResult? = null)

/** One host projection over the real launcher choices. No installing, changing defaults or external lookup on load. */
object GameCompatibility {
    suspend fun load(context: Context, entry: LibraryEntry): GameCompatibilityPage = withContext(Dispatchers.IO) {
        if (entry.kind == LibraryEntryKind.CONSOLE_ROM) {
            val system = ConsoleSystemsRepository.allSystems(context).firstOrNull { it.id == entry.systemId }
                ?: return@withContext GameCompatibilityPage(emptyList())
            val known = KnownPlayers.forSystem(context, system.id)
            val installed = availablePlayers(context, system)
            val selected = resolveEmulator(context, system, entry.altEmulator)?.player?.id
            val candidates = known.map {
                RomCompatibilityCandidate(
                    it.id, it.pkg, it.label, isPackageInstalled(context, it.pkg), it.recommendation,
                    it.recommendation?.deviceRequirementMismatch(Build.VERSION.SDK_INT, Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()),
                )
            } + installed.filter { player -> known.none { it.id == player.id } }.map {
                RomCompatibilityCandidate(it.id, it.packageName, it.name, true)
            }
            GameCompatibilityPage(CompatibilityProjection.rom(candidates, selected))
        } else if (entry.isPcOrEngineGame) {
            val runners = PcRunnerOptions.forEntry(context, entry)
            val selected = PcRunnerOptions.resolvedFor(context, entry, runners)?.option?.strategy
            GameCompatibilityPage(CompatibilityProjection.pc(runners.options, runners.engine, selected))
        } else GameCompatibilityPage(emptyList())
    }

    /** Existing identity-based provider lookup, gated by the user's Game Info preference. Never changes availability. */
    suspend fun titleEvidence(context: Context, entry: LibraryEntry): CompatResult = withContext(Dispatchers.IO) {
        if (entry.kind != LibraryEntryKind.CONSOLE_ROM) CompatResult.Unsupported else EmulatorCompat.lookup(context, entry)
    }
}
