package dev.droidtop.stores.ea

// Adapted from DroidDeck stores/ea/EaInstaller.kt at cc63b403872b (GPL-3.0; NOTICE.md).
import android.content.Context
import com.droiddeck.launcher.stores.ea.EaNative
import dev.droidtop.library.stores.StoreInstallJob
import dev.droidtop.library.stores.StoreProgress
import dev.droidtop.stores.util.StoreDiskSpace
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import org.json.JSONObject

/** Runs on the store's IO dispatcher. Cancellation asks Rust to stop, then keeps the handle alive until it answers. */
internal object EaInstaller {
    private val downloadAddress = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    fun request(url: String, folder: File): JSONObject = JSONObject()
        .put("url", url).put("gameDir", folder.absolutePath).put("maxWorkers", 8).put("processWorkers", 2).put("caBundle", "")

    suspend fun download(context: Context, row: EaInstall, url: String, progress: StoreProgress): Long {
        val folder = EaInstalls.ownedFolder(row)
        val done = CountDownLatch(1)
        data class Outcome(val success: Boolean, val cancelled: Boolean, val error: String, val result: String)
        val outcome = AtomicReference<Outcome?>()
        val failure = AtomicReference<String?>()
        val measuredSize = AtomicLong()
        val coroutine = currentCoroutineContext()
        val listener = object : EaNative.InstallListener {
            override fun onStatus(text: String) { progress.report(-1f, downloadAddress.replace(text, "[download link]")) }
            override fun onCheck(doneBytes: Long, totalBytes: Long, files: Int, filesTotal: Int) {
                val status = if (filesTotal > 0 && files >= 0) {
                    "Checking files (${files.coerceAtMost(filesTotal)}/$filesTotal)"
                } else {
                    "Checking files…"
                }
                progress.report(-1f, status)
            }
            override fun onSizes(pendingBytes: Long, totalBytes: Long) {
                if (totalBytes > 0) measuredSize.set(totalBytes)
                if (pendingBytes > 0) {
                    val available = folder.usableSpace
                    if (available < pendingBytes) {
                        failure.compareAndSet(null, StoreDiskSpace.installShortfall(pendingBytes, available))
                    }
                }
            }
            override fun onProgress(done: Long, total: Long, files: Int, filesTotal: Int) {
                val fraction = if (total > 0 && done >= 0) (done.coerceAtMost(total).toDouble() / total).toFloat() else -1f
                val status = if (filesTotal > 0 && files >= 0) {
                    "Downloading (${files.coerceAtMost(filesTotal)}/$filesTotal files)"
                } else {
                    "Downloading…"
                }
                progress.report(fraction, status)
            }
            override fun onLog(line: String) = Unit // the engine's signed download URLs never enter the UI log
            override fun beforeReplace(): Boolean {
                if (!coroutine.isActive || failure.get() != null) return false
                return try {
                    val marker = File(folder, StoreInstallJob.IN_PROGRESS_MARKER).toPath()
                    try {
                        Files.write(marker, row.id.toByteArray(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
                    } catch (_: FileAlreadyExistsException) {
                        if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) || marker.toFile().readText() != row.id) {
                            failure.compareAndSet(null, "Another operation owns the EA install progress marker.")
                            return false
                        }
                    }
                    EaInstalls.put(context, row.copy(complete = false))
                    true
                } catch (_: Exception) {
                    failure.compareAndSet(null, "Couldn’t prepare the install folder for ${row.title}. Check that the game folder is writable.")
                    false
                }
            }
            override fun onComplete(success: Boolean, cancelled: Boolean, error: String, result: String) {
                outcome.set(Outcome(success, cancelled, downloadAddress.replace(error, "[download link]"), result))
                done.countDown()
            }
        }
        coroutine.ensureActive()
        val handle = EaNative.nativeInstall(request(url, folder).toString(), listener)
        if (handle == 0L) {
            coroutine.ensureActive()
            val earlyResult = outcome.get()
            failure.get()?.let { error(it) }
            if (earlyResult?.cancelled == true) throw CancellationException("The EA install stopped")
            error(earlyResult?.error?.takeIf { it.isNotBlank() } ?: "The EA install could not start")
        }
        var stopped = false
        var forwarded = false
        try {
            while (true) {
                val finished = try { done.await(250, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { stopped = true; false }
                if (finished) break
                if (!forwarded && (!coroutine.isActive || stopped || failure.get() != null)) {
                    EaNative.nativeCancel(handle)
                    forwarded = true
                }
            }
        } finally {
            EaNative.nativeRelease(handle)
        }
        coroutine.ensureActive()
        failure.get()?.let { error(it) }
        val result = outcome.get() ?: error("The EA install ended without a result")
        if (stopped || result.cancelled) throw CancellationException("The EA install stopped")
        check(result.success) { result.error.ifBlank { "The EA install failed" } }
        val reportedSize = runCatching { JSONObject(result.result).optLong("totalBytes") }.getOrDefault(0L)
        return reportedSize.takeIf { it > 0 } ?: measuredSize.get()
    }
}
