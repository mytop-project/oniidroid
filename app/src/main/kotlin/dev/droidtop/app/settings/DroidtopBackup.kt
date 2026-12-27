package dev.droidtop.app.settings

import android.content.Context
import android.net.Uri
import dev.droidtop.pluginhost.PluginStore
import dev.droidtop.library.integrations.PluginCatalogSources
import dev.droidtop.library.integrations.PluginRestoreHints
import dev.droidtop.library.integrations.RestoredCatalog
import dev.droidtop.library.integrations.RestoredPlugin
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Back up droidtop" and "Restore droidtop" (docs/SPEC.md "Data", decided 2026-09-24, mytop-project/tracker#625): one zip
 * archive with what a person did in droidtop, so a new device picks up where the old one was.
 *
 * What it holds: the settings ([settings.json][SETTINGS], the same JSON "Back up settings" wrote), the game records
 * under `files/library/games`, the play log, the person's own databases (play history, favourites, collections, links;
 * scraped metadata and edits), and plugin/catalog reinstallation hints. What it never holds: games, ROMs, downloaded themes,
 * folder grants, catalog trust and plugin approvals, which need the person's consent again, and plugins themselves, which are fetched
 * and verified anew from their sources.
 *
 * A restore applies the settings at once and stages every file in [PENDING]; the next start of droidtop moves them
 * into place ([finishPendingRestore]) before anything opens a database, so nothing is replaced under a running library.
 */
object DroidtopBackup {
    const val FORMAT = 1
    const val MANIFEST = "manifest.json"
    const val SETTINGS = "settings.json"
    const val PLUGINS = "plugins.json"
    private const val CATALOGS = "catalogs.json"
    private const val PLUGIN_DATA = "plugin-data"

    /**
     * The remote desktop pairing: windowcast's client folder in `filesDir` (its identity seed and the hosts it trusts,
     * ComputerLaunch.windowcastDir). Only the move between the two installations carries it, and only with sign-ins
     * (owner, 2026-12-11: "transfer as much of that as possible"); a backup to a file or a share never does, since
     * the seed is the device's own key to its desktops.
     */
    private const val PAIRING = "windowcast"

    /** The databases holding the person's own data, by file name. The scan caches and indexes are rebuilt, never copied. */
    val DATABASES = listOf("droidtop-play-history.db", "droidtop-rom-cache.db")

    /** Where the files of an archive wait for the next start. */
    private const val PENDING = "restore-pending"
    private const val PREVIOUS_PENDING = "restore-pending-previous"

    /** The trees of `filesDir` an archive carries, as the archive names them. */
    private val FILE_TREES = listOf("library/games")
    // The person's own ratings and statuses (mytop-project/tracker#722) travel with the play log.
    private val FILES = listOf("play-log.json", dev.droidtop.library.settings.GameMarks.FILE)

    /**
     * Where an archive entry goes, relative to droidtop's own data, or null when it is not one an archive of this
     * format may hold: only the known files and trees, and never a name that climbs out of them. Pure.
     */
    fun destinationOf(name: String): String? {
        if (name.startsWith("/") || name.contains('\\') || name.split('/').any { it == ".." || it == "." }) return null
        if (name == SETTINGS || name == MANIFEST || name == PLUGINS || name == CATALOGS) return null
        if (name.startsWith("databases/")) return name.removePrefix("databases/").takeIf { it in DATABASES }?.let { "databases/$it" }
        if (!name.startsWith("files/")) return null
        val rest = name.removePrefix("files/")
        if (rest in FILES) return name
        return name.takeIf { FILE_TREES.any { tree -> rest.startsWith("$tree/") && rest.length > tree.length + 1 } }
    }

    /** Where a pairing entry goes ([PAIRING]), or null for any other name or one that climbs out. Pure. */
    fun pairingDestinationOf(name: String): String? {
        val parts = name.split('/')
        if (parts.size < 2 || parts[0] != PAIRING) return null
        if (parts.drop(1).any { it.isEmpty() || it == "." || it == ".." || '\\' in it }) return null
        return "files/$name"
    }

