package com.flexyboard.app.comparison

import android.app.Activity
import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.SurroundingText
import com.flexyboard.app.editor.InputConnectionPort
import com.flexyboard.app.editor.MAX_SNAPSHOT_UTF16
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Fixed synthetic fragment with virtual absolute offsets. No real document or native writes. */
internal class SnapshotStressSuite(private val instrumentation: Instrumentation) {
    fun run(runName: String) {
        val result = JSONObject().put("run", runName).put("api", Build.VERSION.SDK_INT)
            .put("fixture", "fixed-utf16-fragment").put("perOffsetIterations", ITERATIONS)
        val rows = JSONArray()
        var passed = false
        try {
            check(Build.HARDWARE == "ranchu")
            val context = instrumentation.targetContext
            val text = "🙂яe\u0301"
            val fragment = ExtractedText().apply {
                this.text = text
                selectionStart = 2
                selectionEnd = text.length
            }
            var extracted: ExtractedText? = fragment
            var surrounding: SurroundingText? = null
            lateinit var connection: BaseInputConnection
            instrumentation.runOnMainSync {
                connection = object : BaseInputConnection(View(context), false) {
                    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int) = extracted
                    override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int) = surrounding
                    override fun getSelectedText(flags: Int): CharSequence? = null
                    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? = null
                    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? = null
                }
            }
            val port = InputConnectionPort(context, { connection }, {})
            repeat(100) { check(port.snapshot()?.text == text) }
            val offsets = listOf(0, 1, 10, 1_024, 65_536, MAX_SNAPSHOT_UTF16 - text.length,
                MAX_SNAPSHOT_UTF16 - text.length + 1, 1_000_000, 10_000_000, 100_000_000,
                1_000_000_000, Int.MAX_VALUE - text.length, Int.MAX_VALUE)
            for (offset in offsets) {
                fragment.startOffset = offset
                val before = heap()
                var peak = before
                val bytesBefore = counter("art.gc.bytes-allocated")
                val gcBefore = counter("art.gc.gc-count")
                val start = System.nanoTime()
                var count = 0
                var size = 0
                val expected = offset in 0..MAX_SNAPSHOT_UTF16 - text.length
                repeat(ITERATIONS) {
                    val snapshot = port.snapshot()
                    check((snapshot != null) == expected)
                    if (snapshot != null) {
                        count++
                        size = snapshot.text.length
                        check(size == offset + text.length && snapshot.text.endsWith(text))
                        check(snapshot.selectionStart == offset + 2 && snapshot.selectionEnd == size)
                    }
                    peak = maxOf(peak, heap())
                }
                val elapsed = System.nanoTime() - start
                val bytesAfter = counter("art.gc.bytes-allocated")
                val gcAfter = counter("art.gc.gc-count")
                rows.put(JSONObject().put("id", "offset-$offset").put("offset", offset)
                    .put("sizeUtf16", size).put("materializations", count)
                    .put("prefixUtf16", if (count == 0) 0 else offset)
                    .put("selectionStart", if (expected) offset + 2 else JSONObject.NULL)
                    .put("selectionEnd", if (expected) size else JSONObject.NULL)
                    .put("meanNanos", elapsed / ITERATIONS).put("liveHeapDeltaBytes", heap() - before)
                    .put("sampledHeapPeakDeltaBytes", peak - before)
                    .put("allocatedBytes", delta(bytesBefore, bytesAfter)).put("gcCount", delta(gcBefore, gcAfter))
                    .put("status", if (expected) "PASS" else "SAFE_FALLBACK"))
            }
            fragment.startOffset = -1
            check(port.snapshot() == null)
            rows.put(JSONObject().put("id", "negative-extracted-offset")
                .put("offset", -1).put("sizeUtf16", 0).put("status", "SAFE_FALLBACK"))
            extracted = null
            surrounding = SurroundingText(text, 2, text.length, 1_024)
            val small = checkNotNull(port.snapshot())
            check(small.text.endsWith(text) && small.selectionStart == 1_026 && small.selectionEnd == 1_029)
            rows.put(JSONObject().put("id", "null-extracted-and-selected-known-surrounding")
                .put("offset", 1_024).put("sizeUtf16", small.text.length).put("status", "PASS"))
            surrounding = SurroundingText(text, 2, text.length, 1_000_000_000)
            check(port.snapshot() == null)
            rows.put(JSONObject().put("id", "null-extracted-and-selected-oversized-surrounding")
                .put("offset", 1_000_000_000).put("sizeUtf16", 0).put("status", "SAFE_FALLBACK"))
            surrounding = null
            check(port.snapshot() == null)
            rows.put(JSONObject().put("id", "no-context").put("sizeUtf16", 0).put("status", "SAFE_FALLBACK"))
            // Recreate the old allocation expression only at measured, moderate offsets.
            val previous = JSONArray()
            for (offset in listOf(0, 1, 10, 1_024, 65_536)) {
                val before = heap()
                var peak = before
                val bytes = counter("art.gc.bytes-allocated")
                val gc = counter("art.gc.gc-count")
                val start = System.nanoTime()
                repeat(ITERATIONS) {
                    val snapshotText = "*".repeat(offset) + text
                    check(snapshotText.length == offset + text.length && snapshotText.endsWith(text))
                    peak = maxOf(peak, heap())
                }
                previous.put(JSONObject().put("offset", offset).put("sizeUtf16", offset + text.length)
                    .put("prefixUtf16", offset).put("materializations", ITERATIONS)
                    .put("meanNanos", (System.nanoTime() - start) / ITERATIONS)
                    .put("allocatedBytes", delta(bytes, counter("art.gc.bytes-allocated")))
                    .put("sampledHeapPeakDeltaBytes", peak - before)
                    .put("gcCount", delta(gc, counter("art.gc.gc-count"))))
            }
            result.put("previousAllocationExpression", previous)
            passed = true
        } catch (failure: Throwable) {
            result.put("errorClass", failure.javaClass.simpleName)
        } finally {
            result.put("complete", passed).put("rows", rows)
            File(instrumentation.targetContext.getExternalFilesDir(null), "snapshot-stress.json").writeText(result.toString(2))
            instrumentation.finish(if (passed) Activity.RESULT_OK else Activity.RESULT_CANCELED,
                Bundle().apply { putBoolean("complete", passed) })
        }
    }

    private fun heap() = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
    private fun counter(name: String) = Debug.getRuntimeStat(name)?.toLongOrNull()
    private fun delta(before: Long?, after: Long?): Any =
        if (before != null && after != null) after - before else JSONObject.NULL

    private companion object { const val ITERATIONS = 50 }
}
