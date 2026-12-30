package dev.droidtop.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/** Real shell control flow around the package manager. The native APK's real
 * signature and installation are separately exercised by Carabiner package CI.
 */
class CarabinerInstallTest {
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun `only assets beneath the private cache can be bound into the primary`() {
        val root = Files.createTempDirectory("carabiner-private-assets-test").toFile()
        try {
            val cache = File(root, "cache").apply { mkdir() }
            val privateAssets = File(cache, "carabinereview/3.24/arm64-v8a").apply { mkdirs() }
            val shared = File(root, "files/carabinereview").apply { mkdirs() }
            val plan = PrimaryProvisioning("true", "mytop-compositor",
                carabinerAlpineSeries = "3.24", carabinerAssetDirectory = privateAssets.absolutePath)
            assertEquals(privateAssets.canonicalFile, plan.privateAssetsUnder(cache))
            for (bad in listOf(shared.absolutePath, File(cache, "carabinereview/missing").path)) {
                assertTrue(runCatching { plan.copy(carabinerAssetDirectory = bad).privateAssetsUnder(cache) }.isFailure)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `Debian package must match architecture and bytes before normal apt installation`() {
        val root = Files.createTempDirectory("carabiner-debian-install-test").toFile()
        try {
            val assets = File(root, "assets").apply { mkdir() }
            val bin = File(root, "bin").apply { mkdir() }
            val calls = File(root, "calls")
            File(bin, "dpkg").apply {
                writeText("#!/bin/sh\nprintf '%s\\n' \"\$ARCH\"\n")
                check(setExecutable(true))
            }
            File(bin, "apt-get").apply {
                writeText("#!/bin/sh\nprintf '%s\\n' \"\$*\" >> \"\$CALLS\"\n")
                check(setExecutable(true))
            }
            val packageBytes = "native Debian package fixture".toByteArray()
            val file = File(assets, "package.deb")
            val command = CompositorProvisioning.carabinerDebianInstallCommand(
                assets.absolutePath, "arm64", file.name, sha(packageBytes), "foot", "true")
            fun run(arch: String, good: Boolean): Pair<Int, String> {
                file.writeBytes(if (good) packageBytes else "changed".toByteArray())
                calls.delete()
                val process = ProcessBuilder("sh", "-c", "if ! { $command; }; then exit 11; fi; echo marker >> '${calls.path}'")
                    .redirectErrorStream(true).apply {
                        environment()["PATH"] = "${bin.path}:${environment()["PATH"]}"
                        environment()["ARCH"] = arch
                        environment()["CALLS"] = calls.path
                    }.start()
                process.inputStream.bufferedReader().use { it.readText() }
                return process.waitFor() to if (calls.exists()) calls.readText() else ""
            }
            for ((code, log) in listOf(run("amd64", true), run("arm64", false))) {
                assertEquals(11, code)
                assertTrue(log.isEmpty())
            }
            val (code, log) = run("arm64", true)
            assertEquals(0, code)
            assertTrue(log.contains("update"))
            assertTrue(log.contains("install -y --no-install-recommends"))
            assertTrue(log.contains("marker"))
            assertFalse(log.contains(assets.absolutePath))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `the tested boot command cannot pass wrong architecture hash or signature`() {
        val root = Files.createTempDirectory("carabiner-install-test").toFile()
        try {
            val assets = File(root, "assets").apply { mkdir() }
            val keys = File(root, "systemkeys").apply { mkdir() }
            File(keys, "distribution.rsa.pub").writeText("existing Alpine key")
            val bin = File(root, "bin").apply { mkdir() }
            val calls = File(root, "calls")
            val apk = File(bin, "apk").apply {
                writeText("""#!/bin/sh
                    |case "${'$'}1" in
                    |  --print-arch) printf '%s\n' "${'$'}ARCH";;
                    |  verify) printf 'verify %s\n' "${'$'}*" >> "${'$'}CALLS"; test "${'$'}VALID" = yes;;
                    |  add) printf 'add %s\n' "${'$'}*" >> "${'$'}CALLS";;
                    |  *) exit 2;;
                    |esac
                """.trimMargin())
                check(setExecutable(true))
            }
            assertTrue(apk.canExecute())
            val packageBytes = "native package fixture".toByteArray()
            val keyBytes = "native disposable key fixture".toByteArray()
            val packageFile = File(assets, "review.apk")
            val keyFile = File(assets, "review.rsa.pub")
            val command = CompositorProvisioning.carabinerInstallCommand(
                assets.absolutePath, keys.absolutePath, "3.24", "aarch64",
                packageFile.name, sha(packageBytes), keyFile.name, sha(keyBytes), "foot",
            )
            fun run(arch: String, goodPackage: Boolean, goodKey: Boolean, valid: Boolean): Pair<Int, String> {
                packageFile.writeBytes(if (goodPackage) packageBytes else "changed package".toByteArray())
                keyFile.writeBytes(if (goodKey) keyBytes else "changed key".toByteArray())
                calls.delete()
                val process = ProcessBuilder("sh", "-c",
                    "set -e; if ! { $command; }; then exit 11; fi; echo marker >> '${calls.path}'")
                    .redirectErrorStream(true).apply {
                        environment()["PATH"] = "${bin.path}:${environment()["PATH"]}"
                        environment()["CALLS"] = calls.path
                        environment()["ARCH"] = arch
                        environment()["VALID"] = if (valid) "yes" else "no"
                    }.start()
                process.inputStream.bufferedReader().use { it.readText() }
                return process.waitFor() to if (calls.exists()) calls.readText() else ""
            }
            for ((got, log) in listOf(
                run("x86_64", true, true, true),
                run("aarch64", false, true, true),
                run("aarch64", true, false, true),
                run("aarch64", true, true, false),
            )) {
                assertEquals(11, got)
                assertFalse(log.contains("add "))
                assertFalse(log.contains("marker"))
            }
            val (good, log) = run("aarch64", true, true, true)
            assertEquals(0, good)
            assertTrue(log.contains("verify "))
            assertTrue(log.contains("add "))
            assertTrue(log.contains("marker"))
            assertFalse(log.contains(assets.absolutePath))
        } finally {
            root.deleteRecursively()
        }
    }
}
