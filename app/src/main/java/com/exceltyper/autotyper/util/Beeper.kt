package com.exceltyper.autotyper.util

import android.media.AudioManager
import android.media.ToneGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Beeps repeatedly (alarm volume) until [stop] is called. */
class Beeper(private val scope: CoroutineScope) {

    @Volatile
    private var job: Job? = null

    @Synchronized
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            val tone = try {
                ToneGenerator(AudioManager.STREAM_ALARM, 100)
            } catch (e: RuntimeException) {
                null
            } ?: return@launch
            try {
                while (isActive) {
                    tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 400)
                    delay(800)
                }
            } finally {
                tone.release()
            }
        }
    }

    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
    }
}