    /** Writes the archive to [uri]: [settings] from the settings screen, the rest read here. Disk work. */
    fun write(context: Context, uri: Uri, settings: JSONObject, includePluginData: Boolean = false): String =
        context.contentResolver.openOutputStream(uri)?.use { raw ->
            write(context, raw, settings, includePluginData)
        } ?: error("the file could not be opened")

    /** Writes the archive to [out] (a picked file, or a file sent on to a share). Disk work. */
    fun write(
        context: Context,
        out: OutputStream,
        settings: JSONObject,
        includePluginData: Boolean = false,
        includePairing: Boolean = false,
    ): String {
        val files = context.filesDir
        val plugins = runCatching { dev.droidtop.pluginhost.PluginStore.installed(context) }.getOrDefault(emptyList())
        var games = 0
        var pluginFiles = 0
        out.let { raw ->
            ZipOutputStream(raw).use { zip ->
                fun put(name: String, bytes: ByteArray) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
                put(
                    MANIFEST,
                    JSONObject().put("format", FORMAT).put("createdAt", System.currentTimeMillis())
                        .put("app", dev.droidtop.app.update.AppSelfUpdate.installedVersionName(context)).toString(2).toByteArray(),
                )
                put(SETTINGS, settings.toString(2).toByteArray())
                put(
                    PLUGINS,
                    JSONArray(plugins.map { JSONObject().put("id", it.manifest.id).put("label", it.manifest.label).put("version", it.manifest.version).put("origin", it.manifest.origin) })
                        .toString(2).toByteArray(),
                )
                // Review hints, not trust records: omit keys, disclaimer acceptance, approvals and code.
                val catalogHints = PluginCatalogSources.added(PluginCatalogSources.storeFile(context)).mapNotNull { catalog ->
                    catalog.indexUrl?.let { RestoredCatalog(catalog.id, catalog.name, it) }
                }
                val addresses = PluginRestoreHints(catalogs = catalogHints).toJson().getJSONArray("catalogs")
                put(CATALOGS, PluginRestoreHints(catalogs = PluginRestoreHints.catalogsFrom(addresses))
                    .toJson().getJSONArray("catalogs").toString(2).toByteArray())
                for (tree in FILE_TREES) {
                    val root = File(files, tree)
                    root.walkTopDown().filter { it.isFile }.forEach { file ->
                        put("files/$tree/" + file.relativeTo(root).invariantSeparatorsPath, file.readBytes())
                        if (tree == "library/games") games++
                    }
                }
                for (name in FILES) File(files, name).takeIf { it.isFile }?.let { put("files/$name", it.readBytes()) }
                for (name in DATABASES) {
                    checkpoint(context, name)
                    context.getDatabasePath(name).takeIf { it.isFile }?.let { put("databases/$name", it.readBytes()) }
                }
                if (includePluginData) for (plugin in plugins) {
                    val key = PluginStore.backupDataKey(plugin) ?: continue
                    val root = PluginStore.dataPathFor(context, plugin.manifest.id).toPath()
                    if (!java.nio.file.Files.isDirectory(root, java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue
                    var remaining = PluginStore.storageLimits.max()
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    java.nio.file.Files.walk(root).use { paths ->
                        for (path in paths.iterator()) {
                            if (!java.nio.file.Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue
                            val name = "$PLUGIN_DATA/$key/" + root.relativize(path).toFile().invariantSeparatorsPath
                            if (pluginDataDestination(name) == null) continue
                            zip.putNextEntry(ZipEntry(name))
                            java.nio.file.Files.newInputStream(path, java.nio.file.LinkOption.NOFOLLOW_LINKS).use {
                                remaining = copyPluginFile(it, zip, remaining, buffer)
                            }
                            zip.closeEntry()
                            pluginFiles++
                        }
                    }
                }
                if (includePairing) {
                    val root = File(files, PAIRING)
                    root.walkTopDown().onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }
                        .filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) }
                        .forEach { file -> put("$PAIRING/" + file.relativeTo(root).invariantSeparatorsPath, file.readBytes()) }
                }
            }
        }
        return "Backed up OniiDroid: settings, $games game records, play history, favourites, collections, scraped " +
            "details and a list of ${plugins.size} plugins" +
            if (includePluginData) ", including $pluginFiles plugin files" else ""
    }

