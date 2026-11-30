package com.focusguard.browser.web

import android.net.Uri
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

const val DEFAULT_URL = "https://example.com"
const val SEARCH_ENGINE_URL = "https://www.google.com/search?q="

fun normalizeUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("about:", ignoreCase = true) ||
        trimmed.startsWith("file://", ignoreCase = true) ||
        trimmed.startsWith("javascript:", ignoreCase = true)
    ) {
        return trimmed
    }
    if (trimmed.contains("://")) return trimmed

    // If input contains spaces or has no dot and is not localhost, treat as a search engine query
    val isSearchQuery = trimmed.contains(" ") ||
        trimmed.contains("\t") ||
        (!trimmed.contains(".") && !trimmed.startsWith("localhost", ignoreCase = true))

    if (isSearchQuery) {
        val encoded = runCatching {
            URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name())
        }.getOrDefault(trimmed)
        return "$SEARCH_ENGINE_URL$encoded"
    }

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

/**
 * True only for the OAuth authorization endpoints that Google refuses to serve
 * inside a WebView. Google Identity Services popups (`/gsi/...`) are not OAuth
 * authorization endpoints and must be allowed to load in a real WebView popup,
 * otherwise their `window.opener` / `postMessage` handshake breaks.
 */
fun isGoogleOAuthEndpoint(url: String?): Boolean {
    if (!isGoogleAuthUrl(url)) return false
    val path = runCatching { Uri.parse(url).path?.lowercase(Locale.ROOT) }.getOrNull()
        ?: return false
    return path.contains("/o/oauth2/") ||
        path.contains("/oauth2/") ||
        path.contains("/oauth/")
}
