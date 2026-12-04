package dev.droidtop.net

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * droidtop used to compile the shared trust, net and sitecheck sources out of vendor/mytop-net; they now come from
 * vendor/mytop-trust and vendor/mytop-http (mytop-project/tracker#960 step 1.7). vendor/mytop-net stays pinned for the
 * launch contract, so the old copy is still on disk: this test demands that every file the new pins supply is the
 * code of the old pin, comment lines aside. Delete it with the old pin's trust, net and sitecheck folders.
 */
class SharedLibraryPinsParityTest {
    private val vendor = File("../vendor")

    private fun code(file: File): String =
        file.readLines().filterNot { it.trim().let { l -> l.startsWith("*") || l.startsWith("/*") || l.startsWith("//") } }
            .joinToString("\n")

    private fun compare(old: String, new: String) {
        val oldRoot = File(vendor, "mytop-net/$old/src/main/kotlin")
        val newRoot = File(vendor, "$new/$old/src/main/kotlin")
        assertTrue("missing ${oldRoot.absolutePath}", oldRoot.isDirectory)
        assertTrue("missing ${newRoot.absolutePath}", newRoot.isDirectory)
        val oldFiles = oldRoot.walkTopDown().filter { it.isFile }.associateBy { it.relativeTo(oldRoot).path }
        val newFiles = newRoot.walkTopDown().filter { it.isFile }.associateBy { it.relativeTo(newRoot).path }
        assertTrue("$old: nothing to compare", oldFiles.isNotEmpty())
        // Anything the old pin supplied must still be supplied, identical in code.
        for ((path, file) in oldFiles) {
            val replacement = newFiles[path] ?: error("$new no longer supplies $old/$path")
            assertEquals("$old/$path", code(file), code(replacement))
        }
    }

    @Test fun `trust comes unchanged from mytop-trust`() = compare("trust", "mytop-trust")

    @Test fun `net comes unchanged from mytop-http`() = compare("net", "mytop-http")

    @Test fun `sitecheck comes unchanged from mytop-http`() = compare("sitecheck", "mytop-http")
}
