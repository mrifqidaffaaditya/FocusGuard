package com.focusguard.browser.web

import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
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
    data class WebPermissionRequested(
        val tabId: String,
        val request: PermissionRequest,
    ) : BrowserEvent

    data class WebPermissionCanceled(
        val tabId: String,
        val request: PermissionRequest,
    ) : BrowserEvent

    data class GeolocationPermissionRequested(
        val tabId: String,
        val origin: String,
        val callback: GeolocationPermissions.Callback,
    ) : BrowserEvent

    data class GeolocationPermissionCanceled(val tabId: String) : BrowserEvent
    data class FileChooserRequested(
        val tabId: String,
        val filePathCallback: ValueCallback<Array<Uri>>,
        val fileChooserParams: WebChromeClient.FileChooserParams?,
    ) : BrowserEvent

    data class Log(val message: String) : BrowserEvent
    data class Error(val tabId: String, val message: String) : BrowserEvent
    data class RenderProcessTerminated(val tabId: String) : BrowserEvent
}
