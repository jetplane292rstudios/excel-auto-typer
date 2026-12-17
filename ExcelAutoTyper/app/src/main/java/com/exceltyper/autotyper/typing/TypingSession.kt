package com.exceltyper.autotyper.typing

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import com.exceltyper.autotyper.excel.ColumnUtils
import com.exceltyper.autotyper.excel.UnsupportedFileException
import com.exceltyper.autotyper.excel.XlsxSheet
import com.exceltyper.autotyper.input.KeyboardMonitor
import com.exceltyper.autotyper.util.AccessibilityUtils
import com.exceltyper.autotyper.util.Beeper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.random.Random

/**
 * Holds the loaded spreadsheet, the current cell pointer and the hotkey state machine.
 * Shared between the UI (via the ViewModel) and the AccessibilityService.
 *
 * Pointer semantics: (row, column) is the cell that was last typed / will be typed by CTRL+1.
 *  - CTRL+1  types the cell at the pointer, then auto-TABs and types every following column
 *            up to the last filled column (column N) of the row. If the row is already finished
 *            it restarts the row from the start column.
 *  - CTRL+2  row + 1, column = start column, then fills the row the same way
 *  - When column N is done the device beeps continuously until CTRL+1 or CTRL+2 is pressed.
 */
class TypingSession(
    private val app: Application,
    private val scope: CoroutineScope,
    keyboardMonitor: KeyboardMonitor
) {
    private data class Timing(val wpm: Int, val tabDelayMs: Int)

    private val _state = MutableStateFlow(
        SessionState(accessibilityEnabled = AccessibilityUtils.isServiceEnabled(app))
    )
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _notices = MutableSharedFlow<UiMessage>(extraBufferCapacity = 8)
    val notices: SharedFlow<UiMessage> = _notices.asSharedFlow()

    private var sheet: XlsxSheet? = null
    private var currentFile: File? = null

    @Volatile
    private var injector: TextInjector? = null

    @Volatile
    private var timing = Timing(75, 500)

    @Volatile
    private var row = 1

    @Volatile
    private var col = 1

    @Volatile
    private var startColumn = 1

    /** True once the last column of the row has been typed; CTRL+1 then restarts the row. */
    @Volatile
    private var rowDone = false

    private val beeper = Beeper(scope)

    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val outstanding = AtomicInteger(0)

    @Volatile
    private var activeJob: Job? = null

    init {
        scope.launch {
            for (cmd in commands) {
                val job = launch { runCommand(cmd) }
                activeJob = job
                try {
                    job.join()
                } finally {
                    activeJob = null
                    outstanding.decrementAndGet()
                }
            }
        }
        scope.launch {
            keyboardMonitor.connected.collect { connected ->
                val wasConnected = _state.value.keyboardConnected
                _state.update { it.copy(keyboardConnected = connected) }
                if (_state.value.armed && wasConnected != connected) {
                    if (connected) {
                        post(UiMessage("USB keyboard connected.", false))
                    } else {
                        post(UiMessage("USB keyboard disconnected. Reconnect it to use the hotkeys.", true), toast = true)
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ service hooks

    fun onServiceConnected(service: TextInjector) {
        injector = service
        refreshAccessibility()
    }

    fun onServiceDisconnected(service: TextInjector) {
        if (injector !== service) return
        injector = null
        refreshAccessibility()
        if (_state.value.armed) {
            disarm(UiMessage("The accessibility service was turned off. Typing stopped.", true))
        }
    }

    fun refreshAccessibility() {
        _state.update { it.copy(accessibilityEnabled = AccessibilityUtils.isServiceEnabled(app)) }
    }

    // ------------------------------------------------------------------ file loading

    suspend fun loadFile(uri: Uri, displayName: String?): Boolean = withContext(Dispatchers.IO) {
        _state.update { it.copy(isLoadingFile = true, message = null) }
        val slot = if (currentFile?.name == "import_a.xlsx") "import_b.xlsx" else "import_a.xlsx"
        val target = File(app.filesDir, slot)
        try {
            val input = app.contentResolver.openInputStream(uri) ?: throw FileNotFoundException("Cannot open the file.")
            input.use { src -> target.outputStream().use { dst -> src.copyTo(dst) } }
            val newSheet = XlsxSheet.open(target)

            if (_state.value.armed) disarm(null)
            val oldSheet = sheet
            val oldFile = currentFile
            sheet = newSheet
            currentFile = target
            oldSheet?.close()
            if (oldFile != null && oldFile != target) oldFile.delete()

            _state.update {
                it.copy(
                    fileName = displayName ?: queryDisplayName(uri) ?: "workbook.xlsx",
                    rowCountHint = newSheet.rowCountHint,
                    isLoadingFile = false,
                    currentRow = 0,
                    currentColumn = "",
                    message = UiMessage("Workbook loaded.", false)
                )
            }
            true
        } catch (e: UnsupportedFileException) {
            target.delete()
            loadFailed("Unsupported file: ${e.message}")
        } catch (e: FileNotFoundException) {
            target.delete()
            loadFailed("Cannot open the file. It may have been moved or its access revoked — select it again.")
        } catch (e: SecurityException) {
            target.delete()
            loadFailed("Permission to read the file was lost. Select it again.")
        } catch (e: IOException) {
            target.delete()
            loadFailed("Could not read the file: ${e.message}")
        }
    }

    private fun loadFailed(text: String): Boolean {
        _state.update { it.copy(isLoadingFile = false, message = UiMessage(text, true)) }
        return false
    }

    private fun queryDisplayName(uri: Uri): String? =
        try {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }

    // ------------------------------------------------------------------ arm / disarm

    fun updateTiming(wpm: Int, tabDelayMs: Int) {
        timing = Timing(wpm, tabDelayMs)
    }

    fun showError(text: String) = post(UiMessage(text, true))

    suspend fun arm(startRow: Int, startColumnIndex: Int, wpm: Int, tabDelayMs: Int): Boolean {
        if (_state.value.armed) return true
        val sh = sheet ?: return fail("No XLSX file selected. Tap “Select XLSX file” first.")
        if (!AccessibilityUtils.isServiceEnabled(app)) {
            refreshAccessibility()
            return fail("Accessibility service is disabled. Enable “Excel Auto Typer” in Accessibility settings.")
        }
        if (injector == null) {
            return fail("The accessibility service is still starting. Wait a moment and try again.")
        }
        if (startRow < 1) return fail("Invalid starting row.")

        val firstRow = try {
            withContext(Dispatchers.IO) { sh.readRow(startRow) }
        } catch (e: Exception) {
            return fail("Could not read the spreadsheet: ${e.message}")
        }
        if (firstRow == null) return fail("Invalid starting row: the sheet ends before row $startRow.")

        row = startRow
        col = startColumnIndex
        startColumn = startColumnIndex
        rowDone = false
        timing = Timing(wpm, tabDelayMs)

        val noKeyboard = !_state.value.keyboardConnected
        _state.update {
            it.copy(
                armed = true,
                started = false,
                currentRow = startRow,
                currentColumn = ColumnUtils.toLetters(startColumnIndex),
                message = if (noKeyboard) {
                    UiMessage("Service started, but no USB keyboard was detected. Connect one via OTG.", true)
                } else {
                    UiMessage("Service started. Focus the first field in any app, then press CTRL+1.", false)
                }
            )
        }
        return true
    }

    fun disarm(message: UiMessage? = UiMessage("Service stopped.", false)) {
        beeper.stop()
        activeJob?.cancel()
        while (commands.tryReceive().isSuccess) outstanding.decrementAndGet()
        _state.update {
            it.copy(
                armed = false,
                started = false,
                typing = false,
                typedChars = 0,
                totalChars = 0,
                message = message ?: it.message
            )
        }
    }

    private fun fail(text: String): Boolean {
        post(UiMessage(text, true))
        return false
    }

    private fun post(message: UiMessage, toast: Boolean = false) {
        _state.update { it.copy(message = message) }
        if (toast) _notices.tryEmit(message)
    }

    // ------------------------------------------------------------------ hotkeys

    fun submit(cmd: Command): SubmitResult {
        val s = _state.value
        if (!s.armed) return SubmitResult.NOT_STARTED
        beeper.stop() // CTRL+1 / CTRL+2 silence the end-of-row beep
        if (outstanding.get() > 0) {
            post(UiMessage("Still typing — wait for the current cell to finish.", true), toast = true)
            return SubmitResult.BUSY
        }
        outstanding.incrementAndGet()
        commands.trySend(cmd)
        return SubmitResult.ACCEPTED
    }

    private suspend fun runCommand(cmd: Command) {
        val sh = sheet ?: return post(UiMessage("No XLSX file selected.", true), toast = true)
        val inj = injector
            ?: return post(UiMessage("Accessibility service is not connected.", true), toast = true)
        if (!_state.value.armed) return

        var newRow = row
        var newCol = col
        when (cmd) {
            Command.TypeCurrent -> if (rowDone) newCol = startColumn
            Command.NextRow -> {
                newRow = row + 1
                newCol = startColumn
            }
        }
        rowDone = false

        val cells = try {
            withContext(Dispatchers.IO) { sh.readRow(newRow) }
        } catch (e: Exception) {
            return post(UiMessage("Could not read the spreadsheet: ${e.message}", true), toast = true)
        }
        if (cells == null) {
            return post(
                UiMessage("End of sheet — there are no more rows after row ${newRow - 1}.", false),
                toast = true
            )
        }
        // Column N = the last column that holds data in this row.
        val lastCol = (cells.keys.maxOrNull() ?: 0).coerceAtMost(ColumnUtils.MAX_COLUMNS)
        if (newCol > lastCol) {
            row = newRow
            col = newCol
            return finishRow(newRow, lastCol)
        }

        while (newCol <= lastCol) {
            currentCoroutineContext().ensureActive()
            if (!_state.value.armed) return
            row = newRow
            col = newCol
            val ref = "${ColumnUtils.toLetters(newCol)}$newRow"
            _state.update {
                it.copy(
                    started = true,
                    currentRow = newRow,
                    currentColumn = ColumnUtils.toLetters(newCol)
                )
            }

            val text = cells[newCol].orEmpty()
            if (text.isNotEmpty() && !typeText(inj, text, ref)) return // error already reported

            if (newCol >= lastCol) break

            // Auto TAB to the next field.
            delay(timing.tabDelayMs.toLong())
            currentCoroutineContext().ensureActive()
            if (!inj.sendTab()) {
                return post(
                    UiMessage("Could not move to the next field after $ref. Focus the field and press CTRL+1 to continue.", true),
                    toast = true
                )
            }
            // give the target app a moment to move focus
            delay(80)
            newCol++
            col = newCol
        }
        finishRow(newRow, lastCol)
    }

    private fun finishRow(finishedRow: Int, lastCol: Int) {
        rowDone = true
        post(
            UiMessage(
                "Row $finishedRow done (through column ${ColumnUtils.toLetters(lastCol.coerceAtLeast(1))}). " +
                    "Press CTRL+2 for the next row or CTRL+1 to redo this row.",
                false
            )
        )
        beeper.start()
    }

    /** @return true when the whole text was typed, false if an error was reported. */
    private suspend fun typeText(inj: TextInjector, text: String, ref: String): Boolean {
        val total = text.codePointCount(0, text.length)
        _state.update { it.copy(typing = true, typedChars = 0, totalChars = total) }
        try {
            var i = 0
            var typed = 0
            while (i < text.length) {
                currentCoroutineContext().ensureActive()
                if (!_state.value.armed) return false
                val n = Character.charCount(text.codePointAt(i))
                val ch = text.substring(i, i + n)
                i += n

                when (inj.typeChar(ch)) {
                    InjectResult.OK -> Unit
                    InjectResult.NO_FOCUS -> {
                        post(
                            UiMessage("No focused text field. Tap a text field, then press CTRL+1 to retry $ref.", true),
                            toast = true
                        )
                        return false
                    }
                    InjectResult.PASSWORD_FIELD -> {
                        post(UiMessage("Password fields are not supported.", true), toast = true)
                        return false
                    }
                    InjectResult.FAILED -> {
                        post(
                            UiMessage("The focused field did not accept the text (the app may block accessibility input).", true),
                            toast = true
                        )
                        return false
                    }
                }
                typed++
                _state.update { it.copy(typedChars = typed) }
                if (i < text.length) delay(charDelayMs())
            }
            post(UiMessage("Typed $ref ($typed characters).", false))
            return true
        } finally {
            _state.update { it.copy(typing = false) }
        }
    }

    /** 1 word = 5 characters. A little jitter makes the rhythm feel human. */
    private fun charDelayMs(): Long {
        val base = 60_000.0 / (timing.wpm.coerceAtLeast(1) * 5.0)
        val jittered = base * (0.85 + Random.nextDouble() * 0.30)
        return max(1L, jittered.toLong())
    }
}
