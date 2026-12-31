package com.nasrii0133.anla.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

enum class AppThemeMode(val storageValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromStorage(value: String?): AppThemeMode {
            return entries.firstOrNull { it.storageValue == value } ?: SYSTEM
        }
    }
}

data class PickerDisclosureState(
    val hasSeenPhotoPickerInfo: Boolean = false,
    val hasSeenFilePickerInfo: Boolean = false
)

private val Context.anlaSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "anla_app_settings"
)

class ThemePreferenceRepository internal constructor(
    private val dataStore: DataStore<Preferences>
) {

    val themeModeFlow: Flow<AppThemeMode> = dataStore.data
        .catch { error ->
            if (error is IOException) {
                emit(androidx.datastore.preferences.core.emptyPreferences())
            } else {
                throw error
            }
        }
        .map { prefs ->
            AppThemeMode.fromStorage(prefs[KEY_THEME_MODE])
        }

    val pickerDisclosureFlow: Flow<PickerDisclosureState> = dataStore.data
        .catch { error ->
            if (error is IOException) {
                emit(androidx.datastore.preferences.core.emptyPreferences())
            } else {
                throw error
            }
        }
        .map { prefs ->
            PickerDisclosureState(
                hasSeenPhotoPickerInfo = prefs[KEY_PHOTO_DISCLOSURE_SEEN] ?: false,
                hasSeenFilePickerInfo = prefs[KEY_FILE_DISCLOSURE_SEEN] ?: false
            )
        }

    suspend fun setThemeMode(mode: AppThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.storageValue
        }
    }

    suspend fun markPhotoPickerInfoSeen() {
        dataStore.edit { prefs ->
            prefs[KEY_PHOTO_DISCLOSURE_SEEN] = true
        }
    }

    suspend fun markFilePickerInfoSeen() {
        dataStore.edit { prefs ->
            prefs[KEY_FILE_DISCLOSURE_SEEN] = true
        }
    }

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("app_theme_mode")
        private val KEY_PHOTO_DISCLOSURE_SEEN = booleanPreferencesKey("picker_disclosure_photo_seen")
        private val KEY_FILE_DISCLOSURE_SEEN = booleanPreferencesKey("picker_disclosure_file_seen")

        fun create(context: Context): ThemePreferenceRepository {
            return ThemePreferenceRepository(context.applicationContext.anlaSettingsDataStore)
        }
    }
}
