import re

path = "/root/wt-acquireui/app/src/main/kotlin/dev/droidtop/app/settings/AppSettingsCatalogs.kt"
s = open(path, encoding="utf-8").read()

# 1) imports
old_imports = "import dev.droidtop.library.integrations.IntegrationCapability\nimport dev.droidtop.library.integrations.IntegrationPlaceholders\nimport dev.droidtop.library.integrations.IntegrationStore\n"
assert old_imports in s
new_imports = old_imports + (
    "import dev.droidtop.library.integrations.AcquireContentJob\n"
    "import dev.droidtop.library.integrations.AcquireContentResult\n"
    "import dev.droidtop.library.integrations.AcquireContentSource\n"
    "import dev.droidtop.library.integrations.AcquireContentSources\n"
)
s = s.replace(old_imports, new_imports, 1)

old_kx = "import kotlinx.coroutines.Dispatchers\nimport kotlinx.coroutines.withContext\n"
assert old_kx in s
new_kx = "import kotlinx.coroutines.CompletableDeferred\nimport kotlinx.coroutines.Dispatchers\nimport kotlinx.coroutines.withContext\n"
s = s.replace(old_kx, new_kx, 1)

# 2) replace the JSON-only forEach block with a unified one
old_block = '''                                    IntegrationStore.available(context, IntegrationCapability.ACQUIRE_CONTENT)
                                        .forEach { integration ->
                                            // A template that uses {query} needs a search
                                            // string before it can run: it is offered as a
                                            // text field, and committing the text runs it.
                                            if (IntegrationPlaceholders.QUERY in
                                                IntegrationPlaceholders.usedIn(integration.argumentsTemplate)
                                            ) {
                                                add(
                                                    TextInputItem(
                                                        id = "folder_integration_${integration.id}_${resolved.id}",
                                                        title = integration.label,
                                                        subtitle = integration.description
                                                            ?: "Type what to search for; ${integration.packageName} opens with it for ${resolved.displayName}",
                                                        value = "",
                                                        onChange = { ctx, query ->
                                                            if (query.isNotBlank()) {
                                                                IntegrationStore.run(
                                                                    context = ctx,
                                                                    integration = integration,
                                                                    systemId = resolved.id,
                                                                    systemName = resolved.displayName,
                                                                    systemFolder = folder,
                                                                    query = query.trim(),
                                                                )
                                                            }
                                                        },
                                                    ),
                                                )
                                                return@forEach
                                            }
                                            add(
                                                ActionItem(
                                                    id = "folder_integration_${integration.id}_${resolved.id}",
                                                    title = integration.label,
                                                    subtitle = integration.description
                                                        ?: "Opens ${integration.packageName} for ${resolved.displayName}",
                                                    run = { ctx ->
                                                        IntegrationStore.run(
                                                            context = ctx,
                                                            integration = integration,
                                                            systemId = resolved.id,
                                                            systemName = resolved.displayName,
                                                            systemFolder = folder,
                                                        )
                                                    },
                                                ),
                                            )
                                        }'''
assert old_block in s, "old_block not found"

new_block = '''                                    AcquireContentSources.available(context).forEach { source ->
                                        when (source) {
                                            // A real plugin: opens its own search screen
                                            // (real results, real download progress) rather
                                            // than firing an Intent -- see
                                            // acquireContentSearchScreen below.
                                            is AcquireContentSource.Plugin -> add(
                                                NestedScreenItem(
                                                    id = "folder_acquire_${source.id}_${resolved.id}",
                                                    title = source.label,
                                                    subtitle = source.description
                                                        ?: "Search ${source.label} for ${resolved.displayName}",
                                                    inline = acquireContentSearchScreen(source, resolved.id, resolved.displayName, folder),
                                                ),
                                            )
                                            // A JSON integration (docs/SPEC.md §12): unchanged,
                                            // still a one-way `am start` launch, no result
                                            // channel back into droidtop.
                                            is AcquireContentSource.Json -> {
                                                val integration = source.integration
                                                // A template that uses {query} needs a search
                                                // string before it can run: it is offered as a
                                                // text field, and committing the text runs it.
                                                if (IntegrationPlaceholders.QUERY in
                                                    IntegrationPlaceholders.usedIn(integration.argumentsTemplate)
                                                ) {
                                                    add(
                                                        TextInputItem(
                                                            id = "folder_integration_${integration.id}_${resolved.id}",
                                                            title = integration.label,
                                                            subtitle = integration.description
                                                                ?: "Type what to search for; ${integration.packageName} opens with it for ${resolved.displayName}",
                                                            value = "",
                                                            onChange = { ctx, query ->
                                                                if (query.isNotBlank()) {
                                                                    AcquireContentSources.runJson(
                                                                        context = ctx,
                                                                        source = source,
                                                                        systemId = resolved.id,
                                                                        systemName = resolved.displayName,
                                                                        systemFolder = folder,
                                                                        query = query.trim(),
                                                                    )
                                                                }
                                                            },
                                                        ),
                                                    )
                                                } else {
                                                    add(
                                                        ActionItem(
                                                            id = "folder_integration_${integration.id}_${resolved.id}",
                                                            title = integration.label,
                                                            subtitle = integration.description
                                                                ?: "Opens ${integration.packageName} for ${resolved.displayName}",
                                                            run = { ctx ->
                                                                AcquireContentSources.runJson(
                                                                    context = ctx,
                                                                    source = source,
                                                                    systemId = resolved.id,
                                                                    systemName = resolved.displayName,
                                                                    systemFolder = folder,
                                                                )
                                                            },
                                                        ),
                                                    )
                                                }
                                            }
                                        }
                                    }'''
