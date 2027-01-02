package dev.droidtop.library.integrations

import dev.droidtop.library.settings.Notice
import dev.droidtop.library.settings.words
import dev.droidtop.runtime.R
import dev.droidtop.library.settings.toUri
import dev.droidtop.library.settings.NoticeItem
import dev.droidtop.library.settings.NoticePlacement
import dev.droidtop.library.settings.NoticeTone
import android.content.Context
import java.io.File
import dev.droidtop.library.settings.ActionItem
import dev.droidtop.library.settings.AsyncActionItem
import dev.droidtop.library.settings.CatalogChip
import dev.droidtop.library.settings.CatalogGroup
import dev.droidtop.library.settings.CatalogItem
import dev.droidtop.library.settings.CatalogScreen
import dev.droidtop.library.settings.ChoiceItem
import dev.droidtop.library.settings.ChoiceOption
import dev.droidtop.library.settings.DocumentPickItem
import dev.droidtop.library.settings.NestedScreenItem
import dev.droidtop.library.settings.SettingsScreenRegistry
import dev.droidtop.library.settings.TextBlockItem
import dev.droidtop.library.settings.TextInputItem
import dev.droidtop.pluginhost.DownloadJobs
import dev.droidtop.pluginhost.PluginJobsCenter
import dev.droidtop.pluginhost.PluginRecord
import dev.droidtop.pluginhost.PluginStore
import dev.droidtop.pluginhost.PluginTrustState
import dev.droidtop.pluginhost.UserOriginKey
import dev.droidtop.pluginhost.UserOriginKeys
import dev.droidtop.shared.trust.Sha256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * Plugins > Add (docs/SPEC.md 12a "The catalog", "Added catalogs"): droidtop's
 * own catalog opens straight from Add ([officialScreen]), and [screen] shows
 * catalogs the person added, review hints from their backup, and the address
 * form. No third-party catalog is promoted by the app. A catalog opens its
 * own screen of plugins -- label, description, an "Unofficial" badge for
 * every catalog but droidtop's, the row's own action (Install / Update to
 * <version> / no action, saying why when there is none) and, above the rows,
 * Install all and Update all. Adding a catalog is one flow however it starts
 * (a restored address, a typed address, a QR code; an action link's `catalog.add` step reviews the same way):
 * fetch, review (its name, its disclaimer, whether it is signed, each origin's
 * key fingerprint) and an explicit Accept; nothing is listed or trusted before
 * that. These are [CatalogScreen]s carried inline by the Plugins screen, which
 * both settings renderers already render, and registered for the link.
 *
 * A catalog's own screen may touch the network (the index fetch,
 * [PluginCatalog.currentIndex], off the main thread via [Dispatchers.IO]),
 * and it is deliberate: that screen's whole job is the catalog, so it is the
 * one place a refresh is automatic; the Plugins screen reads cached copies only.
 */
object PluginCatalogScreen {
    private const val CATALOG_REMOVED = "This plugin catalog is no longer available."
    const val ID = "plugins_catalogs"

    /** The caution card over a catalog's notice; reserved, so no plugin notice can pose as one (plugin-view-limits.json). */
    const val NOTICE_TITLE = "Notice from the list"
    const val CHANGED_NOTICE_TITLE = "The list's notice changed"

    // Buffers between the address field and its action, and the fetched catalog awaiting the person's
    // decision: the same pending-buffer shape "Keys you trust" uses.
    @Volatile private var pendingAddress = ""
    @Volatile private var pendingProposal: PluginCatalog.Proposal? = null

    // Counts fetches, so a catalog fetched again must be read again: the read-gate of its notice is new each time.
    @Volatile private var proposalSerial = 0

    // What was last searched for in each catalog's screen (by source id): kept while the app runs, like the address buffer above.
    private val searches = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The kind each catalog's list is narrowed to (docs/plugin-api.md 1.2, "Categories"), or [ALL_KINDS]. */
    private val kinds = java.util.concurrent.ConcurrentHashMap<String, String>()
    private const val ALL_KINDS = "all"

    /**
     * What the last Install all or Update all of a catalog did (mytop-project/tracker#517), by catalog id: its row goes once
     * nothing is left to do, so the result is a notice in its place, where the cursor already is, until dismissed.
     */
    private val lastBulk = MutableStateFlow<Map<String, PluginCatalog.BulkResult>>(emptyMap())
    private val installing = MutableStateFlow<Set<String>>(emptySet())
    private val installedRevision = MutableStateFlow(0L)

    private fun recordBulkResult(sourceId: String, result: PluginCatalog.BulkResult) {
        lastBulk.update { batches ->
            val previousIds = batches[sourceId]?.changedIds.orEmpty()
            batches + (sourceId to result.copy(changedIds = (previousIds + result.changedIds).distinct()))
        }
    }

    fun installedPluginsChanged() {
        installedRevision.update { it + 1 }
    }

