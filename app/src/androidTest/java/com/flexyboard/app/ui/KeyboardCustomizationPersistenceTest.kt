package com.flexyboard.app.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flexyboard.app.engine.FeedbackIntensity
import com.flexyboard.app.engine.KeyFont
import com.flexyboard.app.engine.KeyWeight
import com.flexyboard.app.engine.KeyboardAppearance
import com.flexyboard.app.engine.KeyboardColor
import com.flexyboard.app.engine.KeyboardSettings
import com.flexyboard.app.engine.KeyboardTheme
import com.flexyboard.app.engine.ToolbarAction
import com.flexyboard.app.engine.ToolbarSettings
import com.flexyboard.app.engine.decodeKeyboardSettings
import com.flexyboard.app.engine.encodeKeyboardSettings
import com.flexyboard.app.ui.theme.AppearanceTokens
import com.flexyboard.app.ui.theme.ThemeMode
import com.flexyboard.app.ui.theme.customPalette
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeyboardCustomizationPersistenceTest {
    @Test fun migratesPreviousAppThemeAndKeepsIndependentKeyboardTheme() {
        val previous = JSONObject("""{"themeMode":"dark","dynamicColor":false,"active":"ru-RU","onboardingComplete":true}""")
        val original = decodeKeyboardSettings(previous, "en-US")
        assertEquals(ThemeMode.DARK, original.themeMode)
        assertEquals(KeyboardTheme.APP, original.appearance.theme)
        assertEquals("ru-RU", original.active)
        assertFalse(original.dynamicColor)
        val appearance = KeyboardAppearance(theme = KeyboardTheme.LIGHT, heightPercent = 120,
            font = KeyFont.CONDENSED, weight = KeyWeight.SEMIBOLD, backgrounds = false,
            colors = mapOf(KeyboardColor.ACCENT to 0xff162529.toInt()),
            toolbar = ToolbarSettings(false, true, setOf(ToolbarAction.CURSOR)))
        val edited = original.copy(appearance = appearance,
            haptics = original.haptics.copy(enabled = false, gestureIntensity = FeedbackIntensity.STRONG))
        val restored = decodeKeyboardSettings(JSONObject(encodeKeyboardSettings(edited).toString()), "en-US")
        assertEquals(edited, restored)
        assertEquals(288, restored.appearance.panelHeightDp)
        assertEquals(48, restored.appearance.toolbar.heightDp)
        assertEquals(original.copy(appearance = KeyboardAppearance()), restored.copy(haptics = original.haptics).let {
            SettingsEdit.KeyboardStyle { KeyboardAppearance() }.apply(it)
        })
    }

    @Test fun newInstallDefaultsAndExplicitNewFieldsRoundTrip() {
        val fresh = KeyboardSettings(active = "ru-RU")
        assertEquals(KeyboardTheme.FLEXYBOARD, fresh.appearance.theme)
        assertTrue(fresh.appearance.spaceLanguage)
        assertTrue(fresh.appearance.secondaryInput)
        val state = fresh.copy(appearance = fresh.appearance.copy(spaceLanguage = false, secondaryInput = false),
            legacyAppLanguage = com.flexyboard.app.engine.AppLanguage.ENGLISH)
        val revived = decodeKeyboardSettings(encodeKeyboardSettings(state), "en-US")
        assertEquals(state, revived)
    }

    @Test fun emojiJoinsLegacyDefaultToolbarAndRespectsAnExplicitOptOut() {
        val previous = JSONObject("""{"keyboardAppearance":{"toolbar":{
            "actions":["SELECT_ALL","COPY","CURSOR","PASTE","CUT","LANGUAGE"]
        }}}""")
        val migrated = decodeKeyboardSettings(previous, "en-US")
        assertTrue(ToolbarAction.EMOJI in migrated.appearance.toolbar.actions)
        val filtered = migrated.copy(appearance = migrated.appearance.copy(
            toolbar = migrated.appearance.toolbar.copy(
                actions = migrated.appearance.toolbar.actions - ToolbarAction.EMOJI
            )
        ))
        assertEquals(filtered, decodeKeyboardSettings(encodeKeyboardSettings(filtered), "en-US"))
        val legacySubset = JSONObject("""{"keyboardAppearance":{"toolbar":{"actions":["COPY"]}}}""")
        assertEquals(setOf(ToolbarAction.COPY), decodeKeyboardSettings(legacySubset, "en-US").appearance.toolbar.actions)
    }

    @Test fun extensionStateSurvivesConcurrentTypedEditsAndStoreReopen() {
        val app = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val directory = java.io.File(app.cacheDir, "extension-store-${System.nanoTime()}").apply { mkdir() }
        val context = object : android.content.ContextWrapper(app) {
            override fun getFilesDir() = directory
        }
        val store = com.flexyboard.app.engine.KeyboardSettingsStore(context)
        val workers = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            store.save(KeyboardSettings(active = "ru-RU"))
            val typing = workers.submit {
                store.update { it.copy(autocorrection = false, backspaceUndo = false) }
            }
            val emoji = workers.submit {
                store.update {
                    it.editExtensions { state ->
                        state.copy(remember = true, lastPage = com.flexyboard.app.extensions.ExtensionPageId.EMOJI)
                            .used("👨‍👩‍👧‍👦").favorite("🇬🇧")
                    }
                }
            }
            typing.get(5, java.util.concurrent.TimeUnit.SECONDS)
            emoji.get(5, java.util.concurrent.TimeUnit.SECONDS)
            val saved = com.flexyboard.app.engine.KeyboardSettingsStore(context).load()
            assertFalse(saved.autocorrection)
            assertFalse(saved.backspaceUndo)
            assertEquals("ru-RU", saved.active)
            assertEquals(listOf("👨‍👩‍👧‍👦"), saved.extensionBar.recents)
            assertEquals(listOf("🇬🇧"), saved.extensionBar.favorites)
            assertEquals(com.flexyboard.app.extensions.ExtensionPageId.EMOJI, saved.extensionBar.lastPage)
        } finally {
            workers.shutdownNow()
            directory.deleteRecursively()
        }
    }

    @Test fun customPaletteRejectsUnreadableText() {
        val original = AppearanceTokens.fallback(false)
        assertNull(customPalette(original, mapOf(KeyboardColor.TEXT to original.panel)))
        val changed = customPalette(original, mapOf(KeyboardColor.TEXT to 0xff131313.toInt()))
        assertEquals(0xff131313.toInt(), changed?.onSurface)
    }
}
