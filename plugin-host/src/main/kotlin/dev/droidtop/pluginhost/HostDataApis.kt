package dev.droidtop.pluginhost

import dev.droidtop.net.AtomicWrite
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * A plugin's own data, kept by droidtop (docs/plugin-api.md 3 H1): the folder `filesDir/plugins/<id>/data`, the same one
 * a full-trust plugin gets as `privateDataDir`, reached by name. A contained plugin can open no path, so this is where
 * it keeps its settings, its downloads and anything else of its own. Names are relative paths of `[A-Za-z0-9._-]`
 * segments; nothing outside the folder can be named. Writes stop at [LIMIT_BYTES] (docs/plugin-api.md 8).
 */
class PluginDataStore(val root: File, val limitBytes: Long = LIMIT_BYTES) {
    private val writeLock = writeLocks[Math.floorMod(root.toPath().toAbsolutePath().normalize().hashCode(), writeLocks.size)]
    /** The file [name] means inside this plugin's folder; throws INVALID_ARGS for a name that is not one. */
    fun resolve(name: String): File {
        val segments = name.split('/')
        val valid = name.length in 1..MAX_NAME &&
            segments.size <= MAX_DEPTH &&
            segments.all { it.isNotEmpty() && it != "." && it != ".." && SEGMENT.matches(it) }
        if (!valid) throw BrokerException(PluginErrorCode.INVALID_ARGS, "a data name is 1 to $MAX_NAME characters of letters, digits, '.', '_' and '-', in at most $MAX_DEPTH folders")
        return File(root, name)
    }

    data class StorageUsage(val savedBytes: Long, val cacheBytes: Long) {
        val totalBytes: Long get() = savedBytes + cacheBytes
    }