    /**
     * Whether [plugin], listed under [origin], answers a search: every word of [query] is somewhere in its name, id,
     * description or origin, in any case. Pure, over the index already in memory: a search never asks the network.
     */
    internal fun matchesQuery(plugin: PluginCatalogPlugin, origin: String, query: String, catalogName: String? = null): Boolean =
        matchesWords(query, listOf(plugin.label, plugin.id, plugin.summary, plugin.description, origin, catalogName))

    /** Whether every word of [query] is somewhere in [fields], in any case; a blank query matches everything. Pure. */
    internal fun matchesWords(query: String, fields: List<String?>): Boolean {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val haystack = fields.filterNotNull().joinToString(" ").lowercase()
        return words.all { it in haystack }
    }

    /**
     * The Plugins page's search over the catalogs (mytop-project/tracker#513): every plugin a catalog lists, as last fetched
     * (never a network call), that answers [query] and is not installed, each the same row its catalog shows. The
     * installed ones are the page's own cards. Disk; call off the main thread.
     */
    fun searchRows(context: Context, query: String): List<CatalogItem> {
        if (query.isBlank()) return emptyList()
        val installed = PluginStore.installed(context).associateBy { it.manifest.id }
        val userKeys = UserOriginKeys.load(UserOriginKeys.storeFile(context))
        val matches = linkedMapOf<String, Pair<Int, CatalogItem>>()
        for (listing in PluginCatalog.listings(context)) {
            for (origin in listing.index.origins) {
                val state = PluginCatalog.originState(listing.source, origin, userKeys)
                val offered = state == PluginCatalog.OriginState.Offered
                for (plugin in origin.plugins) {
                    if (plugin.id in installed || !matchesQuery(plugin, origin.origin, query, listing.source.name)) continue
                    val release = if (offered) PluginCatalog.latest(plugin, PluginCatalog.channelFor(listing.source, plugin.id)) else null
                    val priority = when {
                        release != null && release.incompatibility() == null -> 2
                        offered -> 1
                        else -> 0
                    }
                    val existing = matches[plugin.id]
                    if (existing == null || priority > existing.first) {
                        matches[plugin.id] = priority to rowFor(listing.source, origin, state, plugin, null, null)
                    }
                }
            }
        }
        return matches.values.map { it.second }
    }

    /** Whether the installed plugin [record] answers [query], the same way a catalog's plugins do. Pure. */
    fun matchesInstalled(record: PluginRecord, query: String): Boolean =
        record.manifest.let { matchesWords(query, listOf(it.label, it.id, it.presentation.summary, it.description, it.origin)) }

    fun screen(): CatalogScreen = CatalogScreen(
        id = ID,
        title = "More catalogs",
        needsNetwork = true,
        subtitle = "Unofficial, not checked by OniiDroid",
        groups = { context -> catalogsGroups(context) },
    )

    /** droidtop's own catalog: what Plugins > Add opens first. */
    fun officialScreen(): CatalogScreen = catalogScreen(PluginCatalogSources.OFFICIAL_ID, "OniiDroid plugins")

    /** The Plugins screen row's value. Disk; call off the main thread. */
    fun summary(context: Context): String {
        val added = PluginCatalogSources.added(PluginCatalogSources.storeFile(context)).size
        return if (added == 0) "None added" else "$added added"
    }

    private fun slug(id: String): String = Sha256.hex(id.toByteArray()).take(12)

