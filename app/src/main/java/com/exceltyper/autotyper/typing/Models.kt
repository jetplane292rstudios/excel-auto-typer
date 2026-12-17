package com.exceltyper.autotyper.typing

/** A message shown in the app and (for important ones) as a toast while another app is in front. */
data class UiMessage(val text: String, val isError: Boolean)

/** Hotkey-driven actions. */
enum class Command {
    /** CTRL+1: type the current cell, then auto-TAB through the rest of the row. */
    TypeCurrent,

    /** CTRL+2: move to the next row and fill it from the start column through the last column. */
    NextRow
}

enum class SubmitResult { ACCEPTED, BUSY, NOT_STARTED }

enum class InjectResult { OK, NO_FOCUS, FAILED, PASSWORD_FIELD }

/** Implemented by the accessibility service: inserts one character at the cursor of the focused field. */
interface TextInjector {
    fun typeChar(ch: String): InjectResult

    /** Moves focus to the next field, like pressing TAB. Returns false if it could not. */
    fun sendTab(): Boolean
}

data class SessionState(
    val fileName: String? = null,
    val rowCountHint: Int? = null,
    val isLoadingFile: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val keyboardConnected: Boolean = false,
    val armed: Boolean = false,
    val started: Boolean = false,
    val typing: Boolean = false,
    val currentRow: Int = 0,
    val currentColumn: String = "",
    val typedChars: Int = 0,
    val totalChars: Int = 0,
    val message: UiMessage? = null
)
