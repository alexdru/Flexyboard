package flexyboard.engine

private class TestModel : LanguageModel, StaticLexicon {
    override val lexicon get() = this
    var calls = 0
    var lastQuery: WordQuery? = null
    val histories = mutableListOf<List<String>>()
    private val english = listOf("cat", "dog", "hello", "light", "lot", "most", "must", "red", "world")
    private val russian = listOf("мир", "привет")
    private fun words(language: InputLanguage) = if (language == InputLanguage.EN) english else russian

    override fun contains(language: InputLanguage, spelling: String): Boolean {
        calls++
        return comparisonKey(spelling) in words(language)
    }

    override fun complete(language: InputLanguage, prefix: String, limit: Int): List<String> {
        calls++
        return words(language).filter { it.startsWith(prefix) }.take(limit)
    }

    override fun boundary(query: WordQuery): WordCandidates {
        calls++
        lastQuery = query
        if (query.language == InputLanguage.RU)
            return if (query.raw == "првиет") WordCandidates(listOf("привет"), "привет") else WordCandidates(emptyList())
        return when (query.raw) {
            "helol" -> WordCandidates(listOf("hello", "hello"), "hello")
            "kight" -> WordCandidates(listOf("light").filter {
                query.observations.firstOrNull()?.observation?.weights?.containsKey("l") == true
            })
            "mist" -> WordCandidates(listOf("most", "must"), "most")
            "alot" -> WordCandidates(listOf("a lot"), "a lot")
            "cet" -> WordCandidates(listOf("cat"), "cat")
            else -> WordCandidates(emptyList())
        }
    }

    override fun next(language: InputLanguage, previous: List<String>, limit: Int): List<String> {
        calls++
        histories += previous
        return when (previous.lastOrNull()) {
            "red" -> listOf("cat")
            "hello" -> listOf("world")
            "most", "mist" -> listOf("mist")
            else -> emptyList()
        }
    }
}

private class DictionarySpy(val memory: MemoryDictionary = MemoryDictionary()) : PersonalDictionary by memory {
    var reads = 0
    var writes = 0
    var refuse = false
    override fun contains(language: InputLanguage, spelling: String): Boolean {
        reads++
        return memory.contains(language, spelling)
    }
    override fun remember(language: InputLanguage, spelling: String): DictionaryWrite {
        writes++
        return if (refuse) DictionaryWrite.REFUSED else memory.remember(language, spelling)
    }
}

private class Harness(
    val editor: EditorSimulator = EditorSimulator(),
    language: InputLanguage = InputLanguage.EN,
    policy: EditorPolicy = EditorPolicy(),
    settings: EngineSettings = EngineSettings(),
    val dictionary: DictionarySpy = DictionarySpy(),
    enabled: List<InputLanguage> = InputLanguage.entries,
) {
    val model = TestModel()
    val engine = InputEngine(model, dictionary)
    val version get() = checkNotNull(engine.version)
    val entries get() = engine.frame?.entries.orEmpty()
    val space get() = key("space")
    var lastAck: EditAck? = null
    var time = 0L

    init { engine.start(editor.snapshot(), language, enabled, policy, settings) }

    fun key(id: String) = engine.geometry.keys.single { it.spec.id == id }.bounds.center
    fun apply(result: EngineResult): AckResult? = result.edit?.let {
        val ack = editor.apply(it)
        check(ack.status == AckStatus.APPLIED) { "${ack.status} on ${it.operations}" }
        lastAck = ack
        engine.acknowledge(ack).also { result -> check(result.accepted) { "ACK rejected $ack" } }
    }
    fun action(action: EngineAction) = apply(engine.dispatch(version, action))
    fun tap(id: String, down: Point = key(id), up: Point = down, duration: Long = 30) {
        val handle = checkNotNull(engine.pointerDown(version, 1, down, time).pointer)
        time += duration
        apply(engine.pointerUp(version, handle, up, time))
        time += 20
    }
    fun type(text: String) = text.forEach { tap(it.toString()) }
    fun space() = action(EngineAction.Space)
    fun swipe(direction: SwipeDirection) = action(EngineAction.Swipe(direction))
    fun up() = swipe(SwipeDirection.UP)
    fun down() = swipe(SwipeDirection.DOWN)
    fun back() = action(EngineAction.Backspace)
    fun corrected(raw: String = "helol") { type(raw); space() }
    fun press(kind: CandidateKind, text: String): CandidatePress {
        val candidate = entries.indexOf(Candidate(kind, text))
        return checkNotNull(engine.candidateDown(version, checkNotNull(engine.frame).id, candidate)) { "$kind $text in $entries" }
    }
    fun verify(text: String, cursor: Int = text.length, composing: TextRange? = null, writes: Int = 0,
               anchor: Int = cursor) {
        check(editor.text == text) { "expected '$text', got '${editor.text}'" }
        check(editor.selection == Selection(anchor, cursor)) { "expected ${Selection(anchor, cursor)}, got ${editor.selection}" }
        check(editor.composing == composing) { "expected composing $composing, got ${editor.composing}" }
        check(dictionary.writes == writes)
        check(engine.frame?.version == version)
    }
}

