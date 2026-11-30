package com.focusguard.browser.web

sealed interface BrowserCommand {
    data class Load(val tabId: String, val url: String) : BrowserCommand
    data class Back(val tabId: String) : BrowserCommand
    data class Forward(val tabId: String) : BrowserCommand
    data class Reload(val tabId: String) : BrowserCommand
    data class SetSpoofEnabled(val tabId: String, val enabled: Boolean) : BrowserCommand
    data object ClearBrowsingData : BrowserCommand
}
