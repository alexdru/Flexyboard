package flexyboard.engine

import java.io.File
import java.lang.management.ManagementFactory
import java.lang.ref.Reference
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val CAL_09D1 = "88ba4b31670230c8d1ac1bc2df86d607f394b8c6d029134baa3e4fab339af2ec"
private const val EVAL_09D1 = "7ef5006b119865efc99930be652ab3886f7cff003ce5405d3931b604cfda3bab"
private val sizes = listOf(KeyboardSize(353, 171, 4, 4), KeyboardSize(472, 192, 10, 10), KeyboardSize(769, 125))
private val cadences = listOf(24L, 47L, 106L)

private data class Trace(
    val language: InputLanguage,
    val target: String,
    val previous: List<String>,
    val slice: String,
    val geometry: KeyboardGeometry? = null,
    val touches: List<TouchSample> = emptyList(),
    val literal: String = target,
) {
    fun query(spatial: SpatialModel): WordQuery {
        val layout = geometry ?: return WordQuery(language, literal, emptyList(), previous)
        val observations = touches.map { checkNotNull(spatial.observe(layout, it, ShiftState.OFF)) }
        return WordQuery(language, observations.joinToString("") { it.raw },
            observations.mapIndexed(::WordTouch), previous)
    }

    fun baseline(query: WordQuery): WordQuery {
        val layout = geometry ?: return query
        val keys = layout.keys.filter { it.spec.action == KeyAction.TYPE }
        return query.copy(observations = query.observations.map { (offset, observation) ->
            val t = observation.touch
            val weights = keys.associate { key ->
                val r = key.bounds
                val x = ((t.down.x + t.up.x) / 2 - r.center.x) / r.width
                val y = ((t.down.y + t.up.y) / 2 - r.center.y) / r.height
                key.spec.label to exp(-(x * x + y * y) / .18)
            }
            WordTouch(offset, observation.copy(weights = weights))
        })
    }
}

private fun trace(probe: Probe, number: Int): List<Trace> {
    val (language, kind, previous, target, literal) = probe
    if (kind != "touch") return listOf(Trace(language, target, previous, kind, literal = literal.ifEmpty { target }))
    val geometry = KeyboardGeometry(StandardLayouts.forLanguage(language), KeyboardPage.LETTERS, sizes[number % sizes.size])
    val keys = geometry.keys.filter { it.spec.action == KeyAction.TYPE && it.spec.label.length == 1 }
        .associateBy { it.spec.label.single() }
    // A literal-only case also exercises spellings unavailable as primary key taps.
    if (!target.all(keys::containsKey)) return listOf(Trace(language, target, previous, "literal"))
    val duration = cadences[(number / sizes.size) % cadences.size]
    val precise = target.map { char ->
        val center = keys.getValue(char).bounds.center
        TouchSample(center, center, duration)
    }
    val indices = target.indices.sortedBy { (it + target.length - ((number * 5 + 2) % target.length)) % target.length }
    fun toward(a: Point, b: Point, t: Double) = Point(a.x + t * (b.x - a.x), a.y + t * (b.y - a.y))

    fun cross(offset: Int, axis: String, center: Boolean = false): TouchSample? {
        val key = keys.getValue(target[offset])
        val a = key.bounds.center
        val other = keys.values.filter { candidate ->
            val b = candidate.bounds.center
            val (dx, dy) = abs(a.x - b.x) to abs(a.y - b.y)
            candidate != key && when (axis) {
                "horizontal" -> dy == 0.0 && dx <= key.bounds.width * 1.15
                "vertical" -> dy in 1.0..(key.bounds.height * 1.25) && dx <= key.bounds.width * .42
                else -> dy in 1.0..(key.bounds.height * 1.25) && dx in (key.bounds.width * .38)..(key.bounds.width * 1.20)
            }
        }.sortedBy { hypot(it.bounds.center.x - a.x, it.bounds.center.y - a.y) }
        if (other.isEmpty()) return null
        val neighbor = other[(number + offset) % other.size]
        val b = neighbor.bounds.center
        if (center) return TouchSample(b, b, duration)
        val down = (1..19).asSequence().map { toward(a, b, it / 20.0) }
            .firstOrNull { geometry.hit(it) == neighbor } ?: return null
        val up = toward(down, a, if (duration < 40) .36 else .19)
        return TouchSample(down, up, duration)
    }
    fun variant(slice: String, touches: List<TouchSample>) = Trace(language, target, previous, slice, geometry, touches)
    return buildList {
        add(variant("exact", precise))
        for (axis in listOf("horizontal", "vertical", "diagonal", "neighbor")) {
            for (offset in indices) {
                val stroke = cross(offset, if (axis == "neighbor") "horizontal" else axis, axis == "neighbor") ?: continue
                add(variant(axis, precise.toMutableList().apply { set(offset, stroke) }))
                break
            }
        }
        val pivot = indices.first()
        add(variant("missing", precise.filterIndexed { i, _ -> i != pivot }))
        add(variant("repeat", precise.toMutableList().apply { add(pivot, precise[pivot]) }))
        val swap = indices.firstOrNull { it < target.lastIndex && target[it] != target[it + 1] }
        if (swap != null) add(variant("swap", precise.toMutableList().apply { this[swap] = set(swap + 1, this[swap]) }))
        val crosses = indices.mapNotNull { offset -> cross(offset, "diagonal")?.let { offset to it } }
        if (crosses.isNotEmpty()) {
            val (offset, touch) = crosses.first()
            val mixed = precise.toMutableList().apply { set(offset, touch); removeAt(if (offset == pivot) (pivot + 2) % size else pivot) }
            add(variant("mixed", mixed))
        }
        if (crosses.size >= 2) add(variant("two-near", precise.toMutableList().apply {
            for ((offset, touch) in crosses.take(2)) set(offset, touch)
        }))
        // Cohort for the adaptation comparison. Bias varies by row and duration.
        val displaced = target.mapIndexed { i, char ->
            val key = keys.getValue(char).bounds
            val rowBias = if (key.top == 0) .54 else .47
            val dx = if (duration < 70 && (i + number) % 3 == 0) rowBias else .31
            val candidate = Point(key.center.x + dx * key.width, key.center.y - .15 * key.height)
            val point = if (geometry.hit(candidate)?.spec?.action == KeyAction.TYPE) candidate else key.center
            TouchSample(point, toward(point, key.center, .08), duration)
        }
        add(variant("biased", displaced))
    }
}