s = s.replace(old_block, new_block, 1)

# 3) insert acquireContentSearchScreen() before biosScreen()
marker = "    // One screen per system's firmware set: every registry file with its\n    // real on-disk presence AND md5 verification (catches the classic\n    // \"right name, wrong dump\"), plus the database refresh action.\n    private fun biosScreen("
assert marker in s
new_fn = '''    /**
     * A plugin's own "Get games" screen: a live query field and its
     * results, each a real [AsyncActionItem] that starts the real
     * download job and shows its progress inline (the async item's own
     * `onStatus` stream) -- the FIRST real UI caller of [AcquireContentSources.
     * startDownload]/[PluginCrashPolicy.startJob] anywhere in droidtop
     * (docs/SPEC.md 12a: "not yet exercised on the rig... there is no
     * equivalent generic trigger for acquire_content yet").
     *
     * `currentQuery`/`lastResults`/`lastError` are plain closure state,
     * not persisted -- this screen is rebuilt fresh from
     * [AcquireContentSources.available] each time its parent folder
     * screen is (re)entered, same lifetime as every other per-visit
     * catalog state in this file.
     */
    private fun acquireContentSearchScreen(
        source: AcquireContentSource.Plugin,
        systemId: String,
        systemName: String,
        folder: File,
    ): CatalogScreen {
        var currentQuery = ""
        var lastResults: List<AcquireContentResult> = emptyList()
        var lastError: String? = null
        return CatalogScreen(
            id = "acquire_${source.id}_${systemId}",
            title = source.label,
            subtitle = "Search ${source.label} for $systemName; picking a result downloads it straight into this system's folder",
            groups = { context ->
                listOf(
                    CatalogGroup(
                        id = "acquire_query",
                        title = null,
                        items = listOf(
                            TextInputItem(
                                id = "acquire_query_${source.id}",
                                title = "Search",
                                subtitle = "Type what to search for and commit to run it",
                                value = currentQuery,
                                onChange = { ctx, query ->
                                    currentQuery = query
                                    lastError = null
                                    if (query.isBlank()) {
                                        lastResults = emptyList()
                                    } else {
                                        AcquireContentSources.search(ctx, source, systemId, systemName, query.trim())
                                            .onSuccess { lastResults = it }
                                            .onFailure {
                                                lastResults = emptyList()
                                                lastError = it.message ?: "Search failed"
                                            }
                                    }
                                },
                            ),
                        ),
                    ),
                    CatalogGroup(
                        id = "acquire_results",
                        title = when {
                            lastError != null -> "Search failed"
                            currentQuery.isBlank() -> null
                            else -> "Results (${lastResults.size})"
                        },
                        items = when {
                            lastError != null -> listOf(
                                ActionItem(id = "acquire_error_${source.id}", title = lastError ?: "Search failed", run = {}),
                            )
                            currentQuery.isNotBlank() && lastResults.isEmpty() -> listOf(
                                ActionItem(id = "acquire_empty_${source.id}", title = "No results", run = {}),
                            )
                            else -> lastResults.map { result ->
                                AsyncActionItem(
                                    id = "acquire_result_${source.id}_${result.raw.hashCode()}",
                                    title = result.title,
                                    subtitle = listOfNotNull(result.platform, result.sizeLabel).joinToString(" \\u00b7 ").ifBlank { null },
                                    run = { ctx, onStatus -> runAcquireDownload(ctx, source, folder, result, onStatus) },
                                )
                            }
                        },
                    ),
                )
            },
        )
    }

    /**
     * Bridges [AcquireContentSources.startDownload]'s async job callback
     * (progress/completion arrive later, over the binder) into
     * [AsyncActionItem.run]'s synchronous suspend shape (report through
     * `onStatus`, return the final sentence) with a [CompletableDeferred],
     * the same "wrap a callback API as a suspend function" pattern this
     * module otherwise has no need for. Rescans the library on a
     * successful download -- via [dev.droidtop.library.settings.
     * LibraryRescan], the one shared "rescan and report a sentence"
     * mechanism every other screen that offers a rescan already uses --
     * so the new file shows up without a separate manual step.
     */
    private suspend fun runAcquireDownload(
        context: android.content.Context,
        source: AcquireContentSource.Plugin,
        folder: File,
        result: AcquireContentResult,
        onStatus: (String) -> Unit,
    ): String {
        val done = CompletableDeferred<Boolean>()
        var finalMessage = ""
        var job: AcquireContentJob? = null
        job = AcquireContentSources.startDownload(
            context = context,
            source = source,
            systemFolder = folder,
            result = result,
            onProgress = { percent, statusLine ->
                onStatus(if (percent >= 0) "$statusLine ($percent%)" else statusLine)
            },
            onComplete = { outcome ->
                if (!done.isCompleted) {
                    finalMessage = outcome.message + (outcome.filePath?.let { " -> $it" } ?: "")
                    done.complete(outcome.ok)
                }
            },
        )
        if (job == null) return "Couldn't start the download: ${source.label} has no running job support"
        return try {
            val ok = done.await()
            if (ok) dev.droidtop.library.settings.LibraryRescan.run(context) {}
            finalMessage
        } finally {
            job.close()
        }
    }

'''
s = s.replace(marker, new_fn + marker, 1)

open(path, "w", encoding="utf-8").write(s)
print("patched OK")
