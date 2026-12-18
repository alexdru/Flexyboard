package com.flexyboard.app.editor

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.SuggestionSpan
import android.view.KeyEvent
import android.view.inputmethod.CorrectionInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection

private fun validFragment(text: CharSequence?, offset: Int, start: Int, end: Int): Boolean =
    text != null && offset >= 0 && offset <= Int.MAX_VALUE - text.length &&
        start in 0..text.length && end in 0..text.length

// Keep the existing 100,000-unit context budget on either side of the selection.
private const val CONTEXT_UTF16 = 100_000
internal const val MAX_SNAPSHOT_UTF16 = 2 * CONTEXT_UTF16

internal fun fragmentSnapshot(text: CharSequence?, offset: Int, start: Int, end: Int): EditorSnapshot? {
    if (text == null || !validFragment(text, offset, start, end) ||
        text.length > MAX_SNAPSHOT_UTF16 - offset) return null
    val value = if (offset == 0) text.toString() else {
        val units = CharArray(offset + text.length)
        units.fill('*', toIndex = offset)
        if (text is String) text.toCharArray(units, destinationOffset = offset)
        else text.forEachIndexed { index, unit -> units[offset + index] = unit }
        units.concatToString()
    }
    return EditorSnapshot(value, offset + start, offset + end)
}

private fun fragmentBounds(text: CharSequence?, offset: Int, start: Int, end: Int): com.flexyboard.app.input.TrackpadBounds? =
    if (validFragment(text, offset, start, end)) com.flexyboard.app.input.TrackpadBounds(offset + text!!.length,
        offset + start, offset + end, false) else null

