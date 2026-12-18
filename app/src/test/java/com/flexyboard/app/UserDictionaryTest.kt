package com.flexyboard.app

import com.flexyboard.app.engine.DictionaryResult
import com.flexyboard.app.engine.UserDictionary
import com.flexyboard.app.engine.WordOrigin
import org.junit.Assert.*
import org.junit.Test

class UserDictionaryTest {
    private class Storage {
        var entries = emptyMap<String, WordOrigin>()
        var writes = 0

        fun owner() = UserDictionary({ entries }) { update ->
            val copy = entries.toMutableMap()
            update(copy)
            if (copy != entries) {
                entries = copy
                writes++
            }
        }
    }

    @Test fun nativeChangesSurviveOwnerRecreationAndStayPerLanguage() {
        val english = Storage()
        val russian = Storage()
        english.owner().changed(0, "sample", false)
        english.owner().changed(2, "learned", false)
        russian.owner().changed(0, "пример", false)
        assertEquals(setOf("sample", "learned"), english.owner().words())
        english.owner().changed(1, "sample", false)
        assertEquals(setOf("learned"), english.owner().words())
        assertEquals(setOf("пример"), russian.owner().words())
    }

    @Test fun explicitEnteredEventAndDuplicateNativeNotificationKeepOneExactWord() {
        val storage = Storage()
        val dictionary = storage.owner()
        dictionary.changed(0, "Qevzuntral", false)
        dictionary.changed(0, "Qevzuntral", false)
        assertEquals(mapOf("Qevzuntral" to WordOrigin.MANUAL), storage.entries)
        assertEquals(1, storage.writes)
        dictionary.changed(1, "Qevzuntral", false)
        assertTrue(storage.entries.isEmpty())
    }

    @Test fun privateAndInvalidNotificationsNeverWrite() {
        val storage = Storage().apply { entries = mapOf("existing" to WordOrigin.EXISTING) }
        val owner = storage.owner()
        for (kind in 0..2) owner.changed(kind, "secret", true)
        owner.changed(99, "unknown", false)
        owner.changed(0, null, false)
        owner.changed(0, "", false)
        assertEquals(0, storage.writes)
        assertEquals(setOf("existing"), owner.words())
    }

    @Test fun editingPreservesCaseAndRejectsDuplicateAndInvalidInput() {
        val owner = Storage().owner()
        assertEquals(DictionaryResult.SAVED, owner.save("Жавпуксент"))
        assertEquals(DictionaryResult.SAVED, owner.save("École"))
        assertEquals(DictionaryResult.DUPLICATE, owner.save("École", previous = "Жавпуксент"))
        for (invalid in listOf("two words", "a\nb", "a\rb", "a\u0000b", "a\u202Eb", "42", "-a", "a".repeat(65))) {
            assertEquals(DictionaryResult.INVALID, owner.save(invalid))
        }
        assertEquals(DictionaryResult.SAVED, owner.save("Qev-Züntral", previous = "Жавпуксент"))
        assertEquals(setOf("Qev-Züntral", "École"), owner.words())
        assertEquals(DictionaryResult.MISSING, owner.save("Example", previous = "Жавпуксент"))
        owner.remove(setOf("Qev-Züntral"))
        assertEquals(setOf("École"), owner.words())
        owner.clear()
        assertTrue(owner.words().isEmpty())
    }

    @Test fun disabledLearningAndManualFlagOnlyRejectTheirOwnNativeEvents() {
        val owner = Storage().owner()
        owner.changed(2, "learn", false, learning = false)
        owner.changed(0, "manual", false, manual = false)
        owner.changed(2, "learned", false)
        owner.changed(0, "manual", false, learning = false)
        owner.changed(2, "manual", false)
        assertEquals(mapOf("learned" to WordOrigin.LEARNED, "manual" to WordOrigin.MANUAL), owner.entries())
    }

    @Test fun staleOwnerCannotUndoAConcurrentSaveOrRemoval() {
        val storage = Storage()
        val ime = storage.owner()
        val activity = storage.owner()
        val empty = ime.entries()
        activity.save("Retained")
        ime.changed(1, "Retained", false, expected = empty)
        assertEquals(setOf("Retained"), ime.words())
        val old = ime.entries()
        activity.remove(setOf("Retained"))
        ime.changed(2, "Retained", false, expected = old)
        ime.changed(2, "Other", false, expected = old)
        assertEquals(mapOf("Other" to WordOrigin.LEARNED), activity.entries())
    }
}
