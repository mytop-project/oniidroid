package dev.droidtop.pluginhost

import android.content.Context
import android.os.Binder
import android.os.IBinder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*

/** API 26+ body capability for a browser-owned Activity, independent of embedded SurfacePackage interfaces. */
internal object BodyDownloadRelay {
    internal const val CAPABILITY = "web.download.body.v1"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connections = ConcurrentHashMap<String, Connection>()
    private val rpc = ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(64), { task -> Thread(task, "browser-download-relay").apply { isDaemon = true } }, ThreadPoolExecutor.AbortPolicy())

    fun prepare(context: Context, record: PluginRecord, token: String, ready: () -> Unit, unavailable: () -> Unit) {
        val app = context.applicationContext
        scope.launch {
            var lease: AppInterfaceConnections.Lease? = null
            val release = { lease?.close(); Unit }
            val prepared = try {
                withTimeout(10_000) {
                    check(allowed(app, record))
                    val held = AppInterfaceConnections.acquireLease(app, record) ?: error("The browser could not be reached")
                    lease = held
                    val runtime = held.runtime
                    if (!WebViewProviders.keepBodyProvider(token, release)) {
                        release()
                        return@withTimeout false
                    }
                    val connection = synchronized(connections) {
                        connections[record.manifest.id]?.takeIf { it.runtime === runtime.asBinder() && it.record.archiveDigest == record.archiveDigest }
                            ?: Connection(app, record, runtime).also { fresh ->
                                connections[record.manifest.id] = fresh
                                scope.launch { fresh.connect() }
                            }
                    }
                    val transport = connection.ready.await() ?: error("The browser needs its response capability update")
                    if (!transport.binder.isBinderAlive || !transport.runtime.isBinderAlive) {
                        connections.remove(record.manifest.id, connection)
                        error("The browser disconnected while preparing the download")
                    }
                    check(allowed(app, record))
                    WebViewProviders.bodyReady(token, transport).also { accepted ->
                        if (!accepted) release()
                    }
                }
            } catch (error: Exception) {
                release()
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                withContext(Dispatchers.Main) { unavailable() }
                false
            }
            if (prepared) withContext(Dispatchers.Main) { ready() }
        }
    }

    private fun allowed(app: Context, record: PluginRecord): Boolean {
        val current = PluginBundleInstaller.readRecord(PluginStore.root(app), record.manifest.id) ?: return false
        if (!current.runnable() || current.archiveDigest != record.archiveDigest || current.approvedKeySha256 != record.approvedKeySha256) return false
        return PluginGrants.pointRefusal(current, PluginGrants.forContext(app).read(current.manifest.id), WebViewProviders.POINT) == null && AppInterfaces.verifyRecord(app, current) == null
    }

    private class Connection(val app: Context, val record: PluginRecord, private val plugin: IPluginRuntime) {
        val runtime: IBinder = plugin.asBinder()
        val ready = CompletableDeferred<BrowserBodyTransport?>()
        private val uid = app.packageManager.getApplicationInfo(record.manifest.app!!.packageName, 0).uid
        @Volatile private var transport: BrowserBodyTransport? = null

        suspend fun connect() {
            try {
                call {
                    val manifest = java.io.File(PluginStore.payloadDirFor(app, record), "manifest.json").readText()
                    check(plugin.loadContained(record.manifest.id, manifest, emptyArray(), emptyArray(), PluginBrokers.binderFor(app, record.manifest.id)))
                    // Loading can finish after the caller times out and a new connection starts.
                    if (connections[record.manifest.id] !== this) return@call
                    plugin.attachRelay(record.manifest.id, CAPABILITY, host.asBinder())
                }
                withTimeout(5_000) { ready.await() }
            } catch (error: Exception) {
                synchronized(this) { failConnection() }
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
            }
        }

        private fun failConnection() {
            connections.remove(record.manifest.id, this)
            ready.complete(null)
        }

        private val host = object : IWebDownloadHost.Stub() {
            override fun connected(provider: IWebDownloadProvider?, capabilities: Array<out String>?) {
                if (Binder.getCallingUid() != uid || provider == null || capabilities == null || capabilities.size > 16 || capabilities.any { it.length > 128 }) return
                synchronized(this@Connection) {
                    if (ready.isCompleted) return
                    if (CAPABILITY !in capabilities) {
                        failConnection()
                        return
                    }
                    val endpoint = DownloadBodyTransport(provider, runtime, BODY_RESERVATION_CAPABILITY in capabilities)
                    try {
                        endpoint.binder.linkToDeath({ connections.remove(record.manifest.id, this@Connection) }, 0)
                        transport = endpoint
                        ready.complete(endpoint)
                    } catch (_: Exception) {
                        failConnection()
                    }
                }
            }
            override fun download(token: String?, offerId: String?, metadataJson: String?) {
                if (Binder.getCallingUid() != uid || token == null || offerId == null || offerId.length !in 1..128 || metadataJson == null) return
                val metadata = BrowserBodyMetadata.parse(metadataJson)
                val endpoint = transport ?: return
                scope.launch {
                    val accepted = try {
                        metadata != null && allowed(app, record) &&
                            WebViewProviders.bodyOffer(app, token, offerId, endpoint, metadata)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Keep the browser-owned window's offer protocol consistent with the embedded surface.
                        false
                    }
                    try {
                        call { endpoint.acknowledge(token, offerId, accepted) }
                    } catch (error: Exception) {
                        if (error is CancellationException && error !is TimeoutCancellationException) throw error
                    }
                }
            }
        }
    }

    private suspend fun call(block: () -> Unit) {
        val result = CompletableDeferred<Unit>()
        val request = Runnable {
            if (!result.isActive) return@Runnable
            try {
                block()
                result.complete(Unit)
            } catch (error: Exception) { result.completeExceptionally(error) }
        }
        rpc.execute(request)
        try { withTimeout(5_000) { result.await() } }
        finally {
            result.cancel()
            rpc.remove(request)
        }
    }
}
