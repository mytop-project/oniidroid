package dev.droidtop.app

import android.content.Context
import android.os.Build
import dev.droidtop.runtime.CompositorProvisioning
import dev.droidtop.runtime.KnownImageRepository
import dev.droidtop.runtime.PrimaryProvisioning
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The qualified Carabiner lane has one managed compositor.
 * Its verified native packages are carried by the signed Android APK. Alpine
 * packages also carry their native signing key; there is no compositor download or Sway fallback.
 */
internal object CarabinerReviewPackage {
    private val sources = mapOf(
        "3.23" to "189bbca55925d2129a2a6caeeaf8ce2ce058a7de",
        "3.24" to "189bbca55925d2129a2a6caeeaf8ce2ce058a7de",
    )
    private const val DEBIAN_SOURCE = "bf28febbe31e8401efa28d0c480748528daa7cd7"
    private val basename = Regex("[A-Za-z0-9.+_-]+")
    private val digest = Regex("[a-f0-9]{64}")
    fun enabled(context: Context) = context.resources.getBoolean(R.bool.carabiner_review)

    fun choices(context: Context, repositories: List<KnownImageRepository>): List<KnownImageRepository> {
        if (!enabled(context)) return CompositorProvisioning.desktopChoices(repositories)
        // Preserve an existing Alpine catalog identifier. Do not create a
        // second primary or change the user's stored distro selection.
        val previous = DesktopSetupPrefs.preferredPrimaryImageId(context)
        val alpine = repositories.filter { it.id == "alpine-sway" || it.id == "alpine-labwc" }
        val debian = repositories.firstOrNull { it.id == "debian-sway" }
        return listOfNotNull(alpine.firstOrNull { it.id == previous } ?: alpine.firstOrNull { it.recommended }, debian)
            .map { it.copy(desktopEnvironment = "carabiner", notes = null) }
    }

    suspend fun prepare(context: Context, repository: KnownImageRepository, series: String): PrimaryProvisioning = withContext(Dispatchers.IO) {
        val debian = repository.os == "debian" && repository.id == "debian-sway"
        val alpine = repository.os == "alpine" && repository.id in setOf("alpine-sway", "alpine-labwc")
        check((debian && series == "13") || alpine) {
            "Carabiner requires a qualified Debian or Alpine system; the existing system was not replaced."
        }
        val abi = Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
            ?: error("Carabiner has no qualified native package for this device.")
        val source = if (debian) DEBIAN_SOURCE else checkNotNull(sources[series]) { "Unsupported Alpine version" }
        val assetPath = if (debian) "carabinereview/debian13/$abi" else "carabinereview/$series/$abi"
        val manifest = JSONObject(context.assets.open("$assetPath/manifest.json").bufferedReader().use { it.readText() })
        check(manifest.getString("source") == source)
        if (!debian) check(manifest.getString("series") == series)
        val arch = manifest.getString("arch")
        val expectedArch = if (debian) {
            if (abi == "arm64-v8a") "arm64" else "amd64"
        } else if (abi == "arm64-v8a") "aarch64" else "x86_64"
        check(arch == expectedArch)
        val directory = File(context.cacheDir, "$assetPath/$source").apply { mkdirs() }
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
        val packageSha = manifest.getString("packageSha256")
        copyVerified(pkg, packageSha)
        if (debian) {
            // These exact .deb bytes are part of the signed Android APK; the ordinary distro APT repository
            // remains responsible for dependencies. No new or unsigned Debian repository is configured.
            val version = manifest.getString("version")
            check(pkg == "mytop-compositor-headless_${version}_${arch}.deb" && version.contains(source.take(12)))
            return@withContext CompositorProvisioning.carabinerDebianPlan(directory.absolutePath, series, arch, pkg, packageSha,
                printing = DesktopSetupPrefs.printing(context))
        }
        val key = manifest.getString("key")
        val keySha = manifest.getString("keySha256")
        copyVerified(key, keySha)
        CompositorProvisioning.carabinerReviewPlan(directory.absolutePath, series, arch, pkg, packageSha, key, keySha,
            printing = DesktopSetupPrefs.printing(context))
    }
}
