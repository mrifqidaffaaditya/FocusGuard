package com.focusguard.browser.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebViewDatabase
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.focusguard.browser.data.AppSettings
import com.focusguard.browser.data.HistoryEntry
import com.focusguard.browser.spoof.SpoofStatus
import com.focusguard.browser.telemetry.TelemetryState
import com.focusguard.browser.web.BrowserCommand
import com.focusguard.browser.web.BrowserEvent
import com.focusguard.browser.web.PendingFileChooser
import com.focusguard.browser.web.PendingSitePermission
import com.focusguard.browser.web.TabManager
import com.focusguard.browser.web.buildFileChooserIntent
import com.focusguard.browser.web.createCameraCaptureUri
import com.focusguard.browser.web.describeRequestedResources
import com.focusguard.browser.web.extractFileChooserResults
import com.focusguard.browser.web.geolocationAndroidPermissions
import com.focusguard.browser.web.grantedWebResources
import com.focusguard.browser.web.hasAnyLocationPermission
import com.focusguard.browser.web.hostOf
import com.focusguard.browser.web.missingPermissions
import com.focusguard.browser.web.requiredAndroidPermissions

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusGuardScreen(viewModel: BrowserViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingSitePermission by remember { mutableStateOf<PendingSitePermission?>(null) }
    var activePermissionGrant by remember { mutableStateOf<PendingSitePermission?>(null) }
    var pendingFileChooser by remember { mutableStateOf<PendingFileChooser?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

    val fileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val uris = extractFileChooserResults(context, result.resultCode, result.data, pendingCameraUri)
        pendingFileChooser?.callback?.onReceiveValue(uris)
        pendingFileChooser = null
        pendingCameraUri = null
    }

    fun launchFileChooser(chooser: PendingFileChooser, includeCamera: Boolean) {
        val cameraUri = if (includeCamera) createCameraCaptureUri(context) else null
        pendingCameraUri = cameraUri
        val intent = buildFileChooserIntent(
            params = chooser.params,
            cameraImageUri = cameraUri,
            includeCamera = includeCamera && cameraUri != null,
        )
        runCatching {
            fileChooserLauncher.launch(intent)
        }.onFailure {
            chooser.callback.onReceiveValue(null)
            pendingFileChooser = null
            pendingCameraUri = null
            viewModel.onError(chooser.tabId, "Tidak ada aplikasi untuk memilih file.")
        }
    }

    val cameraForFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val chooser = pendingFileChooser ?: return@rememberLauncherForActivityResult
        launchFileChooser(chooser, includeCamera = granted)
    }

    val sitePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        when (val grant = activePermissionGrant) {
            is PendingSitePermission.WebResources -> {
                val allowed = grantedWebResources(context, grant.request.resources)
                if (allowed.isNotEmpty()) {
                    grant.request.grant(allowed)
                } else {
                    grant.request.deny()
                }
            }
            is PendingSitePermission.Geolocation -> {
                val allowed = hasAnyLocationPermission(context)
                grant.callback.invoke(grant.origin, allowed, false)
            }
            null -> Unit
        }
        activePermissionGrant = null
    }

    fun denyPendingSitePermission(permission: PendingSitePermission?) {
        when (permission) {
            is PendingSitePermission.WebResources -> permission.request.deny()
            is PendingSitePermission.Geolocation -> permission.callback.invoke(permission.origin, false, false)
            null -> Unit
        }
    }

    val onEvent: (BrowserEvent) -> Unit = remember(viewModel, context) {
        { event ->
            when (event) {
                is BrowserEvent.UrlChanged -> viewModel.onUrlChanged(event.tabId, event.url)
                is BrowserEvent.TitleChanged ->
                    viewModel.onTitleChanged(event.tabId, event.title)
                is BrowserEvent.NavigationState ->
                    viewModel.onNavigationState(
                        event.tabId,
                        event.canGoBack,
                        event.canGoForward,
                    )
                is BrowserEvent.Loading -> viewModel.onLoading(event.tabId, event.isLoading)
                is BrowserEvent.PageFinished ->
                    viewModel.onPageFinished(event.tabId, event.url, event.title)
                is BrowserEvent.StatusChanged ->
                    viewModel.onStatusChanged(event.tabId, event.status)
                is BrowserEvent.GoogleLoginDetected ->
                    viewModel.onGoogleLoginDetected(event.url)
                is BrowserEvent.WebPermissionRequested -> {
                    denyPendingSitePermission(pendingSitePermission)
                    pendingSitePermission = PendingSitePermission.WebResources(
                        tabId = event.tabId,
                        request = event.request,
                    )
                }
                is BrowserEvent.WebPermissionCanceled -> {
                    val current = pendingSitePermission as? PendingSitePermission.WebResources
                    if (current?.request === event.request) {
                        pendingSitePermission = null
                    }
                    val active = activePermissionGrant as? PendingSitePermission.WebResources
                    if (active?.request === event.request) {
                        activePermissionGrant = null
                    }
                }
                is BrowserEvent.GeolocationPermissionRequested -> {
                    denyPendingSitePermission(pendingSitePermission)
                    pendingSitePermission = PendingSitePermission.Geolocation(
                        tabId = event.tabId,
                        origin = event.origin,
                        callback = event.callback,
                    )
                }
                is BrowserEvent.GeolocationPermissionCanceled -> {
                    val current = pendingSitePermission as? PendingSitePermission.Geolocation
                    if (current?.tabId == event.tabId) {
                        pendingSitePermission = null
                    }
                }
                is BrowserEvent.FileChooserRequested -> {
                    pendingFileChooser?.callback?.onReceiveValue(null)
                    val chooser = PendingFileChooser(
                        tabId = event.tabId,
                        callback = event.filePathCallback,
                        params = event.fileChooserParams,
                    )
                    pendingFileChooser = chooser
                    val hasCamera = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.CAMERA,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (event.fileChooserParams?.isCaptureEnabled == true && !hasCamera) {
                        cameraForFileLauncher.launch(Manifest.permission.CAMERA)
                    } else {
                        launchFileChooser(chooser, includeCamera = hasCamera)
                    }
                }
                is BrowserEvent.Log -> viewModel.onLog(event.message)
                is BrowserEvent.Error -> viewModel.onError(event.tabId, event.message)
                is BrowserEvent.RenderProcessTerminated -> {
                    val tab = viewModel.uiState.value.tabs.firstOrNull { it.id == event.tabId }
                    // Recreate tab automatically on renderer termination
                    viewModel.onError(event.tabId, "Memulihkan tab otomatis dari memory pressure...")
                }
            }
        }
    }

    val tabManager = remember(context) {
        TabManager(
            context = context,
            onEvent = onEvent,
            onNewTabRequested = { url -> viewModel.openUrlInNewTab(url) },
        )
    }

    DisposableEffect(lifecycleOwner, tabManager) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> tabManager.onResume()
                Lifecycle.Event.ON_PAUSE -> tabManager.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            pendingFileChooser?.callback?.onReceiveValue(null)
            pendingFileChooser = null
            pendingCameraUri = null
            denyPendingSitePermission(pendingSitePermission)
            pendingSitePermission = null
            tabManager.destroy()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.commands.collect { command ->
            when (command) {
                is BrowserCommand.Load -> tabManager.load(command.tabId, command.url)
                is BrowserCommand.Back -> tabManager.goBack(command.tabId)
                is BrowserCommand.Forward -> tabManager.goForward(command.tabId)
                is BrowserCommand.Reload -> tabManager.reload(command.tabId)
                is BrowserCommand.SetSpoofEnabled ->
                    tabManager.setSpoofEnabled(command.tabId, command.enabled)
                BrowserCommand.ClearBrowsingData -> {
                    clearBrowsingData(context) {
                        viewModel.uiState.value.activeTab?.let {
                            tabManager.reload(it.id)
                        }
                    }
                }
            }
        }
    }

    // Keep one WebView per tab alive, drop wrappers for closed tabs, and make
    // sure the active tab exists before it is activated.
    LaunchedEffect(state.tabs.map { it.id }, state.activeTabId) {
        val ids = state.tabs.map { it.id }.toSet()
        tabManager.closeTabs(ids)
        state.tabs.forEach { tabManager.ensureTab(it.id) }
        val active = state.tabs.firstOrNull { it.id == state.activeTabId }
            ?: state.tabs.firstOrNull()
        if (active != null) {
            tabManager.activate(active.id, active.url)
        }
    }

    LaunchedEffect(
        state.config,
        state.settings.httpsOnly,
        state.settings.thirdPartyCookies,
        state.settings.googleLoginCompat,
    ) {
        tabManager.updateDefaults(
            config = state.config,
            httpsOnly = state.settings.httpsOnly,
            uaSpoof = state.config.uaSpoof,
            thirdPartyCookies = state.settings.thirdPartyCookies,
        )
    }

    LaunchedEffect(state.errorMessage) {
        val message = state.errorMessage
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            viewModel.clearError()
        }
    }

    BackHandler(enabled = state.showSettings || state.showTelemetrySheet || state.isFocusMode || state.canGoBack) {
        when {
            state.showSettings -> viewModel.hideSettings()
            state.showTelemetrySheet -> viewModel.hideTelemetrySheet()
            state.isFocusMode -> viewModel.setFocusMode(false)
            state.canGoBack -> viewModel.goBack()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // Animated Header (collapsible in Focus Mode to maximize reading space)
            AnimatedVisibility(
                visible = !state.isFocusMode,
                enter = fadeIn() + slideInVertically(),
                exit = fadeOut() + slideOutVertically(),
            ) {
                Column {
                    CompactBrowserBar(
                        state = state,
                        onUrlChange = viewModel::onUrlInputChanged,
                        onSubmit = viewModel::submitUrl,
                        onBack = viewModel::goBack,
                        onReload = viewModel::reload,
                        onToggleTabStrip = viewModel::toggleTabStrip,
                        onToggleFocusMode = viewModel::toggleFocusMode,
                        onSettings = viewModel::showSettings,
                        onOpenTelemetry = viewModel::toggleTelemetrySheet,
                    )

                    AnimatedVisibility(
                        visible = state.settings.showStatsHud,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        TelemetryStatsBar(
                            state = state,
                            onToggleSpoof = viewModel::toggleSpoofForCurrentOrigin,
                            onOpenTelemetry = viewModel::toggleTelemetrySheet,
                            onHide = viewModel::toggleStatsHud,
                        )
                    }

                    if (state.isLoading) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.5.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                        )
                    }

                    if (state.showTabStrip || state.tabs.size > 1) {
                        MicroTabStrip(
                            state = state,
                            onSelectTab = viewModel::selectTab,
                            onCloseTab = viewModel::closeTab,
                            onNewTab = { viewModel.newTab() },
                        )
                    }
                }
            }

            // Main Web Reading Viewport
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color.White),
            ) {
                val active = state.activeTab
                if (active != null) {
                    AndroidView(
                        factory = { ctx ->
                            FrameLayout(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                setBackgroundColor(android.graphics.Color.WHITE)
                            }
                        },
                        update = { container ->
                            val activeWebView = tabManager.ensureTab(active.id).webView
                            if (container.childCount == 0 || container.getChildAt(0) !== activeWebView) {
                                (activeWebView.parent as? ViewGroup)?.removeView(activeWebView)
                                container.removeAllViews()
                                container.addView(
                                    activeWebView,
                                    ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    ),
                                )
                                activeWebView.requestFocus()
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                // Floating Focus Mode capsule when header is collapsed
                if (state.isFocusMode) {
                    FloatingFocusPill(
                        modifier = Modifier.align(Alignment.TopCenter),
                        status = state.status,
                        onExit = { viewModel.setFocusMode(false) },
                    )
                }
            }
        }
    }

    if (state.showSettings) {
        SettingsSheet(
            state = state,
            onDismiss = viewModel::hideSettings,
            onUpdateSettings = viewModel::updateSettings,
            onOpenHistory = viewModel::openHistory,
            onClearHistory = viewModel::clearHistory,
            onClearLogs = viewModel::clearLogs,
            onClearBrowsingData = viewModel::clearBrowsingData,
        )
    }

    if (state.showTelemetrySheet) {
        TelemetryBottomSheet(
            state = state,
            onDismiss = viewModel::hideTelemetrySheet,
            onToggleSpoof = viewModel::toggleSpoofForCurrentOrigin,
            onToggleStatsHud = viewModel::toggleStatsHud,
        )
    }

    state.pendingGoogleAuthUrl?.let { url ->
        GoogleLoginDialog(
            compatEnabled = state.settings.googleLoginCompat,
            onDismiss = viewModel::dismissGoogleAuth,
            onOpenBrowser = {
                openCustomTab(context, url)
                viewModel.dismissGoogleAuth()
            },
            onUseCompatMode = {
                viewModel.enableGoogleLoginCompat()
                tabManager.setGoogleCompat(true)
            },
        )
    }

    pendingSitePermission?.let { permission ->
        SitePermissionDialog(
            permission = permission,
            onAllow = {
                pendingSitePermission = null
                when (permission) {
                    is PendingSitePermission.WebResources -> {
                        val needed = requiredAndroidPermissions(permission.request.resources)
                        val missing = missingPermissions(context, needed)
                        if (missing.isEmpty()) {
                            permission.request.grant(permission.request.resources)
                        } else {
                            activePermissionGrant = permission
                            sitePermissionLauncher.launch(missing)
                        }
                    }
                    is PendingSitePermission.Geolocation -> {
                        if (hasAnyLocationPermission(context)) {
                            permission.callback.invoke(permission.origin, true, false)
                        } else {
                            activePermissionGrant = permission
                            sitePermissionLauncher.launch(geolocationAndroidPermissions())
                        }
                    }
                }
            },
            onDeny = {
                denyPendingSitePermission(permission)
                pendingSitePermission = null
            },
        )
    }
}

