package com.focusguard.browser.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.focusguard.browser.data.AppSettings
import com.focusguard.browser.data.HistoryEntry
import com.focusguard.browser.data.SettingsRepository
import com.focusguard.browser.spoof.SpoofConfig
import com.focusguard.browser.spoof.SpoofStatus
import com.focusguard.browser.web.BrowserCommand
import com.focusguard.browser.web.normalizeUrl
import com.focusguard.browser.web.originOf
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject

data class BrowserUiState(
    val inputUrl: String = DEFAULT_URL,
    val currentUrl: String = "",
    val currentOrigin: String? = null,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isLoading: Boolean = false,
    val status: SpoofStatus = SpoofStatus.OFF,
    val spoofEnabledForCurrentOrigin: Boolean = true,
    val settings: AppSettings = AppSettings(),
    val originOverrides: Map<String, Boolean> = emptyMap(),
    val history: List<HistoryEntry> = emptyList(),
    val config: SpoofConfig = SpoofConfig(),
    val logs: List<String> = emptyList(),
    val isLoaded: Boolean = false,
    val showSettings: Boolean = false,
    val errorMessage: String? = null,
)

@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val repository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState = _uiState.asStateFlow()

    private val _commands = MutableSharedFlow<BrowserCommand>(extraBufferCapacity = 16)
    val commands = _commands.asSharedFlow()

    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    init {
        viewModelScope.launch {
            combine(
                repository.settings,
                repository.originOverrides,
                repository.history,
            ) { settings, origins, history ->
                Triple(settings, origins, history)
            }.collect { (settings, origins, history) ->
                applyRepositoryState(settings, origins, history)
            }
        }
    }

    fun onUrlInputChanged(value: String) {
        _uiState.update { it.copy(inputUrl = value) }
    }

    fun submitUrl() {
        val normalized = normalizeUrl(_uiState.value.inputUrl)
        if (normalized.isBlank()) return
        _uiState.update {
            it.copy(inputUrl = normalized, currentUrl = normalized, errorMessage = null)
        }
        _commands.tryEmit(BrowserCommand.Load(normalized))
    }

    fun goBack() {
        _commands.tryEmit(BrowserCommand.Back)
    }

    fun goForward() {
        _commands.tryEmit(BrowserCommand.Forward)
    }

    fun reload() {
        _commands.tryEmit(BrowserCommand.Reload)
    }

    fun toggleSpoofForCurrentOrigin() {
        val state = _uiState.value
        val origin = state.currentOrigin ?: return
        val enabled = !state.spoofEnabledForCurrentOrigin
        _uiState.update {
            it.copy(
                spoofEnabledForCurrentOrigin = enabled,
                status = if (enabled) SpoofStatus.ON else SpoofStatus.OFF,
            )
        }
        _commands.tryEmit(BrowserCommand.SetSpoofEnabled(enabled))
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
        _uiState.update {
            it.copy(inputUrl = normalized, showSettings = false, errorMessage = null)
        }
        _commands.tryEmit(BrowserCommand.Load(normalized))
    }

    fun clearHistory() {
        viewModelScope.launch { repository.clearHistory() }
    }

    fun showSettings() {
        _uiState.update { it.copy(showSettings = true) }
    }

    fun hideSettings() {
        _uiState.update { it.copy(showSettings = false) }
    }

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList()) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun onUrlChanged(url: String) {
        val origin = originOf(url)
        _uiState.update { current ->
            val enabled = origin?.let { originKey ->
                current.originOverrides[originKey] ?: current.settings.spoofEnabledByDefault
            } ?: false
            current.copy(
                currentUrl = url,
                inputUrl = url,
                currentOrigin = origin,
                spoofEnabledForCurrentOrigin = enabled,
                status = if (enabled) current.status else SpoofStatus.OFF,
            )
        }
    }

    fun onNavigationState(canGoBack: Boolean, canGoForward: Boolean) {
        _uiState.update {
            it.copy(canGoBack = canGoBack, canGoForward = canGoForward)
        }
    }

    fun onLoading(isLoading: Boolean) {
        _uiState.update { it.copy(isLoading = isLoading) }
    }

    fun onPageFinished(url: String, title: String) {
        if (url.startsWith("http://") || url.startsWith("https://")) {
            viewModelScope.launch { repository.recordVisit(url, title) }
        }
    }

    fun onStatusChanged(status: SpoofStatus) {
        _uiState.update { it.copy(status = status) }
    }

    fun onLog(message: String) {
        val time = LocalTime.now().format(timeFormatter)
        _uiState.update {
            it.copy(logs = (listOf("$time  $message") + it.logs).take(MAX_LOG_LINES))
        }
    }

    fun onError(message: String) {
        onLog("ERROR  $message")
        _uiState.update { it.copy(errorMessage = message) }
    }

    private fun applyRepositoryState(
        settings: AppSettings,
        origins: Map<String, Boolean>,
        history: List<HistoryEntry>,
    ) {
        _uiState.update { current ->
            val config = buildConfig(settings, origins)
            val enabled = current.currentOrigin?.let { origin ->
                origins[origin] ?: settings.spoofEnabledByDefault
            } ?: settings.spoofEnabledByDefault
            current.copy(
                settings = settings,
                originOverrides = origins,
                history = history,
                config = config,
                isLoaded = true,
                inputUrl = if (current.currentUrl.isBlank()) settings.lastUrl else current.inputUrl,
                spoofEnabledForCurrentOrigin = enabled,
                status = if (current.currentOrigin != null && !enabled) {
                    SpoofStatus.OFF
                } else {
                    current.status
                },
            )
        }
    }

    private fun buildConfig(
        settings: AppSettings,
        origins: Map<String, Boolean>,
    ): SpoofConfig = SpoofConfig(
        enabledByDefault = settings.spoofEnabledByDefault,
        enabledOrigins = origins.filterValues { it }.keys,
        disabledOrigins = origins.filterValues { !it }.keys,
        uaSpoof = settings.uaSpoof,
        uaString = SpoofConfig.DEFAULT_UA,
        blockWebRtc = settings.blockWebRtc,
        logging = settings.logging,
    )

    private companion object {
        const val MAX_LOG_LINES = 200
    }
}

const val DEFAULT_URL = "https://example.com"
