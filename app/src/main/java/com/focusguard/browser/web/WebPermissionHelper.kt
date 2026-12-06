package com.focusguard.browser.web

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.webkit.GeolocationPermissions
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

sealed interface PendingSitePermission {
    val tabId: String
    val origin: String

    data class WebResources(
        override val tabId: String,
        val request: PermissionRequest,
    ) : PendingSitePermission {
        override val origin: String
            get() = request.origin?.toString().orEmpty()
    }

    data class Geolocation(
        override val tabId: String,
        override val origin: String,
        val callback: GeolocationPermissions.Callback,
    ) : PendingSitePermission
}

data class PendingFileChooser(
    val tabId: String,
    val callback: ValueCallback<Array<Uri>>,
    val params: WebChromeClient.FileChooserParams?,
)

fun describeRequestedResources(resources: Array<String>): List<String> =
    resources.map { resource ->
        when (resource) {
            PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "Kamera"
            PermissionRequest.RESOURCE_AUDIO_CAPTURE -> "Mikrofon"
            PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> "Media Terproteksi"
            PermissionRequest.RESOURCE_MIDI_SYSEX -> "Perangkat MIDI"
            else -> resource.substringAfterLast('.')
        }
    }.distinct()

fun requiredAndroidPermissions(resources: Array<String>): Array<String> {
    val needed = linkedSetOf<String>()
    for (resource in resources) {
        when (resource) {
            PermissionRequest.RESOURCE_VIDEO_CAPTURE -> needed += Manifest.permission.CAMERA
            PermissionRequest.RESOURCE_AUDIO_CAPTURE -> needed += Manifest.permission.RECORD_AUDIO
        }
    }
    return needed.toTypedArray()
}

fun missingPermissions(context: Context, permissions: Array<String>): Array<String> =
    permissions.filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }.toTypedArray()

fun grantedWebResources(context: Context, requested: Array<String>): Array<String> =
    requested.filter { resource ->
        when (resource) {
            PermissionRequest.RESOURCE_VIDEO_CAPTURE ->
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
            PermissionRequest.RESOURCE_AUDIO_CAPTURE ->
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
            else -> true
        }
    }.toTypedArray()

fun geolocationAndroidPermissions(): Array<String> = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

fun hasAnyLocationPermission(context: Context): Boolean =
    geolocationAndroidPermissions().any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

fun createCameraCaptureUri(context: Context): Uri? = runCatching {
    val dir = File(context.cacheDir, "camera_captures").apply { mkdirs() }
    val file = File.createTempFile("capture_", ".jpg", dir)
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}.getOrNull()

fun resolveAcceptMimeTypes(params: WebChromeClient.FileChooserParams?): List<String> {
    val rawTypes = params?.acceptTypes.orEmpty()
        .flatMap { it.split(',') }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    if (rawTypes.isEmpty()) return emptyList()

    val mimeMap = MimeTypeMap.getSingleton()
    return rawTypes.mapNotNull { token ->
        when {
            token.contains('/') -> token
            token.startsWith('.') ->
                mimeMap.getMimeTypeFromExtension(token.removePrefix(".").lowercase())
            else -> mimeMap.getMimeTypeFromExtension(token.lowercase())
        }
    }.distinct()
}

fun buildFileChooserIntent(
    params: WebChromeClient.FileChooserParams?,
    cameraImageUri: Uri?,
    includeCamera: Boolean,
): Intent {
    val mimeTypes = resolveAcceptMimeTypes(params)
    val contentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        when {
            mimeTypes.isEmpty() || mimeTypes.contains("*/*") -> type = "*/*"
            mimeTypes.size == 1 -> type = mimeTypes.first()
            else -> {
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toTypedArray())
            }
        }
        if (params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
    }

    val initialIntents = mutableListOf<Intent>()
    if (includeCamera && cameraImageUri != null) {
        val wantsImage = mimeTypes.isEmpty() ||
            mimeTypes.any { it == "*/*" || it.startsWith("image/") }
        val wantsVideo = mimeTypes.isEmpty() ||
            mimeTypes.any { it == "*/*" || it.startsWith("video/") }
        if (wantsImage) {
            initialIntents += Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, cameraImageUri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }
        if (wantsVideo && !wantsImage) {
            initialIntents += Intent(MediaStore.ACTION_VIDEO_CAPTURE)
        }
    }

    return Intent.createChooser(contentIntent, "Pilih file").apply {
        if (initialIntents.isNotEmpty()) {
            putExtra(Intent.EXTRA_INITIAL_INTENTS, initialIntents.toTypedArray())
        }
    }
}

fun extractFileChooserResults(
    context: Context,
    resultCode: Int,
    data: Intent?,
    cameraImageUri: Uri?,
): Array<Uri>? {
    if (resultCode != Activity.RESULT_OK) return null

    val clipData = data?.clipData
    if (clipData != null && clipData.itemCount > 0) {
        val uris = (0 until clipData.itemCount).mapNotNull { clipData.getItemAt(it).uri }
        if (uris.isNotEmpty()) return uris.toTypedArray()
    }

    data?.data?.let { uri ->
        return arrayOf(uri)
    }

    if (cameraImageUri != null) {
        val hasContent = runCatching {
            context.contentResolver.openAssetFileDescriptor(cameraImageUri, "r")?.use {
                it.length != 0L
            } ?: false
        }.getOrDefault(false)
        if (hasContent) {
            return arrayOf(cameraImageUri)
        }
    }

    return null
}
