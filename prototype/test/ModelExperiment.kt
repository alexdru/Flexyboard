package flexyboard.engine

import java.io.File
import java.lang.ref.Reference
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class Probe(val language: InputLanguage, val kind: String, val previous: List<String>,
                         val target: String, val override: String)
internal data class Trial(val slice: String, val query: WordQuery, val baseline: WordQuery, val target: String)
private val policies = linkedMapOf(
    "conservative" to CorrectionPolicy(.47, .24, .74, .48, .00030),
    "balanced" to CorrectionPolicy(),
    "assisted" to CorrectionPolicy(.64, .11, .93, .26, .000065),
)
private val labels = mapOf(InputLanguage.EN to "en", InputLanguage.RU to "ru")
private val profiles09D = linkedMapOf(
    "geometry" to CorrectionProfile.GEOMETRY,
    "structural" to CorrectionProfile.STRUCTURAL,
    "rare-forms" to CorrectionProfile.RARE_FORMS,
    "focused" to CorrectionProfile.FOCUSED,
)
private const val CALIBRATION_SHA = "18770259040f33e79e5dfb75adb408b42bf6077051a0f3080deb04008868839f"
internal const val EVALUATION_SHA = "87a06e2d5ebe6e360318d88877c7be58ee908ebffb75f1ca13dfdd1ee3e2664f"

