package com.focusguard.browser.web

import android.content.Context
import android.view.ViewGroup
import com.focusguard.browser.spoof.SpoofConfig

/**
 * Keeps one [WebViewWrapper] per open tab alive so tab switching keeps history,
 * scroll position and form state. The wrapper objects live outside the Compose
 * tree: Compose only attaches the WebView of the active tab.
 *
 * All methods must be called on the main thread.
 */
class TabManager(
    private val context: Context,
    private val onEvent: (BrowserEvent) -> Unit,
    private val onNewTabRequested: (String) -> Unit,
) {
    private val wrappers = LinkedHashMap<String, WebViewWrapper>()
    private val loadedTabs = mutableSetOf<String>()
    private var activeTabId: String? = null

    private var config: SpoofConfig = SpoofConfig()
    private var httpsOnly: Boolean = false
    private var uaSpoof: Boolean = false
    private var thirdPartyCookies: Boolean = true

    fun updateDefaults(
        config: SpoofConfig,
        httpsOnly: Boolean,
        uaSpoof: Boolean,
        thirdPartyCookies: Boolean,
    ) {
        val changed = this.config != config ||
            this.httpsOnly != httpsOnly ||
            this.uaSpoof != uaSpoof
        this.config = config
        this.httpsOnly = httpsOnly
        this.uaSpoof = uaSpoof
        this.thirdPartyCookies = thirdPartyCookies

        if (changed) {
            wrappers.values.forEach { it.applyConfig(config, httpsOnly, uaSpoof) }
        }
        wrappers.values.forEach { it.setThirdPartyCookies(thirdPartyCookies) }
    }

    fun ensureTab(tabId: String): WebViewWrapper = wrappers.getOrPut(tabId) {
        WebViewWrapper(
            context = context,
            tabId = tabId,
            initialConfig = config,
            initialHttpsOnly = httpsOnly,
            initialUaSpoof = uaSpoof,
            initialThirdPartyCookies = thirdPartyCookies,
            onEvent = onEvent,
            onNewTabRequested = onNewTabRequested,
        )
    }

    fun get(tabId: String): WebViewWrapper? = wrappers[tabId]

    /**
     * Makes [tabId] the visible tab. The first activation of a tab loads its
     * saved URL, so restoring a session with many tabs does not fetch every
     * page at once.
     */
    fun activate(tabId: String, url: String) {
        activeTabId = tabId
        wrappers.forEach { (id, wrapper) ->
            if (id == tabId) wrapper.onResume() else wrapper.onPause()
        }
        val wrapper = wrappers[tabId] ?: return
        if (loadedTabs.add(tabId) && url.isNotBlank()) {
            wrapper.loadUrl(url)
        }
    }

    fun load(tabId: String, url: String) {
        val wrapper = wrappers[tabId] ?: return
        loadedTabs.add(tabId)
        wrapper.loadUrl(url)
    }

    fun goBack(tabId: String) {
        wrappers[tabId]?.goBack()
    }

    fun goForward(tabId: String) {
        wrappers[tabId]?.goForward()
    }

    fun reload(tabId: String) {
        wrappers[tabId]?.reload()
    }

    fun recoverTab(tabId: String, fallbackUrl: String) {
        val old = wrappers.remove(tabId)
        loadedTabs.remove(tabId)
        (old?.webView?.parent as? ViewGroup)?.removeView(old?.webView)
        old?.destroy()
        val newWrapper = ensureTab(tabId)
        if (fallbackUrl.isNotBlank()) {
            newWrapper.loadUrl(fallbackUrl)
        }
    }

    fun setSpoofEnabled(tabId: String, enabled: Boolean) {
        wrappers[tabId]?.setSpoofEnabled(enabled)
    }

    /**
     * Applies the opt-in Google login compatibility UA to every live tab and
     * reloads the active one so the blocked OAuth page is retried immediately.
     */
    fun setGoogleCompat(enabled: Boolean) {
        config = config.copy(
            googleLoginCompat = enabled,
            uaSpoof = enabled || config.uaSpoof,
        )
        uaSpoof = enabled || uaSpoof
        wrappers.values.forEach { it.setGoogleCompat(enabled) }
        activeTabId?.let { wrappers[it]?.reload() }
    }

    fun closeTabs(keepIds: Set<String>) {
        val removed = wrappers.keys.filterNot { it in keepIds }
        removed.forEach { id ->
            val wrapper = wrappers.remove(id) ?: return@forEach
            loadedTabs.remove(id)
            if (wrapper.webView.parent == null) {
                wrapper.destroy()
            } else {
                // The Compose AndroidView still owns the WebView for this frame.
                wrapper.webView.postDelayed({ wrapper.destroy() }, 100L)
            }
        }
        if (activeTabId?.let { it in keepIds } != true) activeTabId = null
    }

    fun onPause() {
        wrappers.values.forEach { it.onPause() }
        flushCookies()
    }

    fun onResume() {
        activeTabId?.let { wrappers[it]?.onResume() }
    }

    fun flushCookies() {
        wrappers.values.forEach { it.flushCookies() }
    }

    fun destroy() {
        wrappers.values.forEach { wrapper ->
            (wrapper.webView.parent as? ViewGroup)?.removeView(wrapper.webView)
            wrapper.destroy()
        }
        wrappers.clear()
        loadedTabs.clear()
        activeTabId = null
        flushCookies()
    }
}