    private suspend fun catalogsGroups(context: Context): List<CatalogGroup> = withContext(Dispatchers.IO) {
        val added = PluginCatalogSources.added(PluginCatalogSources.storeFile(context))
        val restored = PluginRestoreHints.read(File(context.filesDir, PluginRestoreHints.FILE_NAME))
            .missingCatalogs(added.mapNotNull { source -> source.indexUrl?.let { source.id to it } }.toSet())
        val proposal = pendingProposal
        // The review is the whole screen while there is one: the notice and its Accept are never below a form.
        if (proposal != null) return@withContext listOf(proposalGroup(proposal))
        listOfNotNull(
            if (added.isEmpty()) {
                null
            } else {
                CatalogGroup(
                    id = "plugins_catalogs_list",
                    title = "Your catalogs",
                    items = added.map { source ->
                        NestedScreenItem(
                            id = "plugins_catalog_${slug(source.id)}",
                            title = source.name,
                            subtitle = "Unofficial · ${source.indexUrl}",
                            inline = catalogScreen(source.id, source.name),
                            chip = chipFor(source),
                        )
                    },
                )
            },
            restored.takeIf { it.isNotEmpty() }?.let { catalogs ->
                CatalogGroup(
                    id = "plugins_catalogs_restore",
                    title = words(R.string.plugin_restore_catalogs),
                    items = catalogs.map { catalog ->
                        AsyncActionItem(
                            id = "plugins_catalog_restore_${slug(catalog.id + catalog.indexUrl)}",
                            title = catalog.name,
                            subtitle = catalog.indexUrl,
                            chip = UNOFFICIAL,
                            value = words(R.string.plugin_catalog_review),
                            run = { ctx, onStatus ->
                                pendingAddress = catalog.indexUrl
                                fetch(ctx, catalog.indexUrl, onStatus)
                            },
                        )
                    },
                )
            },
            CatalogGroup(
                id = "plugins_catalogs_add",
                title = "Add by address",
                items = listOf(
                    TextBlockItem(
                        id = "plugins_catalogs_manual_notice",
                        text = words(R.string.plugin_catalog_manual_notice),
                    ),
                    TextInputItem(
                        id = "plugins_catalogs_add_address",
                        title = "Catalog address",
                        subtitle = "Enter a GitHub repository or index.json address.",
                        value = pendingAddress,
                        onChange = { _, v -> pendingAddress = v.trim() },
                    ),
                    AsyncActionItem(
                        id = "plugins_catalogs_add_fetch",
                        title = "Fetch catalog",
                        subtitle = "Review the catalog before adding it.",
                        run = { ctx, onStatus -> fetch(ctx, pendingAddress, onStatus) },
                    ),
                    DocumentPickItem(
                        id = "plugins_catalogs_add_qr",
                        title = "Read a QR code",
                        mimeType = "image/*",
                        onPicked = { ctx, catalogUri ->
                            val uri = catalogUri.toUri()
                            val text = PluginCatalogSources.qrText(ctx, uri)
                            if (text == null) {
                                "No QR code found in that image"
                            } else {
                                // A catalog's QR code carries its action link (the README's, docs/SPEC.md 12a "Action links"), an older
                                // add-catalog link, or just its address; here only the catalog it adds is read.
                                pendingAddress = ActionLinks.catalogAddress(text) ?: text.trim()
                                fetch(ctx, pendingAddress) {}
                            }
                        },
                    ),
                ),
            ),
        )
    }

    private suspend fun fetch(context: Context, address: String, onStatus: (String) -> Unit): String {
        if (address.isBlank()) return "Enter an address first"
        onStatus("Fetching")
        return when (val result = PluginCatalog.propose(context, address)) {
            is PluginCatalog.ProposeResult.Failed -> {
                pendingProposal = null
                result.reason
            }
            is PluginCatalog.ProposeResult.Ready -> {
                pendingProposal = result.proposal
                proposalSerial++
                "Fetched \"${result.proposal.info.name}\". Read its notice on this screen; nothing is added until you accept it."
            }
        }
    }

    /**
     * The review before adding, as one screen (docs/SPEC.md 12a "Added catalogs"): the catalog's name and an "Unofficial" chip,
     * its notice in full above Accept (Accept opens once the text was scrolled to its end or three seconds after it was
     * shown), then its address, whether it is signed and every key fingerprint as rows, and Discard. Plain words: a
     * "publisher" is an origin, and a fingerprint is what a key is called when two are compared.
     */
    internal fun proposalGroup(proposal: PluginCatalog.Proposal): CatalogGroup {
        val newOrigins = proposal.origins.count { it.existing == null && it.keyBase64 != null }
        val gate = "plugins_catalogs_proposal_read_$proposalSerial"
        return CatalogGroup(
            id = "plugins_catalogs_proposal",
            title = words(R.string.plugin_catalog_review),
            chips = listOf(CatalogChip("Unofficial")),
            items = buildList {
                // U2 (docs/SPEC.md 7k, "Notices"): the caution banner; the address and signature are the rows below.
                add(
                    NoticeItem(
                        id = "plugins_catalogs_proposal_who",
                        notice = Notice(
                            tone = NoticeTone.Caution,
                            title = "Unofficial list",
                            body = words(R.string.plugin_catalog_unofficial_warning),
                            details = words(R.string.plugin_catalog_unofficial_details, proposal.indexUrl),
                        ),
                        placement = NoticePlacement.Page,
                    ),
                )
                addAll(noticeItems("plugins_catalogs_proposal_notice", proposal.info.name, false, proposal.disclaimer.text, gate))
                add(ActionItem(id = "plugins_catalogs_proposal_address", title = proposal.indexUrl.removePrefix("https://")))
                add(
                    ActionItem(
                        id = "plugins_catalogs_proposal_signed",
                        title = words(R.string.plugin_catalog_signature),
                        subtitle = words(if (proposal.signed) R.string.plugin_catalog_signature_verified_detail else R.string.plugin_catalog_signature_unsigned_detail),
                        value = words(if (proposal.signed) R.string.plugin_catalog_signature_verified else R.string.plugin_catalog_signature_unsigned),
                    ),
                )
                proposal.info.keyBase64?.let { master ->
                    add(
                        ActionItem(
                            id = "plugins_catalogs_proposal_catalog_key",
                            title = "Catalog key",
                            subtitle = words(R.string.plugin_catalog_key_refresh),
                            value = UserOriginKeys.fingerprint(master) ?: words(R.string.plugin_catalog_key_unreadable),
                        ),
                    )
                }
                proposal.origins.forEach { origin -> add(originRow(origin)) }
                add(
                    AsyncActionItem(
                        id = "plugins_catalogs_proposal_accept",
                        title = words(R.string.plugin_catalog_accept),
                        subtitle = words(R.string.plugin_catalog_accept_detail),
                        gate = gate,
                        confirmTitle = "Accept the notice of \"${proposal.info.name}\"" +
                            (if (newOrigins > 0) " and trust its $newOrigins publisher${if (newOrigins == 1) "" else "s"}?" else "?"),
                        run = { ctx, _ ->
                            val message = PluginCatalog.accept(ctx, proposal)
                            pendingProposal = null
                            pendingAddress = ""
                            message
                        },
                    ),
                )
                add(
                    ActionItem(
                        id = "plugins_catalogs_proposal_discard",
                        title = "Discard",
                        run = { _ -> pendingProposal = null },
                    ),
                )
            },
        )
    }

