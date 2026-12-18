package com.flexyboard.app.extensions

import android.text.InputType
import com.flexyboard.app.editor.EditorActionDispatcher
import com.flexyboard.app.editor.ExtensionAction
import com.flexyboard.app.engine.FieldPolicy
import com.flexyboard.app.engine.ToolbarAction
import com.flexyboard.app.engine.ToolbarSettings
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ExtensionContractsTest {
    @Test fun stablePageIdsOrderAndWrapping() {
        assertEquals(listOf("predictions", "editing", "numbers", "quick", "emoji", "clipboard", "snippets"), ExtensionPageId.entries.map { it.id })
        val options = ExtensionSettings(
            order = listOf(ExtensionPageId.EMOJI, ExtensionPageId.NUMBERS),
            enabled = setOf(ExtensionPageId.NUMBERS, ExtensionPageId.EMOJI),
            remember = true,
            lastPage = ExtensionPageId.NUMBERS
        ).normalized()
        val controller = ExtensionBarController()
        controller.configure(options, null)
        assertEquals(listOf(ExtensionPageId.EMOJI, ExtensionPageId.NUMBERS), controller.pages)
        assertEquals(ExtensionPageId.NUMBERS, controller.current)
        assertNull(controller.neighbor(1))
        controller.configure(options.copy(wrap = true), null)
        assertEquals(ExtensionPageId.EMOJI, controller.neighbor(1))
        assertTrue(controller.select(ExtensionPageId.EMOJI))
        val privateEditor = ExtensionContext(InputType.TYPE_CLASS_TEXT, FieldPolicy(privateField = true))
        controller.configure(options, privateEditor)
        assertEquals(ExtensionPageId.NUMBERS, controller.current)
        assertFalse(controller.select(ExtensionPageId.EMOJI))
        assertNull(controller.neighbor(-1))
    }

    @Test fun predictionsAreFirstAndRemainAvailableWithoutAdditionalPages() {
        val settings = ExtensionSettings()
        val controller = ExtensionBarController()
        controller.configure(settings, null)
        assertEquals(ExtensionPageId.PREDICTIONS, controller.current)
        assertEquals(ExtensionPageId.EDITING, controller.neighbor(1))
        controller.configure(settings.copy(enabled = emptySet()), null)
        assertEquals(listOf(ExtensionPageId.PREDICTIONS), controller.pages)
    }

    @Test fun migratedToolbarKeepsVisibilityDensityAndExplicitActions() {
        val options = ExtensionSettings.fromToolbar(ToolbarSettings(false, true, setOf(ToolbarAction.CURSOR)))
        assertFalse(options.visible)
        assertEquals(48, options.heightDp)
        assertEquals(listOf(EditingAction.LEFT, EditingAction.RIGHT), options.editing)
        assertFalse(options.languageButton)
        assertFalse(ExtensionPageId.EMOJI in options.enabled)
    }

    @Test fun pageGestureDistinguishesTapVerticalCancellationAndHorizontalTravel() {
        val gesture = PageGesture(8f)
        gesture.down(50f, 20f)
        assertEquals(3f, gesture.move(53f, 19f))
        assertEquals(PageGesture.State.TAP, gesture.state)
        assertEquals(-16f, gesture.move(34f, 19f))
        assertEquals(PageGesture.State.SWIPE, gesture.state)
        gesture.cancel()
        gesture.move(200f, 20f)
        assertEquals(PageGesture.State.CANCELLED, gesture.state)
        gesture.down(100f, 20f)
        gesture.move(101f, 50f)
        gesture.move(15f, 50f)
        assertEquals(PageGesture.State.CANCELLED, gesture.state)
    }

    @Test fun privacyAndEditorAdmissionPreserveNumberInput() {
        val password = ExtensionContext(InputType.TYPE_CLASS_NUMBER, FieldPolicy(textType = 1, privateField = true))
        assertTrue(EditorActionDispatcher.admitted(password, ExtensionAction.Digit('9')))
        assertFalse(EditorActionDispatcher.admitted(password, ExtensionAction.Digit('x')))
        assertFalse(EditorActionDispatcher.admitted(password, ExtensionAction.Edit(EditingAction.COPY)))
        assertTrue(EditorActionDispatcher.admitted(password, ExtensionAction.Edit(EditingAction.PASTE)))
        assertFalse(EditorActionDispatcher.admitted(password, ExtensionAction.Emoji("❤️")))
        assertFalse(EditorActionDispatcher.admitted(password, ExtensionAction.EmojiDelete))
        val noLearning = ExtensionContext(InputType.TYPE_CLASS_TEXT, FieldPolicy(privateField = true))
        assertFalse(EditorActionDispatcher.admitted(noLearning, ExtensionAction.Emoji("😀")))
        assertTrue(EditorActionDispatcher.admitted(noLearning, ExtensionAction.Edit(EditingAction.COPY)))
    }

    @Test fun dispatcherRejectsStaleEpochAndGenerationBeforeAddressingEditor() {
        val connection = java.lang.reflect.Proxy.newProxyInstance(
            android.view.inputmethod.InputConnection::class.java.classLoader,
            arrayOf(android.view.inputmethod.InputConnection::class.java)
        ) { _, _, _ -> error("stale connection was addressed") } as android.view.inputmethod.InputConnection
        val lease = com.flexyboard.app.editor.EditorLease(connection, 8, 3)
        val dispatcher = EditorActionDispatcher({ lease }, { error("stale lease reached policy") },
            { null }, { error("stale lease synchronized") })
        assertFalse(dispatcher.dispatch(lease.copy(epoch = 2), ExtensionAction.Digit('1')))
        assertFalse(dispatcher.dispatch(lease.copy(generation = 7), ExtensionAction.Digit('1')))
    }

    @Test fun catalogIncludesCompleteSequencesAndLocalizedQueries() {
        val catalog = File("src/main/assets/emoji/catalog.tsv").bufferedReader().use(EmojiCatalog::parse)
        assertEquals(3963, catalog.all.size)
        assertEquals(2143, catalog.bases.size)
        assertEquals(9, catalog.categories.size)
        val heart = catalog.byGlyph.getValue("❤️")
        assertTrue(heart in catalog.search("RED HEART"))
        assertTrue(heart in catalog.search("красное сердце"))
        assertTrue(catalog.search("laughing").isNotEmpty())
        assertTrue(catalog.search("машина").isNotEmpty())
        assertTrue(catalog.search("собака").isNotEmpty())
        assertTrue(catalog.search("огонь").isNotEmpty())
        assertEquals("👍🏽", catalog.preferred(catalog.byGlyph.getValue("👍"), 3).glyph)
        assertTrue(catalog.variants(catalog.byGlyph.getValue("🤝")).any { it.glyph == "🫱🏻‍🫲🏿" })
        assertTrue(catalog.variants(catalog.byGlyph.getValue("🧑‍⚕️")).any { it.glyph == "👩‍⚕️" })
        val sequences = listOf("🇬🇧", "👨‍👩‍👧‍👦", "👍🏽")
        sequences.forEach { assertEquals(it, catalog.search(it).single().glyph) }
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateSequencesFailCatalogValidation() {
        ("0\t😀\t\t\tGrinning face\t\t\t\n".repeat(2)).reader().buffered().use(EmojiCatalog::parse)
    }

    @Test fun historyKeepsSequenceIdentityAndFavoritesIndependent() {
        val options = ExtensionSettings(historySize = 12).used("👍").used("👍🏽").used("👍")
            .favorite("👍🏽").favorite("❤️").favorite("❤️")
        assertEquals(listOf("👍", "👍🏽"), options.recents)
        assertEquals(listOf("👍🏽"), options.favorites)
        assertEquals(options.recents, options.copy(history = false).used("🇬🇧").recents)
        val withOverflow = (0..30).fold(options) { state, n -> state.used((0x1F600 + n).toCharSequence()) }
        assertEquals(12, withOverflow.recents.size)
    }

    private fun Int.toCharSequence(): String = String(Character.toChars(this))
}
