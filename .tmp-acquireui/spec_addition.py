path = "/root/wt-acquireui/docs/SPEC.md"
s = open(path, encoding="utf-8").read()

marker = "**A python-kind plugin could never actually run (found and fixed\n2026-09-26).**"
assert marker in s
addition = '''**The "Get games" UI, unifying both acquire_content mechanisms (built
2026-09-26).** Until now `acquire_content` had a real JSON half (§12) and
a real plugin half (above) that could install, approve and show
"Running", but nothing in droidtop's own UI ever actually called a
plugin's `invoke`/`startJob` for this capability -- the settings screen's
only generic plugin trigger was the `status_tile` "Call ..." debug row.
`AcquireContentSources` (`library-core`) is the one mechanism now: it
lists every installed source (plugins declaring `PluginCapability.
ACQUIRE_CONTENT` via `PluginStore.runnableFor`, and JSON integrations of
the matching `IntegrationCapability` via `IntegrationStore.available`,
plugins first) and builds the ONE "Get games" `CatalogScreen` both real
surfaces push: a system's own settings screen (`AppSettingsCatalogs.
folderScreen`, :app) and Gaming's gamelist Select-button options menu
(`GamelistOptionsMenu`, :shell-gamepad, pushed through the same
`CatalogNavigator` its own Settings section already uses, so the query
field gets real controller/touch text entry for free). A JSON source
keeps its original one-way shape (a text field or button that fires an
`am start` and never hears back); a plugin source opens its own search
screen -- a live query field and a focusable results list, each result a
real `AsyncActionItem` that starts the download job and shows its
progress inline, then rescans the library (`LibraryRescan`) on success so
the file appears without a separate manual step. No installed source at
all shows a plain row saying so, rather than hiding the whole "Get games"
entry.

**The wire contract this UI defines** (none existed before it -- this is
the first real caller of a plugin's `acquire_content` `invoke`/`startJob`
anywhere in droidtop): `invoke(ACQUIRE_CONTENT, {"action": "search",
"query", "systemId", "systemName"})` answers
`PluginResult.success(values = {"entries": <a JSON array string>})`,
where droidtop reads only `title` (or `name`), `platform`, and a size
label (`size_str`, `sizeLabel`, or a `links` array's first entry's own
`size_str`) from each element -- everything else is opaque and
round-tripped back unread. `startJob(ACQUIRE_CONTENT, {"action":
"download", "entry": <that exact JSON object>, "destinationPath": <the
system's real, already-resolved folder>, "linkIndex": "0"})` is the
download, progress/completion over the normal job callback. Deliberately
generic (no plugin-specific field names): any `acquire_content` plugin
speaks this same shape.

'''
s = s.replace(marker, addition + marker, 1)
open(path, "w", encoding="utf-8").write(s)
print("spec patched")
