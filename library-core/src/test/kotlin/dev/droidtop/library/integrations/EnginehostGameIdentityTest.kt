package dev.droidtop.library.integrations

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class EnginehostGameIdentityTest {
    private data class Game(val key: String, val root: String)

    @Test fun onlyUniqueExistingCanonicalGameRootMatches() {
        val base = Files.createTempDirectory("enginehost-game-identity").toFile()
        try {
            val root = base.resolve("game").apply { mkdir() }.canonicalPath
            val one = Game("local:fixture", root)
            val another = Game("local:second", base.resolve("other").apply { mkdir() }.canonicalPath)
            assertEquals(one, EnginehostGameIdentity.exact(listOf(one, another), root, Game::root))
            assertNull(EnginehostGameIdentity.exact(listOf(one, one.copy(key = "local:duplicate")), root, Game::root))
            assertNull(EnginehostGameIdentity.exact(listOf(one), base.canonicalPath, Game::root))
            assertNull(EnginehostGameIdentity.exact(listOf(one), "game", Game::root))
        } finally {
            base.deleteRecursively()
        }
    }

    @Test fun aliasesCannotAdmitOrHideAnAmbiguousGame() {
        val base = Files.createTempDirectory("enginehost-game-alias").toFile()
        try {
            val root = base.resolve("game").apply { mkdir() }.canonicalFile
            val alias = base.resolve("alias")
            Files.createSymbolicLink(alias.toPath(), root.toPath())
            val one = Game("local:fixture", root.path)
            val aliased = Game("local:alias", alias.path)
            assertNull(EnginehostGameIdentity.exact(listOf(aliased), alias.path, Game::root))
            assertNull(EnginehostGameIdentity.exact(listOf(aliased), root.path, Game::root))
            assertNull(EnginehostGameIdentity.exact(listOf(one, aliased), root.path, Game::root))
            assertNull(EnginehostGameIdentity.exact(listOf(one), root.resolve("../game").path, Game::root))
            Files.delete(alias.toPath())
        } finally {
            base.deleteRecursively()
        }
    }

    @Test fun unavailableRootIsNeverCreatedAndNoParentFallbackOccurs() {
        val base = Files.createTempDirectory("enginehost-removable").toFile()
        try {
            val missing = base.resolve("removable/game")
            val indexed = Game("local:fixture", missing.path)
            assertNull(EnginehostGameIdentity.exact(listOf(indexed), missing.path, Game::root))
            assertFalse(base.resolve("removable").exists())
            val file = base.resolve("not-a-directory").apply { writeText("fixture") }
            assertNull(EnginehostGameIdentity.exact(listOf(Game("local:file", file.path)), file.path, Game::root))
        } finally {
            base.deleteRecursively()
        }
    }
}
