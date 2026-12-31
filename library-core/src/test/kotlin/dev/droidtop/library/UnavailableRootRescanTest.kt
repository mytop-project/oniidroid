package dev.droidtop.library

import dev.droidtop.library.settings.LibraryRescan
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * "An unmounted root is skipped by every walk, never emptied" (docs/SPEC.md 7g), over a synthetic library on disk:
 * an internal games folder and a card folder, each holding game folders. A walk that cannot list a root leaves its
 * games as the library held them, a game that really went away inside a readable root is missing, a moved folder is
 * found where it is now without a second copy, and the card coming back brings its games back unchanged.
 */
class UnavailableRootRescanTest {
    private lateinit var base: File
    private lateinit var internal: File
    private lateinit var card: File

    /** A folder walk shaped like the engine and ROM walks: [GamesRoots.walkable] first, then each top folder, then the root. */
    private class DiskFolderProvider(private val roots: () -> List<File>) : LibraryProvider {
        override val kinds = setOf(LibraryEntryKind.RENPY)
        override suspend fun scan(): List<LibraryEntry> = emptyList()
        override suspend fun launch(entry: LibraryEntry) {}
        override fun scanProgressive(): Flow<ScanStep> = flow {
            for (root in GamesRoots.walkable(roots(), "test")) {
                val folders = root.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }
                for (folder in folders) {
                    val games = folder.listFiles().orEmpty().filter { File(it, "game.rpy").isFile }.sortedBy { it.name }
                    emit(ScanStep.Segment(folder.absolutePath, root.absolutePath, games.map(::entry)))
                }
                emit(ScanStep.RootDone(root.absolutePath, folders.map { it.absolutePath }))
            }
        }

        companion object {
            fun entry(game: File) = LibraryEntry(id = game.absolutePath, title = game.name, kind = LibraryEntryKind.RENPY)
        }
    }

    private class MemoryIndex : LibraryIndexStore {
        val slices = mutableMapOf<String, LibrarySlice>()
        override suspend fun load(providerKey: String): LibrarySlice? = slices[providerKey]
        override suspend fun save(providerKey: String, slice: LibrarySlice) { slices[providerKey] = slice }
    }

    private fun game(root: File, folder: String, name: String): File =
        File(File(root, folder), name).apply { mkdirs(); File(this, "game.rpy").writeText("label start:\n") }

    @Before fun library() {
        base = Files.createTempDirectory("unavailable-root").toFile()
        internal = File(base, "internal/Games").apply { mkdirs() }
        card = File(base, "card/Games").apply { mkdirs() }
        game(internal, "Visual novels", "Spring Days v0.3")
        game(internal, "Visual novels", "Harbor Lights")
        game(card, "Big games", "Long Night")
        game(card, "Big games", "Quiet Garden")
    }

    @After fun clean() {
        base.setReadable(true)
        base.walkBottomUp().forEach { it.setReadable(true); it.setExecutable(true) }
        base.deleteRecursively()
    }

    private fun rescan(library: Library) = runBlocking { library.rescanKindsProgressive(setOf(LibraryEntryKind.RENPY)).toList() }

    private fun MemoryIndex.entries(provider: LibraryProvider) = slices.getValue(provider.indexKey).entries()

    @Test fun walkableKeepsOnlyRootsThatListNow() {
        val plainFile = File(base, "not-a-folder").apply { writeText("") }
        val gone = File(base, "card-that-is-out/Games")
        assertEquals(listOf(internal, card), GamesRoots.walkable(listOf(internal, gone, plainFile, card), "test"))
        // Access taken away: the folder is there and cannot be listed. A test running as root lists it anyway.
        val locked = File(base, "locked").apply { mkdirs(); setReadable(false) }
        assumeTrue("listing ignores permissions for this user", locked.list() == null)
        assertEquals(listOf(internal), GamesRoots.walkable(listOf(internal, locked), "test"))
    }

    @Test fun aCardThatIsOutKeepsItsGamesAndComesBackWithoutCopies() {
        val provider = DiskFolderProvider { listOf(internal, card) }
        val index = MemoryIndex()
        val library = Library(listOf(provider), index = index)
        rescan(library)
        val everyGame = index.entries(provider).map { it.title }.sorted()
        assertEquals(listOf("Harbor Lights", "Long Night", "Quiet Garden", "Spring Days v0.3"), everyGame)

        // The card is pulled: its root no longer lists.
        val parked = File(base, "card-parked")
        assertTrue(card.parentFile.renameTo(parked))
        rescan(library)
        val whileOut = index.entries(provider)
        assertEquals(everyGame, whileOut.map { it.title }.sorted())
        assertTrue("a card that is out marks nothing missing", whileOut.none { it.missing })

        // On the internal folder, one game is deleted and one moves to another folder.
        File(internal, "Visual novels/Harbor Lights").deleteRecursively()
        assertTrue(File(internal, "Visual novels/Spring Days v0.3").renameTo(File(File(internal, "Favourites").apply { mkdirs() }, "Spring Days v0.3")))
        rescan(library)
        val afterMove = index.entries(provider)
        assertTrue(afterMove.single { it.title == "Harbor Lights" }.missing)
        val spring = afterMove.filter { it.title == "Spring Days v0.3" }
        // Found where it is now, and kept missing where it was until the person folds the two (MissingGames).
        assertEquals(1, spring.count { !it.missing })
        assertTrue(spring.single { !it.missing }.id.contains("/Favourites/"))
        assertEquals(afterMove.size, afterMove.map { it.id }.distinct().size)

        // The card comes back: its games are there, once each, and nothing of theirs changed.
        assertTrue(parked.renameTo(card.parentFile))
        rescan(library)
        val back = index.entries(provider)
        val cardGames = back.filter { it.id.startsWith(card.absolutePath) }
        assertEquals(listOf("Long Night", "Quiet Garden"), cardGames.map { it.title }.sorted())
        assertFalse(cardGames.any { it.missing })
        assertEquals(back.size, back.map { it.id }.distinct().size)
    }

    @Test fun aFinishedRescanSaysWhichFoldersItLeftAlone() {
        assertEquals(
            "Rescan finished in 4 s: 12 game folders and store entries, 30 apps.",
            LibraryRescan.finishedLine(4, 12, 30, emptyList()),
        )
        assertEquals(
            "Rescan finished in 4 s: 12 game folders and store entries, 30 apps. " +
                "Couldn't read the games folder Games, so its games were kept as they were.",
            LibraryRescan.finishedLine(4, 12, 30, listOf(card.absolutePath)),
        )
        assertEquals(
            "Rescan finished in 4 s: 12 game folders and store entries, 30 apps. " +
                "Couldn't read 2 games folders (Games, ROMs), so their games were kept as they were.",
            LibraryRescan.finishedLine(4, 12, 30, listOf(card.absolutePath, "/storage/0000-0000/ROMs/")),
        )
    }
}