private data class QueryCase(val trace: Trace, val query: WordQuery) {
    val raw = languageKey(query.raw)
    val target = languageKey(trace.target)
    val isCorrect = raw == target
}

private class Counts {
    var total = 0
    var top1 = 0
    var top3 = 0
    var top5 = 0
    var correct = 0
    var kept = 0
    var oov = 0
    var keptOov = 0
    var repaired = 0
    var falseLiteral = 0
    var wrongRepair = 0
    var declined = 0
    var declinedKnown = 0
    var declinedOov = 0
    var exhausted = 0
    var missing = 0
    var rankedBelow = 0
    var recovery = 0
    var visited = 0L
    var examined = 0L

    fun add(case: QueryCase, model: IndexedLanguageModel, result: CorrectionResult, replay: Boolean) {
        val ranked = result.ranked.map { languageKey(it.spelling) }
        val rank = ranked.indexOf(case.target)
        if (rank == 0) top1++
        if (rank in 0..2) top3++
        if (rank in 0..4) top5++
        if (result.budgetExhausted) exhausted++
        visited += result.visited
        examined += result.examined
        val automatic = result.automatic?.let(::languageKey)
        if (case.isCorrect) {
            correct++
            if (automatic == null) kept++ else falseLiteral++
            if (!model.contains(case.query.language, case.target)) {
                oov++
                if (automatic == null) keptOov++
            }
        } else if (automatic == null) {
            declined++
            if (model.contains(case.query.language, case.raw)) declinedKnown++
            else if (!model.contains(case.query.language, case.target)) declinedOov++
            if (rank < 0) missing++ else if (rank > 0) rankedBelow++
        } else if (automatic == case.target) repaired++ else wrongRepair++
        if (replay && automatic != null && !model.contains(case.query.language, case.raw) &&
            replayRaw(model, Trial(case.trace.slice, case.query, case.query, case.trace.target), result)) recovery++
        total++
    }

