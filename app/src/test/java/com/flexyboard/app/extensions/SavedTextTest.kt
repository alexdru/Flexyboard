package com.flexyboard.app.extensions

import android.text.InputType
import com.flexyboard.app.editor.EditorActionDispatcher
import com.flexyboard.app.editor.ExtensionAction
import com.flexyboard.app.engine.FieldPolicy
import com.flexyboard.app.engine.KeyShape
import com.flexyboard.app.input.hardSignAlternative
import org.junit.Assert.*
import org.junit.Test

class SavedTextTest {
    @Test fun historyDefaultsToOffAndKeepsRecentIdsWhenCopiedAgain() {
        assertTrue(ClipHistory().record("ignored", 10).clips.isEmpty())
        val first = ClipHistory(enabled = true).record("Кириллица\n👨‍👩‍👧‍👦", 123)
        val duplicate = first.record(first.clips.single().text, 456).clips.single()
        assertEquals(first.clips.single().id, duplicate.id)
        assertEquals(123L, duplicate.created)
        assertEquals(456L, duplicate.copied)
        assertTrue(first.copy(enabled = false).cleaned(456).clips.isEmpty())
    }

    @Test fun expiryAndLimitsApplySeparatelyToPinnedAndRecentClips() {
        val history = ClipHistory(enabled = true, limit = 2, retention = ClipRetention.HOUR)
            .record("first", 1)
        val pinned = history.togglePin(history.clips.single().id)
        val latest = pinned.record("expired", 10).record("older", 3_600_020)
            .record("newer", 3_600_030).record("latest", 3_600_040)
        assertEquals(listOf("first", "latest", "newer"), latest.clips.map { it.text })
        val unpinned = latest.togglePin(latest.clips.first().id).cleaned(3_600_040)
        assertEquals(listOf("latest", "newer"), unpinned.clips.map { it.text })
        val full = (1..MAX_PINNED_CLIPS).fold(history.copy(clips = emptyList())) { value, n ->
            val withClip = value.record(n.toString(), n.toLong())
            withClip.togglePin(withClip.clips.first { !it.pinned }.id)
        }
        val overflow = full.record("overflow", 100)
        assertEquals(overflow, overflow.togglePin(overflow.clips.last().id))
        assertEquals(MAX_PINNED_CLIPS + 1, overflow.clips.size)
    }

    @Test fun storedTextIsUnavailableInPrivateEditorsAndNoSuggestionsDoesNotDisableEditing() {
        val text = ExtensionAction.SavedText("👨‍👩‍👧‍👦")
        val password = ExtensionContext(InputType.TYPE_CLASS_TEXT, FieldPolicy(textType = 1, privateField = true))
        val noLearning = ExtensionContext(InputType.TYPE_CLASS_TEXT, FieldPolicy(privateField = true))
        val search = ExtensionContext(InputType.TYPE_CLASS_TEXT, FieldPolicy(textType = 4, allowComposing = false))
        for (privateEditor in listOf(password, noLearning)) {
            assertFalse(privateEditor.collectClips)
            assertFalse(EditorActionDispatcher.admitted(privateEditor, text))
            assertTrue(EditorActionDispatcher.admitted(privateEditor, ExtensionAction.Edit(EditingAction.PASTE)))
            assertFalse(ExtensionPageId.SNIPPETS in ExtensionRegistry.pages(ExtensionSettings(), privateEditor))
        }
        assertFalse(search.policy.showCandidates)
        assertTrue(EditorActionDispatcher.admitted(search, text))
        assertTrue(EditorActionDispatcher.admitted(search, ExtensionAction.Digit('5')))
        assertFalse(EditorActionDispatcher.admitted(search, ExtensionAction.SavedText(" ".repeat(MAX_SAVED_TEXT + 1))))
    }

    @Test fun supplementaryHardSignFollowsNativeSoftSignCase() {
        val key = KeyShape(1, 0, 1, 10f, 20f, 20f, 40f, listOf("ь"))
        assertEquals("ъ", hardSignAlternative("ru-RU", key))
        assertEquals("Ъ", hardSignAlternative("ru-RU", key.copy(labels = listOf("Ь"))))
        assertNull(hardSignAlternative("en-US", key))
        assertNull(hardSignAlternative("ru-RU", key.copy(labels = listOf("ъ"))))
    }
}
