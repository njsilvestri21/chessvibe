package com.silvestri.chessvibe

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Thin wrapper over the platform vibrator that hides the API-level differences
 * (VibratorManager on 31+, plain Vibrator below; VibrationEffect on 26+, the
 * deprecated long-based calls on 24/25).
 */
class Haptics(context: Context) {

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        manager?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    /** True when the device actually has a vibrator motor. */
    val isAvailable: Boolean get() = vibrator?.hasVibrator() == true

    /** True when the device can render amplitude-controlled (soft/hard) buzzes. */
    val hasAmplitudeControl: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && vibrator?.hasAmplitudeControl() == true

    /**
     * One buzz.
     *
     * @param millis duration, clamped to [MIN_MS]..[MAX_MS]
     * @param amplitude 1..255, or [VibrationEffect.DEFAULT_AMPLITUDE] (-1) for the
     *                  device default. Ignored on devices without amplitude control.
     */
    @JvmOverloads
    fun vibrate(millis: Long, amplitude: Int = DEFAULT_AMPLITUDE) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val ms = millis.coerceIn(MIN_MS, MAX_MS)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val amp = if (amplitude == DEFAULT_AMPLITUDE) {
                VibrationEffect.DEFAULT_AMPLITUDE
            } else {
                amplitude.coerceIn(1, 255)
            }
            v.vibrate(VibrationEffect.createOneShot(ms, amp))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(ms)
        }
    }

    /**
     * Alternating off/on pattern, in milliseconds — same shape the web
     * `navigator.vibrate([...])` API uses, except the first entry is a delay.
     *
     * @param repeat index into [pattern] to loop from, or -1 to play once.
     */
    @JvmOverloads
    fun vibratePattern(pattern: LongArray, repeat: Int = -1) {
        val v = vibrator ?: return
        if (!v.hasVibrator() || pattern.isEmpty()) return
        val safe = pattern.map { it.coerceIn(0L, MAX_MS) }.toLongArray()
        val safeRepeat = if (repeat in safe.indices) repeat else -1

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createWaveform(safe, safeRepeat))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(safe, safeRepeat)
        }
    }

    /** Stop anything currently playing. */
    fun cancel() {
        vibrator?.cancel()
    }

    /**
     * A crisp system-defined effect where the platform has one (API 29+), falling
     * back to a short one-shot. Prefer these for UI feedback: they respect the
     * user's system haptic settings and feel native.
     */
    fun predefined(kind: Kind) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val effectId = when (kind) {
                Kind.TICK -> VibrationEffect.EFFECT_TICK
                Kind.CLICK -> VibrationEffect.EFFECT_CLICK
                Kind.HEAVY -> VibrationEffect.EFFECT_HEAVY_CLICK
                Kind.DOUBLE -> VibrationEffect.EFFECT_DOUBLE_CLICK
            }
            v.vibrate(VibrationEffect.createPredefined(effectId))
        } else {
            when (kind) {
                Kind.TICK -> vibrate(10)
                Kind.CLICK -> vibrate(20)
                Kind.HEAVY -> vibrate(40)
                Kind.DOUBLE -> vibratePattern(longArrayOf(0, 20, 80, 20))
            }
        }
    }

    /**
     * View-routed feedback. This is the politest option for touch response — it
     * goes through the system haptic pipeline and is silently skipped when the
     * user has turned touch feedback off in Settings.
     */
    fun viewFeedback(view: View, constant: Int = HapticFeedbackConstants.VIRTUAL_KEY) {
        // No FLAG_IGNORE_GLOBAL_SETTING here on purpose — if the user turned touch
        // feedback off system-wide, we honour that.
        view.performHapticFeedback(constant)
    }

    enum class Kind { TICK, CLICK, HEAVY, DOUBLE }

    companion object {
        /** Mirrors VibrationEffect.DEFAULT_AMPLITUDE without needing API 26 to read it. */
        const val DEFAULT_AMPLITUDE = -1

        const val MIN_MS = 1L

        /** Guard rail so a page can't lock the motor on for minutes. */
        const val MAX_MS = 5_000L
    }
}
