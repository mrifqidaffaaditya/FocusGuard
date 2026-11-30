package com.focusguard.browser.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.focusguard.browser.spoof.InjectedScripts
import com.focusguard.browser.spoof.SpoofConfig
import com.focusguard.browser.spoof.SpoofStatus
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

/**
 * Owns one tab: its WebView, security settings and spoofing injection lifecycle.
 * All public methods must be called on the main thread.
 */
@SuppressLint("SetJavaScriptEnabled")
class WebViewWrapper(
    context: Context,
    val tabId: String,
    initialConfig: SpoofConfig,
    initialHttpsOnly: Boolean,
    initialUaSpoof: Boolean,
    initialThirdPartyCookies: Boolean,
    private val onEvent: (BrowserEvent) -> Unit,
    private val onNewTabRequested: (String) -> Unit,
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val supportsDocumentStart =
        WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    private val defaultUserAgent = WebSettings.getDefaultUserAgent(context)

    private var config: SpoofConfig = initialConfig
    private var httpsOnly: Boolean = initialHttpsOnly
    private var uaSpoof: Boolean = initialUaSpoof
    private var thirdPartyCookies: Boolean = initialThirdPartyCookies
    private var scriptHandler: ScriptHandler? = null
    private var fallbackInjected = false
    private var destroyed = false

    val webView: WebView = WebView(context)

    init {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = defaultUserAgent
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, thirdPartyCookies)
        }

        webView.addJavascriptInterface(Bridge(), BRIDGE_NAME)
        webView.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) {
                super.onReceivedTitle(view, title)
                if (!title.isNullOrBlank()) {
                    onEvent(BrowserEvent.TitleChanged(tabId, title))
                }
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                fallbackInjected = false
                onEvent(BrowserEvent.Loading(tabId, true))
                url?.let { onEvent(BrowserEvent.UrlChanged(tabId, it)) }
                if (!supportsDocumentStart && url != null) {
                    injectFallback()
                }
                notifyStatus(url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                onEvent(BrowserEvent.Loading(tabId, false))
                emitNavigationState(view)
                if (url != null) {
                    onEvent(BrowserEvent.PageFinished(tabId, url, view?.title.orEmpty()))
                }
                if (!supportsDocumentStart && !fallbackInjected) {
                    injectFallback()
                }
                mainHandler.postDelayed({ probeStatus() }, PROBE_DELAY_MS)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                emitNavigationState(view)
                url?.let { onEvent(BrowserEvent.UrlChanged(tabId, it)) }
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
                if (request.isForMainFrame) {
                    val target = uri.toString()
                    if (isGoogleAuthUrl(target)) {
                        // Google blocks OAuth inside embedded WebViews. Hand the
                        // page to a real browser (Custom Tabs) instead of trying
                        // to disguise the WebView user agent.
                        onEvent(BrowserEvent.GoogleLoginDetected(tabId, target))
                        return true
                    }
                    if (httpsOnly && scheme == "http") {
                        onEvent(
                            BrowserEvent.Error(
                                tabId,
                                "HTTPS-only aktif: navigasi http:// diblokir.",
                            ),
                        )
                        return true
                    }
                    if (scheme != "http" && scheme != "https" && scheme != "about") {
                        onEvent(BrowserEvent.Error(tabId, "Skema URL tidak didukung: $scheme"))
                        return true
                    }
                }
                return false
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    onEvent(BrowserEvent.Loading(tabId, false))
                    onEvent(
                        BrowserEvent.Error(
                            tabId,
                            "Gagal memuat halaman: ${error?.description ?: ""}",
                        ),
                    )
                }
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?,
            ): Boolean {
                onEvent(BrowserEvent.Loading(tabId, false))
                onEvent(
                    BrowserEvent.Error(
                        tabId,
                        "Proses render tab ini berhenti. Tutup tab lalu buka kembali.",
                    ),
                )
                return true
            }
        }

        registerDocumentStartScript()
    }

    fun loadUrl(raw: String) {
        val url = normalizeUrl(raw)
        if (url.isBlank()) return
        if (httpsOnly && url.startsWith("http://", ignoreCase = true)) {
            onEvent(BrowserEvent.Error(tabId, "HTTPS-only aktif: navigasi http:// diblokir."))
            return
        }
        webView.loadUrl(url)
    }

    fun goBack() {
        if (webView.canGoBack()) webView.goBack()
    }

    fun goForward() {
        if (webView.canGoForward()) webView.goForward()
    }

    fun reload() {
        webView.reload()
    }

    fun currentUrl(): String? = webView.url

    fun canGoBack(): Boolean = webView.canGoBack()

    fun canGoForward(): Boolean = webView.canGoForward()

    fun setSpoofEnabled(enabled: Boolean) {
        evaluate(
            "(function(){try{if(window.__fg){window.__fg.setEnabled($enabled);}}catch(e){}})()",
        )
        onEvent(
            BrowserEvent.StatusChanged(
                tabId,
                if (enabled) SpoofStatus.ON else SpoofStatus.OFF,
            ),
        )
    }

    fun applyConfig(newConfig: SpoofConfig, newHttpsOnly: Boolean, newUaSpoof: Boolean) {
        val configChanged = newConfig != config
        config = newConfig
        httpsOnly = newHttpsOnly
        uaSpoof = newUaSpoof

        if (configChanged || scriptHandler == null) {
            registerDocumentStartScript()
            if (!supportsDocumentStart) {
                injectFallback()
            }
        }

        webView.settings.userAgentString = if (uaSpoof) newConfig.uaString else defaultUserAgent

        val enabled = config.isEnabledFor(originOf(webView.url))
        val configJson = json.encodeToString(SpoofConfig.serializer(), newConfig)
        evaluate(
            "(function(){try{if(window.__fg){" +
                "window.__fg.setConfig($configJson);" +
                "window.__fg.setEnabled($enabled);" +
                "}}catch(e){}})()",
        )
        notifyStatus(webView.url)
    }

    fun setThirdPartyCookies(enabled: Boolean) {
        if (thirdPartyCookies == enabled) return
        thirdPartyCookies = enabled
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, enabled)
        CookieManager.getInstance().flush()
    }

    fun onPause() {
        runCatching { webView.onPause() }
    }

    fun onResume() {
        runCatching { webView.onResume() }
    }

    fun flushCookies() {
        runCatching { CookieManager.getInstance().flush() }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { scriptHandler?.remove() }
        scriptHandler = null
        runCatching { webView.removeJavascriptInterface(BRIDGE_NAME) }
        runCatching { webView.stopLoading() }
        runCatching { webView.loadUrl("about:blank") }
        runCatching { webView.clearHistory() }
        runCatching { webView.removeAllViews() }
        runCatching { webView.destroy() }
        flushCookies()
    }

    private fun emitNavigationState(view: WebView?) {
        onEvent(
            BrowserEvent.NavigationState(
                tabId = tabId,
                canGoBack = view?.canGoBack() == true,
                canGoForward = view?.canGoForward() == true,
            ),
        )
    }

    private fun registerDocumentStartScript() {
        if (!supportsDocumentStart) return
        runCatching { scriptHandler?.remove() }
        scriptHandler = runCatching {
            WebViewCompat.addDocumentStartJavaScript(
                webView,
                InjectedScripts.bootstrap(config),
                setOf("*"),
            )
        }.onFailure {
            onEvent(BrowserEvent.Log("Gagal memasang document-start script: ${it.message}"))
        }.getOrNull()
    }

    private fun injectFallback() {
        if (supportsDocumentStart) return
        fallbackInjected = true
        evaluate(InjectedScripts.bootstrap(config))
    }

    private fun notifyStatus(url: String?) {
        val enabled = config.isEnabledFor(originOf(url))
        val status = when {
            !enabled -> SpoofStatus.OFF
            supportsDocumentStart -> SpoofStatus.ON
            else -> SpoofStatus.PARTIAL
        }
        onEvent(BrowserEvent.StatusChanged(tabId, status))
    }

    private fun probeStatus() {
        if (webView.url == null) {
            onEvent(BrowserEvent.StatusChanged(tabId, SpoofStatus.OFF))
            return
        }
        evaluate(PROBE_SCRIPT) { raw ->
            val probe = parseProbe(raw)
            val enabled = config.isEnabledFor(originOf(webView.url))
            val hasErrors = (probe?.optJSONArray("errors")?.length() ?: 0) > 0
            val status = when {
                !enabled -> SpoofStatus.OFF
                probe == null || !probe.optBoolean("installed") -> SpoofStatus.PARTIAL
                !supportsDocumentStart -> SpoofStatus.PARTIAL
                hasErrors -> SpoofStatus.PARTIAL
                else -> SpoofStatus.ON
            }
            onEvent(BrowserEvent.StatusChanged(tabId, status))
        }
    }

    private fun parseProbe(raw: String?): JSONObject? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return runCatching {
            when (val value = JSONTokener(raw).nextValue()) {
                is JSONObject -> value
                is String -> JSONObject(value)
                else -> null
            }
        }.getOrNull()
    }

    private fun evaluate(script: String, callback: ((String?) -> Unit)? = null) {
        if (callback == null) {
            webView.evaluateJavascript(script, null)
        } else {
            webView.evaluateJavascript(script) { value -> callback(value) }
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun log(message: String?) {
            val clean = message
                ?.replace('\n', ' ')
                ?.replace('\r', ' ')
                ?.take(MAX_LOG_LENGTH)
                ?: return
            mainHandler.post { onEvent(BrowserEvent.Log(clean)) }
        }

        @JavascriptInterface
        fun openUrl(url: String?) {
            val target = url?.trim().orEmpty()
            if (target.isEmpty()) return
            val normalized = normalizeUrl(target)
            if (!normalized.startsWith("http://", ignoreCase = true) &&
                !normalized.startsWith("https://", ignoreCase = true)
            ) {
                return
            }
            mainHandler.post { onNewTabRequested(normalized) }
        }
    }

    private companion object {
        const val BRIDGE_NAME = "FocusGuardBridge"
        const val PROBE_DELAY_MS = 250L
        const val MAX_LOG_LENGTH = 300

        const val PROBE_SCRIPT =
            "(function(){try{var s=window.__fg&&window.__fg.status?window.__fg.status():null;" +
                "return JSON.stringify(s||{installed:false});}catch(e){" +
                "return JSON.stringify({installed:false,error:String(e)});}})()"
    }
}
