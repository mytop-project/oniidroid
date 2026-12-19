path = "/root/wt-romgi-core/lib/droidtop_plugin_main.dart"
s = open(path, encoding="utf-8").read()
old = """void main() {
  WidgetsFlutterBinding.ensureInitialized();
  _channel.setMethodCallHandler((call) async {
    if (call.method == 'invoke') return _handleInvoke(call);
    if (call.method == 'startJob') return _handleStartJob(call);
    if (call.method == 'cancelJob') return _handleCancelJob(call);
    return jsonEncode({'ok': false, 'error': 'unknown method ${call.method}'});
  });
}"""
assert old in s
new = """void main() {
  WidgetsFlutterBinding.ensureInitialized();
  _channel.setMethodCallHandler((call) async {
    if (call.method == 'invoke') return _handleInvoke(call);
    if (call.method == 'startJob') return _handleStartJob(call);
    if (call.method == 'cancelJob') return _handleCancelJob(call);
    return jsonEncode({'ok': false, 'error': 'unknown method ${call.method}'});
  });
  // droidtop's flutter_embed readiness handshake (required of every
  // flutter_embed plugin, not just this one): FlutterDroidtopPlugin.onLoad()
  // on the host side blocks waiting for this exact call before returning,
  // because executeDartEntrypoint() starting this isolate is not the same
  // moment as this line actually running -- droidtop's own acquire_content
  // search call used to race this isolate's own startup and fail with a
  // channel-not-yet-registered PlatformException before this was added.
  _channel.invokeMethod('ready');
}"""
s = s.replace(old, new, 1)
open(path, "w", encoding="utf-8").write(s)
print("romgi plugin-core patched")
