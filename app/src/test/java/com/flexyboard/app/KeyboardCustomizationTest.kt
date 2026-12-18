package com.flexyboard.app

import com.flexyboard.app.engine.EngineSession
import com.flexyboard.app.engine.FeedbackIntensity
import com.flexyboard.app.engine.HapticSettings
import com.flexyboard.app.engine.KeyboardAppearance
import com.flexyboard.app.engine.KeyboardSettings
import com.flexyboard.app.engine.KeyboardTheme
import com.flexyboard.app.engine.Point
import com.flexyboard.app.input.FeedbackEvent
import com.flexyboard.app.input.Gesture
import com.flexyboard.app.input.GestureType
import com.flexyboard.app.input.HapticOutput
import com.flexyboard.app.input.InputRouter
import com.flexyboard.app.input.KeyboardHaptics
import com.flexyboard.app.input.Touch
import com.flexyboard.app.ui.SettingsEdit
import org.junit.Assert.*
import org.junit.Test

class KeyboardCustomizationTest {
    private class Output(var intensity: Boolean = true, override val available: Boolean = true) : HapticOutput {
        val system = mutableListOf<FeedbackEvent>()
        val scaled = mutableListOf<Pair<FeedbackEvent, Float>>()
        override fun supportsIntensity(event: FeedbackEvent) = intensity
        override fun system(event: FeedbackEvent): Boolean { system += event; return true }
        override fun scaled(event: FeedbackEvent, scale: Float): Boolean { scaled += event to scale; return true }
    }

    @Test fun customizationPreservesConcurrentLanguageAndTyping() {
        val starting = KeyboardSettings(enabled = listOf("ru-RU", "en-US"), active = "ru-RU", autocorrection = false)
        val styled = SettingsEdit.KeyboardStyle { it.copy(theme = KeyboardTheme.AMOLED, heightPercent = 118) }.apply(starting)
        val updated = SettingsEdit.Haptics { it.copy(keys = false) }.apply(styled)
        assertEquals(starting, updated.copy(appearance = starting.appearance, haptics = starting.haptics))
        assertEquals(283, updated.appearance.panelHeightDp)
        assertEquals(updated.appearance, updated.resetInput().appearance)
        assertEquals(updated.haptics, updated.resetInput().haptics)
        assertEquals(192, KeyboardAppearance(heightPercent = -1).normalized().panelHeightDp)
        assertEquals(120, KeyboardAppearance(heightPercent = 80).panelHeightDp(shortLandscape = true))
        assertEquals(180, KeyboardAppearance(heightPercent = 120).panelHeightDp(shortLandscape = true))
    }

    @Test fun keyAndGestureScalesStayIndependentWithSystemFallback() {
        val output = Output()
        val feedback = KeyboardHaptics(output, { 100L })
        feedback.settings = HapticSettings(keyIntensity = FeedbackIntensity.LIGHT, gestureIntensity = FeedbackIntensity.STRONG)
        assertTrue(feedback.play(FeedbackEvent.KEY))
        assertTrue(feedback.play(FeedbackEvent.GESTURE))
        assertEquals(listOf(FeedbackEvent.KEY to .27f, FeedbackEvent.GESTURE to .9f), output.scaled)
        output.intensity = false
        assertTrue(feedback.play(FeedbackEvent.GESTURE))
        assertEquals(listOf(FeedbackEvent.GESTURE), output.system)
        assertFalse(KeyboardHaptics(Output(available = false), { 100L }).play(FeedbackEvent.KEY))
    }

    @Test fun disabledCategoriesAndRapidRepeatDoNotReachPlatform() {
        val output = Output()
        var time = 100L
        val feedback = KeyboardHaptics(output, { time })
        feedback.settings = HapticSettings(keys = false, repeatDelete = true, trackpad = true, cursor = true)
        assertFalse(feedback.play(FeedbackEvent.KEY))
        assertTrue(feedback.play(FeedbackEvent.DELETE_REPEAT))
        assertTrue(feedback.play(FeedbackEvent.CURSOR))
        time += 45
        assertFalse(feedback.play(FeedbackEvent.DELETE_REPEAT))
        assertFalse(feedback.play(FeedbackEvent.CURSOR))
        time += 45
        assertTrue(feedback.play(FeedbackEvent.DELETE_REPEAT))
        feedback.settings = feedback.settings.copy(enabled = false)
        assertFalse(feedback.play(FeedbackEvent.ACTION))
        assertEquals(3, output.system.size)
    }

    @Test fun routedTapModifierAndSwipesEmitExactlyOneEffectPerAction() {
        val driver = TestDriver()
        val session = EngineSession(::prepared) { _, _ -> driver }
        session.switchLanguage("en-US")
        val output = mutableListOf<FeedbackEvent>()
        val router = InputRouter(session, {}, {}, {}, feedback = { output += it })
        fun gesture(type: GestureType, keyType: Int = 1) {
            router.dispatch(Gesture(type, Touch(Point(80f, 50f), driver.letter.copy(type = keyType)),
                Touch(Point(0f, 50f), driver.letter.copy(type = keyType)), 37))
        }
        gesture(GestureType.DOWN)
        gesture(GestureType.TAP)
        gesture(GestureType.UP)
        gesture(GestureType.DOWN, 2)
        gesture(GestureType.TAP, 2)
        gesture(GestureType.LEFT)
        driver.consumed = true
        gesture(GestureType.RIGHT)
        gesture(GestureType.MOVE)
        assertEquals(listOf(FeedbackEvent.KEY, FeedbackEvent.KEY, FeedbackEvent.GESTURE, FeedbackEvent.GESTURE), output)
    }
}
