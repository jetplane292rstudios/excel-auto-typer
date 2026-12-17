package com.exceltyper.autotyper.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

data class AppSettings(
    val xlsxUri: String? = null,
    val xlsxName: String? = null,
    val startRow: Int = DEFAULT_START_ROW,
    val startColumn: String = DEFAULT_START_COLUMN,
    val wpm: Int = DEFAULT_WPM,
    val tabDelayMs: Int = DEFAULT_TAB_DELAY_MS
) {
    companion object {
        const val DEFAULT_START_ROW = 2
        const val DEFAULT_START_COLUMN = "B"
        const val DEFAULT_WPM = 75
        const val DEFAULT_TAB_DELAY_MS = 500
    }
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "excel_auto_typer_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val XLSX_URI = stringPreferencesKey("xlsx_uri")
        val XLSX_NAME = stringPreferencesKey("xlsx_name")
        val START_ROW = intPreferencesKey("start_row")
        val START_COLUMN = stringPreferencesKey("start_column")
        val WPM = intPreferencesKey("wpm")
        val TAB_DELAY = intPreferencesKey("tab_delay_ms")
    }

    val settings: Flow<AppSettings> = context.dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { p ->
            AppSettings(
                xlsxUri = p[Keys.XLSX_URI],
                xlsxName = p[Keys.XLSX_NAME],
                startRow = p[Keys.START_ROW] ?: AppSettings.DEFAULT_START_ROW,
                startColumn = p[Keys.START_COLUMN] ?: AppSettings.DEFAULT_START_COLUMN,
                wpm = p[Keys.WPM] ?: AppSettings.DEFAULT_WPM,
                tabDelayMs = p[Keys.TAB_DELAY] ?: AppSettings.DEFAULT_TAB_DELAY_MS
            )
        }

    suspend fun setFile(uri: String, name: String?) {
        context.dataStore.edit {
            it[Keys.XLSX_URI] = uri
            if (name != null) {
                it[Keys.XLSX_NAME] = name
            } else {
                it.remove(Keys.XLSX_NAME)
            }
        }
    }

    suspend fun setStartRow(value: Int) {
        context.dataStore.edit { it[Keys.START_ROW] = value }
    }

    suspend fun setStartColumn(value: String) {
        context.dataStore.edit { it[Keys.START_COLUMN] = value }
    }

    suspend fun setWpm(value: Int) {
        context.dataStore.edit { it[Keys.WPM] = value }
    }

    suspend fun setTabDelay(value: Int) {
        context.dataStore.edit { it[Keys.TAB_DELAY] = value }
    }
}
