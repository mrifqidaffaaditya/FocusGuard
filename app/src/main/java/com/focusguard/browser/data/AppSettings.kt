package com.focusguard.browser.data

import kotlinx.serialization.Serializable

@Serializable
data class AppSettings(
    val spoofEnabledByDefault: Boolean = true,
    val httpsOnly: Boolean = true,
    val uaSpoof: Boolean = false,
    val blockWebRtc: Boolean = false,
    val logging: Boolean = true,
    val thirdPartyCookies: Boolean = true,
    val googleLoginCompat: Boolean = true,
    val showStatsHud: Boolean = true,
    val lastUrl: String = "https://example.com",
)

@Serializable
data class HistoryEntry(
    val url: String,
    val title: String = "",
    val visitedAt: Long = 0L,
)

@Serializable
data class BrowserSession(
    val urls: List<String> = emptyList(),
    val activeIndex: Int = 0,
)