/** The provider is evaluated per operation; no InputConnection is retained across fields. */
class InputConnectionPort(
    private val context: Context,
    private val current: () -> InputConnection?,
    private val sendEnter: () -> Unit,
    private val locale: () -> java.util.Locale = { java.util.Locale.getDefault() },
    private val observedSelection: () -> Pair<Int, Int>? = { null }
) : EditorPort {
    override fun snapshot(): EditorSnapshot? {
        val connection = current() ?: return null
        return snapshot(connection).takeIf { current() === connection }
    }

    private fun snapshot(connection: InputConnection): EditorSnapshot? {
        val extracted = connection.getExtractedText(snapshotRequest(), 0)
        val known = extracted?.takeIf {
            val length = it.text?.length ?: return@takeIf false
            it.startOffset >= 0 && it.selectionStart in 0..length && it.selectionEnd in 0..length
        }
        if (known != null) {
            fragmentSnapshot(known.text, known.startOffset, known.selectionStart, known.selectionEnd)?.let { return it }
            // The ABI has no base offset. These positions cannot fit any bounded absolute snapshot.
            if (known.startOffset.toLong() + maxOf(known.selectionStart, known.selectionEnd) > MAX_SNAPSHOT_UTF16)
                return null
        }
        // API31 supplies text and selection atomically even when getSelectedText is unsupported.
        val surrounding = connection.getSurroundingText(CONTEXT_UTF16, CONTEXT_UTF16, 0)
        if (surrounding != null && surrounding.offset >= 0 &&
            surrounding.selectionStart in 0..surrounding.text.length &&
            surrounding.selectionEnd in 0..surrounding.text.length) {
            val start = surrounding.offset.toLong() + surrounding.selectionStart
            val end = surrounding.offset.toLong() + surrounding.selectionEnd
            if (known == null || (start == known.startOffset.toLong() + known.selectionStart &&
                    end == known.startOffset.toLong() + known.selectionEnd)) {
                fragmentSnapshot(surrounding.text, surrounding.offset,
                    surrounding.selectionStart, surrounding.selectionEnd)?.let { return it }
            }
        }
        // Separate queries are a last resort. A null result is not an empty document.
        val before = connection.getTextBeforeCursor(CONTEXT_UTF16, 0) ?: return null
        val after = connection.getTextAfterCursor(CONTEXT_UTF16, 0) ?: return null
        val selection = known?.let { it.startOffset + it.selectionStart to it.startOffset + it.selectionEnd }
            ?: observedSelection()
        val selected = connection.getSelectedText(0)
        val start = selection?.let { minOf(it.first, it.second) } ?: before.length
        val end = selection?.let { maxOf(it.first, it.second) } ?: (start + (selected?.length ?: 0))
        if (start < before.length || end > MAX_SNAPSHOT_UTF16 ||
            end - start != (selected?.length ?: 0) || (selection == null && before.length == CONTEXT_UTF16))
            return null
        val offset = start - before.length
        // At nonzero offsets an asynchronously observed selection cannot establish the origin.
        if (offset > 0) return null
        val size = end.toLong() + after.length
        if (size > MAX_SNAPSHOT_UTF16) return null
        val value = buildString(size.toInt()) {
            append(before)
            if (selected != null) append(selected)
            append(after)
        }
        return EditorSnapshot(value, selection?.first ?: start, selection?.second ?: end)
    }

    private fun snapshotRequest() = ExtractedTextRequest().apply { hintMaxChars = MAX_SNAPSHOT_UTF16 }
    fun trackpadBounds(): com.flexyboard.app.input.TrackpadBounds? {
        val connection = current() ?: return null
        val extracted = connection.getExtractedText(snapshotRequest(), 0)
        if (extracted != null) fragmentBounds(extracted.text, extracted.startOffset,
            extracted.selectionStart, extracted.selectionEnd)?.let { return it.takeIf { current() === connection } }
        // Request no surrounding context; use Android's absolute selection, never retain its text.
        val surrounding = connection.getSurroundingText(0, 0, 0)
        val bounds = surrounding?.let { fragmentBounds(it.text, it.offset, it.selectionStart, it.selectionEnd) }
            ?: observedSelection()?.let { (start, end) ->
                if (start >= 0 && end >= 0) com.flexyboard.app.input.TrackpadBounds(maxOf(start, end), start, end, false)
                else null
            }
        return bounds?.takeIf { current() === connection }
    }
    // A fragment starting at zero can still be partial. Never retain the queried character.
    fun hasTextAfterCursor(): Boolean? = current()?.getTextAfterCursor(1, 0)?.isNotEmpty()
    override fun beginBatch() { current()?.beginBatchEdit() }
    override fun endBatch() { current()?.endBatchEdit() }
    override fun selection(start: Int, end: Int) { current()?.setSelection(start, end) }
    override fun region(start: Int, end: Int) { current()?.setComposingRegion(start, end) }
    override fun compose(text: String, cursor: Int, decoration: Decoration, split: Int) {
        val connection = current() ?: return
        val decorated: CharSequence = if (decoration == Decoration.NONE) text else SpannableString(text).apply {
            if (decoration == Decoration.SUGGESTION) {
                setSpan(SuggestionSpan(context, locale(), emptyArray(), SuggestionSpan.FLAG_AUTO_CORRECTION, null),
                    0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                val boundary = split.coerceIn(0, length)
                val first = if (decoration == Decoration.INPUTTING) 0xff99ddff.toInt() else 0xffff9999.toInt()
                val second = if (decoration == Decoration.INPUTTING) 0xffe6f7ff.toInt() else 0xffffe6e6.toInt()
                setSpan(BackgroundColorSpan(first), 0, boundary, 0)
                setSpan(BackgroundColorSpan(second), boundary, length, 0)
            }
        }
        connection.setComposingText(decorated, cursor)
    }
    override fun commit(text: String, cursor: Int) { current()?.commitText(text, cursor) }
    override fun correction(offset: Int, original: String, replacement: String) {
        current()?.commitCorrection(CorrectionInfo(offset, original, replacement))
    }
    override fun delete(before: Int, after: Int) { current()?.deleteSurroundingText(before, after) }
    override fun key(code: Int) {
        val connection = current() ?: return
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
    override fun enter() = sendEnter()
}
