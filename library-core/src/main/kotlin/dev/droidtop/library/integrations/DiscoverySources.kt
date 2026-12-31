package dev.droidtop.library.integrations

/**
 * The discovery sources group of Game sources and of Downloads and Updates' Sources: the installed plugins that can
 * search for games, each once, ready or blocked, from the same registry the one search reads
 * ([AcquireContentSources.listings]); nothing is invented here (docs/SPEC.md 7g, "Finding games to add").
 *
 * A plugin that provides both a search source and a store (`library.stores`, [PluginStoreLibrary]) is one plugin
 * with two jobs. Its store keeps its row among the stores; here it is one row, saying it is also a store, so a
 * plugin registered as a store is never listed twice in the sources group. A plugin that is only a store has no
 * row here: its store row already stands for it.
 */
data class DiscoveryRow(
    val pluginId: String,
    val label: String,
    val state: SourceState,
    /** The store ids this same plugin registers (its `library.stores` entries); empty for a plain source. */
    val storeIds: List<String>,
) {
    /** Ready to be searched: the plugin runs. Whether the person allowed it to give games is [AcquireContentSources.blockedScreen]'s. */
    val ready: Boolean get() = state == SourceState.READY

    /** The row's value column: the state in words, and that it is also a store when it is one. */
    val value: String
        get() {
            val state = SourceListing.labelOf(state)
            return if (storeIds.isEmpty()) state else "$state · also a store"
        }
}

object DiscoverySources {
    /**
     * One row per plugin in [listings], by plugin id and in label order, each carrying the stores [storePlugins]
     * (store id to the plugin that provides it) registers for it. A second listing of one plugin is dropped, never
     * shown twice. A store whose plugin is not in [listings] adds no row. Pure.
     */
    fun rows(listings: List<SourceListing>, storePlugins: Map<String, String>): List<DiscoveryRow> {
        val storesOf = storePlugins.entries.groupBy({ it.value }, { it.key })
        return listings
            .distinctBy { it.pluginId }
            .sortedWith(compareBy({ it.label.lowercase() }, { it.pluginId }))
            .map { DiscoveryRow(it.pluginId, it.label, it.state, storesOf[it.pluginId].orEmpty().sorted()) }
    }

    /** The group's one status line for Game sources: how many are ready, and how many wait or are off. */
    fun summary(rows: List<DiscoveryRow>): String {
        val ready = rows.count { it.ready }
        val blocked = rows.size - ready
        return when {
            rows.isEmpty() -> "No search source installed"
            blocked == 0 -> if (ready == 1) "1 source ready" else "$ready sources ready"
            else -> "$ready ready · $blocked blocked"
        }
    }
}
