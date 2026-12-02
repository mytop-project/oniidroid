package dev.droidtop.shell.gamepad.pc

import android.content.Context
import dev.droidtop.library.GameLaunchStrategy
import dev.droidtop.library.GameNaming
import dev.droidtop.library.LaunchStrategyOverridePrefs
import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.PcRunnerOptions
import dev.droidtop.library.PcRunners
import dev.droidtop.library.RunnerState
import dev.droidtop.library.displayName
import dev.droidtop.shell.gamepad.ActionRow

/**
 * Every way a game can run, for the dropdown beside its Play button (docs/SPEC.md "How it runs, beside Play",
 * mytop-project/tracker#965; the owner, 2026-11-27: "It should be under a dropdown arrow next to the "run button"", and
 * "look at how steam handles games with in-home streaming options"). As on Steam's page, one list holds the runners on
 * this device, the store's other ways to play (Steam's "Stream with Steam Link") and "Stream from <computer>" for each
 * paired computer that has the game.
 */
internal data class HowItRuns(
    val runners: PcRunners,
    /** The runner Play uses now. */
    val current: GameLaunchStrategy?,
    val savedOverride: GameLaunchStrategy?,
    /** Each paired computer that has the game, with the key it has it under. */
    val streams: List<Pair<dev.droidtop.net.peer.Computer, String>>,
    val storeOptions: List<dev.droidtop.library.stores.StorePlayOption>,
) {
    /** The menu shows the current runner even when there is only one local option. */
    fun hasRows(): Boolean = savedOverride != null || streams.isNotEmpty() || storeOptions.isNotEmpty() ||
        runners.options.any { it.state != RunnerState.NOT_FOR_THIS_GAME }

    companion object {
        /** Reads it all: runner checks, the store's files and the paired computers' libraries. Off the main thread. */
        fun load(context: Context, entry: LibraryEntry): HowItRuns {
            val runners = PcRunnerOptions.forEntry(context, entry)
            val resolved = PcRunnerOptions.resolvedFor(context, entry, runners)
            val store = entry.ownStore()
            val storeOptions = store?.let {
                runCatching { it.playOptions(context, (entry.pcInfo?.storeId ?: entry.id).substringAfter(':')) }.getOrNull()
            }.orEmpty()
            val savedName = LaunchStrategyOverridePrefs.get(context, entry.id)
            val savedOverride = GameLaunchStrategy.entries.firstOrNull { it.name == savedName }
            return HowItRuns(
                runners, resolved?.option?.strategy, savedOverride,
                streamSources(context, entry), storeOptions,
            )
        }

        /**
         * The paired computers that have [entry], with the key each has it under (docs/SPEC.md 7o, mytop-project/tracker#860),
         * by the key every device uses ([dev.droidtop.library.computers.ComputerLibrary.keysOf]). A computer's own game
         * streams from it with its Play already, so only the others. Reads files: off the main thread. The game menu's
         * "Stream from" rows read the same list.
         */
        fun streamSources(context: Context, entry: LibraryEntry): List<Pair<dev.droidtop.net.peer.Computer, String>> = runCatching {
            val keys = if (entry.id.startsWith("computer:")) {
                listOf(dev.droidtop.library.computers.ComputerLaunch.keyOf(entry.id, entry.pcInfo?.storeId))
            } else {
                dev.droidtop.library.computers.ComputerLibrary.keysOf(entry)
            }
            val computers = dev.droidtop.net.peer.Computers.list(context).filter { it.supportsRemotePlay != false }
            val own = entry.id.takeIf { it.startsWith("computer:") }?.removePrefix("computer:")?.substringBefore(':')
            val found = LinkedHashMap<String, Pair<dev.droidtop.net.peer.Computer, String>>()
            keys.forEach { key ->
                dev.droidtop.library.computers.ComputerLibrary.computersWith(context, key, computers)
                    .forEach { pc -> found.putIfAbsent(pc.id, pc to key) }
            }
            dev.droidtop.library.computers.ComputerLaunch.order(found.values.map { it.first })
                .filter { it.id != own }
                .map { pc -> pc to found.getValue(pc.id).second }
        }.getOrNull().orEmpty()
    }
}