    /** Folds the write-ahead log into [name]'s main file, so the copy is whole. */
    private fun checkpoint(context: Context, name: String) {
        val db = when (name) {
            "droidtop-play-history.db" -> dev.droidtop.library.PlayHistoryDatabase.get(context)
            "droidtop-rom-cache.db" -> dev.droidtop.library.consoles.RomDatabase.get(context)
            else -> return
        }
        runCatching { db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() } }
    }

    /** What reading an archive found: its settings, and how many files wait for the next start. */
    data class Staged(
        val settings: JSONObject?,
        val files: Int,
        val pluginHints: PluginRestoreHints,
    ) {
        val plugins: List<String> get() = pluginHints.plugins.map { it.label }
    }

    /**
     * Reads the archive at [uri]: its settings are handed back to be applied now, and every file it may hold is staged
     * for the next start. An entry it may not hold is skipped. Disk work.
     */
    fun stage(context: Context, uri: Uri): Staged =
        context.contentResolver.openInputStream(uri)?.use { raw -> stage(context, raw) } ?: error("the file could not be opened")

    /** [stage] from [input] (a picked file, or one fetched from a share). Disk work. */
    @Synchronized
    fun stage(
        context: Context,
        input: InputStream,
        includePluginData: Boolean = false,
        includePairing: Boolean = false,
        verifyComplete: () -> Unit = {},
    ): Staged {
        val pending = File(context.filesDir, PENDING)
        val previous = File(context.filesDir, PREVIOUS_PENDING)
        recoverPendingRestore(pending, previous)
        val work = java.nio.file.Files.createTempDirectory(context.filesDir.toPath(), "$PENDING-import-").toFile()
        try {
            val incoming = File(work, "incoming").apply { mkdir() }
            val staged = readArchive(input, incoming, includePluginData, includePairing)
            verifyComplete()
            val hadPending = pending.exists()
            if (hadPending) moveRestoreDirectory(pending, previous)
            try {
                moveRestoreDirectory(incoming, pending)
            } catch (failure: java.io.IOException) {
                if (hadPending) {
                    try {
                        moveRestoreDirectory(previous, pending)
                    } catch (rollback: java.io.IOException) {
                        failure.addSuppressed(rollback)
                    }
                }
                throw failure
            }
            previous.deleteRecursively()
            return staged
        } finally {
            work.deleteRecursively()
        }
    }

    private fun moveRestoreDirectory(from: File, to: File) {
        java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }

    private fun pluginDataDestination(name: String): String? {
        val parts = name.split('/')
        if (parts.size < 3 || parts[0] != PLUGIN_DATA || !parts[1].matches(Regex("[a-f0-9]{64}"))) return null
        return name.takeIf { parts.drop(2).all { it.isNotEmpty() && it != "." && it != ".." && '\\' !in it } }
    }

    private fun copyPluginFile(input: InputStream, output: OutputStream, available: Long, buffer: ByteArray): Long {
        var remaining = available
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return remaining
            if (read > remaining) throw java.io.IOException("Plugin data exceeds the maximum storage quota")
            output.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun recoverPendingRestore(pending: File, previous: File) {
        if (!previous.exists()) return
        if (pending.exists()) {
            if (!previous.deleteRecursively()) throw java.io.IOException("Couldn’t remove the superseded restore")
        } else {
            moveRestoreDirectory(previous, pending)
        }
    }

    internal fun readArchive(input: InputStream, pending: File, includePluginData: Boolean, includePairing: Boolean = false): Staged {
        var settings: JSONObject? = null
        var manifest: JSONObject? = null
        var plugins = emptyList<RestoredPlugin>()
        var catalogs = emptyList<RestoredCatalog>()
        var files = 0
        val pluginSpace = mutableMapOf<String, Long>()
        val pluginBuffer = ByteArray(DEFAULT_BUFFER_SIZE)
        input.let { raw ->
            ZipInputStream(raw).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    when (entry.name) {
                        MANIFEST -> manifest = JSONObject(zip.readBytes().decodeToString())
                        SETTINGS -> settings = JSONObject(zip.readBytes().decodeToString())
                        PLUGINS -> plugins = PluginRestoreHints.pluginsFrom(readHintsArray(zip))
                        CATALOGS -> catalogs = PluginRestoreHints.catalogsFrom(readHintsArray(zip))
                        else -> {
                            val pluginDestination = if (includePluginData) pluginDataDestination(entry.name) else null
                            val to = destinationOf(entry.name) ?: pluginDestination
                                ?: (if (includePairing) pairingDestinationOf(entry.name) else null) ?: continue
                            val target = File(pending, to).apply { parentFile?.mkdirs() }
                            if (pluginDestination == null) {
                                target.outputStream().use { zip.copyTo(it) }
                            } else {
                                val key = pluginDestination.substringAfter('/').substringBefore('/')
                                val remaining = pluginSpace[key] ?: PluginStore.storageLimits.max()
                                java.nio.file.Files.newOutputStream(target.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW).use {
                                    pluginSpace[key] = copyPluginFile(zip, it, remaining, pluginBuffer)
                                }
                            }
                            files++
                        }
                    }
                }
            }
        }
        val format = manifest?.optInt("format", 0) ?: 0
        check(format in 1..FORMAT) { "not an OniiDroid backup this version can read" }
        val pluginHints = PluginRestoreHints(plugins, catalogs)
        if (pluginHints.plugins.isNotEmpty() || pluginHints.catalogs.isNotEmpty()) {
            PluginRestoreHints.write(File(pending, PluginRestoreHints.FILE_NAME), pluginHints)
        }
        return Staged(settings, files, pluginHints)
    }

    private fun readHintsArray(input: InputStream): JSONArray {
        val bytes = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        copyPluginFile(input, bytes, PluginRestoreHints.MAX_ARCHIVE_BYTES.toLong(), buffer)
        return JSONArray(bytes.toString(Charsets.UTF_8.name()))
    }

    /**
     * Moves a staged restore into place: the game records' tree and the databases are replaced whole, the play log
     * replaced. Called first thing at start (DroidtopApplication), before any database is opened. Disk work, small.
     */
    @Synchronized
    fun finishPendingRestore(context: Context) {
        val pending = File(context.filesDir, PENDING)
        try {
            recoverPendingRestore(pending, File(context.filesDir, PREVIOUS_PENDING))
        } catch (failure: java.io.IOException) {
            android.util.Log.w("droidtop.backup", "Recovering a pending restore failed", failure)
            return
        }
        if (!pending.isDirectory) return
        runCatching {
            for (tree in FILE_TREES) {
                val staged = File(pending, "files/$tree")
                if (!staged.isDirectory) continue
                val target = File(context.filesDir, tree)
                target.deleteRecursively()
                target.parentFile?.mkdirs()
                staged.copyRecursively(target, overwrite = true)
            }
            for (name in FILES) {
                File(pending, "files/$name").takeIf { it.isFile }?.copyTo(File(context.filesDir, name), overwrite = true)
            }
            for (name in DATABASES) {
                val staged = File(pending, "databases/$name").takeIf { it.isFile } ?: continue
                val target = context.getDatabasePath(name)
                target.parentFile?.mkdirs()
                for (suffix in listOf("-wal", "-shm", "-journal")) File(target.path + suffix).delete()
                staged.copyTo(target, overwrite = true)
            }
            // The pairing replaces this app's whole windowcast folder, so identity and trusted hosts stay one pair.
            File(pending, "files/$PAIRING").takeIf { it.isDirectory }?.let { staged ->
                val target = File(context.filesDir, PAIRING)
                target.deleteRecursively()
                staged.copyRecursively(target, overwrite = true)
            }
            File(pending, PLUGIN_DATA).listFiles()?.filter { it.isDirectory }?.forEach {
                PluginStore.stageRestoredData(context, it.name, it)
            }
            // Persist only sanitized checklist hints. Nothing installs or trusts a plugin or catalog on restore.
            File(pending, PluginRestoreHints.FILE_NAME).takeIf { it.isFile }?.let { staged ->
                val target = File(context.filesDir, PluginRestoreHints.FILE_NAME)
                PluginRestoreHints.write(target, PluginRestoreHints.read(target).mergedWith(PluginRestoreHints.read(staged)))
            }
        }.onFailure { android.util.Log.w("droidtop.backup", "Finishing a restore failed", it) }
        pending.deleteRecursively()
    }
}
