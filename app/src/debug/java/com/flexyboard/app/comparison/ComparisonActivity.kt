package com.flexyboard.app.comparison

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** Debug-only, non-exported fixture editor. Never observes another application's input. */
class ComparisonActivity : Activity() {
    lateinit var editor: FixtureEditor
    lateinit var other: FixtureEditor
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 80, 24, 24)
        }
        layout.addView(TextView(this).apply { setText(com.flexyboard.app.R.string.comparison_title) })
        editor = FixtureEditor().also { layout.addView(it) }
        other = FixtureEditor().also { layout.addView(it) }
        setContentView(layout)
        editor.requestFocus()
    }

    inner class FixtureEditor : EditText(this) {
        val operations = JSONArray()
        init {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            minLines = 2
            importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            setHint(com.flexyboard.app.R.string.comparison_hint)
        }
        private fun record(name: String, vararg values: Any?) {
            operations.put(JSONObject().put("uptimeMs", SystemClock.uptimeMillis())
                .put("operation", name).put("arguments", JSONArray(values.toList()))
                .put("stateBefore", snapshot()))
        }
        fun snapshot() = JSONObject().put("text", text.toString())
            .put("selection", JSONArray(listOf(selectionStart, selectionEnd)))
            .put("composing", JSONArray(listOf(
                BaseInputConnection.getComposingSpanStart(text),
                BaseInputConnection.getComposingSpanEnd(text))))
        override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
            val connection = super.onCreateInputConnection(outAttrs) ?: return null
            outAttrs.privateImeOptions = "flexyboard-comparison"
            return object : InputConnectionWrapper(connection, false) {
                override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                    record("commitText", text?.toString(), newCursorPosition)
                    return super.commitText(text, newCursorPosition)
                }
                override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                    record("setComposingText", text?.toString(), newCursorPosition)
                    return super.setComposingText(text, newCursorPosition)
                }
                override fun setComposingRegion(start: Int, end: Int): Boolean {
                    record("setComposingRegion", start, end)
                    return super.setComposingRegion(start, end)
                }
                override fun finishComposingText(): Boolean {
                    record("finishComposingText")
                    return super.finishComposingText()
                }
                override fun setSelection(start: Int, end: Int): Boolean {
                    record("setSelection", start, end)
                    return super.setSelection(start, end)
                }
                override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                    record("deleteSurroundingText", beforeLength, afterLength)
                    return super.deleteSurroundingText(beforeLength, afterLength)
                }
                override fun sendKeyEvent(event: android.view.KeyEvent): Boolean {
                    record("sendKeyEvent", event.action, event.keyCode, event.downTime, event.eventTime, event.flags, event.source)
                    return super.sendKeyEvent(event)
                }
                override fun beginBatchEdit(): Boolean {
                    record("beginBatchEdit")
                    return super.beginBatchEdit()
                }
                override fun endBatchEdit(): Boolean {
                    record("endBatchEdit")
                    return super.endBatchEdit()
                }
                override fun performContextMenuAction(id: Int): Boolean {
                    record("performContextMenuAction", id)
                    return super.performContextMenuAction(id)
                }
                override fun commitCorrection(info: android.view.inputmethod.CorrectionInfo?): Boolean {
                    record("commitCorrection", info?.offset, info?.oldText?.toString(), info?.newText?.toString())
                    return super.commitCorrection(info)
                }
            }
        }
    }
}
