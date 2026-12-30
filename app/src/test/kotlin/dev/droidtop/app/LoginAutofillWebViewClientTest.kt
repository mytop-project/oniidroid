package dev.droidtop.app

import android.app.Application
import android.net.Uri
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import java.io.ByteArrayInputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Real Android WebView callback entry, synthetic URLs only. No provider connection or password is needed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LoginAutofillWebViewClientTest {
    private val origin = "https://login.example.invalid/start"
    private val login = "https://login.example.invalid/form"
    private val callback = "https://login.example.invalid/return"
    private lateinit var view: WebView
    private var active = true

    @Before fun setup() {
        view = WebView(RuntimeEnvironment.getApplication()).apply {
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            webViewClient = LoginAutofillWebViewClient(origin, { active }, { it != callback })
        }
    }

    @After fun tearDown() { view.destroy() }

    private fun start(url: String) {
        view.loadUrl(url)
        view.webViewClient.onPageStarted(view, url, null)
    }

    private fun commit(url: String) { view.webViewClient.onPageCommitVisible(view, url) }
    private fun denied() = assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, view.importantForAutofill)
    private fun allowed() = assertEquals(View.IMPORTANT_FOR_AUTOFILL_YES, view.importantForAutofill)

    @Test fun visibleLoginEnablesWithoutWaitingForFinalResource() {
        start(login)
        denied()
        commit(login)
        allowed()
        // Finished is not an admission callback; a later resource does not change eligibility.
        view.webViewClient.onPageFinished(view, login)
        allowed()
    }

    @Test fun navigationAndReturnCannotExposeAnotherOriginOrTokenPage() {
        start(login)
        commit(login)
        allowed()
        view.webViewClient.shouldOverrideUrlLoading(view, Request(callback, true))
        denied()
        start(callback)
        commit(callback)
        denied()
        val other = "https://other.example.invalid/form"
        start(other)
        commit(other)
        denied()
        commit(login) // late completion of the previous document
        denied()
    }

    @Test fun mainFrameFailureRemainsDeniedButSubresourceAndNewLoginDoNotBlockForm() {
        start(login)
        val error = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(byteArrayOf()))
        view.webViewClient.onReceivedHttpError(view, Request("https://login.example.invalid/image", false), error)
        commit(login)
        allowed()
        view.webViewClient.onReceivedHttpError(view, Request(login, true), error)
        denied()
        commit(login)
        view.webViewClient.onPageFinished(view, login)
        denied()
        start(login)
        commit(login)
        allowed()
    }

    @Test fun retiredAttemptCannotReopenAutofillAndHistoryReturnDisables() {
        start(login)
        commit(login)
        allowed()
        view.webViewClient.doUpdateVisitedHistory(view, callback, false)
        denied()
        active = false
        commit(login)
        denied()
    }

    private data class Request(val address: String, val mainFrame: Boolean) : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse(address)
        override fun isForMainFrame(): Boolean = mainFrame
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = true
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
    }
}
