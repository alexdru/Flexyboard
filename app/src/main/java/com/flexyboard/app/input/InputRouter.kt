package com.flexyboard.app.input

import com.flexyboard.app.diagnostics.InputDiagnostics
import com.flexyboard.app.engine.EngineSession
import com.flexyboard.app.engine.KeyShape
import com.flexyboard.app.engine.KeyboardSettings
import com.flexyboard.app.engine.Point
import com.flexyboard.app.engine.PressPosition
import com.flexyboard.app.engine.opensEmoji
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/** k.d native-first short gesture routing. Trackpad owns its stream before ordinary routing. */
class InputRouter(private val session: EngineSession, private val language: (Boolean) -> Unit,
    private val hover: (KeyShape?) -> Unit, private val hide: () -> Unit,
    private val validate: (String, Int) -> Boolean = { _, _ -> true },
    val trackpad: TrackpadController? = null,
    private val feedback: (FeedbackEvent) -> Unit = {},
    private val secondaryAllowed: () -> Boolean = { true },
    internal val emojiAvailable: () -> Boolean = { false },
    private val openEmoji: () -> Unit = {}) : GestureTarget {
    internal var onSecondaryHold: (KeyShape) -> Boolean = { false }
    internal var onSecondaryGesture: (Gesture) -> Boolean = { false }
    internal var onCancelSecondary: () -> Boolean = { false }
    internal var hasSecondaryPopup = false
    internal val touchVersion get() = session.withDriver { it.touchVersion }
    internal val ownerGeneration get() = session.generation
    override fun cancelHold(): Boolean {
        hasSecondaryPopup = false
        return onCancelSecondary()
    }

    internal fun visualHint(key: KeyShape): String? =
        if (settings.appearance.secondaryInput && secondaryAllowed()) {
            hardSignAlternative(session.language, key) ?: secondaryHint(key)
        } else null

    internal fun secondaryOptions(key: KeyShape): List<String> {
        if (!settings.appearance.secondaryInput || !secondaryAllowed()) return emptyList()
        val native = when (key.type) {
            1 -> key.labels.drop(1)
            14 -> session.withDriver { it.punctuationAlternatives() }.orEmpty()
            else -> return emptyList()
        }
        val primary = key.labels.firstOrNull()
        return (listOfNotNull(visualHint(key)) + native)
            .filter { it.isNotBlank() && it != primary }.distinct()
    }

    internal fun openSecondary(key: KeyShape): Boolean {
        if (!onSecondaryHold(key)) return false
        hasSecondaryPopup = true
        feedback(FeedbackEvent.POPUP_OPEN)
        return true
    }

    internal fun insertSecondary(symbol: String): Boolean {
        if (!validate(symbol, symbol.codePointAt(0))) return false
        val inserted = session.withDriver { it.insertSymbol(symbol) } == true
        if (inserted) feedback(FeedbackEvent.POPUP_SELECT)
        return inserted
    }

    var width = 0f
    var height = 0f
    var dragFactor = 1f
    var inverted = false
    var settings = KeyboardSettings()
    private val gestureLength get() = InputDiagnostics.gestureLength(settings.swipeSensitivity.thresholdFactor)
    override val thresholdX get() = width * .1f * gestureLength
    override val thresholdY get() = height * .1f * gestureLength
    override val dragLength get() = width * .1f * dragFactor
    override fun nearest(point: Point) = session.withDriver { it.nearest(point) }
    override fun dispatch(gesture: Gesture): Boolean {
        if (InputDiagnostics.enabled) InputDiagnostics.record("session.event", session.generation,
            if (session.language == "ru-RU") 1 else 0, gesture.type.ordinal)
        val handled = dispatchGesture(gesture)
        if (InputDiagnostics.enabled) InputDiagnostics.record("router.result", gesture.type.ordinal, if (handled) 1 else 0)
        return handled
    }
    private fun dispatchGesture(gesture: Gesture): Boolean {
        val key = (gesture.end ?: gesture.start).key
        if (trackpad?.active == true) {
            val point = (gesture.end ?: gesture.start).point
            return when (gesture.type) {
                GestureType.MOVE -> { trackpad.move(point); true }
                GestureType.UP -> trackpad.end(point)
                // k.d.p ignores auxiliary DOWN/TAP/HOLD; do not arm a secondary pending tap.
                else -> false
            }
        }
        if (onSecondaryGesture(gesture)) return true
        if (InputDiagnostics.enabled) InputDiagnostics.record("router.dispatch", gesture.type.ordinal, gesture.start.key?.type ?: -1,
            key?.type ?: -1, gesture.duration)
        when (gesture.type) {
            GestureType.DOWN -> {
                hover(key)
                if (key?.type in IMMEDIATE_TYPES) {
                    if (tap(gesture)) feedback(FeedbackEvent.KEY)
                    return false
                }
                return true
            }
            GestureType.TAP -> {
                if (key?.type in IMMEDIATE_TYPES) return false
                hover(null)
                if (key?.opensEmoji == true) return activateEmoji()
                if (key?.type == 29) { hide(); feedback(FeedbackEvent.ACTION) }
                else if (tap(gesture)) feedback(FeedbackEvent.KEY)
                return true
            }
            GestureType.DRAG -> { hover(key); return true }
            GestureType.UP -> { hover(null); return false }
            GestureType.DOUBLE_TAP -> {
                if (key?.type in SHIFT_KEY_TYPES) {
                    session.withDriver { it.capitalize(2); feedback(FeedbackEvent.ACTION) }; return true
                }
                return false
            }
            GestureType.LONG_HOLD -> {
                return when (key?.type) {
                    2, 22 -> { session.withDriver { it.capitalize(2); feedback(FeedbackEvent.ACTION) }; true }
                    23 -> { session.withDriver { it.capitalize(it.capitalization()) }; true }
                    else -> false
                }
            }
            GestureType.HOLD -> {
                if (key?.type == 5 && key.keyboard != 13) {
                    trackpad?.width = width
                    if (trackpad?.begin(gesture.start.point) == true) feedback(FeedbackEvent.TRACKPAD)
                    // Original HOLD returns Unit/false: active mode owns MOVE/UP without LONG_HOLD.
                    return false
                }
                if (key != null && openSecondary(key)) return false
                return key?.type in SHIFT_KEY_TYPES
            }
            GestureType.REPEAT -> {
                if (tap(gesture) && key?.type == 6) feedback(FeedbackEvent.DELETE_REPEAT)
                return true
            }
            GestureType.DRAG_HOLD -> {
                session.withDriver { it.backspace(1000f); feedback(FeedbackEvent.GESTURE) }
                return true
            }
            GestureType.MOVE -> return false
            GestureType.LEFT, GestureType.RIGHT, GestureType.UP_SWIPE, GestureType.DOWN_SWIPE -> {
                val press = gesture.press()
                var angle = atan2(-(press.end.x - press.start.x), press.end.y - press.start.y)
                if (angle < 0) angle += (2 * PI).toFloat()
                var acted = false
                session.withDriver { driver ->
                    val handled = driver.swipe(press, angle)
                    if (InputDiagnostics.enabled) InputDiagnostics.record("native.onSwipe.result", if (handled) 1 else 0)
                    acted = handled
                    if (!handled) {
                        if (InputDiagnostics.enabled) InputDiagnostics.record("router.fallback", gesture.type.ordinal)
                        when (gesture.type) {
                            GestureType.LEFT, GestureType.RIGHT -> {
                                val right = gesture.type == GestureType.RIGHT
                                when (gesture.start.key?.type) {
                                    5 -> if (settings.enabled.size > 1 && settings.languageGesture) {
                                        language(right)
                                        acted = true
                                    } else if (settings.typingGesture) {
                                        if (right != inverted) { driver.space(); acted = true }
                                        else if (validate("backspace", 8)) {
                                            driver.backspace(abs(press.end.x - press.start.x)); acted = true
                                        }
                                    }
                                    14 -> { driver.punctuation(right); acted = true }
                                    else -> if (right != inverted) { driver.space(); acted = true }
                                        else if (validate("backspace", 8)) {
                                            driver.backspace(abs(press.end.x - press.start.x)); acted = true
                                        }
                                }
                            }
                            GestureType.UP_SWIPE -> { driver.suggestion(false); acted = true }
                            GestureType.DOWN_SWIPE -> { driver.suggestion(true); acted = true }
                        }
                    }
                }
                if (acted) feedback(FeedbackEvent.GESTURE)
                hover(null)
                return true
            }
        }
    }
    /** Explicit accessibility activation sends a single native tap at the virtual key center. */
    fun activateKey(key: KeyShape): Boolean {
        val center = Point(key.x, key.y)
        if (trackpad?.active == true || nearest(center) != key) return false
        if (key.opensEmoji) return activateEmoji()
        if (key.type == 29) {
            hide()
            feedback(FeedbackEvent.ACTION)
            return true
        }
        val activated = tap(key) { PressPosition(center, center, 0L, center, key.width, key.height) }
        if (activated) feedback(FeedbackEvent.KEY)
        return activated
    }

    private fun activateEmoji(): Boolean {
        if (!emojiAvailable()) return false
        openEmoji()
        return true
    }

    fun activateCapsLock(key: KeyShape): Boolean {
        if (key.type != 2 && key.type != 22) return false
        if (trackpad?.active == true || nearest(Point(key.x, key.y)) != key) return false
        val activated = session.withDriver { it.capitalize(2); true } == true
        if (activated) feedback(FeedbackEvent.ACTION)
        return activated
    }

    private fun tap(gesture: Gesture): Boolean =
        tap((gesture.end ?: gesture.start).key, gesture::press) && (gesture.end ?: gesture.start).key != null

    private inline fun tap(key: KeyShape?, press: () -> PressPosition): Boolean {
        if (key != null) {
            val label = key.labels.firstOrNull().orEmpty().lowercase(java.util.Locale.ENGLISH)
            val code = when (key.type) {
                1, 14 -> if (label.isNotEmpty()) label.codePointAt(0) else 0
                2, 22, 23 -> -1
                3 -> 13
                5 -> 32
                6 -> 8
                8, 12, 15 -> -3
                else -> 0
            }
            if (!validate(label, code)) return false
        }
        val position = press()
        return session.withDriver { it.tap(position); true } == true
    }
    companion object { private val IMMEDIATE_TYPES = setOf(22, 23, 2, 15, 12, 8) }
}
