package com.focusguard.browser.web

import android.net.Uri
import java.util.Locale

const val DEFAULT_URL = "https://example.com"

fun normalizeUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("about:", ignoreCase = true)
    ) {
        return trimmed
    }
    if (trimmed.contains("://")) return trimmed
    return "https://$trimmed"
}

fun originOf(url: String?): String? {
    if (url.isNullOrBlank()) return null
    return runCatching {
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val port = if (uri.port > 0) ":${uri.port}" else ""
        "$scheme://$host$port"
    }.getOrNull()
}

fun hostOf(url: String?): String? {
    if (url.isNullOrBlank()) return null
    return runCatching { Uri.parse(url).host?.lowercase(Locale.ROOT) }.getOrNull()
}

fun isGoogleAuthUrl(url: String?): Boolean {
    val host = hostOf(url) ?: return false
    return host == "accounts.google.com" || host.endsWith(".accounts.google.com")
}
