package com.flexyboard.app.input

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.View
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat
import com.flexyboard.app.engine.FeedbackIntensity
import com.flexyboard.app.engine.HapticSettings

enum class FeedbackEvent { KEY, GESTURE, ACTION, DELETE_REPEAT, TRACKPAD, TRACKPAD_SELECT, CURSOR, POPUP_OPEN, POPUP_SELECT }

internal interface HapticOutput {
    val available: Boolean
    fun supportsIntensity(event: FeedbackEvent): Boolean
    fun system(event: FeedbackEvent): Boolean
    fun scaled(event: FeedbackEvent, scale: Float): Boolean
}

internal class KeyboardHaptics(
    private val output: HapticOutput,
    private val clock: () -> Long = SystemClock::uptimeMillis,
    private val result: (FeedbackEvent, Boolean) -> Unit = { _, _ -> }
) {
    var settings = HapticSettings()
    private var lastRepeat: Long? = null
    private var lastCursor: Long? = null

    fun reset() {
        lastRepeat = null
        lastCursor = null
    }

    fun play(event: FeedbackEvent): Boolean {
        if (!settings.enabled || !output.available) return false
        val enabled = when (event) {
            FeedbackEvent.KEY -> settings.keys
            FeedbackEvent.GESTURE -> settings.gestures
            FeedbackEvent.ACTION, FeedbackEvent.POPUP_OPEN, FeedbackEvent.POPUP_SELECT -> settings.actions
            FeedbackEvent.DELETE_REPEAT -> settings.repeatDelete
            FeedbackEvent.TRACKPAD, FeedbackEvent.TRACKPAD_SELECT -> settings.trackpad
            FeedbackEvent.CURSOR -> settings.trackpad && settings.cursor
        }
        if (!enabled) return false
        if (event == FeedbackEvent.CURSOR || event == FeedbackEvent.DELETE_REPEAT) {
            val now = clock()
            val last = if (event == FeedbackEvent.CURSOR) lastCursor else lastRepeat
            if (last != null && now - last < 85L) return false
            if (event == FeedbackEvent.CURSOR) lastCursor = now else lastRepeat = now
        }
        val intensity = when (event) {
            FeedbackEvent.KEY, FeedbackEvent.DELETE_REPEAT -> settings.keyIntensity
            FeedbackEvent.GESTURE -> settings.gestureIntensity
            else -> FeedbackIntensity.SYSTEM
        }
        val scale = when (intensity) {
            FeedbackIntensity.SYSTEM -> null
            FeedbackIntensity.LIGHT -> .27f
            FeedbackIntensity.MEDIUM -> .55f
            FeedbackIntensity.STRONG -> .9f
        }
        val played = if (scale != null && output.supportsIntensity(event)) {
            output.scaled(event, scale)
        } else output.system(event)
        result(event, played)
        return played
    }
}

internal class AndroidHapticOutput(context: Context, private val view: () -> View?) : HapticOutput {
    private val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    override val available = vibrator?.hasVibrator() == true
    private val supportedPrimitives = if (available && Build.VERSION.SDK_INT >= 33) {
        vibrator?.arePrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK,
            VibrationEffect.Composition.PRIMITIVE_CLICK)
    } else null

    override fun supportsIntensity(event: FeedbackEvent): Boolean =
        supportedPrimitives?.get(if (event == FeedbackEvent.GESTURE) 1 else 0) == true

    override fun system(event: FeedbackEvent): Boolean {
        val target = view()?.takeIf { it.isShown && it.isAttachedToWindow && it.isHapticFeedbackEnabled } ?: return false
        val effect = when (event) {
            FeedbackEvent.KEY, FeedbackEvent.DELETE_REPEAT -> HapticFeedbackConstantsCompat.KEYBOARD_TAP
            FeedbackEvent.GESTURE -> HapticFeedbackConstantsCompat.GESTURE_END
            FeedbackEvent.ACTION, FeedbackEvent.POPUP_SELECT -> HapticFeedbackConstantsCompat.CONFIRM
            FeedbackEvent.TRACKPAD, FeedbackEvent.POPUP_OPEN -> HapticFeedbackConstantsCompat.LONG_PRESS
            FeedbackEvent.TRACKPAD_SELECT -> HapticFeedbackConstantsCompat.GESTURE_THRESHOLD_ACTIVATE
            FeedbackEvent.CURSOR -> HapticFeedbackConstantsCompat.TEXT_HANDLE_MOVE
        }
        return try {
            ViewCompat.performHapticFeedback(target, effect)
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun scaled(event: FeedbackEvent, scale: Float): Boolean {
        if (Build.VERSION.SDK_INT < 33 || !supportsIntensity(event)) return system(event)
        view()?.takeIf { it.isShown && it.isAttachedToWindow && it.isHapticFeedbackEnabled } ?: return false
        val motor = vibrator ?: return false
        val primitive = if (event == FeedbackEvent.GESTURE) VibrationEffect.Composition.PRIMITIVE_CLICK
            else VibrationEffect.Composition.PRIMITIVE_TICK
        // Touch usage lets Android enforce system haptic policy without bypass flags.
        return try {
            motor.vibrate(VibrationEffect.startComposition().addPrimitive(primitive, scale).compose(),
                VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            true
        } catch (_: RuntimeException) {
            system(event)
        }
    }
}
