package flexyboard.engine

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

private val up = EngineAction.Swipe(SwipeDirection.UP)
private val right = EngineAction.Swipe(SwipeDirection.RIGHT)
private val en = InputLanguage.EN
private val ru = InputLanguage.RU

private object LearningModel : PersonalCandidateModel, StaticLexicon {
    override val lexicon get() = this
    override fun contains(language: InputLanguage, spelling: String) =
        spelling in if (language == en) setOf("hello", "world", "green") else setOf("привет", "мир")

    override fun complete(language: InputLanguage, prefix: String, limit: Int) = emptyList<String>()
    override fun boundary(query: WordQuery): WordCandidates = when (query.raw) {
        "helol" -> WordCandidates(listOf("hello"), "hello")
        "првиет" -> WordCandidates(listOf("привет"), "привет")
        else -> WordCandidates(emptyList())
    }

    override fun boundary(query: WordQuery, personal: PersonalLexicon) = boundary(query)
    override fun next(language: InputLanguage, previous: List<String>, limit: Int) = emptyList<String>()
}

private class Session(
    val dictionary: PersonalLearningDictionary,
    language: InputLanguage = en,
    policy: EditorPolicy = EditorPolicy(),
    settings: EngineSettings = EngineSettings(learningSignals = true),
    adaptation: PersonalSpatialModel? = null,
) {
    val engine = InputEngine(LearningModel, dictionary, adaptation = adaptation)
    val editor = EditorSimulator()
    val version get() = checkNotNull(engine.version)

    init { engine.start(editor.snapshot(), language, policy = policy, settings = settings) }

    fun plan(action: EngineAction) = engine.dispatch(version, action).edit
    fun act(action: EngineAction): AckResult? = plan(action)?.let { plan ->
        val ack = editor.apply(plan)
        val result = engine.acknowledge(ack)
        check(result.accepted && !engine.acknowledge(ack).accepted)
        result
    }

    fun type(text: String) = act(EngineAction.Type(text))
    fun restored(raw: String = "helol") {
        type(raw)
        act(right)
        check(editor.text.endsWith(if (raw == "helol") "hello " else "привет "))
        act(up)
        check(editor.text.endsWith("$raw "))
    }

    fun tap(symbol: String, dx: Double = .30, dy: Double = -.15, duration: Long = 38) {
        val rect = engine.geometry.keys.first { it.spec.label == symbol }.bounds
        val point = Point(rect.center.x + dx * rect.width, rect.center.y + dy * rect.height)
        val handle = checkNotNull(engine.pointerDown(version, 1, point, 0).pointer)
        val plan = checkNotNull(engine.pointerUp(version, handle, point, duration).edit)
        check(engine.acknowledge(editor.apply(plan)).accepted)
    }
}

private fun flags() {
    for (manual in listOf(false, true)) for (auto in listOf(false, true)) {
        val dictionary = PersonalLearningDictionary()
        val settings = EngineSettings(manualRemember = manual, learningSignals = auto)
        Session(dictionary, settings = settings).apply {
            restored()
            val added = act(up)
            check(added?.dictionaryWrite == DictionaryWrite.ADDED || !manual && added == null)
            check(act(up) == null)
            check(dictionary.contains(en, "helol") == manual)
            check(dictionary.frequency(en, "helol") == 0)
        }
        dictionary.reset()
        repeat(PersonalLearningDictionary.AUTO_THRESHOLD) { index ->
            Session(dictionary, settings = settings).apply {
                restored()
                check(dictionary.frequency(en, "helol") == if (auto) index else 0)
                val next = type("w")
                val learned = auto && index == PersonalLearningDictionary.AUTO_THRESHOLD - 1
                check(dictionary.contains(en, "helol") == learned)
                check((next?.learningWrite == LearningWrite.LEARNED) == learned)
            }
        }
        check(dictionary.frequency(en, "helol") == if (auto) PersonalLearningDictionary.AUTO_THRESHOLD else 0)
    }
}

