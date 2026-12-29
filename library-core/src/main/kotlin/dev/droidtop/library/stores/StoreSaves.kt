package dev.droidtop.library.stores

import android.content.Context
import android.util.Log
import dev.droidtop.library.computers.ComputerSaves
import dev.droidtop.library.settings.Notices
import dev.droidtop.library.settings.NoticeTone
import dev.droidtop.runtime.R
import dev.droidtop.net.peer.Computers
import dev.droidtop.pluginhost.PluginJobsCenter
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex

/*
 * Cloud saves of a store's games (docs/SPEC.md 7g, "Stores", mytop-project/tracker#313),
 * and the same seam for the person's paired computers (docs/SPEC.md 7o,
 * [dev.droidtop.library.computers.ComputerSaves]): one launch path, two save
 * sources.
 * A store that keeps a game's saves in its own cloud (Steam Cloud) syncs them
 * into the game's Wine prefix before the game starts and back after it ends,
 * and the paired computers are synced after it, so the store's copy and the
 * agent's are compared too; a difference is asked, never decided
 * (mytop-project/tracker#814).
 * The store knows the cloud; where the prefix is comes from the Windows
 * runtime through [WinePrefixLocator], an interface so the store never
 * depends on a runtime's classes (the runtime is being moved out of
 * GameNative); the questions to the person go through [SaveConflictResolver],
 * which the Gaming shell fills with its dialog.
 */

/** Where a game's Wine prefix is on this device: [prefixDir] is the folder that holds `drive_c`, [user] the Windows user name inside it. */
data class WinePrefixLocation(val prefixDir: File, val user: String)

/** The Windows runtime's answer to "where is the prefix this game runs in". Disk work; never on the main thread. */
fun interface WinePrefixLocator {
    fun locate(context: Context, entryId: String): WinePrefixLocation?
}

/** When a sync runs: before a game starts, after it ends, or because the person asked. */
enum class SaveSyncPhase { BEFORE_LAUNCH, AFTER_EXIT, MANUAL }

/**
 * The entry point the runtime and the screens use: it finds the store that
 * owns a game and the prefix the game runs in, and calls the store. Nothing
 * here is Steam-specific.
 */
object StoreSaves {
    /** The Windows runtime's locator; set once at process start. */
    @Volatile
    var locator: WinePrefixLocator? = null

    /**
     * The Gaming shell's dialog. Without one (another shell launched the game)
     * a conflict is left as it is and the game starts on its local files.
     */
    var resolver: SaveConflictResolver?
        get() = SaveConflictPrompts.resolver
        set(value) { SaveConflictPrompts.resolver = value }

    /** How long a sync may hold a launch back before the game starts anyway. */
    const val LAUNCH_WAIT_MS = 45_000L

    const val JOB_KIND = "store_saves"
    private const val ARG_KEY = "key"
    private const val ARG_TITLE = "title"
    private const val TAG = "droidtop.StoreSaves"

    /** The names of the games launched this run, so the job after one ends can be titled. */
    private val titles = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Brings the game's saves up to date before it starts. The line to show
     * when something happened or went wrong, else null. Never throws. Gives up
     * after [LAUNCH_WAIT_MS]: a game is not held back by the network. Unless a
     * person is answering this launch's question by then ([SaveConflictPrompts]): they are
     * waited for.
     */
    suspend fun beforeLaunch(context: Context, entryId: String, title: String): String? {
        titles[entryId] = title
        val result = awaitBeforeLaunch(resolver, LAUNCH_WAIT_MS) { launchResolver ->
            syncWithResolver(context, entryId, title, SaveSyncPhase.BEFORE_LAUNCH, launchResolver)
        } ?: return null
        // One shared notification path, for native PC, Enginehost and
        // AppInterface launchers. The existing Recent surface retains it
        // after launch; a missing host gets the same platform notice.
        Notices.flash(
            result.line,
            tone = if (result.failed || result.unresolved || result.incomplete) NoticeTone.Caution else NoticeTone.Info,
            source = context.getString(R.string.save_sync_notice_source),
            context = context,
        )
        return result.line
    }

    /**
     * Runs one sync for [entryId]: null when its store keeps no cloud saves or
     * the game's prefix is not there. Disk and network work, dispatched off the
     * caller's thread.
     */
    suspend fun sync(context: Context, entryId: String, title: String, phase: SaveSyncPhase): SaveSyncResult? =
        syncWithResolver(context, entryId, title, phase, resolver)

    // Store and paired-computer syncs can target the same shared Wine prefix.
    // Serialize the actual writes, not just the job's scheduling.
    private val prefixSyncs = ConcurrentHashMap<String, Mutex>()

