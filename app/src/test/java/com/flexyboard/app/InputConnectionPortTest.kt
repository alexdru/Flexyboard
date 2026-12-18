package com.flexyboard.app

import android.content.ContextWrapper
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.InputConnection
import com.flexyboard.app.editor.*
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

/** Host recording InputConnection, not an emulation of API 31/36 platform behavior. */
class InputConnectionPortTest {
    @Test fun fragmentSnapshotPreservesUtf16AbsoluteAndReversedSelection() {
        assertEquals(EditorSnapshot("***🙂я", 5, 6), fragmentSnapshot("🙂я", 3, 2, 3))
        assertEquals(EditorSnapshot("***абвг", 7, 5), fragmentSnapshot("абвг", 3, 4, 2))
    }
    @Test fun invalidUnknownOrOverflowingFragmentOffsetsAreRejected() {
        assertNull(fragmentSnapshot("я", -1, 0, 1))
        assertNull(fragmentSnapshot("я", 3, 0, 2))
        assertNull(fragmentSnapshot("я", Int.MAX_VALUE, 0, 1))
    }
    @Test fun zeroOffsetIsNotProofOfDocumentEndAndRightProbeReadsAtMostOneUtf16Unit() {
        val calls = mutableListOf<Pair<String, List<Any?>>>()
        val extracted = ExtractedText().apply { text = "ab"; startOffset = 0; selectionStart = 2; selectionEnd = 2 }
        val connection = connection { name, args ->
            calls += name to args.toList()
            when (name) { "getExtractedText" -> extracted; "getTextAfterCursor" -> "я"; else -> null }
        }
        val port = InputConnectionPort(ContextWrapper(null), { connection }, {})
        assertFalse(port.trackpadBounds()!!.complete)
        assertEquals(true, port.hasTextAfterCursor())
        assertEquals(1, calls.last().second[0])
    }
    @Test fun unavailableRightContextDoesNotBecomeAnInventedDocumentEnd() {
        val port = InputConnectionPort(ContextWrapper(null), { null }, {})
        assertNull(port.hasTextAfterCursor())
    }
    @Test fun missingRightContextAfterInvalidExtractionCannotInventASnapshot() {
        val extracted = ExtractedText().apply { text = "я"; startOffset = 5; selectionStart = 7; selectionEnd = -1 }
        val connection = connection { name, _ -> when (name) {
            "getExtractedText" -> extracted
            "getTextBeforeCursor" -> "🙂я"
            else -> null
        } }
        val port = InputConnectionPort(ContextWrapper(null), { connection }, {})
        assertNull(port.snapshot())
        assertNull(port.trackpadBounds())
    }
    @Test fun snapshotBudgetBoundsPrefixForConstantUtf16Fragment() {
        val text = "🙂яe\u0301"
        val offsets = listOf(0, 1, 10, 1_024, 65_536, MAX_SNAPSHOT_UTF16 - text.length,
            MAX_SNAPSHOT_UTF16 - text.length + 1, 1_000_000, 10_000_000, 100_000_000,
            1_000_000_000, Int.MAX_VALUE - text.length, Int.MAX_VALUE, -1)
        offsets.forEach { offset ->
            repeat(20) {
                val snapshot = fragmentSnapshot(text, offset, 2, text.length)
                if (offset in 0..MAX_SNAPSHOT_UTF16 - text.length) {
                    requireNotNull(snapshot)
                    assertEquals(offset + text.length, snapshot.text.length)
                    assertTrue(snapshot.text.endsWith(text))
                    assertEquals(offset + 2, snapshot.selectionStart)
                    assertEquals(offset + text.length, snapshot.selectionEnd)
                } else assertNull("offset=$offset must require zero materialized units", snapshot)
            }
        }
    }

    @Test fun oversizedSyntheticCharSequenceIsRejectedWithoutReadingContent() {
        val hugeText = object : CharSequence {
            override val length = 1_000_000_000
            override fun get(index: Int): Char = error("Unexpected read")
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = error("Unexpected slice")
            override fun toString(): String = error("Unexpected materialization")
        }
        assertNull(fragmentSnapshot(hugeText, 0, 0, 1))
        val connection = connection { name, _ -> if (name == "getSelectedText") hugeText else null }
        assertNull(InputConnectionPort(ContextWrapper(null), { connection }, {}).snapshot())
    }

    @Test fun knownOversizeAbsoluteSelectionNeverUsesLegacyLocalOffsets() {
        val extracted = ExtractedText().apply {
            text = "🙂я"; startOffset = 1_000_000_000; selectionStart = 2; selectionEnd = 3
        }
        val reads = mutableListOf<String>()
        val connection = connection { name, _ ->
            reads += name
            if (name == "getExtractedText") extracted else null
        }
        val port = InputConnectionPort(ContextWrapper(null), { connection }, {})
        assertNull(port.snapshot())
        assertEquals(listOf("getExtractedText"), reads)
        assertEquals(com.flexyboard.app.input.TrackpadBounds(1_000_000_003, 1_000_000_002,
            1_000_000_003, false), port.trackpadBounds())
    }

