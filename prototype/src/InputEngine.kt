package flexyboard.engine

import java.util.Collections

private const val WORD_LIMIT = 64
private const val CANDIDATE_LIMIT = 8
private val wordPattern = Regex("[\\p{L}\\p{M}\\p{N}]+(?:['’][\\p{L}\\p{M}\\p{N}]+)*")
private val punctuation = setOf(".", ",", "!", "?", ":", ";", "…")

/** Serialized, host-driven engine. The host owns the editor and applies plans before sending ACKs. */
class InputEngine(
    private val model: LanguageModel,
    private val dictionary: PersonalDictionary = PersonalLearningDictionary(),
    private val spatial: SpatialModel = DirectionalSpatialModel(),
    private val layouts: Map<InputLanguage, KeyboardLayout> =
        InputLanguage.entries.associateWith(StandardLayouts::forLanguage),
    private val adaptation: PersonalSpatialModel? = null,
) {
    private data class Word(
        val start: Int,
        val raw: String,
        val observations: List<WordTouch>,
        val variants: List<String> = listOf(raw),
        val index: Int = 0,
        val suffix: String = "",
        val undo: Boolean = false,
        val automaticIndex: Int? = null,
        val remember: Boolean = false,
        val reviewed: Boolean = false,
        val accepted: Boolean = false,
        val touchGeneration: Long? = null,
    ) {
        val text get() = variants[index]
        val range get() = TextRange(start, start + text.length)
        val whole get() = TextRange(start, range.end + suffix.length)
    }

    private data class State(
        val word: Word? = null,
        val overflow: Boolean = false,
        val autoSpace: Boolean = false,
        val spaceRun: Int = 0,
        val next: Boolean = false,
        val shift: ShiftState = ShiftState.OFF,
        val lastConfirmed: String? = null,
    )

    private data class Expected(
        val selection: Selection?,
        val composing: TextRange?,
        val evidence: Pair<TextRange, String>?,
        val window: TextWindow?,
    )

    private data class Pending(
        val plan: EditPlan,
        val state: State,
        val expected: Expected?,
        val remember: String?,
        val learning: LearningSignal?,
        val confirmation: Confirmation?,
        val language: InputLanguage?,
        val clearContext: Boolean,
    )

    private data class Confirmation(val word: Word, val unknown: Boolean, val previous: String?,
                                    val lexical: Boolean, val spatial: Boolean)

    private var state = State()
    private var snapshot: EditorSnapshot? = null
        set(value) {
            field = value
            boundaries = null
        }
    private var boundaries: List<Int>? = null
    private var contextFloor = 0
    private var pending: Pending? = null
    private var sequence = 0L
    private var session = 0L
    private var geometryGeneration = 0L
    private var languageGeneration = 0L
    private var policy = EditorPolicy()
    private var settings = EngineSettings()
    private var enabledLanguages = listOf(InputLanguage.EN, InputLanguage.RU)
    private var lastShiftTime: Long? = null
    private var size = KeyboardSize(400, 200)

    var language: InputLanguage = InputLanguage.EN
        private set
    var geometry: KeyboardGeometry = KeyboardGeometry(layouts.getValue(language), KeyboardPage.LETTERS, size)
        private set
    var frame: CandidateFrame? = null
        private set
    val shift get() = state.shift
    val selectedCandidate get() = state.word?.text
    val version: InputVersion?
        get() = snapshot?.let { InputVersion(it.owner, it.revision, session, geometryGeneration, languageGeneration) }

    private val editor get() = checkNotNull(snapshot)

    fun start(
        initial: EditorSnapshot,
        language: InputLanguage = InputLanguage.EN,
        enabled: List<InputLanguage> = listOf(InputLanguage.EN, InputLanguage.RU),
        policy: EditorPolicy = EditorPolicy(),
        settings: EngineSettings = EngineSettings(),
        size: KeyboardSize = KeyboardSize(400, 200),
    ): InputVersion {
        require(language in enabled && enabled.all { layouts[it]?.language == it })
        val page = if (policy.kind == FieldKind.NUMBER) KeyboardPage.NUMERIC else KeyboardPage.LETTERS
        val initialGeometry = KeyboardGeometry(layouts.getValue(language), page, size)
        end()
        session++
        languageGeneration++
        geometryGeneration++
        this.language = language
        this.policy = policy
        this.settings = settings
        this.size = size
        enabledLanguages = enabled.distinct()
        geometry = initialGeometry
        snapshot = sanitize(initial)
        contextFloor = initial.window?.start ?: 0
        state = State(next = true)
        publish()
        return checkNotNull(version)
    }

    fun end() {
        snapshot = null
        pending = null
        frame = null
        state = State()
        pointer = null
        lastShiftTime = null
    }

    /** Supply an external update for this session. A new owner must start a new session. */
    fun refresh(update: EditorSnapshot): Boolean {
        val current = snapshot ?: return false
        if (update.owner != current.owner || update.revision.value <= current.revision.value) return false
        snapshot = sanitize(update)
        pending = null
        resetInput()
        return true
    }

    fun resize(version: InputVersion, size: KeyboardSize): Boolean {
        if (!current(version)) return false
        val updated = KeyboardGeometry(layouts.getValue(language), geometry.page, size)
        this.size = size
        geometry = updated
        geometryGeneration++
        pointer = null
        state = revokeRemember(state)
        publish()
        return true
    }

    private fun sanitize(value: EditorSnapshot) =
        if (policy.allowsSurroundingText) value else value.copy(window = null)

    private fun resetInput() {
        session++
        contextFloor = editor.selection?.focus ?: Int.MAX_VALUE
        state = State()
        pointer = null
        lastShiftTime = null
        publish()
    }

    fun acknowledge(ack: EditAck): AckResult {
        val work = pending ?: return AckResult(false)
        if (ack.planId != work.plan.id || ack.version != work.plan.version) return AckResult(false)
        pending = null
        val after = ack.snapshot?.let(::sanitize)
        if (after == null || after.owner != editor.owner || ack.status == AckStatus.CONNECTION_CHANGED) {
            end()
            return AckResult(false)
        }
        val newer = after.revision.value > editor.revision.value
        if (ack.status != AckStatus.APPLIED || after.revision != editor.revision.next() || !matches(work.expected, after)) {
            if (newer) {
                snapshot = after
                resetInput()
            } else if (ack.status == AckStatus.REFUSED && after == editor) {
                resetInput()
            } else {
                end()
            }
            return AckResult(false)
        }
        snapshot = after
        state = work.state
        if (state.word?.let { after.window?.read(it.whole) != it.text + it.suffix } == true)
            state = State(shift = state.shift)
        if (work.clearContext || work.plan.mode == EditMode.SAFE_FALLBACK)
            contextFloor = after.selection?.focus ?: Int.MAX_VALUE
        val write = work.remember?.let { dictionary.remember(language, it) }
        val confirmation = work.confirmation?.takeIf {
            after.window?.read(it.word.whole) == it.word.text + it.word.suffix
        }
        val learningWrite = confirmation?.takeIf { it.lexical }?.let {
            (dictionary as? PersonalLearningDictionary)?.confirm(language, it.word.text, it.unknown, it.previous)
        }
        confirmation?.takeIf { it.spatial }?.word?.let { adaptation?.confirm(geometry, it.text, it.observations) }
        if (confirmation != null && (learningWrite == LearningWrite.COUNTED || learningWrite == LearningWrite.LEARNED) &&
            (!confirmation.unknown || (learningWrite == LearningWrite.LEARNED ||
                dictionary.contains(language, confirmation.word.text)))) {
            state = state.copy(lastConfirmed = confirmation.word.text)
        }
        work.language?.let(::applyLanguage)
        publish()
        return AckResult(true, write, work.learning.takeIf { confirmation != null }, learningWrite)
    }

    private fun matches(expected: Expected?, after: EditorSnapshot): Boolean {
        if (expected == null) return true
        if (expected.selection != after.selection || expected.composing != after.composing) return false
        val window = after.window
        if (expected.evidence?.let { (range, value) -> window?.read(range) != value } == true) return false
        val prior = expected.window ?: return true
        if (window == null) return false
        if (!prior.truncatedRight && !window.truncatedRight && prior.end != window.end) return false
        val start = maxOf(prior.start, window.start)
        val end = minOf(prior.end, window.end)
        return start <= end && prior.read(TextRange(start, end)) == window.read(TextRange(start, end))
    }

    private fun current(version: InputVersion) = this.version == version && pending == null

    private fun issue(
        operations: List<EditorOperation>,
        next: State,
        expected: Expected?,
        remember: String? = null,
        learning: LearningSignal? = null,
        confirmation: Confirmation? = null,
        language: InputLanguage? = null,
        clearContext: Boolean = false,
    ): EngineResult {
        val plan = EditPlan(++sequence, checkNotNull(version), editor.selection, editor.composing,
            Collections.unmodifiableList(operations.toList()),
            if (expected == null) EditMode.SAFE_FALLBACK else EditMode.VERIFIED)
        pending = Pending(plan, next, expected, remember, learning, confirmation, language, clearContext)
        // No candidate can be acted on while the host applies a plan.
        frame = null
        return EngineResult(edit = plan)
    }

    private fun replace(
        range: TextRange,
        text: String,
        next: State = State(shift = state.shift),
        composing: TextRange? = null,
        learning: LearningSignal? = null,
        confirmation: Confirmation? = null,
        clearContext: Boolean = false,
    ): EngineResult {
        val window = editor.window ?: return EngineResult()
        val before = window.read(range) ?: return EngineResult()
        if (range.start > Int.MAX_VALUE - text.length ||
            !safeBoundary(window, range.start) || !safeBoundary(window, range.end)) return EngineResult()
        val end = range.start + text.length
        val selection = Selection(end)
        val updatedWindow = text.takeIf {
            val length = window.text.length.toLong() - range.length + text.length
            length <= SNAPSHOT_LIMIT && length <= Int.MAX_VALUE - window.start
        }?.let {
            window.copy(text = window.text.replaceRange(range.start - window.start, range.end - window.start, it))
        }
        return issue(
            listOf(EditorOperation.Replace(range, before, text), EditorOperation.SetComposing(composing)),
            next, Expected(selection, composing, TextRange(range.start, end) to text, updatedWindow),
            learning = learning, confirmation = confirmation, clearContext = clearContext,
        )
    }

    private fun finish(next: State, changeLanguage: InputLanguage? = null, remember: String? = null,
                       preserveComposing: Boolean = false, clearContext: Boolean = false): EngineResult {
        val composing = editor.composing.takeIf { preserveComposing }
        val evidence = state.word?.let { it.whole to (it.text + it.suffix) }
        val expected = Expected(editor.selection, composing, evidence, editor.window)
        return issue(listOf(EditorOperation.SetComposing(composing)), next, expected,
            remember = remember, language = changeLanguage, clearContext = clearContext)
    }

    private fun fallback(operation: EditorOperation, next: State = State(shift = state.shift)) =
        issue(listOf(operation), next, null)

    private fun safeBoundary(window: TextWindow, absolute: Int): Boolean {
        if (absolute == window.start && window.truncatedLeft || absolute == window.end && window.truncatedRight)
            return false
        val edges = boundaries ?: Graphemes.boundaries(window.text).also { boundaries = it }
        return edges.binarySearch(absolute - window.start) >= 0
    }

    private fun selectionRange(): TextRange? {
        val window = editor.window ?: return null
        val range = editor.selection?.range ?: return null
        return range.takeIf { window.covers(it) && safeBoundary(window, it.start) && safeBoundary(window, it.end) }
    }

    private fun composing(word: Word) = word.range.takeIf { policy.compose && !word.accepted }

    private fun canDecode() = model.isReady(language) && (policy.correct || policy.manual || policy.show)

    private fun personalLexicon() = (dictionary as? PersonalLexicon)
        ?.takeIf { policy.personal && (settings.manualRemember || settings.learningSignals) }

    private fun spatialLearning() = policy.personal && settings.spatialAdaptation && adaptation != null

    private fun hasWordStart(word: Word): Boolean {
        val window = editor.window ?: return false
        val local = word.start - window.start
        if (local == 0) return !window.truncatedLeft
        if (local !in 1..window.text.length) return false
        val before = window.text.codePointBefore(local)
        return !Character.isLetterOrDigit(before) && Character.getType(before) !in 6..8 &&
            before != 39 && before != 0x2019
    }

    private fun context(before: Int): List<String> {
        if (policy.noPersonalizedLearning) return emptyList()
        val window = editor.window ?: return emptyList()
        val start = maxOf(window.start, contextFloor)
        if (start >= before) return emptyList()
        val left = window.read(TextRange(start, before)) ?: return emptyList()
        val segment = left.substringAfterLastSentence()
        val tokens = wordPattern.findAll(segment).toList()
        return tokens.filterNot {
            start == window.start && window.truncatedLeft && segment.length == left.length && it.range.first == 0
        }.takeLast(2).map { it.value }
    }

    private fun String.substringAfterLastSentence(): String =
        substring(indexOfLast { it in ".!?…\r\n" } + 1)

    private fun nextContext(): List<String> {
        if (!state.next || editor.selection?.collapsed != true) return emptyList()
        val cursor = editor.selection?.focus ?: return emptyList()
        val window = editor.window ?: return emptyList()
        if (cursor <= window.start || window.read(TextRange(cursor - 1, cursor)) != " ") return emptyList()
        return context(cursor)
    }

    private fun choices(values: List<String>) = values.asSequence().filter { candidate ->
        candidate.length in 1..128 && candidate.split(' ').all(::isWord)
    }.distinct().take(CANDIDATE_LIMIT).toList()

    private fun publish() {
        val version = version ?: return
        val word = state.word
        val entries = if (!policy.show) emptyList() else buildList {
            if (word != null && !word.accepted) {
                add(Candidate(CandidateKind.RAW, word.raw))
                if (word.suffix.isEmpty()) {
                    val personal = personalLexicon().takeIf { model is PersonalCandidateModel }
                    val prefix = personal?.complete(language, word.raw, CANDIDATE_LIMIT).orEmpty() +
                        model.lexicon.complete(language, word.raw, CANDIDATE_LIMIT)
                    addAll(choices(prefix)
                        .filter { it != word.raw }.map { Candidate(CandidateKind.PREFIX, it) })
                } else {
                    addAll(word.variants.drop(1).map { Candidate(CandidateKind.CORRECTION, it) })
                }
                if (word.remember) add(Candidate(CandidateKind.REMEMBER, word.raw))
            } else if (word?.suffix?.isNotEmpty() == true) {
                addAll(word.variants.map { Candidate(CandidateKind.CORRECTION, it) })
            }
            val previous = nextContext()
            if (previous.isNotEmpty()) {
                val personal = personalLexicon()
                val predictions = if (model is PersonalCandidateModel && personal != null)
                    model.next(language, previous, CANDIDATE_LIMIT, personal)
                else model.next(language, previous, CANDIDATE_LIMIT)
                addAll(choices(predictions).map { Candidate(CandidateKind.NEXT, it) })
            }
        }
        frame = CandidateFrame(++sequence, version, Collections.unmodifiableList(entries.toList()))
    }

    fun candidateDown(version: InputVersion, frameId: Long, index: Int): CandidatePress? {
        val shown = frame ?: return null
        if (!current(version) || pointer != null || shown.id != frameId || index !in shown.entries.indices) return null
        return CandidatePress(shown, index)
    }

    private fun revokeRemember(state: State) = state.copy(word = state.word?.copy(remember = false))

    fun dispatch(version: InputVersion, action: EngineAction): EngineResult {
        if (!current(version)) return EngineResult()
        pointer = null
        return dispatch(action)
    }

    private fun dispatch(action: EngineAction): EngineResult {
        if (action !is EngineAction.Shift) lastShiftTime = null
        val rememberCommand = action is EngineAction.Choose &&
            action.press.frame.entries.getOrNull(action.press.index)?.kind == CandidateKind.REMEMBER
        val up = action == EngineAction.Swipe(SwipeDirection.UP)
        // Compare a candidate press to the frame captured on DOWN before revoking its permit.
        if (action is EngineAction.Choose && action.press.frame !== frame) return EngineResult()
        val revoked = state.word?.remember == true && !up && !rememberCommand
        if (revoked) state = revokeRemember(state)
        val result = when (action) {
            is EngineAction.Type -> type(action.text)
            is EngineAction.InsertExternal -> literal(action.text, clearContext = true)
            EngineAction.Space -> space()
            EngineAction.Backspace -> delete(word = false)
            EngineAction.DeleteWord -> delete(word = true)
            is EngineAction.Swipe -> swipe(action.direction)
            is EngineAction.Choose -> choose(action.press.index)
            is EngineAction.Shift -> toggleShift(action.timeMs)
            is EngineAction.Page -> page(action.page)
            is EngineAction.ChangeLanguage -> changeLanguage(action.language)
            is EngineAction.Punctuation -> punctuate(action.text)
            is EngineAction.Cursor -> cursor(action.steps, action.extend)
            EngineAction.Enter -> enter()
            EngineAction.Clear -> finish(State(shift = state.shift), clearContext = true)
        }
        if (revoked && result.edit == null) publish()
        return result
    }

    private fun literal(text: String, next: State = State(shift = state.shift),
                        clearContext: Boolean = false): EngineResult {
        if (!policy.capabilities.literal || text.isEmpty()) return EngineResult()
        val range = selectionRange()
        if (range == null || range.start > Int.MAX_VALUE - text.length)
            return fallback(EditorOperation.InsertLiteral(text), next)
        return replace(range, text, next, clearContext = clearContext)
    }

    private fun type(text: String, observation: SpatialObservation? = null): EngineResult {
        if (!policy.capabilities.literal || text.isEmpty()) return EngineResult()
        val nextShift = if (state.shift == ShiftState.ONCE) ShiftState.OFF else state.shift
        val next = State(shift = nextShift, lastConfirmed = state.lastConfirmed)
        if (!isWord(text) || !(canDecode() || policy.compose)) return literal(text, State(shift = nextShift))
        val range = selectionRange() ?: return literal(text, next)
        if (range.start > Int.MAX_VALUE - text.length) return literal(text, next)
        val old = state.word
        val continuing = old?.takeIf { it.suffix.isEmpty() && !it.accepted }
        val raw = continuing?.raw.orEmpty() + text
        if (state.overflow || raw.length > WORD_LIMIT) return replace(range, text, next.copy(overflow = true))
        val word = Word(continuing?.start ?: range.start, raw,
            continuing?.observations.orEmpty() +
                listOfNotNull(observation?.let { WordTouch(continuing?.raw?.length ?: 0, it) }),
            touchGeneration = continuing?.touchGeneration ?: geometryGeneration)
        val confirmation = old?.takeIf {
            model.isReady(language) && policy.personal && (settings.learningSignals || spatialLearning()) &&
                range.length == 0 && range.start == it.whole.end &&
                it.suffix == " " && personalWord(it.text) && hasWordStart(it) &&
                (it.accepted || it.index == 0)
        }?.let {
            val unknown = !model.lexicon.contains(language, it.text)
            val lexical = settings.learningSignals && (!unknown || dictionary.contains(language, it.text) ||
                it.reviewed || it.accepted && it.text == it.raw)
            val spatial = spatialLearning() && !unknown && it.text == it.raw && it.touchGeneration == geometryGeneration
            if (lexical || spatial) Confirmation(it, unknown, state.lastConfirmed, lexical, spatial) else null
        }
        val signal = confirmation?.takeIf { it.lexical && it.unknown && it.word.reviewed && !dictionary.contains(language, it.word.raw) }
            ?.let { LearningSignal(language, normalized(it.word.raw)) }
        return replace(range, text, next.copy(word = word, lastConfirmed = state.lastConfirmed.takeIf { continuing != null }),
            composing(word), signal, confirmation)
    }

    private fun space(): EngineResult {
        if (!policy.capabilities.literal) return EngineResult()
        val word = state.word
        val range = selectionRange()
        if (range == null) return literal(" ")
        if (settings.doubleSpace && policy.punctuation && state.spaceRun == 1) {
            val at = range.start
            val window = editor.window ?: return EngineResult()
            if (range.length == 0 && at >= 2 && at - 2 >= window.start &&
                window.read(TextRange(at - 1, at)) == " " &&
                window.read(TextRange(at - 2, at - 1))?.lastOrNull()?.isLetterOrDigit() == true) {
                return replace(TextRange(at - 1, at), ". ", State(autoSpace = true, spaceRun = 2, shift = state.shift))
            }
        }
        if (state.autoSpace && state.spaceRun < 2) {
            state = state.copy(spaceRun = 2)
            publish()
            return EngineResult()
        }
        if (state.autoSpace && settings.repeatedPunctuation == RepeatedPunctuation.KEEP_SINGLE_SPACE)
            return EngineResult()
        if (word == null || word.suffix.isNotEmpty()) {
            return replace(range, " ", State(spaceRun = 1, next = true, shift = state.shift))
        }
        val boundary = (if (word.accepted) word else boundary(word)).copy(suffix = " ")
        return replace(word.range, boundary.text + boundary.suffix,
            state.copy(word = boundary, spaceRun = 1, next = true), composing(boundary))
    }

    private fun boundary(word: Word): Word {
        if (!canDecode()) return word
        val personalEnabled = policy.personal && (settings.manualRemember || settings.learningSignals)
        val known = model.lexicon.contains(language, word.raw) || (personalEnabled && dictionary.contains(language, word.raw))
        val query = WordQuery(language, word.raw, word.observations, context(word.start))
        val personal = personalLexicon()
        val ranked = if (model is PersonalCandidateModel && personal != null)
            model.boundary(query, personal) else model.boundary(query)
        val automatic = ranked.automatic?.takeIf { choices(listOf(it)).isNotEmpty() && it != word.raw }
        val variants = (listOf(word.raw) + listOfNotNull(automatic) + choices(ranked.alternatives))
            .distinct().take(CANDIDATE_LIMIT)
        val correct = !known && automatic != null && settings.automaticCorrection && policy.correct
        val automaticIndex = if (correct) variants.indexOf(automatic) else null
        return word.copy(variants = variants, index = automaticIndex ?: 0, automaticIndex = automaticIndex,
            undo = correct && settings.undoCorrection)
    }

    private fun punctuate(text: String): EngineResult {
        if (text !in punctuation || !policy.capabilities.literal) return EngineResult()
        val range = selectionRange() ?: return literal(text)
        val window = checkNotNull(editor.window)
        val withSpace = settings.autoSpaceAfterPunctuation && policy.punctuation
        val suffix = if (withSpace) "$text " else text
        val next = State(autoSpace = withSpace, shift = state.shift)
        val word = state.word
        if (word != null && !word.accepted && word.suffix.isEmpty()) {
            return replace(word.range, boundary(word).text + suffix, next)
        }
        val target = when {
            range.length != 0 -> range
            state.word?.suffix == " " -> TextRange(range.start - 1, range.end)
            state.spaceRun > 0 && range.start > window.start && window.read(TextRange(range.start - 1, range.start)) == " " ->
                TextRange(range.start - 1, range.end)
            else -> range
        }
        return replace(target, suffix, next)
    }

    private fun delete(word: Boolean): EngineResult {
        if (!policy.capabilities.literal) return EngineResult()
        val fallback = if (word) EditorOperation.DeleteWordBackward else EditorOperation.DeleteBackward
        val range = selectionRange() ?: return fallback(fallback)
        if (range.length != 0) return replace(range, "")
        val window = checkNotNull(editor.window)
        val offset = range.start - window.start
        if (offset == 0) return if (window.truncatedLeft) fallback(fallback) else finish(State(shift = state.shift))
        val active = state.word
        if (!word && active != null && active.suffix.isNotEmpty() && !active.accepted) {
            val restored = if (active.undo) active.raw else active.text
            val opened = Word(active.start, restored, emptyList())
            return replace(active.whole, restored, State(word = opened, shift = state.shift), composing(opened))
        }
        val previous = if (word) Graphemes.previousWord(window.text, offset) else Graphemes.move(window.text, offset, -1)
        if (previous == 0 && window.truncatedLeft) {
            // Stop at an unknown word edge. Backspace may delegate one opaque grapheme to the host.
            return if (word) EngineResult() else fallback(fallback)
        }
        if (previous == offset) return EngineResult()
        val target = TextRange(window.start + previous, range.start)
        if (!word && active != null && active.suffix.isEmpty() && !active.accepted && target.start > active.start) {
            val raw = active.raw.dropLast(target.length)
            val shortened = active.copy(raw = raw, variants = listOf(raw),
                observations = active.observations.filter { it.offset < raw.length })
            return replace(target, "", state.copy(word = shortened), composing(shortened))
        }
        return replace(target, "")
    }

    private fun swipe(direction: SwipeDirection): EngineResult {
        if (!policy.capabilities.gestures) return EngineResult()
        return when (direction) {
            SwipeDirection.LEFT -> if (settings.invertHorizontalSwipes) space() else delete(word = true)
            SwipeDirection.RIGHT -> if (settings.invertHorizontalSwipes) delete(word = true) else space()
            SwipeDirection.UP -> cycle(-1)
            SwipeDirection.DOWN -> cycle(1)
        }
    }

    private fun cycle(step: Int): EngineResult {
        val word = state.word ?: return EngineResult()
        if (!policy.manual || word.suffix.isEmpty() || word.variants.size < 2) return EngineResult()
        if (step < 0 && word.index == 0 && word.remember) return remember(false)
        val index = (word.index + step).coerceIn(word.variants.indices)
        if (index == word.index) return EngineResult()
        val restored = step < 0 && index == 0 && word.index == word.automaticIndex && !word.accepted
        val permit = restored && mayRemember(word.raw)
        val selected = word.copy(index = index, undo = false, remember = permit,
            reviewed = restored, accepted = false)
        return replace(word.whole, selected.text + word.suffix,
            state.copy(word = selected, next = true), composing(selected))
    }

    private fun mayRemember(raw: String) = model.isReady(language) && policy.personal && settings.manualRemember && isWord(raw) &&
        personalKey(raw) != null && !model.lexicon.contains(language, raw) && !dictionary.contains(language, raw)

    private fun remember(explicit: Boolean): EngineResult {
        val word = state.word ?: return EngineResult()
        if (!word.remember || word.index != 0 || !mayRemember(word.raw)) return EngineResult()
        val accepted = word.copy(remember = false, undo = false, accepted = explicit)
        return finish(state.copy(word = accepted), remember = word.raw, preserveComposing = !explicit)
    }

    private fun choose(index: Int): EngineResult {
        val candidate = frame?.entries?.getOrNull(index) ?: return EngineResult()
        if (candidate.kind == CandidateKind.REMEMBER) return remember(true)
        if (!policy.manual) return EngineResult()
        val word = state.word
        if (candidate.kind == CandidateKind.NEXT) {
            val range = selectionRange()?.takeIf { it.length == 0 } ?: return EngineResult()
            return replace(range, candidate.text + " ", State(next = true, spaceRun = 1, shift = state.shift))
        }
        if (word == null) return EngineResult()
        val variants = if (candidate.text in word.variants) word.variants else word.variants + candidate.text
        val chosen = word.copy(variants = variants, index = variants.indexOf(candidate.text),
            undo = false, automaticIndex = null, remember = false, reviewed = false, accepted = true)
        return replace(word.whole, chosen.text + word.suffix, state.copy(word = chosen))
    }

    private fun cursor(steps: Int, extend: Boolean): EngineResult {
        if (!policy.capabilities.gestures || steps == 0) return EngineResult()
        val selection = editor.selection
        val window = editor.window
        if (selection == null || window == null || !window.covers(selection.range))
            return fallback(EditorOperation.MoveCursor(steps, extend))
        val local = selection.focus - window.start
        val target = Graphemes.move(window.text, local, steps)
        if (!safeBoundary(window, window.start + target)) return EngineResult()
        val focus = window.start + target
        val result = Selection(if (extend) selection.anchor else focus, focus)
        if (result == selection && editor.composing == null) return EngineResult()
        return issue(listOf(EditorOperation.SetComposing(null), EditorOperation.SetSelection(result)),
            State(shift = state.shift), Expected(result, null, null, window), clearContext = true)
    }

    private fun enter(): EngineResult {
        if (policy.multiline && policy.enterAction == EditorAction.ENTER) return literal("\n")
        if (!policy.capabilities.editorActions) return EngineResult()
        val action = EditorOperation.PerformAction(policy.enterAction)
        val operations = if (editor.composing == null) listOf(action)
            else listOf(EditorOperation.SetComposing(null), action)
        return issue(operations, State(shift = state.shift), expected = null)
    }

    private fun toggleShift(timeMs: Long): EngineResult {
        if (geometry.page != KeyboardPage.LETTERS || timeMs < 0) return EngineResult()
        val prior = lastShiftTime
        val shift = when (state.shift) {
            ShiftState.OFF -> ShiftState.ONCE
            ShiftState.ONCE -> if (prior != null && timeMs >= prior && timeMs - prior <= settings.doubleShiftMs)
                ShiftState.CAPS_LOCK else ShiftState.OFF
            ShiftState.CAPS_LOCK -> ShiftState.OFF
        }
        lastShiftTime = timeMs
        state = state.copy(shift = shift)
        geometryGeneration++
        publish()
        return EngineResult()
    }

    private fun page(page: KeyboardPage): EngineResult {
        if (page == geometry.page || policy.kind == FieldKind.NUMBER) return EngineResult()
        geometry = KeyboardGeometry(layouts.getValue(language), page, size)
        geometryGeneration++
        state = state.copy(shift = ShiftState.OFF)
        publish()
        return EngineResult()
    }

    private fun changeLanguage(target: InputLanguage): EngineResult {
        if (target !in enabledLanguages || target == language) return EngineResult()
        // Check the target layout fits before producing an edit for the old layout.
        KeyboardGeometry(layouts.getValue(target), geometry.page, size)
        return finish(State(), changeLanguage = target)
    }

    private fun applyLanguage(target: InputLanguage) {
        language = target
        contextFloor = editor.selection?.focus ?: Int.MAX_VALUE
        languageGeneration++
        geometryGeneration++
        geometry = KeyboardGeometry(layouts.getValue(target), geometry.page, size)
        pointer = null
    }

    private enum class PointerMode { KEYS, SECONDARY, TRACKPAD, REPEAT }
    private data class Pointer(
        val handle: PointerHandle,
        val down: Point,
        val timeMs: Long,
        val key: KeySpec,
        var last: Point,
        var mode: PointerMode = PointerMode.KEYS,
        var timer: InputTimer? = null,
    )
    private var pointer: Pointer? = null

    fun pointerDown(version: InputVersion, id: Int, position: Point, timeMs: Long): EngineResult {
        if (!current(version) || pointer != null || !position.finite || timeMs < 0) return EngineResult()
        val key = geometry.hit(position)?.spec ?: return EngineResult()
        val touch = Pointer(PointerHandle(id), position, timeMs, key, position)
        pointer = touch
        if (key.secondary.isEmpty() && key.action !in setOf(KeyAction.SPACE, KeyAction.BACKSPACE))
            return EngineResult(pointer = touch.handle)
        return timer(touch, TimerKind.HOLD, timeMs, settings.holdMs)
    }

    private fun timer(touch: Pointer, kind: TimerKind, timeMs: Long, delayMs: Long): EngineResult {
        val ticket = InputTimer(checkNotNull(version), ++sequence, touch.handle, kind,
            timeMs.coerceAtMost(Long.MAX_VALUE - delayMs) + delayMs)
        touch.timer = ticket
        return EngineResult(timer = ticket, pointer = touch.handle)
    }

    fun timerFired(ticket: InputTimer, timeMs: Long): EngineResult {
        val touch = pointer ?: return EngineResult()
        if (touch.timer != ticket || !current(ticket.version) || timeMs < ticket.notBeforeMs) return EngineResult()
        touch.timer = null
        if (ticket.kind != TimerKind.HOLD || touch.key.action == KeyAction.BACKSPACE) {
            touch.mode = PointerMode.REPEAT
            return delete(ticket.kind == TimerKind.WORD_REPEAT)
        }
        return when (touch.key.action) {
            KeyAction.SPACE -> {
                if (!policy.capabilities.gestures) return EngineResult()
                touch.mode = PointerMode.TRACKPAD
                dispatch(EngineAction.Clear)
            }
            else -> {
                touch.mode = PointerMode.SECONDARY
                EngineResult(secondary = SecondaryChoices(touch.handle.id, touch.key.secondary))
            }
        }
    }

    /** The host schedules repeats after ACK using its clock. A cancel discards the ticket. */
    fun repeatDelete(version: InputVersion, handle: PointerHandle, timeMs: Long, delayMs: Long): EngineResult {
        val touch = pointer ?: return EngineResult()
        if (!current(version) || touch.handle !== handle || touch.mode != PointerMode.REPEAT || touch.timer != null ||
            timeMs < 0 || delayMs <= 0) return EngineResult()
        val word = swipeDirection(touch.down, touch.last, timeMs - touch.timeMs) == SwipeDirection.LEFT ||
            touch.last.x - touch.down.x <= -settings.minSwipeDistance
        return timer(touch, if (word) TimerKind.WORD_REPEAT else TimerKind.DELETE_REPEAT, timeMs, delayMs)
    }

    fun pointerMove(version: InputVersion, handle: PointerHandle, position: Point, extend: Boolean = false): EngineResult {
        val touch = pointer ?: return EngineResult()
        if (!current(version) || touch.handle !== handle || !position.finite) return EngineResult()
        if (touch.mode != PointerMode.TRACKPAD) {
            touch.last = position
            val far = kotlin.math.hypot(position.x - touch.down.x, position.y - touch.down.y) >= settings.minSwipeDistance
            if (far && touch.key.action != KeyAction.BACKSPACE) touch.timer = null
            return EngineResult()
        }
        val steps = ((position.x - touch.last.x) / settings.trackpadStep).toInt()
        if (steps == 0) return EngineResult()
        touch.last = Point(touch.last.x + steps * settings.trackpadStep, position.y)
        return cursor(steps, extend)
    }

    fun pointerCancel(handle: PointerHandle) {
        if (pointer?.handle === handle) pointer = null
    }

    fun pointerUp(version: InputVersion, handle: PointerHandle, position: Point, timeMs: Long,
                  secondaryIndex: Int? = null): EngineResult {
        val touch = pointer ?: return EngineResult()
        if (touch.handle !== handle || this.version != version) return EngineResult()
        pointer = null
        if (!current(version) || !position.finite || timeMs < touch.timeMs) return EngineResult()
        if (touch.mode == PointerMode.SECONDARY) {
            val text = touch.key.secondary.getOrNull(secondaryIndex ?: -1) ?: return EngineResult()
            return dispatch(EngineAction.Type(text))
        }
        if (touch.mode != PointerMode.KEYS) return EngineResult()
        val sample = TouchSample(touch.down, position, timeMs - touch.timeMs)
        val direction = swipeDirection(touch.down, position, sample.durationMs)
        if (direction != null && policy.capabilities.gestures) {
            if (touch.key.action == KeyAction.SPACE && direction in listOf(SwipeDirection.LEFT, SwipeDirection.RIGHT))
                return switchLanguage(if (direction == SwipeDirection.LEFT) -1 else 1)
            if (touch.key.action == KeyAction.TYPE && geometry.page == KeyboardPage.LETTERS)
                return dispatch(EngineAction.Swipe(direction))
        }
        if (kotlin.math.hypot(sample.dx, sample.dy) >= settings.minSwipeDistance) return EngineResult()
        return activate(touch.key, timeMs, sample)
    }

    private fun swipeDirection(start: Point, end: Point, durationMs: Long): SwipeDirection? {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val horizontal = kotlin.math.abs(dx) >= kotlin.math.abs(dy)
        val axis = if (horizontal) dx else dy
        if (kotlin.math.abs(axis) < settings.minSwipeDistance ||
            kotlin.math.abs(axis) / durationMs.coerceAtLeast(1) < settings.minSwipeSpeed) return null
        return if (horizontal) {
            if (axis < 0) SwipeDirection.LEFT else SwipeDirection.RIGHT
        } else if (axis < 0) SwipeDirection.UP else SwipeDirection.DOWN
    }

    private fun switchLanguage(step: Int): EngineResult {
        val target = enabledLanguages[Math.floorMod(enabledLanguages.indexOf(language) + step, enabledLanguages.size)]
        return dispatch(EngineAction.ChangeLanguage(target))
    }

    fun activateKey(version: InputVersion, id: String, timeMs: Long): EngineResult {
        if (!current(version)) return EngineResult()
        val key = geometry.keys.firstOrNull { it.spec.id == id } ?: return EngineResult()
        pointer = null
        return activate(key.spec, timeMs, null)
    }

    fun tap(version: InputVersion, sample: TouchSample, timeMs: Long): EngineResult {
        if (!current(version)) return EngineResult()
        val key = geometry.hit(sample.down) ?: return EngineResult()
        pointer = null
        return activate(key.spec, timeMs, sample)
    }

    fun setShift(version: InputVersion, shift: ShiftState): Boolean {
        if (!current(version) || geometry.page != KeyboardPage.LETTERS || state.shift == shift) return false
        lastShiftTime = null
        state = revokeRemember(state).copy(shift = shift)
        geometryGeneration++
        pointer = null
        publish()
        return true
    }

    private fun activate(key: KeySpec, timeMs: Long, sample: TouchSample?): EngineResult {
        return when (key.action) {
            KeyAction.TYPE -> {
                val text = key.text(state.shift)
                if (text in punctuation) dispatch(EngineAction.Punctuation(text))
                else {
                    lastShiftTime = null
                    state = revokeRemember(state)
                    val observation = sample?.takeIf { canDecode() && isWord(text) }
                        ?.let { (if (spatialLearning()) checkNotNull(adaptation) else spatial).observe(geometry, it, state.shift) }
                    type(text, observation)
                }
            }
            KeyAction.SHIFT -> dispatch(EngineAction.Shift(timeMs))
            KeyAction.SPACE -> dispatch(EngineAction.Space)
            KeyAction.BACKSPACE -> dispatch(EngineAction.Backspace)
            KeyAction.ENTER -> dispatch(EngineAction.Enter)
            KeyAction.LANGUAGE -> switchLanguage(1)
            KeyAction.PAGE -> dispatch(EngineAction.Page(checkNotNull(key.targetPage)))
        }
    }
}
