package dev.droidtop.runtime.windows

import android.content.Context
import android.util.Log
import dev.droidtop.library.stores.StoreInstallJob
import dev.droidtop.library.StoreUpdate
import dev.droidtop.library.stores.StoreLibraries
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * What the stores say about a newer build of an installed game (docs/SPEC.md
 * 7g, "Where an update comes from"), kept as a small file so a library scan
 * can read it without a network call and without a session.
 *
 * Every store answers through its own
 * [dev.droidtop.library.stores.StoreLibrary.checkUpdate] (Steam compares
 * each installed depot's build with the one it serves now, Amazon the
 * installed version id with the live one, GOG the build id the install was
 * made from with the newest, itch.io the upload's stamp). A store with
 * no check stays [StoreUpdate.UNKNOWN] and the game page says so; nothing
 * here ever claims "up to date" for a store that was not asked. A check runs off the main thread, at most every few
 * hours, never inside a scan, and only for a store that is signed in; its
 * answer reaches the library on the next walk because the file is part of
 * the store part's change stamp ([PcGameProvider]).
 */
internal object StoreUpdates {
    /** A store's answer for one game; [latest] is null when the store names no version. */
    data class Result(val update: StoreUpdate, val latest: String?, val checkedMs: Long = System.currentTimeMillis())

    data class Sweep(val checked: Int, val answered: Int)

    private const val TAG = "droidtop.StoreUpdates"
    private const val FILE_NAME = "store-updates.json"
    private const val RECHECK_MS = 6L * 60 * 60 * 1000
    private const val ASK_TIMEOUT_MS = 20_000L

    @Volatile
    private var known: Map<String, Result> = emptyMap()

    /**
     * The folder games whose store marker names a build (docs/SPEC.md 7g,
     * "Store markers"), by the folder game's id, from the folder walks: their
     * answer is kept under that id, which is what the folder game's row reads.
     */
    @Volatile
    private var markers: Map<String, dev.droidtop.library.StoreMarker> = emptyMap()

    /** Adds what a folder walk found ([markers]); a marker with no build has nothing to compare and is left out. */
    fun rememberMarkers(found: Map<String, dev.droidtop.library.StoreMarker>) {
        val withBuild = found.filterValues { !it.buildId.isNullOrBlank() }
        if (withBuild.isNotEmpty()) markers = markers + withBuild
    }

    /** The folder games asked about through their marker, for the store part's refresh. */
    fun markerIds(): List<String> = markers.keys.toList()

    @Volatile
    private var checkedAt = 0L

    private val running = AtomicBoolean(false)
    private val checks = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    /** The last stored answer for a store id ("steam:440"); null when none was ever recorded. */
    fun resultFor(id: String): Result? = known[id]?.takeIf {
        System.currentTimeMillis() - it.checkedMs in 0 until RECHECK_MS
    }

    /** Reads the file once per scan; a missing or unreadable file is simply "nothing known". */
    fun load(context: Context) {
        val file = file(context)
        if (!file.isFile) {
            known = emptyMap()
            checkedAt = 0L
            return
        }
        runCatching {
            val json = JSONObject(file.readText())
            // The old schema included partial/cached answers and treated
            // every unknown code as CURRENT. Recheck rather than migrate it.
            if (json.optInt("schema") != 2) {
                known = emptyMap()
                checkedAt = 0L
                return
            }
            val games = json.optJSONObject("games") ?: JSONObject()
            val read = buildMap<String, Result> {
                games.keys().forEach { id ->
                    val row = games.optJSONObject(id) ?: return@forEach
                    val update = when (row.optString("u")) {
                        "A" -> StoreUpdate.AVAILABLE
                        "C" -> StoreUpdate.CURRENT
                        else -> return@forEach
                    }
                    val checked = row.optLong("t", 0L)
                    if (checked <= 0L) return@forEach
                    put(id, Result(update, row.optString("v").ifBlank { null }, checked))
                }
            }
            known = read
            checkedAt = json.optLong("checkedAt", 0L)
        }.onFailure {
            known = emptyMap()
            checkedAt = 0L
            Log.w(TAG, "Could not read the store update answers", it)
        }
    }

    /**
     * Asks the stores about [installedIds], in the background and at most
     * every [RECHECK_MS]. Returns at once; a second call while one runs does
     * nothing.
     */
    fun refreshInBackground(context: Context, installedIds: List<String>) {
        if (System.currentTimeMillis() - checkedAt in 0 until RECHECK_MS) return
        if (!running.compareAndSet(false, true)) return
        val app = context.applicationContext
        scope.launch {
            try {
                checks.withLock { if (System.currentTimeMillis() - checkedAt !in 0 until RECHECK_MS) refresh(app, installedIds) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "Asking the stores about updates failed", failure)
            } finally {
                running.set(false)
            }
        }
    }

    /** One game's answer after its download ended, so an update that just finished stops being offered. */
    fun recheck(context: Context, id: String) {
        val app = context.applicationContext
        scope.launch {
            checks.withLock {
                val answer = askBounded(app, id)
                val next = known.toMutableMap()
                if (answer != null) next[id] = answer else next.remove(id)
                persist(app, next, checkedAt)
            }
        }
    }

    // User-initiated check: bypass the freshness throttle, but serialize the
    // read with scheduled checks and install-completion checks. No downloads.
    suspend fun refreshNow(context: Context, installedIds: List<String>): Sweep =
        checks.withLock { refresh(context.applicationContext, installedIds) }

    private suspend fun askBounded(context: Context, id: String): Result? = withTimeoutOrNull(ASK_TIMEOUT_MS) {
        try {
            ask(context, id)?.takeIf { it.update == StoreUpdate.AVAILABLE || it.update == StoreUpdate.CURRENT }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "Store did not confirm an update", failure)
            null
        }
    }

    private suspend fun refresh(context: Context, installedIds: List<String>): Sweep {
        val ids = installedIds.distinct()
        val next = mutableMapOf<String, Result>()
        for (id in ids) askBounded(context, id)?.let { next[id] = it }
        // Failed/offline answers invalidate previous actionable offers.
        // UNKNOWN is absent, never serialized as a successful current row.
        persist(context, next, System.currentTimeMillis())
        return Sweep(ids.size, next.size)
    }

    /** The store's answer, or null when it cannot be asked right now or has no check at all. */
    private suspend fun ask(context: Context, id: String): Result? {
        markers[id]?.let { marker ->
            val build = marker.buildId ?: return null
            val store = StoreLibraries.byId(marker.storeId) ?: return null
            if (!store.signedIn(context)) return null
            return store.checkMarkerUpdate(context, marker.gameId, build)?.let { Result(it.update, it.latest) }
        }
        val store = StoreLibraries.forKey(id) ?: return null
        if (!store.signedIn(context)) return null
        return store.checkUpdate(context, id.substringAfter(':'))?.let { Result(it.update, it.latest) }
    }

    private fun persist(context: Context, next: Map<String, Result>, at: Long) {
        runCatching {
            val games = JSONObject()
            next.forEach { (id, result) ->
                games.put(id, JSONObject().put("u", if (result.update == StoreUpdate.AVAILABLE) "A" else "C").put("v", result.latest ?: "").put("t", result.checkedMs))
            }
            val target = file(context)
            // Readers never see a partial JSON file.
            val temporary = File(target.parentFile, "$FILE_NAME.tmp")
            temporary.writeText(JSONObject().put("schema", 2).put("checkedAt", at).put("games", games).toString())
            check(temporary.renameTo(target)) { "Could not replace store update answers" }
            known = next
            checkedAt = at
        }.onFailure { Log.w(TAG, "Could not save the store update answers", it) }
    }
}

/**
 * Asks [StoreUpdates] again about a game whose download just ended, so an
 * update that finished stops being offered (docs/SPEC.md 7i). It follows
 * the store install jobs ([StoreInstallJob.live], docs/SPEC.md 7g, "Stores"):
 * a key whose job stops running is a download that ended. Memory only; the
 * answer is asked off the main thread.
 */
internal object StoreDownloadWatch {
    private val started = AtomicBoolean(false)

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            var before = emptySet<String>()
            StoreInstallJob.live.collect { now ->
                val running = now.filterValues { !it.done }.keys
                (before - running).forEach { id -> StoreUpdates.recheck(app, id) }
                before = running
            }
        }
    }
}
