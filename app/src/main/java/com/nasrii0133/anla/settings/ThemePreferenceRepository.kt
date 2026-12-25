package com.nasrii0133.anla.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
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

    suspend fun setThemeMode(mode: AppThemeMode) {
        dataStore.edit { prefs ->
            prefs[KEY_THEME_MODE] = mode.storageValue
        }
    }

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("app_theme_mode")

        fun create(context: Context): ThemePreferenceRepository {
            return ThemePreferenceRepository(context.applicationContext.anlaSettingsDataStore)
        }
    }
}
