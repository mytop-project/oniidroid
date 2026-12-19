path = "/root/wt-acquireui/plugin-host/src/main/kotlin/dev/droidtop/pluginhost/FlutterDroidtopPlugin.kt"
s = open(path, encoding="utf-8").read()

old_construct = """            val newEngine = FlutterEngine(appContext, flutterLoader, flutterJNI, dartVmArgs, true)
            loadAssetsIntoEngine(newEngine, installDir)"""
assert old_construct in s
new_construct = """            // false, not true: FlutterEngine's own automatic registration only
            // ever looks on :pluginhost's OWN restricted classloader, which
            // never has a plugin's generated registrant or its real plugin
            // classes (sqflite, path_provider, ...) on it -- see
            // registerGeneratedPlugins below, which does the same job with
            // the RIGHT classloader instead.
            val newEngine = FlutterEngine(appContext, flutterLoader, flutterJNI, dartVmArgs, false)
            loadAssetsIntoEngine(newEngine, installDir)
            registerGeneratedPlugins(newEngine, installDir)"""
s = s.replace(old_construct, new_construct, 1)

# Insert the new method right after loadAssetsIntoEngine's closing brace / before repackAssetsAsZip.
marker = "    private fun repackAssetsAsZip(assetsDir: File, out: File) {"
assert marker in s
new_method = '''    /**
     * Registers this plugin's OWN real Flutter plugin dependencies
     * (sqflite, path_provider, ...) with [engine] -- found missing
     * 2026-09-26 while getting the acquire_content UI's first real
     * search call to work against the romgi flutter_embed plugin: the
     * readiness handshake and the load-once fix above (both real, both
     * necessary) got `invoke()` all the way to romgi's own Dart code, which
     * then failed immediately with `PlatformException(channel-error,
     * Unable to establish connection on channel: "dev.flutter.pigeon.
     * path_provider_android.PathProviderApi.getApplicationDocumentsPath"...)`
     * -- `RomDatabaseService` calls `path_provider` to find its sqlite
     * file, and nothing had ever registered that plugin's ANDROID side
     * with this engine.
     *
     * The reason: `build.sh` only ever extracted `libapp.so` (the Dart AOT
     * snapshot) and `flutter_assets` from the plugin's own built APK --
     * never `classes.dex`/`classesN.dex`, which is where a normal Flutter
     * build compiles BOTH the plugin's own Dart-independent Android glue
     * (`PathProviderPlugin`, `SqflitePlugin`, ...) AND the generated
     * `io.flutter.plugins.GeneratedPluginRegistrant` that a real
     * `FlutterActivity` calls to wire them all up. `FlutterEngine`'s own
     * automatic-registration reflection (`automaticallyRegisterPlugins`)
     * looks for that class on :pluginhost's OWN classloader -- which never
     * has it, since :pluginhost's own compiled code has no idea what
     * plugins any given flutter_embed plugin bundles -- so it silently
     * finds nothing (`GeneratedPluginsRegister: could not find or invoke
     * the GeneratedPluginRegistrant`, logged on every single load, always
     * dismissed as harmless because the trivial sample never used a real
     * plugin package to notice).
     *
     * Fixed generically, not per-plugin-name: `build.sh` now also copies
     * the built APK's `classes.dex`/`classesN.dex` into the bundle's own
     * `dex/` folder (present only when the Dart code actually needed real
     * plugin packages; absent -- as for the trivial sample -- is a normal,
     * silent no-op here). When present, they are loaded with a
     * [DexClassLoader] parented to THIS class's own classloader (so the
     * loaded code can resolve `io.flutter.embedding.engine.plugins.
     * FlutterPlugin` and friends from :pluginhost's existing
     * `flutter_embedding_release` dependency), and `GeneratedPluginRegistrant
     * .registerWith(FlutterEngine)` is invoked reflectively -- the exact
     * same call a normal `FlutterActivity.configureFlutterEngine` makes,
     * just against a dex path this engine's own installer chose instead of
     * the app's default one. `DexClassLoader`'s own `dexPath` accepts
     * multiple entries separated by [File.pathSeparator] (colon on
     * Android, a real ART-supported multidex-loading path, not a hack),
     * which is why a plugin needing `classes2.dex`+ still works.
     *
     * A plugin whose own dependencies need Android manifest entries this
     * process's manifest does not declare (a content provider, a
     * broadcast receiver, a runtime permission) can still fail at actual
     * use -- registering the plugin class is necessary, not sufficient,
     * for every possible real-world Flutter package. That is a real,
     * separate limit of hosting arbitrary third-party plugins headlessly,
     * not something this method can paper over, and is called out here so
     * a future plugin author hitting it does not mistake it for this same
     * bug.
     */
    private fun registerGeneratedPlugins(engine: FlutterEngine, installDir: File) {
        val dexDir = File(installDir, "dex")
        val dexFiles = dexDir.listFiles { f -> f.isFile && f.extension == "dex" }
            ?.sortedBy { it.name }
            ?: return
        if (dexFiles.isEmpty()) return
        val dexPath = dexFiles.joinToString(File.pathSeparator) { it.absolutePath }
        val optimizedDir = File(appContext.cacheDir, "flutter-plugin-dex-opt/$pluginId").apply { mkdirs() }
        val loader = DexClassLoader(dexPath, optimizedDir.absolutePath, null, this::class.java.classLoader)
        val registrantClass = try {
            Class.forName("io.flutter.plugins.GeneratedPluginRegistrant", true, loader)
        } catch (e: ClassNotFoundException) {
            // This plugin's Dart code never needed a real Flutter plugin
            // package -- nothing generated this class, and that is a
            // normal, expected shape (the trivial sample is exactly this).
            return
        }
        registrantClass.getMethod("registerWith", FlutterEngine::class.java).invoke(null, engine)
    }

    private fun repackAssetsAsZip(assetsDir: File, out: File) {'''
s = s.replace(marker, new_method, 1)

# Need the DexClassLoader import.
old_import = "import io.flutter.embedding.engine.FlutterEngine"
assert old_import in s
s = s.replace(old_import, "import dalvik.system.DexClassLoader\n" + old_import, 1)

open(path, "w", encoding="utf-8").write(s)
print("plugin registration fix applied")