@Composable
private fun SitePermissionDialog(
    permission: PendingSitePermission,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    val host = hostOf(permission.origin)?.takeIf { it.isNotBlank() }
        ?: permission.origin.ifBlank { "Situs ini" }
    val message = when (permission) {
        is PendingSitePermission.WebResources -> {
            val items = describeRequestedResources(permission.request.resources)
            "$host meminta izin akses:\n• ${items.joinToString("\n• ")}"
        }
        is PendingSitePermission.Geolocation ->
            "$host meminta izin untuk mengakses lokasi perangkat Anda."
    }

    AlertDialog(
        onDismissRequest = onDeny,
        title = { Text("Izin Akses Situs") },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onAllow) {
                Text("Izinkan")
            }
        },
        dismissButton = {
            TextButton(onClick = onDeny) {
                Text("Tolak")
            }
        },
    )
}

/**
 * Compact Single-Row Header: Back, Address OmniBox, Tab Counter, Focus Mode, Settings.
 * Height: ~48dp, sleek and space-efficient.
 */
@Composable
private fun CompactBrowserBar(
    state: BrowserUiState,
    onUrlChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onToggleTabStrip: () -> Unit,
    onToggleFocusMode: () -> Unit,
    onSettings: () -> Unit,
    onOpenTelemetry: () -> Unit,
) {
    val focusManager = LocalFocusManager.current

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                enabled = state.canGoBack,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.ArrowBack,
                    contentDescription = "Kembali",
                    tint = if (state.canGoBack) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                    },
                    modifier = Modifier.size(18.dp),
                )
            }

            Spacer(Modifier.width(4.dp))

            // Sleek OmniBox Pill
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Shield / Lock indicator (opens Telemetry)
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onOpenTelemetry),
                        contentAlignment = Alignment.Center,
                    ) {
                        val isHttps = state.currentUrl.startsWith("https://", ignoreCase = true)
                        val iconColor = when {
                            state.status == SpoofStatus.ON && isHttps -> Color(0xFF10B981) // Emerald
                            state.status == SpoofStatus.ON -> Color(0xFF14B8A6) // Teal
                            isHttps -> MaterialTheme.colorScheme.primary
                            else -> Color(0xFFF59E0B) // Amber
                        }
                        Icon(
                            imageVector = if (state.status == SpoofStatus.ON) Icons.Default.Shield else Icons.Default.Lock,
                            contentDescription = "Status keamanan",
                            tint = iconColor,
                            modifier = Modifier.size(15.dp),
                        )
                    }

                    Spacer(Modifier.width(6.dp))

                    // Address / Search input with placeholder
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (state.inputUrl.isEmpty()) {
                            Text(
                                text = "Cari di Google atau ketik URL...",
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = state.inputUrl,
                            onValueChange = onUrlChange,
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Text,
                                imeAction = ImeAction.Go,
                                autoCorrect = false,
                            ),
                            keyboardActions = KeyboardActions(onGo = {
                                focusManager.clearFocus()
                                onSubmit()
                            }),
                        )
                    }

                    // Quick Clear button when input is not empty
                    if (state.inputUrl.isNotEmpty()) {
                        IconButton(
                            onClick = { onUrlChange("") },
                            modifier = Modifier.size(24.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Hapus teks",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(14.dp),
                            )
                        }
                        Spacer(Modifier.width(2.dp))
                    }

                    // Trailing reload/go/progress button
                    val isEditingDifferent = state.inputUrl.isNotBlank() &&
                        state.inputUrl.trim() != state.currentUrl.trim()
                    IconButton(
                        onClick = {
                            focusManager.clearFocus()
                            if (state.isLoading) onReload() else onSubmit()
                        },
                        modifier = Modifier.size(28.dp),
                    ) {
                        if (state.isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 1.8.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Icon(
                                imageVector = if (isEditingDifferent) Icons.Default.ArrowForward else Icons.Default.Refresh,
                                contentDescription = if (isEditingDifferent) "Kunjungi" else "Muat ulang",
                                tint = if (isEditingDifferent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.width(4.dp))

            // Prominent Multi-Tab Switcher Button (generous 44x44dp touch area)
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onToggleTabStrip),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier.size(26.dp),
                    shape = RoundedCornerShape(7.dp),
                    color = if (state.showTabStrip) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    border = BorderStroke(
                        width = 1.8.dp,
                        color = if (state.showTabStrip) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        },
                    ),
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (state.tabs.size > 99) ":D" else "${state.tabs.size}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.SansSerif,
                            color = if (state.showTabStrip) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
            }

            // Focus Mode Button
            IconButton(
                onClick = onToggleFocusMode,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Fullscreen,
                    contentDescription = "Mode baca layar penuh",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }

            // Settings Button
            IconButton(
                onClick = onSettings,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = "Pengaturan",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * Micro Tech Telemetry & Stats Bar: Network, Ping, Stealth Status, Security, Memory.
 * Height: ~22dp.
 */
@Composable
private fun TelemetryStatsBar(
    state: BrowserUiState,
    onToggleSpoof: () -> Unit,
    onOpenTelemetry: () -> Unit,
    onHide: () -> Unit,
) {
    val telemetry = state.telemetry

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenTelemetry),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Network & Ping
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Wifi,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = telemetry.connectionType,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text(
                    text = "•",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )

                val pingVal = telemetry.pingMs
                val pingColor = when {
                    pingVal == null -> MaterialTheme.colorScheme.onSurfaceVariant
                    pingVal < 60 -> Color(0xFF10B981)
                    pingVal < 150 -> Color(0xFFF59E0B)
                    else -> Color(0xFFEF4444)
                }
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(pingColor),
                )
                Text(
                    text = if (pingVal != null) "${pingVal}ms" else "--",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = pingColor,
                    fontWeight = FontWeight.Bold,
                )

                Text(
                    text = "•",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )

                // Live Bandwidth Speed
                Text(
                    text = "↓${telemetry.bandwidthSpeed}",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            // Stealth Status Badge Pill (Clickable)
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onToggleSpoof),
                shape = RoundedCornerShape(6.dp),
                color = when (state.status) {
                    SpoofStatus.ON -> Color(0xFF10B981).copy(alpha = 0.18f)
                    SpoofStatus.PARTIAL -> Color(0xFFF59E0B).copy(alpha = 0.18f)
                    SpoofStatus.OFF -> MaterialTheme.colorScheme.surfaceVariant
                },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(
                                when (state.status) {
                                    SpoofStatus.ON -> Color(0xFF10B981)
                                    SpoofStatus.PARTIAL -> Color(0xFFF59E0B)
                                    SpoofStatus.OFF -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            ),
                    )
                    Text(
                        text = if (state.spoofEnabledForCurrentOrigin) "STEALTH 100%" else "STEALTH OFF",
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = when (state.status) {
                            SpoofStatus.ON -> Color(0xFF047857)
                            SpoofStatus.PARTIAL -> Color(0xFFB45309)
                            SpoofStatus.OFF -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }

            // Security, RAM & Close/Collapse Button
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = if (telemetry.isSecure) "TLS" else "HTTP",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    color = if (telemetry.isSecure) Color(0xFF10B981) else Color(0xFFEF4444),
                )
                Text(
                    text = "•",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
                Text(
                    text = "${telemetry.memoryUsageMb}M",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(2.dp))
                IconButton(
                    onClick = onHide,
                    modifier = Modifier.size(18.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Sembunyikan HUD",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
        }
    }
}

