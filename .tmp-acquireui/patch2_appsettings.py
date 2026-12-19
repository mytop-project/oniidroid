path = "/root/wt-acquireui/app/src/main/kotlin/dev/droidtop/app/settings/AppSettingsCatalogs.kt"
s = open(path, encoding="utf-8").read()

old_block_start = '''                                    // Third-party "get games for this system"
                                    // hooks the user declared (docs/SPEC.md
                                    // section 12). The system and its real
                                    // destination folder are both known
                                    // here, which is exactly what an
                                    // acquire-content integration needs.
                                    AcquireContentSources.available(context).forEach { source ->'''
idx = s.index(old_block_start)
end_marker = "                                    // EmuDeck-style setup helper: firmware"
idx2 = s.index(end_marker, idx)
assert idx2 > idx

new_block = '''                                    // Third-party "get games for this system"
                                    // hooks the user declared (docs/SPEC.md
                                    // section 12/12a): the JSON and plugin
                                    // mechanisms unified into ONE "Get
                                    // games" screen (AcquireContentSources,
                                    // library-core) -- the system and its
                                    // real destination folder are both
                                    // known here, exactly what that screen
                                    // needs.
                                    add(
                                        NestedScreenItem(
                                            id = "folder_acquire_${resolved.id}",
                                            title = "Get games",
                                            subtitle = "Search an installed acquire_content plugin or integration for ${resolved.displayName}",
                                            inline = AcquireContentSources.systemScreen(resolved.id, resolved.displayName, folder),
                                        ),
                                    )
'''

s = s[:idx] + new_block + s[idx2:]

# Remove the now-moved-to-library-core helper functions (acquireContentSearchScreen, runAcquireDownload)
fn_start = '''    /**
     * A plugin's own "Get games" screen: a live query field and its
     * results, each a real [AsyncActionItem] that starts the real
     * download job and shows its progress inline (the async item's own
     * `onStatus` stream) -- the FIRST real UI caller of [AcquireContentSources.'''
fn_end_marker = "    // One screen per system's firmware set: every registry file with its"
i1 = s.index(fn_start)
i2 = s.index(fn_end_marker, i1)
assert i2 > i1
s = s[:i1] + s[i2:]

# Trim now-unused imports
for unused in [
    "import dev.droidtop.library.integrations.AcquireContentJob\n",
    "import dev.droidtop.library.integrations.AcquireContentResult\n",
    "import dev.droidtop.library.integrations.AcquireContentSource\n",
    "import kotlinx.coroutines.CompletableDeferred\n",
]:
    assert unused in s, f"missing {unused}"
    s = s.replace(unused, "", 1)

open(path, "w", encoding="utf-8").write(s)
print("patched2 OK")
