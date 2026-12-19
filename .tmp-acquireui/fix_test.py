path = "/root/wt-acquireui/plugin-host/src/test/kotlin/dev/droidtop/pluginhost/PluginBundleInstallerTest.kt"
s = open(path, encoding="utf-8").read()
old = '''            File(pluginsRoot, "testorigin.sample-statustile/classes.jar").writeBytes("edited on disk".toByteArray())
            val problem = PluginBundleInstaller.verifyInstalled(pluginsRoot, record)'''
assert old in s
new = '''            // PluginBundleInstaller now marks every payload file read-only right
            // after writing it (Android 10+ refuses DexClassLoader on a writable
            // dex file otherwise) -- simulating a real tamperer here needs the
            // same setWritable(true) step an actual attacker with filesystem
            // access could always do, or this write fails with
            // FileNotFoundException (permission denied) before ever reaching
            // the check this test is actually exercising.
            val edited = File(pluginsRoot, "testorigin.sample-statustile/classes.jar")
            edited.setWritable(true)
            edited.writeBytes("edited on disk".toByteArray())
            val problem = PluginBundleInstaller.verifyInstalled(pluginsRoot, record)'''
assert old in s
s = s.replace(old, new, 1)
open(path, "w", encoding="utf-8").write(s)
print("test fixed")
