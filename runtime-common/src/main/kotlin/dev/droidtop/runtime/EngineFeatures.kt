package dev.droidtop.runtime

import dev.droidtop.shared.containers.engine.EngineFeature
import dev.droidtop.shared.containers.engine.EngineFeatures
import dev.droidtop.shared.containers.engine.EngineOptionRules
import dev.droidtop.shared.containers.engine.EngineOptionRules.ObservedSupport
import dev.droidtop.shared.containers.engine.FeatureState
import dev.droidtop.shared.containers.engine.LinuxKernelFacts
import android.content.Context
import android.util.Log
import java.io.File

/**
 * Droidtop's response to options that ask for kernel support. The shared rules classify the probe observations.
 */
object EngineOptions {
    /**
     * Values that ask for what droidtop's containers already are: they share the device's network and processes, so
     * `--network host` and `--pid host` are true as given and are taken, not refused.
     */
    private val AS_IS = mapOf("--network" to "host", "--net" to "host", "--pid" to "host")

    /** Whether [option] with [value] asks for what the containers already are. */
    fun asIs(option: String, value: String?): Boolean = value != null && AS_IS[option] == value

    /**
     * The sentence for [option] that droidtop does not apply, with [tool] (`docker run`) leading it: the feature it
     * needs and why this device cannot give it, or, where the feature is here, that droidtop has not built it yet.
     */
    fun refusal(tool: String, option: String, features: EngineFeatures?): String {
        val prerequisite = EngineOptionRules.inspect(option, features) ?: return "$tool: $option is not built in OniiDroid yet"
        val feature = prerequisite.feature
        return when (prerequisite.support) {
            ObservedSupport.MissingInKernel -> "$tool: $option needs ${feature.title}, which this device's kernel does not have"
            ObservedSupport.ReportedUsable -> "$tool: $option is not built in OniiDroid yet (this device has ${feature.title})"
            ObservedSupport.PrivilegedProbeNotRun -> "$tool: $option needs ${feature.title}, which OniiDroid can use here only with root " +
                "(Shizuku or Sui started as root)"
            ObservedSupport.NotUsableByProbedIdentities -> "$tool: $option needs ${feature.title}, which this device does not let OniiDroid use"
        }
    }

    /** `docker info`'s lines about the features, one per feature, in plain words. Pure. */
    fun describe(features: EngineFeatures): List<String> = EngineFeature.entries.map { feature ->
        val state = features.state(feature)
        val how = when {
            !state.kernel -> "not in this device's kernel"
            state.app == true -> "available"
            state.root == true -> "available with root"
            state.root == null -> "in the kernel; needs root to use, and no root helper is running"
            else -> "in the kernel, but refused to OniiDroid"
        }
        val extra = if (feature == EngineFeature.CGROUPS && features.cgroupControllers.isNotEmpty()) {
            " (controllers: ${features.cgroupControllers.joinToString(" ")})"
        } else {
            ""
        }
        " ${feature.title}: $how$extra"
    }
}

/**
 * Finds [EngineFeatures] on this device and keeps them for the boot (docs/SPEC.md 3, "Kernel features, detected at
 * runtime"). What the kernel has comes from `/proc/self/ns` and `/proc/filesystems`. Whether droidtop can use a
 * namespace is a trial `unshare` of it, as droidtop (inside a new user namespace) and, when the root helper runs,
 * as root. overlayfs is a trial mount inside a new mount namespace, so it is gone when the trial ends and nothing is
 * left mounted. Every command is an argv; nothing is a shell line. Blocking: off the main thread.
 */
object EngineFeatureProbe {
    private const val TAG = "droidtop.EngineFeatures"
    private const val PREFS = "engine_features"
    private const val KEY = "features_current_cgroup"
    private const val SYSTEM_CONTROLLERS = "/sys/fs/cgroup/cgroup.controllers"

    private val namespaceProbeFlags = mapOf(
        EngineFeature.USER_NAMESPACES to listOf("-U"),
        EngineFeature.MOUNT_NAMESPACES to listOf("-m"),
        EngineFeature.PID_NAMESPACES to listOf("-p", "-f"),
        EngineFeature.NETWORK_NAMESPACES to listOf("-n"),
        EngineFeature.HOSTNAME_NAMESPACES to listOf("-u"),
    )

    @Volatile
    private var memo: EngineFeatures? = null

