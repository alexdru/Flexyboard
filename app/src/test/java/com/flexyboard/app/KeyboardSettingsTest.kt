package com.flexyboard.app

import com.flexyboard.app.engine.*
import com.flexyboard.app.input.*
import com.flexyboard.app.ui.InputToggle
import com.flexyboard.app.ui.LastLanguageException
import com.flexyboard.app.ui.SettingsEdit
import com.flexyboard.app.ui.theme.ThemeMode
import org.junit.Assert.*
import org.junit.Test

class KeyboardSettingsTest {
    @Test fun fieldEditUsesLatestActiveLanguageAndPool() {
        val beforeImeChange = KeyboardSettings(enabled = listOf("ru-RU", "en-US"), active = "en-US")
        val afterImeChange = beforeImeChange.withActiveLanguage("ru-RU")!!
        val changed = SettingsEdit.Input(InputToggle.AUTOCORRECTION, false).apply(afterImeChange)
        assertEquals(listOf("ru-RU", "en-US"), changed.enabled)
        assertEquals("ru-RU", changed.active)
        assertFalse(changed.autocorrection)
    }

    @Test fun lastLanguageCheckUsesLatestEnabledPool() {
        val latest = KeyboardSettings(enabled = listOf("ru-RU"), active = "ru-RU")
        assertThrows(LastLanguageException::class.java) { SettingsEdit.Language("ru-RU", false).apply(latest) }
    }

