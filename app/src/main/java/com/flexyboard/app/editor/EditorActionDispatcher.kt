package com.flexyboard.app.editor

import android.icu.text.BreakIterator
import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import com.flexyboard.app.extensions.EditingAction
import com.flexyboard.app.extensions.ExtensionContext
import java.util.Locale

internal data class EditorLease(val connection: InputConnection, val generation: Long, val epoch: Long) {
    fun matches(other: EditorLease?) = other != null && connection === other.connection &&
        generation == other.generation && epoch == other.epoch
}

internal sealed interface ExtensionAction {
    data class Edit(val action: EditingAction) : ExtensionAction
    data class Digit(val value: Char) : ExtensionAction
    data class Emoji(val sequence: String) : ExtensionAction
    data object EmojiDelete : ExtensionAction
    data class SavedText(val value: String) : ExtensionAction
}

internal class EditorActionDispatcher(
    private val owner: () -> EditorLease?,
    private val field: () -> ExtensionContext,
    private val selection: () -> Pair<Int, Int>?,
    private val synchronize: () -> Unit,
    private val composing: () -> Boolean = { false }
) {
    fun dispatch(lease: EditorLease, action: ExtensionAction): Boolean {
        if (!lease.matches(owner()) || !admitted(field(), action)) return false
        val editor = lease.connection
        val applied = when (action) {
            is ExtensionAction.Edit -> edit(editor, action.action)
            is ExtensionAction.Digit -> insert(editor, action.value.toString())
            is ExtensionAction.Emoji -> insert(editor, action.sequence)
            ExtensionAction.EmojiDelete -> delete(editor)
            is ExtensionAction.SavedText -> insert(editor, action.value, lease)
        }
        if (!lease.matches(owner())) return false
        synchronize()
        return applied
    }

    private fun edit(editor: InputConnection, action: EditingAction): Boolean = when (action) {
        EditingAction.SELECT_ALL -> editor.performContextMenuAction(android.R.id.selectAll)
        EditingAction.COPY -> editor.performContextMenuAction(android.R.id.copy)
        EditingAction.CUT -> editor.performContextMenuAction(android.R.id.cut)
        EditingAction.PASTE -> editor.performContextMenuAction(android.R.id.paste)
        EditingAction.LEFT -> key(editor, KeyEvent.KEYCODE_DPAD_LEFT)
        EditingAction.RIGHT -> key(editor, KeyEvent.KEYCODE_DPAD_RIGHT)
    }

    private fun insert(editor: InputConnection, text: String, lease: EditorLease? = null): Boolean {
        editor.beginBatchEdit()
        try {
            val composingFinished = editor.finishComposingText()
            if (lease != null && (!lease.matches(owner()) || !admitted(field(), ExtensionAction.SavedText(text)) ||
                    !composingFinished && composing())) return false
            return editor.commitText(text, 1)
        } finally {
            editor.endBatchEdit()
        }
    }

    private fun delete(editor: InputConnection): Boolean {
        // A selected range is replaced through the editor. Only inspect a small window at a caret.
        editor.beginBatchEdit()
        try {
            editor.finishComposingText()
            val (start, end) = selection() ?: return key(editor, KeyEvent.KEYCODE_DEL)
            if (start != end) return editor.commitText("", 1)
            val left = editor.getTextBeforeCursor(128, 0)
            val right = editor.getTextAfterCursor(128, 0)
            if (left != null && right != null) {
                val count = graphemeBefore(left.toString() + right, left.length)
                if ((count in 1 until left.length || count > 0 && left.length == start) &&
                    editor.deleteSurroundingText(count, 0)) return true
            }
            return key(editor, KeyEvent.KEYCODE_DEL)
        } finally {
            editor.endBatchEdit()
        }
    }

    private fun key(editor: InputConnection, code: Int): Boolean {
        val down = editor.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        val up = editor.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return down || up
    }

    companion object {
        fun admitted(field: ExtensionContext, action: ExtensionAction): Boolean = when (action) {
            is ExtensionAction.Edit -> when (action.action) {
                EditingAction.COPY, EditingAction.CUT -> field.clipboard
                else -> field.editing
            }
            is ExtensionAction.Digit -> field.numbers && action.value in '0'..'9'
            is ExtensionAction.Emoji, ExtensionAction.EmojiDelete -> field.emoji
            is ExtensionAction.SavedText -> field.savedText && com.flexyboard.app.extensions.validSavedText(action.value)
        }

        fun graphemeBefore(text: String, cursor: Int): Int {
            if (cursor !in 1..text.length) return 0
            val breaks = BreakIterator.getCharacterInstance(Locale.ROOT)
            breaks.setText(text)
            return if (breaks.isBoundary(cursor)) cursor - breaks.preceding(cursor) else 0
        }
    }
}
