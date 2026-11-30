package com.focusguard.browser.web

import com.focusguard.browser.spoof.SpoofStatus

sealed interface BrowserEvent {
    data class UrlChanged(val tabId: String, val url: String) : BrowserEvent
    data class TitleChanged(val tabId: String, val title: String) : BrowserEvent
    data class NavigationState(
        val tabId: String,
        val canGoBack: Boolean,
        val canGoForward: Boolean,
    ) : BrowserEvent

    data class Loading(val tabId: String, val isLoading: Boolean) : BrowserEvent
    data class PageFinished(val tabId: String, val url: String, val title: String) : BrowserEvent
    data class StatusChanged(val tabId: String, val status: SpoofStatus) : BrowserEvent
    data class GoogleLoginDetected(val tabId: String, val url: String) : BrowserEvent
    data class Log(val message: String) : BrowserEvent
    data class Error(val tabId: String, val message: String) : BrowserEvent
    data class RenderProcessTerminated(val tabId: String) : BrowserEvent
}
