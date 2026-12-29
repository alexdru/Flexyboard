package com.flexyboard.app.editor

import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import flexyboard.engine.*
import flexyboard.engine.EditorSnapshot

/** A transaction is tied to one connection and acknowledged even after a partial application. */
internal class KotlinEditor(
    private val current: () -> InputConnection?,
    private val connection: InputConnection,
    private val owner: EditorOwner,
    private val info: EditorInfo,
    private val readText: Boolean,
) {
    private var revision = 0L
    private var lastPlan = -1L
    private var observedSelection = selection(info.initialSelStart, info.initialSelEnd)
    private var composing: TextRange? = null
    val hasComposing get() = composing != null
    val active get() = current() === connection

    fun snapshot(): EditorSnapshot {
        val window = if (active && readText) runCatching { readWindow() }.getOrNull() else null
        return EditorSnapshot(owner, Revision(revision), window?.first ?: observedSelection,
            composing, window?.second)
    }

    private fun readWindow(): Pair<Selection, TextWindow>? {
        val around = connection.getSurroundingText(CONTEXT, CONTEXT, 0)
        if (around != null) {
            fragment(around.text, around.offset, around.selectionStart, around.selectionEnd)?.let { return it }
        }
        val extracted = connection.getExtractedText(ExtractedTextRequest().apply {
            hintMaxChars = SNAPSHOT_LIMIT
        }, 0) ?: return null
        if (extracted.partialStartOffset >= 0) return null
        return fragment(extracted.text, extracted.startOffset, extracted.selectionStart, extracted.selectionEnd)
    }

    fun external(start: Int, end: Int, reportedComposing: TextRange? = null): EditorSnapshot {
        observedSelection = selection(start, end)
        composing = reportedComposing.takeIf { readText }
        revision++
        return snapshot()
    }

    fun rebase(snapshot: EditorSnapshot): EditorSnapshot {
        revision++
        observedSelection = snapshot.selection
        return snapshot.copy(revision = Revision(revision))
    }

    fun finish() {
        if (active && composing != null) connection.finishComposingText()
        composing = null
    }

    fun apply(plan: EditPlan, before: EditorSnapshot): EditAck {
        fun ack(status: AckStatus, after: EditorSnapshot?) = EditAck(plan.id, plan.version, status, after)
        if (!active) return ack(AckStatus.CONNECTION_CHANGED, null)
        if (plan.id <= lastPlan || before.revision.value != revision || before.owner != plan.version.owner ||
            before.revision != plan.version.revision ||
            before.selection != plan.selection || before.composing != plan.composing) {
            return ack(AckStatus.REFUSED, before)
        }
        val replacement = plan.operations.firstOrNull() as? EditorOperation.Replace
        if (replacement != null && before.window?.read(replacement.range) != replacement.expected) {
            return ack(AckStatus.REFUSED, before)
        }
        lastPlan = plan.id

        val target = (plan.operations.getOrNull(1) as? EditorOperation.SetComposing)?.range
        var status = AckStatus.APPLIED
        var began = false
        try {
            began = connection.beginBatchEdit()
            for ((index, operation) in plan.operations.withIndex()) {
                if (!active) break
                val applied = when {
                    operation is EditorOperation.Replace -> replace(operation, target, before.window)
                    replacement != null && index == 1 && operation is EditorOperation.SetComposing -> true
                    else -> execute(operation, before.selection)
                }
                if (!applied) {
                    status = AckStatus.PARTIAL
                    break
                }
            }
        } catch (_: RuntimeException) {
            status = AckStatus.PARTIAL
        } finally {
            if (began) {
                try { connection.endBatchEdit() } catch (_: RuntimeException) { status = AckStatus.PARTIAL }
            }
        }
        if (!active) return ack(AckStatus.CONNECTION_CHANGED, null)
        if (status == AckStatus.PARTIAL) runCatching { finish() }
        revision++
        val after = snapshot()
        observedSelection = after.selection
        return ack(status, after)
    }

    private fun replace(operation: EditorOperation.Replace, target: TextRange?, window: TextWindow?): Boolean {
        val (range, _, value) = operation
        val prefix = target?.takeIf { it.end == range.start + value.length && it.start <= range.start }
            ?.let { window?.read(TextRange(it.start, range.start)) }
        if (target != null && prefix != null && target.length > 0) {
            val replaced = TextRange(target.start, range.end)
            if (composing != replaced) {
                if (replaced.length == 0) {
                    if (!clearComposition() || !active) return false
                } else {
                    if (!connection.setComposingRegion(replaced.start, replaced.end) || !active) return false
                    composing = replaced
                }
            }
            composing = target
            if (!connection.setComposingText(prefix + value, 1)) return false
        } else {
            if (!clearComposition() || !active || !connection.setSelection(range.start, range.end) ||
                !active || !connection.commitText(value, 1)) return false
            if (target != null && !setComposing(target)) return false
        }
        observedSelection = Selection(range.start + value.length)
        return true
    }

    private fun setComposing(range: TextRange?): Boolean {
        if (range == composing) return true
        val changed = if (range == null) connection.finishComposingText()
        else connection.setComposingRegion(range.start, range.end)
        if (changed) composing = range
        return changed
    }

    private fun clearComposition() = setComposing(null)

    private fun execute(operation: EditorOperation, selection: Selection?): Boolean = when (operation) {
        is EditorOperation.Replace -> error("Replace must be the first operation")
        is EditorOperation.SetComposing -> setComposing(operation.range)
        is EditorOperation.SetSelection -> connection.setSelection(operation.selection.anchor, operation.selection.focus)
            .also { if (it) observedSelection = operation.selection }
        is EditorOperation.InsertLiteral -> insert(operation.text)
        EditorOperation.DeleteBackward -> delete(selection, false)
        EditorOperation.DeleteWordBackward -> delete(selection, true)
        is EditorOperation.MoveCursor -> {
            val modifier = if (operation.extend) KeyEvent.META_SHIFT_ON else 0
            val code = if (operation.steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            (0 until kotlin.math.abs(operation.steps.toLong()).coerceAtMost(100).toInt()).all {
                active && key(code, modifier)
            }
        }
        is EditorOperation.PerformAction -> {
            if (info.actionId != 0 && info.actionLabel != null) connection.performEditorAction(info.actionId)
            else if (operation.action != EditorAction.ENTER)
                connection.performEditorAction(info.imeOptions and EditorInfo.IME_MASK_ACTION)
            else if (info.inputType != 0 && info.inputType and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0)
                connection.commitText("\n", 1)
            else key(KeyEvent.KEYCODE_ENTER)
        }
    }

    private fun insert(value: String): Boolean {
        if (!clearComposition() || !active) return false
        if (info.inputType == 0) {
            val events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(value.toCharArray())
            if (events != null) return events.all { active && connection.sendKeyEvent(it) }
        }
        return connection.commitText(value, 1)
    }

    private fun delete(selection: Selection?, word: Boolean): Boolean {
        if (!clearComposition() || !active) return false
        if (selection?.collapsed == false) return connection.commitText("", 1)
        if (!readText || word) return key(KeyEvent.KEYCODE_DEL, if (word && readText) KeyEvent.META_CTRL_ON else 0)
        if (selection == null) return key(KeyEvent.KEYCODE_DEL)
        return connection.deleteSurroundingTextInCodePoints(1, 0)
    }

    private fun key(code: Int, modifiers: Int = 0): Boolean {
        val time = android.os.SystemClock.uptimeMillis()
        val down = connection.sendKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 0, modifiers))
        val up = active && connection.sendKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, code, 0, modifiers))
        return down && up
    }

    private fun fragment(text: CharSequence?, offset: Int, start: Int, end: Int): Pair<Selection, TextWindow>? {
        if (text == null || text.length > SNAPSHOT_LIMIT || offset < 0 ||
            offset > Int.MAX_VALUE - text.length || start !in 0..text.length || end !in 0..text.length ||
            offset + maxOf(start, end) > SNAPSHOT_LIMIT) return null
        // A fragment can end at its selection even when the editor has more text.
        val verifiedEnd = maxOf(start, end) == text.length &&
            connection.getTextAfterCursor(1, 0)?.isEmpty() == true
        return Selection(offset + start, offset + end) to
            TextWindow(offset, text.toString(), truncatedRight = !verifiedEnd)
    }

    companion object {
        private const val CONTEXT = 2048

        fun selection(start: Int, end: Int): Selection? =
            if (start >= 0 && end >= 0) Selection(start, end) else null
    }
}
