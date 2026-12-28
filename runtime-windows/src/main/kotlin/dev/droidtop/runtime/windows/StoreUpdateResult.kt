package dev.droidtop.runtime.windows

import dev.droidtop.library.StoreMarker
import dev.droidtop.library.StoreUpdate

/** The exact marker facts passed to the store's update check. */
internal data class StoreMarkerProof(val storeId: String, val gameId: String, val buildId: String) {
    companion object {
        fun from(marker: StoreMarker): StoreMarkerProof? {
            val build = marker.buildId?.takeIf { it.isNotBlank() } ?: return null
            if (marker.storeId.isBlank() || marker.gameId.isBlank()) return null
            return StoreMarkerProof(marker.storeId, marker.gameId, build)
        }
    }
}

/** Cached answers are usable only for the installed marker that was checked. */
internal data class StoreUpdateResult(
    val update: StoreUpdate,
    val latest: String?,
    val checkedMs: Long = System.currentTimeMillis(),
    val markerProof: StoreMarkerProof? = null,
) {
    fun appliesTo(marker: StoreMarker?, now: Long, validityMs: Long): Boolean =
        now - checkedMs in 0 until validityMs &&
            if (marker == null) markerProof == null
            else markerProof != null && markerProof == StoreMarkerProof.from(marker)
}