    override fun toString(): String =
        "n=$total top=$top1/$top3/$top5 repair=$repaired/${total - correct} false_literal=$falseLiteral " +
            "wrong_repair=$wrongRepair declined=$declined known_raw=$declinedKnown missing_target=$declinedOov " +
            "kept=$kept/$correct OOV=$keptOov/$oov " +
            "UP=$recovery/${repaired + falseLiteral + wrongRepair} exhausted=$exhausted miss=$missing " +
            "below=$rankedBelow nodes=$visited candidates=$examined"
}

private fun cases(rows: List<Probe>): List<Trace> = rows.flatMapIndexed { index, probe -> trace(probe, index) }
private fun baselineModel(pack: LanguagePack, name: String, realClock: Boolean = false, budget: CorrectionBudget = CorrectionBudget()): IndexedLanguageModel {
    val language = InputLanguage.entries.single { it.tag == pack.tag }
    val profiles = modelProfiles[name]?.let { mapOf(language to it) }.orEmpty()
    return IndexedLanguageModel(listOf(pack), signal = if (name == "09a") CorrectionSignal.SPATIAL_09A else CorrectionSignal.COMBINED,
        profiles = profiles, budget = budget, nanoTime = if (realClock) System::nanoTime else { { 0L } })
}

private fun diagnose09D(root: File) {
    for (language in InputLanguage.entries) {
        val pack = root.pack(language, "tatoeba")
        val model = baselineModel(pack, "09d")
        val trigram = listOf(ContextOrder.UNIGRAM, ContextOrder.BIGRAM).map {
            IndexedLanguageModel(listOf(pack), it, profiles = mapOf(language to CorrectionProfile.FOCUSED), nanoTime = { 0L })
        }
        val deeperBudget = CorrectionBudget(maxNodes = 60_000, maxAlternatives = 32)
        val deeper = baselineModel(pack, "09d", budget = deeperBudget)
        val wider = IndexedLanguageModel(listOf(pack), profiles = mapOf(language to CorrectionProfile.FOCUSED.copy(searchRadius = 1.8)),
            budget = deeperBudget, nanoTime = { 0L })
        val rows = probes(File("data/model-evaluation.tsv"), EVALUATION_SHA).filter { it.language == language }
        val trials = rows.flatMapIndexed { index, row -> samples(row, index) }
        for (trial in trials) {
            val result = model.rank(trial.query)
            if (result.automatic == null || languageKey(result.automatic) == languageKey(trial.target)) continue
            val expected = result.ranked.indexOfFirst { languageKey(it.spelling) == languageKey(trial.target) }
            val deeperRank = deeper.rank(trial.query).ranked.indexOfFirst { languageKey(it.spelling) == languageKey(trial.target) }
            val widerRank = wider.rank(trial.query).ranked.indexOfFirst { languageKey(it.spelling) == languageKey(trial.target) }
            println("09D1 historical $language ${trial.slice} context=${trial.query.previous} " +
                "raw=${trial.query.raw} intended=${trial.target} actual=${result.automatic} target_rank=$expected " +
                "deep_rank=$deeperRank wide_rank=$widerRank visited=${result.visited} " +
                "candidates=${result.ranked.take(3)} context_orders=${trigram.map { it.rank(trial.query).automatic }}")
        }
    }
}

private val modelProfiles = linkedMapOf(
    "09d" to CorrectionProfile.FOCUSED,
    "banded" to CorrectionProfile.BANDED,
    "safer" to CorrectionProfile.SAFER,
    "guarded" to CorrectionProfile.GUARDED,
    "balanced" to CorrectionProfile.BALANCED,
    "contextual" to CorrectionProfile.CONTEXTUAL,
    "compact" to CorrectionProfile.COMPACT,
    "compact-guarded" to CorrectionProfile.COMPACT_GUARDED,
)
private val frozenSpatial = TrajectorySpatialModel()
private val improvedSpatial = TrajectorySpatialModel(refined = true)

private fun query(trace: Trace, name: String, adapted: SpatialModel? = null): QueryCase {
    val spatial = if (modelProfiles[name]?.evidence != null) improvedSpatial else frozenSpatial
    val current = trace.query(adapted ?: spatial)
    return QueryCase(trace, if (name == "09a") trace.baseline(current) else current)
}

