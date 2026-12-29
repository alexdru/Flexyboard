package com.flexyboard.app.engine.legacy

import android.content.Context
import com.flexyboard.app.diagnostics.InputDiagnostics
import android.content.SharedPreferences
import com.flexyboard.app.editor.EditorComposer
import com.flexyboard.app.editor.MAX_SNAPSHOT_UTF16
import com.flexyboard.app.engine.CallbackGate
import com.flexyboard.app.engine.Candidate
import com.flexyboard.app.engine.CandidateChannel
import com.flexyboard.app.engine.EngineDriver
import com.flexyboard.app.engine.EngineEvents
import com.flexyboard.app.engine.FieldPolicy
import com.flexyboard.app.engine.KeyShape
import com.flexyboard.app.engine.NativeTypingOptions
import com.flexyboard.app.engine.Point
import com.flexyboard.app.engine.PreparedLanguage
import com.flexyboard.app.engine.PressPosition
import com.flexyboard.app.engine.PersonalDictionaryStore
import com.flexyboard.app.engine.UserDictionary
import com.flexyboard.app.engine.WordOrigin
import com.flexyboard.app.engine.validDictionaryWord
import java.io.IOException
import com.syntellia.fleksy.api.FLEditorState
import com.syntellia.fleksy.api.FLKey
import com.syntellia.fleksy.api.FLUserWordManager
import com.syntellia.fleksy.api.FleksyAPI
import com.syntellia.fleksy.api.FleksyListenerInterface
import org.json.JSONObject