    @Test fun oversizedExtractionWithBoundedSelectionFallsBackToSupportedQueries() {
        val extracted = ExtractedText().apply {
            text = "a".repeat(MAX_SNAPSHOT_UTF16 + 1)
            selectionStart = 2
            selectionEnd = 2
        }
        val connection = connection { name, _ -> when (name) {
            "getExtractedText" -> extracted
            "getTextBeforeCursor" -> "ab"
            "getTextAfterCursor" -> "вг"
            else -> null
        } }
        assertEquals(EditorSnapshot("abвг", 2, 2), InputConnectionPort(ContextWrapper(null), { connection }, {}).snapshot())
    }

    @Test fun snapshotFromReplacedConnectionIsDiscarded() {
        val successor = connection { _, _ -> null }
        var current: InputConnection? = null
        current = connection { name, _ ->
            if (name == "getExtractedText") {
                current = successor
                ExtractedText().apply { text = "🙂я"; selectionStart = 2; selectionEnd = 3 }
            } else null
        }
        assertNull(InputConnectionPort(ContextWrapper(null), { current }, {}).snapshot())
    }

    private fun connection(handler: (String, Array<out Any?>) -> Any?): InputConnection =
        Proxy.newProxyInstance(InputConnection::class.java.classLoader, arrayOf(InputConnection::class.java)) { _, method, args ->
            val value = handler(method.name, args ?: emptyArray())
            value ?: when (method.returnType) { java.lang.Boolean.TYPE -> false; java.lang.Integer.TYPE -> 0; else -> null }
        } as InputConnection
    @Test fun extractedTextOffsetsUseUtf16AndAbsoluteSelection() {
        val extracted = ExtractedText().apply { text = "🙂я"; startOffset = 5; selectionStart = 2; selectionEnd = 3 }
        val connection = connection { name, _ -> if (name == "getExtractedText") extracted else null }
        val port = InputConnectionPort(ContextWrapper(null), { connection }, {})
        assertEquals(EditorSnapshot("*****🙂я", 7, 8), port.snapshot())
    }
    @Test fun trackpadKeepsOnlyAbsoluteNumericBoundsAndDoesNotReadSurroundingText() {
        val calls = mutableListOf<String>()
        val extracted = ExtractedText().apply { text = "🙂я"; startOffset = 5; selectionStart = 2; selectionEnd = 3 }
        val connection = connection { name, _ -> calls += name; if (name == "getExtractedText") extracted else null }
        val port = InputConnectionPort(ContextWrapper(null), { connection }, {})
        assertEquals(com.flexyboard.app.input.TrackpadBounds(8, 7, 8, false), port.trackpadBounds())
        assertEquals(listOf("getExtractedText"), calls)
    }
    @Test fun trackpadRequestsZeroContextWhenExtractedBoundsAreUnavailable() {
        val calls = mutableListOf<String>()
        val connection = connection { name, _ -> calls += name; null }
        val port = InputConnectionPort(ContextWrapper(null), { connection }, {})
        assertNull(port.trackpadBounds())
        assertEquals(listOf("getExtractedText", "getSurroundingText"), calls)
    }
    @Test fun missingExtractedTextFallsBackToSurroundingAndSelectedText() {
        val connection = connection { name, _ -> when (name) {
            "getTextBeforeCursor" -> "ab"; "getSelectedText" -> "🙂"; "getTextAfterCursor" -> "я"; else -> null
        } }
        val port = InputConnectionPort(ContextWrapper(null), { connection }, {})
        assertEquals(EditorSnapshot("ab🙂я", 2, 4), port.snapshot())
    }
    @Test fun currentConnectionIsLookedUpForEveryOperation() {
        val first = mutableListOf<String>(); val second = mutableListOf<String>()
        val a = connection { name, _ -> first += name; null }
        val b = connection { name, _ -> second += name; null }
        var current: InputConnection? = a
        val port = InputConnectionPort(ContextWrapper(null), { current }, {})
        port.beginBatch(); port.commit("synthetic", 1)
        current = b
        port.selection(0, 1); port.region(0, 1); port.endBatch()
        assertEquals(listOf("beginBatchEdit", "commitText"), first)
        assertEquals(listOf("setSelection", "setComposingRegion", "endBatchEdit"), second)
    }
    @Test fun nullConnectionDoesNotThrowOrRetainEditorState() {
        val port = InputConnectionPort(ContextWrapper(null), { null }, {})
        port.beginBatch(); port.commit("test", 1); port.compose("test", 1); port.selection(1, 2)
        port.region(0, 2); port.delete(1, 0); port.key(67); port.endBatch()
        assertNull(port.snapshot())
    }
}
