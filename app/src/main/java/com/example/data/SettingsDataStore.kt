package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.doorbellDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "doorbell_settings"
)

class SettingsDataStore(private val context: Context) {

    private object Keys {
        val BASE_URL = stringPreferencesKey("github_pages_base_url")
        val DOOR_ID = stringPreferencesKey("door_id")
        val DARK_THEME = booleanPreferencesKey("dark_theme_enabled")
        val BACKGROUND_ALERTS = booleanPreferencesKey("background_alerts_enabled")
        fun readMessageIds(doorId: String): Preferences.Key<Set<String>> {
            val safe = doorId.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "").ifEmpty { "front-door" }
            return stringSetPreferencesKey("read_msg_ids_$safe")
        }
    }

    private val dataFlow: Flow<Preferences> = context.applicationContext.doorbellDataStore.data
        .catch { error ->
            if (error is IOException) {
                emit(emptyPreferences())
            } else {
                throw error
            }
        }

    val settingsFlow: Flow<DoorbellSettings> = dataFlow.map { prefs ->
        DoorbellSettings(
            baseUrl = prefs[Keys.BASE_URL]?.takeIf { it.isNotBlank() }
                ?: DoorbellSettings.DEFAULT_BASE_URL,
            doorId = prefs[Keys.DOOR_ID]?.takeIf { it.isNotBlank() }
                ?: DoorbellSettings.DEFAULT_DOOR_ID
        )
    }

    /** Null means follow system default until the user toggles Daylight/Night mode. */
    val darkThemeFlow: Flow<Boolean?> = dataFlow.map { prefs ->
        prefs[Keys.DARK_THEME]
    }

    val backgroundAlertsEnabledFlow: Flow<Boolean> = dataFlow.map { prefs ->
        prefs[Keys.BACKGROUND_ALERTS] ?: true
    }

    fun readMessageIdsFlow(doorId: String): Flow<Set<String>> = dataFlow.map { prefs ->
        prefs[Keys.readMessageIds(doorId)].orEmpty()
    }

    suspend fun saveSettings(baseUrl: String, doorId: String) {
        val normalizedUrl = baseUrl.trim()
        val normalizedDoorId = doorId.trim()
        context.applicationContext.doorbellDataStore.edit { prefs ->
            prefs[Keys.BASE_URL] = normalizedUrl
            prefs[Keys.DOOR_ID] = normalizedDoorId
        }
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.applicationContext.doorbellDataStore.edit { prefs ->
            prefs[Keys.DARK_THEME] = enabled
        }
    }

    suspend fun setBackgroundAlertsEnabled(enabled: Boolean) {
        context.applicationContext.doorbellDataStore.edit { prefs ->
            prefs[Keys.BACKGROUND_ALERTS] = enabled
        }
    }

    suspend fun markMessagesRead(doorId: String, messageIds: Collection<String>) {
        if (messageIds.isEmpty()) return
        val key = Keys.readMessageIds(doorId)
        context.applicationContext.doorbellDataStore.edit { prefs ->
            val current = prefs[key].orEmpty()
            val merged = (current + messageIds.filter { it.isNotBlank() }).toList()
            val trimmed = if (merged.size > MAX_TRACKED_READ_IDS) {
                merged.takeLast(MAX_TRACKED_READ_IDS).toSet()
            } else {
                merged.toSet()
            }
            prefs[key] = trimmed
        }
    }

    private companion object {
        const val MAX_TRACKED_READ_IDS = 500
    }
}
