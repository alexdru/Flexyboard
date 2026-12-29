package com.flexyboard.app.editor

import android.text.Selection as AndroidSelection
import android.text.SpannableStringBuilder
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.SurroundingText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import flexyboard.engine.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KotlinEditorContractTest {
    @Test fun partialEditIsAcknowledgedWithoutReplayOrWritingToSuccessor() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val buffer = SpannableStringBuilder()
        AndroidSelection.setSelection(buffer, 0)
        val connection = object : BaseInputConnection(View(context), true) {
            var attempts = 0
            override fun getEditable() = buffer
            override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int) =
                SurroundingText(buffer.toString(), AndroidSelection.getSelectionStart(buffer),
                    AndroidSelection.getSelectionEnd(buffer), 0)

            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
                attempts++
                buffer.replace(0, buffer.length, text)
                AndroidSelection.setSelection(buffer, buffer.length)
                return false
            }
        }
        var active: BaseInputConnection? = connection
        val editor = KotlinEditor({ active }, connection, EditorOwner(1), EditorInfo(), readText = true)
        val engine = InputEngine(IndexedLanguageModel(emptyList()))
        val before = editor.snapshot()
        val version = engine.start(before)
        val plan = checkNotNull(engine.dispatch(version, EngineAction.Type("a")).edit)
        val applied = editor.apply(plan, before)
        assertEquals(AckStatus.PARTIAL, applied.status)
        assertFalse(engine.acknowledge(applied).accepted)
        assertFalse(engine.acknowledge(applied).accepted)
        assertNull(engine.dispatch(version, EngineAction.Type("a")).edit)
        assertEquals("a", buffer.toString())
        assertEquals(1, connection.attempts)
        val next = checkNotNull(engine.dispatch(checkNotNull(engine.version), EngineAction.Type("b")).edit)
        active = BaseInputConnection(View(context), true)
        assertEquals(AckStatus.CONNECTION_CHANGED, editor.apply(next, checkNotNull(applied.snapshot)).status)
        assertEquals("a", buffer.toString())
    }

    @Test fun restrictedSnapshotDoesNotReadEditorText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val connection = object : BaseInputConnection(View(context), true) {
            override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText =
                error("Private connection received a context request")
        }
        val info = EditorInfo().apply { initialSelStart = 212345; initialSelEnd = 212346 }
        val editor = KotlinEditor({ connection }, connection, EditorOwner(1), info, readText = false)
        val snapshot = editor.snapshot()
        assertNull(snapshot.window)
        assertEquals(flexyboard.engine.Selection(212345, 212346), snapshot.selection)
    }
}
