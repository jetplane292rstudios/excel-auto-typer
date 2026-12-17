package com.exceltyper.autotyper.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.exceltyper.autotyper.ExcelAutoTyperApp
import com.exceltyper.autotyper.typing.Command
import com.exceltyper.autotyper.typing.InjectResult
import com.exceltyper.autotyper.typing.TextInjector
import com.exceltyper.autotyper.typing.TypingSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Receives global hardware key events (CTRL+1, CTRL+2) and inserts text into the focused
 * editable field one character at a time. The clipboard and ACTION_PASTE are never used.
 */
class TyperAccessibilityService : AccessibilityService(), TextInjector {

    private val session: TypingSession
        get() = (application as ExcelAutoTyperApp).container.session

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var noticeJob: Job? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        session.onServiceConnected(this)
        noticeJob?.cancel()
        noticeJob = uiScope.launch {
            session.notices.collect { msg ->
                Toast.makeText(
                    applicationContext,
                    msg.text,
                    if (msg.isError) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        session.onServiceDisconnected(this)
        noticeJob?.cancel()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        session.onServiceDisconnected(this)
        uiScope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ hotkeys

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val session = session
        if (!session.state.value.armed) return false

        val isDown = event.action == KeyEvent.ACTION_DOWN
        val fresh = isDown && event.repeatCount == 0
        val ctrl = event.isCtrlPressed

        return when {
            ctrl && (event.keyCode == KeyEvent.KEYCODE_1 || event.keyCode == KeyEvent.KEYCODE_NUMPAD_1) -> {
                if (fresh) session.submit(Command.TypeCurrent)
                true // consume
            }
            ctrl && (event.keyCode == KeyEvent.KEYCODE_2 || event.keyCode == KeyEvent.KEYCODE_NUMPAD_2) -> {
                if (fresh) session.submit(Command.NextRow)
                true // consume
            }
            else -> false
        }
    }

    // ------------------------------------------------------------------ typing

    /** Equivalent of pressing TAB: moves input focus to the next focusable field. */
    override fun sendTab(): Boolean {
        val current = findFocusedEditable() ?: return false
        val next = current.focusSearch(View.FOCUS_FORWARD) ?: return false
        if (next == current) return false
        return next.performAction(AccessibilityNodeInfo.ACTION_FOCUS) ||
            next.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS) ||
            next.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    override fun typeChar(ch: String): InjectResult {
        val node = findFocusedEditable() ?: return InjectResult.NO_FOCUS
        if (node.isPassword) return InjectResult.PASSWORD_FIELD

        val current = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        var start = node.textSelectionStart
        var end = node.textSelectionEnd
        if (start < 0 || end < 0) {
            start = current.length
            end = current.length
        }
        if (start > end) {
            val t = start; start = end; end = t
        }
        start = start.coerceIn(0, current.length)
        end = end.coerceIn(start, current.length)

        val newText = StringBuilder(current).replace(start, end, ch).toString()
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return InjectResult.FAILED

        val cursor = start + ch.length
        val selection = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection)
        return InjectResult.OK
    }

    private fun findFocusedEditable(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow
        if (root != null) {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { if (it.isEditable) return it }
            searchFocusedEditable(root, 0)?.let { return it }
        }
        for (window in windows) {
            val r = window.root ?: continue
            r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { if (it.isEditable) return it }
        }
        return null
    }

    private fun searchFocusedEditable(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 40) return null
        if (node.isFocused && node.isEditable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            searchFocusedEditable(child, depth + 1)?.let { return it }
        }
        return null
    }
}
