package dev.droidtop.library

/** Input to an offer projection; [K] is the existing source record key, never a display name. */
data class ScopedReleaseEvidence<K : Any>(val key: K, val version: String?, val gone: Boolean)

data class ScopedInstalledCopy<K : Any>(
    val entryId: String,
    val scope: String,
    val segmentLabel: String?,
    val version: String,
    /** True only for an actual installed, eligible folder copy, not a native store job. */
    val eligible: Boolean,
    val links: List<ScopedReleaseEvidence<K>>,
)

data class ScopedReleaseOffer<K : Any>(
    val targetEntryId: String,
    val scope: String,
    val segmentLabel: String?,
    val installedVersion: String,
    val offeredVersion: String,
    val sourceKey: K,
)

data class ScopedReleaseResult<K : Any>(
    val offers: List<ScopedReleaseOffer<K>>,
    val ambiguousKeys: Set<K>,
)

object ScopedReleaseOffers {
    /** Opening or acting on a row must still name the same exact installed target and provider record. */
    fun <K : Any> select(
        offers: List<ScopedReleaseOffer<K>>, entryId: String, key: K?, version: String?,
        sameReportedVersion: (String, String) -> Boolean,
    ): ScopedReleaseOffer<K>? = offers.singleOrNull {
        it.targetEntryId == entryId && (key == null || it.sourceKey == key) &&
            (version == null || sameReportedVersion(it.offeredVersion, version))
    }


    /**
     * A linked record answers only for the exact scope and installed copies that carry that link.
     * The caller supplies the one existing version comparison policy; order copies newest-first.
     * A key shared between whole-game and part scopes (or between parts) has no proven target.
     * Inconsistent answers cannot be chosen by display name or version similarity.
     */
    fun <K : Any> project(
        copies: List<ScopedInstalledCopy<K>>,
        sameReportedVersion: (String, String) -> Boolean,
        available: (String?, Collection<String>) -> String?,
    ): ScopedReleaseResult<K> {
        val byKey = linkedMapOf<K, MutableList<Pair<ScopedInstalledCopy<K>, ScopedReleaseEvidence<K>>>>()
        for (copy in copies) for (link in copy.links) {
            byKey.getOrPut(link.key) { mutableListOf() }.add(copy to link)
        }
        val ambiguous = mutableSetOf<K>()
        val offers = ArrayList<ScopedReleaseOffer<K>>()
        for ((key, linked) in byKey) {
            val scopes = linked.map { it.first.scope }.distinct()
            val answers = linked.mapNotNull { it.second.version?.takeIf { v -> v.isNotBlank() } }
            val first = answers.firstOrNull()
            if (scopes.size != 1 || (first != null && linked.any { it.second.gone }) ||
                (first != null && answers.any { !sameReportedVersion(first, it) })
            ) {
                ambiguous += key
                continue
            }
            if (first == null) continue
            val installed = linked.filter { it.first.eligible }
            if (installed.isEmpty() || installed.any { it.first.version.isBlank() }) continue
            val offered = available(first, installed.map { it.first.version }) ?: continue
            // The selected row itself must have the exact offered answer. Never substitute a sibling without it.
            val target = installed.firstOrNull { (_, answer) ->
                !answer.gone && answer.version?.let { sameReportedVersion(it, offered) } == true
            }?.first ?: continue
            offers += ScopedReleaseOffer(target.entryId, target.scope, target.segmentLabel, target.version, offered, key)
        }
        return ScopedReleaseResult(offers, ambiguous)
    }
}