/**
 * The dropdown's rows. A runner on this device: pressing it makes it the game's runner, which Play then uses and which
 * stays until changed (Steam remembers a launch choice too); Play offers setup if the chosen runner needs it. A store's
 * other way to play and each "Stream from <computer>" start at once. [launch] runs those actions, [onChanged] tells the
 * page to read the runner again, [close] closes the dropdown. Pure but for the actions.
 */
internal fun howItRunsRows(
    context: Context,
    entry: LibraryEntry,
    how: HowItRuns,
    launch: (suspend () -> String) -> Unit,
    canChangeRunner: () -> Boolean,
    onChanged: () -> Unit,
    close: () -> Unit,
): List<ActionRow> = buildList {
    if (how.savedOverride != null) {
        val detail = if (how.savedOverride == how.current) {
            "Let Droidtop choose how to run this game"
        } else {
            val savedRunner = how.savedOverride.displayName(how.runners.engine)
            how.runners.options.firstOrNull { it.strategy == how.savedOverride }?.reason?.let {
                "$savedRunner is unavailable. $it"
            } ?: "$savedRunner is unavailable. Clear the saved choice"
        }
        add(ActionRow("Use automatic runner", detail) {
            if (!canChangeRunner()) return@ActionRow
            LaunchStrategyOverridePrefs.set(context, entry.id, null)
            onChanged()
            close()
        })
    }
    how.runners.options.filter { it.selectable }.forEach { option ->
        val selection = when {
            option.strategy != how.current -> ""
            option.strategy == how.savedOverride -> " (saved)"
            how.savedOverride == null -> " (automatic)"
            else -> " (fallback)"
        }
        add(
            ActionRow(
                option.strategy.displayName(how.runners.engine) + selection,
                when (option.state) {
                    RunnerState.READY -> option.caveat ?: "Ready"
                    else -> option.reason ?: "Needs setup"
                },
                onSelect = select@{
                    if (!canChangeRunner()) return@select
                    close()
                    if (option.strategy != how.savedOverride) {
                        LaunchStrategyOverridePrefs.set(context, entry.id, option.strategy)
                        onChanged()
                    }
                },
            ),
        )
    }
    how.storeOptions.forEach { option ->
        add(
            ActionRow(option.title, option.detail, onSelect = {
                close()
                launch {
                    val store = entry.ownStore() ?: return@launch "That store isn't signed in"
                    store.playWith(context, (entry.pcInfo?.storeId ?: entry.id).substringAfter(':'), option.id, GameNaming.displayName(entry.title))
                }
            }),
        )
    }
    addAll(streamLaunchRows(context, entry, how.streams, launch, close))
    how.runners.options.filter { it.state == RunnerState.NOT_ON_THIS_DEVICE }.forEach { option ->
        add(ActionRow(
            option.strategy.displayName(how.runners.engine),
            option.reason ?: "Unavailable on this device",
            onSelect = null,
        ))
    }
}

internal fun streamLaunchRows(
    context: Context,
    entry: LibraryEntry,
    streams: List<Pair<dev.droidtop.net.peer.Computer, String>>,
    launch: (suspend () -> String) -> Unit,
    close: () -> Unit,
): List<ActionRow> = streams.map { (pc, key) ->
    ActionRow(
        dev.droidtop.library.computers.ComputerLaunch.streamTitle(pc, streams),
        "Starts it on ${pc.name} and shows it here, with its sound and your controls",
        onSelect = {
            close()
            launch {
                dev.droidtop.library.computers.ComputerLaunch.stream(
                    context, pc, key, GameNaming.displayName(entry.title), entry.id,
                )
            }
        },
    )
}