private fun contextAndRestoration() {
    val root = Files.createTempDirectory("personal-check")
    try {
        val path = root.resolve("dictionary")
        val store = JvmPersonalStore(path)
        repeat(3) { Session(PersonalLearningDictionary(store)).apply { restored(); type("w"); engine.end() } }
        val dictionary = PersonalLearningDictionary(store)
        check(dictionary.entries().single().source == PersonalEntrySource.AUTOMATIC)
        check(!dictionary.contains(ru, "helol"))
        Session(dictionary).apply {
            type("helol"); act(right); check(editor.text == "helol ")
            act(EngineAction.ChangeLanguage(ru))
            restored("првиет"); type("м")
            act(EngineAction.ChangeLanguage(en))
        }
        check(dictionary.frequency(ru, "првиет") == 1)
        repeat(2) { Session(dictionary).apply { type("hello"); act(right); type("world"); act(right); type("g") } }
        check(PersonalLearningDictionary(store).predict(en, listOf("hello"), 2) == listOf("world"))
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val probe = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
            "flexyboard.engine.PersonalLearningChecksKt", path.toString()).inheritIO().start()
        check(probe.waitFor() == 0)
        check(dictionary.predict(ru, listOf("hello"), 2).isEmpty())
        Session(dictionary).apply {
            type("hello"); act(right)
            check(Candidate(CandidateKind.NEXT, "world") in checkNotNull(engine.frame).entries)
        }
        check(dictionary.remove(en, "world"))
        check(dictionary.predict(en, listOf("hello"), 2).isEmpty())
        check(dictionary.remove(en, "HELol") && !dictionary.remove(en, "helol"))
        check(dictionary.reset(ru) && dictionary.reset())
        check(store.load().words.isEmpty() && store.load().transitions.isEmpty())
    } finally {
        root.toFile().deleteRecursively()
    }
}

private fun rejectedAndPrivate() {
    for (failure in listOf(0, 1, 2, 3, 4)) {
        val dictionary = PersonalLearningDictionary()
        Session(dictionary).apply {
            restored()
            val plan = checkNotNull(plan(EngineAction.Type("w")))
            val ack = when (failure) {
                0, 1 -> editor.apply(plan, refuseAt = failure)
                2 -> editor.apply(plan, switchAt = 1)
                3 -> editor.apply(plan).also { engine.end() }
                else -> editor.apply(plan).also {
                    engine.start(EditorSimulator(owner = EditorOwner(42)).snapshot())
                }
            }
            check(!engine.acknowledge(ack).accepted && !engine.acknowledge(ack).accepted)
            check(dictionary.frequency(en, "helol") == 0)
        }
    }
    for (policy in listOf(
        EditorPolicy(kind = FieldKind.PASSWORD), EditorPolicy(noSuggestions = true),
        EditorPolicy(noPersonalizedLearning = true), EditorPolicy(capabilities = EditorCapabilities(personalization = false)),
        EditorPolicy(contextAccess = ContextAccess.ACTIONS_ONLY),
    )) {
        val dictionary = PersonalLearningDictionary()
        Session(dictionary, policy = policy).apply {
            type("helol"); act(right); act(up); act(up); type("w")
            type("hello"); act(right); type("w")
            check(dictionary.entries().isEmpty() && dictionary.frequency(en, "hello") == 0)
        }
    }
    val dictionary = PersonalLearningDictionary()
    Session(dictionary).apply {
        restored()
        act(EngineAction.InsertExternal("world"))
        act(right); type("hello"); act(right); type("g")
        check(dictionary.frequency(en, "helol") == 0 && dictionary.frequency(en, "world") == 0)
        check(dictionary.predict(en, listOf("world"), 2).isEmpty())
    }
    Session(dictionary).apply {
        restored()
        check(engine.refresh(editor.external(editor.selection)))
        type("w")
        check(dictionary.frequency(en, "helol") == 0)
    }
    Session(dictionary).apply {
        val before = dictionary.frequency(en, "hello")
        act(EngineAction.InsertExternal("world"))
        type("hello"); act(right); type("g")
        check(dictionary.frequency(en, "hello") == before)
    }
    Session(dictionary, settings = EngineSettings(undoCorrection = true)).apply {
        type("helol"); act(right)
        val frame = checkNotNull(engine.frame)
        val index = frame.entries.indexOf(Candidate(CandidateKind.CORRECTION, "hello"))
        val press = checkNotNull(engine.candidateDown(version, frame.id, index))
        act(EngineAction.Choose(press))
        act(EngineAction.Backspace)
        check(editor.text == "hello")
    }
}

