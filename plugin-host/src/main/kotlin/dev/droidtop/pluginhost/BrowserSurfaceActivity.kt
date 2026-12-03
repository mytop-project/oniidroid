package dev.droidtop.pluginhost

import android.annotation.TargetApi
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*

/** Android transfers input, IME and accessibility with the remote view's SurfacePackage. */
@TargetApi(30)
class BrowserSurfaceActivity : Activity() {
    private val createdAt = SystemClock.elapsedRealtime()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: Session? = null
    private var provider: IWebViewSurfaceProvider? = null
    private var binding: AppInterfaceConnections.Lease? = null
    private var death: IBinder.DeathRecipient? = null
    private var opened = false
    private var bodyCapable = false
    private var receivedSurface = false
    private val surfaceAttached = CompletableDeferred<Unit>()
    private var receivingSurface = false
    private var pageLoading = false
    private var canGoBack = false
    private var backInFlight = false
    private var backNavigation: CompletableDeferred<Unit>? = null
    private data class SurfaceSize(val width: Int, val height: Int, val density: Int)
    private val sizes = kotlinx.coroutines.channels.Channel<SurfaceSize>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private val events = kotlinx.coroutines.channels.Channel<WebSurfaceEvents.Event>(32)
    private val eventOverflow = java.util.concurrent.atomic.AtomicBoolean()
    private lateinit var surfaceView: SurfaceView
    private lateinit var location: TextView
    private lateinit var downloadStatus: TextView
    private lateinit var pageError: TextView
    private var pageGeneration = 0L
    private var downloadOfferSequence = 0L
    private lateinit var loading: ProgressBar
    private lateinit var connecting: TextView
    private lateinit var back: Button
    /** SurfaceView owns this package; this reference only forwards API 33+ configuration. */
    private var embeddedSurface: android.view.SurfaceControlViewHost.SurfacePackage? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val token = intent.getStringExtra(WebViewProviders.EXTRA_TOKEN) ?: return finish()
        val asked = sessions[token]
        if (asked == null) {
            if (state != null) {
                dev.droidtop.library.settings.Notices.flash(getString(R.string.browser_surface_disconnected), tone = dev.droidtop.library.settings.NoticeTone.Caution, context = applicationContext)
            }
            return finish()
        }
        if (asked.activity != null) return finish()
        asked.activity = this
        session = asked
        location = TextView(this).apply {
            text = asked.label
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        loading = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        connecting = TextView(this).apply {
            setText(R.string.browser_surface_connecting)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        downloadStatus = TextView(this).apply {
            setPadding(dp(16), dp(12), dp(16), dp(12))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        surfaceView = SurfaceView(this).apply { setZOrderOnTop(true) }
        pageError = TextView(this).apply {
            maxLines = 4
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(16), dp(8), dp(16), dp(8))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        val close = Button(this).apply {
            minimumHeight = dp(48)
            setText(R.string.browser_surface_close)
            setOnClickListener { end() }
        }
        back = Button(this).apply {
            minimumHeight = dp(48)
            setText(R.string.browser_surface_back)
            isEnabled = false
            setOnClickListener { navigateBack() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(location)
            addView(loading, LinearLayout.LayoutParams(-1, -2))
            addView(connecting)
            addView(pageError)
            addView(downloadStatus)
            addView(surfaceView, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(LinearLayout(this@BrowserSurfaceActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(back, LinearLayout.LayoutParams(0, -2, 1f))
                addView(close, LinearLayout.LayoutParams(0, -2, 1f))
            })
        })
        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) { openSurface() }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                if (!opened) openSurface()
                else queueResize(width, height, resources.displayMetrics.densityDpi)
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
        })
        scope.launch {
            for (event in events) {
                when (event.kind) {
                    "navigation" -> {
                        backNavigation?.complete(Unit)
                        pageGeneration++
                        downloadStatus.visibility = View.GONE
                        pageError.visibility = View.GONE
                        val url = event.url?.takeIf { it.isNotBlank() }
                        location.text = url?.let {
                            if (asked.browse) it else displayOrigin(it)
                        } ?: asked.label
                        canGoBack = event.back
                        refreshBackButton()
                        url?.let { WebViewProviders.surfacePage(asked.token, it) }
                    }
                    "loading" -> {
                        pageLoading = event.loading
                        if (pageLoading) pageError.visibility = View.GONE
                        refreshLoadingIndicator()
                    }
                    "error" -> {
                        val downloadError = when (event.code) {
                            "download_not_replayable", "download_body_unavailable" -> R.string.browser_download_body_unavailable
                            "download_capability_required" -> R.string.browser_download_update_required
                            "download_refused" -> R.string.browser_download_offer_rejected
                            else -> null
                        }
                        if (downloadError != null) {
                            if (!asked.browse) {
                                downloadStatus.setText(downloadError)
                                downloadStatus.visibility = View.VISIBLE
                            }
                            continue
                        }

                        backNavigation?.complete(Unit)
                        pageLoading = false
                        refreshLoadingIndicator()
                        refreshBackButton()
                        // The provider's diagnostic can include the full private page URL.
                        val reason = event.message?.takeIf { asked.browse && it.isNotBlank() }
                        pageError.text = if (reason == null) {
                            getString(R.string.browser_page_load_failed)
                        } else {
                            getString(R.string.browser_surface_error_recovery, reason)
                        }
                        pageError.visibility = View.VISIBLE
                    }
                }
            }
        }
        scope.launch {
            try {
                val record = withContext(Dispatchers.IO) { WebViewProviders.provider(this@BrowserSurfaceActivity) }
                    ?.takeIf { it.manifest.id == asked.pluginId } ?: error("The browser permission changed")
                val pkg = record.manifest.app?.packageName ?: error("The browser is unavailable")
                asked.uid = withContext(Dispatchers.IO) { packageManager.getApplicationInfo(pkg, 0).uid }
                val lease = withTimeout(5_000) { AppInterfaceConnections.acquireLease(this@BrowserSurfaceActivity, record).also { binding = it } }
                    ?: error("The browser is unavailable")
                if (isFinishing || isDestroyed) return@launch
                traceStartup("provider bound")
                val runtime = lease.runtime
                remote {
                    val manifest = java.io.File(PluginStore.payloadDirFor(this@BrowserSurfaceActivity, record), "manifest.json").readText()
                    check(runtime.loadContained(asked.pluginId, manifest, emptyArray(), emptyArray(), PluginBrokers.binderFor(this@BrowserSurfaceActivity, asked.pluginId))) { "The browser could not start" }
                    runtime.attachRelay(asked.pluginId, RELAY, host.asBinder())
                }
                val acceptsLegacyRelay = !asked.browse && !WebViewProviders.bodyIsRequired(asked.token)
                if (acceptsLegacyRelay && withTimeoutOrNull(3_000) { surfaceAttached.await() } == null &&
                    !isFinishing && !isDestroyed && provider == null
                ) {
                    traceStartup("trying legacy relay")
                    remote { runtime.attachRelay(asked.pluginId, LEGACY_RELAY, host.asBinder()) }
                }
                val attachBudgetMs = if (acceptsLegacyRelay) 10_000L else 13_000L
                if (withTimeoutOrNull(attachBudgetMs) { surfaceAttached.await() } == null) {
                    failed()
                    return@launch
                }
                while (isActive && !isFinishing) {
                    val valid = withContext(Dispatchers.IO) { WebViewProviders.provider(this@BrowserSurfaceActivity)?.manifest?.id == asked.pluginId }
                    if (!valid) {
                        failed(R.string.browser_surface_access_changed)
                        break
                    }
                    delay(5_000)
                }
            } catch (_: TimeoutCancellationException) { failed() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed() }
        }
    }