    /** Count the files owned by this store without following symbolic links. */
    fun storageUsage(checkCancelled: () -> Unit = {}): StorageUsage {
        val path = root.toPath()
        val cacheRoots = cacheRoots(path)
        var savedBytes = 0L
        var cacheBytes = 0L
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkCancelled()
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                checkCancelled()
                if (attrs.isRegularFile) {
                    if (cacheRoots.any { file.startsWith(it) }) cacheBytes += attrs.size() else savedBytes += attrs.size()
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                checkCancelled()
                if (exc is NoSuchFileException) return FileVisitResult.CONTINUE
                throw exc
            }
        })
        return StorageUsage(savedBytes, cacheBytes)
    }

    /** Bytes the folder holds now. */
    fun usage(): Long = storageUsage().totalBytes

    /** Refuses a write that would take the folder past [LIMIT_BYTES]. */
    fun requireRoom(adding: Long, replacing: File? = null) {
        val after = usage() - (replacing?.takeIf { it.isFile }?.length() ?: 0L) + adding
        if (after > limitBytes) throw BrokerException(
            PluginErrorCode.RATE_LIMITED,
            "This plugin would exceed its ${limitBytes / (1024 * 1024)} MiB storage limit. Open Settings > Plugins > Storage to change the limit or clear data.",
        )
    }

    internal fun <T> withQuota(adding: Long, replacing: File? = null, write: () -> T): T = synchronized(writeLock) {
        requireRoom(adding, replacing)
        write()
    }

    fun write(name: String, bytes: ByteArray, append: Boolean): Long {
        val file = resolve(name)
        return withQuota(bytes.size.toLong(), if (append) null else file) {
            if (file.isDirectory) throw BrokerException(PluginErrorCode.INVALID_ARGS, "$name is a folder")
            file.parentFile?.mkdirs()
            if (append) {
                file.appendBytes(bytes)
            } else {
                // Written whole through AtomicWrite: a crash never leaves half a file under the plugin's name.
                try {
                    AtomicWrite.bytes(file, bytes)
                } catch (e: java.io.IOException) {
                    throw BrokerException(PluginErrorCode.FAILED, "$name could not be written")
                }
            }
            file.length()
        }
    }

    fun read(name: String, offset: Long, length: Int): Pair<ByteArray, Long> {
        val file = resolve(name)
        if (!file.isFile) throw BrokerException(PluginErrorCode.NOT_FOUND, "no data named $name")
        return java.io.RandomAccessFile(file, "r").use { raf ->
            val size = raf.length()
            val start = offset.coerceIn(0L, size)
            val count = minOf(length.toLong(), size - start).toInt().coerceAtLeast(0)
            val bytes = ByteArray(count)
            raf.seek(start)
            var filled = 0
            while (filled < count) {
                val read = raf.read(bytes, filled, count - filled)
                if (read < 0) return@use bytes.copyOf(filled) to raf.length()
                filled += read
            }
            bytes to size
        }
    }

    fun list(prefix: String): JSONArray {
        val out = JSONArray()
        if (!root.isDirectory) return out
        root.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }.forEach { file ->
            val name = file.relativeTo(root).path.replace(File.separatorChar, '/')
            if (name.startsWith(prefix)) out.put(JSONObject().put("name", name).put("size", file.length()).put("modified", file.lastModified()))
        }
        return out
    }

    fun delete(name: String): Boolean = synchronized(writeLock) {
        val file = resolve(name)
        file.isFile && file.delete()
    }

    /** Renames [from] to [to] inside the folder, replacing [to]: how a finished download or extraction takes its final name. */
    fun move(from: String, to: String): Boolean = synchronized(writeLock) {
        val source = resolve(from)
        val target = resolve(to)
        if (!source.isFile) throw BrokerException(PluginErrorCode.NOT_FOUND, "no data named $from")
        if (target.isDirectory) throw BrokerException(PluginErrorCode.INVALID_ARGS, "$to is a folder")
        target.parentFile?.mkdirs()
        source.renameTo(target)
    }

    companion object {
        private val writeLocks = Array(64) { Any() }

        internal fun cacheRoots(root: Path): List<Path> = listOf(
            root.resolve(PluginContext.CACHE_DIR),
            root.resolve("app-data").resolve(PluginContext.CACHE_DIR),
            root.resolve("app-data-de").resolve(PluginContext.CACHE_DIR),
        )

        const val LIMIT_BYTES = 512L * 1024 * 1024
        const val MAX_NAME = 255
        const val MAX_DEPTH = 8
        private val SEGMENT = Regex("^[A-Za-z0-9._-]+$")
    }
}

internal object HostDataApis {
    /** The most one write takes; it travels as text inside the call. Larger files are appended or opened (`data.open`). */
    const val MAX_CHUNK = 128 * 1024

    /**
     * The most one `data.read` (and `files.read`) returns: 48 KiB (docs/plugin-api.md 3 H1, mytop-project/tracker#544 item 4).
     * The reply crosses the broker as UTF-16 text, and base64 adds a third: 120 KiB came back as a 327808-byte binder
     * reply ("Large reply transaction"). 48 KiB is about 130 KB on the binder, well under it. A longer `length` is
     * answered with this much and `eof: false`, so a reader that loops until `eof` reads every file as before; a large
     * file is better opened (`data.open`, a descriptor).
     */
    const val MAX_READ = 48 * 1024

    private fun invalid(message: String): Nothing = throw BrokerException(PluginErrorCode.INVALID_ARGS, message)

    fun storeOf(env: BrokerEnvironment, record: PluginRecord): PluginDataStore =
        env.dataStore(record.manifest.id) ?: throw BrokerException(PluginErrorCode.UNSUPPORTED, "this OniiDroid keeps no plugin data")

    private fun bytesOf(args: JSONObject): ByteArray = when {
        args.has("base64") -> runCatching { Base64.getDecoder().decode(args.optString("base64")) }.getOrElse { invalid("base64 is not base64") }
        args.has("text") -> args.optString("text").toByteArray(Charsets.UTF_8)
        else -> invalid("give text or base64")
    }.also { if (it.size > MAX_CHUNK) invalid("one write is at most ${MAX_CHUNK / 1024} KiB; append the rest, or open the file") }