internal fun sha(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
    .joinToString("") { "%02x".format(it) }

internal fun probes(file: File, expected: String): List<Probe> {
    check(sha(file) == expected) { "Unexpected evaluation fixture revision: ${file.path}" }
    return file.readLines().filter { it.isNotBlank() && !it.startsWith('#') }.map { line ->
        val (language, kind, history, target, literal) = line.split('|')
        Probe(InputLanguage.valueOf(language), kind, history.split(' ').filter(String::isNotEmpty).takeLast(2),
            target, literal)
    }
}

private data class Stroke(val down: Point, val up: Point = down, val millis: Long = 38)

internal fun samples(probe: Probe, number: Int): List<Trial> {
    if (probe.kind == "next") return emptyList()
    fun literal(raw: String, slice: String): Trial {
        val query = WordQuery(probe.language, raw, emptyList(), probe.previous)
        return Trial(slice, query, query, probe.target)
    }
    if (probe.kind == "keep") return listOf(literal(probe.target, "keep"))
    if (probe.kind == "edit") return listOf(literal(probe.override, "manual"))
    val sizes = listOf(KeyboardSize(353, 171, 4, 4), KeyboardSize(472, 192, 10, 10), KeyboardSize(769, 125))
    val target = probe.target
    val geometry = KeyboardGeometry(StandardLayouts.forLanguage(probe.language), KeyboardPage.LETTERS,
        sizes[number % sizes.size])
    val letterKeys = geometry.keys.filter { it.spec.action == KeyAction.TYPE }
    val keys = letterKeys.associateBy { it.spec.label }
    if (!target.all { it.toString() in keys }) return listOf(literal(target, "exact"))
    val precise = target.map { Stroke(keys.getValue(it.toString()).bounds.center) }
    val spatialModel = TrajectorySpatialModel()
    val pivot = (number * 7 + 1) % (target.length - 1)
    val symbol = keys.getValue(target[pivot].toString())

    fun cross(direction: String): Stroke {
        val rect = symbol.bounds
        val p = rect.center
        val neighbor = if (direction == "horizontal" || direction == "neighbor") {
            letterKeys.filter { it.bounds.top == rect.top && it.spec.id != symbol.spec.id }
                .minBy { abs(it.bounds.center.x - p.x) }
        } else letterKeys.filter { abs(it.bounds.top - rect.top) == rect.height ||
            abs(it.bounds.bottom - rect.bottom) == rect.height }.minBy {
                abs(it.bounds.center.x - p.x) + abs(it.bounds.center.y - p.y)
            }
        val q = neighbor.bounds.center
        if (direction == "neighbor") return Stroke(q)
        val onTop = q.y < p.y
        val vertical = direction != "horizontal"
        val x = if (vertical) {
            val left = max(rect.left, neighbor.bounds.left).toDouble()
            val right = min(rect.right, neighbor.bounds.right).toDouble()
            if (right <= left) q.x else if (direction == "diagonal")
                if (q.x < p.x) left + .5 else right - .5
            else (left + right) / 2
        } else if (q.x < p.x) rect.left - .75 else rect.right + .75
        val y = if (vertical) if (onTop) rect.top - .75 else rect.bottom + .75 else p.y
        val a = Point(x, y)
        return Stroke(a, Point(a.x + .26 * (p.x - a.x), a.y + .26 * (p.y - a.y)), 30L + number % 80)
    }

    val variants = listOf(
        "exact" to precise, "horizontal" to precise.toMutableList().apply { set(pivot, cross("horizontal")) },
        "vertical" to precise.toMutableList().apply { set(pivot, cross("vertical")) },
        "diagonal" to precise.toMutableList().apply { set(pivot, cross("diagonal")) },
        "neighbor" to precise.toMutableList().apply { set(pivot, cross("neighbor")) },
        "missing" to precise.toMutableList().apply { removeAt(pivot) },
        "repeat" to precise.toMutableList().apply { add(pivot, this[pivot]) },
        "extra" to precise.toMutableList().apply { add(pivot, cross("neighbor")) },
        "swap" to precise.toMutableList().apply {
            val pos = (0 until lastIndex).sortedBy { (it + size - pivot) % size }
                .firstOrNull { this[it] != this[it + 1] } ?: pivot
            val prior = this[pos]
            set(pos, this[pos + 1])
            set(pos + 1, prior)
        },
        "mixed" to precise.toMutableList().apply {
            set(pivot, cross("diagonal"))
            removeAt(if (pivot > 0) pivot - 1 else lastIndex)
        },
        "offset" to precise.map { stroke ->
            val rect = checkNotNull(geometry.hit(stroke.down)).bounds
            Stroke(Point(stroke.down.x + .25 * rect.width, stroke.down.y - .22 * rect.height))
        },
    )
    return variants.map { (kind, strokes) ->
        val observations = strokes.map { stroke ->
            checkNotNull(spatialModel.observe(geometry, TouchSample(stroke.down, stroke.up, stroke.millis), ShiftState.OFF))
        }
        val raw = observations.joinToString("") { it.raw }
        val modern = WordQuery(probe.language, raw, observations.mapIndexed(::WordTouch), probe.previous)
        val old = modern.copy(observations = observations.mapIndexed { index, observation ->
            val sample = observation.touch
            val mid = Point((sample.down.x + sample.up.x) / 2, (sample.down.y + sample.up.y) / 2)
            val weights = letterKeys.associate { key ->
                val x = (mid.x - key.bounds.center.x) / key.bounds.width
                val y = (mid.y - key.bounds.center.y) / key.bounds.height
                key.spec.label to exp(-(x * x + y * y) / .18)
            }
            WordTouch(index, observation.copy(weights = weights))
        })
        Trial(kind, modern, old, target)
    }
}

private class Scores {
    var total = 0
    var top1 = 0
    var top3 = 0
    var top5 = 0
    var errors = 0
    var corrected = 0
    var correctRaw = 0
    var preserved = 0
    var falseAuto = 0
    var exhausted = 0
    var auto = 0

    fun add(trial: Trial, result: CorrectionResult) {
        total++
        val expected = languageKey(trial.target)
        val options = result.ranked.map { languageKey(it.spelling) }
        val correctLiteral = languageKey(trial.query.raw) == expected
        val committed = result.automatic?.let(::languageKey) ?: languageKey(trial.query.raw)
        if (options.firstOrNull() == expected) top1++
        if (expected in options.take(3)) top3++
        if (expected in options.take(5)) top5++
        if (correctLiteral) {
            correctRaw++
            if (committed == expected) preserved++
        } else {
            errors++
            if (committed == expected && result.automatic != null) corrected++
        }
        if (result.automatic != null) {
            auto++
            if (committed != expected) falseAuto++
        }
        if (result.budgetExhausted) exhausted++
    }

    fun render() = "N=$total top1=$top1 top3=$top3 top5=$top5 repaired=$corrected/$errors " +
        "preserved=$preserved/$correctRaw falseAuto=$falseAuto/$total auto=$auto budget=$exhausted"
}

internal fun File.pack(language: InputLanguage, prior: String): LanguagePack =
    LanguagePack.open(resolve("${labels.getValue(language)}-$prior.flm").toPath())

private fun calibrate(root: File) {
    val training = probes(File("data/model-calibration.tsv"), CALIBRATION_SHA)
    val packs = InputLanguage.entries.map { root.pack(it, "tatoeba") }
    val byLanguage = training.groupBy(Probe::language)
    val trials = byLanguage.values.flatMap { rows -> rows.flatMapIndexed { index, probe -> samples(probe, index) } }
    val scores = policies.mapValues { (label, policy) ->
        val model = IndexedLanguageModel(packs, correction = policy, nanoTime = { 0L })
        val score = Scores()
        for (trial in trials) score.add(trial, model.rank(trial.query))
        val objective = score.corrected - 7 * score.falseAuto
        println("calibration $label objective=$objective ${score.render()}")
        objective
    }
    val selected = scores.maxBy { it.value }.key
    val fingerprints = InputLanguage.entries.map { sha(root.resolve("${labels.getValue(it)}-tatoeba.flm")) }
    root.resolve("calibrated-policy.txt").writeText((listOf(selected, CALIBRATION_SHA) + fingerprints).joinToString("\n") + "\n")
    println("calibration selected=$selected")
}

private fun calibrate09D(root: File) {
    val training = probes(File("data/model-calibration.tsv"), CALIBRATION_SHA)
    val choices = InputLanguage.entries.map { language ->
        val pack = root.pack(language, "tatoeba")
        val trials = training.filter { it.language == language }.flatMapIndexed { index, probe -> samples(probe, index) }
        val candidates = linkedMapOf<String, CorrectionProfile?>("09c" to null) + profiles09D
        val scores = candidates.mapValues { (label, profile) ->
            val model = IndexedLanguageModel(listOf(pack), nanoTime = { 0L },
                profiles = if (profile == null) emptyMap() else mapOf(language to profile))
            val score = Scores()
            for (trial in trials) score.add(trial, model.rank(trial.query))
            println("09D calibration $language $label ${score.render()}")
            score
        }
        scores.filter { it.value.falseAuto <= scores.getValue("09c").falseAuto + 1 }
            .maxBy { (_, score) -> score.corrected - 7 * score.falseAuto }.key
    }
    val fingerprints = InputLanguage.entries.map { sha(root.resolve("${labels.getValue(it)}-tatoeba.flm")) }
    root.resolve("calibrated-09d.txt").writeText((listOf(CALIBRATION_SHA) + fingerprints + choices).joinToString("\n") + "\n")
    println("09D selected EN=${choices[0]} RU=${choices[1]}")
}

internal fun replayRaw(model: IndexedLanguageModel, trial: Trial, result: CorrectionResult): Boolean {
    val simulator = EditorSimulator()
    val replayModel = object : LanguageModel by model {
        override fun boundary(query: WordQuery) = WordCandidates(result.ranked.map(RankedCorrection::spelling),
            result.automatic)
    }
    val engine = InputEngine(replayModel)
    engine.start(simulator.snapshot(), trial.query.language)
    fun act(action: EngineAction) {
        val edit = engine.dispatch(checkNotNull(engine.version), action).edit ?: return
        check(engine.acknowledge(simulator.apply(edit)).accepted)
    }
    act(EngineAction.Type(trial.query.raw))
    act(EngineAction.Space)
    check(simulator.text == result.automatic + " ")
    act(EngineAction.Swipe(SwipeDirection.UP))
    return simulator.text == trial.query.raw + " " && simulator.selection == Selection(trial.query.raw.length + 1) &&
        simulator.composing == TextRange(0, trial.query.raw.length)
}

private data class PredictionScore(val top1: Int, val top3: Int, val top5: Int, val total: Int) {
    override fun toString() = "top1=$top1/$total top3=$top3/$total top5=$top5/$total"
}

private fun prediction(model: IndexedLanguageModel, language: InputLanguage,
                       pairs: List<Pair<List<String>, String>>): PredictionScore {
    val ranks = pairs.map { (previous, target) -> model.next(language, previous, 5).indexOf(languageKey(target)) }
    return PredictionScore(ranks.count { it == 0 }, ranks.count { it in 0..2 }, ranks.count { it in 0..4 }, ranks.size)
}

private fun compareCorrection(language: InputLanguage, pack: LanguagePack, trials: List<Trial>, policy: CorrectionPolicy) {
    val legacyNames = when (language) {
        InputLanguage.EN -> "nello luma zorin kora roven milo greem riva"
        InputLanguage.RU -> "миро рива зора луна мира тома ярик нико"
    }.split(' ')
    for (signal in CorrectionSignal.entries) {
        val model = IndexedLanguageModel(listOf(pack), signal = signal, correction = policy, nanoTime = { 0L })
        val total = Scores()
        val slices = linkedMapOf<String, Scores>()
        var rawRestored = 0
        var unknownKept = 0
        var unknownCount = 0
        for (trial in trials) {
            val result = model.rank(if (signal == CorrectionSignal.SPATIAL_09A) trial.baseline else trial.query)
            total.add(trial, result)
            slices.getOrPut(trial.slice, ::Scores).add(trial, result)
            if (result.automatic != null && replayRaw(model, trial, result)) rawRestored++
            if (trial.slice == "keep" && !model.contains(language, trial.target)) {
                unknownCount++
                if (result.automatic == null) unknownKept++
            }
        }
        val changedNames = legacyNames.count { model.rank(WordQuery(language, it, emptyList(), emptyList())).automatic != null }
        println("$language $signal ${total.render()} recovery=$rawRestored/${total.auto} " +
            "OOV=$unknownKept/$unknownCount 09A_names_changed=$changedNames/${legacyNames.size}")
        for ((slice, score) in slices) println("$language $signal $slice ${score.render()}")
    }
}

private fun millis(nanos: Long) = (nanos / 1e4).roundToInt() / 100.0

private fun timing(count: Int, block: (Int) -> Unit): Pair<Double, Double> {
    val samples = LongArray(count)
    repeat(count) {
        val start = System.nanoTime()
        block(it)
        samples[it] = System.nanoTime() - start
    }
    samples.sort()
    fun micros(percentile: Double) = samples[((samples.lastIndex) * percentile).roundToInt()] / 1000.0
    return micros(.5) to micros(.95)
}

private class ReferenceTrie {
    private class Node {
        val edges = HashMap<Char, Node>()
        var terminal = false
    }
    private val root = Node()
    fun add(word: String) {
        var node = root
        for (char in word) node = node.edges.getOrPut(char, ::Node)
        node.terminal = true
    }
    fun contains(word: String): Boolean {
        var node = root
        for (char in word) node = node.edges[char] ?: return false
        return node.terminal
    }
}

private fun heap(): Long {
    System.gc()
    return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
}

private fun compareStructures(language: InputLanguage, pack: LanguagePack) {
    val words = pack.words
    val sample = List(minOf(20_000, words.size)) { words.spelling(it * (words.size / minOf(20_000, words.size))) }
    for (kind in listOf("hash", "object-trie")) {
        val before = heap()
        val started = System.nanoTime()
        val contains: (String) -> Boolean = if (kind == "hash") {
            val index = sample.toHashSet()
            index::contains
        } else {
            val index = ReferenceTrie()
            sample.forEach(index::add)
            index::contains
        }
        val build = millis(System.nanoTime() - started)
        val bytes = (heap() - before).coerceAtLeast(0)
        repeat(5_000) { check(contains(sample[it % sample.size])) }
        val timings = timing(15_000) { check(contains(sample[it % sample.size])) }
        Reference.reachabilityFence(contains)
        println("$language structure=$kind sample=${sample.size} incremental_heap=$bytes build_ms=$build exact_us=$timings")
    }
    val timings = timing(15_000) { check(words.find(sample[it % sample.size]) >= 0) }
    println("$language structure=packed-radix vocabulary=${words.size} exact_us=$timings")
}

private fun performance(language: InputLanguage, root: File, trials: List<Trial>, policy: CorrectionPolicy) {
    val before = heap()
    val started = System.nanoTime()
    val pack = root.pack(language, "tatoeba")
    val packedAt = System.nanoTime()
    val model = IndexedLanguageModel(listOf(pack), correction = policy)
    val opened = System.nanoTime()
    val used = (heap() - before).coerceAtLeast(0)
    val queries = trials.filter { it.slice != "exact" }.map(Trial::query)
    repeat(220) { model.rank(queries[it % queries.size]) }
    var budgetStops = 0
    val fuzzy = timing(600) { if (model.rank(queries[it % queries.size]).budgetExhausted) budgetStops++ }
    val next = timing(5000) { model.next(language, queries[it % queries.size].previous, 5) }
    val prefix = timing(5000) { model.complete(language, queries[it % queries.size].raw.take(2), 5) }
    println("$language open_verified_ms=${millis(packedAt - started)} model_setup_ms=${millis(opened - packedAt)} " +
        "retained_heap_bytes=$used file_bytes=${pack.byteSize} vocabulary=${pack.vocabularySize} " +
        "fuzzy_us=$fuzzy next_us=$next prefix_us=$prefix real_budget_stops=$budgetStops/600")
    compareStructures(language, pack)
}

private fun mappedPerformance(language: InputLanguage, root: File, expectedSha: String) {
    val file = root.resolve("${labels.getValue(language)}-tatoeba.flm")
    val before = heap()
    val started = System.nanoTime()
    val pack = LanguagePack.mapImmutable(file.toPath(), expectedSha)
    val verifiedAt = System.nanoTime()
    val model = IndexedLanguageModel(listOf(pack))
    val setupAt = System.nanoTime()
    val retained = (heap() - before).coerceAtLeast(0)
    val sample = List(200) { pack.words.spelling(it * (pack.words.size / 200)) }
    val exact = timing(15_000) { check(model.contains(language, sample[it % sample.size])) }
    println("$language mapped_verify_ms=${millis(verifiedAt - started)} mapped_setup_ms=${millis(setupAt - verifiedAt)} " +
        "mapped_retained_heap_bytes=$retained mapped_exact_us=$exact")
    Reference.reachabilityFence(model)
}

private fun evaluate(root: File) {
    val settings = root.resolve("calibrated-policy.txt").readLines()
    val policy = policies.getValue(settings[0])
    check(settings[1] == CALIBRATION_SHA && settings.drop(2) == InputLanguage.entries.map {
        sha(root.resolve("${labels.getValue(it)}-tatoeba.flm"))
    }) { "Run calibration for the current model packs" }
    val tests = probes(File("data/model-evaluation.tsv"), EVALUATION_SHA)
    val development = probes(File("data/model-calibration.tsv"), CALIBRATION_SHA)
    for (language in InputLanguage.entries) {
        val testRows = tests.filter { it.language == language }
        check(development.filter { it.language == language }.map { languageKey(it.target) }.toSet()
            .intersect(testRows.map { languageKey(it.target) }.toSet()).isEmpty())
        val trials = testRows.flatMapIndexed { index, probe -> samples(probe, index) }
        val phraseTests = testRows.filter { it.kind == "next" }.map { it.previous to it.target }
        val corpusTests = root.resolve("${labels.getValue(language)}-corpus-holdout.tsv").readLines().map { line ->
            val (context, target) = line.split('\t')
            context.split(' ') to target
        }
        compareCorrection(language, root.pack(language, "tatoeba"), trials, policy)
        for (source in listOf("tatoeba", "wordfreq", "google")) {
            val pack = root.pack(language, source)
            for (order in ContextOrder.entries) {
                val model = IndexedLanguageModel(listOf(pack), order, correction = policy, nanoTime = { 0L })
                println("$language $source $order conversation ${prediction(model, language, phraseTests)} " +
                    "corpus_holdout ${prediction(model, language, corpusTests)}")
                if (order == ContextOrder.TRIGRAM && source != "tatoeba") {
                    val scores = Scores()
                    for (trial in trials) scores.add(trial, model.rank(trial.query))
                    println("$language $source COMBINED ${scores.render()}")
                }
            }
        }
        if (language == InputLanguage.RU) {
            val model = IndexedLanguageModel(listOf(root.pack(language, "tatoeba")), correction = policy)
            for ((previous, target) in phraseTests.filter { it.second in setOf("встречи", "друзьями", "работы", "дня") }) {
                println("RU curated morphology ${previous.joinToString(" ")} → $target ${model.next(language, previous, 5)}")
            }
        }
        performance(language, root, trials, policy)
        mappedPerformance(language, root, settings[2 + language.ordinal])
    }
}

private fun trainPersonal(model: IndexedLanguageModel, language: InputLanguage,
                          history: String, words: List<String>, dictionary: PersonalLearningDictionary) {
    for (word in words) repeat(PersonalLearningDictionary.AUTO_THRESHOLD + 2) {
        val editor = EditorSimulator()
        val engine = InputEngine(model, dictionary)
        engine.start(editor.snapshot(), language, settings = EngineSettings(learningSignals = true, automaticCorrection = false))
        fun act(action: EngineAction) {
            val plan = checkNotNull(engine.dispatch(checkNotNull(engine.version), action).edit)
            check(engine.acknowledge(editor.apply(plan)).accepted)
        }
        act(EngineAction.Type(history))
        act(EngineAction.Space)
        act(EngineAction.Type(word))
        val frame = checkNotNull(engine.frame)
        val raw = frame.entries.indexOf(Candidate(CandidateKind.RAW, word))
        val press = checkNotNull(engine.candidateDown(frame.version, frame.id, raw))
        act(EngineAction.Choose(press))
        act(EngineAction.Space)
        act(EngineAction.Type(history.take(1)))
        engine.end()
    }
}

private fun evaluatePersonal(language: InputLanguage, model: IndexedLanguageModel,
                             previous: List<String>, words: List<String>, dictionary: PersonalLexicon?) {
    val ranks = words.map { word ->
        val query = WordQuery(language, word, emptyList(), previous)
        val ranked = if (dictionary == null) model.boundary(query) else model.boundary(query, dictionary)
        ranked.alternatives.indexOf(word)
    }
    val prefixHits = words.count { word ->
        val prefix = word.dropLast(1)
        val completions = dictionary?.complete(language, prefix, 5).orEmpty() + model.complete(language, prefix, 5)
        word in completions.distinct().take(5)
    }
    val next = if (dictionary == null) model.next(language, previous, 5)
        else model.next(language, previous, 5, dictionary)
    println("09D $language personal=${dictionary != null} OOVExact " +
        PredictionScore(ranks.count { it == 0 }, ranks.count { it in 0..2 }, ranks.count { it in 0..4 }, words.size) +
        " prefix5=$prefixHits/${words.size} next5=${words.count { it in next }}/${words.size} next1=${next.firstOrNull() in words}")
}

private fun spatialTrials(language: InputLanguage, tests: List<Probe>, model: IndexedLanguageModel) {
    val geometry = KeyboardGeometry(StandardLayouts.forLanguage(language), KeyboardPage.LETTERS, KeyboardSize(472, 192, 10, 10))
    val letters = geometry.keys.filter { it.spec.action == KeyAction.TYPE && it.spec.label.length == 1 }
        .associateBy { it.spec.label.single() }
    val adaptive = PersonalSpatialModel()
    val baseline = TrajectorySpatialModel()
    fun biased(rect: KeyBounds, x: Double, y: Double, duration: Long): TouchSample {
        val point = Point(rect.center.x + x * rect.width, rect.center.y + y * rect.height)
        return TouchSample(point, point, duration)
    }
    // Enrollment uses a fixed synthetic profile and individual labelled keys. Evaluation uses
    // held-out words, a separate perturbation and a duration bucket that was never trained.
    for ((char, key) in letters) {
        val sample = biased(key.bounds, .31, -.12, 38)
        val observation = checkNotNull(baseline.observe(geometry, sample, ShiftState.OFF))
        repeat(40) { adaptive.confirm(geometry, char.toString(), listOf(WordTouch(0, observation))) }
    }
    for ((label, spatial) in listOf("fixed" to baseline, "adapted" to adaptive)) {
        val scores = linkedMapOf<String, Scores>()
        var recoveredTouch = 0
        var touchCount = 0
        for ((index, probe) in tests.filter { it.kind != "next" && it.kind != "edit" }.withIndex()) {
            val text = probe.target
            if (text.isEmpty() || !text.all(letters::containsKey)) continue
            val sameRow = text.indices.filter { offset ->
                val bounds = letters.getValue(text[offset]).bounds
                letters.values.any { it.bounds.top == bounds.top && it.bounds.left == bounds.right }
            }
            val pivot = if (sameRow.isEmpty()) -1 else sameRow[index % sameRow.size]
            for (slice in listOf("biased", "untouched", "slow")) {
                val observations = text.mapIndexed { offset, char ->
                    val bounds = letters.getValue(char).bounds
                    val crossed = slice != "untouched" && offset == pivot && probe.kind != "keep"
                    val x = if (crossed) .55 else if (slice == "untouched") 0.0 else .30
                    val time = if (slice == "slow") 108L else 38L
                    checkNotNull(spatial.observe(geometry, biased(bounds, x, 0.0, time), ShiftState.OFF)).also {
                        if (crossed && slice == "biased") {
                            touchCount++
                            if (it.weights.maxBy { entry -> entry.value }.key == char.toString()) recoveredTouch++
                        }
                    }
                }
                val query = WordQuery(language, observations.joinToString("") { it.raw },
                    observations.mapIndexed(::WordTouch), probe.previous)
                scores.getOrPut(slice, ::Scores).add(Trial(slice, query, query, text), model.rank(query))
            }
        }
        println("09D $language spatial=$label recovered_touch=$recoveredTouch/$touchCount")
        for ((slice, score) in scores) println("09D $language spatial=$label $slice ${score.render()}")
    }
}

private fun personalPerformance(language: InputLanguage, pack: LanguagePack, profile: CorrectionProfile?,
                                queries: List<WordQuery>) {
    val models = listOf("09c" to IndexedLanguageModel(listOf(pack)),
        "09d" to IndexedLanguageModel(listOf(pack), profiles = profile?.let { mapOf(language to it) }.orEmpty()))
    val root = Files.createTempDirectory("personal-benchmark")
    try {
        val path = root.resolve("dictionary")
        val dictionary = PersonalLearningDictionary(JvmPersonalStore(path))
        val alphabet = if (language == InputLanguage.EN) "abcdefghijklmnopqrstuvwxyz" else "абвгдежзийклмнопрстуфхцчшщэюя"
        val prefix = if (language == InputLanguage.EN) "zivum" else "жнивум"
        val write = timing(512) { i ->
            val spelling = prefix + alphabet[i / alphabet.length] + alphabet[i % alphabet.length]
            check(dictionary.remember(language, spelling) == DictionaryWrite.ADDED)
        }
        val restored = PersonalLearningDictionary(JvmPersonalStore(path))
        val before = heap()
        val copies = List(24) { PersonalLearningDictionary(JvmPersonalStore(path)) }
        val retained = ((heap() - before) / copies.size).coerceAtLeast(0)
        Reference.reachabilityFence(copies)
        val completion = timing(1000) { restored.complete(language, prefix + alphabet[it % alphabet.length], 5) }
        println("09D $language personal_records=512 bytes=${Files.size(path)} retained_heap_estimate=$retained " +
            "fsync_write_us=$write personal_prefix_us=$completion")
        for ((label, model) in models + ("09d-personal" to models.last().second)) {
            fun boundary(i: Int) {
                val query = queries[i % queries.size]
                if (label == "09d-personal") model.boundary(query, restored) else model.boundary(query)
            }
            repeat(200, ::boundary)
            val fuzzy = timing(500, ::boundary)
            println("09D $language performance=$label boundary_us=$fuzzy")
        }
        Reference.reachabilityFence(dictionary)
        Reference.reachabilityFence(restored)
    } finally {
        root.toFile().deleteRecursively()
    }
}

private fun evaluate09D(root: File) {
    val calibration = root.resolve("calibrated-09d.txt").readLines()
    val fingerprints = InputLanguage.entries.map { sha(root.resolve("${labels.getValue(it)}-tatoeba.flm")) }
    check(calibration.take(3) == listOf(CALIBRATION_SHA) + fingerprints && calibration.size == 5)
    val evaluation = probes(File("data/model-evaluation.tsv"), EVALUATION_SHA)
    val training = probes(File("data/model-calibration.tsv"), CALIBRATION_SHA)
    for (language in InputLanguage.entries) {
        val test = evaluation.filter { it.language == language }
        val trainedWords = training.filter { it.language == language }.map { languageKey(it.target) }.toSet()
        check(test.none { languageKey(it.target) in trainedWords })
        val trials = test.flatMapIndexed { index, probe -> samples(probe, index) }
        val pack = root.pack(language, "tatoeba")
        val profileName = calibration[3 + language.ordinal]
        val profile = profileName.takeUnless { it == "09c" }?.let(profiles09D::getValue)
        val baseline = IndexedLanguageModel(listOf(pack), nanoTime = { 0L })
        val updated = IndexedLanguageModel(listOf(pack), nanoTime = { 0L },
            profiles = profile?.let { mapOf(language to it) }.orEmpty())
        val (history, custom) = if (language == InputLanguage.EN)
            "hello" to listOf("zivanox", "vexuma", "navorix", "frevuna")
        else "привет" to listOf("зиванокс", "вексума", "наворикс", "фревуна")
        check(custom.none { it in trainedWords || updated.contains(language, it) })
        val learned = PersonalLearningDictionary()
        trainPersonal(updated, language, history, custom, learned)
        for ((label, model) in listOf("09c" to baseline, profileName to updated, "personal" to updated)) {
            val scores = Scores()
            val slices = linkedMapOf<String, Scores>()
            var recovery = 0
            var oov = 0
            var keptOov = 0
            for (trial in trials) {
                val rank = model.rank(trial.query)
                val result = if (label != "personal") rank else model.boundary(trial.query, learned).let {
                    rank.copy(ranked = it.alternatives.map { word -> RankedCorrection(word, 0.0, 0.0) },
                        automatic = it.automatic)
                }
                scores.add(trial, result)
                slices.getOrPut(trial.slice, ::Scores).add(trial, result)
                if (result.automatic != null && replayRaw(model, trial, result)) recovery++
                if (trial.slice == "keep" && !model.contains(language, trial.target)) {
                    oov++
                    if (result.automatic == null) keptOov++
                }
            }
            println("09D $language model=$label ${scores.render()} recovery=$recovery/${scores.auto} OOV=$keptOov/$oov")
            for ((slice, score) in slices) println("09D $language model=$label $slice ${score.render()}")
        }
        evaluatePersonal(language, updated, listOf(history), custom, null)
        evaluatePersonal(language, updated, listOf(history), custom, learned)
        spatialTrials(language, test, updated)
        personalPerformance(language, pack, profile, trials.map(Trial::query))
    }
}

fun main(args: Array<String>) {
    require(args.size == 2) { "Pass an experiment command and the absolute pack directory. See docs/BUILDING.md." }
    val root = Path.of(args[1]).toAbsolutePath().toFile()
    when (args[0]) {
        "diagnose-09d", "calibrate-09d1", "evaluate-09d1" -> run09D1(args[0], root)
        "calibrate" -> calibrate(root)
        "calibrate-09d" -> calibrate09D(root)
        "evaluate-09d" -> evaluate09D(root)
        "evaluate" -> evaluate(root)
        else -> error("Unknown experiment command")
    }
}