    private fun traceStartup(stage: String) {
        val tag = "droidtop.browser.startup"
        if (Log.isLoggable(tag, Log.DEBUG)) {
            Log.d(tag, "$stage at ${SystemClock.elapsedRealtime() - createdAt} ms")
        }
    }

    /** Plugin flows can carry sign-in codes or download credentials in the address. */
    private fun displayOrigin(url: String): String? {
        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            return null
        }
        val scheme = uri.scheme ?: return null
        if (!scheme.equals("https", ignoreCase = true) && !scheme.equals("http", ignoreCase = true)) return null
        val host = uri.host ?: return null
        return if (uri.port == -1) "$scheme://$host" else "$scheme://$host:${uri.port}"
    }

    private fun caller(): Boolean = session?.uid?.let { it >= 0 && Binder.getCallingUid() == it } == true
    private var bodyReservationCapable = false
    private fun connect(
        remoteProvider: IWebViewSurfaceProvider,
        bodies: Boolean,
        isolatedBrowse: Boolean = false,
        reservations: Boolean = false,
    ) {
        scope.launch {
            if (provider != null || isFinishing) return@launch
            if (session?.browse == true && !isolatedBrowse) { failed(); return@launch }
            if (session?.token?.let(WebViewProviders::bodyIsRequired) == true && !bodies) { failed(); return@launch }
            bodyCapable = bodies
            bodyReservationCapable = bodies && reservations
            provider = remoteProvider
            traceStartup("relay connected")
            val runtime = binding?.runtime?.asBinder() ?: run { failed(); return@launch }
            val asked = session ?: run { failed(); return@launch }
            val recipient = IBinder.DeathRecipient { scope.launch { failed() } }.also { death = it }
            try {
                remoteProvider.asBinder().linkToDeath(recipient, 0)
                if (bodies && !WebViewProviders.bodyReady(asked.token, SurfaceBodyTransport(remoteProvider, runtime, bodyReservationCapable))) {
                    failed()
                    return@launch
                }
                openSurface()
            }
            catch (_: Exception) { failed() }
        }
    }
    private val host = object : IWebViewSurfaceHost.Stub() {
        override fun connected(remoteProvider: IWebViewSurfaceProvider?) {
            if (!caller() || remoteProvider == null) return
            connect(remoteProvider, false)
        }
        override fun connectedCapabilities(remoteProvider: IWebViewSurfaceProvider?, capabilities: Array<out String>?) {
            if (!caller() || remoteProvider == null || capabilities == null || capabilities.size > 16 || capabilities.any { it.length > 128 }) return
            connect(
                remoteProvider,
                "web.download.body.v1" in capabilities,
                "web.browse.isolated.v1" in capabilities,
                BODY_RESERVATION_CAPABILITY in capabilities,
            )
        }
        override fun surfaceReady(token: String?) {
            if (!caller() || token != session?.token) return
            scope.launch {
                if (receivedSurface || receivingSurface || isFinishing || isDestroyed) return@launch
                receivingSurface = true
                try {
                    val p = provider ?: error("The browser disconnected")
                    val surface = remote { p.surface(token) } ?: error("The browser returned no view")
                    // setChildSurfacePackage takes ownership (Android SurfaceView API contract).
                    if (isFinishing || isDestroyed) {
                        runCatching { surface.release() }
                    } else {
                        try {
                            surfaceView.setChildSurfacePackage(surface)
                        } catch (failure: Exception) {
                            runCatching { surface.release() }
                            throw failure
                        }
                        embeddedSurface = surface
                        receivedSurface = true
                        traceStartup("view attached")
                        surfaceAttached.complete(Unit)
                        refreshBackButton()
                        refreshLoadingIndicator()
                    }
                } catch (_: TimeoutCancellationException) { failed() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { failed() }
                finally { receivingSurface = false }
            }
        }
        override fun unavailable(token: String?, reason: String?) {
            if (caller() && token == session?.token) scope.launch { failed() }
        }
        override fun event(token: String?, eventJson: String?) {
            if (!caller() || token != session?.token || eventJson == null) return
            val event = WebSurfaceEvents.parse(eventJson) ?: return
            if (events.trySend(event).isFailure && eventOverflow.compareAndSet(false, true)) scope.launch { failed() }
        }
        override fun download(token: String?, offerId: String?, metadataJson: String?) {
            if (!caller() || token != session?.token || offerId == null || offerId.length !in 1..128) return
            val metadata = metadataJson?.let(BrowserBodyMetadata::parse)
            scope.launch {
                val p = provider ?: return@launch
                val runtime = binding?.runtime?.asBinder()
                val showDownloadStatus = session?.browse == false
                val offerPage = pageGeneration
                val offerSequence = ++downloadOfferSequence
                if (showDownloadStatus && !isFinishing && !isDestroyed && bodyCapable && metadata != null && runtime != null) {
                    downloadStatus.setText(R.string.browser_download_offer_pending)
                    downloadStatus.visibility = View.VISIBLE
                }
                val accepted = try {
                    showDownloadStatus && !isFinishing && !isDestroyed && bodyCapable && metadata != null && runtime != null &&
                        withContext(Dispatchers.IO) {
                            WebViewProviders.bodyOffer(this@BrowserSurfaceActivity, token!!, offerId, SurfaceBodyTransport(p, runtime, bodyReservationCapable), metadata)
                        }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The provider needs a rejection even when the local download broker fails.
                    false
                }
                try {
                    remote { p.offerResult(token, offerId, accepted) }
                    if (showDownloadStatus && offerPage == pageGeneration && offerSequence == downloadOfferSequence &&
                        !isFinishing && !isDestroyed
                    ) {
                        downloadStatus.setText(
                            if (accepted) R.string.browser_download_offer_accepted else R.string.browser_download_offer_rejected,
                        )
                        downloadStatus.visibility = View.VISIBLE
                    }
                }
                catch (_: TimeoutCancellationException) { failed() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { failed() }
            }
        }
    }

    private fun openSurface() {
        if (isFinishing || isDestroyed) return
        val asked = session ?: return
        val p = provider ?: return
        val hostToken = surfaceView.hostToken ?: return
        if (opened || !surfaceView.holder.surface.isValid || surfaceView.width <= 0 || surfaceView.height <= 0) return
        val initial = SurfaceSize(surfaceView.width, surfaceView.height, resources.displayMetrics.densityDpi)
        val displayId = display?.displayId ?: 0
        opened = true
        scope.launch {
            try {
                remote { p.open(asked.token, hostToken, displayId, initial.width, initial.height, initial.density) }
                var previous = initial
                for (size in sizes) {
                    if (size == previous) continue
                    remote { p.resize(asked.token, size.width, size.height, size.density) }
                    previous = size
                }
            } catch (_: TimeoutCancellationException) { failed() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed() }
        }
    }

    private fun queueResize(width: Int, height: Int, density: Int) {
        if (!opened || width <= 0 || height <= 0 || isFinishing || isDestroyed) return
        val effectiveDensity = density.takeIf { it > 0 } ?: resources.displayMetrics.densityDpi
        sizes.trySend(SurfaceSize(width, height, effectiveDensity))
    }

    override fun onBackPressed() {
        if (!navigateBack()) end()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BUTTON_B) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) onBackPressed()
        return true
    }

    private fun refreshLoadingIndicator() {
        connecting.visibility = if (receivedSurface) View.GONE else View.VISIBLE
        val loadingLabel = when {
            !receivedSurface -> null
            backInFlight -> getString(R.string.browser_surface_loading_previous)
            pageLoading -> getString(R.string.browser_surface_loading)
            else -> null
        }
        loading.importantForAccessibility = if (loadingLabel == null) {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        if (loading.contentDescription != loadingLabel) loading.contentDescription = loadingLabel
        loading.visibility = if (!receivedSurface || loadingLabel != null) View.VISIBLE else View.INVISIBLE
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun refreshBackButton() {
        back.isEnabled = receivedSurface && canGoBack && !backInFlight
    }

    private fun navigateBack(): Boolean {
        if (isFinishing || isDestroyed) return false
        if (backInFlight) return true
        if (!receivedSurface || !canGoBack) return false
        val p = provider ?: return false
        val asked = session ?: return false
        val navigation = CompletableDeferred<Unit>()
        backNavigation = navigation
        backInFlight = true
        pageError.visibility = View.GONE
        refreshBackButton()
        refreshLoadingIndicator()
        scope.launch {
            try {
                remote { p.back(asked.token) }
                // The Binder reply can arrive before Gecko commits the history change.
                val navigated = withTimeoutOrNull(BACK_NAVIGATION_WAIT_MS) { navigation.await() }
                if (navigated == null && !isFinishing && !isDestroyed) {
                    pageError.setText(R.string.browser_surface_back_pending)
                    pageError.visibility = View.VISIBLE
                }
            }
            catch (_: TimeoutCancellationException) { failed() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed() }
            finally {
                backNavigation = null
                backInFlight = false
                if (!isFinishing && !isDestroyed) {
                    refreshBackButton()
                    refreshLoadingIndicator()
                }
            }
        }
        return true
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isFinishing || isDestroyed || !::surfaceView.isInitialized) return
        queueResize(surfaceView.width, surfaceView.height, newConfig.densityDpi)
        if (Build.VERSION.SDK_INT >= 33) embeddedSurface?.let { surface ->
            val config = Configuration(newConfig)
            scope.launch {
                if (isFinishing || isDestroyed || embeddedSurface !== surface) return@launch
                try { remote { surface.notifyConfigurationChanged(config) } }
                catch (_: TimeoutCancellationException) { failed() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { failed() }
            }
        }
    }

    private fun end() {
        if (isFinishing || isDestroyed) return
        session?.let { WebViewProviders.cancel(it.token) }
        finish()
    }
    private fun failed(messageOverride: Int? = null) {
        if (isFinishing || isDestroyed) return
        val asked = session ?: return finish()
        if (WebViewProviders.withdrawUntaken(asked.token)) {
            finish()
            asked.fallback()
            return
        } else if (WebViewProviders.cancel(asked.token)) {
            val message = messageOverride ?: if (receivedSurface) {
                R.string.browser_surface_disconnected
            } else {
                R.string.browser_surface_start_failed
            }
            dev.droidtop.library.settings.Notices.flash(getString(message), tone = dev.droidtop.library.settings.NoticeTone.Caution, context = applicationContext)
        }
        finish()
    }

    override fun onDestroy() {
        // Retire callback work before unbinding or closing its channels.
        scope.cancel()
        session?.let { asked ->
            if (asked.activity === this) {
                asked.activity = null
                sessions.remove(asked.token, asked)
                WebViewProviders.cancel(asked.token)
            }
            provider?.let { p ->
                death?.let { runCatching { p.asBinder().unlinkToDeath(it, 0) } }
                if (p.asBinder().isBinderAlive) {
                    runCatching { closeExecutor.execute { runCatching { p.close(asked.token) } } }
                }
            }
        }
        binding?.close()
        embeddedSurface = null
        events.close()
        sizes.close()
        super.onDestroy()
    }

    companion object {
        private const val BACK_NAVIGATION_WAIT_MS = 1_500L
        const val RELAY = "web.view.surface.v2"
        const val LEGACY_RELAY = "web.view.surface.v1"
        private class Session(val token: String, val pluginId: String, val label: String, val browse: Boolean, val fallback: () -> Unit) {
            var activity: BrowserSurfaceActivity? = null
            @Volatile var uid = -1
        }
        private val sessions = ConcurrentHashMap<String, Session>()
        private val executor = ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(64), { task -> Thread(task, "browser-surface").apply { isDaemon = true } }, ThreadPoolExecutor.AbortPolicy())
        // Keep cleanup separate from ordinary requests and let another
        // session close even if one provider stops responding to close.
        private val closeExecutor = ThreadPoolExecutor(
            2, 2, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(64),
            { task -> Thread(task, "browser-surface-close").apply { isDaemon = true } },
            ThreadPoolExecutor.AbortPolicy(),
        ).apply { allowCoreThreadTimeOut(true) }

        // A timed-out Binder call cannot stall main or hold a coroutine waiting indefinitely.
        private suspend fun <T> remote(block: () -> T): T {
            val result = CompletableDeferred<T>()
            val unclaimed = java.util.concurrent.atomic.AtomicReference<android.view.SurfaceControlViewHost.SurfacePackage?>()
            val request = Runnable {
                if (!result.isActive) return@Runnable
                try {
                    val value = block()
                    if (value is android.view.SurfaceControlViewHost.SurfacePackage) unclaimed.set(value)
                    if (!result.complete(value)) runCatching { unclaimed.getAndSet(null)?.release() }
                } catch (error: Exception) { result.completeExceptionally(error) }
            }
            executor.execute(request)
            return try {
                withTimeout(5_000) { result.await() }.also { unclaimed.set(null) }
            } finally {
                result.cancel()
                executor.remove(request)
                runCatching { unclaimed.getAndSet(null)?.release() }
            }
        }
        fun open(context: Context, record: PluginRecord, token: String, label: String, browse: Boolean, fallback: () -> Unit): Boolean {
            sessions[token] = Session(token, record.manifest.id, label, browse, fallback)
            return runCatching {
                context.startActivity(Intent(context, BrowserSurfaceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(WebViewProviders.EXTRA_TOKEN, token))
                true
            }.getOrElse { sessions.remove(token); false }
        }
        fun completed(token: String) { sessions.remove(token)?.activity?.finish() }
    }
}