    /**
     * A catalog's notice (its `disclaimer`, mytop-project/tracker#521 item 10): droidtop's own caution card titled
     * [NOTICE_TITLE] and marked as from [catalogName], then the text shown whole, a paragraph per row (the pad steps
     * through them), the last one marking the end of the text for [gate]. The card says the condition in droidtop's
     * words; the text is the catalog's own, which a plugin never repeats ([NOTICE_TITLE] is reserved).
     */
    private fun noticeItems(idPrefix: String, catalogName: String, changed: Boolean, text: String, gate: String?): List<CatalogItem> {
        val paragraphs = text.trim().split(Regex("\\n+")).map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf(text.trim()) }
        val card = NoticeItem(
            id = "${idPrefix}_card",
            notice = Notice(
                tone = NoticeTone.Caution,
                title = if (changed) CHANGED_NOTICE_TITLE else NOTICE_TITLE,
                body = if (gate != null) words(R.string.plugin_catalog_read_notice) else null,
                source = catalogName,
            ),
        )
        return listOf(card) + paragraphs.mapIndexed { index, paragraph ->
            TextBlockItem(
                id = "${idPrefix}_$index",
                title = "",
                text = paragraph,
                gate = gate,
                last = index == paragraphs.lastIndex,
            )
        }
    }

    /** One publisher's key as a row: its name and what accepting does with it in the title, the key's fingerprint in the value column. */
    private fun originRow(origin: PluginCatalog.ProposedOrigin): ActionItem {
        val key = origin.keyBase64
        val fingerprint = key?.let { UserOriginKeys.fingerprint(it) } ?: words(R.string.plugin_catalog_key_unreadable)
        val existing = origin.existing
        val status = when {
            key == null -> words(R.string.plugin_catalog_origin_no_key)
            existing == null -> words(R.string.plugin_catalog_origin_new)
            UserOriginKeys.keySha256(existing.keyBase64) == UserOriginKeys.keySha256(key) -> words(R.string.plugin_catalog_origin_trusted)
            else -> words(R.string.plugin_catalog_origin_different, UserOriginKeys.fingerprint(existing.keyBase64) ?: words(R.string.plugin_catalog_key_unreadable))
        }
        return ActionItem(
            id = "plugins_catalogs_proposal_origin_${origin.origin}",
            title = words(R.string.plugin_catalog_publisher, origin.origin),
            subtitle = status,
            value = fingerprint,
        )
    }

    // ------------------------------------------------------------------
    // One catalog's own screen.
    // ------------------------------------------------------------------

    fun catalogScreen(sourceId: String, name: String): CatalogScreen = CatalogScreen(
        id = "plugins_catalog_screen_${slug(sourceId)}",
        title = name,
        needsNetwork = true,
        subtitle = if (sourceId == PluginCatalogSources.OFFICIAL_ID) null else "Unofficial",
        groups = { context -> catalogGroups(context, sourceId) },
        live = PluginJobsCenter.entries().map { entries ->
            DownloadJobs.updateJobs(entries).filter { (tag, job) -> tag.startsWith("plugin:") && !job.done }
        }.distinctUntilChanged()
            .combine(lastBulk.map { it[sourceId] }.distinctUntilChanged()) { _, _ -> Unit }
            .combine(installing.map { sourceId in it }.distinctUntilChanged()) { _, _ -> Unit }
            .combine(installedRevision) { _, _ -> Unit },
    )

    private fun removedCatalog() = listOf(
        CatalogGroup(
            id = "plugins_catalog_gone",
            title = null,
            items = listOf(ActionItem(id = "plugins_catalog_gone_row", title = "This catalog was removed")),
        ),
    )

    private suspend fun catalogGroups(context: Context, sourceId: String): List<CatalogGroup> = withContext(Dispatchers.IO) {
        val source = PluginCatalogSources.byId(context, sourceId) ?: return@withContext removedCatalog()
        val jobs = DownloadJobs.updateJobs().filter { (tag, job) -> tag.startsWith("plugin:") && !job.done }
        val batchRunning = sourceId in installing.value
        val load = PluginCatalog.currentIndex(context, source, refreshStale = jobs.isEmpty() && !batchRunning)
        // Read again: a fetch may have recorded the catalog's signing key.
        val current = PluginCatalogSources.byId(context, sourceId) ?: return@withContext removedCatalog()
        val installed = PluginStore.installed(context).associateBy { it.manifest.id }
        val userKeys = UserOriginKeys.load(UserOriginKeys.storeFile(context))
        val index = load.index
        val query = searches[sourceId].orEmpty()
        val present = index?.origins.orEmpty().flatMap { it.plugins }.map { it.category }.toSet()
        val categories = dev.droidtop.pluginhost.PluginPresentation.CATEGORIES.filter { it in present }
        val kind = kinds[sourceId]?.takeIf { categories.size > 1 && it in categories } ?: ALL_KINDS
        val bulkResult = lastBulk.value[sourceId]
        val top = buildList<CatalogItem> {
            if (batchRunning) {
                add(ActionItem(
                    id = "plugins_catalog_install_all_$sourceId",
                    title = words(R.string.plugin_catalog_batch_working),
                    progress = -1f,
                ))
            } else if (index != null && PluginCatalog.listable(current, index)) {
                val installedList = installed.values.toList()
                val toInstall = PluginCatalog.installable(current, index, installedList, userKeys).size
                val toUpdate = PluginCatalog.offersFor(installedList, listOf(PluginCatalog.Listing(current, index)), userKeys).size
                if (toInstall > 0) {
                    add(
                        AsyncActionItem(
                            id = "plugins_catalog_install_all_$sourceId",
                            title = "Install all",
                            value = toInstall.toString(),
                            run = install@{ ctx, onStatus ->
                                if (sourceId in installing.getAndUpdate { it + sourceId }) {
                                    "An install batch is already running."
                                } else {
                                    try {
                                        val source = PluginCatalogSources.byId(ctx, sourceId) ?: return@install CATALOG_REMOVED
                                        PluginCatalog.installAll(ctx, source, onStatus)
                                            .also { result -> recordBulkResult(sourceId, result) }.summary
                                    } finally {
                                        installing.update { it - sourceId }
                                    }
                                }
                            },
                        ),
                    )
                }
                if (toUpdate > 0) {
                    add(
                        AsyncActionItem(
                            id = "plugins_catalog_update_all_$sourceId",
                            title = "Update all",
                            value = toUpdate.toString(),
                            run = update@{ ctx, onStatus ->
                                if (sourceId in installing.getAndUpdate { it + sourceId }) {
                                    return@update "A catalog batch is already running."
                                }
                                try {
                                    val source = PluginCatalogSources.byId(ctx, sourceId) ?: return@update CATALOG_REMOVED
                                    PluginCatalog.updateAll(ctx, onStatus, only = source)
                                        .also { result -> recordBulkResult(sourceId, result) }.summary
                                } finally {
                                    installing.update { it - sourceId }
                                }
                            },
                        ),
                    )
                }
            }
            bulkResult?.takeUnless { batchRunning }?.changedIds.orEmpty().asSequence()
                .mapNotNull { installed[it] }
                .filter { it.trust == PluginTrustState.PENDING }
                .forEach { plugin ->
                    val id = plugin.manifest.id
                    val approval = SettingsScreenRegistry.get(AcquireContentSources.PLUGINS_SCREEN_ID, id)
                        ?: return@forEach
                    add(
                        NestedScreenItem(
                            id = "plugins_catalog_review_approval_${sourceId}_$id",
                            title = "Review plugin approval",
                            subtitle = approval.title,
                            inline = approval,
                        ),
                    )
                }
            bulkResult?.takeUnless { batchRunning }?.summary?.takeIf { it.isNotEmpty() }?.let { said ->
                add(
                    NoticeItem(
                        id = "plugins_catalog_bulk_result_$sourceId",
                        notice = Notice(
                            tone = if (bulkResult?.incomplete == true) NoticeTone.Caution else NoticeTone.Info,
                            title = words(if (bulkResult?.incomplete == true) R.string.plugin_catalog_batch_incomplete else R.string.plugin_catalog_batch_finished),
                            body = said,
                            action = dev.droidtop.library.settings.NoticeAction("OK") {
                                lastBulk.update { batches ->
                                    val current = batches[sourceId]
                                    if (current != null && current === bulkResult) {
                                        batches + (sourceId to current.copy(summary = ""))
                                    } else {
                                        batches
                                    }
                                }
                            },
                        ),
                    ),
                )
            }
            if (index != null && PluginCatalog.listable(current, index)) {
                add(
                    TextInputItem(
                        id = "plugins_catalog_search",
                        title = "Search",
                        value = query,
                        search = true,
                        onChange = { _, value -> searches[sourceId] = value.trim() },
                    ),
                )
            }
            if (index != null && PluginCatalog.listable(current, index)) {
                if (categories.size > 1) {
                    add(
                        ChoiceItem(
                            id = "plugins_catalog_category",
                            title = "Kind",
                            options = listOf(ChoiceOption(ALL_KINDS, "All")) + categories.map {
                                ChoiceOption(it, dev.droidtop.pluginhost.PluginPresentation.CATEGORY_LABELS.getValue(it))
                            },
                            current = kind,
                            onSelect = { _, value -> kinds[sourceId] = value },
                        ),
                    )
                }
                add(
                    ChoiceItem(
                        id = "plugins_catalog_channel_$sourceId",
                        title = "Channel",
                        subtitle = words(R.string.plugin_catalog_channel_summary),
                        options = PluginChannel.entries.map { ChoiceOption(it.id, it.label) },
                        current = PluginChannels.forContext(context).catalog(sourceId).id,
                        onSelect = { ctx, value -> PluginChannel.of(value)?.let { PluginChannels.forContext(ctx).setCatalog(sourceId, it) } },
                    ),
                )
            }
            add(
                AsyncActionItem(
                    id = "plugins_catalog_refresh",
                    title = "Refresh catalog",
                    run = refresh@{ ctx, _ ->
                        val source = PluginCatalogSources.byId(ctx, sourceId) ?: return@refresh CATALOG_REMOVED
                        PluginCatalog.refresh(ctx, source)
                    },
                ),
            )
            load.note?.let { note ->
                add(ActionItem(id = "plugins_catalog_note", title = "Catalog status", subtitle = note))
            }
            if (index == null) {
                add(
                    ActionItem(
                        id = "plugins_catalog_empty",
                        title = if (load.published) "Catalog unavailable" else "No catalog is published yet",
                        subtitle = if (load.published) words(R.string.plugin_catalog_refresh_retry) else null,
                    ),
                )
            }
        }
        val groups = mutableListOf(CatalogGroup(id = "plugins_catalog_top", title = null, items = top))
        if (index != null && !PluginCatalog.listable(current, index)) {
            groups += disclaimerChangedGroup(current, index)
        } else if (index != null) {
            if (!current.official) {
                originDecisions(current, index, userKeys)?.let { groups += it }
            }
            val rows = index.origins.flatMap { origin ->
                val state = PluginCatalog.originState(current, origin, userKeys)
                origin.plugins.filter { matchesQuery(it, origin.origin, query) && (kind == ALL_KINDS || it.category == kind) }.map { plugin ->
                    val record = installed[plugin.id]
                    val release = PluginCatalog.latest(plugin, PluginCatalog.channelFor(current, plugin.id))
                    val job = release?.let { jobs[UpdateTags.plugin(plugin.id, it.version)] }
                    rowFor(current, origin, state, plugin, record, record?.let { PluginStore.iconFile(context, it) }, job)
                }
            }
            groups += CatalogGroup(
                id = "plugins_catalog_list",
                title = if (query.isBlank()) "Plugins" else "Plugins matching \"$query\"",
                items = when {
                    rows.isNotEmpty() -> rows
                    query.isNotBlank() || kind != ALL_KINDS -> listOf(
                        ActionItem(
                            id = "plugins_catalog_search_none",
                            title = "Clear search and filters",
                            subtitle = "No plugins match",
                            run = {
                                searches.remove(sourceId)
                                kinds.remove(sourceId)
                            },
                        ),
                    )
                    else -> listOf(ActionItem(id = "plugins_catalog_empty", title = "No plugins in this catalog"))
                },
            )
        }
        if (!current.official) groups += aboutGroup(current, index)
        groups
    }

    /** A newer disclaimer than the one accepted: its text above Accept, which opens once the text was read, and nothing listed until then. */
    private fun disclaimerChangedGroup(source: PluginCatalogSource, index: PluginCatalogIndex): CatalogGroup {
        val disclaimer = index.disclaimer!!
        val gate = "plugins_catalog_disclaimer_read_${slug(source.id)}_${disclaimer.version}"
        return CatalogGroup(
            id = "plugins_catalog_disclaimer_changed",
            title = "The notice changed",
            chips = listOf(CatalogChip("Unofficial")),
            items = noticeItems("plugins_catalog_disclaimer_new", source.name, true, disclaimer.text, gate) + listOf(
                AsyncActionItem(
                    id = "plugins_catalog_disclaimer_accept",
                    title = "Accept",
                    gate = gate,
                    confirmTitle = "Accept the new notice of \"${source.name}\"?",
                    run = { ctx, _ ->
                        PluginCatalog.acceptDisclaimer(ctx, PluginCatalogSources.byId(ctx, source.id) ?: source, disclaimer.version)
                        "Accepted. \"${source.name}\" is listed again"
                    },
                ),
            ),
        )
    }

    /** Origins that need the person: new in the catalog since it was accepted, a changed key, or revoked. */
    private fun originDecisions(source: PluginCatalogSource, index: PluginCatalogIndex, userKeys: Map<String, UserOriginKey>): CatalogGroup? {
        val items = index.origins.mapNotNull { origin ->
            val fingerprint = origin.keyBase64?.let(UserOriginKeys::fingerprint) ?: "unreadable"
            when (val state = PluginCatalog.originState(source, origin, userKeys)) {
                PluginCatalog.OriginState.NotTrusted -> AsyncActionItem(
                    id = "plugins_catalog_trust_${origin.origin}",
                    title = "Trust origin \"${origin.origin}\"",
                    subtitle = "Key $fingerprint · unofficial, not checked",
                    // The fingerprint first: an armed row on the handheld shows this question in two lines at most.
                    confirmTitle = "Trust key $fingerprint for origin \"${origin.origin}\" from \"${source.name}\"?",
                    run = { ctx, _ -> PluginCatalog.trustOrigin(ctx, source, origin.origin, origin.keyBase64) },
                )
                is PluginCatalog.OriginState.KeyChanged -> {
                    val trusted = UserOriginKeys.fingerprint(state.stored.keyBase64) ?: "unreadable"
                    AsyncActionItem(
                        id = "plugins_catalog_changed_${origin.origin}",
                        title = "\"${origin.origin}\" has a new key",
                        subtitle = "Was $trusted, now $fingerprint. Trust it only if the publisher said so",
                        confirmTitle = "Trust new key $fingerprint for \"${origin.origin}\" in place of $trusted? Its plugins keep " +
                            "their approval and permissions." + if (source.indexSigned) "" else " This catalog's index is not signed.",
                        run = { ctx, _ -> PluginCatalog.replaceOriginKey(ctx, source, origin.origin, origin.keyBase64) },
                    )
                }

                else -> null
            }
        }
        return if (items.isEmpty()) null else CatalogGroup(id = "plugins_catalog_origins", title = "Origins", items = items)
    }

    /** An added catalog's own facts, its disclaimer, and Remove. */
    private fun aboutGroup(source: PluginCatalogSource, index: PluginCatalogIndex?): CatalogGroup = CatalogGroup(
        id = "plugins_catalog_about",
        title = "About this catalog",
        items = buildList {
            add(
                ActionItem(
                    id = "plugins_catalog_about_where",
                    title = "Unofficial",
                    subtitle = buildString {
                        append("Not checked by droidtop. Index ").append(source.indexUrl)
                        source.homepage?.let { append(". Home ").append(it) }
                        append(". ")
                        append(
                            (source.masterKeyBase64?.let { "Master key ${UserOriginKeys.fingerprint(it)}. " } ?: "No master key. ") +
                                (if (source.indexSigned) "Index signed" else "Index not signed"),
                        )
                    },
                ),
            )
            index?.disclaimer?.let { addAll(noticeItems("plugins_catalog_about_disclaimer", source.name, false, it.text, null)) }
            add(
                AsyncActionItem(
                    id = "plugins_catalog_remove",
                    title = "Remove this catalog",
                    subtitle = words(R.string.plugin_catalog_remove_detail),
                    confirmTitle = "Remove \"${source.name}\"?",
                    run = { ctx, _ ->
                        if (source.id in installing.getAndUpdate { it + source.id }) {
                            "Wait for the catalog batch to finish before removing this catalog."
                        } else {
                            try {
                                val removed = PluginCatalog.removeCatalog(ctx, source)
                                lastBulk.update { it - source.id }
                                searches.remove(source.id)
                                kinds.remove(source.id)
                                if (removed) "Removed" else "Already removed"
                            } finally {
                                installing.update { it - source.id }
                            }
                        }
                    },
                ),
            )
        },
    )

    private val UNOFFICIAL = dev.droidtop.library.settings.RowTag.UNOFFICIAL

    private fun chipFor(source: PluginCatalogSource): dev.droidtop.library.settings.RowTag? = if (source.official) null else UNOFFICIAL

    /**
     * One plugin of a catalog (mytop-project/tracker#514): its name, its one-line summary and what pressing on would do, and
     * a page of its own with the whole description, who makes it and which catalog lists it, then the action. Nothing is
     * stitched onto the summary: the maker and the catalog are fields of the page, and the description is never a tooltip.
     */
    private fun rowFor(
        source: PluginCatalogSource,
        origin: PluginCatalogOrigin,
        state: PluginCatalog.OriginState,
        plugin: PluginCatalogPlugin,
        installed: PluginRecord?,
        // The installed plugin's own icon; the catalog index carries none, so a plugin not installed has none yet.
        iconFile: String?,
        job: PluginJobsCenter.Entry? = null,
    ): CatalogItem {
        val channel = PluginCatalog.channelFor(source, plugin.id)
        val action = actionFor(source, channel, state, plugin, installed)
        val id = "plugins_catalog_${plugin.id}"
        val conflict = PluginCatalog.hasOrderConflict(plugin)
        val incompatible = PluginCatalog.latest(plugin, channel)?.incompatibility()
        val page = CatalogScreen(
            id = "${id}_page",
            title = plugin.label,
            subtitle = plugin.summary,
            groups = {
                listOf(
                    CatalogGroup(
                        id = "${id}_about",
                        title = null,
                        items = listOfNotNull(
                            (plugin.description ?: plugin.summary)?.let { TextBlockItem(id = "${id}_description", text = it) },
                            ActionItem(id = "${id}_maker", title = "Made by", value = plugin.publisher ?: origin.origin),
                            ActionItem(id = "${id}_from", title = "Listed in", value = if (source.official) "OniiDroid's catalog" else source.name, chip = chipFor(source)),
                            ActionItem(id = "${id}_channel", title = "Release channel", value = channel.label),
                            incompatible?.let { why ->
                                NoticeItem(
                                    id = "${id}_incompatible",
                                    notice = Notice(tone = NoticeTone.Danger, title = "Incompatible with your version", body = why.replaceFirstChar { it.uppercase() }),
                                )
                            },
                            if (conflict) {
                                NoticeItem(
                                    id = "${id}_conflict",
                                    notice = Notice(
                                        tone = NoticeTone.Caution,
                                        title = "No release offered",
                                        body = "The catalog's versions and dates disagree.",
                                    ),
                                )
                            } else {
                                null
                            },
                        ),
                    ),
                    CatalogGroup(id = "${id}_action", title = null, items = listOf(action)),
                )
            },
        )
        return NestedScreenItem(
            id = id,
            title = plugin.label,
            subtitle = plugin.summary ?: plugin.description?.substringBefore(". ")?.take(120) ?: "No description",
            inline = page,
            valueLabel = { job?.statusLine ?: action.value },
            progress = job?.let { if (it.percent < 0) -1f else it.percent / 100f },
            chip = if (incompatible != null) dev.droidtop.library.settings.RowTag.INCOMPATIBLE else chipFor(source),
            iconFile = iconFile,
            // The summary is always under the name (#514), not only in Info.
            summaryShown = true,
        )
    }

    /** The plugin page's one action: install, update, or why neither can happen. */
    private fun actionFor(
        source: PluginCatalogSource,
        channel: PluginChannel,
        state: PluginCatalog.OriginState,
        plugin: PluginCatalogPlugin,
        installed: PluginRecord?,
    ): CatalogItem {
        val offered = state == PluginCatalog.OriginState.Offered
        val latest = PluginCatalog.latest(plugin, channel)
        val isUpdate = offered && installed != null && latest != null && PluginCatalog.updateFor(plugin, installed, channel) != null
        val id = "plugins_catalog_${plugin.id}_action"
        suspend fun installCurrent(ctx: Context, release: PluginCatalogRelease, onStatus: (String) -> Unit): String {
            val current = PluginCatalogSources.byId(ctx, source.id) ?: return CATALOG_REMOVED
            if (PluginCatalog.channelFor(current, plugin.id) != channel) {
                return "The release channel changed. Reopen the plugin details and try again."
            }
            return PluginCatalog.install(ctx, plugin, release, onStatus)
        }
        return when {
            isUpdate -> AsyncActionItem(
                id = id,
                title = "Update",
                value = "Update to ${latest!!.version}",
                run = { ctx, onStatus -> installCurrent(ctx, latest!!, onStatus) },
            )
            installed != null -> ActionItem(id = id, title = words(R.string.plugin_catalog_installed), value = words(R.string.plugin_catalog_version, installed.manifest.version))
            latest?.incompatibility() != null -> ActionItem(
                id = id,
                title = "Incompatible with your version",
                subtitle = latest.incompatibility()!!.replaceFirstChar { it.uppercase() },
                value = "Can't install ${latest.version}",
            )
            offered && latest != null -> AsyncActionItem(
                id = id,
                title = "Install",
                value = "Install ${latest.version}",
                run = { ctx, onStatus -> installCurrent(ctx, latest, onStatus) },
            )
            !offered -> ActionItem(
                id = id,
                title = words(R.string.plugin_catalog_unavailable),
                value = when (state) {
                    PluginCatalog.OriginState.NotTrusted -> words(R.string.plugin_catalog_trust_key_first)
                    is PluginCatalog.OriginState.KeyChanged -> words(R.string.plugin_catalog_key_changed)
                    is PluginCatalog.OriginState.Superseded -> words(R.string.plugin_catalog_key_refresh_needed)
                    is PluginCatalog.OriginState.Unusable -> "Not available (${state.reason})"
                    PluginCatalog.OriginState.Offered -> ""
                },
            )
            else -> TextBlockItem(id = id, text = "No release is available on ${channel.label} yet.")
        }
    }
}