    @Test fun resettingInputKeepsAppearanceAndOnboarding() {
        val state = KeyboardSettings(themeMode = ThemeMode.DARK, dynamicColor = false,
            onboardingComplete = true, autocorrection = false)
        assertEquals(state.copy(autocorrection = true), state.resetInput())
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromId("unknown"))
    }

    @Test fun outerPaddingIsIndependentOfVisualKeySpacing() {
        val defaults = KeyboardAppearance()
        assertEquals(5, defaults.outerPaddingDp)
        assertEquals(0, defaults.copy(outerPaddingDp = -1).normalized().outerPaddingDp)
        val larger = defaults.copy(outerPaddingDp = 20).normalized()
        assertEquals(12, larger.outerPaddingDp)
        assertEquals(defaults.insetDp, larger.insetDp)
    }

    @Test fun backspaceUndoDefaultsOffAndResetReturnsToOff() {
        assertFalse(KeyboardSettings().backspaceUndo)
        assertFalse(KeyboardSettings().nativeOptions.backspaceUndo)
        val enabled = KeyboardSettings(backspaceUndo = true)
        assertTrue(enabled.nativeOptions.backspaceUndo)
        assertFalse(enabled.resetInput().nativeOptions.backspaceUndo)
    }

    @Test fun appLocaleChoiceKeepsTheLocalKeyboardPoolAndActiveLanguage() {
        val state = KeyboardSettings(enabled = listOf("ru-RU", "en-US"), active = "ru-RU")
        val edited = SettingsEdit.LegacyAppLanguage(AppLanguage.ENGLISH).apply(state)
        assertEquals(state.copy(legacyAppLanguage = AppLanguage.ENGLISH), edited.normalized())
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromTag("en-US"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTag(""))
    }
    @Test fun unsupportedLocaleUsesSystemAppLanguage() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTag("de-DE"))
        assertEquals(AppLanguage.RUSSIAN, AppLanguage.fromTag("ru-RU"))
    }
    @Test fun localLanguageUpdatesOnlyEnabledLanguageAndSurvivesNormalization() {
        val settings = KeyboardSettings(active = "en-US")
        assertEquals("ru-RU", settings.withActiveLanguage("ru-RU")!!.normalized().active)
        assertNull(settings.withActiveLanguage(null))
        assertNull(settings.withActiveLanguage("fr-FR"))
        assertNull(settings.copy(enabled = listOf("en-US")).withActiveLanguage("ru-RU"))
    }
    @Test fun enabledPoolIsOrderedUniqueAvailableAndNeverEmpty() {
        val state = KeyboardSettings(enabled = listOf("xx", "ru-RU", "ru-RU", "en-US"), active = "xx").normalized()
        assertEquals(listOf("ru-RU", "en-US"), state.enabled); assertEquals("ru-RU", state.active)
        assertEquals(listOf("en-US"), KeyboardSettings(enabled = emptyList()).normalized().enabled)
    }
    @Test fun directionWrapsAndSingleLanguageStaysActive() {
        assertEquals("ru-RU", KeyboardSettings().next(true))
        assertEquals("ru-RU", KeyboardSettings().next(false))
        assertEquals("ru-RU", KeyboardSettings(listOf("ru-RU"), "ru-RU").next(true))
    }
    @Test fun repeatedPunctuationMappingIsInverted() {
        assertFalse(KeyboardSettings(repeatedPunctuation = true).tripleSpaceAddsSpace)
        assertTrue(KeyboardSettings(repeatedPunctuation = false).tripleSpaceAddsSpace)
    }
    @Test fun spaceFallbackUsesEnabledPoolAndIndependentTypingOption() {
        val driver = TestDriver()
        val session = EngineSession(::prepared) { _, _ -> driver }
        session.switchLanguage("en-US"); driver.calls.clear()
        var switches = 0
        val router = InputRouter(session, { switches++ }, {}, {})
        val touch = Touch(Point(0f, 0f), driver.letter.copy(type = 5))
        fun right() = router.dispatch(Gesture(GestureType.RIGHT, touch, touch))
        right(); assertEquals(1, switches)
        router.settings = KeyboardSettings(enabled = listOf("en-US")); right()
        assertEquals(1, switches); assertEquals("space", driver.calls.last())
        router.settings = router.settings.copy(typingGesture = false); driver.calls.clear(); right()
        assertEquals(listOf("swipe"), driver.calls)
    }
    @Test fun sensitivityUsesStableIdsAndDefaultsForUnknownValues() {
        for (level in SwipeSensitivity.entries) assertEquals(level, SwipeSensitivity.fromId(level.id))
        for (invalid in listOf(null, "", "NaN", "99", "HIGHER")) {
            assertEquals(SwipeSensitivity.STANDARD, SwipeSensitivity.fromId(invalid))
        }
    }

    @Test fun sensitivityScalesOnlyTheOriginalFlingThresholds() {
        val router = InputRouter(EngineSession(::prepared) { _, _ -> TestDriver() }, {}, {}, {})
        router.width = 1080f
        router.height = 630f
        assertEquals(1080f * .1f, router.thresholdX, 0f)
        assertEquals(630f * .1f, router.thresholdY, 0f)
        val dragLength = router.dragLength
        for ((level, factor) in listOf(SwipeSensitivity.LOWER to 1.2f, SwipeSensitivity.HIGHER to .8f)) {
            router.settings = router.settings.copy(swipeSensitivity = level)
            assertEquals(1080f * .1f * factor, router.thresholdX, 0f)
            assertEquals(630f * .1f * factor, router.thresholdY, 0f)
            assertEquals(dragLength, router.dragLength, 0f)
        }
    }

    @Test fun resettingTypingOptionsPreservesOrderedLanguagesAndActive() {
        val configured = KeyboardSettings(enabled = listOf("ru-RU", "en-US"), active = "ru-RU",
            languageGesture = false, typingGesture = false, dragHold = true, backspaceUndo = false,
            repeatedPunctuation = true, doubleSpacePunctuation = false,
            swipeSensitivity = SwipeSensitivity.LOWER, autocorrection = false)
        assertEquals(NativeTypingOptions(false, false, false), configured.nativeOptions)
        assertEquals(KeyboardSettings(enabled = listOf("ru-RU", "en-US"), active = "ru-RU"), configured.resetInput())
        assertEquals(NativeTypingOptions(), configured.resetInput().nativeOptions)
    }
}
