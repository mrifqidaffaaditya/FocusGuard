package com.focusguard.browser.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.focusguard.browser.data.AppSettings
import com.focusguard.browser.data.BrowserSession
import com.focusguard.browser.data.HistoryEntry
import com.focusguard.browser.data.SettingsRepository
import com.focusguard.browser.spoof.SpoofConfig
import com.focusguard.browser.spoof.SpoofStatus
import com.focusguard.browser.telemetry.NetworkTelemetryManager
import com.focusguard.browser.telemetry.TelemetryState
import com.focusguard.browser.web.BrowserCommand
import com.focusguard.browser.web.DEFAULT_URL
import com.focusguard.browser.web.normalizeUrl
import com.focusguard.browser.web.originOf
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import javax.inject.Inject

data class TabUiState(
    val id: String,
    val url: String = DEFAULT_URL,
    val title: String = "",
    val isLoading: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val status: SpoofStatus = SpoofStatus.OFF,
)

data class BrowserUiState(
    val tabs: List<TabUiState> = emptyList(),
    val activeTabId: String = "",
    val inputUrl: String = DEFAULT_URL,
    val settings: AppSettings = AppSettings(),
    val originOverrides: Map<String, Boolean> = emptyMap(),
    val history: List<HistoryEntry> = emptyList(),
    val config: SpoofConfig = SpoofConfig(),
    val logs: List<String> = emptyList(),
    val isLoaded: Boolean = false,
    val showSettings: Boolean = false,
    val isFocusMode: Boolean = false,
    val showTabStrip: Boolean = false,
    val showTelemetrySheet: Boolean = false,
    val telemetry: TelemetryState = TelemetryState(),
    val pendingGoogleAuthUrl: String? = null,
    val errorMessage: String? = null,
) {
    val activeTab: TabUiState?
        get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()

    val currentUrl: String get() = activeTab?.url.orEmpty()
    val currentOrigin: String? get() = originOf(currentUrl)
    val canGoBack: Boolean get() = activeTab?.canGoBack == true
    val canGoForward: Boolean get() = activeTab?.canGoForward == true
    val isLoading: Boolean get() = activeTab?.isLoading == true
    val status: SpoofStatus get() = activeTab?.status ?: SpoofStatus.OFF

    val spoofEnabledForCurrentOrigin: Boolean
        get() = currentOrigin?.let { origin ->
            originOverrides[origin] ?: settings.spoofEnabledByDefault
        } ?: settings.spoofEnabledByDefault
}

