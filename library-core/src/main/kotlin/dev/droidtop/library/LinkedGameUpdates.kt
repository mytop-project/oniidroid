package dev.droidtop.library

import dev.droidtop.library.scraper.isPcOrEngineGame

/** Exact linked-source offers for the same installed scope, independent of native store jobs. */
fun LibraryGameGroup.linkedSourceUpdates(links: Map<String, List<SourceLink>>): ScopedReleaseResult<SourceKey> {
    val copies = ArrayList<ScopedInstalledCopy<SourceKey>>()
    fun versions(scope: String, label: String?, versions: List<GameVersion>) {
        for (version in versions.sortedWith(GameVersion.NEWEST_FIRST)) for (copy in version.copies.sortedBy { it.path }) {
            val entry = entriesByPath[copy.path]
            copies += ScopedInstalledCopy(
                entryId = copy.path,
                scope = scope,
                segmentLabel = label,
                version = version.version,
                eligible = copy.installed && entry != null && !entry.hidden && !entry.missing &&
                    entry.isPcOrEngineGame && entry.groupingPath() != null && PcSource.of(entry) is PcSource.Folder,
                links = links[copy.path].orEmpty().filterNot { it.source.startsWith("computer:") }.map {
                    ScopedReleaseEvidence(it.key, it.answer?.version, it.answer?.gone == true)
                },
            )
        }
    }
    versions("whole", null, game.versions)
    for (segment in game.segments) {
        val part = GameNaming.Segment(segment.label, segment.order)
        val key = GameNaming.segmentKey(part)
        versions("part:$key", GameNaming.partLabel(part), segment.versions)
    }
    return ScopedReleaseOffers.project(copies, GameUpdates::sameReportedVersion, GameUpdates::available)
}

/** A store's own authoritative update job is independent of the linked-source offers. */
fun LibraryGameGroup.storeUpdateEntry(): LibraryEntry? = entriesByPath.values.firstOrNull { entry ->
    val info = entry.pcInfo
    !entry.hidden && !entry.missing && info != null && info.installPath != null && info.storeId != null &&
        GameUpdates.forStore(info) != null
}
