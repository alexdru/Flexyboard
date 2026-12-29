package com.flexyboard.app.engine

import android.os.SystemClock
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.flexyboard.app.diagnostics.InputDiagnostics
import com.flexyboard.app.editor.KotlinEditor
import flexyboard.engine.*
import flexyboard.engine.Point as EnginePoint
import kotlin.math.PI

internal class KotlinDriver(
    tag: String,
    private val gate: CallbackGate,
    private val connection: () -> InputConnection?,
    private val events: EngineEvents,
    private val models: KotlinModels,
    private val nextOwner: () -> Long,
    private val dictionary: () -> PersonalLearningDictionary,
) : EngineDriver {
    private val language = InputLanguage.entries.single { it.tag == tag }
    private var info = EditorInfo()
    private var field = FieldPolicy()
    private var settings = KeyboardSettings()
    private var engine: InputEngine? = null
    private var editor: KotlinEditor? = null
    private var snapshot: EditorSnapshot? = null
    private var width = 400
    private var height = 200
    private var updating = false
    private var shownFrame = -1L
    override val touchVersion get() = engine?.version
    val composing get() = gate.active && editor?.hasComposing == true

    fun bind(info: EditorInfo, settings: KeyboardSettings, policy: FieldPolicy) {
        if (engine != null && (this.info !== info || field != policy || this.settings != settings)) finish()
        this.info = info
        this.settings = settings
        this.field = policy
    }

    override fun configure(policy: FieldPolicy, options: NativeTypingOptions) {
        field = policy
    }

    private fun policy(): EditorPolicy {
        val type = info.inputType
        val password = field.textType == 1
        val autocomplete = type and InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE != 0
        val action = when (field.action) {
            0, 1 -> EditorAction.SEARCH
            2 -> EditorAction.NEXT
            3 -> EditorAction.SEND
            5 -> EditorAction.DONE
            else -> EditorAction.ENTER
        }
        return EditorPolicy(
            kind = when {
                password -> if (field.numberMode) FieldKind.NUMBER else FieldKind.PASSWORD
                type == InputType.TYPE_NULL -> FieldKind.TYPE_NULL
                field.numberMode -> FieldKind.NUMBER
                field.textType in 2..3 -> FieldKind.ADDRESS
                else -> FieldKind.TEXT
            },
            noSuggestions = type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0,
            noPersonalizedLearning = field.privateField || action == EditorAction.SEARCH,
            autoComplete = autocomplete,
            contextAccess = if (password || autocomplete) ContextAccess.ACTIONS_ONLY else ContextAccess.VERIFIED,
            multiline = type and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0,
            enterAction = action,
            capabilities = EditorCapabilities(
                composing = field.allowComposing,
                automaticCorrection = field.autoCorrecting,
                manualCandidates = field.showCandidates,
                showCandidates = field.showCandidates,
            ),
        )
    }

    override fun start() {
        val current = connection() ?: return
        if (!gate.active || editor?.active == true && engine?.version != null) return
        current.finishComposingText()
        if (!gate.active || connection() !== current) return
        val policy = policy()
        val bridge = KotlinEditor({ connection().takeIf { gate.active } }, current, EditorOwner(nextOwner()), info,
            policy.allowsSurroundingText)
        val state = bridge.snapshot()
        val personal = if (policy.personal) dictionary() else PersonalLearningDictionary()
        val input = InputEngine(models.forProfile(settings.saferCorrection), personal, TrajectorySpatialModel(refined = true))
        input.start(state, language, InputLanguage.entries.filter { it.tag == language.tag || it.tag in settings.enabled },
            policy, EngineSettings(
                automaticCorrection = settings.autocorrection,
                undoCorrection = settings.backspaceUndo,
                autoSpaceAfterPunctuation = true,
                doubleSpace = settings.doubleSpacePunctuation,
                repeatedPunctuation = if (settings.repeatedPunctuation) RepeatedPunctuation.KEEP_SINGLE_SPACE
                    else RepeatedPunctuation.INSERT_SPACE,
                manualRemember = settings.manualWordAdds,
                learningSignals = settings.wordLearning,
            ), size())
        editor = bridge
        engine = input
        snapshot = state
        events.layoutChanged()
        publish()
    }

    override fun finish() {
        if (gate.active) editor?.finish()
        engine?.end()
        editor = null
        engine = null
        snapshot = null
        shownFrame = -1
    }

    override fun close() = finish()

    private fun size(): KeyboardSize {
        val gap = settings.appearance.insetDp.coerceIn(0, 4)
        return KeyboardSize(width, height, horizontalGap = gap.coerceAtMost(width / 24),
            verticalGap = gap.coerceAtMost(height / 8))
    }

    override fun geometry(width: Float, height: Float) {
        if (width < 32 || height < 16 || this.width == width.toInt() && this.height == height.toInt()) return
        this.width = width.toInt()
        this.height = height.toInt()
        engine?.let { input -> input.version?.let { input.resize(it, size()) } }
        events.layoutChanged()
    }

    override fun keys(): List<KeyShape> {
        val input = engine ?: return emptyList()
        val keyboard = when (input.geometry.page) {
            KeyboardPage.LETTERS -> if (capitalization() == 0) 0 else 1
            KeyboardPage.SYMBOLS -> 2
            KeyboardPage.MORE_SYMBOLS -> 3
            KeyboardPage.NUMERIC -> 13
            KeyboardPage.EMOJI -> 0
        }
        return input.geometry.keys.mapIndexed { index, key ->
            val spec = key.spec
            val bounds = key.bounds
            val type = when (spec.action) {
                KeyAction.TYPE -> 1
                KeyAction.LANGUAGE -> 24
                KeyAction.SHIFT -> 2
                KeyAction.ENTER -> 3
                KeyAction.SPACE -> 5
                KeyAction.BACKSPACE -> 6
                KeyAction.PAGE -> when (spec.targetPage) {
                    KeyboardPage.LETTERS -> 12
                    KeyboardPage.EMOJI -> if (keyboard in 0..1) 13 else 20
                    KeyboardPage.SYMBOLS -> 15
                    else -> 8
                }
            }
            KeyShape(index, keyboard, type, bounds.center.x.toFloat(), bounds.center.y.toFloat(),
                bounds.width.toFloat(), bounds.height.toFloat(), listOf(spec.text(input.shift)) + spec.secondary)
        }
    }

    override fun nearest(point: Point): KeyShape? {
        val input = engine ?: return null
        val hit = input.geometry.hit(point.engine()) ?: return null
        return keys().getOrNull(input.geometry.keys.indexOf(hit))
    }

    override fun tap(press: PressPosition) {
        perform { input, version ->
            val key = input.geometry.hit(press.start.engine()) ?: return@perform EngineResult()
            if (key.spec.action == KeyAction.LANGUAGE) {
                events.languageRequested(true)
                EngineResult()
            } else input.tap(version, TouchSample(press.start.engine(), press.end.engine(), press.duration.coerceAtLeast(0)),
                SystemClock.uptimeMillis())
        }
    }

    override fun swipe(press: PressPosition, angle: Float): Boolean {
        val direction = when {
            angle < PI / 4 || angle >= 7 * PI / 4 -> SwipeDirection.DOWN
            angle < 3 * PI / 4 -> SwipeDirection.LEFT
            angle < 5 * PI / 4 -> SwipeDirection.UP
            else -> SwipeDirection.RIGHT
        }
        if (nearest(press.start)?.type == 5 && direction in setOf(SwipeDirection.LEFT, SwipeDirection.RIGHT)) {
            if (settings.languageGesture && settings.enabled.size > 1)
                events.languageRequested(direction == SwipeDirection.RIGHT)
            else if (settings.typingGesture) dispatch(EngineAction.Swipe(direction))
        } else dispatch(EngineAction.Swipe(direction))
        return true
    }

    override fun backspace(distance: Float) =
        dispatch(if (distance > 0) EngineAction.DeleteWord else EngineAction.Backspace)
    override fun space() = dispatch(EngineAction.Space)
    override fun suggestion(next: Boolean) =
        dispatch(EngineAction.Swipe(if (next) SwipeDirection.DOWN else SwipeDirection.UP))
    override fun capitalization() = engine?.shift?.ordinal ?: 0
    override fun capitalize(mode: Int) {
        perform { input, version ->
            input.setShift(version, ShiftState.entries[mode.coerceIn(0, 2)])
            EngineResult()
        }
    }
    override fun punctuation(right: Boolean) = dispatch(EngineAction.Punctuation(if (right) "." else ","))
    override fun insertSymbol(symbol: String): Boolean {
        dispatch(EngineAction.Type(symbol))
        return true
    }

    override fun candidate(candidate: Candidate, press: PressPosition) {
        perform { input, version ->
            val choice = input.candidateDown(version, candidate.frameId, candidate.nativeIndex)
                ?: return@perform EngineResult()
            input.dispatch(version, EngineAction.Choose(choice))
        }
    }

    override fun selection(start: Int, end: Int) = selection(start, end, -1, -1)

    fun selection(start: Int, end: Int, composingStart: Int, composingEnd: Int) {
        val bridge = editor ?: return
        if (updating || !gate.active || !bridge.active) return
        val previous = snapshot ?: return
        val current = bridge.snapshot()
        val reported = KotlinEditor.selection(start, end)
        if (current.window != null && current.selection != reported) return
        if (current.window == previous.window && reported == previous.selection) return
        refresh(bridge.external(start, end, if (composingStart >= 0 && composingEnd >= composingStart)
            TextRange(composingStart, composingEnd) else null))
    }

    fun synchronize(): Selection? {
        val bridge = editor?.takeIf { it.active } ?: return null
        bridge.finish()
        val state = bridge.rebase(bridge.snapshot())
        refresh(state)
        return state.selection
    }

    private fun refresh(state: EditorSnapshot) {
        snapshot = state
        engine?.refresh(state)
        publish()
    }

    private fun dispatch(action: EngineAction) = perform { input, version -> input.dispatch(version, action) }

    private fun perform(action: (InputEngine, InputVersion) -> EngineResult) {
        val bridge = editor ?: return
        val input = engine ?: return
        if (!gate.active || !bridge.active || updating) return
        updating = true
        try {
            var before = bridge.snapshot()
            if (before != snapshot) {
                before = bridge.rebase(before)
                refresh(before)
            }
            val version = input.version ?: return
            val start = SystemClock.elapsedRealtimeNanos()
            val oldGeometry = input.geometry
            val oldShift = input.shift
            val plan = action(input, version).edit
            val decoded = SystemClock.elapsedRealtimeNanos()
            if (plan != null && gate.active) {
                val ack = bridge.apply(plan, before)
                snapshot = ack.snapshot
                val result = input.acknowledge(ack)
                if (InputDiagnostics.enabled) InputDiagnostics.record("kotlin.edit",
                    plan.mode.ordinal, ack.status.ordinal, if (result.accepted) 1 else 0,
                    decoded - start, SystemClock.elapsedRealtimeNanos() - decoded)
            }
            if (oldGeometry !== input.geometry || oldShift != input.shift) events.layoutChanged()
            publish()
        } finally {
            updating = false
        }
    }

    private fun publish() {
        val frame = engine?.frame ?: return
        if (frame.id == shownFrame || !gate.active) return
        shownFrame = frame.id
        val selected = engine?.selectedCandidate
        val words = frame.entries.mapIndexed { index, item ->
            Candidate(item.text, if (item.kind != CandidateKind.NEXT && item.text == selected) 2 else -1, index, frame.id)
        }
        events.combinedCandidates(words)
    }

    private fun Point.engine() = EnginePoint(x.toDouble(), y.toDouble())
}
