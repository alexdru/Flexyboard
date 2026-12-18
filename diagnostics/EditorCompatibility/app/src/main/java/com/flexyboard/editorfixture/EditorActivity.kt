package com.flexyboard.editorfixture

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.inputmethod.*
import android.webkit.WebView
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.TextFieldValue

/** Separate synthetic editor APK. No IME code, network resources or editor-text reports. */
class EditorActivity : ComponentActivity() {
    var keyEvents = org.json.JSONArray()
    var recordCursorEvents = false
    var simulateLargeOffset = false
    var cursorTimeline = org.json.JSONArray()
    var appliedCursorValue: TextFieldValue? = null
        private set
    var cursorLayoutLength = -1
        private set

    private fun cursorEvent(event: android.view.KeyEvent, name: String) {
        if (recordCursorEvents && event.keyCode in android.view.KeyEvent.KEYCODE_DPAD_LEFT..android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
            cursorTimeline.put(cursorState(name).put("code", event.keyCode).put("action", event.action)
                .put("eventTime", event.eventTime).put("downTime", event.downTime)
                .put("flags", event.flags).put("source", event.source).put("repeat", event.repeatCount))
        }
    }

    fun cursorState(name: String): org.json.JSONObject {
        val value = if (plain == null) composeValue else null
        return org.json.JSONObject().put("stage", name).put("uptimeMs", android.os.SystemClock.uptimeMillis())
            .put("length", plain?.length() ?: value!!.text.length)
            .put("start", plain?.selectionStart ?: value!!.selection.start)
            .put("end", plain?.selectionEnd ?: value!!.selection.end)
            .put("composingStart", plain?.let { BaseInputConnection.getComposingSpanStart(it.text) }
                ?: value?.composition?.start ?: -1)
            .put("composingEnd", plain?.let { BaseInputConnection.getComposingSpanEnd(it.text) }
                ?: value?.composition?.end ?: -1)
    }

