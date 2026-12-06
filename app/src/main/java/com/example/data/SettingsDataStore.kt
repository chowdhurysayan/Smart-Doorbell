package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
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
    }

    val settingsFlow: Flow<DoorbellSettings> = context.applicationContext.doorbellDataStore.data
        .catch { error ->
            if (error is IOException) {
                emit(emptyPreferences())
            } else {
                throw error
            }
        }
        .map { prefs ->
            DoorbellSettings(
                baseUrl = prefs[Keys.BASE_URL]?.takeIf { it.isNotBlank() }
                    ?: DoorbellSettings.DEFAULT_BASE_URL,
                doorId = prefs[Keys.DOOR_ID]?.takeIf { it.isNotBlank() }
                    ?: DoorbellSettings.DEFAULT_DOOR_ID
            )
        }

    suspend fun saveSettings(baseUrl: String, doorId: String) {
        val normalizedUrl = baseUrl.trim()
        val normalizedDoorId = doorId.trim()
        context.applicationContext.doorbellDataStore.edit { prefs ->
            prefs[Keys.BASE_URL] = normalizedUrl
            prefs[Keys.DOOR_ID] = normalizedDoorId
        }
    }
}
