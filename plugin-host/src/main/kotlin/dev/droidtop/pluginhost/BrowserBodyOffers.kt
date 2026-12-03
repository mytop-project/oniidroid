package dev.droidtop.pluginhost

import android.content.Context
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** One-use bodies stay in memory; the persisted marker forbids ever refetching their provenance URL. */
internal object BrowserBodyOffers {
    const val TOKEN = "X-Droidtop-Browser-Body-Token"
    const val REQUIRED = "X-Droidtop-Browser-Body-Required"
    const val RESTART_REQUIRED = "This browser download stopped when Droidtop restarted. Open the page and start the download again."
    private const val OFFER_LIFETIME_MS = 60_000L
    private const val PROGRESS_INTERVAL_MS = 250L
    private const val CANCEL_LEASE_TIMEOUT_MS = 5_000L
    private const val RENEWAL_RETRY_MS = 30_000L
    private const val MIN_RENEWABLE_LEASE_MS = 60_000L
    private const val OFFER_EXPIRED = "This browser download expired. Open the page and start the download again."
    private class Offer(val context: Context, val record: PluginRecord, val token: String, val providerId: String, val provider: BrowserBodyTransport, val metadata: BrowserBodyMetadata, val lease: AppInterfaceConnections.Lease) {
        val pluginId: String get() = record.manifest.id
        val claimed = AtomicBoolean()
        @Volatile var expiresAt = SystemClock.elapsedRealtime() + OFFER_LIFETIME_MS
        var hasConfirmedLease = false
        val descriptor = AtomicReference<ParcelFileDescriptor?>()
        lateinit var death: IBinder.DeathRecipient
        lateinit var expiry: Runnable
        lateinit var renewal: Runnable
    }
    private val offers = ConcurrentHashMap<String, Offer>()
    private val transferSlots = Semaphore(4)
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val renewalScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rpc = ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(64), { task -> Thread(task, "browser-body").apply { isDaemon = true } }, ThreadPoolExecutor.AbortPolicy())
    // Cleanup must still run if both descriptor workers are waiting on the browser.
    private val cancelRpc = ThreadPoolExecutor(
        1, 1, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(64),
        { task -> Thread(task, "browser-body-cancel").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    @Synchronized
    fun offer(context: Context, pluginId: String, token: String, providerId: String, provider: BrowserBodyTransport, metadata: BrowserBodyMetadata): WebSessionDownload? {
        if (providerId.length !in 1..128 || providerId.any { !it.isLetterOrDigit() && it !in "-_." }) return null
        if (offers.size >= 32 || offers.values.count { it.token == token } >= DownloadJobs.MAX_FILES) return null
        if (offers.values.any { it.token == token && it.providerId == providerId }) return null
        val record = PluginBundleInstaller.readRecord(PluginStore.root(context), pluginId) ?: return null
        if (!permitted(context, record)) return null
        val lease = AppInterfaceConnections.retainLease(context, pluginId, provider.runtime) ?: return null
        val id = UUID.randomUUID().toString()
        val entry = Offer(context.applicationContext, record, token, providerId, provider, metadata, lease)
        entry.death = IBinder.DeathRecipient { revoke(id) }
        entry.expiry = Runnable { expireIfDue(id, entry) }
        entry.renewal = Runnable {
            renewalScope.launch {
                if (offers[id] === entry && !entry.claimed.get()) renewLease(id, entry, retryOnTransportFailure = true)
            }
        }
        offers[id] = entry
        try { provider.binder.linkToDeath(entry.death, 0) }
        catch (_: Exception) { revoke(id); return null }
        // Claim and expiry compete for the same bit. A timer that loses cannot
        // revoke a transfer that just claimed the offer.
        main.postDelayed(entry.expiry, OFFER_LIFETIME_MS)
        if (offers[id] !== entry) {
            main.removeCallbacks(entry.expiry)
            return null
        }
        return WebSessionDownload.direct(metadata.sourceUrl, metadata.fileName, metadata.size.takeIf { it >= 0 }, mapOf(TOKEN to id, REQUIRED to "1")).copy(mimeType = metadata.mimeType)
    }

    private fun expireIfDue(id: String, entry: Offer) {
        synchronized(entry) {
            if (offers[id] !== entry || entry.claimed.get()) return
            val remaining = entry.expiresAt - SystemClock.elapsedRealtime()
            if (remaining > 0) {
                main.removeCallbacks(entry.expiry)
                main.postDelayed(entry.expiry, remaining)
                if (offers[id] !== entry || entry.claimed.get()) main.removeCallbacks(entry.expiry)
                return
            }
            if (!entry.claimed.compareAndSet(false, true)) return
        }
        revoke(id)
    }

    suspend fun reserveForQueue(headers: Map<String, String>): Boolean {
        val id = headers[TOKEN] ?: return REQUIRED !in headers
        val entry = offers[id] ?: return false
        if (!canQueue(headers)) return false
        return !entry.provider.supportsReservation || renewLease(id, entry)
    }

    private suspend fun renewLease(id: String, entry: Offer, retryOnTransportFailure: Boolean = false): Boolean {
        val previousDeadline = entry.expiresAt
        val answer = CompletableDeferred<Long?>()
        val requestedAt = SystemClock.elapsedRealtime()
        val request = Runnable {
            if (!answer.isActive || offers[id] !== entry || entry.claimed.get()) return@Runnable
            val allowed = runCatching { permitted(entry.context, entry.record) }.getOrDefault(false)
            if (!allowed) {
                if (entry.claimed.compareAndSet(false, true)) revoke(id)
                answer.complete(0L)
                return@Runnable
            }
            val leaseMs = try {
                entry.provider.reserve(entry.token, entry.providerId)
            } catch (_: RemoteException) {
                null
            } catch (_: Exception) {
                -1L
            }
            answer.complete(leaseMs)
        }
        val leaseMs = try {
            rpc.execute(request)
            withTimeoutOrNull(5_000) { answer.await() }
        } catch (_: RejectedExecutionException) {
            null
        } finally {
            answer.cancel()
            rpc.remove(request)
        }
        if (leaseMs == null) {
            if (retryOnTransportFailure) synchronized(entry) {
                val remaining = entry.expiresAt - SystemClock.elapsedRealtime()
                if (offers[id] === entry && !entry.claimed.get() && entry.expiresAt == previousDeadline &&
                    remaining > RENEWAL_RETRY_MS
                ) {
                    main.removeCallbacks(entry.renewal)
                    main.postDelayed(entry.renewal, RENEWAL_RETRY_MS)
                    if (offers[id] !== entry || entry.claimed.get()) main.removeCallbacks(entry.renewal)
                }
            }
            return false
        }
        if (leaseMs == 0L && retryOnTransportFailure) {
            // An accepted reservation was withdrawn. Do not revoke a transfer
            // that has already claimed the body while the renewal was in flight.
            if (entry.claimed.compareAndSet(false, true)) revoke(id)
            return false
        }
        if (leaseMs !in 1..600_000L) return false
        synchronized(entry) {
            val deadline = requestedAt + leaseMs
            if (offers[id] !== entry || entry.claimed.get() || deadline <= SystemClock.elapsedRealtime()) return false
            entry.expiresAt = if (entry.hasConfirmedLease) maxOf(entry.expiresAt, deadline) else deadline
            entry.hasConfirmedLease = true
            main.removeCallbacks(entry.renewal)
            val remaining = entry.expiresAt - SystemClock.elapsedRealtime()
            main.removeCallbacks(entry.expiry)
            main.postDelayed(entry.expiry, remaining)
            if (remaining >= MIN_RENEWABLE_LEASE_MS) main.postDelayed(entry.renewal, remaining / 2)
        }
        if (offers[id] !== entry || entry.claimed.get()) {
            main.removeCallbacks(entry.expiry)
            main.removeCallbacks(entry.renewal)
        }
        return true
    }

    fun revoke(headers: Map<String, String>) { headers[TOKEN]?.let(::revoke) }

    fun canQueue(headers: Map<String, String>): Boolean {
        val id = headers[TOKEN] ?: return REQUIRED !in headers
        val entry = offers[id] ?: return false
        return !entry.claimed.get() && SystemClock.elapsedRealtime() < entry.expiresAt
    }

    fun discardUnused(headers: Map<String, String>) {
        val id = headers[TOKEN] ?: return
        val entry = offers[id] ?: return
        if (entry.claimed.compareAndSet(false, true)) revoke(id)
    }

    private fun revoke(id: String) {
        val entry = offers.remove(id) ?: return
        main.removeCallbacks(entry.expiry)
        main.removeCallbacks(entry.renewal)
        runCatching { entry.descriptor.getAndSet(null)?.close() }
        runCatching { entry.provider.binder.unlinkToDeath(entry.death, 0) }
        if (entry.provider.binder.isBinderAlive) {
            // Keep the owning browser bound while cancellation is queued, with a
            // deadline so an unresponsive provider cannot keep the lease alive.
            val release = Runnable { entry.lease.close() }
            main.postDelayed(release, CANCEL_LEASE_TIMEOUT_MS)
            try {
                cancelRpc.execute {
                    try {
                        runCatching { entry.provider.cancel(entry.token, entry.providerId) }
                    } finally {
                        main.removeCallbacks(release)
                        release.run()
                    }
                }
                return
            } catch (_: RejectedExecutionException) {
                main.removeCallbacks(release)
            }
        }
        entry.lease.close()
    }

    private const val BODY_REVOKED = "The browser no longer has this download. Open the page and start it again."
    private const val BROWSER_DISCONNECTED = "The browser disconnected. Reopen the page and start the download again."

    private suspend fun descriptor(id: String, entry: Offer): ParcelFileDescriptor {
        val answer = CompletableDeferred<ParcelFileDescriptor?>()
        val unclaimed = AtomicReference<ParcelFileDescriptor?>()
        val request = Runnable {
            if (!answer.isActive) return@Runnable
            if (offers[id] !== entry) {
                answer.completeExceptionally(IOException(BODY_REVOKED))
                return@Runnable
            }
            try {
                val fd = entry.provider.download(entry.token, entry.providerId)
                unclaimed.set(fd)
                if (!answer.complete(fd)) unclaimed.getAndSet(null)?.close()
            } catch (error: RemoteException) {
                answer.completeExceptionally(IOException(BROWSER_DISCONNECTED, error))
            } catch (error: Exception) {
                answer.completeExceptionally(error)
            }
        }
        try {
            rpc.execute(request)
        } catch (failure: RejectedExecutionException) {
            throw IOException("The browser is busy. Reopen the page and start the download again.", failure)
        }
        return try {
            val fd = withTimeoutOrNull(5_000) {
                answer.await() ?: error(BODY_REVOKED)
            } ?: error("The browser did not respond. Open the page and start the download again.")
            unclaimed.set(null)
            fd
        } finally {
            answer.cancel()
            rpc.remove(request)
            unclaimed.getAndSet(null)?.close()
        }
    }

    suspend fun transfer(headers: Map<String, String>, destination: File, maxBytes: Long, numbers: DownloadJobs.TransferNumbers, report: (Int, String, String?) -> Unit): Unit = transferSlots.withPermit {
        val permissionChanged = "Droidtop no longer has permission to receive this download. Check the browser permissions, then reopen the page and start it again."
        val id = headers[TOKEN] ?: error(RESTART_REQUIRED)
        val entry = offers[id] ?: error(OFFER_EXPIRED)
        check(entry.claimed.compareAndSet(false, true)) { "This browser download was already used. Open the page and start it again." }
        if (SystemClock.elapsedRealtime() >= entry.expiresAt) {
            revoke(id)
            error(OFFER_EXPIRED)
        }
        main.removeCallbacks(entry.expiry)
        main.removeCallbacks(entry.renewal)
        try {
            check(permitted(entry.context, entry.record)) { permissionChanged }
            withContext(Dispatchers.IO) {
                val cap = minOf(BrowserBodyMetadata.MAX_BYTES, maxBytes.takeIf { it > 0 } ?: BrowserBodyMetadata.MAX_BYTES)
                check(entry.metadata.size <= cap) { "The browser download exceeds this job's size limit" }
                val directory = requireNotNull(destination.absoluteFile.parentFile)
                if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
                    throw BrowserDownloadDestinationFailure("The download folder is unavailable. Check the folder and start the download again.")
                }
                fun requireSpace(bytes: Long) {
                    if (bytes > directory.usableSpace) {
                        throw BrowserDownloadDestinationFailure("There is not enough space for this download. Free up space and start it again.")
                    }
                }
                requireSpace(entry.metadata.size)
                val staged = try {
                    Files.createTempFile(directory.toPath(), ".browser-download-", ".part")
                } catch (failure: IOException) {
                    throw BrowserDownloadDestinationFailure("Droidtop could not write to the download folder. Check the folder and start the download again.", failure)
                }
                val coroutine = currentCoroutineContext()
                try {
                    check(offers[id] === entry) { BROWSER_DISCONNECTED }
                    val fd = descriptor(id, entry)
                    entry.descriptor.set(fd)
                    check(offers[id] === entry) { BROWSER_DISCONNECTED }
                    val started = SystemClock.elapsedRealtime()
                    var lastRead = started
                    var lastProgress = started - PROGRESS_INTERVAL_MS
                    var lastPolicy = 0L
                    val receivedBytes = ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
                        val destinationStream = try {
                            staged.toFile().outputStream()
                        } catch (failure: IOException) {
                            throw BrowserDownloadDestinationFailure(
                                "Droidtop could not write to the download folder. Check the folder and start the download again.",
                                failure,
                            )
                        }
                        destinationStream.use { output ->
                            val poll = StructPollfd().apply { this.fd = fd.fileDescriptor; events = (OsConstants.POLLIN or OsConstants.POLLHUP or OsConstants.POLLERR).toShort() }
                            val copied = BrowserBodyCopy.receive(input, output, entry.metadata.size, cap,
                                beforeRead = {
                                    do {
                                        coroutine.ensureActive()
                                        check(offers[id] === entry) { BROWSER_DISCONNECTED }
                                        val now = SystemClock.elapsedRealtime()
                                        check(now - lastRead < 60_000) {
                                            "The browser stopped sending data. Reopen the page and start the download again."
                                        }
                                        check(now - started < 3_600_000) {
                                            "The browser download reached its one-hour time limit. Reopen the page and start the download again."
                                        }
                                        if (now - lastPolicy >= 1_000) {
                                            check(permitted(entry.context, entry.record)) { permissionChanged }
                                            lastPolicy = now
                                        }
                                    } while (Os.poll(arrayOf(poll), 250) == 0)
                                },
                                beforeWrite = { count -> requireSpace(count.toLong()) },
                                progress = { done ->
                                    lastRead = SystemClock.elapsedRealtime()
                                    if (lastRead - lastProgress >= PROGRESS_INTERVAL_MS) {
                                        lastProgress = lastRead
                                        val elapsed = lastRead - started
                                        numbers.bytes(done, entry.metadata.size, if (elapsed > 0) done * 1000 / elapsed else 0)
                                        val percent = DownloadJobs.percentOf(-1, done, entry.metadata.size)
                                        report(percent, "Receiving from the browser…", null)
                                    }
                                },
                            )
                            try {
                                fd.checkError()
                            } catch (failure: IOException) {
                                throw IOException("The browser could not finish sending this download. Open the page and start it again.", failure)
                            }
                            try {
                                output.fd.sync()
                            } catch (failure: IOException) {
                                throw BrowserDownloadDestinationFailure(
                                    "Droidtop could not save the finished download. Check the destination and start the download again.", failure,
                                )
                            }
                            copied
                        }
                    }
                    coroutine.ensureActive()
                    check(offers[id] === entry) { BROWSER_DISCONNECTED }
                    check(permitted(entry.context, entry.record)) { permissionChanged }
                    try {
                        Files.move(staged, destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } catch (failure: IOException) {
                        throw BrowserDownloadDestinationFailure("Droidtop could not save the finished download. Check the destination and start the download again.", failure)
                    }
                    numbers.bytes(receivedBytes, receivedBytes, 0)
                } finally {
                    runCatching { Files.deleteIfExists(staged) }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: BrowserDownloadDestinationFailure) {
            throw failure
        } catch (failure: Exception) {
            // Closing the pipe on binder death can surface an I/O error before the next offer check.
            if (!entry.provider.binder.isBinderAlive) throw IOException(BROWSER_DISCONNECTED, failure)
            if (offers[id] !== entry) throw IOException(BODY_REVOKED, failure)
            throw failure
        } finally {
            runCatching { entry.descriptor.getAndSet(null)?.close() }
            revoke(id)
        }
    }

    private fun permitted(context: Context, record: PluginRecord): Boolean {
        val current = PluginBundleInstaller.readRecord(PluginStore.root(context), record.manifest.id) ?: return false
        return current.runnable() && current.archiveDigest == record.archiveDigest && current.approvedKeySha256 == record.approvedKeySha256 &&
            PluginGrants.pointRefusal(current, PluginGrants.forContext(context).read(current.manifest.id), WebViewProviders.POINT) == null &&
            AppInterfaces.verifyRecord(context, current) == null
    }
}
