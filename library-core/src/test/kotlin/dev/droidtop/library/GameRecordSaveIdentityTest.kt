package dev.droidtop.library

import androidx.room.Room
import androidx.room.RoomDatabase
import dev.droidtop.library.saves.GameIdEntity
import dev.droidtop.library.saves.GameIdKind
import dev.droidtop.library.saves.SaveMatchHow
import dev.droidtop.library.saves.SaveRuleEntity
import dev.droidtop.library.saves.SaveRuleKind
import dev.droidtop.library.scraper.PcGameIds
import java.nio.file.Files
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GameRecordSaveIdentityTest {
    @Test
    fun `a reopened record keeps its store identity and user save rule through a rescan`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "game-record-identity").toFile()
        val historyPath = root.resolve("history.db").absolutePath
        val recordsDir = root.resolve("records")
        val gameFolder = root.resolve("games/example").absolutePath
        val entry = LibraryEntry(
            id = gameFolder,
            title = "Example",
            kind = LibraryEntryKind.RENPY,
            pcInfo = PcInfo(storeId = "steam:620", installed = true),
        )
        val renamed = entry.copy(title = "Example Definitive Edition")
        val provider = object : LibraryProvider {
            override val indexKey = "fixture-engine-provider"
            override val kinds = setOf(LibraryEntryKind.RENPY)
            override suspend fun scan() = listOf(renamed)
            override suspend fun launch(entry: LibraryEntry) = Unit
        }
        val launch = LaunchFacts.Engine(gameRoot = gameFolder, engine = "RENPY")
        val rule = SaveRuleEntity(entry.id, SaveRuleKind.COMPUTER, "user-selected-save", SaveMatchHow.YOU, 42L)
        val externalId = GameIdEntity(entry.id, GameIdKind.IGDB, "123")
        try {
            FileGameRecordStore(recordsDir).put(GameRecord(entry, provider = provider.indexKey, part = ScanStep.WHOLE, launch = launch))
            Room.databaseBuilder(context, PlayHistoryDatabase::class.java, historyPath).build().withDatabase { history ->
                history.saveRecordsDao().putId(externalId)
                history.saveRecordsDao().putRule(rule)
            }

            val records = FileGameRecordStore(recordsDir)
            val reopened = requireNotNull(records.get(entry.id))
            assertEquals(entry, reopened.entry)
            assertEquals(launch, reopened.launch)
            Room.inMemoryDatabaseBuilder(context, LibraryIndexDatabase::class.java).build().withDatabase { indexDb ->
                val index = RoomLibraryIndexStore(indexDb, records)
                val library = Library(listOf(provider), index = index, records = records)
                assertEquals(entry.id, index.load(provider.indexKey)?.entries()?.single()?.id)

                val visible = library.rescanKindsProgressive(provider.kinds).toList().last().single()
                assertEquals(renamed.title, visible.title)
                assertEquals(entry.id, visible.id)
                assertEquals(620, PcGameIds.of(visible).steamAppId)
            }

            val persisted = FileGameRecordStore(recordsDir).all().single()
            assertEquals(entry.id, persisted.entry.id)
            assertEquals(renamed.title, persisted.entry.title)
            assertEquals(620, PcGameIds.of(persisted.entry).steamAppId)
            assertEquals(launch, persisted.launch)
            Room.databaseBuilder(context, PlayHistoryDatabase::class.java, historyPath).build().withDatabase { history ->
                val saved = history.saveRecordsDao()
                assertEquals(rule, saved.ruleOf(persisted.entry.id))
                assertEquals(listOf(externalId), saved.idsOf(persisted.entry.id))
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private inline fun <T : RoomDatabase> T.withDatabase(block: (T) -> Unit) {
        try {
            block(this)
        } finally {
            close()
        }
    }
}