private fun fingerprint(root: File) = InputLanguage.entries.map {
    sha(root.resolve(if (it == InputLanguage.EN) "en-tatoeba.flm" else "ru-tatoeba.flm"))
}

private fun calibrate09D1(root: File) {
    val calibration = probes(File("data/correction-09d1-calibration.tsv"), CAL_09D1)
    val choices = InputLanguage.entries.map { language ->
        val pack = root.pack(language, "tatoeba")
        val traces = cases(calibration.filter { it.language == language })
        val wins = modelProfiles.keys.associateWith { name ->
            val model = baselineModel(pack, name)
            val counts = Counts()
            for (trace in traces) {
                val case = query(trace, name)
                val result = model.rank(case.query)
                counts.add(case, model, result, replay = false)
                if (result.automatic != null && languageKey(result.automatic) != case.target)
                    println("09D1 calibration wrong $language $name ${trace.slice} raw=${case.raw} target=${case.target} top=${result.ranked.take(3)} previous=${case.query.previous}")
            }
            println("09D1 calibration $language $name $counts")
            counts
        }
        val baseline = wins.getValue("09d")
        wins.entries.filter { (_, count) ->
            count.kept == count.correct && count.keptOov >= baseline.keptOov
        }.maxWithOrNull(compareBy<Map.Entry<String, Counts>> {
            it.value.repaired - 7 * it.value.wrongRepair - 12 * it.value.falseLiteral
        }.thenBy { it.value.top5 }.thenByDescending { it.value.visited }.thenByDescending { it.value.examined }
            .thenBy { modelProfiles.getValue(it.key).guardAmbiguity })
            ?.key ?: "09d"
    }
    root.resolve("calibrated-09d1.txt").writeText((listOf(CAL_09D1) + fingerprint(root) + choices).joinToString("\n") + "\n")
    println("09D1 selected EN=${choices[0]} RU=${choices[1]}")
}

private fun assess(pack: LanguagePack, name: String, traces: List<Trace>, label: String = name) {
    val language = traces.first().language
    val model = baselineModel(pack, name)
    val aggregate = Counts()
    val perSlice = linkedMapOf<String, Counts>()
    val failureStages = linkedMapOf<Pair<String, String>, Int>()
    val wide by lazy { baselineModel(pack, name, budget = CorrectionBudget(maxNodes = 60_000, maxAlternatives = 32)) }
    for (trace in traces) {
        val case = query(trace, name)
        val result = model.rank(case.query)
        aggregate.add(case, model, result, replay = true)
        perSlice.getOrPut(trace.slice, ::Counts).add(case, model, result, replay = true)
        if (case.isCorrect || result.automatic?.let(::languageKey) == case.target) continue
        val stage = when {
            model.contains(language, case.raw) -> "known-raw"
            !model.contains(language, case.target) -> "target-oov"
            result.ranked.firstOrNull()?.let { languageKey(it.spelling) } == case.target ->
                if (result.budgetExhausted || result.activeLimited && modelProfiles[name]?.evidence != null)
                    "budget" else "confidence"
            result.ranked.any { languageKey(it.spelling) == case.target } -> "ranking"
            wide.rank(case.query).ranked.any { languageKey(it.spelling) == case.target } -> "search-or-top-k"
            else -> "outside-radius-or-index"
        }
        failureStages.merge(trace.slice to stage, 1, Int::plus)
        if (label == "09d1" && result.automatic != null)
            println("09D1 synthetic_wrong $language ${trace.slice} raw=${case.query.raw} intended=${trace.target} " +
                "actual=${result.automatic} stage=$stage")
    }
    println("09D1 model $language $label $aggregate")
    for ((slice, counts) in perSlice) {
        val stages = failureStages.filterKeys { it.first == slice }.mapKeys { it.key.second }
        println("09D1 slice $language $label $slice $counts stages=$stages")
    }
}

