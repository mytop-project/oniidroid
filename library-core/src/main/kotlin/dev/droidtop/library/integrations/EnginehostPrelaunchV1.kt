package dev.droidtop.library.integrations

import org.json.JSONObject

/**
 * Explicit readiness, never inferred from a legacy saveRoot or exported game-ended broadcast.
 * Until the authenticated Enginehost backend supplies an exact admitted launch/stop receipt,
 * a managed game is blocked rather than given a guessed/default save root.
 */
internal object EnginehostPrelaunchV1 {
    const val FIELD = "prelaunchVersion"

    fun requested(args: JSONObject): Boolean = args.has(FIELD)
    fun supported(args: JSONObject): Boolean = when (val version = args.opt(FIELD)) {
        is Int -> version == 1
        is Long -> version == 1L
        else -> false
    }

    fun unavailable(known: Boolean, synced: Boolean, reason: String, gameId: String? = null): JSONObject =
        response(known, synced, "blocked", gameId).put("reason", reason)

    /** No managed key in the current local library: the engine has no OniiDroid managed save grant. */
    fun unmanaged(gameId: String): JSONObject = response(true, false, "unmanaged", gameId)

    private fun response(known: Boolean, synced: Boolean, status: String, gameId: String?): JSONObject =
        JSONObject().put(FIELD, 1).put("prelaunchStatus", status).put("known", known).put("synced", synced)
            .put("saveRoot", JSONObject.NULL).also { if (gameId != null) it.put("gameId", gameId) }

    /** No versioned managed launch receipts are issued by this build; no finish can authorize a save. */
    fun rejectedFinish(): JSONObject = JSONObject().put("accepted", false)
        .put("message", "No admitted managed launch receipt; close the game and request a new supported save session.")
}