    private suspend fun syncWithResolver(
        context: Context,
        entryId: String,
        title: String,
        phase: SaveSyncPhase,
        conflictResolver: SaveConflictResolver?,
        expectedPrefix: File? = null,
    ): SaveSyncResult? = withContext(Dispatchers.IO) {
        val store = StoreLibraries.forKey(entryId)?.takeIf { it.hasCloudSaves }
        val hasComputers = Computers.list(context).isNotEmpty()
        if (store == null && !hasComputers) return@withContext null
        val prefix = prefixOf(context, entryId) ?: return@withContext null
        val actualPrefix = runCatching { prefix.prefixDir.canonicalFile }.getOrNull()
            ?: return@withContext SaveSyncResult("Couldn't open the game's save environment.", failed = true)
        if (expectedPrefix != null && actualPrefix != expectedPrefix) {
            return@withContext SaveSyncResult("The game's Windows save environment changed. Saves weren't synced.", failed = true)
        }
        val lock = prefixSyncs.computeIfAbsent(actualPrefix.path) { Mutex() }
        lock.lock()
        try {
            val fromStore = store?.let {
                runCatching { it.syncSaves(context, entryId.substringAfter(':'), phase, prefix, title, conflictResolver) }
                    .onFailure { e ->
                        if (e is CancellationException) throw e
                        Log.w(TAG, "Cloud save sync failed for $entryId", e)
                    }
                    .getOrElse { e -> SaveSyncResult("Cloud saves: ${e.message ?: e.javaClass.simpleName}", failed = true) }
                    ?.also { result -> if (!result.unresolved) record(context, entryId, failed = result.failed) }
            }
            // The paired computers, after the store's cloud: this device then holds the store's copy, so a computer whose
            // copy differs is the same question, with this device's side named as the store's too (mytop-project/tracker#814).
            // A store sync that failed or waits for the person's pick leaves the computers for the next sync.
            if (!hasComputers || fromStore?.failed == true || fromStore?.unresolved == true) return@withContext fromStore
            val localLabel = if (store != null && fromStore != null) "This device and ${store.label}" else null
            val fromComputers = runCatching { ComputerSaves.sync(context, entryId, title, phase, prefix, conflictResolver, localLabel) }
                .onFailure {
                    if (it is CancellationException) throw it
                    Log.w(TAG, "Computer save sync failed for $entryId", it)
                }
                .getOrElse { SaveSyncResult("Saves: ${it.message ?: it.javaClass.simpleName}", failed = true) }
            merged(fromStore, fromComputers)
        } finally {
            lock.unlock()
        }
    }

    /** Both syncs' results as one line and one result; null when neither did anything. Pure. */
    internal fun merged(a: SaveSyncResult?, b: SaveSyncResult?): SaveSyncResult? {
        if (a == null || b == null) return a ?: b
        return SaveSyncResult(
            line = "${a.line}; ${b.line}",
            uploaded = a.uploaded + b.uploaded,
            downloaded = a.downloaded + b.downloaded,
            removed = a.removed + b.removed,
            failed = a.failed || b.failed,
            unresolved = a.unresolved || b.unresolved,
            incomplete = a.incomplete || b.incomplete,
        )
    }

    /** Where [entryId]'s saves are synced: the folder droidtop gives Enginehost for it, else the Wine runtime's prefix. */
    /** The kept copies of [entryId]'s saves a settled conflict left (mytop-project/tracker#822), newest first. Off the main thread. */
    suspend fun keptCopies(context: Context, entryId: String): List<ComputerSaves.KeptCopy> = withContext(Dispatchers.IO) {
        if (Computers.list(context).isEmpty()) emptyList() else runCatching { ComputerSaves.keptCopies(context, entryId) }.getOrDefault(emptyList())
    }

    /** Brings [copy] back as [entryId]'s saves here: the line to show, and whether it worked. Off the main thread. */
    suspend fun restore(context: Context, entryId: String, title: String, copy: ComputerSaves.KeptCopy): Pair<String, Boolean> =
        withContext(Dispatchers.IO) {
            val prefix = prefixOf(context, entryId) ?: return@withContext "The game's files are not on this device" to false
            val actual = runCatching { prefix.prefixDir.canonicalPath }.getOrNull()
                ?: return@withContext "Couldn't open the game's save environment." to false
            val lock = prefixSyncs.computeIfAbsent(actual) { Mutex() }
            lock.lock()
            try {
                runCatching { ComputerSaves.restore(context, entryId, title, prefix, copy) }
                    .getOrElse { if (it is CancellationException) throw it else (it.message ?: it.javaClass.simpleName) to false }
            } finally {
                lock.unlock()
            }
        }

