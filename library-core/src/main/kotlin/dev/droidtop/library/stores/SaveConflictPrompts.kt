package dev.droidtop.library.stores

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** One side of a conflict: when it last changed, how much is on it, and the device it is on when that is known. */
data class SaveSide(val timestampMs: Long, val files: Int, val bytes: Long, val device: String? = null)

/**
 * Both sides changed since they last matched; the person picks which one wins (the owner, mytop-project/tracker#814: "for
 * saves, nobody 'wins' ... We ask the user"). [cloudLabel] names the other side: a store's cloud, or a paired computer
 * when [computer]. [kept]: the side that is replaced is kept as a copy that can be brought back.
 */
data class SaveConflict(
    val local: SaveSide,
    val cloud: SaveSide,
    val cloudLabel: String = "Cloud",
    val computer: Boolean = false,
    val kept: Boolean = false,
)

enum class SaveChoice { LOCAL, CLOUD }

/** Asks the person which side wins; null means "not now" and nothing changes. */
fun interface SaveConflictResolver {
    suspend fun resolve(gameTitle: String, conflict: SaveConflict): SaveChoice?
}

/** What a sync did, as the one line the screens show. */
data class SaveSyncResult(
    val line: String,
    val uploaded: Int = 0,
    val downloaded: Int = 0,
    val removed: Int = 0,
    val failed: Boolean = false,
    /** A conflict nobody settled: nothing was changed. */
    val unresolved: Boolean = false,
    /** A normal offline/missing-peer outcome: do not present it as a successful sync. */
    val incomplete: Boolean = false,
)

/**
 * A launch waits for its own unresolved user question (including while it is queued behind another),
 * not an unrelated game's dialog. Network work retains the existing time limit.
 */
internal suspend fun awaitBeforeLaunch(
    resolver: SaveConflictResolver?,
    timeoutMs: Long,
    sync: suspend (SaveConflictResolver?) -> SaveSyncResult?,
): SaveSyncResult? = coroutineScope {
    val asking = AtomicBoolean(false)
    val launchResolver = resolver?.let { host ->
        SaveConflictResolver { title, conflict ->
            asking.set(true)
            try {
                host.resolve(title, conflict)
            } finally {
                asking.set(false)
            }
        }
    }
    val work = async { sync(launchResolver) }
    val finished = withTimeoutOrNull(timeoutMs) { work.join(); true } ?: false
    if (!finished) {
        if (asking.get()) {
            work.join()
        } else {
            work.cancelAndJoin()
            return@coroutineScope SaveSyncResult(
                "Save sync timed out. Continuing with this device's files.",
                incomplete = true,
            )
        }
    }
    val done = work.await() ?: return@coroutineScope null
    done.takeIf { it.failed || it.unresolved || it.incomplete || it.downloaded + it.uploaded + it.removed > 0 }
}

/**
 * One question on screen at a time. The shell shows [pending] and answers that exact object;
 * a later sync must not overwrite an earlier question or be answered by its stale callback.
 * Host removal and cancellation defer every affected question without choosing a side.
 */
object SaveConflictPrompts : SaveConflictResolver {
    // Admission and host removal share the same lock. A new question cannot be stranded
    // just after Gaming leaves, and questions already waiting are safely deferred.
    @Volatile
    internal var resolver: SaveConflictResolver? = null
        set(value) {
            synchronized(this) {
                val wasGamingHost = field === this
                field = value
                if (wasGamingHost && value !== this) hostDetached()
            }
        }

    class Prompt(val title: String, val conflict: SaveConflict, internal val answer: CompletableDeferred<SaveChoice?>) {
        fun settle(choice: SaveChoice?) {
            synchronized(SaveConflictPrompts) {
                if (SaveConflictPrompts.pendingPrompt.value === this && SaveConflictPrompts.resolver === SaveConflictPrompts) {
                    answer.complete(choice)
                }
            }
        }
    }

    private val pendingPrompt = MutableStateFlow<Prompt?>(null)
    private val queue = ArrayDeque<Prompt>()

    /** The question the shell should show, or null. */
    val pending: StateFlow<Prompt?> get() = pendingPrompt

    override suspend fun resolve(gameTitle: String, conflict: SaveConflict): SaveChoice? {
        val prompt = Prompt(gameTitle, conflict, CompletableDeferred())
        synchronized(this) {
            if (resolver !== this) return null
            queue.addLast(prompt)
            if (pendingPrompt.value == null) pendingPrompt.value = prompt
        }
        try {
            return prompt.answer.await()
        } finally {
            synchronized(this) {
                queue.remove(prompt)
                if (pendingPrompt.value === prompt) pendingPrompt.value = queue.firstOrNull()
                // A cancelled question must never accept a callback from its old dialog.
                prompt.answer.complete(null)
            }
        }
    }

    /** Called under this same lock when the visible host unregisters. */
    private fun hostDetached() {
        val abandoned = queue.toList()
        queue.clear()
        pendingPrompt.value = null
        abandoned.forEach { it.answer.complete(null) }
    }
}
