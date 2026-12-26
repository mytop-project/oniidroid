package dev.droidtop.app

import android.content.Context
import android.os.Build
import dev.droidtop.runtime.CompositorProvisioning
import dev.droidtop.runtime.ContainerLayout
import dev.droidtop.runtime.KnownImageRepository
import dev.droidtop.runtime.PrimaryProvisioning
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The nonpublishing Carabiner review lane has one managed compositor.
 * Its verified native APKs and temporary package trust are carried by the
 * signed Android review APK; there is no network download or Sway fallback.
 */
internal object CarabinerReviewPackage {
    private const val SOURCE = "bf5db8f7f618521dc9ed6bdc6aed46641c870035"
    private val basename = Regex("[A-Za-z0-9._-]+")
    private val digest = Regex("[a-f0-9]{64}")
    fun enabled(context: Context) = context.resources.getBoolean(R.bool.carabiner_review)

    fun choices(context: Context, repositories: List<KnownImageRepository>): List<KnownImageRepository> {
        if (!enabled(context)) return CompositorProvisioning.desktopChoices(repositories)
        // Preserve an existing Alpine catalog identifier. Do not create a
        // second primary or change the user's stored distro selection.
        val previous = DesktopSetupPrefs.preferredPrimaryImageId(context)
        val supported = repositories.filter { it.id == "alpine-sway" || it.id == "alpine-labwc" }
        return listOfNotNull(supported.firstOrNull { it.id == previous } ?: supported.firstOrNull { it.recommended })
            .map { it.copy(desktopEnvironment = "carabiner", notes = null) }
    }

    suspend fun prepare(context: Context, repository: KnownImageRepository): PrimaryProvisioning = withContext(Dispatchers.IO) {
        check(repository.os == "alpine" && repository.id in setOf("alpine-sway", "alpine-labwc")) {
            "Carabiner's review package requires Alpine Linux 3.23; the existing Linux system was not replaced."
        }
        val abi = Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
            ?: error("Carabiner has no qualified native package for this device.")
        val assetPath = "carabinereview/$abi"
        val manifest = JSONObject(context.assets.open("$assetPath/manifest.json").bufferedReader().use { it.readText() })
        check(manifest.getString("source") == SOURCE)
        val arch = manifest.getString("arch")
        check(arch == if (abi == "arm64-v8a") "aarch64" else "x86_64")
        val directory = File(context.filesDir, "$assetPath/$SOURCE").apply { mkdirs() }
        fun copyVerified(name: String, expected: String) {
            check(basename.matches(name) && digest.matches(expected))
            val bytes = context.assets.open("$assetPath/$name").use { it.readBytes() }
            val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            check(actual == expected) { "Carabiner package integrity check failed." }
            val temporary = File.createTempFile("carabiner-", ".tmp", directory)
            try {
                temporary.writeBytes(bytes)
                check(temporary.renameTo(File(directory, name))) { "Could not prepare the Carabiner package." }
            } finally {
                temporary.delete()
            }
        }
        val pkg = manifest.getString("package")
        val key = manifest.getString("key")
        val packageSha = manifest.getString("packageSha256")
        val keySha = manifest.getString("keySha256")
        copyVerified(pkg, packageSha)
        copyVerified(key, keySha)
        val guest = ContainerLayout.hostStorageToContainerPath(context.filesDir, directory)
        CompositorProvisioning.carabinerReviewPlan(guest, arch, pkg, packageSha, key, keySha,
            printing = DesktopSetupPrefs.printing(context))
    }
}
