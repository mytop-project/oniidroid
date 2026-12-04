package dev.droidtop.runtime.util

import dev.droidtop.shared.archives.ArchivePathGuard
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Parity between the entry-name rules droidtop had in [ArchiveExtractor] before they moved to mytop-archives
 * (mytop-project/tracker#960 step 1.7) and the shared [ArchivePathGuard]. [Legacy] is the removed code, verbatim from
 * develop c469d67b8; the test runs both over the same names and demands the same answer, so the Android unpack
 * behaviour is unchanged by the move. Delete [Legacy] and this test once the shared guard has shipped in a release.
 */
class ArchivePathGuardParityTest {
    private object Legacy {
        private const val MAX_RELATIVE_PATH_LENGTH = 1_024
        private const val MAX_PATH_SEGMENTS = 64 + 1

        fun safeDestination(destination: File, rawName: String): File {
            if (rawName.length > MAX_RELATIVE_PATH_LENGTH || isUnsafeArchivePath(rawName)) {
                throw IOException("Unsafe archive path: $rawName")
            }
            val normalized = normalizeArchivePath(rawName)
            val segments = normalized.split('/')
            if (
                normalized.isBlank() ||
                normalized.length > MAX_RELATIVE_PATH_LENGTH ||
                segments.size > MAX_PATH_SEGMENTS ||
                segments.any { it == ".." }
            ) {
                throw IOException("Unsafe archive path: $rawName")
            }
            val outFile = File(destination, normalized).canonicalFile
            val destCanonical = destination.canonicalFile
            if (!outFile.path.startsWith(destCanonical.path + File.separator) && outFile != destCanonical) {
                throw IOException("Archive entry escapes extraction directory: $rawName")
            }
            return outFile
        }

        fun isUnsafeArchivePath(path: String): Boolean {
            val trimmed = path.trim()
            return trimmed.startsWith("/") ||
                trimmed.startsWith("\\") ||
                Regex("^[A-Za-z]:.*").containsMatchIn(trimmed)
        }

        fun normalizeArchivePath(path: String): String =
            path.replace('\\', '/')
                .split('/')
                .filter { it.isNotBlank() && it != "." }
                .joinToString("/")

        fun sanitizePreservedFileName(name: String?): String? =
            name
                ?.replace('\\', '/')
                ?.substringAfterLast('/')
                ?.takeIf { it.isNotBlank() && !isUnsafeArchivePath(it) }
    }

    private val names = listOf(
        "", " ", ".", "..", "./", "../x", "a/../../x", "a/..", "a/./b", "a//b", "a\\b\\c", "a/b/", "/abs", "\\abs", "  /abs",
        "C:x", "c:\\x", "C:", "x:y/z", "ab:c", "dir/sub/setup.exe", "dir\\sub\\setup.exe", "Game v1.2/data.bin",
        "..hidden", "a/..b/c", "a/b..", "\u0000", "a\u0000b", "é/ü.txt", "a".repeat(1_024), "a".repeat(1_025),
        List(65) { "d" }.joinToString("/"), List(66) { "d" }.joinToString("/"),
        List(64) { "d" }.joinToString("/") + "/", "./".repeat(2_000) + "f",
    )

    private fun result(block: () -> Any?): String =
        try { block().toString() } catch (e: IOException) { "IOException: ${e.message}" }

    @Test
    fun `every name gets the same verdict, message and resolved file as before the move`() {
        val dest = Files.createTempDirectory("guard-parity").toFile().canonicalFile
        for (name in names) {
            assertEquals(name, result { Legacy.safeDestination(dest, name) }, result { ArchivePathGuard.resolve(dest, name) })
            assertEquals(name, Legacy.isUnsafeArchivePath(name), ArchivePathGuard.isUnsafe(name))
            assertEquals(name, Legacy.normalizeArchivePath(name), ArchivePathGuard.normalize(name))
            assertEquals(name, Legacy.sanitizePreservedFileName(name), ArchivePathGuard.sanitizeFileName(name))
        }
        assertEquals(Legacy.sanitizePreservedFileName(null), ArchivePathGuard.sanitizeFileName(null))
    }

    @Test
    fun `a link already in the folder is refused the same way`() {
        val dest = Files.createTempDirectory("guard-parity-dest").toFile().canonicalFile
        val outside = Files.createTempDirectory("guard-parity-out").toFile().canonicalFile
        Files.createSymbolicLink(File(dest, "link").toPath(), outside.toPath())
        val before = result { Legacy.safeDestination(dest, "link/x") }
        assertTrue(before, before.startsWith("IOException: Archive entry escapes"))
        assertEquals(before, result { ArchivePathGuard.resolve(dest, "link/x") })
    }
}