/** Only this adapter knows the vendor JNI types. Binary declarations remain byte-identical. */
class NativeEngineDriver private constructor(
    private val api: FleksyAPI,
    private val words: FLUserWordManager,
    private val listener: NativeCallbacks,
    private val gate: CallbackGate,
    private val legacyLayout: Boolean,
    private val locale: String,
    private val privateState: java.io.File?
) : EngineDriver {
    private var closed = false
    private var policy = FieldPolicy()
    private var width = 0f
    private var height = 0f

    companion object {
        fun create(context: Context, resource: PreparedLanguage, gate: CallbackGate,
            editor: EditorComposer, events: EngineEvents, initialPolicy: FieldPolicy,
            preferences: NativeTypingOptions): NativeEngineDriver {
            val dictionary = PersonalDictionaryStore(context, InputDiagnostics.dictionaryDirectory(context))
                .forLanguage(resource.spec.tag)
            val listener = NativeCallbacks(context.getSharedPreferences("engine-state", Context.MODE_PRIVATE),
                gate, editor, events, dictionary).apply {
                privateField = initialPolicy.privateField
                learning = preferences.wordLearning
                manualWordAdds = preferences.manualWordAdds
            }
            val privateState = if (initialPolicy.privateField)
                java.io.File(context.cacheDir, "private-engine-" + java.util.UUID.randomUUID()).also {
                    check(it.mkdirs()) { "Cannot isolate private engine state" }
                } else null
            if (InputDiagnostics.enabled || InputDiagnostics.compatibilityEnabled)
                InputDiagnostics.record("native.owner", System.identityHashCode(gate),
                    if (resource.spec.tag == "ru-RU") 1 else 0, if (initialPolicy.privateField) 1 else 0)
            var manager: FLUserWordManager? = null
            var api: FleksyAPI? = null
            try {
                check(listener.isFleksyLibLoaded) { "Native initialization failed" }
                manager = FLUserWordManager(false)
                // Settings keys are native ABI, including the original layout key.
                val legacyLayout = InputDiagnostics.legacyLayout(true)
                val settings = JSONObject().apply {
                    // Original 11.0.0 host uses this mode for its pre-3665 defaults and packs >= 5100.
                    // It changes punctuation composing semantics; it does not select engine 10.
                    put("useLegacyLayout", legacyLayout); put("useAllAccents", false); put("swapEnterDelete", false)
                    put("FleksyLayout", 5); put("useCaseSensitiveLayout", true)
                    put("doubleSpaceTapAddsPunct", preferences.doubleSpacePunctuation); put("useStandardSystemLayout", false)
                    put("tripleSpaceAddsSpace", InputDiagnostics.tripleSpace(preferences.tripleSpaceAddsSpace)); put("undoCorrectAfterBackspace", preferences.backspaceUndo)
                    put("allowAutolearnFromUser", !initialPolicy.privateField && preferences.wordLearning)
                    put("dontCorrectAfterPunct", true); put("enableEmojiSuggestions", false)
                    put("keyboardOrientation", if (context.resources.configuration.orientation == 2) 101 else 100)
                    put("deviceIsTablet", context.resources.configuration.smallestScreenWidthDp >= 600)
                }
                api = FleksyAPI(listener, manager, resource.pack.absolutePath,
                    resource.spec.layout, (privateState ?: resource.state).absolutePath, settings.toString())
                check(api.loadedLanguagePackVersion == resource.spec.packVersion) { "Unexpected language version" }
                check(api.currentKeyboardLayoutName == resource.spec.layout) { "Unexpected active layout" }
                api.setIsTracking(false)
                api.setIsCollectingData(false)
                api.setIsStoringGenericData(false, "")
                api.setAutoLearning(!initialPolicy.privateField && preferences.wordLearning)
                // Original k.q.g supplies newline-separated words and the current locale.
                val storedWords = listener.refreshDictionary().orEmpty().keys
                if (storedWords.isNotEmpty()) manager.addWords(storedWords.joinToString("\n"), resource.spec.nativeId)
                if (InputDiagnostics.enabled) InputDiagnostics.record("dictionary.restore",
                    if (resource.spec.tag == "ru-RU") 1 else 0, storedWords.size)
                return NativeEngineDriver(api, manager, listener, gate, legacyLayout, resource.spec.tag, privateState)
            } catch (failure: Throwable) {
                gate.close()
                try { api?.dispose() } finally { try { manager?.dispose() } finally { listener.dispose() } }
                privateState?.deleteRecursively()
                throw failure
            }
        }
    }

    override fun geometry(width: Float, height: Float) {
        if (closed || width <= 0 || height <= 0) return
        this.width = width; this.height = height
        if (InputDiagnostics.enabled) InputDiagnostics.record("native.geometry", width, height)
        api.setPlatformKeyboardSize(width, height)
    }
    override fun configure(policy: FieldPolicy, options: NativeTypingOptions) {
        if (closed) return
        this.policy = policy
        listener.privateField = policy.privateField
        listener.learning = options.wordLearning
        listener.manualWordAdds = options.manualWordAdds
        api.endTypingSession()
        if (InputDiagnostics.enabled) InputDiagnostics.record("native.options", if (legacyLayout) 1 else 0)
        api.setTextFieldType(policy.textType)
        api.setPunctuationSpaceMode(InputDiagnostics.punctuation(policy.punctuation))
        api.setSettings("tripleSpaceAddsSpace", InputDiagnostics.tripleSpace(options.tripleSpaceAddsSpace))
        api.setSettings("undoCorrectAfterBackspace", options.backspaceUndo)
        api.setSettings("doubleSpaceTapAddsPunct", options.doubleSpacePunctuation)
        InputDiagnostics.tripleSpaceOverride()?.let { api.setSettings("tripleSpaceAddsSpace", it) }
        if (InputDiagnostics.enabled) InputDiagnostics.record("native.typingOptions",
            if (options.doubleSpacePunctuation) 1 else 0,
            if (InputDiagnostics.tripleSpace(options.tripleSpaceAddsSpace)) 1 else 0,
            if (options.backspaceUndo) 1 else 0)
        if (InputDiagnostics.enabled) InputDiagnostics.record("native.configure", policy.textType, policy.correction,
            InputDiagnostics.punctuation(policy.punctuation), if (InputDiagnostics.tripleSpace(options.tripleSpaceAddsSpace)) 1 else 0)
        api.setCorrectionMode(policy.correction)
        api.setFieldAction(policy.action)
        api.setCapitalizationMode(policy.capitalization)
        api.setIsCollectingData(false)
        api.setAutoLearning(!policy.privateField && options.wordLearning)
        api.setSettings("allowAutolearnFromUser", !policy.privateField && options.wordLearning)
        // Keep local adaptation for normal fields; never enable capture or telemetry.
        api.setUpdateNoiseEstimation(!policy.privateField)
    }
    override fun start() {
        if (closed || width <= 0 || height <= 0) return
        api.endTypingSession()
        if (!policy.privateField) applyDictionaryChanges()
        api.startTypingSessionWithExtra(true, policy.action, 1, 1, 0)
        api.startOpenKeyboard("")
    }
    override fun finish() {
        if (closed) return
        api.endTypingSession(); api.finishCloseKeyboard()
    }
    override fun keys(): List<KeyShape> = if (closed) emptyList() else
        api.getButtonsForKeyboard(api.activeKeyboardID)?.map { it.shape() }.orEmpty()
    override fun nearest(point: Point): KeyShape? = if (closed) null else
        api.getNearestKey(point.x, point.y, api.activeKeyboardID)?.shape()
    override fun tap(press: PressPosition) {
        if (!listener.canEdit()) return
        if (InputDiagnostics.enabled) InputDiagnostics.record("native.sendTap.begin", press.start.x, press.start.y, press.end.x, press.end.y, press.duration)
        api.sendTap(press.start.x, press.start.y, press.end.x, press.end.y, press.duration)
        if (InputDiagnostics.enabled) InputDiagnostics.record("native.sendTap.end")
    }
    override fun swipe(press: PressPosition, angle: Float) =
        !listener.canEdit() || api.onSwipe(press.start.x, press.start.y, press.end.x, press.end.y, angle)
    override fun backspace(distance: Float) {
        if (!listener.canEdit()) return
        if (InputDiagnostics.enabled) InputDiagnostics.record("native.backspace", distance)
        api.backspace(distance)
    }
    override fun space() {
        if (!listener.canEdit()) return
        if (InputDiagnostics.enabled) InputDiagnostics.record("native.swipeRight")
        api.swipeRight()
    }
    override fun suggestion(next: Boolean) {
        if (!listener.canEdit()) return
        if (next) api.nextSuggestion() else api.previousSuggestion()
    }
    override fun candidate(candidate: Candidate, press: PressPosition) {
        if (!listener.canEdit()) return
        api.sendNextWordPredictionCandidate(candidate.text,
            press.start.x, press.start.y, press.end.x, press.end.y, press.center.x, press.center.y,
            press.width, press.height, press.duration.toInt())
        if (InputDiagnostics.enabled) InputDiagnostics.record("dictionary.candidate", candidate.type, if (policy.privateField) 1 else 0)
        if (candidate.type == 0 && !policy.privateField && listener.manualWordAdds &&
            validDictionaryWord(candidate.text) && listener.explicitWordChange(0, candidate.text)) {
            api.addWordsToDictionary(candidate.text)
            // u.c.k publishes AddUserWord independently of onDictionaryModified.
            words.addWords(candidate.text, locale)
        }
    }
    override fun prepareEditorContext() = listener.canEdit()

    override val editorContextAvailable get() = listener.editorContextAvailable

    override fun loseEditorContext() = listener.loseEditorContext()

    override fun selection(start: Int, end: Int) {
        if (start > MAX_SNAPSHOT_UTF16 || end > MAX_SNAPSHOT_UTF16) loseEditorContext()
        if (editorContextAvailable) api.cursorSelectionChanged(start, end)
    }
    override fun capitalization() = api.capitalizationMode
    override fun capitalize(mode: Int) = api.setCapitalizationMode(mode)
    override fun punctuation(right: Boolean) {
        if (!listener.canEdit()) return
        if (right) api.hackSwipeRightOnPunc() else api.hackSwipeLeftOnPunc()
    }
    override fun punctuationAlternatives(): List<String> =
        if (closed) emptyList() else api.getLongPressOptsForButton(14)?.toList().orEmpty()

    override fun insertSymbol(symbol: String): Boolean {
        if (!listener.canEdit()) return false
        api.sendCharacter(symbol)
        return true
    }

    private fun applyDictionaryChanges() {
        val previous = listener.storedWords().toSet()
        val latest = listener.refreshDictionary()?.keys ?: return
        listener.applyingDictionary = true
        try {
            val removed = previous - latest
            for (word in removed) api.removeWordsFromDictionary(word)
            if (removed.isNotEmpty()) words.removeWords(removed.joinToString("\n"), locale)
            val added = latest - previous
            if (added.isNotEmpty()) words.addWords(added.joinToString("\n"), locale)
        } finally {
            listener.applyingDictionary = false
        }
    }

    override fun fixtureCommand(action: String) {
        if (closed || policy.privateField || !InputDiagnostics.enabled || !InputDiagnostics.removeSynthetic(action)) return
        val word = listener.storedWords().firstOrNull { it.equals("qevzuntral", true) } ?: return
        api.removeWordsFromDictionary(word)
        words.removeWords(word, locale)
        listener.explicitWordChange(1, word)
    }
    override fun inspectDictionary() {
        if (!closed && (InputDiagnostics.enabled || InputDiagnostics.compatibilityEnabled))
            InputDiagnostics.dictionary(listener.storedWords(), policy.privateField, api::knowsWord, api::getDictionaryWordType)
    }
    override fun close() {
        if (closed) return
        closed = true
        gate.close()
        try {
            try { api.endTypingSession(); api.finishCloseKeyboard(); api.flushGenericData() }
            finally { api.dispose() }
        } finally {
            try { words.dispose() } finally {
                try { listener.dispose() } finally { privateState?.deleteRecursively() }
            }
        }
    }
}
private fun FLKey.shape() = KeyShape(id, keyboardID, buttonType, x, y, width, height,
    labels?.toList().orEmpty(), hint.orEmpty())