private fun adaptability(pack: LanguagePack, name: String, traces: List<Trace>) {
    val language = traces.first().language
    val spatial = if (modelProfiles[name]?.evidence != null) improvedSpatial else frozenSpatial
    val adaptive = PersonalSpatialModel(spatial)
    // Separate labelled, isolated key enrolment. Evaluation uses unseen whole words and sizes.
    val train = KeyboardGeometry(StandardLayouts.forLanguage(language), KeyboardPage.LETTERS, sizes.first())
    for (key in train.keys.filter { it.spec.action == KeyAction.TYPE && it.spec.label.first().isLetter() }) {
        val rect = key.bounds
        val point = Point(rect.center.x + rect.width * .32, rect.center.y - rect.height * .15)
        val tap = TouchSample(point, point, 34)
        val observed = checkNotNull(spatial.observe(train, tap, ShiftState.OFF))
        repeat(30) { adaptive.confirm(train, key.spec.label, listOf(WordTouch(0, observed))) }
    }
    val model = baselineModel(pack, name)
    for (slice in listOf("biased", "exact", "keep", "mixed")) {
        val fixedScore = Counts()
        val adaptedScore = Counts()
        var changed = 0
        var gained = 0
        var lost = 0
        for (trace in traces.filter { it.slice == slice }) {
            val fixed = query(trace, name)
            val adapted = query(trace, name, adaptive)
            check(fixed.raw == adapted.raw)
            val before = model.rank(fixed.query)
            val after = model.rank(adapted.query)
            fixedScore.add(fixed, model, before, replay = true)
            adaptedScore.add(adapted, model, after, replay = true)
            val priorWord = before.automatic?.let(::languageKey) ?: fixed.raw
            val nextWord = after.automatic?.let(::languageKey) ?: adapted.raw
            if (priorWord == nextWord) continue
            changed++
            if (nextWord == fixed.target) gained++
            if (priorWord == fixed.target) lost++
        }
        println("09D1 adaptation $language fixed $slice $fixedScore")
        println("09D1 adaptation $language adapted $slice $adaptedScore")
        println("09D1 adaptation_delta $language $slice changed=$changed gained=$gained lost=$lost")
    }
}

private fun percentile(sorted: LongArray, quantile: Double) = sorted[(sorted.lastIndex * quantile).roundToInt()] / 1000.0

private fun memory() = Runtime.getRuntime().let {
    System.gc()
    it.totalMemory() - it.freeMemory()
}

private data class BenchmarkModel(
    val label: String,
    val index: IndexedLanguageModel,
    val queries: List<QueryCase>,
)

private class BenchmarkSeries(size: Int) {
    val durations = LongArray(size)
    val mixed = ArrayList<Long>()
    val long = ArrayList<Long>()
    val roundP99 = ArrayList<Double>()
    var visited = 0L
    var candidates = 0L
    var stopped = 0
    var allocated = 0L

    fun add(i: Int, case: QueryCase, result: CorrectionResult, nanos: Long, bytes: Long) {
        durations[i] = nanos
        visited += result.visited
        candidates += result.examined
        allocated += bytes
        if (result.budgetExhausted) stopped++
        if (case.trace.slice == "mixed" || case.trace.slice == "two-near") mixed += nanos
        if (case.target.length >= 13) long += nanos
    }

    private fun latency(samples: LongArray): String {
        samples.sort()
        return "${percentile(samples, .50)}/${percentile(samples, .95)}/${percentile(samples, .99)}"
    }

    fun render(allocationSupported: Boolean): String =
        "us=${latency(durations)} mixed_us=${latency(mixed.toLongArray())} long_us=${latency(long.toLongArray())} " +
            "round_p99_us=$roundP99 alloc_bytes=${if (allocationSupported) allocated / durations.size else "unavailable"} " +
            "mean_nodes=${visited / durations.size} mean_candidates=${candidates / durations.size} stops=$stopped/${durations.size}"
}