    fun setCursorFixture(text: String, selection: Int) {
        val range = androidx.compose.ui.text.TextRange(selection)
        val edit = plain
        val state = stateField
        when {
            edit != null -> {
                edit.filters = emptyArray()
                edit.setText(text)
                edit.setSelection(selection)
            }
            state != null -> state.edit { replace(0, length, text); this.selection = range }
            else -> composeState.value = TextFieldValue(text, range)
        }
    }
    var recordConnections = false
    var connectionOperations = org.json.JSONArray()
    private fun recordConnection(name: String, text: CharSequence? = null, event: android.view.KeyEvent? = null, action: Int? = null) {
        val row = org.json.JSONObject().put("operation", name).put("uptimeMs", android.os.SystemClock.uptimeMillis())
        text?.let { row.put("length", it.length).put("newlineOnly", it.toString() == "\n").put("spaceOnly", it.toString() == " ") }
        event?.let {
            row.put("keyCode", it.keyCode).put("action", it.action).put("repeat", it.repeatCount).put("flags", it.flags)
                .put("source", it.source).put("eventTime", it.eventTime).put("downTime", it.downTime)
        }
        action?.let { row.put("editorAction", it) }
        connectionOperations.put(row)
    }
    private fun recorded(connection: InputConnection): InputConnection = object : InputConnectionWrapper(connection, false) {
        override fun setComposingText(text: CharSequence?, position: Int): Boolean {
            recordConnection("setComposingText", text); return super.setComposingText(text, position)
        }
        override fun commitText(text: CharSequence?, position: Int): Boolean {
            recordConnection("commitText", text); return super.commitText(text, position)
        }
        override fun sendKeyEvent(event: android.view.KeyEvent): Boolean {
            recordConnection("sendKeyEvent", event = event); return super.sendKeyEvent(event)
        }
        override fun performEditorAction(actionCode: Int): Boolean {
            recordConnection("performEditorAction", action = actionCode); return super.performEditorAction(actionCode)
        }
    }
    var composeStates = org.json.JSONArray()
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val handled = super.dispatchKeyEvent(event)
        if (event.keyCode in listOf(android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
            keyEvents.put(org.json.JSONObject().put("code", event.keyCode).put("action", event.action)
                .put("time", event.eventTime).put("repeat", event.repeatCount).put("handled", handled))
        return handled
    }
    var lastAction = -1
    var webReady = false
    var plain: EditText? = null
    var web: WebView? = null
    private var composeState = mutableStateOf(TextFieldValue(""))
    private var stateField: androidx.compose.foundation.text.input.TextFieldState? = null
    val composeValue: TextFieldValue
        get() = stateField?.let { TextFieldValue(it.text.toString(), it.selection) } ?: composeState.value
    override fun onCreate(state: Bundle?) { super.onCreate(state); select("text") }
    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    fun select(kind: String) {
        stateField = null
        appliedCursorValue = null
        cursorLayoutLength = -1
        web?.destroy(); web = null; plain = null; lastAction = -1
        keyEvents = org.json.JSONArray(); composeStates = org.json.JSONArray(); connectionOperations = org.json.JSONArray()
        when {
            kind == "compose-state" -> {
                val state = androidx.compose.foundation.text.input.TextFieldState()
                stateField = state
                setContentView(ComposeView(this).apply {
                    setContent {
                        val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                        BasicTextField(state = state, modifier = androidx.compose.ui.Modifier.focusRequester(focus)
                            .onPreviewKeyEvent { cursorEvent(it.nativeKeyEvent, "preview"); false })
                        LaunchedEffect(Unit) { focus.requestFocus() }
                    }
                })
            }
            kind == "compose" -> {
                val state = mutableStateOf(TextFieldValue(""))
                composeState = state
                val trace = composeStates
                setContentView(ComposeView(this).apply {
                    setContent {
                        val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                        val appliedValue = state.value
                        if (recordCursorEvents) SideEffect {
                            appliedCursorValue = appliedValue
                            cursorTimeline.put(cursorState("composition-applied")
                                .put("appliedStart", appliedValue.selection.start))
                        }
                        BasicTextField(appliedValue, {
                            state.value = it
                            if (recordCursorEvents) cursorTimeline.put(cursorState("value-change"))
                            trace.put(org.json.JSONObject().put("length", it.text.length)
                                .put("selectionStart", it.selection.start).put("selectionEnd", it.selection.end)
                                .put("composingStart", it.composition?.start ?: -1)
                                .put("composingEnd", it.composition?.end ?: -1))
                        },
                            androidx.compose.ui.Modifier.focusRequester(focus)
                                .onPreviewKeyEvent { cursorEvent(it.nativeKeyEvent, "preview"); false },
                            onTextLayout = { cursorLayoutLength = it.layoutInput.text.length })
                        LaunchedEffect(Unit) { focus.requestFocus() }
                    }
                })
            }
            kind in listOf("web-input", "web-area", "web-editable") -> {
                val element = when (kind) {
                    "web-area" -> "<textarea id='e'></textarea>"
                    "web-editable" -> "<div id='e' contenteditable='true'></div>"
                    else -> "<input id='e' type='text'>"
                }
                webReady = false
                web = WebView(this).apply {
                    webViewClient = object : android.webkit.WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) {
                            view.evaluateJavascript("document.getElementById('e').focus()", null)
                            webReady = true
                        }
                    }
                    settings.javaScriptEnabled = true
                    settings.blockNetworkLoads = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    loadDataWithBaseURL(null, "<html><meta name='viewport' content='width=device-width'><body>$element</body></html>", "text/html", "UTF-8", null)
                }
                setContentView(web)
            }
            else -> {
                plain = object : EditText(this) {
                    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
                        cursorEvent(event, "preview")
                        val handled = super.dispatchKeyEvent(event)
                        cursorEvent(event, "after-dispatch")
                        return handled
                    }

                    override fun onCreateInputConnection(attrs: EditorInfo): InputConnection? {
                        val raw = super.onCreateInputConnection(attrs) ?: return null
                        val connection = if (recordConnections) recorded(raw) else raw
                        attrs.privateImeOptions = "flexyboard-compatibility"
                        if (kind == "large-offset") return object : InputConnectionWrapper(connection, false) {
                            override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? {
                                val result = super.getExtractedText(request, flags)
                                return if (simulateLargeOffset) result?.apply { startOffset = 1_000_000_000 } else result
                            }
                        }
                        if (kind !in listOf("partial", "partial-zero", "null-extracted", "invalid-extracted", "outside-fragment", "selected-null")) return connection
                        return object : InputConnectionWrapper(connection, false) {
                            override fun getSelectedText(flags: Int): CharSequence? =
                                if (kind == "selected-null") null else super.getSelectedText(flags)
                            override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? {
                                if (kind in listOf("null-extracted", "selected-null")) return null
                                val original = super.getExtractedText(request, flags) ?: return null
                                if (kind == "invalid-extracted") return original.apply { startOffset = -1 }
                                if (kind == "outside-fragment") return ExtractedText().apply {
                                    text = original.text.subSequence(0, minOf(2, original.text.length))
                                    startOffset = 0; selectionStart = original.selectionStart; selectionEnd = original.selectionEnd
                                }
                                if (kind == "partial-zero") return ExtractedText().apply {
                                    val finish = maxOf(original.selectionStart, original.selectionEnd).coerceIn(0, original.text.length)
                                    text = original.text.subSequence(0, finish)
                                    startOffset = 0
                                    selectionStart = original.selectionStart; selectionEnd = original.selectionEnd
                                    partialStartOffset = -1; partialEndOffset = -1
                                }
                                val start = minOf(2, original.text.length)
                                return ExtractedText().apply {
                                    text = original.text.subSequence(start, original.text.length)
                                    startOffset = start
                                    selectionStart = original.selectionStart - start
                                    selectionEnd = original.selectionEnd - start
                                    partialStartOffset = -1; partialEndOffset = -1
                                }
                            }
                        }
                    }
                }.apply {
                    setOnEditorActionListener { _, action, _ -> lastAction = action; false }
                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                    inputType = when (kind) {
                        "password" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                        "visible-password" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        "web-password" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                        "number-password" -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                        "no-suggestions" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        "email" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                        "url" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                        "phone" -> InputType.TYPE_CLASS_PHONE
                        "number" -> InputType.TYPE_CLASS_NUMBER
                        "datetime" -> InputType.TYPE_CLASS_DATETIME
                        "multiline" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        else -> InputType.TYPE_CLASS_TEXT
                    }
                    imeOptions = if (kind == "no-learning") EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else EditorInfo.IME_ACTION_DONE
                    if (kind == "large-offset") { setText("🙂яe\u0301 abc"); setSelection(length()) }
                    if (kind in listOf("partial", "partial-zero", "selection", "invalid-extracted", "outside-fragment", "selected-null")) {
                        setText("🙂я abc"); setSelection(3, 5)
                    }
                }
                setContentView(plain)
                plain?.requestFocus()
            }
        }
    }
    override fun onDestroy() { web?.destroy(); super.onDestroy() }
}