private fun storageFailures() {
    val failing = object : PersonalStore {
        override fun load() = PersonalSnapshot()
        override fun replace(expectedRevision: Long, snapshot: PersonalSnapshot): Boolean = throw IOException()
    }
    val dictionary = PersonalLearningDictionary(failing)
    Session(dictionary).apply {
        restored()
        check(type("w")?.learningWrite == LearningWrite.REFUSED)
        check(editor.text == "helol w" && dictionary.frequency(en, "helol") == 0)
    }
    val directory = Files.createTempDirectory("personal-storage-check")
    try {
        val path = directory.resolve("words")
        val store = JvmPersonalStore(path)
        val first = PersonalLearningDictionary(store)
        val second = PersonalLearningDictionary(store)
        check(first.remember(en, "Cafe\u0301") == DictionaryWrite.ADDED)
        check(first.remember(en, "CAFÉ") == DictionaryWrite.ALREADY_PRESENT)
        check(second.remember(ru, "слово") == DictionaryWrite.REFUSED)
        check(second.remember(ru, "слово") == DictionaryWrite.ADDED)
        check(store.load().words.map(PersonalUsage::spelling) == listOf("Café", "слово"))
        val pending = directory.resolve("words.pending")
        Files.writeString(pending, "interrupted")
        check(store.load().words.size == 2 && !Files.exists(pending))
        val valid = Files.readAllBytes(path)
        Files.write(path, valid.copyOf().apply { this[7] = 2 })
        check(runCatching { store.resetCorrupt() }.exceptionOrNull() is IOException)
        Files.write(path, valid.copyOf(valid.size - 1))
        check(runCatching { store.load() }.exceptionOrNull() is CorruptPersonalStore)
        check(store.resetCorrupt() && store.load() == PersonalSnapshot() && !store.resetCorrupt())
    } finally {
        directory.toFile().deleteRecursively()
    }
}

private fun spatial() {
    val adaptation = PersonalSpatialModel()
    val layout = KeyboardGeometry(StandardLayouts.forLanguage(en), KeyboardPage.LETTERS, KeyboardSize(400, 200))
    val rect = layout.keys.first { it.spec.label == "h" }.bounds
    val point = Point(rect.center.x + .46 * rect.width, rect.center.y)
    val touch = TouchSample(point, point, 38)
    fun weights() = checkNotNull(adaptation.observe(layout, touch, ShiftState.OFF)).weights
    val base = weights()
    fun train(policy: EditorPolicy = EditorPolicy(), enabled: Boolean = true, count: Int) {
        Session(PersonalLearningDictionary(), policy = policy, settings = EngineSettings(spatialAdaptation = enabled),
            adaptation = adaptation).apply {
            repeat(count) {
                "hello".forEach { tap(it.toString()) }
                act(right)
            }
            type("w")
        }
    }
    train(count = 1)
    check(weights() == base)
    train(policy = EditorPolicy(noPersonalizedLearning = true), count = 10)
    train(enabled = false, count = 10)
    check(weights() == base)
    train(count = 10)
    check(weights().getValue("h") > base.getValue("h"))
    check(adaptation.observe(layout, touch.copy(durationMs = 100), ShiftState.OFF) ==
        TrajectorySpatialModel().observe(layout, touch.copy(durationMs = 100), ShiftState.OFF))
    adaptation.reset(ru)
    check(weights() != base)
    adaptation.reset()
    check(weights() == base)
}

fun main(args: Array<String>) {
    if (args.isNotEmpty()) {
        val reopened = PersonalLearningDictionary(JvmPersonalStore(Path.of(args.single())))
        check(reopened.contains(en, "helol") && !reopened.contains(ru, "helol"))
        check(reopened.predict(en, listOf("hello"), 2) == listOf("world"))
        return
    }
    flags()
    contextAndRestoration()
    rejectedAndPrivate()
    storageFailures()
    spatial()
    println("09D learning, private editor, disk recovery and spatial checks passed")
}