    private fun prefixOf(context: Context, entryId: String): WinePrefixLocation? =
        EnginehostSaves.prefixFor(context, entryId) ?: locator?.locate(context, entryId)

    /**
     * When a game's saves last matched its store's cloud ([okAt]) and when a
     * try last failed ([failedAt], only while that failure is the latest
     * word): what the game page's Cloud saves row says (docs/SPEC.md 7i).
     */
    data class LastSync(val okAt: Long?, val failedAt: Long?)

    private const val LAST_PREFS = "droidtop_store_save_syncs"

    /** The kept [LastSync] of [entryId], or null when its saves never synced here. A preferences read. */
    fun lastSync(context: Context, entryId: String): LastSync? {
        val raw = context.getSharedPreferences(LAST_PREFS, Context.MODE_PRIVATE).getString(entryId, null) ?: return null
        val ok = raw.substringBefore(':').toLongOrNull()?.takeIf { it > 0 }
        val failed = raw.substringAfter(':', "").toLongOrNull()?.takeIf { it > 0 }
        return LastSync(ok, failed)
    }

    private fun record(context: Context, entryId: String, failed: Boolean, now: Long = System.currentTimeMillis()) {
        val known = lastSync(context, entryId)
        val next = if (failed) LastSync(known?.okAt, now) else LastSync(now, null)
        context.getSharedPreferences(LAST_PREFS, Context.MODE_PRIVATE).edit()
            .putString(entryId, "${next.okAt ?: 0}:${next.failedAt ?: 0}")
            .apply()
    }

    /**
     * After the game ended: uploads what changed, as a job in the Downloads
     * place so it survives the game's screen closing and shows what it did.
     */
    private val pendingExits = SaveExitAdmissions()
    private const val ARG_EXIT_ADMISSION = "exit_admission"

    fun afterExit(context: Context, entryId: String, title: String = titles[entryId] ?: entryId.substringAfter(':'),
                  admission: SaveAfterExitAdmission? = null) {
        // From memory only (this runs on the main thread): the launch read the computers list already.
        val owner = StoreLibraries.forKey(entryId)?.takeIf { it.hasCloudSaves }?.label
            ?: if (Computers.anyKnown()) "Computers" else return
        val token = admission?.let { pendingExits.register(entryId, it) }
        val args = mutableMapOf(ARG_KEY to entryId, ARG_TITLE to title)
        if (token != null) args[ARG_EXIT_ADMISSION] = token
        val job = PluginJobsCenter.startNative(context, JOB_KIND, "Saves: $title", args,
            onComplete = { if (token != null) pendingExits.discard(token) }, owner = owner, pausable = false)
        if (job == null && token != null) pendingExits.discard(token)
    }

    /** How a sync reads in its job's report: a conflict nobody settled waits for the person's pick. Pure. */
    internal fun reportOutcome(result: SaveSyncResult?): dev.droidtop.pluginhost.Outcome = when {
        result == null -> dev.droidtop.pluginhost.Outcome.SKIPPED
        result.failed -> dev.droidtop.pluginhost.Outcome.FAILED
        result.unresolved -> dev.droidtop.pluginhost.Outcome.NEEDS_PICK
        result.uploaded + result.downloaded + result.removed == 0 -> dev.droidtop.pluginhost.Outcome.SKIPPED
        else -> dev.droidtop.pluginhost.Outcome.DONE
    }

    /** Registers the job runner; called once at process start with the store jobs. */
    fun register(context: Context) {
        val app = context.applicationContext
        PluginJobsCenter.registerNative(JOB_KIND) { args, _, report ->
            val key = args[ARG_KEY] ?: error("This save sync names no game")
            report(-1, "Syncing saves", key)
            val title = args[ARG_TITLE] ?: key.substringAfter(':')
            val result = withContext(Dispatchers.IO) {
                // Acquire and close inside the same cancellable context: a
                // cancellation between dispatcher handoffs must not leak the runtime lock.
                val lease = args[ARG_EXIT_ADMISSION]?.let { token ->
                    pendingExits.acquire(token, key)
                        ?: error("Couldn't confirm the Windows game stopped. Close it before syncing saves.")
                }
                try {
                    syncWithResolver(app, key, title, SaveSyncPhase.AFTER_EXIT, resolver, lease?.prefix)
                } finally {
                    lease?.close()
                }
            }
            // What the sync did, kept in the job's report after it ends (docs/SPEC.md "Jobs and their results").
            dev.droidtop.pluginhost.JobHandle.current()?.item(title, reportOutcome(result), result?.line ?: "No saves to sync")
            result?.line ?: "No saves to sync"
        }
    }
}
