package dev.droidtop.app.settings

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import dev.droidtop.app.LibraryCore
import dev.droidtop.library.LibraryEntry
import dev.droidtop.library.LibraryEntryKind
import dev.droidtop.library.consoles.RomDatabase
import dev.droidtop.library.imports.ImportPathIndex
import dev.droidtop.library.imports.LaunchBoxImport
import dev.droidtop.library.imports.PegasusImport
import dev.droidtop.library.settings.CatalogGroup
import dev.droidtop.library.settings.CatalogScreen
import dev.droidtop.library.settings.DocumentPickItem
import dev.droidtop.library.settings.TextBlockItem
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException

/**
 * Settings > Library > Import from another frontend (mytop-project/tracker#724): what a person kept in another frontend,
 * brought into droidtop's favourites and collections, matched against the games droidtop already has. Only read: no
 * ROM is touched, moved or copied, and the other frontend's files are never written. Each import says how many of
 * its games were found. Pegasus imports collections and favourites; LaunchBox imports favourites and play time.
 */
object FrontendImportCatalog {
    const val SCREEN_ID = "frontend_import"

    fun screen() = CatalogScreen(
        id = SCREEN_ID,
        title = "Import from another frontend",
        subtitle = "Favourites and collections, matched to your games. Your ROMs aren't touched",
        groups = { _ ->
            listOf(
                CatalogGroup(
                    id = "frontend_import_pegasus",
                    title = "Pegasus",
                    items = listOf(
                        DocumentPickItem(
                            id = "frontend_import_pegasus_metadata",
                            title = "Collections from metadata.pegasus.txt",
                            subtitle = "Each Pegasus collection becomes a collection here, with the games found",
                            // A .txt is often labelled octet-stream by file managers; the file is parsed before use.
                            mimeType = "*/*",
                            onPicked = { ctx, uri -> importPegasusCollections(ctx, uri) },
                        ),
                        DocumentPickItem(
                            id = "frontend_import_pegasus_favorites",
                            title = "Favourites from favorites.txt",
                            subtitle = "In Pegasus's data folder. The games found become favourites here",
                            mimeType = "*/*",
                            onPicked = { ctx, uri -> importPegasusFavorites(ctx, uri) },
                        ),
                    ),
                ),
                CatalogGroup(
                    id = "frontend_import_launchbox",
                    title = "LaunchBox",
                    items = listOf(
                        DocumentPickItem(
                            id = "frontend_import_launchbox_platform",
                            title = "Favourites and play time",
                            subtitle = "One platform at a time, from Data/Platforms/<platform>.xml",
                            mimeType = "*/*",
                            onPicked = { ctx, uri -> importLaunchBoxPlatform(ctx, uri) },
                        ),
                    ),
                ),
                CatalogGroup(
                    id = "frontend_import_note",
                    title = null,
                    items = listOf(
                        TextBlockItem(
                            id = "frontend_import_note_text",
                            text = "A game is found by its file: the same path, the same path inside a games folder, or " +
                                "the only game with that file name. Games droidtop has not found yet are listed as not " +
                                "in your library; scan your game folders first.",
                        ),
                    ),
                ),
            )
        },
    )

    private suspend fun readText(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.buffered()?.use { input ->
                input.mark(2)
                val first = input.read()
                val second = input.read()
                input.reset()
                val charset = when {
                    first == 0xFE && second == 0xFF -> Charsets.UTF_16
                    first == 0xFF && second == 0xFE -> Charsets.UTF_16
                    else -> Charsets.UTF_8
                }
                input.reader(charset).readText()
            }
        }.getOrNull()
    }

    private suspend fun roms(context: Context): List<LibraryEntry> =
        LibraryCore.library(context).currentEntriesOf(setOf(LibraryEntryKind.CONSOLE_ROM))

    private suspend fun markImportedFavorite(database: RomDatabase, id: String) {
        database.withTransaction {
            val dao = database.romDao()
            if (dao.getGameMetadataSingle(id)?.favorite != true) dao.setFavorite(id, favorite = true)
        }
    }

    private suspend fun importPegasusCollections(context: Context, uri: Uri): String {
        val text = readText(context, uri) ?: return "That file could not be read"
        val collections = PegasusImport.parseMetadata(text)
        if (collections.isEmpty()) return "No Pegasus collection in that file"
        val library = LibraryCore.library(context)
        val entries = roms(context)
        val byId = entries.associateBy { it.id }
        val pathIndex = ImportPathIndex(entries.map { it.id })
        val existing = library.getCollections().associateBy { it.name }
        var found = 0
        var total = 0
        for (collection in collections) {
            val match = PegasusImport.match(collection.files, pathIndex)
            total += collection.files.size
            found += match.ids.size
            if (match.ids.isEmpty()) continue
            val target = existing[collection.name] ?: library.createCollection(collection.name) ?: continue
            for (id in match.ids) {
                val entry = byId[id] ?: continue
                if (!library.isCollectionMember(target.id, entry)) library.toggleCollectionMembership(target.id, entry)
            }
        }
        return PegasusImport.reportLine(found, total, "${collections.size} collections")
    }

    /** Keys written before play history and import markers were saved together. */
    private const val KEY_LAUNCHBOX_DONE = "droidtop_import_launchbox_played"

    private suspend fun importLaunchBoxPlatform(context: Context, uri: Uri): String {
        val text = readText(context, uri) ?: return "That file could not be read"
        val games = LaunchBoxImport.parse(text)
        if (games.isEmpty()) return "No LaunchBox game in that file"
        val database = RomDatabase.get(context)
        val entries = roms(context)
        val byId = entries.associateBy { it.id }
        val pathIndex = ImportPathIndex(entries.map { it.id })
        val prefs = dev.droidtop.library.settings.CatalogPrefs.prefs(context)
        val done = withContext(Dispatchers.IO) { prefs.getStringSet(KEY_LAUNCHBOX_DONE, emptySet()).orEmpty().toSet() }
        var found = 0
        var timed = 0
        var historyFailures = 0
        val favoritesApplied = mutableSetOf<String>()
        for ((game, path) in LaunchBoxImport.match(games, pathIndex)) {
            val entry = byId[path] ?: continue
            found++
            if (game.favorite && favoritesApplied.add(path)) markImportedFavorite(database, path)
            val session = LaunchBoxImport.playSession(game, done, System::currentTimeMillis) ?: continue
            try {
                val recorded = withContext(Dispatchers.IO) {
                    dev.droidtop.library.settings.PlayLogStore.recordImported(
                        context, session.importKey, entry.id, entry.title, entry.systemId, session.startMs, session.endMs,
                    )
                }
                if (recorded) timed++
            } catch (_: IOException) {
                historyFailures++
            } catch (_: JSONException) {
                historyFailures++
            }
        }
        return buildString {
            append(PegasusImport.reportLine(found, games.size, "LaunchBox"))
            if (timed > 0) append("; play time added for $timed")
            if (historyFailures > 0) append("; could not save play time for $historyFailures")
        }
    }

    private suspend fun importPegasusFavorites(context: Context, uri: Uri): String {
        val text = readText(context, uri) ?: return "That file could not be read"
        val files = PegasusImport.parseFavorites(text)
        if (files.isEmpty()) return "No favourite in that file"
        val database = RomDatabase.get(context)
        val entries = roms(context)
        val match = PegasusImport.match(files, entries.map { it.id })
        for (id in match.ids) markImportedFavorite(database, id)
        return PegasusImport.reportLine(match.ids.size, files.size, "Favourites")
    }
}
