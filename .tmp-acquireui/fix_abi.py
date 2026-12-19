paths_and_olds = [
    (
        "/root/wt-acquireui/plugin-host/src/main/kotlin/dev/droidtop/pluginhost/FlutterRuntimeManager.kt",
        '    /** Same 64-bit-first ABI choice [PythonRuntimeManager.currentAbi] and [PluginRuntimeService.nativeLibraryDirFor] already make -- all three need to agree on which of a plugin\'s two shipped ABIs is "this device\'s". */\n'
        '    fun currentAbi(): String =\n'
        '        if (Build.SUPPORTED_64_BIT_ABIS.contains("x86_64") && !Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a")) "x86_64" else "arm64-v8a"\n',
        '    /**\n'
        '     * Same ABI choice [PythonRuntimeManager.currentAbi] and\n'
        '     * [PluginRuntimeService.nativeLibraryDirFor] already make -- all three\n'
        '     * need to agree on which of a plugin\'s two shipped ABIs is "this\n'
        '     * device\'s". x86_64 wins whenever it is present: an x86_64 device\n'
        '     * that ALSO lists arm64-v8a in [Build.SUPPORTED_64_BIT_ABIS] (BlueStacks\n'
        '     * does, for its ARM-translation layer) used to fall through to the old\n'
        '     * `&& !contains("arm64-v8a")` guard and pick arm64-v8a, downloading and\n'
        '     * loading an AArch64 libflutter.so on a real x86_64 process -- confirmed\n'
        '     * on the rig: `dlopen failed: ... has unexpected e_machine: 183\n'
        '     * (EM_AARCH64)`, acquire_content\'s first real search call ever run\n'
        '     * against the flutter_embed romgi plugin (2026-09-26). x86_64 is always\n'
        '     * this process\'s real native ABI when it is listed at all, so it must\n'
        '     * win outright, not only when arm64-v8a is absent.\n'
        '     */\n'
        '    fun currentAbi(): String =\n'
        '        if (Build.SUPPORTED_64_BIT_ABIS.contains("x86_64")) "x86_64" else "arm64-v8a"\n',
    ),
    (
        "/root/wt-acquireui/plugin-host/src/main/kotlin/dev/droidtop/pluginhost/PythonRuntimeManager.kt",
        None,
        None,
    ),
    (
        "/root/wt-acquireui/plugin-host/src/main/kotlin/dev/droidtop/pluginhost/PluginRuntimeService.kt",
        None,
        None,
    ),
]

# FlutterRuntimeManager: full doc-comment replace (unique text)
path, old, new = paths_and_olds[0]
s = open(path, encoding="utf-8").read()
assert old in s, "FlutterRuntimeManager pattern not found"
s = s.replace(old, new, 1)
open(path, "w", encoding="utf-8").write(s)

# PythonRuntimeManager: same buggy one-liner, simpler comment context -- just fix the condition, add a short note.
path = "/root/wt-acquireui/plugin-host/src/main/kotlin/dev/droidtop/pluginhost/PythonRuntimeManager.kt"
s = open(path, encoding="utf-8").read()
old_line = '    fun currentAbi(): String =\n        if (Build.SUPPORTED_64_BIT_ABIS.contains("x86_64") && !Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a")) "x86_64" else "arm64-v8a"\n'
assert old_line in s, "PythonRuntimeManager pattern not found"
new_line = (
    '    // x86_64 wins whenever it is present -- see FlutterRuntimeManager.currentAbi\'s\n'
    '    // own doc comment for the real device (BlueStacks) this was confirmed broken on:\n'
    '    // an x86_64 process that also lists arm64-v8a (ARM translation) must not be\n'
    '    // handed an AArch64 .so.\n'
    '    fun currentAbi(): String =\n'
    '        if (Build.SUPPORTED_64_BIT_ABIS.contains("x86_64")) "x86_64" else "arm64-v8a"\n'
)
s = s.replace(old_line, new_line, 1)
open(path, "w", encoding="utf-8").write(s)

# PluginRuntimeService.nativeLibraryDirFor: same fix.
path = "/root/wt-acquireui/plugin-host/src/main/kotlin/dev/droidtop/pluginhost/PluginRuntimeService.kt"
s = open(path, encoding="utf-8").read()
old_block = (
    '    private fun nativeLibraryDirFor(installDir: File): String? {\n'
    '        val abi = if (Build.SUPPORTED_64_BIT_ABIS.contains("x86_64") && !Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a")) {\n'
    '            "x86_64"\n'
    '        } else {\n'
    '            "arm64-v8a"\n'
    '        }\n'
)
assert old_block in s, "PluginRuntimeService pattern not found"
new_block = (
    '    private fun nativeLibraryDirFor(installDir: File): String? {\n'
    '        // x86_64 wins whenever it is present -- see FlutterRuntimeManager.currentAbi\'s\n'
    '        // own doc comment for the real device this was confirmed broken on.\n'
    '        val abi = if (Build.SUPPORTED_64_BIT_ABIS.contains("x86_64")) {\n'
    '            "x86_64"\n'
    '        } else {\n'
    '            "arm64-v8a"\n'
    '        }\n'
)
s = s.replace(old_block, new_block, 1)
open(path, "w", encoding="utf-8").write(s)

print("abi fix applied")