@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val repository: SettingsRepository,
    private val telemetryManager: NetworkTelemetryManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState = _uiState.asStateFlow()

    private val _commands = MutableSharedFlow<BrowserCommand>(extraBufferCapacity = 32)
    val commands = _commands.asSharedFlow()

    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    private var persistJob: Job? = null

    init {
        viewModelScope.launch {
            combine(
                repository.settings,
                repository.originOverrides,
                repository.history,
                repository.session,
            ) { settings, origins, history, session ->
                RepoSnapshot(settings, origins, history, session)
            }.collect { snapshot ->
                applyRepositoryState(snapshot)
            }
        }

        viewModelScope.launch {
            while (isActive) {
                updateTelemetry()
                delay(4000L)
            }
        }
    }

    fun onUrlInputChanged(value: String) {
        _uiState.update { it.copy(inputUrl = value) }
    }

    fun submitUrl() {
        val state = _uiState.value
        val tabId = state.activeTab?.id ?: return
        val normalized = normalizeUrl(state.inputUrl)
        if (normalized.isBlank()) return
        updateTab(tabId) { it.copy(url = normalized, isLoading = true) }
        _uiState.update { it.copy(inputUrl = normalized, errorMessage = null) }
        _commands.tryEmit(BrowserCommand.Load(tabId, normalized))
    }

    fun newTab(url: String = DEFAULT_URL) {
        val state = _uiState.value
        if (state.tabs.size >= MAX_TABS) {
            onError(state.activeTab?.id, "Maksimal $MAX_TABS tab. Tutup satu tab dulu.")
            return
        }
        val normalized = normalizeUrl(url).ifBlank { DEFAULT_URL }
        val tab = TabUiState(id = newTabId(), url = normalized)
        _uiState.update {
            it.copy(
                tabs = it.tabs + tab,
                activeTabId = tab.id,
                inputUrl = normalized,
                errorMessage = null,
            )
        }
        persistSession()
        viewModelScope.launch { updateTelemetry() }
    }

    fun openUrlInNewTab(url: String) {
        newTab(url)
    }

    fun selectTab(tabId: String) {
        val tab = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        _uiState.update {
            it.copy(activeTabId = tabId, inputUrl = tab.url, errorMessage = null)
        }
        persistSession()
        viewModelScope.launch { updateTelemetry() }
    }

    fun closeTab(tabId: String) {
        val state = _uiState.value
        val index = state.tabs.indexOfFirst { it.id == tabId }
        if (index < 0) return
        val remaining = state.tabs.filterNot { it.id == tabId }
        if (remaining.isEmpty()) {
            val fresh = TabUiState(id = newTabId(), url = state.settings.lastUrl)
            _uiState.update {
                it.copy(tabs = listOf(fresh), activeTabId = fresh.id, inputUrl = fresh.url)
            }
        } else {
            val nextActive = when {
                state.activeTabId != tabId -> state.activeTabId
                index > 0 -> remaining[(index - 1).coerceAtMost(remaining.lastIndex)].id
                else -> remaining.first().id
            }
            val active = remaining.first { it.id == nextActive }
            _uiState.update {
                it.copy(
                    tabs = remaining,
                    activeTabId = nextActive,
                    inputUrl = active.url,
                )
            }
        }
        persistSession()
        viewModelScope.launch { updateTelemetry() }
    }

    fun goBack() {
        _uiState.value.activeTab?.let { _commands.tryEmit(BrowserCommand.Back(it.id)) }
    }

    fun goForward() {
        _uiState.value.activeTab?.let { _commands.tryEmit(BrowserCommand.Forward(it.id)) }
    }

    fun reload() {
        _uiState.value.activeTab?.let { _commands.tryEmit(BrowserCommand.Reload(it.id)) }
    }

    fun toggleSpoofForCurrentOrigin() {
        val state = _uiState.value
        val origin = state.currentOrigin ?: return
        val enabled = !state.spoofEnabledForCurrentOrigin
        val tabId = state.activeTab?.id
        if (tabId != null) {
            updateTab(tabId) {
                it.copy(status = if (enabled) SpoofStatus.ON else SpoofStatus.OFF)
            }
            _commands.tryEmit(BrowserCommand.SetSpoofEnabled(tabId, enabled))
        }
        viewModelScope.launch {
            repository.setOriginEnabled(origin, enabled)
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            repository.updateSettings(transform)
        }
    }

    fun openHistory(url: String) {
        val normalized = normalizeUrl(url)
        val tabId = _uiState.value.activeTab?.id ?: return
        updateTab(tabId) { it.copy(url = normalized, isLoading = true) }
        _uiState.update {
            it.copy(inputUrl = normalized, showSettings = false, errorMessage = null)
        }
        _commands.tryEmit(BrowserCommand.Load(tabId, normalized))
        persistSession()
        viewModelScope.launch { updateTelemetry() }
    }

    fun clearHistory() {
        viewModelScope.launch { repository.clearHistory() }
    }

    fun clearBrowsingData() {
        _commands.tryEmit(BrowserCommand.ClearBrowsingData)
        onLog("Menghapus cookie, localStorage, dan data situs.")
        _uiState.update {
            it.copy(errorMessage = "Data login dan data situs sudah dihapus.")
        }
    }

    fun showSettings() {
        _uiState.update { it.copy(showSettings = true) }
    }

    fun hideSettings() {
        _uiState.update { it.copy(showSettings = false) }
    }

    fun toggleFocusMode() {
        _uiState.update { it.copy(isFocusMode = !it.isFocusMode) }
    }

    fun setFocusMode(enabled: Boolean) {
        _uiState.update { it.copy(isFocusMode = enabled) }
    }

    fun toggleTabStrip() {
        _uiState.update { it.copy(showTabStrip = !it.showTabStrip) }
    }

    fun toggleTelemetrySheet() {
        _uiState.update { it.copy(showTelemetrySheet = !it.showTelemetrySheet) }
    }

    fun hideTelemetrySheet() {
        _uiState.update { it.copy(showTelemetrySheet = false) }
    }

    fun toggleStatsHud() {
        val next = !_uiState.value.settings.showStatsHud
        setStatsHudVisible(next)
    }

    fun setStatsHudVisible(visible: Boolean) {
        _uiState.update { current ->
            current.copy(settings = current.settings.copy(showStatsHud = visible))
        }
        viewModelScope.launch {
            repository.updateSettings { it.copy(showStatsHud = visible) }
        }
    }

    private suspend fun updateTelemetry() {
        val current = _uiState.value.currentUrl
        val connType = telemetryManager.getConnectionType()
        val ping = telemetryManager.measurePing(current)
        val ip = telemetryManager.resolveHostIp(current)
        val speed = telemetryManager.measureBandwidthSpeed()
        val link = telemetryManager.getLinkBandwidth()
        val isHttps = current.startsWith("https://", ignoreCase = true)
        val mem = telemetryManager.getMemoryMb()
        _uiState.update { state ->
            state.copy(
                telemetry = TelemetryState(
                    connectionType = connType,
                    pingMs = ping,
                    bandwidthSpeed = speed,
                    linkBandwidth = link,
                    hostIp = ip,
                    isSecure = isHttps,
                    securityProtocol = if (isHttps) "TLS 1.3 / HTTPS" else "Insecure HTTP",
                    memoryUsageMb = mem,
                ),
            )
        }
    }

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList()) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun onGoogleLoginDetected(url: String) {
        _uiState.update { it.copy(pendingGoogleAuthUrl = url) }
    }

    fun dismissGoogleAuth() {
        _uiState.update { it.copy(pendingGoogleAuthUrl = null) }
    }

    /**
     * Persists the opt-in Google login compatibility mode. The screen applies the
     * UA to the live tabs immediately through [com.focusguard.browser.web.TabManager].
     */
    fun enableGoogleLoginCompat() {
        _uiState.update { it.copy(pendingGoogleAuthUrl = null) }
        viewModelScope.launch {
            repository.updateSettings { it.copy(googleLoginCompat = true) }
        }
    }

    fun onUrlChanged(tabId: String, url: String) {
        updateTab(tabId) { it.copy(url = url) }
        _uiState.update { current ->
            if (current.activeTab?.id == tabId) {
                current.copy(inputUrl = url)
            } else {
                current
            }
        }
        persistSession()
        viewModelScope.launch { updateTelemetry() }
    }

    fun onNavigationState(tabId: String, canGoBack: Boolean, canGoForward: Boolean) {
        updateTab(tabId) {
            it.copy(canGoBack = canGoBack, canGoForward = canGoForward)
        }
    }

    fun onTitleChanged(tabId: String, title: String) {
        if (title.isBlank()) return
        updateTab(tabId) { it.copy(title = title) }
    }

    fun onLoading(tabId: String, isLoading: Boolean) {
        updateTab(tabId) { it.copy(isLoading = isLoading) }
    }

    fun onPageFinished(tabId: String, url: String, title: String) {
        updateTab(tabId) { it.copy(url = url, title = title, isLoading = false) }
        if (url.startsWith("http://") || url.startsWith("https://")) {
            viewModelScope.launch { repository.recordVisit(url, title) }
        }
        persistSession()
        viewModelScope.launch { updateTelemetry() }
    }

    fun onStatusChanged(tabId: String, status: SpoofStatus) {
        updateTab(tabId) { it.copy(status = status) }
    }

    fun onLog(message: String) {
        val time = LocalTime.now().format(timeFormatter)
        _uiState.update {
            it.copy(logs = (listOf("$time  $message") + it.logs).take(MAX_LOG_LINES))
        }
    }

    fun onError(tabId: String?, message: String) {
        onLog("ERROR  $message")
        _uiState.update { it.copy(errorMessage = message) }
    }

    private fun updateTab(tabId: String, transform: (TabUiState) -> TabUiState) {
        _uiState.update { state ->
            if (state.tabs.none { it.id == tabId }) {
                state
            } else {
                state.copy(
                    tabs = state.tabs.map { tab ->
                        if (tab.id == tabId) transform(tab) else tab
                    },
                )
            }
        }
    }

    private fun applyRepositoryState(snapshot: RepoSnapshot) {
        _uiState.update { current ->
            val config = buildConfig(snapshot.settings, snapshot.origins)
            val restoring = current.tabs.isEmpty()
            val initializedTabs = if (restoring) {
                restoreTabs(snapshot.settings, snapshot.session)
            } else {
                current.tabs
            }
            val activeId = when {
                !restoring && initializedTabs.any { it.id == current.activeTabId } ->
                    current.activeTabId
                restoring -> {
                    val index = snapshot.session.activeIndex
                        .coerceIn(0, initializedTabs.lastIndex)
                    initializedTabs[index].id
                }
                else -> initializedTabs.first().id
            }
            val active = initializedTabs.first { it.id == activeId }
            current.copy(
                tabs = initializedTabs,
                activeTabId = activeId,
                settings = snapshot.settings,
                originOverrides = snapshot.origins,
                history = snapshot.history,
                config = config,
                isLoaded = true,
                inputUrl = if (restoring) active.url else current.inputUrl,
            )
        }
    }

    private fun restoreTabs(settings: AppSettings, session: BrowserSession): List<TabUiState> {
        val urls = session.urls
            .map { normalizeUrl(it) }
            .filter { it.isNotBlank() }
            .take(MAX_TABS)
            .ifEmpty { listOf(settings.lastUrl.ifBlank { DEFAULT_URL }) }
        return urls.map { url -> TabUiState(id = newTabId(), url = url) }
    }

    private fun buildConfig(
        settings: AppSettings,
        origins: Map<String, Boolean>,
    ): SpoofConfig = SpoofConfig(
        enabledByDefault = settings.spoofEnabledByDefault,
        enabledOrigins = origins.filterValues { it }.keys,
        disabledOrigins = origins.filterValues { !it }.keys,
        uaSpoof = settings.uaSpoof || settings.googleLoginCompat,
        uaString = SpoofConfig.DEFAULT_UA,
        blockWebRtc = settings.blockWebRtc,
        logging = settings.logging,
        googleLoginCompat = settings.googleLoginCompat,
    )

    private fun persistSession() {
        persistJob?.cancel()
        persistJob = viewModelScope.launch {
            delay(SESSION_SAVE_DELAY_MS)
            val state = _uiState.value
            if (state.tabs.isEmpty()) return@launch
            val urls = state.tabs.map { tab -> tab.url.ifBlank { DEFAULT_URL } }
            val activeIndex = state.tabs
                .indexOfFirst { it.id == state.activeTabId }
                .coerceAtLeast(0)
            repository.saveSession(urls, activeIndex)
        }
    }

    private fun newTabId(): String = "tab-${UUID.randomUUID().toString().take(8)}"

    private data class RepoSnapshot(
        val settings: AppSettings,
        val origins: Map<String, Boolean>,
        val history: List<HistoryEntry>,
        val session: BrowserSession,
    )

    private companion object {
        const val MAX_LOG_LINES = 200
        const val MAX_TABS = 8
        const val SESSION_SAVE_DELAY_MS = 400L
    }
}
