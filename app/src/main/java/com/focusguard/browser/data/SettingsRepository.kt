package com.focusguard.browser.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val settings: Flow<AppSettings> = dataStore.data.map { prefs ->
        decode(prefs[Keys.SETTINGS], AppSettings())
    }

    val originOverrides: Flow<Map<String, Boolean>> = dataStore.data.map { prefs ->
        decode(prefs[Keys.ORIGINS], emptyMap())
    }

    val history: Flow<List<HistoryEntry>> = dataStore.data.map { prefs ->
        decode(prefs[Keys.HISTORY], emptyList())
    }

    val session: Flow<BrowserSession> = dataStore.data.map { prefs ->
        decode(prefs[Keys.SESSION], BrowserSession())
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { prefs ->
            val current = decode(prefs[Keys.SETTINGS], AppSettings())
            prefs[Keys.SETTINGS] = json.encodeToString(AppSettings.serializer(), transform(current))
        }
    }

    suspend fun setOriginEnabled(origin: String, enabled: Boolean) {
        dataStore.edit { prefs ->
            val current = decode<Map<String, Boolean>>(prefs[Keys.ORIGINS], emptyMap())
            val next = current.toMutableMap().apply { this[origin] = enabled }
            prefs[Keys.ORIGINS] = json.encodeToString(
                MapSerializer(String.serializer(), Boolean.serializer()),
                next,
            )
        }
    }

    suspend fun recordVisit(url: String, title: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        dataStore.edit { prefs ->
            val current = decode<List<HistoryEntry>>(prefs[Keys.HISTORY], emptyList())
            val entry = HistoryEntry(
                url = url,
                title = title.ifBlank { url },
                visitedAt = System.currentTimeMillis(),
            )
            val next = (listOf(entry) + current.filterNot { it.url == url }).take(MAX_HISTORY)
            prefs[Keys.HISTORY] = json.encodeToString(ListSerializer(HistoryEntry.serializer()), next)

            val settings = decode(prefs[Keys.SETTINGS], AppSettings())
            prefs[Keys.SETTINGS] = json.encodeToString(
                AppSettings.serializer(),
                settings.copy(lastUrl = url),
            )
        }
    }

    suspend fun clearHistory() {
        dataStore.edit { prefs ->
            prefs[Keys.HISTORY] = json.encodeToString(ListSerializer(HistoryEntry.serializer()), emptyList())
        }
    }

    suspend fun saveSession(urls: List<String>, activeIndex: Int) {
        dataStore.edit { prefs ->
            val session = BrowserSession(
                urls = urls.filter { it.isNotBlank() }.take(MAX_TABS),
                activeIndex = activeIndex.coerceAtLeast(0),
            )
            prefs[Keys.SESSION] = json.encodeToString(BrowserSession.serializer(), session)
        }
    }

    private inline fun <reified T> decode(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { json.decodeFromString<T>(raw) }.getOrDefault(fallback)
    }

    private object Keys {
        val SETTINGS = stringPreferencesKey("settings_json")
        val ORIGINS = stringPreferencesKey("origin_overrides_json")
        val HISTORY = stringPreferencesKey("history_json")
        val SESSION = stringPreferencesKey("browser_session_json")
    }

    private companion object {
        const val MAX_HISTORY = 30
        const val MAX_TABS = 8
    }
}
