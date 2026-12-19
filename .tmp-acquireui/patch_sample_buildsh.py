path = "/root/wt-acquireui/samples/plugin-sample-flutter-statustile/build.sh"
s = open(path, encoding="utf-8").read()
old = '''mkdir -p build/payload/lib/arm64-v8a build/payload/lib/x86_64
unzip -p "$APK" lib/arm64-v8a/libapp.so > build/payload/lib/arm64-v8a/libapp.so
unzip -p "$APK" lib/x86_64/libapp.so > build/payload/lib/x86_64/libapp.so'''
assert old in s, "marker not found"
new = old + '''

# This plugin's own real Flutter plugin dependencies (sqflite,
# path_provider, ...), if any -- see FlutterDroidtopPlugin.
# registerGeneratedPlugins's own doc comment for why this is needed at
# all. The trivial sample uses none, so classes*.dex here carries no
# GeneratedPluginRegistrant worth calling and onLoad's own lookup is a
# silent no-op -- kept here anyway so every flutter_embed plugin's
# build.sh follows the same shape.
mkdir -p build/payload/dex
unzip -qo "$APK" 'classes*.dex' -d build/payload/dex'''
s = s.replace(old, new, 1)
open(path, "w", encoding="utf-8").write(s)
print("sample build.sh patched")