    // No permission: a plugin's own data is always available (docs/plugin-api.md 4.1).
    val ops: List<HostOp> = listOf(
        HostOp("data", "write", target = { it.optString("name") }) { env, record, args ->
            val size = storeOf(env, record).write(args.optString("name"), bytesOf(args), args.optBoolean("append", false))
            JSONObject().put("size", size)
        },
        HostOp("data", "read", target = { it.optString("name") }) { env, record, args ->
            val length = args.optInt("length", MAX_READ).coerceIn(0, MAX_READ)
            val offset = args.optLong("offset", 0L)
            val (bytes, size) = storeOf(env, record).read(args.optString("name"), offset, length)
            val out = JSONObject().put("size", size).put("eof", offset.coerceIn(0L, size) >= size - bytes.size)
            if (args.optString("as") == "base64") out.put("base64", Base64.getEncoder().encodeToString(bytes)) else out.put("text", bytes.toString(Charsets.UTF_8))
        },
        HostOp("data", "list") { env, record, args ->
            JSONObject().put("files", storeOf(env, record).list(args.optString("prefix")))
        },
        HostOp("data", "delete", target = { it.optString("name") }) { env, record, args ->
            JSONObject().put("deleted", storeOf(env, record).delete(args.optString("name")))
        },
        HostOp("data", "move", target = { it.optString("from") + " -> " + it.optString("to") }) { env, record, args ->
            JSONObject().put("moved", storeOf(env, record).move(args.optString("from"), args.optString("to")))
        },
        // Where a file of the plugin's lives, as a path droidtop resolved: only to hand to a provider plugin (a root helper
        // copying it somewhere), which runs with full access. The contained plugin itself can open no path.
        HostOp("data", "get_path", target = { it.optString("name") }) { env, record, args ->
            val file = storeOf(env, record).resolve(args.optString("name"))
            if (!file.isFile) throw BrokerException(PluginErrorCode.NOT_FOUND, "no data named ${args.optString("name")}")
            JSONObject().put("path", file.absolutePath)
        },
        HostOp("data", "get_usage") { env, record, _ ->
            val store = storeOf(env, record)
            JSONObject().put("bytes", store.usage()).put("limit", store.limitBytes)
        },
        // The file itself, for anything larger than a chunk: mode r (read), w (replace), a (append) or rw.
        HostOp(
            "data", "open", target = { it.optString("name") },
            open = { env, record, args ->
                val store = storeOf(env, record)
                val file = store.resolve(args.optString("name"))
                val mode = args.optString("mode", "r")
                val flags = when (mode) {
                    "r" -> {
                        if (!file.isFile) throw BrokerException(PluginErrorCode.NOT_FOUND, "no data named ${args.optString("name")}")
                        android.os.ParcelFileDescriptor.MODE_READ_ONLY
                    }
                    "w" -> android.os.ParcelFileDescriptor.MODE_WRITE_ONLY or android.os.ParcelFileDescriptor.MODE_CREATE or android.os.ParcelFileDescriptor.MODE_TRUNCATE
                    "a" -> android.os.ParcelFileDescriptor.MODE_WRITE_ONLY or android.os.ParcelFileDescriptor.MODE_CREATE or android.os.ParcelFileDescriptor.MODE_APPEND
                    "rw" -> android.os.ParcelFileDescriptor.MODE_READ_WRITE or android.os.ParcelFileDescriptor.MODE_CREATE
                    else -> invalid("mode is r, w, a or rw")
                }
                // A file opened for writing grows outside the broker's sight; the limit is checked when it is opened.
                if (mode != "r") store.requireRoom(0L)
                file.parentFile?.mkdirs()
                android.os.ParcelFileDescriptor.open(file, flags)
            },
        ),
    )
}
