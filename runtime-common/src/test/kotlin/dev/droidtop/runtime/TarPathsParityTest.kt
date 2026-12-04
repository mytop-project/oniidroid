package dev.droidtop.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [Legacy] is the removed TarPaths, verbatim from develop c469d67b8; the adapter over mytop-archives must answer every
 * sample the same way (mytop-project/tracker#960 step 1.7). Delete both once the shared rule has shipped.
 */
class TarPathsParityTest {
    private object Legacy {
        fun relative(name: String): String? {
            if ('\u0000' in name) return null
            val components = name.split('/').filter { it.isNotEmpty() && it != "." }
            if (components.any { it == ".." }) return null
            return components.joinToString("/")
        }

        fun ancestors(path: String): List<String> {
            val result = mutableListOf<String>()
            var index = path.indexOf('/')
            while (index >= 0) {
                result += path.substring(0, index)
                index = path.indexOf('/', index + 1)
            }
            return result
        }

        fun parent(path: String): String = path.substringBeforeLast('/', "")

        fun child(parent: String, name: String): String = if (parent.isEmpty()) name else "$parent/$name"
    }

    private val names = listOf(
        "", ".", "..", "./", "/", "//", "a", "a/", "./usr/bin/", "/etc", "a//./b", "a/../../b", "../etc/passwd", "a/..",
        "a\u0000b", "\u0000", "a\\..\\b", "..a/b..", "a/b/c/d/e", "é/ü", " ", "a/ /b",
    )

    @Test
    fun `adapter and removed code agree on every sample`() {
        for (n in names) {
            assertEquals(n, Legacy.relative(n), TarPaths.relative(n))
            assertEquals(n, Legacy.ancestors(n), TarPaths.ancestors(n))
            assertEquals(n, Legacy.parent(n), TarPaths.parent(n))
            for (m in names) assertEquals("$n|$m", Legacy.child(n, m), TarPaths.child(n, m))
        }
    }
}
