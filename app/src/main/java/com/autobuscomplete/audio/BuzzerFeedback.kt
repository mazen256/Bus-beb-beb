package com.autobuscomplete.audio

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Provides tactile vibration and synthesized buzzer/countdown tones
 * without requiring external audio asset files.
 */
class BuzzerFeedback(private val context: Context) {

    @Volatile
    var isMuted: Boolean = false

    private var toneGenerator: ToneGenerator? = null

    private fun getToneGenerator(): ToneGenerator? {
        if (isMuted) return null
        if (toneGenerator == null) {
            toneGenerator = runCatching {
                ToneGenerator(AudioManager.STREAM_MUSIC, 85)
            }.getOrNull()
        }
        return toneGenerator
    }

    fun playStopBuzzer() {
        vibrate(longArrayOf(0, 140, 60, 260))
        playTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 420)
    }

    fun playCountdownTick(isFinalGo: Boolean) {
        vibrate(longArrayOf(0, if (isFinalGo) 120 else 45))
        playTone(
            if (isFinalGo) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP,
            if (isFinalGo) 240 else 110
        )
    }

    fun playWheelTick() {
        playTone(ToneGenerator.TONE_PROP_BEEP, 35)
    }

    fun release() {
        runCatching { toneGenerator?.release() }
        toneGenerator = null
    }

    private fun playTone(toneType: Int, durationMs: Int) {
        runCatching {
            getToneGenerator()?.startTone(toneType, durationMs)
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate(pattern: LongArray) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                vibrator.vibrate(pattern, -1)
            }
        }
    }
}
