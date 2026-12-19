path = "/root/wt-acquireui/plugin-host/src/main/kotlin/dev/droidtop/pluginhost/FlutterDroidtopPlugin.kt"
s = open(path, encoding="utf-8").read()

# 1) Add the readyLatch field, next to activeJobs.
old_field = (
    "    private val activeJobs = ConcurrentHashMap<String, PluginJobProgress>()\n"
)
assert old_field in s
new_field = old_field + (
    "\n"
    "    // The readiness handshake (found needed on the rig, 2026-09-26): a\n"
    "    // Dart plugin's own `main()` calling `setMethodCallHandler` is not\n"
    "    // synchronous with `executeDartEntrypoint` returning below --\n"
    "    // `executeDartEntrypoint` only starts the isolate, it does not wait\n"
    "    // for that isolate's own main() body to run. The very first real\n"
    "    // `invoke()` call posted right after onLoad returned used to race\n"
    "    // Dart's own startup and fail with a channel-not-yet-registered\n"
    "    // PlatformException (\"channel-error, Unable to establish\n"
    "    // connection\") -- confirmed on BlueStacks against the romgi\n"
    "    // flutter_embed plugin, the acquire_content UI's own first real\n"
    "    // caller. Every flutter_embed plugin's own Dart entrypoint MUST call\n"
    "    // `_channel.invokeMethod(\"ready\")` as the very first thing it does\n"
    "    // after `setMethodCallHandler` (see samples/plugin-sample-flutter-\n"
    "    // statustile's own main.dart) -- this is now part of the\n"
    "    // flutter_embed contract, documented in docs/SPEC.md 12a. No sleep,\n"
    "    // no polling: [onLoad] blocks the CALLING thread (never the main\n"
    "    // thread, which must stay free to deliver that very \"ready\" call)\n"
    "    // on this latch until it counts down or [PluginRunner.CALL_TIMEOUT_MS]\n"
    "    // elapses.\n"
    "    private var readyLatch: CountDownLatch? = null\n"
)
s = s.replace(old_field, new_field, 1)

# 2) Set up the latch before executeDartEntrypoint, inside the same runOnMainThreadBlocking block.
old_entry = (
    "            // entirely.\n"
    "            val entrypoint = DartExecutor.DartEntrypoint(flutterLoader.findAppBundlePath(), \"main\")\n"
    "            newEngine.dartExecutor.executeDartEntrypoint(entrypoint)\n"
    "        }\n"
    "    }\n"
)
assert old_entry in s
new_entry = (
    "            // entirely.\n"
    "            val latch = CountDownLatch(1)\n"
    "            readyLatch = latch\n"
    "            val entrypoint = DartExecutor.DartEntrypoint(flutterLoader.findAppBundlePath(), \"main\")\n"
    "            newEngine.dartExecutor.executeDartEntrypoint(entrypoint)\n"
    "        }\n"
    "\n"
    "        // Deliberately OUTSIDE runOnMainThreadBlocking's own post: that\n"
    "        // block already returned (executeDartEntrypoint only starts the\n"
    "        // isolate), and the \"ready\" call Dart sends back arrives as an\n"
    "        // ordinary MethodChannel message on the main Looper -- waiting\n"
    "        // for it FROM the main thread would deadlock the very thread\n"
    "        // that has to deliver it. This await happens on onLoad's own\n"
    "        // calling thread (a binder thread inside :pluginhost), which is\n"
    "        // exactly what leaves the main thread free.\n"
    "        val latch = readyLatch\n"
    "        if (latch != null && !latch.await(PluginRunner.CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {\n"
    "            throw IllegalStateException(\n"
    "                \"plugin's Dart entrypoint never signaled ready -- \" +\n"
    "                    \"every flutter_embed plugin must call _channel.invokeMethod('ready') \" +\n"
    "                    \"right after setMethodCallHandler (docs/SPEC.md 12a)\",\n"
    "            )\n"
    "        }\n"
    "    }\n"
)
s = s.replace(old_entry, new_entry, 1)

# 3) Handle the "ready" call in handleIncomingCall.
old_dispatch = (
    "    private fun handleIncomingCall(call: MethodCall, result: MethodChannel.Result) {\n"
    "        when (call.method) {\n"
    "            \"jobProgress\" -> {\n"
)
assert old_dispatch in s
new_dispatch = (
    "    private fun handleIncomingCall(call: MethodCall, result: MethodChannel.Result) {\n"
    "        when (call.method) {\n"
    "            \"ready\" -> {\n"
    "                // The readiness handshake's other half -- see [readyLatch]'s\n"
    "                // own doc comment. Counting down more than once (a plugin\n"
    "                // that calls this twice) is harmless; CountDownLatch ignores it.\n"
    "                readyLatch?.countDown()\n"
    "                result.success(null)\n"
    "            }\n"
    "            \"jobProgress\" -> {\n"
    ""
)
s = s.replace(old_dispatch, new_dispatch, 1)

open(path, "w", encoding="utf-8").write(s)
print("patched FlutterDroidtopPlugin.kt")
