package com.focusguard.browser.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebViewDatabase
import androidx.activity.compose.BackHandler
import androidx.browser.customtabs.CustomTabsIntent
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import com.focusguard.browser.web.BrowserCommand
import com.focusguard.browser.web.BrowserEvent
import com.focusguard.browser.web.TabManager
import com.focusguard.browser.web.hostOf

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusGuardScreen(viewModel: BrowserViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    val onEvent: (BrowserEvent) -> Unit = remember(viewModel) {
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
                is BrowserEvent.Log -> viewModel.onLog(event.message)
                is BrowserEvent.Error -> viewModel.onError(event.tabId, event.message)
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
            tabManager.destroy()
        }
    }

    LaunchedEffect(tabManager) {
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

    BackHandler(enabled = state.showSettings || state.canGoBack) {
        if (state.showSettings) {
            viewModel.hideSettings()
        } else {
            viewModel.goBack()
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
            BrowserToolbar(
                state = state,
                onUrlChange = viewModel::onUrlInputChanged,
                onSubmit = viewModel::submitUrl,
                onBack = viewModel::goBack,
                onForward = viewModel::goForward,
                onReload = viewModel::reload,
                onToggleSpoof = viewModel::toggleSpoofForCurrentOrigin,
                onSettings = viewModel::showSettings,
            )

            TabStrip(
                state = state,
                onSelectTab = viewModel::selectTab,
                onCloseTab = viewModel::closeTab,
                onNewTab = { viewModel.newTab() },
            )

            if (state.isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                val active = state.activeTab
                if (active != null) {
                    key(active.id) {
                        AndroidView(
                            factory = { tabManager.ensureTab(active.id).webView },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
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
}

@Composable
private fun BrowserToolbar(
    state: BrowserUiState,
    onUrlChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    onToggleSpoof: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, enabled = state.canGoBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Kembali")
            }
            IconButton(onClick = onForward, enabled = state.canGoForward) {
                Icon(Icons.Default.ArrowForward, contentDescription = "Maju")
            }
            IconButton(onClick = onReload) {
                Icon(Icons.Default.Refresh, contentDescription = "Muat ulang")
            }
            OutlinedTextField(
                value = state.inputUrl,
                onValueChange = onUrlChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium,
                placeholder = { Text("https://contoh.com") },
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { onSubmit() }),
                trailingIcon = {
                    IconButton(onClick = onSubmit) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "Buka URL")
                    }
                },
            )
            IconButton(onClick = onSettings) {
                Icon(Icons.Default.Settings, contentDescription = "Pengaturan")
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 4.dp),
        ) {
            StatusBadge(status = state.status, onClick = onToggleSpoof)
            Text(
                text = state.currentOrigin ?: "Belum ada origin",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (state.spoofEnabledForCurrentOrigin) "site: ON" else "site: OFF",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TabStrip(
    state: BrowserUiState,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNewTab: () -> Unit,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(state.tabs, key = { it.id }) { tab ->
            TabChip(
                tab = tab,
                active = tab.id == state.activeTabId,
                onClick = { onSelectTab(tab.id) },
                onClose = { onCloseTab(tab.id) },
            )
        }
        item(key = "new-tab") {
            IconButton(onClick = onNewTab) {
                Icon(Icons.Default.Add, contentDescription = "Tab baru")
            }
        }
    }
}

@Composable
private fun TabChip(
    tab: TabUiState,
    active: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
) {
    val label = tab.title.ifBlank { hostOf(tab.url) ?: "Tab baru" }
    Surface(
        modifier = Modifier
            .widthIn(min = 96.dp, max = 190.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (active) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        contentColor = if (active) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tab.isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Language,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(26.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Tutup tab",
                    modifier = Modifier.size(14.dp),
                )
            }
        }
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

@Composable
private fun StatusBadge(status: SpoofStatus, onClick: () -> Unit) {
    val label: String
    val container: Color
    val content: Color
    when (status) {
        SpoofStatus.ON -> {
            label = "SPOOF: ON"
            container = Color(0xFFD1FAE5)
            content = Color(0xFF065F46)
        }

        SpoofStatus.OFF -> {
            label = "SPOOF: OFF"
            container = MaterialTheme.colorScheme.surfaceVariant
            content = MaterialTheme.colorScheme.onSurfaceVariant
        }

        SpoofStatus.PARTIAL -> {
            label = "SPOOF: PARTIAL"
            container = Color(0xFFFEF3C7)
            content = Color(0xFF92400E)
        }
    }

    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = container,
        contentColor = content,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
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
            title = { Text("Hapus data login?") },
            text = {
                Text(
                    "Cookie, localStorage, dan data situs untuk semua tab akan dihapus. " +
                        "Kamu perlu login ulang di situs yang membutuhkan akun.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearData = false
                        onClearBrowsingData()
                    },
                ) { Text("Hapus") }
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
        ) {
            Text("Pengaturan", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Alat riset & simulasi. Tidak dirancang untuk menembus ujian resmi " +
                    "atau lockdown browser native.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