private fun span(start: Int, end: Int) = TextRange(start, end)
private var scenarios = 0
private var additional = 0
private fun scenario(number: Int, block: () -> Unit) {
    check(number == scenarios + 1)
    runCatching(block).getOrElse { throw AssertionError("Specification scenario $number", it) }
    scenarios++
}
private fun extra(label: String, block: () -> Unit) {
    runCatching(block).getOrElse { throw AssertionError(label, it) }
    additional++
}

fun main() {
    scenario(1) { Harness().apply { type("hello"); verify("hello", composing = span(0, 5)) } }
    scenario(2) { Harness().apply {
        type("helol"); verify("helol", composing = span(0, 5))
        check(Candidate(CandidateKind.RAW, "helol") in entries)
    } }
    scenario(3) { Harness().apply {
        val l = engine.geometry.keys.single { it.spec.id == "l" }.bounds
        val point = l.center.copy(x = l.center.x - .53 * l.width)
        tap("l", point); type("ight"); verify("kight", composing = span(0, 5))
        space(); verify("kight ", composing = span(0, 5))
        press(CandidateKind.CORRECTION, "light")
    } }
    scenario(4) {
        Harness().apply { corrected(); verify("hello ", composing = span(0, 5)) }
        Harness(settings = EngineSettings(automaticCorrection = false)).apply {
            corrected(); verify("helol ", composing = span(0, 5)); down(); verify("hello ", composing = span(0, 5))
        }
    }
    scenario(5) {
        Harness(EditorSimulator("hello world")).apply { swipe(SwipeDirection.LEFT); verify("hello ") }
        Harness(EditorSimulator("hello world", Selection(11, 6))).apply { swipe(SwipeDirection.LEFT); verify("hello ") }
    }
    scenario(6) {
        Harness().apply {
            type("hello")
            val start = key("h")
            tap("h", start, start.copy(x = start.x + 35), 90)
            verify("hello ", composing = span(0, 5))
        }
        Harness(settings = EngineSettings(invertHorizontalSwipes = true)).apply {
            type("hello"); swipe(SwipeDirection.LEFT); verify("hello ", composing = span(0, 5))
        }
    }
    scenario(7) {
        Harness().apply {
            corrected(); up(); verify("helol ", composing = span(0, 5))
            down(); verify("hello ", composing = span(0, 5))
        }
        Harness().apply { corrected("hello"); up(); down(); verify("hello ", composing = span(0, 5)) }
    }
    scenario(8) { Harness().apply {
        corrected(); up(); verify("helol ", composing = span(0, 5))
        press(CandidateKind.REMEMBER, "helol")
    } }
    scenario(9) {
        Harness(language = InputLanguage.RU).apply {
            corrected("првиет"); verify("привет ", composing = span(0, 6))
            up(); verify("првиет ", composing = span(0, 6))
            val press = press(CandidateKind.REMEMBER, "првиет")
            check(action(EngineAction.Choose(press))?.dictionaryWrite == DictionaryWrite.ADDED)
            verify("првиет ", writes = 1)
            check(dictionary.memory.contains(InputLanguage.RU, "првиет"))
            check(action(EngineAction.Choose(press)) == null)
        }
        Harness(language = InputLanguage.RU, settings = EngineSettings(manualRemember = false)).apply {
            corrected("првиет"); up(); up(); verify("првиет ", composing = span(0, 6))
            check(entries.none { it.kind == CandidateKind.REMEMBER })
        }
    }
    scenario(10) { Harness().apply { corrected(); back(); verify("hello", composing = span(0, 5)) } }
    scenario(11) { Harness(settings = EngineSettings(undoCorrection = true)).apply {
        corrected(); back(); verify("helol", composing = span(0, 5))
    } }
    scenario(12) { Harness().apply {
        corrected(); val old = press(CandidateKind.CORRECTION, "hello")
        type("w"); verify("hello w", composing = span(6, 7))
        check(action(EngineAction.Choose(old)) == null)
    } }
    scenario(13) {
        val old = Harness(language = InputLanguage.RU)
        old.corrected("првиет"); old.up(); old.up()
        val restored = DictionarySpy(MemoryDictionary(old.dictionary.memory.entries()))
        Harness(language = InputLanguage.RU, dictionary = restored).apply {
            corrected("првиет"); verify("првиет ", composing = span(0, 6))
            check(!dictionary.memory.contains(InputLanguage.EN, "првиет"))
        }
    }
    scenario(14) {
        Harness(EditorSimulator("hello ")).apply {
            val p = space
            tap("space", p, p.copy(x = p.x + 40), 100)
            check(engine.language == InputLanguage.RU)
            type("мир"); verify("hello мир", composing = span(6, 9))
        }
        Harness(EditorSimulator("hello "), enabled = listOf(InputLanguage.EN)).apply {
            val p = space
            tap("space", p, p.copy(x = p.x + 40), 100)
            check(engine.language == InputLanguage.EN); verify("hello ")
        }
    }
    scenario(15) { Harness(EditorSimulator("hello")).apply {
        action(EngineAction.Punctuation(".")); verify("hello.")
        space(); verify("hello. ")
    } }
    scenario(16) { Harness(EditorSimulator("red cat now", Selection(7, 4))).apply {
        type("dog"); verify("red dog now", 7, span(4, 7))
        val old = press(CandidateKind.RAW, "dog")
        check(engine.refresh(editor.external(Selection(3, 0))))
        check(action(EngineAction.Choose(old)) == null)
        verify("red dog now", 0, anchor = 3)
    } }
    scenario(17) { Harness(EditorSimulator("abc")).apply {
        val p = space
        val hold = checkNotNull(engine.pointerDown(version, 1, p, 0).timer)
        check(engine.timerFired(hold, 100).edit == null)
        apply(engine.timerFired(hold, hold.notBeforeMs))
        apply(engine.pointerMove(version, hold.pointer, p.copy(x = p.x - 16)))
        apply(engine.pointerUp(version, hold.pointer, p, 550)); verify("abc", 2)
        action(EngineAction.Cursor(-10)); verify("abc", 0)
    } }
    scenario(18) {
        Harness(policy = EditorPolicy(kind = FieldKind.PASSWORD)).apply {
            corrected(); verify("helol "); check(model.calls == 0 && dictionary.reads == 0 && entries.isEmpty())
        }
        Harness(policy = EditorPolicy(noPersonalizedLearning = true)).apply {
            corrected(); verify("hello ", composing = span(0, 5))
            check(entries.isEmpty() && dictionary.reads == 0 && up() == null)
        }
    }
    scenario(19) { Harness(policy = EditorPolicy(noSuggestions = true, enterAction = EditorAction.SEARCH)).apply {
        corrected(); verify("helol "); down(); verify("hello ")
        check(entries.isEmpty() && editor.actions.isEmpty())
        type("world"); swipe(SwipeDirection.LEFT); verify("hello ")
    } }
    scenario(20) { Harness().apply {
        type("abc")
        val version = version
        val p = space
        val timer = checkNotNull(engine.pointerDown(version, 1, p, 50).timer)
        action(EngineAction.ChangeLanguage(InputLanguage.RU))
        verify("abc")
        check(engine.pointerUp(version, timer.pointer, p, 600).edit == null)
        check(engine.timerFired(timer, 600).edit == null)
        type("я"); verify("abcя", composing = span(3, 4))
    } }
    scenario(21) { Harness(language = InputLanguage.RU).apply {
        corrected("првиет"); up(); verify("првиет ", composing = span(0, 6))
        val old = version
        check(up()?.dictionaryWrite == DictionaryWrite.ADDED)
        verify("првиет ", composing = span(0, 6), writes = 1)
        check(!engine.acknowledge(checkNotNull(lastAck)).accepted)
        check(engine.dispatch(old, EngineAction.Swipe(SwipeDirection.UP)).edit == null)
        down(); verify("привет ", composing = span(0, 6), writes = 1)
        up(); up(); verify("првиет ", composing = span(0, 6), writes = 1)
    } }
    scenario(22) { for (learning in listOf(false, true)) {
        Harness(language = InputLanguage.RU, settings = EngineSettings(manualRemember = false, learningSignals = learning)).apply {
            corrected("првиет"); up(); up(); verify("првиет ", composing = span(0, 6))
            corrected("првиет"); verify("првиет привет ", composing = span(7, 13))
        }
    } }
    scenario(23) { Harness().apply {
        corrected("mist"); verify("most ", composing = span(0, 4))
        down(); verify("must ", composing = span(0, 4))
        down(); verify("must ", composing = span(0, 4))
        up(); verify("most ", composing = span(0, 4))
        up(); verify("mist ", composing = span(0, 4))
    } }
    scenario(24) { Harness().apply {
        corrected("alot"); verify("a lot ", composing = span(0, 5))
        up(); verify("alot ", composing = span(0, 4))
        down(); verify("a lot ", composing = span(0, 5))
        type("w"); verify("a lot w", composing = span(6, 7))
        up(); verify("a lot w", composing = span(6, 7))
    } }
    scenario(25) {
        for ((key, sign) in listOf("h" to -1, "j" to 1)) Harness().apply {
            val h = engine.geometry.keys.single { it.spec.id == "h" }.bounds
            val border = h.right.toDouble()
            val a = Point(border + sign * 2, h.center.y)
            val b = Point(border - sign * 2, h.center.y)
            val handle = checkNotNull(engine.pointerDown(version, 1, a, 0).pointer)
            engine.pointerCancel(handle)
            check(engine.pointerUp(version, handle, b, 25).edit == null)
            verify("")
            tap(key, a, b, if (sign < 0) 25 else 70); verify(key, composing = span(0, 1))
        }
    }
    scenario(26) {
        for (setting in listOf(false, true)) Harness(settings = EngineSettings(undoCorrection = setting)).apply {
            corrected(); up(); back(); verify("helol", composing = span(0, 5))
        }
        Harness(settings = EngineSettings(undoCorrection = true)).apply {
            corrected(); check(engine.refresh(editor.external(Selection(6)))); back(); verify("hello")
        }
        Harness(settings = EngineSettings(undoCorrection = true)).apply {
            corrected("mist"); down(); back(); verify("must", composing = span(0, 4))
        }
    }
    scenario(27) { Harness(settings = EngineSettings(autoSpaceAfterPunctuation = true)).apply {
        corrected(); val old = press(CandidateKind.NEXT, "world")
        action(EngineAction.Punctuation(".")); verify("hello. ")
        up(); space(); verify("hello. ")
        check(action(EngineAction.Choose(old)) == null)
        type("w"); verify("hello. w", composing = span(7, 8))
        check(entries.none { it.kind == CandidateKind.NEXT })
    } }
    scenario(28) {
        Harness(EditorSimulator("red ")).apply {
            val old = press(CandidateKind.NEXT, "cat")
            action(EngineAction.Choose(old)); check(action(EngineAction.Choose(old)) == null); verify("red cat ")
        }
        Harness().apply {
            corrected("cet"); action(EngineAction.Choose(press(CandidateKind.CORRECTION, "cat"))); verify("cat ")
        }
        for (invalidate in listOf<(Harness) -> Unit>(
            { it.action(EngineAction.Clear) },
            { it.engine.refresh(it.editor.external(Selection(1))) },
            { it.engine.start(EditorSimulator(owner = EditorOwner(2)).snapshot()) },
            { it.action(EngineAction.ChangeLanguage(InputLanguage.RU)) },
        )) Harness(EditorSimulator("red ")).apply {
            val old = press(CandidateKind.NEXT, "cat")
            invalidate(this)
            check(action(EngineAction.Choose(old)) == null)
        }
    }
    scenario(29) {
        for (disconnect in listOf(false, true)) Harness().apply {
            corrected()
            val before = version
            val old = press(CandidateKind.CORRECTION, "hello")
            val plan = checkNotNull(engine.dispatch(version, EngineAction.Swipe(SwipeDirection.UP)).edit)
            val ack = if (disconnect) editor.apply(plan, switchAt = 1) else editor.apply(plan, refuseAt = 1)
            check(!engine.acknowledge(ack).accepted && !engine.acknowledge(ack).accepted)
            check(engine.dispatch(before, EngineAction.Choose(old)).edit == null)
            check(dictionary.writes == 0)
            check(editor.text == if (disconnect) "" else "helol ")
        }
    }
    scenario(30) {
        Harness().apply {
            corrected("mist"); up(); verify("mist ", composing = span(0, 4))
            corrected("mist"); up(); verify("mist mist ", composing = span(5, 9))
        }
        Harness(settings = EngineSettings(learningSignals = true)).apply {
            corrected("mist"); up()
            val plan = checkNotNull(engine.dispatch(version, EngineAction.Type("m")).edit)
            check(dictionary.writes == 0)
            val ack = editor.apply(plan)
            check(engine.acknowledge(ack).learningSignal == LearningSignal(InputLanguage.EN, "mist"))
            check(engine.acknowledge(ack).learningSignal == null)
        }
    }
    scenario(31) {
        val policy = EditorPolicy(noSuggestions = true, enterAction = EditorAction.SEARCH)
        Harness(EditorSimulator("red cat "), policy = policy).apply {
            swipe(SwipeDirection.LEFT); verify("red "); check(editor.actions.isEmpty())
        }
        Harness(EditorSimulator("red cat ", Selection(3, 1)), policy = policy).apply {
            swipe(SwipeDirection.LEFT); verify("r cat ", 1); check(editor.actions.isEmpty())
        }
    }
    scenario(32) {
        val foreign = Harness(EditorSimulator("red ")).press(CandidateKind.NEXT, "cat")
        for (policy in listOf(EditorPolicy(kind = FieldKind.PASSWORD), EditorPolicy(noPersonalizedLearning = true))) {
            Harness(policy = policy, settings = EngineSettings(learningSignals = true)).apply {
                check(action(EngineAction.Choose(foreign)) == null)
                corrected(); up(); up(); check(entries.isEmpty() && dictionary.reads == 0 && dictionary.writes == 0)
                val editor = EditorSimulator("new", owner = EditorOwner(4))
                val version = engine.start(editor.snapshot())
                check(engine.dispatch(version, EngineAction.Choose(foreign)).edit == null)
                check(editor.text == "new")
            }
        }
    }
    scenario(33) { Harness().apply {
        type("a".repeat(64)); val old = press(CandidateKind.RAW, "a".repeat(64))
        type("a"); verify("a".repeat(65)); check(entries.isEmpty())
        check(engine.refresh(editor.external(Selection(10, 4))))
        check(action(EngineAction.Choose(old)) == null)
        verify("a".repeat(65), 4, anchor = 10)
    } }
    extra("Numeric, AUTO_COMPLETE, TYPE_NULL, restricted and combined flags") {
        for (policy in listOf(
            EditorPolicy(kind = FieldKind.NUMBER), EditorPolicy(autoComplete = true),
            EditorPolicy(kind = FieldKind.TYPE_NULL), EditorPolicy(contextAccess = ContextAccess.ACTIONS_ONLY),
            EditorPolicy(autoComplete = true, noPersonalizedLearning = true, noSuggestions = true),
        )) Harness(policy = policy).apply {
            if (policy.kind == FieldKind.NUMBER) {
                check(engine.geometry.page == KeyboardPage.NUMERIC); tap("1"); tap("2"); verify("12")
            } else {
                action(EngineAction.Type("helol")); space(); verify("helol ")
            }
            check(model.calls == 0 && dictionary.reads == 0 && entries.isEmpty())
        }
    }
    extra("Safe fallback preserves host-owned ranges and explicit actions") {
        val host = EditorSimulator("123", Selection(2, 1), span(1, 2), exposeText = false, exposeSelection = false)
        Harness(host, policy = EditorPolicy(enterAction = EditorAction.SEARCH)).apply {
            val edit = checkNotNull(engine.dispatch(version, EngineAction.Type("a")).edit)
            check(edit.mode == EditMode.SAFE_FALLBACK && edit.operations == listOf(EditorOperation.InsertLiteral("a")))
            check(engine.acknowledge(editor.apply(edit)).accepted); verify("1a3", 2)
            action(EngineAction.Enter); check(editor.actions == listOf(EditorAction.SEARCH))
        }
    }
    extra("Capabilities keep editing and presentation independent") {
        val capabilities = EditorCapabilities(composing = false, showCandidates = false, automaticCorrection = false)
        Harness(policy = EditorPolicy(capabilities = capabilities)).apply {
            corrected(); verify("helol "); check(entries.isEmpty())
            down(); verify("hello ")
        }
        Harness(policy = EditorPolicy(capabilities = EditorCapabilities(literal = false, gestures = false, editorActions = false))).apply {
            type("hello"); swipe(SwipeDirection.RIGHT); action(EngineAction.Enter); verify("")
        }
    }
    extra("Geometry agrees across every locale, page and size") {
        for (language in InputLanguage.entries) for (page in KeyboardPage.entries)
            for (size in listOf(KeyboardSize(341, 167, 9, 17, 2, 3), KeyboardSize(948, 111), KeyboardSize(120, 35))) {
                val grid = KeyboardGeometry(StandardLayouts.forLanguage(language), page, size)
                check(grid.keys.all { grid.hit(it.bounds.center) === it })
                check(grid.keys.minOf { it.bounds.left } == size.left)
                check(grid.keys.maxOf { it.bounds.right } == size.width - size.right)
                check(grid.keys.maxOf { it.bounds.bottom } == size.height)
                check(grid.hit(Point((size.width - size.right).toDouble(), 0.0)) == null)
                val keys = grid.keys.map { it.spec }
                if (language == InputLanguage.RU && page == KeyboardPage.LETTERS) {
                    check(keys.none { it.label == "ъ" })
                    check(keys.single { it.label == "ь" }.secondary == listOf("ъ", "Ъ"))
                }
                if (language == InputLanguage.RU && page == KeyboardPage.SYMBOLS) check(keys.any { it.label == "ъ" })
            }
    }
    extra("Secondary selection, page routing, shift and caps lock") {
        Harness(language = InputLanguage.RU).apply {
            val p = key("ь")
            val tick = checkNotNull(engine.pointerDown(version, 1, p, 0).timer)
            check(engine.timerFired(tick, 450).secondary?.entries == listOf("ъ", "Ъ"))
            apply(engine.pointerUp(version, tick.pointer, p, 500, secondaryIndex = 0))
            verify("ъ", composing = span(0, 1))
            action(EngineAction.Shift(600)); tap("е"); verify("ъЕ", composing = span(0, 2))
            action(EngineAction.Shift(900)); action(EngineAction.Shift(1000))
            check(engine.shift == ShiftState.CAPS_LOCK); type("аб")
            verify("ъЕАБ", composing = span(0, 4))
            action(EngineAction.Shift(1100))
            tap("symbols"); tap("ъ"); tap("more"); tap("emoji"); tap("👩‍💻")
            verify("ъЕАБъ👩‍💻")
        }
    }
    extra("Unicode graphemes, directional selection and word deletion across newline") {
        Harness(EditorSimulator("x e\u0301👩🏽‍💻🇷🇺")).apply {
            back(); verify("x e\u0301👩🏽‍💻")
            back(); verify("x e\u0301")
            action(EngineAction.Cursor(-1, extend = true)); verify("x e\u0301", 2, anchor = 4)
            back(); verify("x ")
        }
        Harness(EditorSimulator("red\ncat ")).apply {
            swipe(SwipeDirection.LEFT); verify("red\n"); swipe(SwipeDirection.LEFT); verify("red\n")
        }
        Harness(EditorSimulator("abc"), policy = EditorPolicy(multiline = true)).apply {
            action(EngineAction.Enter); verify("abc\n"); check(editor.actions.isEmpty())
        }
    }
    extra("Hold repeat requires the active timer and stops after cancellation") {
        Harness(EditorSimulator("red cat!")).apply {
            val p = key("delete")
            val hold = checkNotNull(engine.pointerDown(version, 5, p, 0).timer)
            apply(engine.timerFired(hold, 450)); verify("red cat")
            val repeat = checkNotNull(engine.repeatDelete(version, hold.pointer, 460, 40).timer)
            engine.pointerCancel(hold.pointer)
            check(engine.timerFired(repeat, 500).edit == null); verify("red cat")
            val second = checkNotNull(engine.pointerDown(version, 6, p, 550).timer)
            apply(engine.timerFired(second, 1000)); verify("red ca")
            engine.pointerMove(version, second.pointer, p.copy(x = p.x - 25))
            val word = checkNotNull(engine.repeatDelete(version, second.pointer, 1010, 40).timer)
            check(word.kind == TimerKind.WORD_REPEAT)
            apply(engine.timerFired(word, 1050)); verify("red ")
        }
    }
    extra("Spatial observations preserve both axes, duration and raw") {
        val grid = KeyboardGeometry(StandardLayouts.forLanguage(InputLanguage.EN), KeyboardPage.LETTERS, KeyboardSize(400, 200))
        val p = grid.keys.single { it.spec.id == "h" }.bounds.center
        val model = DirectionalSpatialModel()
        val short = TouchSample(p, Point(p.x + 12, p.y - 12), 20)
        val long = short.copy(durationMs = 180)
        val a = checkNotNull(model.observe(grid, short, ShiftState.OFF))
        val b = checkNotNull(model.observe(grid, long, ShiftState.OFF))
        check(a.raw == "h" && a.touch == short && b.touch == long && a.weights != b.weights)
        check(a == model.observe(grid, short, ShiftState.OFF))
        check(a.weights.keys.any { it in "yui" } && a.weights.keys.any { it in "ghj" })
    }
    extra("Double Space, optional punctuation and sentence context") {
        Harness(settings = EngineSettings(doubleSpace = true, repeatedPunctuation = RepeatedPunctuation.KEEP_SINGLE_SPACE)).apply {
            type("hello"); space(); space(); space(); verify("hello. ")
            type("world"); space(); check(model.lastQuery?.previous == emptyList<String>())
        }
        Harness().apply { type("hello"); space(); space(); verify("hello  ") }
    }
    extra("Verified selection, bounded context, determinism and stale ACK") {
        val before = "zero red cat "
        val outputs = List(2) {
            Harness(EditorSimulator(before)).run {
                corrected("helol")
                check(model.lastQuery?.previous == listOf("red", "cat"))
                Triple(editor.snapshot(), entries, model.lastQuery)
            }
        }
        check(outputs[0] == outputs[1])
        Harness().apply {
            val edit = checkNotNull(engine.dispatch(version, EngineAction.Type("a")).edit)
            val applied = editor.apply(edit)
            check(!engine.acknowledge(applied.copy(version = applied.version.copy(language = 99))).accepted)
            check(engine.acknowledge(applied).accepted)
            check(!engine.acknowledge(applied).accepted)
        }
        check(runCatching { TextWindow(0, "a".repeat(SNAPSHOT_LIMIT + 1)) }.isFailure)
    }
    extra("Dictionary failure, cancellation and no second permission on known spelling") {
        Harness().apply {
            corrected(); up(); dictionary.refuse = true
            check(up()?.dictionaryWrite == DictionaryWrite.REFUSED)
            verify("helol ", composing = span(0, 5), writes = 1)
            up(); verify("helol ", composing = span(0, 5), writes = 1)
        }
        Harness().apply {
            corrected(); up()
            val press = press(CandidateKind.REMEMBER, "helol")
            action(EngineAction.Page(KeyboardPage.SYMBOLS))
            check(action(EngineAction.Choose(press)) == null)
            verify("helol ", composing = span(0, 5))
        }
        val dictionary = MemoryDictionary()
        check(dictionary.remember(InputLanguage.EN, "Cafe\u0301") == DictionaryWrite.ADDED)
        check(dictionary.contains(InputLanguage.EN, "CAFÉ"))
        check(dictionary.entries().single().spelling == "Café")
        check(dictionary.remove(InputLanguage.EN, "café") && dictionary.entries().isEmpty())
    }
    extra("Pointer ID reuse, resize and slow motion cannot activate stale input") {
        Harness().apply {
            val point = key("h")
            val prior = checkNotNull(engine.pointerDown(version, 1, point, 0).pointer)
            engine.pointerCancel(prior)
            val current = checkNotNull(engine.pointerDown(version, 1, point, 50).pointer)
            engine.pointerCancel(prior)
            check(engine.pointerUp(version, prior, point, 80).edit == null)
            apply(engine.pointerUp(version, current, point, 90)); verify("h", composing = span(0, 1))
            val hold = checkNotNull(engine.pointerDown(version, 2, space, 100).timer)
            check(engine.resize(version, KeyboardSize(712, 103, 13, 17, 1, 2)))
            check(engine.timerFired(hold, 600).edit == null)
            val p = key("j")
            tap("j", p, p.copy(x = p.x + 45), 500); verify("h", composing = span(0, 1))
        }
    }
    extra("Wrong result revision or editor content cannot confirm a write") {
        for (wrongRevision in listOf(false, true)) Harness().apply {
            corrected(); up()
            val plan = checkNotNull(engine.dispatch(version, EngineAction.Swipe(SwipeDirection.UP)).edit)
            val ack = editor.apply(plan)
            val after = checkNotNull(ack.snapshot)
            val bad = if (wrongRevision) after.copy(revision = after.revision.next())
                else after.copy(window = TextWindow(0, "hello "))
            check(!engine.acknowledge(ack.copy(snapshot = bad)).accepted)
            check(!engine.acknowledge(ack).accepted && dictionary.writes == 0)
        }
    }
    extra("Truncated snapshot preserves the range and stops at an unknown word edge") {
        val source = "a".repeat(SNAPSHOT_LIMIT + 10)
        Harness(EditorSimulator(source)).apply {
            val snapshot = editor.snapshot()
            check(checkNotNull(snapshot.window).truncatedLeft)
            check(swipe(SwipeDirection.LEFT) == null)
            action(EngineAction.Type("b"))
            verify(source + "b", composing = span(source.length, source.length + 1))
        }
    }
    extra("Punctuation applies correction and language changes clear previous context") {
        Harness().apply {
            type("helol"); action(EngineAction.Punctuation(".")); verify("hello.")
        }
        Harness(EditorSimulator("red cat ")).apply {
            action(EngineAction.ChangeLanguage(InputLanguage.RU))
            corrected("првиет")
            check(model.lastQuery?.previous == emptyList<String>())
        }
    }
    extra("Foundation query can drive the 09A decoder") {
        val language = InputLanguage.EN
        val baseline = lab.Decoder(java.io.File("data/en-US.txt").reader().use { lab.Lexicon(it) })
        val lexicon = object : StaticLexicon {
            override fun contains(language: InputLanguage, spelling: String) = baseline.lexicon.find(spelling) != null
            override fun complete(language: InputLanguage, prefix: String, limit: Int) =
                baseline.lexicon.prefix(prefix, limit).map { it.word }
        }
        val model = object : LanguageModel {
            override val lexicon = lexicon
            override fun boundary(query: WordQuery): WordCandidates {
                val byOffset = query.observations.associateBy { it.offset }
                val observations = query.raw.mapIndexed { index, char ->
                    val weights = byOffset[index]?.observation?.weights.orEmpty()
                        .mapNotNull { (text, weight) -> text.singleOrNull()?.let { it to weight } }.toMap()
                    lab.Observation(char, weights + (char to (weights[char] ?: 1.0)))
                }
                val ranked = baseline.rank(baseline.generate(observations), query.previous.lastOrNull())
                val best = ranked.firstOrNull()?.takeIf {
                    it.cost <= baseline.model.ceiling &&
                        (ranked.getOrNull(1)?.cost ?: Double.POSITIVE_INFINITY) - it.cost >= baseline.model.margin
                }
                return WordCandidates(ranked.map { it.text }, best?.text)
            }
            override fun next(language: InputLanguage, previous: List<String>, limit: Int) = emptyList<String>()
        }
        val editor = EditorSimulator()
        val engine = InputEngine(model)
        engine.start(editor.snapshot(), language)
        fun apply(result: EngineResult) {
            check(engine.acknowledge(editor.apply(checkNotNull(result.edit))).accepted)
        }
        val word = baseline.lexicon.entries.first().word
        word.forEach { char -> apply(engine.activateKey(checkNotNull(engine.version), char.toString(), 0)) }
        apply(engine.dispatch(checkNotNull(engine.version), EngineAction.Space))
        check(editor.text == "$word " && editor.composing == span(0, word.length))
    }
    println("Foundation: $scenarios/33 specification scenarios and $additional additional checks passed")
}
