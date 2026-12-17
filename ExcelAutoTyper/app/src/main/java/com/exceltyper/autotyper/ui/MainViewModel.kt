package com.exceltyper.autotyper.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.exceltyper.autotyper.ExcelAutoTyperApp
import com.exceltyper.autotyper.data.AppSettings
import com.exceltyper.autotyper.excel.ColumnUtils
import com.exceltyper.autotyper.typing.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Text-field state. Values are kept as strings so the user can type freely; validated on use. */
data class FormState(
    val startRow: String = AppSettings.DEFAULT_START_ROW.toString(),
    val startColumn: String = AppSettings.DEFAULT_START_COLUMN,
    val wpm: String = AppSettings.DEFAULT_WPM.toString(),
    val tabDelayMs: String = AppSettings.DEFAULT_TAB_DELAY_MS.toString()
) {
    val startRowValue: Int? get() = startRow.trim().toIntOrNull()?.takeIf { it in 1..1_048_576 }
    val startColumnIndex: Int? get() = ColumnUtils.toIndex(startColumn)
    val wpmValue: Int? get() = wpm.trim().toIntOrNull()?.takeIf { it in 1..500 }
    val tabDelayValue: Int? get() = tabDelayMs.trim().toIntOrNull()?.takeIf { it in 0..10_000 }
}

data class MainUiState(
    val form: FormState = FormState(),
    val session: SessionState = SessionState()
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as ExcelAutoTyperApp).container
    private val settingsRepository = container.settings
    private val session = container.session

    private val form = MutableStateFlow(FormState())

    val uiState: StateFlow<MainUiState> =
        combine(form, session.state) { f, s -> MainUiState(f, s) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5_000),
                MainUiState(form.value, session.state.value)
            )

    init {
        viewModelScope.launch {
            val saved = settingsRepository.settings.first()
            form.value = FormState(
                startRow = saved.startRow.toString(),
                startColumn = saved.startColumn,
                wpm = saved.wpm.toString(),
                tabDelayMs = saved.tabDelayMs.toString()
            )
            session.updateTiming(saved.wpm, saved.tabDelayMs)

            // Re-open the last imported workbook (skipped if the process already holds one).
            if (session.state.value.fileName == null && saved.xlsxUri != null) {
                session.loadFile(Uri.parse(saved.xlsxUri), saved.xlsxName)
            }
        }
    }

    fun refreshAccessibility() = session.refreshAccessibility()

    // ------------------------------------------------------------------ file

    fun onFilePicked(uri: Uri) {
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (ignored: Exception) {
                // Some providers do not offer persistable grants; the file is still readable now.
            }
            val name = try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            } catch (ignored: Exception) {
                null
            }
            if (session.loadFile(uri, name)) {
                settingsRepository.setFile(uri.toString(), name)
            }
        }
    }

    // ------------------------------------------------------------------ form

    fun onStartRowChange(value: String) {
        val text = value.filter { it.isDigit() }.take(7)
        form.update { it.copy(startRow = text) }
        form.value.startRowValue?.let { v -> viewModelScope.launch { settingsRepository.setStartRow(v) } }
    }

    fun onStartColumnChange(value: String) {
        val text = value.filter { it.isLetter() }.uppercase().take(3)
        form.update { it.copy(startColumn = text) }
        if (ColumnUtils.toIndex(text) != null) {
            viewModelScope.launch { settingsRepository.setStartColumn(text) }
        }
    }

    fun onWpmChange(value: String) {
        form.update { it.copy(wpm = value.filter { c -> c.isDigit() }.take(3)) }
        form.value.wpmValue?.let { v -> viewModelScope.launch { settingsRepository.setWpm(v) } }
        pushTiming()
    }

    fun onTabDelayChange(value: String) {
        form.update { it.copy(tabDelayMs = value.filter { c -> c.isDigit() }.take(5)) }
        form.value.tabDelayValue?.let { v -> viewModelScope.launch { settingsRepository.setTabDelay(v) } }
        pushTiming()
    }

    /** Speed and delay apply immediately, even while the service is running. */
    private fun pushTiming() {
        val f = form.value
        val wpm = f.wpmValue ?: return
        val delay = f.tabDelayValue ?: return
        session.updateTiming(wpm, delay)
    }

    // ------------------------------------------------------------------ service

    fun onStart() {
        viewModelScope.launch {
            val f = form.value
            val row = f.startRowValue
                ?: return@launch session.showError("Invalid starting row. Enter a number from 1 to 1048576.")
            val column = f.startColumnIndex
                ?: return@launch session.showError("Invalid starting column. Enter letters from A to XFD.")
            val wpm = f.wpmValue
                ?: return@launch session.showError("Invalid typing speed. Enter 1–500 WPM.")
            val delay = f.tabDelayValue
                ?: return@launch session.showError("Invalid TAB delay. Enter 0–10000 ms.")
            session.arm(row, column, wpm, delay)
        }
    }

    fun onStop() = session.disarm()
}
