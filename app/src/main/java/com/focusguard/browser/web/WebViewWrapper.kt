package com.focusguard.browser.web

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.KeyEvent
import android.view.Window
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
    private val hostContext = context
    private val mainHandler = Handler(Looper.getMainLooper())
    private val supportsDocumentStart =
        WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    private val defaultUserAgent = WebSettings.getDefaultUserAgent(context)

    /**
     * WebView UA with the Android WebView markers removed. Google's OAuth pages
     * reject requests whose UA contains `; wv` / `Version/4.0`, so the opt-in
     * compatibility mode presents the same engine as a regular Chrome browser.
     */
    private val compatUserAgent: String = defaultUserAgent
        .replace(Regex(";?\\s*wv\\b"), "")
        .replace(Regex("Version/\\d+(\\.\\d+)*\\s*"), "")

    private var config: SpoofConfig = initialConfig
    private var httpsOnly: Boolean = initialHttpsOnly
    private var uaSpoof: Boolean = initialUaSpoof
    private var thirdPartyCookies: Boolean = initialThirdPartyCookies
    private var scriptHandler: ScriptHandler? = null
    private var fallbackInjected = false
    private var destroyed = false
    private var popupDialog: Dialog? = null
    private var popupWebView: WebView? = null

    val webView: WebView = WebView(context).apply {
        setBackgroundColor(android.graphics.Color.WHITE)
    }

    init {
        webView.setBackgroundColor(android.graphics.Color.WHITE)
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
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            allowFileAccess = false
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = effectiveUserAgent()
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

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
            ): Boolean {
                val message = resultMsg ?: return false
                return showPopupWindow(message)
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                handlePermissionRequest(request)
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest?) {
                handlePermissionRequestCanceled(request)
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?,
            ) {
                handleGeolocationShowPrompt(origin, callback)
            }

            override fun onGeolocationPermissionsHidePrompt() {
                handleGeolocationHidePrompt()
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean = handleShowFileChooser(filePathCallback, fileChooserParams)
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
                    if (!config.googleLoginCompat && isGoogleOAuthEndpoint(target)) {
                        // Google refuses to serve OAuth authorization pages in
                        // embedded WebViews. Hand only those pages to a real
                        // browser. When the opt-in compatibility UA is active we
                        // keep the flow inside the app so the session cookie is
                        // stored in FocusGuard. GSI popups (/gsi/...) are handled
                        // by a real WebView popup so window.opener keeps working.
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

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?,
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request?.isForMainFrame == true &&
                    errorResponse?.statusCode == 403 &&
                    isGoogleAuthUrl(request.url.toString())
                ) {
                    // Google's "disallowed_useragent" page. Offer the browser
                    // fallback instead of leaving the user on a dead page.
                    onEvent(
                        BrowserEvent.GoogleLoginDetected(
                            tabId,
                            request.url.toString(),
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
                        "Proses render tab pulih otomatis.",
                    ),
                )
                onEvent(BrowserEvent.RenderProcessTerminated(tabId))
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

        webView.settings.userAgentString = effectiveUserAgent()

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

    /**
     * Switches the tab between the normal WebView UA and the Chrome-like UA
     * used by the opt-in Google login compatibility mode.
     */
    fun setGoogleCompat(enabled: Boolean) {
        config = config.copy(
            googleLoginCompat = enabled,
            uaSpoof = enabled || config.uaSpoof,
        )
        if (enabled) uaSpoof = true
        webView.settings.userAgentString = effectiveUserAgent()
    }

    private fun effectiveUserAgent(): String = when {
        config.googleLoginCompat -> compatUserAgent
        uaSpoof -> config.uaString
        else -> defaultUserAgent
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
        runCatching { popupDialog?.dismiss() }
        popupDialog = null
        popupWebView = null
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

    /**
     * Google Identity Services opens its account picker with `window.open()` and
     * expects `window.opener` + `postMessage` to survive. A real WebView popup
     * (instead of a new tab or a Custom Tab) keeps that handshake intact, and it
     * shares the same WebView cookie jar as the main page.
     */
    private fun showPopupWindow(resultMsg: Message): Boolean {
        val activity = activityOf(hostContext) ?: return false
        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false

        val popup = WebView(activity)
        popup.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = webView.settings.userAgentString
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(popup, thirdPartyCookies)

        val dialog = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setCanceledOnTouchOutside(false)
            setContentView(popup)
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    if (popup.canGoBack()) {
                        popup.goBack()
                        true
                    } else {
                        dismiss()
                        true
                    }
                } else {
                    false
                }
            }
        }
        popup.webChromeClient = object : WebChromeClient() {
            override fun onCloseWindow(window: WebView?) {
                super.onCloseWindow(window)
                runCatching { dialog.dismiss() }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                handlePermissionRequest(request)
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest?) {
                handlePermissionRequestCanceled(request)
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?,
            ) {
                handleGeolocationShowPrompt(origin, callback)
            }

            override fun onGeolocationPermissionsHidePrompt() {
                handleGeolocationHidePrompt()
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean = handleShowFileChooser(filePathCallback, fileChooserParams)
        }
        popup.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val scheme = request?.url?.scheme?.lowercase(Locale.ROOT).orEmpty()
                return scheme != "http" && scheme != "https" && scheme != "about"
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?,
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request?.isForMainFrame == true &&
                    errorResponse?.statusCode == 403 &&
                    isGoogleAuthUrl(request.url.toString())
                ) {
                    onEvent(
                        BrowserEvent.GoogleLoginDetected(
                            tabId,
                            request.url.toString(),
                        ),
                    )
                }
            }
        }
        dialog.setOnDismissListener {
            runCatching { popup.stopLoading() }
            runCatching { popup.destroy() }
            if (popupWebView === popup) popupWebView = null
            if (popupDialog === dialog) popupDialog = null
            flushCookies()
        }

        popupDialog?.dismiss()
        popupDialog = dialog
        popupWebView = popup
        if (runCatching { dialog.show() }.isFailure) {
            runCatching { popup.destroy() }
            popupDialog = null
            popupWebView = null
            return false
        }
        dialog.window?.setLayout(
            (activity.resources.displayMetrics.widthPixels * 0.95f).toInt(),
            (activity.resources.displayMetrics.heightPixels * 0.9f).toInt(),
        )
        transport.webView = popup
        resultMsg.sendToTarget()
        return true
    }

    private fun handlePermissionRequest(request: PermissionRequest?) {
        if (request == null) return
        mainHandler.post {
            onEvent(BrowserEvent.WebPermissionRequested(tabId, request))
        }
    }

    private fun handlePermissionRequestCanceled(request: PermissionRequest?) {
        if (request == null) return
        mainHandler.post {
            onEvent(BrowserEvent.WebPermissionCanceled(tabId, request))
        }
    }

    private fun handleGeolocationShowPrompt(
        origin: String?,
        callback: GeolocationPermissions.Callback?,
    ) {
        if (callback == null) return
        mainHandler.post {
            onEvent(
                BrowserEvent.GeolocationPermissionRequested(
                    tabId = tabId,
                    origin = origin.orEmpty(),
                    callback = callback,
                ),
            )
        }
    }

    private fun handleGeolocationHidePrompt() {
        mainHandler.post {
            onEvent(BrowserEvent.GeolocationPermissionCanceled(tabId))
        }
    }

    private fun handleShowFileChooser(
        filePathCallback: ValueCallback<Array<Uri>>?,
        fileChooserParams: WebChromeClient.FileChooserParams?,
    ): Boolean {
        if (filePathCallback == null) return false
        mainHandler.post {
            onEvent(
                BrowserEvent.FileChooserRequested(
                    tabId = tabId,
                    filePathCallback = filePathCallback,
                    fileChooserParams = fileChooserParams,
                ),
            )
        }
        return true
    }

    private fun activityOf(context: Context): Activity? {
        var current: Context? = context
        while (current != null) {
            if (current is Activity) return current
            current = (current as? ContextWrapper)?.baseContext
        }
        return null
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