private class NativeCallbacks(
    private val preferences: SharedPreferences,
    private val gate: CallbackGate,
    private val editor: EditorComposer,
    private val events: EngineEvents,
    private val dictionary: UserDictionary
) : FleksyListenerInterface(null, true) {
    var privateField = false
    var learning = true
    var manualWordAdds = true
    var applyingDictionary = false
    private var appliedWords: MutableMap<String, WordOrigin> = mutableMapOf()

    fun storedWords(): Set<String> = appliedWords.keys

    fun refreshDictionary(): Map<String, WordOrigin>? = try {
        dictionary.entries().toMutableMap().also { appliedWords = it }
    } catch (_: IOException) {
        null
    }

    private fun changeWord(kind: Int, word: String?): Boolean {
        if (!enabled() || applyingDictionary || privateField || word == null) return false
        val changed = try {
            dictionary.changed(kind, word, privateField, learning, manualWordAdds, appliedWords)
        } catch (_: IOException) {
            false
        }
        if (changed) when (kind) {
            0 -> appliedWords[word] = WordOrigin.MANUAL
            1 -> appliedWords.remove(word)
            2 -> appliedWords.putIfAbsent(word, WordOrigin.LEARNED)
        }
        return changed
    }

    fun explicitWordChange(kind: Int, word: String): Boolean {
        val changed = changeWord(kind, word)
        if (InputDiagnostics.enabled && changed) InputDiagnostics.record("dictionary.hostEvent", kind, word.length, 0)
        return changed
    }
    // Init creates the listener before subclass fields exist; callbacks are inert until attached.
    private fun enabled() = gate?.active == true
    // Once a snapshot is unrepresentable, this native owner cannot safely emit editor writes.
    // A new owner after restart or a language change probes the current editor again.
    private var contextChecked = false
    var editorContextAvailable = true
        private set
    private var openBatches = 0

    fun loseEditorContext() {
        if (!editorContextAvailable) return
        editorContextAvailable = false
        InputDiagnostics.record("editor.snapshot.unavailable")
        events.editorContextUnavailable()
    }

    private fun readSnapshot(): com.flexyboard.app.editor.EditorSnapshot? {
        if (!enabled() || !editorContextAvailable) return null
        val snapshot = editor.snapshot()
        if (!enabled()) return null
        contextChecked = true
        if (snapshot == null) loseEditorContext()
        return snapshot
    }

    fun canEdit(): Boolean = enabled() && editorContextAvailable &&
        (contextChecked || readSnapshot() != null)

    override fun onRequestEditorState(): FLEditorState = FLEditorState().apply {
        readSnapshot()?.let {
            text = it.text; selectionStart = it.selectionStart; selectionEnd = it.selectionEnd
        }
    }
    override fun onBeginBatchEdit() {
        if (canEdit()) { openBatches++; editor.beginBatch() }
    }
    override fun onEndBatchEdit() {
        if (enabled() && openBatches > 0) { openBatches--; editor.endBatch() }
    }
    override fun onSetComposingRegion(start: Int, end: Int) {
        if (InputDiagnostics.enabled) InputDiagnostics.record("callback.region", start, end)
        if (canEdit()) editor.region(start, end)
    }
    override fun onSetComposingText(text: String?, flag: Int) {
        if (InputDiagnostics.enabled) InputDiagnostics.record("callback.composing", text?.length ?: -1, flag)
        if (text != null && canEdit()) editor.composing(text, flag)
    }
    override fun onCommitText(text: String?) {
        if (InputDiagnostics.enabled) InputDiagnostics.record("callback.commit", text?.length ?: -1)
        if (text != null && canEdit()) editor.commit(text)
    }
    override fun onChangeSelection(start: Int, end: Int) { if (canEdit()) editor.selection(start, end) }
    override fun onSetInputtingText(text: String?, split: Int) { if (text != null && canEdit()) editor.inputting(text, split) }
    override fun onSetConvertingText(text: String?, split: Int) { if (text != null && canEdit()) editor.converting(text, split) }
    override fun onUpdateKeyboardUI() { if (enabled()) events.layoutChanged() }
    override fun onChangeKeyboardLayout(id: Int) { if (enabled()) events.layoutChanged() }
    override fun onChangeButtonType(from: Int, to: Int) { if (enabled()) events.layoutChanged() }
    override fun onLanguageButtonPress(forward: Boolean) { if (enabled()) events.languageRequested(forward) }
    override fun onButtonPressed(type: Int, id: Int): Boolean {
        if (!enabled()) return false
        if (InputDiagnostics.enabled) InputDiagnostics.record("callback.button", type, id)
        return when (type) {
            6 -> {
                val snapshot = readSnapshot()
                if (snapshot == null) true
                else if (snapshot.selectionStart == 0 && snapshot.selectionEnd == 0) {
                    events.deleteKey(); true
                } else false
            }
            24 -> { events.languageRequested(false); true }
            25 -> { events.languageRequested(true); true }
            7, 13, 19 -> true // Unsupported optional emoji/magic/voice panels.
            else -> false
        }
    }
    override fun onMessageReceived(type: Int, message: String?) {
        if (type == 9 && canEdit()) events.deleteKey()
    }
    override fun onReceiveSuggestions(words: Array<out String>?, selected: Int, type: Int) {
        if (enabled() && editorContextAvailable) events.suggestions(words?.toList().orEmpty(), selected, type)
    }
    override fun onSelectedSuggestionChanged(index: Int) { if (enabled() && editorContextAvailable) events.selected(index) }
    override fun onDictionaryModified(kind: Int, word: String?) {
        if (enabled() && editorContextAvailable) {
            if (InputDiagnostics.enabled) InputDiagnostics.record("dictionary.notification", kind,
                word?.length ?: -1, if (privateField) 1 else 0)
            changeWord(kind, word)
        }
    }
    override fun onReceiveCurrentWordPredictions(words: Array<out String>?, types: IntArray?) {
        if (!enabled() || !editorContextAvailable) return
        val candidates = words?.mapIndexedNotNull { index, word ->
            val type = types?.getOrNull(index) ?: return@mapIndexedNotNull null
            Candidate(word, type, index).takeIf { type in 0..4 }
        }.orEmpty()
        events.predictions(CandidateChannel.CURRENT_WORD, candidates)
    }
    override fun onReceiveHighlightsSuggestions(text: String?, json: String?) {
        if (enabled() && editorContextAvailable) {
            events.predictions(CandidateChannel.NEXT_WORD, json?.let(PredictionDecoder::nextWords).orEmpty())
        }
    }
    override fun containsKey(key: String?) = enabled() && key != null && preferences.contains(key)
    override fun getBoolean(key: String?, fallback: Boolean) = if (enabled()) preferences.getBoolean(key, fallback) else fallback
    override fun getFloat(key: String?, fallback: Float) = if (enabled()) preferences.getFloat(key, fallback) else fallback
    override fun getInt(key: String?, fallback: Int) = if (enabled()) preferences.getInt(key, fallback) else fallback
    override fun getLong(key: String?, fallback: Long) = if (enabled()) preferences.getLong(key, fallback) else fallback
    override fun getString(key: String?, fallback: String?) = if (enabled()) preferences.getString(key, fallback) else fallback
    private inline fun writePreference(key: String?, value: Any?, edit: SharedPreferences.Editor.() -> Unit) {
        val admitted = gate?.admitsPreferenceWrite(privateField) == true
        if (InputDiagnostics.enabled || InputDiagnostics.compatibilityEnabled) {
            InputDiagnostics.noisePreference(key, System.identityHashCode(gate), enabled(), privateField, admitted) {
                preferences.all[key] != value
            }
        }
        if (admitted) preferences.edit().apply(edit).apply()
    }
    override fun putBoolean(key: String?, value: Boolean) = writePreference(key, value) { putBoolean(key, value) }
    override fun putFloat(key: String?, value: Float) = writePreference(key, value) { putFloat(key, value) }
    override fun putInt(key: String?, value: Int) = writePreference(key, value) { putInt(key, value) }
    override fun putLong(key: String?, value: Long) = writePreference(key, value) { putLong(key, value) }
    override fun putString(key: String?, value: String?) = writePreference(key, value) { putString(key, value) }
    override fun removeKey(key: String?) = writePreference(key, null) { remove(key) }
}
