package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.mobileCareDataStore by preferencesDataStore(name = "mobile_care_prefs")

data class LocalSettings(
    val language: String = "bn",
    val networkEndpoint: String = UserPreferences.DEFAULT_PROBE_URL,
    val largeFileThresholdMb: Int = UserPreferences.DEFAULT_LARGE_FILE_MB,
    val oldFileThresholdDays: Int = UserPreferences.DEFAULT_OLD_FILE_DAYS
)

class PreferencesStore(private val context: Context) {
    private val langKey = stringPreferencesKey("language")
    private val endpointKey = stringPreferencesKey("network_endpoint")
    private val largeMbKey = intPreferencesKey("large_file_mb")
    private val oldDaysKey = intPreferencesKey("old_file_days")

    val settingsFlow: Flow<LocalSettings> = context.mobileCareDataStore.data.map { prefs ->
        LocalSettings(
            language = prefs[langKey] ?: "bn",
            networkEndpoint = prefs[endpointKey] ?: UserPreferences.DEFAULT_PROBE_URL,
            largeFileThresholdMb = prefs[largeMbKey] ?: UserPreferences.DEFAULT_LARGE_FILE_MB,
            oldFileThresholdDays = prefs[oldDaysKey] ?: UserPreferences.DEFAULT_OLD_FILE_DAYS
        )
    }

    suspend fun save(settings: LocalSettings) {
        context.mobileCareDataStore.edit { prefs ->
            prefs[langKey] = if (settings.language == "en") "en" else "bn"
            prefs[endpointKey] = settings.networkEndpoint.ifBlank { UserPreferences.DEFAULT_PROBE_URL }
            prefs[largeMbKey] = settings.largeFileThresholdMb.coerceIn(1, 5000)
            prefs[oldDaysKey] = settings.oldFileThresholdDays.coerceIn(1, 3650)
        }
    }
}