    /** This boot's features: kept from an earlier probe this boot, else probed now and kept. */
    suspend fun current(context: Context): EngineFeatures {
        val boot = bootId()
        memo?.takeIf { it.bootId == boot }?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY, null)?.let(EngineFeatures::decode)?.takeIf { it.bootId == boot }?.let {
            memo = it
            return it
        }
        val found = probe(context, boot)
        prefs.edit().putString(KEY, found.encode()).apply()
        memo = found
        Log.i(TAG, EngineOptions.describe(found).joinToString(";"))
        return found
    }

    private fun bootId(): String = runCatching { File("/proc/sys/kernel/random/boot_id").readText().trim() }.getOrDefault("")

    private suspend fun probe(context: Context, boot: String): EngineFeatures {
        val namespaces = File("/proc/self/ns").list()?.toSet().orEmpty()
        val filesystems = runCatching { File("/proc/filesystems").readText() }.getOrDefault("")
        val rootHelper = RootProcess.access().available
        val scratch = File(context.cacheDir, "engine-probe")
        val states = EngineFeature.entries.associateWith { feature ->
            val kernel = LinuxKernelFacts.supports(feature, namespaces, filesystems)
            if (!kernel) return@associateWith FeatureState(kernel = false)
            when (feature) {
                EngineFeature.CGROUPS -> FeatureState(kernel = true, app = false, root = if (rootHelper) true else null)
                EngineFeature.OVERLAYFS -> FeatureState(
                    kernel = true,
                    app = overlayTrial(scratch, asRoot = false),
                    root = if (rootHelper) overlayTrial(scratch, asRoot = true) else null,
                )
                else -> {
                    val flags = namespaceProbeFlags.getValue(feature)
                    FeatureState(
                        kernel = true,
                        app = succeeds(appUnshare(flags) + "true", asRoot = false),
                        root = if (rootHelper) succeeds(listOf("unshare") + flags + "true", asRoot = true) else null,
                    )
                }
            }
        }
        val controllers = if (states.getValue(EngineFeature.CGROUPS).kernel) cgroupControllers(rootHelper) else emptyList()
        return EngineFeatures(boot, states, controllers)
    }

    /** `unshare` as droidtop: everything but a user namespace needs one around it, mapped to root inside. */
    private fun appUnshare(flags: List<String>): List<String> =
        if (flags == listOf("-U")) listOf("unshare", "-U") else listOf("unshare", "-U", "-r") + flags

    private suspend fun succeeds(argv: List<String>, asRoot: Boolean): Boolean {
        val result = if (asRoot) RootProcess.run(*argv.toTypedArray()) else ProcessRunner.run(argv)
        return result.succeeded
    }

    /** A trial overlay mount inside a mount namespace of its own, so it ends with the trial. */
    private suspend fun overlayTrial(scratch: File, asRoot: Boolean): Boolean {
        val dirs = OverlayDirs(File(scratch, if (asRoot) "root" else "app"))
        if (!dirs.make()) return false
        try {
            val mount = listOf("mount", "-t", "overlay", "overlay", "-o", dirs.options(), dirs.merged.path)
            val argv = if (asRoot) listOf("unshare", "-m") + mount else listOf("unshare", "-U", "-r", "-m") + mount
            return succeeds(argv, asRoot)
        } finally {
            dirs.remove()
        }
    }

    private suspend fun cgroupControllers(rootHelper: Boolean): List<String> {
        val membership = runCatching { File("/proc/self/cgroup").readText() }.getOrNull() ?: return emptyList()
        val mounts = runCatching { File("/proc/self/mountinfo").readText() }.getOrNull() ?: return emptyList()
        val paths = LinuxKernelFacts.cgroup2ControllerPaths(membership, mounts)
        for (path in paths) {
            val text = runCatching { File(path).readText() }.getOrNull()
                ?: if (rootHelper && path == SYSTEM_CONTROLLERS) {
                    RootProcess.run("cat", SYSTEM_CONTROLLERS).takeIf { it.succeeded }?.stdout
                } else {
                    null
                }
            if (text != null) return LinuxKernelFacts.parseControllers(text)
        }
        return emptyList()
    }

    /**
     * The four folders a trial overlay mount needs, in droidtop's cache. They are removed one by one, each empty, with
     * the one folder overlayfs makes in its work folder: never a recursive delete.
     */
    private class OverlayDirs(private val base: File) {
        private val lower = File(base, "lower")
        private val upper = File(base, "upper")
        private val work = File(base, "work")
        val merged = File(base, "merged")

        fun make(): Boolean = listOf(lower, upper, work, merged).all { it.isDirectory || it.mkdirs() }

        fun options(): String = "lowerdir=${lower.path},upperdir=${upper.path},workdir=${work.path}"

        fun remove() {
            listOf(File(work, "work"), File(work, "index"), lower, upper, work, merged, base, base.parentFile).forEach {
                if (it != null && it.isDirectory) it.delete()
            }
        }
    }
}
