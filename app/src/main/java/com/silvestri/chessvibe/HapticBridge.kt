package com.silvestri.chessvibe

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface

/**
 * The `window.Android` object seen by JavaScript inside the WebView.
 *
 * Two safety notes, because this object is reachable by whatever the page loads:
 *
 *  1. Every method checks [originAllowed] before doing anything, so an ad iframe
 *     or a page the user navigated away to cannot drive the motor.
 *  2. Methods are called on a private WebView JS thread, never the main thread —
 *     anything touching a View is posted back to the main looper.
 */
class HapticBridge(
    private val haptics: Haptics,
    /** Returns true when the page currently on screen is one we trust. */
    private val originAllowed: () -> Boolean
) {
    private val main = Handler(Looper.getMainLooper())

    /** Buzz for [millis] milliseconds (clamped to 1..5000). */
    @JavascriptInterface
    fun vibrate(millis: Int) {
        if (!originAllowed()) return
        haptics.vibrate(millis.toLong())
    }

    /**
     * Buzz for [millis] at [amplitude] (1..255) on devices that support amplitude
     * control; elsewhere the amplitude is ignored.
     */
    @JavascriptInterface
    fun vibrateAmplitude(millis: Int, amplitude: Int) {
        if (!originAllowed()) return
        haptics.vibrate(millis.toLong(), amplitude)
    }

    /**
     * Waveform. [csv] is a comma-separated list of millisecond values, starting
     * with an initial delay: "0,40,60,40" = buzz 40, pause 60, buzz 40.
     * [repeat] is the index to loop from, or -1 to play once.
     */
    @JavascriptInterface
    fun vibratePattern(csv: String, repeat: Int) {
        if (!originAllowed()) return
        val pattern = csv.split(',')
            .mapNotNull { it.trim().toLongOrNull() }
            .toLongArray()
        if (pattern.isEmpty()) return
        haptics.vibratePattern(pattern, repeat)
    }

    /** Light tap — good for piece pickup / hover. */
    @JavascriptInterface
    fun tick() {
        if (!originAllowed()) return
        haptics.predefined(Haptics.Kind.TICK)
    }

    /** Standard click — good for a piece landing on a square. */
    @JavascriptInterface
    fun click() {
        if (!originAllowed()) return
        haptics.predefined(Haptics.Kind.CLICK)
    }

    /** Heavy thud — good for captures. */
    @JavascriptInterface
    fun heavy() {
        if (!originAllowed()) return
        haptics.predefined(Haptics.Kind.HEAVY)
    }

    /** Double tap — good for check, or "your turn". */
    @JavascriptInterface
    fun doubleClick() {
        if (!originAllowed()) return
        haptics.predefined(Haptics.Kind.DOUBLE)
    }

    /** Stop any vibration in progress. */
    @JavascriptInterface
    fun cancel() {
        if (!originAllowed()) return
        haptics.cancel()
    }

    /** Feature detection from JS: `Android.hasVibrator()`. */
    @JavascriptInterface
    fun hasVibrator(): Boolean = originAllowed() && haptics.isAvailable

    /** True if the device can vary buzz strength. */
    @JavascriptInterface
    fun hasAmplitudeControl(): Boolean = originAllowed() && haptics.hasAmplitudeControl

    /** Turn the automatic per-tap haptic on or off from JS. */
    @JavascriptInterface
    fun setTapHapticsEnabled(enabled: Boolean) {
        if (!originAllowed()) return
        main.post { tapHapticsEnabled = enabled }
    }

    @JavascriptInterface
    fun isTapHapticsEnabled(): Boolean = originAllowed() && tapHapticsEnabled

    companion object {
        /** Read on the main thread by the WebView touch listener. */
        @Volatile
        var tapHapticsEnabled: Boolean = true
    }
}
