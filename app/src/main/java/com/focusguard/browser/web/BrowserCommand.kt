package com.focusguard.browser.web

sealed interface BrowserCommand {
    data class Load(val url: String) : BrowserCommand
    data object Back : BrowserCommand
    data object Forward : BrowserCommand
    data object Reload : BrowserCommand
    data class SetSpoofEnabled(val enabled: Boolean) : BrowserCommand
}
