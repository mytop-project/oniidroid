path = "/root/wt-acquireui/docs/SPEC.md"
s = open(path, encoding="utf-8").read()

old = """Re-verified on BlueStacks after this fix: the acquire_content UI's search
call against the romgi flutter_embed plugin reached real Dart code and
returned a real answer, with no channel-error.

**Not built:**"""
assert old in s

new = """**A second, deeper bug shared this same symptom (found immediately
after the handshake alone did not fix it).** The readiness handshake
made `onLoad` itself succeed reliably, but the acquire_content UI's
search call still failed with the same channel-error -- because
`PluginRuntimeService.loadPlugin` rebuilt the plugin FROM SCRATCH on
every single call: `PluginCrashPolicy.invoke()`/`startJob()` call
`runner.load()` before every capability call, unconditionally, and
`loadPlugin` never checked whether that plugin id was already in
[loaded] before reconstructing it -- directly violating
`DroidtopPlugin.onLoad`'s own documented contract ("Called once after
loading, before any invoke"). This was invisible for `native_bundle`/
`python`, whose setup is cheap and idempotent, but for `flutter_embed`
it meant constructing a brand new `FlutterEngine` (a full Dart isolate
boot) on every call. Confirmed on the rig: the SECOND such construction
inside one `:pluginhost` process logged `FlutterJNI.init called more
than once`, and that freshly-built second engine's own MethodChannel
could not reach its own already-registered Dart handler -- the exact
channel-error -- even though the readiness handshake had just succeeded
on that same engine moments earlier. Fixed by making `loadPlugin` a
true no-op when the plugin id is already in `loaded` (which every crash
path already evicts via `reportCrash`'s existing `loaded.remove
(pluginId)`, so a disabled-then-re-approved plugin still gets a genuinely
fresh instance).

Re-verified on BlueStacks after BOTH fixes: the acquire_content UI's
search call against the romgi flutter_embed plugin reached real Dart
code and returned a real answer, with no channel-error, and a repeated
search against the same already-loaded plugin also succeeded (the
no-reload path).

**Not built:**"""
s = s.replace(old, new, 1)
open(path, "w", encoding="utf-8").write(s)
print("SPEC updated with the real full story")
