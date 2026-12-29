package com.flexyboard.app

import com.flexyboard.app.editor.*
import org.junit.Assert.*
import org.junit.Test

class RecordingEditor(initial: String = "") : EditorPort {
    var text = initial
    var start = text.length
    var end = start
    var composingStart = -1
    var composingEnd = -1
    val calls = mutableListOf<String>()
    override fun snapshot() = EditorSnapshot(text, start, end)
    override fun beginBatch() { calls += "begin" }
    override fun endBatch() { calls += "end" }
    override fun selection(start: Int, end: Int) { this.start = start; this.end = end; calls += "selection:$start:$end" }
    override fun region(start: Int, end: Int) { composingStart = start; composingEnd = end; calls += "region:$start:$end" }
    private fun replace(value: String, cursor: Int, composing: Boolean) {
        val a = if (composingStart >= 0) composingStart else minOf(start, end)
        val b = if (composingEnd >= 0) composingEnd else maxOf(start, end)
        text = text.replaceRange(a, b, value)
        start = (if (cursor > 0) a + value.length + cursor - 1 else a + cursor).coerceIn(0, text.length)
        end = start
        composingStart = if (composing) a else -1
        composingEnd = if (composing) a + value.length else -1
    }
    override fun compose(text: String, cursor: Int, decoration: Decoration, split: Int) {
        calls += "compose:$text:$cursor:$decoration:$split"; replace(text, cursor, true)
    }
    override fun commit(text: String, cursor: Int) { calls += "commit:$text:$cursor"; replace(text, cursor, false) }
    override fun correction(offset: Int, original: String, replacement: String) { calls += "correction:$offset:$original:$replacement" }
    override fun delete(before: Int, after: Int) {
        calls += "delete:$before:$after"
        val a = (start - before).coerceAtLeast(0); val b = (end + after).coerceAtMost(text.length)
        text = text.removeRange(a, b); start = a; end = a; composingStart = -1; composingEnd = -1
    }
    override fun key(code: Int) { calls += "key:$code" }
    override fun enter() { calls += "enter" }
}
class EditorComposerTest {
    @Test fun syntheticCorrectionAndUndoCallbacksReplaceRatherThanAppend() {
        val port = RecordingEditor()
        val bridge = EditorComposer(port)
        bridge.beginBatch(); bridge.region(0, 0)
        bridge.composing("teh", 0)
        bridge.composing("the ", 1)
        bridge.endBatch()
        assertEquals("the ", port.text)
        assertEquals(4, port.start)
        assertTrue(port.calls.contains("correction:0:teh:the"))
        assertEquals(0, port.calls.count { it.startsWith("commit:") })
        // Synthetic output of an undo operation: the native algorithm itself is not mocked as proven.
        bridge.region(0, 4); bridge.composing("teh", 0)
        assertEquals("teh", port.text)
        assertEquals(3, port.start)
        assertEquals(1, port.calls.count { it.startsWith("correction:") })
        assertEquals("begin", port.calls.first())
        assertTrue(port.calls.indexOf("end") > port.calls.indexOf("correction:0:teh:the"))
    }
    @Test fun utf16SelectionAndComposingAreNotCodePointIndices() {
        val port = RecordingEditor("🙂x")
        val bridge = EditorComposer(port)
        bridge.region(2, 3); bridge.composing("я", 0)
        assertEquals("🙂я", port.text)
        assertEquals(3, port.start)
        bridge.selection(0, 2)
        assertEquals(0, port.start); assertEquals(2, port.end)
    }
    @Test fun duplicateRegionDoesNotIssueDuplicateEditorWrite() {
        val port = RecordingEditor()
        val bridge = EditorComposer(port)
        bridge.region(0, 0); bridge.region(0, 0)
        assertEquals(1, port.calls.count { it.startsWith("region") })
    }
    @Test fun disabledComposingAppendsOnlySuffixForCompatibleCallback() {
        val port = RecordingEditor()
        val bridge = EditorComposer(port).apply { allowComposing = false; autoCorrecting = false }
        bridge.region(0, 0); bridge.composing("a", 0)
        bridge.region(0, 1); bridge.composing("ab", 0)
        assertEquals("ab", port.text)
        assertTrue(port.calls.contains("commit:b:1"))
        assertFalse(port.calls.any { it.startsWith("delete") })
    }
    @Test fun commitAndRepeatedSpacesAreAppliedOncePerCallback() {
        val port = RecordingEditor()
        val bridge = EditorComposer(port)
        bridge.commit("a"); bridge.commit(" "); bridge.commit(" ")
        assertEquals("a  ", port.text)
        assertEquals(3, port.calls.size)
    }
    @Test fun newlineAndInputtingConvertingFlagsRemainDistinct() {
        val port = RecordingEditor()
        val bridge = EditorComposer(port)
        bridge.composing("\n", 0)
        bridge.fieldVariation = 64; bridge.composing("\n", 0)
        assertEquals(listOf("enter", "commit:\n:1"), port.calls)
        bridge.inputting("ab", 1); bridge.converting("ab", 2)
        assertTrue(port.calls.contains("compose:ab:1:INPUTTING:1"))
        assertTrue(port.calls.contains("compose:ab:1:CONVERTING:2"))
    }
}
