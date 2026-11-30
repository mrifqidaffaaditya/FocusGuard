package com.focusguard.browser.spoof

import com.focusguard.browser.web.isGoogleAuthUrl
import kotlinx.serialization.Serializable

/**
 * Serialized into the document-start script. Keep the field names stable: the
 * injected JavaScript reads them directly.
 */
@Serializable
data class SpoofConfig(
    val enabledByDefault: Boolean = true,
    val enabledOrigins: Set<String> = emptySet(),
    val disabledOrigins: Set<String> = emptySet(),
    val uaSpoof: Boolean = false,
    val uaString: String = DEFAULT_UA,
    val blockWebRtc: Boolean = false,
    val logging: Boolean = true,
    val googleLoginCompat: Boolean = true,
) {
    fun isEnabledFor(origin: String?): Boolean {
        if (origin.isNullOrBlank()) return false
        if (isGoogleAuthUrl(origin)) return false
        if (origin in disabledOrigins) return false
        if (origin in enabledOrigins) return true
        return enabledByDefault
    }

    companion object {
        const val DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    }
}