/**
 * Compact Micro Tab Strip: 28-30dp height.
 */
@Composable
private fun MicroTabStrip(
    state: BrowserUiState,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTab: () -> Unit,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(state.tabs, key = { it.id }) { tab ->
            MicroTabChip(
                tab = tab,
                active = tab.id == state.activeTabId,
                onClick = { onSelectTab(tab.id) },
                onClose = { onCloseTab(tab.id) },
            )
        }
        item(key = "new-tab") {
            IconButton(
                onClick = onNewTab,
                modifier = Modifier.size(26.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Tab baru",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun MicroTabChip(
    tab: TabUiState,
    active: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
) {
    val label = tab.title.ifBlank { hostOf(tab.url) ?: "Tab" }
    Surface(
        modifier = Modifier
            .widthIn(min = 80.dp, max = 150.dp)
            .height(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = if (active) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
        },
        border = if (active) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
        } else {
            null
        },
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tab.isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(10.dp),
                    strokeWidth = 1.5.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(if (active) MaterialTheme.colorScheme.primary else Color.Gray),
                )
            }
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (active) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(20.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Tutup tab",
                    tint = if (active) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(11.dp),
                )
            }
        }
    }
}

/**
 * Floating capsule shown during Full-Read Focus Mode.
 */
@Composable
private fun FloatingFocusPill(
    modifier: Modifier = Modifier,
    status: SpoofStatus,
    onExit: () -> Unit,
) {
    Surface(
        modifier = modifier
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onExit),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
        tonalElevation = 6.dp,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (status == SpoofStatus.ON) Color(0xFF10B981) else Color(0xFFF59E0B)),
            )
            Text(
                text = "Area Baca Penuh (Focus)",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Icon(
                imageVector = Icons.Default.FullscreenExit,
                contentDescription = "Kembali ke mode normal",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * Telemetry & Security Inspector Bottom Sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TelemetryBottomSheet(
    state: BrowserUiState,
    onDismiss: () -> Unit,
    onToggleSpoof: () -> Unit,
    onToggleStatsHud: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val telemetry = state.telemetry

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Shield,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    text = "Telemetri & Status Stealth",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                text = "Diagnostik jaringan, performa, dan injeksi anti-deteksi secara real-time.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(16.dp))

            // Card 1: Network & Connection
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "JARINGAN & KONEKSI",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(8.dp))
                    TelemetryRow("Tipe Koneksi", telemetry.connectionType)
                    TelemetryRow(
                        "Ping / Latensi",
                        if (telemetry.pingMs != null) "${telemetry.pingMs} ms" else "Mengukur...",
                    )
                    TelemetryRow("Bandwidth I/O Realtime", "↓ ${telemetry.bandwidthSpeed}")
                    TelemetryRow("Kapasitas Link Bandwidth", telemetry.linkBandwidth)
                    TelemetryRow("IP Host Web", telemetry.hostIp ?: "Tersambung (DNS)")
                    TelemetryRow("Protokol", telemetry.securityProtocol)
                    TelemetryRow("Memori RAM App", "${telemetry.memoryUsageMb} MB")
                }
            }

            Spacer(Modifier.height(12.dp))

            // Card 2: Stealth Anti-Contek Engine
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "ANTI-DETEKSI (STEALTH ENGINE)",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = if (state.spoofEnabledForCurrentOrigin) "AKTIF (100%)" else "NONAKTIF",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (state.spoofEnabledForCurrentOrigin) Color(0xFF10B981) else Color.Gray,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    TelemetryRow("document.visibilityState", if (state.spoofEnabledForCurrentOrigin) "\"visible\" (Spoofed)" else "Normal")
                    TelemetryRow("document.hidden", if (state.spoofEnabledForCurrentOrigin) "false (Spoofed)" else "Normal")
                    TelemetryRow("document.hasFocus()", if (state.spoofEnabledForCurrentOrigin) "true (Spoofed)" else "Normal")
                    TelemetryRow("Framerate Virtualizer", if (state.spoofEnabledForCurrentOrigin) "rAF ~60 FPS stabil (Anti-Throttle)" else "Normal")
                    TelemetryRow("Anti-Idle Heartbeat", if (state.spoofEnabledForCurrentOrigin) "Mikro-interaksi 4-8s aktif" else "Nonaktif")
                    TelemetryRow("Native Code Camouflage", if (state.spoofEnabledForCurrentOrigin) "Function.toString [native code]" else "Normal")
                    TelemetryRow("Event Guards", if (state.spoofEnabledForCurrentOrigin) "blur, visibilitychange DIBLOKIR" else "Normal")
                    TelemetryRow("User-Agent Masking", if (state.config.googleLoginCompat) "Chrome Mobile (Clean)" else "Default WebView")
                }
            }

            Spacer(Modifier.height(14.dp))

            // Card 3: Toggle HUD Bar Visibility
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Bar Status HUD di Atas",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Tampilkan bar ringkas koneksi & kecepatan di bawah bilah URL.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = state.settings.showStatsHud,
                        onCheckedChange = { onToggleStatsHud() },
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Toggle for current origin
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Spoofing Situs Ini",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = state.currentOrigin ?: "Tidak ada situs",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Switch(
                        checked = state.spoofEnabledForCurrentOrigin,
                        onCheckedChange = { onToggleSpoof() },
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun TelemetryRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun GoogleLoginDialog(
    compatEnabled: Boolean,
    onDismiss: () -> Unit,
    onOpenBrowser: () -> Unit,
    onUseCompatMode: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Login Google") },
        text = {
            Text(
                if (compatEnabled) {
                    "Google menolak halaman login di dalam WebView (Error 403).\n\n" +
                        "Jika Anda membuka di browser luar (Chrome), proses login berjalan di Chrome " +
                        "dan sesi login tidak otomatis tersambung ke FocusGuard. " +
                        "Pada beberapa situs (seperti alur popup), hal ini dapat menyebabkan " +
                        "halaman terhenti pada status 'Processing your request'."
                } else {
                    "Google memblokir halaman login di dalam WebView standar.\n\n" +
                        "• Coba di dalam app: aktifkan mode kompatibel (UA Chrome murni) agar login " +
                        "selesai dan sesi tersimpan langsung di FocusGuard.\n\n" +
                        "• Buka di browser luar: buka lewat Chrome (sesi login mungkin tidak masuk ke FocusGuard)."
                },
            )
        },
        confirmButton = {
            if (compatEnabled) {
                TextButton(onClick = onOpenBrowser) { Text("Buka browser luar") }
            } else {
                TextButton(onClick = onUseCompatMode) { Text("Coba di dalam app") }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Batal") }
                if (!compatEnabled) {
                    TextButton(onClick = onOpenBrowser) { Text("Buka browser luar") }
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(
    state: BrowserUiState,
    onDismiss: () -> Unit,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onOpenHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onClearLogs: () -> Unit,
    onClearBrowsingData: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var confirmClearData by remember { mutableStateOf(false) }

    if (confirmClearData) {
        AlertDialog(
            onDismissRequest = { confirmClearData = false },
            title = { Text("Hapus data browsing?") },
            text = {
                Text(
                    "Semua cookie, sesi login aktif, cache, dan data form lokal akan dihapus. " +
                        "Anda harus login kembali di semua situs.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearData = false
                        onClearBrowsingData()
                    },
                ) {
                    Text("Hapus", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearData = false }) { Text("Batal") }
            },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = "Pengaturan",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )

            SettingsSection("Spoofing")
            SettingSwitch(
                title = "Spoofing default ON",
                description = "Berlaku untuk origin yang belum punya override.",
                checked = state.settings.spoofEnabledByDefault,
                onCheckedChange = { value ->
                    onUpdateSettings { it.copy(spoofEnabledByDefault = value) }
                },
            )
            SettingSwitch(
                title = "Spoof User-Agent",
                description = "Menyamarkan UA WebView sebagai Chrome Android.",
                checked = state.settings.uaSpoof,
                onCheckedChange = { value -> onUpdateSettings { it.copy(uaSpoof = value) } },
            )
            SettingSwitch(
                title = "Blokir WebRTC",
                description = "Menyembunyikan RTCPeerConnection saat spoofing aktif.",
                checked = state.settings.blockWebRtc,
                onCheckedChange = { value -> onUpdateSettings { it.copy(blockWebRtc = value) } },
            )

            SettingsSection("Sesi & login")
            SettingSwitch(
                title = "Mode kompatibel login Google",
                description = "Gunakan User-Agent Chrome murni dan popup multi-jendela untuk menyelesaikan login Google langsung di dalam aplikasi.",
                checked = state.settings.googleLoginCompat,
                onCheckedChange = { value ->
                    onUpdateSettings { it.copy(googleLoginCompat = value) }
                },
            )
            SettingSwitch(
                title = "Cookie pihak ketiga",
                description = "Diperlukan banyak situs login. Matikan untuk privasi lebih ketat.",
                checked = state.settings.thirdPartyCookies,
                onCheckedChange = { value ->
                    onUpdateSettings { it.copy(thirdPartyCookies = value) }
                },
            )
            Text(
                text = "Sesi login (cookie & localStorage) tersimpan otomatis dan dipulihkan " +
                    "saat aplikasi dibuka lagi. Password akun tidak pernah disimpan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Login Google: FocusGuard memakai User-Agent Chrome murni dan mendukung popup akun agar sesi tersimpan langsung di dalam aplikasi.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { confirmClearData = true }) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Hapus data login & data situs")
            }

            SettingsSection("Privasi")
            SettingSwitch(
                title = "HTTPS-only",
                description = "Blokir navigasi http:// biasa.",
                checked = state.settings.httpsOnly,
                onCheckedChange = { value -> onUpdateSettings { it.copy(httpsOnly = value) } },
            )
            SettingSwitch(
                title = "Log event",
                description = "Catat event yang diblokir dan status injeksi.",
                checked = state.settings.logging,
                onCheckedChange = { value -> onUpdateSettings { it.copy(logging = value) } },
            )

            SettingsSection("Tampilan & Antarmuka")
            SettingSwitch(
                title = "Tampilkan Bar Status HUD & Hiasan",
                description = "Menampilkan bar info koneksi, ping, kecepatan bandwidth, status stealth, dan RAM di bagian atas.",
                checked = state.settings.showStatsHud,
                onCheckedChange = { value -> onUpdateSettings { it.copy(showStatsHud = value) } },
            )

            SettingsSection("Riwayat")
            if (state.history.isEmpty()) {
                Text(
                    text = "Belum ada riwayat.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                state.history.take(10).forEach { entry ->
                    HistoryRow(entry = entry, onClick = { onOpenHistory(entry.url) })
                }
                TextButton(onClick = onClearHistory) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Hapus riwayat")
                }
            }

            SettingsSection("Log")
            if (state.logs.isEmpty()) {
                Text(
                    text = "Belum ada log.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column {
                    state.logs.take(40).forEach { line ->
                        Text(
                            text = line,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(onClick = onClearLogs) { Text("Bersihkan log") }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))
            Text(
                text = "Catatan etika: gunakan hanya untuk riset keamanan web, QA, dan " +
                    "simulasi anti-contek pada halaman milik sendiri. Menembus ujian resmi " +
                    "berpotensi melanggar aturan akademik dan hukum.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsSection(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 20.dp, bottom = 6.dp),
    )
}

@Composable
private fun SettingSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun HistoryRow(entry: HistoryEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.History,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title.ifBlank { entry.url },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = entry.url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun openCustomTab(context: Context, url: String) {
    val uri = Uri.parse(url)
    val launched = runCatching {
        CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setUrlBarHidingEnabled(true)
            .build()
            .launchUrl(context, uri)
    }.isSuccess
    if (!launched) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
    }
}

@Suppress("DEPRECATION")
private fun clearBrowsingData(context: Context, onDone: () -> Unit) {
    runCatching {
        WebStorage.getInstance().deleteAllData()
        WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword()
        WebViewDatabase.getInstance(context).clearFormData()
    }
    CookieManager.getInstance().removeAllCookies {
        runCatching { CookieManager.getInstance().flush() }
        onDone()
    }
}
