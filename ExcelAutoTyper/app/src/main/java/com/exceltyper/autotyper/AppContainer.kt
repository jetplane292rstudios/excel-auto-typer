package com.exceltyper.autotyper

import android.app.Application
import com.exceltyper.autotyper.data.SettingsRepository
import com.exceltyper.autotyper.input.KeyboardMonitor
import com.exceltyper.autotyper.typing.TypingSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Process-wide singletons shared by the UI (ViewModel) and the AccessibilityService,
 * which run in the same process.
 */
class AppContainer(application: Application) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settings = SettingsRepository(application)
    val keyboardMonitor = KeyboardMonitor(application)
    val session = TypingSession(application, appScope, keyboardMonitor)
}