private fun benchmark09D1(pack: LanguagePack, language: InputLanguage, traces: List<Trace>,
                          comparisons: Map<String, String>) {
    val models = comparisons.map { (label, profile) ->
        BenchmarkModel(label, baselineModel(pack, profile, realClock = true), traces.map { query(it, profile) })
    }
    val bean = (ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)
        ?.takeIf { it.isThreadAllocatedMemoryEnabled }
    val roundSize = 400
    val rounds = 3
    val size = models.size
    val series = List(size) { BenchmarkSeries(roundSize * rounds) }
    repeat(450) { i ->
        for (model in models) model.index.rank(model.queries[(i * 43) % traces.size].query)
    }
    repeat(rounds) { round ->
        for (step in 0 until roundSize) {
            val i = round * roundSize + step
            for (position in 0 until size) {
                val slot = (position + i) % size
                val model = models[slot]
                val case = model.queries[(i * 43) % traces.size]
                val beforeAlloc = bean?.currentThreadAllocatedBytes ?: 0L
                val start = System.nanoTime()
                val result = model.index.rank(case.query)
                val nanos = System.nanoTime() - start
                val bytes = (bean?.currentThreadAllocatedBytes ?: 0L) - beforeAlloc
                series[slot].add(i, case, result, nanos, bytes)
            }
        }
        for (measurements in series) {
            val sample = measurements.durations.copyOfRange(round * roundSize, (round + 1) * roundSize)
            sample.sort()
            measurements.roundP99 += percentile(sample, .99)
        }
    }
    for ((slot, model) in models.withIndex())
        println("09D1 benchmark $language ${model.label} ${series[slot].render(bean != null)}")

    for ((label, profile) in comparisons) {
        val baseHeap = memory()
        val copies = List(8) { baselineModel(pack, profile) }
        val retained = ((memory() - baseHeap) / copies.size).coerceAtLeast(0)
        Reference.reachabilityFence(copies)
        println("09D1 memory $language $label indexed_heap_estimate=$retained shared_pack_bytes=${pack.byteSize}")
    }
    Reference.reachabilityFence(models)
}

private fun evaluate09D1(root: File) {
    val choices = root.resolve("calibrated-09d1.txt").readLines()
    check(choices.take(3) == listOf(CAL_09D1) + fingerprint(root) && choices.size == 5)
    val calibration = probes(File("data/correction-09d1-calibration.tsv"), CAL_09D1)
    val evaluation = probes(File("data/correction-09d1-evaluation.tsv"), EVAL_09D1)
    val trainWords = calibration.flatMap { listOf(it.target, it.override) }.filter(String::isNotEmpty).map(::languageKey).toSet()
    check(evaluation.none { languageKey(it.target) in trainWords || languageKey(it.override) in trainWords })
    for (language in InputLanguage.entries) {
        val pack = root.pack(language, "tatoeba")
        val traces = cases(evaluation.filter { it.language == language })
        val selected = choices[3 + language.ordinal]
        println("09D1 selected $language $selected")
        val comparisons = mapOf("09a" to "09a", "09c" to "09c", "09d" to "09d", "09d1" to selected)
        for ((label, model) in comparisons) assess(pack, model, traces, label)
        compareHistorical(pack, language, selected)
        adaptability(pack, selected, traces)
        for (nodes in listOf(2_000, 6_000, 12_000)) {
            val model = baselineModel(pack, selected, budget = CorrectionBudget(maxNodes = nodes))
            val score = Counts()
            for (trace in traces) {
                val case = query(trace, selected)
                score.add(case, model, model.rank(case.query), replay = false)
            }
            println("09D1 budget $language nodes=$nodes $score")
        }
        benchmark09D1(pack, language, traces, comparisons)
    }
}

private fun compareHistorical(pack: LanguagePack, language: InputLanguage, selected: String) {
    val baseline = baselineModel(pack, "09d")
    val current = baselineModel(pack, selected)
    val historical = probes(File("data/model-evaluation.tsv"), EVALUATION_SHA).filter { it.language == language }
        .flatMapIndexed { index, probe -> samples(probe, index) }
    val result = Counts()
    for (trial in historical) {
        val after = current.rank(trial.query)
        val before = baseline.rank(trial.query)
        val trace = Trace(language, trial.target, trial.query.previous, trial.slice)
        val case = QueryCase(trace, trial.query)
        result.add(case, current, after, replay = true)
        if (before.automatic != null && languageKey(before.automatic) != case.target)
            println("09D1 historical_replay $language raw=${case.raw} intended=${case.target} " +
                "09d=${before.automatic} 09d1=${after.automatic ?: "keep"}")
    }
    println("09D1 historical_total $language $result")
}

fun run09D1(command: String, root: File) {
    when (command) {
        "diagnose-09d" -> diagnose09D(root)
        "calibrate-09d1" -> calibrate09D1(root)
        "evaluate-09d1" -> evaluate09D1(root)
        else -> error("Unknown correction experiment")
    }
}
