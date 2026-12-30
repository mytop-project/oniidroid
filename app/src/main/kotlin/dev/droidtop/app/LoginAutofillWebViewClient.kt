package dev.droidtop.app

import android.graphics.Bitmap
import android.net.http.SslError
import android.view.View
import android.view.autofill.AutofillManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.droidtop.pluginhost.SignInCredentialOrigin

/** Native Autofill follows the visible login document, not the last resource of the page.
 * The caller still owns its exact vendor return/capture contract and the current login attempt. */
internal open class LoginAutofillWebViewClient(
    private val origin: String,
    private val current: () -> Boolean,
    private val eligible: (String) -> Boolean,
) : WebViewClient() {
    private var failed = false

    /** Retiring an old view must never cancel a newer view's Android Autofill session. */
    fun disable(view: WebView?) {
        if (view == null) return
        val wasEnabled = view.importantForAutofill == View.IMPORTANT_FOR_AUTOFILL_YES
        view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (wasEnabled && current()) view.context.getSystemService(AutofillManager::class.java)?.cancel()
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        failed = false
        disable(view)
        super.onPageStarted(view, url, favicon)
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        if (request?.isForMainFrame == true) disable(view)
        return super.shouldOverrideUrlLoading(view, request)
    }

    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        if (!current() || url == null || !eligible(url) || !SignInCredentialOrigin.sameOrigin(origin, url)) disable(view)
        super.doUpdateVisitedHistory(view, url, isReload)
    }

    override fun onPageCommitVisible(view: WebView?, url: String?) {
        super.onPageCommitVisible(view, url)
        if (view != null && url != null && eligible(url) &&
            SignInCredentialOrigin.visibleLogin(current(), origin, url, view.url, failed)) {
            view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
        } else disable(view)
    }

    override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
        if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 0) >= 400) {
            failed = true
            disable(view)
        }
        super.onReceivedHttpError(view, request, errorResponse)
    }

    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
        if (request?.isForMainFrame == true) {
            failed = true
            disable(view)
        }
        super.onReceivedError(view, request, error)
    }

    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
        failed = true
        disable(view)
        // Keep WebView's normal TLS refusal; no override to proceed.
        handler?.cancel()
    }
}
