package com.focusguard.browser.web

import com.focusguard.browser.spoof.SpoofStatus

sealed interface BrowserEvent {
    data class UrlChanged(val url: String) : BrowserEvent
    data class NavigationState(val canGoBack: Boolean, val canGoForward: Boolean) : BrowserEvent
    data class Loading(val isLoading: Boolean) : BrowserEvent
    data class PageFinished(val url: String, val title: String) : BrowserEvent
    data class StatusChanged(val status: SpoofStatus) : BrowserEvent
    data class Log(val message: String) : BrowserEvent
    data class Error(val message: String) : BrowserEvent
}
