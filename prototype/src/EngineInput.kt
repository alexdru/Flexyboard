package flexyboard.engine

enum class FieldKind { TEXT, PASSWORD, NUMBER, ADDRESS, TYPE_NULL }
enum class ContextAccess { VERIFIED, ACTIONS_ONLY }

data class EditorCapabilities(
    val literal: Boolean = true,
    val composing: Boolean = true,
    val automaticCorrection: Boolean = true,
    val manualCandidates: Boolean = true,
    val showCandidates: Boolean = true,
    val gestures: Boolean = true,
    val personalization: Boolean = true,
    val editorActions: Boolean = true,
)

data class EditorPolicy(
    val kind: FieldKind = FieldKind.TEXT,
    val noSuggestions: Boolean = false,
    val noPersonalizedLearning: Boolean = false,
    val autoComplete: Boolean = false,
    val contextAccess: ContextAccess = ContextAccess.VERIFIED,
    val multiline: Boolean = false,
    val enterAction: EditorAction = EditorAction.ENTER,
    val capabilities: EditorCapabilities = EditorCapabilities(),
) {
    private val textField get() = kind == FieldKind.TEXT && !autoComplete && allowsSurroundingText
    val allowsSurroundingText get() = contextAccess == ContextAccess.VERIFIED &&
        kind != FieldKind.PASSWORD && kind != FieldKind.TYPE_NULL
    internal val compose get() = textField && !noSuggestions && capabilities.composing
    internal val correct get() = textField && !noSuggestions && capabilities.automaticCorrection
    internal val manual get() = textField && !noPersonalizedLearning && capabilities.manualCandidates
    internal val show get() = textField && !noSuggestions && !noPersonalizedLearning && capabilities.showCandidates
    internal val personal get() = textField && !noSuggestions && !noPersonalizedLearning && capabilities.personalization
    internal val punctuation get() = textField
}

enum class SwipeDirection { LEFT, RIGHT, UP, DOWN }
enum class RepeatedPunctuation { INSERT_SPACE, KEEP_SINGLE_SPACE }

data class EngineSettings(
    val automaticCorrection: Boolean = true,
    val undoCorrection: Boolean = false,
    val autoSpaceAfterPunctuation: Boolean = false,
    val doubleSpace: Boolean = false,
    val repeatedPunctuation: RepeatedPunctuation = RepeatedPunctuation.INSERT_SPACE,
    val manualRemember: Boolean = true,
    val learningSignals: Boolean = false,
    val invertHorizontalSwipes: Boolean = false,
    val holdMs: Long = 450,
    val doubleShiftMs: Long = 300,
    val minSwipeDistance: Double = 20.0,
    val minSwipeSpeed: Double = .15,
    val trackpadStep: Double = 16.0,
    val spatialAdaptation: Boolean = false,
) {
    init {
        require(holdMs > 0 && doubleShiftMs > 0)
        require(listOf(minSwipeDistance, minSwipeSpeed, trackpadStep).all { it.isFinite() && it > 0 })
    }
}

enum class CandidateKind { RAW, PREFIX, CORRECTION, NEXT, REMEMBER }
data class Candidate(val kind: CandidateKind, val text: String)
data class CandidateFrame(val id: Long, val version: InputVersion, val entries: List<Candidate>)
class CandidatePress internal constructor(val frame: CandidateFrame, val index: Int)

sealed interface EngineAction {
    /** Keyboard, hardware key or accessibility activation. */
    data class Type(val text: String) : EngineAction
    /** Clipboard, snippets and other external payloads bypass the word pipeline. */
    data class InsertExternal(val text: String) : EngineAction
    data object Space : EngineAction
    data object Backspace : EngineAction
    data object DeleteWord : EngineAction
    data class Swipe(val direction: SwipeDirection) : EngineAction
    data class Choose(val press: CandidatePress) : EngineAction
    data class Shift(val timeMs: Long) : EngineAction
    data class Page(val page: KeyboardPage) : EngineAction
    data class ChangeLanguage(val language: InputLanguage) : EngineAction
    data class Punctuation(val text: String) : EngineAction
    data class Cursor(val steps: Int, val extend: Boolean = false) : EngineAction
    data object Enter : EngineAction
    data object Clear : EngineAction
}

enum class TimerKind { HOLD, DELETE_REPEAT, WORD_REPEAT }
class PointerHandle internal constructor(val id: Int)
data class InputTimer(val version: InputVersion, val id: Long, val pointer: PointerHandle,
                      val kind: TimerKind, val notBeforeMs: Long)
data class SecondaryChoices(val pointerId: Int, val entries: List<String>)
data class LearningSignal(val language: InputLanguage, val spelling: String)

data class EngineResult(
    val edit: EditPlan? = null,
    val timer: InputTimer? = null,
    val secondary: SecondaryChoices? = null,
    val pointer: PointerHandle? = null,
)

data class AckResult(
    val accepted: Boolean,
    val dictionaryWrite: DictionaryWrite? = null,
    val learningSignal: LearningSignal? = null,
    val learningWrite: LearningWrite? = null,
)
