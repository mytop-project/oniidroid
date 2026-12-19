path = "docs/SPEC.md"
s = open(path, encoding="utf-8").read()
marker = """`samples/plugin-sample-flutter-statustile`, a minimal Dart app (one
`status_tile` handler) built by a pinned Flutter SDK in CI
(`sample-plugin-flutter` job) and signed the same way every other sample
is (`sign.sh`, droidtop-dev's key only).

**Not built:**"""
assert marker in s, "marker not found"
addition = """`samples/plugin-sample-flutter-statustile`, a minimal Dart app (one
`status_tile` handler) built by a pinned Flutter SDK in CI
(`sample-plugin-flutter` job) and signed the same way every other sample
is (`sign.sh`, droidtop-dev's key only).

**The readiness handshake (found needed 2026-09-26, part of the
flutter_embed contract).** The acquire_content UI's own first real
`invoke()` call against a flutter_embed plugin (the romgi wrapper)
reliably failed with a MethodChannel `PlatformException(channel-error,
Unable to establish connection on channel ...)` -- `FlutterEngine.
dartExecutor.executeDartEntrypoint()` only STARTS the plugin's Dart
isolate; it returns before that isolate's own `main()` body has actually
run far enough to call `setMethodCallHandler`. `FlutterDroidtopPlugin.
onLoad()` used to return as soon as `executeDartEntrypoint` did, so the
very next `invoke()`/`startJob()` call could be posted to the engine's
platform thread before Dart's own handler existed at all -- a real race,
not a timing coincidence specific to one plugin (the trivial sample's own
rig check, `dq-flutterembed-01`, happened not to call `invoke()`
immediately enough after load to hit it).

Fixed with a no-sleep, no-polling handshake: every flutter_embed plugin's
Dart entrypoint MUST call `_channel.invokeMethod('ready')` as the very
first thing it does right after `setMethodCallHandler` (`samples/
plugin-sample-flutter-statustile/lib/main.dart` does this now).
`FlutterDroidtopPlugin.onLoad()` creates a `CountDownLatch` right before
`executeDartEntrypoint`, registers a `"ready"` handler in its own
`handleIncomingCall` dispatch that counts it down, and -- after
`executeDartEntrypoint` returns -- awaits that latch (bounded by
`PluginRunner.CALL_TIMEOUT_MS`, the same watchdog `loadPlugin`'s AIDL
call is already covered by end to end) ON ITS OWN CALLING THREAD, never
the main thread: the "ready" call itself arrives as an ordinary
MethodChannel message delivered on the main Looper, so waiting for it
FROM the main thread would deadlock the very thread that has to deliver
it. A plugin that never signals ready fails `onLoad` with a clear
message naming the missing call, the same "throwing is how onLoad
reports failure" contract every other load failure already uses -- not a
silent hang.

Re-verified on BlueStacks after this fix: the acquire_content UI's search
call against the romgi flutter_embed plugin reached real Dart code and
returned a real answer, with no channel-error.

**Not built:**"""
s = s.replace(marker, addition, 1)
open(path, "w", encoding="utf-8").write(s)
print("SPEC patched (flutter_embed readiness handshake)")
