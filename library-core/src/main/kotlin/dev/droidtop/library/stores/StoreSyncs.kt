package dev.droidtop.library.stores

import android.content.Context
import dev.droidtop.runtime.util.runCatchingCancellable
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The one way a store's library is read again, whoever asks (docs/SPEC.md
 * 7g, "Stores"): the Stores place's Sync library row, its Sync all row, a
 * sign-in that reads the library as it ends. It runs [StoreLibrary.sync] and
 * records when it last succeeded, so every store has a last-synced time and
 * the services need not keep one of their own (they kept it in memory, so it
 * was gone at the next start), and copies the store's collections in
 * ([StoreCollections]) and its hidden-games list ([StoreHidden]). A failed read records nothing: the time says when the
 * library was last read, not when someone last asked.
 */
object StoreSyncs {
    private const val PREFS = "store_library_sync"
    private val syncLocks = ConcurrentHashMap<String, Mutex>()

    /**
     * Reads [store]'s library off the main thread and, when that worked, records
     * the time. Success carries the game count and what changed against the
     * rows the store held before the read ([SyncChange]).
     */
    suspend fun run(context: Context, store: StoreLibrary): Result<SyncChange> = withContext(Dispatchers.IO) {
        syncLocks.getOrPut(store.id) { Mutex() }.withLock {
            val before = rowKeys(context, store)
            ensureActive()
            store.sync(context).onFailure { failure ->
                // Kept on disk: a store that no longer accepts its sign-in reads that way after droidtop restarts too.
                if (failure !is kotlinx.coroutines.CancellationException) {
                    recordFailure(context, store.id, dev.droidtop.library.userFacingErrorMessage(failure))
                }
            }.map { count ->
                ensureActive()
                record(context, store.id)
                // The store's own groupings follow its library; a failure here never fails the read.
                runCatchingCancellable { StoreCollections.import(context, store) }
                // So is its hidden-games list, carried into droidtop's Hidden by its changes only.
                runCatchingCancellable { StoreHidden.mirror(context, store) }
                ensureActive()
                // A freshly read library is the moment to look for updates of the games set to keep themselves current.
                StoreAutoUpdates.request(context)
                // ...and to get details for games it brought that have none (docs/SPEC.md 7h, mytop-project/tracker#568).
                dev.droidtop.library.scraper.PcAutoScrape.request(context)
                SyncChange.between(count, before, rowKeys(context, store))
            }
        }
    }

    /** The store's rows as droidtop's own copy has them, by game id; null when they cannot be read. No network. */
    private suspend fun rowKeys(context: Context, store: StoreLibrary): Set<String>? =
        runCatchingCancellable { store.games(context).mapTo(HashSet()) { it.gameId } }.getOrNull()

    /** When [storeId]'s library was last read successfully through [run], or null if it never was. A preferences read. */
    fun lastSynced(context: Context, storeId: String): Long? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(storeId, 0L).takeIf { it > 0 }

    /**
     * What one read changed (docs/SPEC.md 7j "Places"): how many games the store
     * holds, and how many of its rows are new or gone since the read before.
     * The Stores place's sync line says it; it is a line, not a pop-up.
     */
    data class SyncChange(val total: Int, val added: Int = 0, val removed: Int = 0) {
        /** "1,193 games: 12 new, 2 removed"; just the count when nothing moved or nothing was there before. */
        fun line(): String {
            val count = "%,d %s".format(total, if (total == 1) "game" else "games")
            val parts = listOfNotNull(added.takeIf { it > 0 }?.let { "$it new" }, removed.takeIf { it > 0 }?.let { "$it removed" })
            return if (parts.isEmpty()) count else "$count: ${parts.joinToString(", ")}"
        }

        companion object {
            /** A first read (nothing before) adds nothing: everything it lists was already the person's. */
            fun between(total: Int, before: Set<String>?, after: Set<String>?): SyncChange =
                if (before.isNullOrEmpty() || after == null) {
                    SyncChange(total)
                } else {
                    SyncChange(total, added = after.count { it !in before }, removed = before.count { it !in after })
                }
        }
    }

    private fun record(context: Context, storeId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(storeId, System.currentTimeMillis())
            .remove(storeId + FAILED_AT).remove(storeId + FAILURE)
            .apply()
    }

    private const val FAILED_AT = "#failed_at"
    private const val FAILURE = "#failure"

    /** A read of the store's library that failed after the last one that worked: when, and the line that said why. */
    data class Failure(val atMs: Long, val reason: String)

    private fun recordFailure(context: Context, storeId: String, reason: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(storeId + FAILED_AT, System.currentTimeMillis())
            .putString(storeId + FAILURE, reason)
            .apply()
    }

    /**
     * [storeId]'s last failed read when no read has worked since, else null. Kept in preferences rather than in the
     * row that ran it, so a sign-in the store stopped accepting (expired, or taken back on the store's site) is not
     * shown as "Signed in, synced 3 h ago" once droidtop has restarted. A preferences read.
     */
    fun lastFailure(context: Context, storeId: String): Failure? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val at = prefs.getLong(storeId + FAILED_AT, 0L).takeIf { it > 0 } ?: return null
        if (at < (lastSynced(context, storeId) ?: 0L)) return null
        return Failure(at, prefs.getString(storeId + FAILURE, null) ?: "Unknown error")
    }

    /** Forgets [storeId]'s read history, what a sign-out leaves: the next account does not show the last one's times or failure. */
    fun forget(context: Context, storeId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(storeId).remove(storeId + FAILED_AT).remove(storeId + FAILURE)
            .apply()
    }
}

/**
 * The one sign-out of a store, whichever row runs it (the store's page, Settings > Accounts, Settings > Keys): the
 * store forgets its sign-in and its games that are not installed, then droidtop forgets what it kept beside them (when
 * the library was last read and why a read failed, [StoreSyncs.forget]) and the store's sign-in in its own web view
 * ([StoreWeb.forget]), and the library reads the store part again. Settings > Keys used to call the store's own
 * sign-out alone, so the web view kept the account signed in after the row said "Signed out".
 */
object StoreSignOut {
    suspend fun run(context: Context, store: StoreLibrary): Result<Unit> = store.signOut(context).onSuccess {
        StoreSyncs.forget(context, store.id)
        StoreWeb.forget(store)
        StoreChanges.announce(context)
    }
}
