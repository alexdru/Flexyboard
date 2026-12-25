package flexyboard.engine

import java.nio.charset.StandardCharsets.UTF_8
import java.util.Locale
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min

enum class ContextOrder { UNIGRAM, BIGRAM, TRIGRAM }
enum class CorrectionSignal { EDIT_ONLY, SPATIAL_09A, COMBINED }

data class CorrectionBudget(
    val maxNodes: Int = 6_000,
    val maxNanos: Long = 30_000_000,
    val maxWordScalars: Int = 40,
    val maxAlternatives: Int = 8,
) {
    init {
        require(maxNodes in 1..100_000 && maxNanos > 0)
        require(maxWordScalars in 4..64 && maxAlternatives in 1..32)
    }
}

data class CorrectionPolicy(
    val spatialCeiling: Double = .54,
    val spatialMargin: Double = .14,
    val centeredCeiling: Double = .88,
    val centeredMargin: Double = .42,
    val centeredMinimumProbability: Double = .00012,
) {
    init {
        require(listOf(spatialCeiling, spatialMargin, centeredCeiling, centeredMargin,
            centeredMinimumProbability).all { it.isFinite() && it >= 0 })
    }
}

/** Independent operating points. Null keeps the 09C experiment reproducible. */
data class CorrectionProfile(
    val policy: CorrectionPolicy,
    val priorWeight: Double,
    val searchRadius: Double,
    val structuralCosts: Boolean = true,
    val bandedSearch: Boolean = false,
    val evidence: CorrectionEvidence? = null,
    val guardAmbiguity: Boolean = false,
) {
    init {
        require(priorWeight in 0.0..0.10 && searchRadius in 1.0..1.8)
    }

    companion object {
        val GEOMETRY = CorrectionProfile(CorrectionPolicy(.60, .12, .91, .39, .00010), .052, 1.54)
        val STRUCTURAL = CorrectionProfile(CorrectionPolicy(.62, .12, 1.02, .38, .000085), .055, 1.62)
        val RARE_FORMS = CorrectionProfile(CorrectionPolicy(.61, .12, .95, .37, .000070), .047, 1.46)
        val FOCUSED = CorrectionProfile(CorrectionPolicy(.57, .13, 1.02, .38, .000085), .055, 1.30)
        val BANDED = FOCUSED.copy(bandedSearch = true)
        val SAFER = BANDED.copy(guardAmbiguity = true)
        val GUARDED = FOCUSED.copy(policy = CorrectionPolicy(.57, .13, 1.0, .38, .000075),
            priorWeight = .056, searchRadius = 1.43, bandedSearch = true, evidence = CorrectionEvidence.GUARDED,
            guardAmbiguity = true)
        val BALANCED = GUARDED.copy(policy = CorrectionPolicy(.59, .13, 1.01, .38, .000068),
            priorWeight = .061, searchRadius = 1.45, evidence = CorrectionEvidence.BALANCED)
        val CONTEXTUAL = BALANCED.copy(policy = CorrectionPolicy(.61, .13, 1.02, .38, .000060),
            priorWeight = .064, searchRadius = 1.49, evidence = CorrectionEvidence.CONTEXTUAL)
        val COMPACT = CONTEXTUAL.copy(searchRadius = 1.24)
        val COMPACT_GUARDED = GUARDED.copy(searchRadius = 1.20)
    }
}

enum class CorrectionEvidence(val singleMargin: Double, val strongMargin: Double, val compoundMargin: Double) {
    GUARDED(.36, .24, .45),
    BALANCED(.31, .19, .40),
    CONTEXTUAL(.28, .17, .36),
}

data class RankedCorrection(val spelling: String, val editCost: Double, val cost: Double)
data class CorrectionResult(
    val ranked: List<RankedCorrection>,
    val automatic: String?,
    val visited: Int,
    val budgetExhausted: Boolean,
    val examined: Int = 0,
    val activeLimited: Boolean = false,
)

/** Use explicitly in an independent session. Dictionaries and n-gram data never leave the process. */
class IndexedLanguageModel(
    packs: Collection<LanguagePack>,
    private val contextOrder: ContextOrder = ContextOrder.TRIGRAM,
    private val signal: CorrectionSignal = CorrectionSignal.COMBINED,
    private val budget: CorrectionBudget = CorrectionBudget(),
    private val correction: CorrectionPolicy = CorrectionPolicy(),
    private val nanoTime: () -> Long = System::nanoTime,
    private val profiles: Map<InputLanguage, CorrectionProfile> = emptyMap(),
) : LanguageModel, StaticLexicon, PersonalCandidateModel {
    private val languages = packs.associate { it.tag to LanguageIndex(it) }

    init { require(languages.size == packs.size) { "Duplicate language pack" } }

    override val lexicon: StaticLexicon get() = this

    override fun contains(language: InputLanguage, spelling: String): Boolean =
        languages[language.tag]?.words?.find(languageKey(spelling))?.let { it >= 0 } == true

    override fun complete(language: InputLanguage, prefix: String, limit: Int): List<String> {
        val index = languages[language.tag] ?: return emptyList()
        if (limit <= 0 || prefix.isEmpty() || prefix.length > 64) return emptyList()
        return index.complete(languageKey(prefix), limit.coerceAtMost(32)).map { matchCase(it, prefix) }
    }

    override fun boundary(query: WordQuery): WordCandidates = rank(query).let {
        WordCandidates(it.ranked.map(RankedCorrection::spelling), it.automatic)
    }

    override fun boundary(query: WordQuery, personal: PersonalLexicon): WordCandidates {
        val result = rank(query)
        val raw = languageKey(query.raw)
        val ranked = result.ranked
        if (raw.isEmpty() || raw.length > 64) return WordCandidates(ranked.map(RankedCorrection::spelling), result.automatic)
        // The user supplied these spellings. Keep suggestions explicit and bounded.
        val personalVariants = personal.complete(query.language, raw, budget.maxAlternatives)
        val contextual = personal.predict(query.language, query.previous, budget.maxAlternatives)
            .map(::languageKey).toSet()
        val alternatives = ranked.sortedBy {
            val uses = personal.frequency(query.language, it.spelling)
            val context = if (languageKey(it.spelling) in contextual) .10 else 0.0
            it.cost - (.035 * ln(1.0 + uses)).coerceAtMost(.15) - context
        }.map(RankedCorrection::spelling)
        return WordCandidates(
            alternatives = (personalVariants + alternatives).distinctBy(::languageKey).take(budget.maxAlternatives),
            automatic = result.automatic?.takeUnless { personal.contains(query.language, query.raw) },
        )
    }

    override fun next(language: InputLanguage, previous: List<String>, limit: Int): List<String> {
        val index = languages[language.tag] ?: return emptyList()
        if (limit <= 0) return emptyList()
        val context = index.context(previous, contextOrder)
        return context.candidates().sortedWith(compareByDescending<Int>(context::probability).thenBy { it })
            .take(limit.coerceAtMost(32)).map(index.words::spelling)
    }

    fun rank(query: WordQuery): CorrectionResult {
        val index = languages[query.language.tag] ?: return CorrectionResult(emptyList(), null, 0, false)
        val raw = languageKey(query.raw)
        val symbols = raw.codePoints().toArray()
        if (symbols.isEmpty() || symbols.size > budget.maxWordScalars || !isWord(raw))
            return CorrectionResult(emptyList(), null, 0, false)

        val before = nanoTime()
        val context = index.context(query.previous, contextOrder)
        val profile = profiles[query.language].takeIf { signal == CorrectionSignal.COMBINED }
        val edits = EditCosts(raw, query, symbols, signal, profile?.structuralCosts == true, profile?.evidence != null)
        val search = RadixSearch(edits, budget, before, nanoTime, profile?.searchRadius ?: 1.8,
            profile != null, profile?.bandedSearch == true) { id, cost ->
            cost - priorBonus(context.probability(id), index.priorFloor, profile)
        }
        // Prefer searching frequent forms. The full range also allows rare and unweighted forms.
        val activeLimit = budget.maxNodes * 2 / 3
        if (index.active.size > 0) search.walk(index.active, activeLimit)
        val activeLimited = index.active.size > 0 && search.visited >= activeLimit
        if (!search.hasPlausibleSet()) search.walk(index.full, budget.maxNodes)
        val literal = index.words.find(raw)
        val matches = search.results().let { results ->
            if (literal >= 0 && profile != null) {
                listOf(ScoredWord(literal, 0.0, -priorBonus(context.probability(literal), index.priorFloor, profile))) +
                    results.filterNot { it.id == literal }.take(budget.maxAlternatives - 1)
            } else results
        }
        val ranked = matches.map { match ->
            RankedCorrection(matchCase(index.words.spelling(match.id), query.raw), match.edit, match.cost)
        }
        val best = matches.firstOrNull()
        val automatic = best?.takeIf {
            !search.exhausted && literal < 0 && (profile == null || singleScript(symbols))
        }?.let {
            val evidence = profile?.evidence
            val runner = matches.getOrNull(1)
            val policy = profile?.policy ?: correction
            val allowed = if (evidence == null)
                permitsCorrection(query.raw, best, runner, context.probability(best.id), index.priorFloor, policy)
            else !activeLimited && permitsWithEvidence(query, raw, index.words.spelling(best.id), best, runner,
                context, evidence, policy)
            val ambiguous = allowed && profile?.guardAmbiguity == true &&
                insufficientEvidence(query, raw, index.words, matches, context, index.priorFloor, policy)
            ranked.first().spelling.takeIf { allowed && !ambiguous }
        }
        return CorrectionResult(ranked, automatic, search.visited, search.exhausted, search.examined, activeLimited)
    }

    private fun singleScript(symbols: IntArray): Boolean {
        var script: Character.UnicodeScript? = null
        for (symbol in symbols) {
            if (!Character.isLetter(symbol)) continue
            val current = Character.UnicodeScript.of(symbol)
            if (script != null && script != current) return false
            script = current
        }
        return true
    }

    private fun insufficientEvidence(query: WordQuery, raw: String, words: PackedWords, matches: List<ScoredWord>,
                                     context: Prior, floor: Double, policy: CorrectionPolicy): Boolean {
        val best = matches.first()
        val target = words.spelling(best.id)
        val probability = context.probability(best.id)
        val attested = context.attested(best.id)
        if (probability <= floor || target.length < 4 && !attested) return true
        if (attested) return false
        if (query.observations.isEmpty() && raw.length == target.length + 1 &&
            raw.startsWith(target) && raw.last() == raw[raw.lastIndex - 1]) return true
        // A sparse prior and a credible neighboring inflection make a missing-letter correction ambiguous.
        return probability < policy.centeredMinimumProbability && matches.asSequence().drop(1).any { alternative ->
            alternative.edit <= 1.24 && context.probability(alternative.id) >= 4 * probability &&
                words.spelling(alternative.id).let { spelling ->
                    abs(spelling.length - target.length) == 1 && editShape(target, spelling) != EditShape.COMPOUND
                }
        }
    }

    private fun permitsWithEvidence(query: WordQuery, raw: String, target: String, best: ScoredWord,
                                    runner: ScoredWord?, context: Prior, evidence: CorrectionEvidence,
                                    policy: CorrectionPolicy): Boolean {
        if (raw.length < 4 || raw.any(Char::isDigit) || query.raw.first().isUpperCase()) return false
        val confidence = min(runner?.cost ?: Double.POSITIVE_INFINITY, .85) - best.cost
        val probability = context.probability(best.id)
        val attested = context.attested(best.id)
        return when (editShape(raw, target)) {
            EditShape.SUBSTITUTION -> when {
                best.edit <= policy.spatialCeiling -> confidence >= policy.spatialMargin
                best.edit < 1.0 -> raw.length >= 5 && confidence >=
                    (if (attested) evidence.strongMargin else evidence.singleMargin) &&
                    probability >= policy.centeredMinimumProbability
                else -> attested && raw.length >= 6 && confidence >= evidence.singleMargin
            }
            EditShape.SWAP, EditShape.REPEAT, EditShape.MISSING, EditShape.EXTRA ->
                best.edit <= policy.centeredCeiling && confidence >=
                    (if (attested || raw.length >= 7 && query.observations.isNotEmpty())
                        evidence.strongMargin else evidence.singleMargin) &&
                    probability >= policy.centeredMinimumProbability
            EditShape.COMPOUND ->
                raw.length >= 5 && query.observations.isNotEmpty() &&
                    (best.edit <= .54 && confidence >= evidence.strongMargin ||
                        attested && best.edit <= 1.18 && confidence >= evidence.compoundMargin)
        }
    }

    private fun priorBonus(probability: Double, floor: Double, profile: CorrectionProfile?): Double =
        (ln(probability / floor).coerceIn(0.0, 12.0)) *
            (profile?.priorWeight ?: if (signal == CorrectionSignal.COMBINED) .065 else .045)

    private fun permitsCorrection(raw: String, best: ScoredWord, runnerUp: ScoredWord?,
                                  probability: Double, floor: Double, correction: CorrectionPolicy): Boolean {
        if (raw.length < 4 || raw.any(Char::isDigit)) return false
        if (signal != CorrectionSignal.COMBINED)
            return best.edit <= 1.2 && (runnerUp?.cost ?: Double.POSITIVE_INFINITY) - best.cost >= .18
        if (raw.first().isUpperCase()) return false
        // A missing second match still has to beat the score of keeping the unknown literal.
        val confidence = min(runnerUp?.cost ?: Double.POSITIVE_INFINITY, .85) - best.cost
        val boundary = best.edit <= correction.spatialCeiling && confidence >= correction.spatialMargin &&
            probability > floor
        val centered = best.edit <= correction.centeredCeiling && confidence >= correction.centeredMargin &&
            probability >= correction.centeredMinimumProbability
        return boundary || centered
    }
}

internal enum class EditShape { SUBSTITUTION, SWAP, REPEAT, MISSING, EXTRA, COMPOUND }

internal fun editShape(raw: String, target: String): EditShape {
    val common = minOf(raw.length, target.length)
    var first = 0
    while (first < common && raw[first] == target[first]) first++
    if (raw.length == target.length && first < common) {
        if (raw.regionMatches(first + 1, target, first + 1, common - first - 1)) return EditShape.SUBSTITUTION
        if (first + 1 < common && raw[first] == target[first + 1] && raw[first + 1] == target[first] &&
            raw.regionMatches(first + 2, target, first + 2, common - first - 2)) return EditShape.SWAP
    }
    val longer = if (raw.length > target.length) raw else target
    val shorter = if (raw.length > target.length) target else raw
    if (longer.length - shorter.length == 1 &&
        longer.regionMatches(first + 1, shorter, first, shorter.length - first)) {
        if (longer.getOrNull(first - 1) == longer[first] || longer.getOrNull(first + 1) == longer[first])
            return EditShape.REPEAT
        return if (raw.length < target.length) EditShape.MISSING else EditShape.EXTRA
    }
    return EditShape.COMPOUND
}

private fun matchCase(word: String, raw: String): String = when {
    raw.length > 1 && raw.any(Char::isLetter) && raw == raw.uppercase(Locale.ROOT) -> word.uppercase(Locale.ROOT)
    raw.firstOrNull()?.isUpperCase() == true -> word.replaceFirstChar { it.titlecase(Locale.ROOT) }
    else -> word
}

private class LanguageIndex(private val pack: LanguagePack) {
    val words = pack.words
    val full = WordTable(words)
    private val frequent: IntArray
    private val activeIds: IntArray
    private val activeCounts: IntArray

    init {
        val ranked = (0 until pack.unigrams.size).sortedWith(
            compareByDescending<Int>(pack.unigrams::count).thenBy(pack.unigrams::word),
        )
        frequent = ranked.take(48).map(pack.unigrams::word).toIntArray()
        activeIds = ranked.take(85_000).map(pack.unigrams::word).toIntArray().apply { sort() }
        activeCounts = IntArray(activeIds.size) { pack.unigrams.unigramCount(activeIds[it]) }
    }
    val active = WordTable(words, activeIds)
    private val denominator = (0 until pack.unigrams.size).sumOf { pack.unigrams.count(it).toLong() } +
        .05 * words.size
    val priorFloor = .05 / denominator

    fun complete(prefix: String, limit: Int): List<String> {
        val key = prefix.toByteArray(UTF_8)
        val start = words.lower(key)
        val end = words.lower(key + 0xff.toByte())
        fun firstHot(id: Int) = activeIds.binarySearch(id).let { if (it >= 0) it else -it - 1 }
        val activeStart = firstHot(start)
        val activeEnd = min(firstHot(end), activeStart + 4096)
        val ordering = compareByDescending<Int> { activeCounts[it] }.thenBy { activeIds[it] }
        val best = PriorityQueue(ordering.reversed())
        for (index in activeStart until activeEnd) {
            if (best.size < limit) best.add(index)
            else if (ordering.compare(index, best.peek()) < 0) {
                best.remove()
                best.add(index)
            }
        }
        val sorted = best.sortedWith(ordering).mapTo(mutableListOf()) { activeIds[it] }
        for (id in start until min(end, start + limit)) {
            if (sorted.size == limit) break
            if (id !in sorted) sorted += id
        }
        return sorted.map(words::spelling)
    }

    fun context(previous: List<String>, order: ContextOrder): Prior {
        val last = previous.lastOrNull()?.takeIf { it.length <= 64 }?.let { words.find(languageKey(it)) } ?: -1
        val older = previous.getOrNull(previous.size - 2)?.takeIf { it.length <= 64 }
            ?.let { words.find(languageKey(it)) } ?: -1
        val bigram = if (last >= 0 && order != ContextOrder.UNIGRAM)
            distribution(pack.bigrams, pack.bigrams.range(last)) else Distribution.EMPTY
        val trigram = if (older >= 0 && last >= 0 && order == ContextOrder.TRIGRAM)
            distribution(pack.trigrams, pack.trigrams.range(older, last)) else Distribution.EMPTY
        return Prior({ (pack.unigrams.unigramCount(it) + .05) / denominator }, frequent, bigram, trigram)
    }

    private fun distribution(table: CountTable, range: IntRange): Distribution {
        val counts = range.asSequence().take(128).associate { table.word(it) to table.count(it) }
        return Distribution(counts, counts.values.sumOf(Int::toLong))
    }
}

private data class Distribution(val counts: Map<Int, Int>, val total: Long) {
    fun interpolate(word: Int, backoff: Double, priorMass: Double): Double {
        if (total == 0L) return backoff
        val lambda = .88 * total / (total + priorMass)
        return lambda * (counts[word] ?: 0) / total + (1 - lambda) * backoff
    }

    companion object { val EMPTY = Distribution(emptyMap(), 0) }
}

private class Prior(
    private val unigram: (Int) -> Double,
    private val frequent: IntArray,
    private val bigram: Distribution,
    private val trigram: Distribution,
) {
    fun probability(word: Int) =
        trigram.interpolate(word, bigram.interpolate(word, unigram(word), 20.0), 12.0)

    fun attested(word: Int): Boolean = (trigram.counts[word] ?: 0) >= 2 || (bigram.counts[word] ?: 0) >= 2

    fun candidates(): Set<Int> = frequent.toSet() + bigram.counts.keys + trigram.counts.keys
}

private class EditCosts(
    raw: String,
    query: WordQuery,
    val symbols: IntArray,
    private val signal: CorrectionSignal,
    private val structural: Boolean,
    private val refined: Boolean,
) {
    val transpose = if (structural) .65 else if (signal == CorrectionSignal.COMBINED) .74 else 1.0
    val insert = if (structural) .77 else if (signal == CorrectionSignal.COMBINED) .84 else 1.0
    val minimumGap = if (refined) .53 else if (structural) .57 else if (signal == CorrectionSignal.COMBINED) .66 else 1.0
    fun insertAfter(parent: Int, scalar: Int) = if (refined && parent == scalar) .53 else insert

    private val alignment = query.raw.length == raw.length &&
        query.raw.codePointCount(0, query.raw.length) == symbols.size
    private val touch = if (signal == CorrectionSignal.EDIT_ONLY || !alignment) emptyMap() else
        query.observations.asSequence().filter {
            it.offset in query.raw.indices && !Character.isLowSurrogate(query.raw[it.offset])
        }.associate { it.offset to it.observation }
    private val substitutionCosts = Array(symbols.size) { index ->
        val offset = raw.offsetByCodePoints(0, index)
        val observation = touch[offset]?.takeIf { languageKey(it.raw).codePoints().toArray()
            .contentEquals(intArrayOf(symbols[index])) }
        val probabilities = observation?.weights?.entries?.mapNotNull { (char, weight) ->
            val lower = languageKey(char)
            if (lower.codePointCount(0, lower.length) == 1 && weight.isFinite() && weight > 0)
                lower.codePointAt(0) to weight else null
        }?.toMap().orEmpty()
        val literal = probabilities[symbols[index]]
        if (literal == null) SubstitutionCosts.EMPTY else SubstitutionCosts(probabilities.mapValues { (_, probability) ->
            val gap = ln(literal / probability).coerceAtLeast(if (refined) -.5 else 0.0)
            when (signal) {
                CorrectionSignal.COMBINED -> if (refined) (.17 + .28 * gap).coerceIn(.12, 1.0)
                    else if (structural) (.19 + .29 * gap).coerceAtMost(1.0)
                    else (.22 + .32 * gap).coerceAtMost(1.0)
                CorrectionSignal.SPATIAL_09A -> (.12 + .16 * gap).coerceAtMost(1.0)
                CorrectionSignal.EDIT_ONLY -> 1.0
            }
        })
    }

    fun delete(index: Int): Double = if (signal == CorrectionSignal.COMBINED &&
        index > 0 && symbols[index - 1] == symbols[index]) {
        if (structural) .57 else .66
    } else insert

    fun substitute(index: Int, candidate: Int): Double {
        if (candidate == symbols[index]) return 0.0
        return substitutionCosts[index].get(candidate)
    }
}

private class SubstitutionCosts(costs: Map<Int, Double>) {
    private val symbols = costs.keys.toIntArray()
    private val values = costs.values.toDoubleArray()

    fun get(symbol: Int): Double {
        for (index in symbols.indices) if (symbols[index] == symbol) return values[index]
        return 1.0
    }

    companion object {
        val EMPTY = SubstitutionCosts(emptyMap())
    }
}

private data class ScoredWord(val id: Int, val edit: Double, val cost: Double)

/** Traverse a trie implicitly by slicing the sorted UTF-8 pool at common-prefix boundaries. */
private class RadixSearch(
    private val edits: EditCosts,
    private val budget: CorrectionBudget,
    private val start: Long,
    private val clock: () -> Long,
    private val radius: Double,
    private val pruneTranspositions: Boolean,
    banded: Boolean,
    private val rank: (Int, Double) -> Double,
) {
    private val columns = edits.symbols.size + 1
    // Any alignment crossing this band has spent more than the radius on insertions or deletions alone.
    private val band = if (banded) (radius / edits.minimumGap).toInt() else budget.maxWordScalars
    private val maxDepth = minOf(budget.maxWordScalars, edits.symbols.size + band)
    private val rows = Array(maxDepth + 1) { DoubleArray(columns) }
    private val rowMinima = DoubleArray(rows.size)
    private val ordering = compareBy(ScoredWord::cost, ScoredWord::id)
    private val top = PriorityQueue(ordering.reversed())
    private var passLimit = 0

    var visited = 0
        private set
    var examined = 0
        private set
    var exhausted = false
        private set

    init {
        for (col in 1 until columns) rows[0][col] = rows[0][col - 1] + edits.delete(col - 1)
    }

    fun walk(table: WordTable, limit: Int) {
        passLimit = limit
        descend(table, 0, table.size, 0, 0, -1)
        if (visited >= budget.maxNodes) exhausted = true
    }

    fun hasPlausibleSet(): Boolean = top.size >= minOf(budget.maxAlternatives, 5) ||
        top.any { it.edit < .55 }

    fun results() = top.sortedWith(ordering)

    private fun offer(id: Int, edit: Double) {
        examined++
        if (edit > radius || top.any { it.id == id }) return
        val score = ScoredWord(id, edit, rank(id, edit))
        if (top.size < budget.maxAlternatives) top.add(score)
        else if (ordering.compare(score, top.peek()) < 0) {
            top.remove()
            top.add(score)
        }
    }

    private fun allowed(): Boolean {
        if (visited >= passLimit || exhausted) return false
        if (visited % 32 == 0 && clock() - start >= budget.maxNanos) {
            exhausted = true
            return false
        }
        return true
    }

    private fun descend(table: WordTable, start: Int, end: Int, bytes: Int, depth: Int, parent: Int) {
        if (start >= end || !allowed()) return
        val row = rows[depth]
        var cursor = start
        if (table.length(cursor) == bytes) {
            if (abs(depth - edits.symbols.size) <= band) offer(table.id(cursor), row.last())
            cursor++
        }
        if (depth == maxDepth || cursor == end) return
        val preferred = edits.symbols.getOrElse(depth) { -1 }
        val ahead = if (preferred >= 0) table.lowerScalar(cursor, end, bytes, preferred) else end
        val after = if (ahead < end && table.scalar(ahead, bytes) == preferred)
            table.lowerScalar(ahead + 1, end, bytes, preferred + 1) else ahead
        if (after > ahead) branch(table, ahead, after, bytes, depth, parent, preferred)
        siblings(table, cursor, ahead, bytes, depth, parent)
        siblings(table, after, end, bytes, depth, parent)
    }

    private fun siblings(table: WordTable, from: Int, end: Int, bytes: Int, depth: Int, parent: Int) {
        var index = from
        while (index < end && allowed()) {
            val scalar = table.scalar(index, bytes)
            val split = table.lowerScalar(index + 1, end, bytes, scalar + 1)
            branch(table, index, split, bytes, depth, parent, scalar)
            index = split
        }
    }

    private fun branch(table: WordTable, start: Int, end: Int, bytes: Int, depth: Int, parent: Int, scalar: Int) {
        if (!allowed()) return
        visited++
        val prior = rows[depth]
        val next = rows[depth + 1]
        val insertion = edits.insertAfter(parent, scalar)
        val length = depth + 1
        val first = maxOf(1, length - band)
        val last = minOf(columns - 1, length + band)
        next[first - 1] = if (first == 1 && length <= band) prior[0] + insertion else Double.POSITIVE_INFINITY
        if (last < columns - 1) next[last + 1] = Double.POSITIVE_INFINITY
        var best = next[first - 1]
        for (col in first..last) {
            var cost = minOf(
                prior[col] + insertion,
                next[col - 1] + edits.delete(col - 1),
                prior[col - 1] + edits.substitute(col - 1, scalar),
            )
            if (depth > 0 && col > 1 && scalar == edits.symbols[col - 2] && parent == edits.symbols[col - 1])
                cost = min(cost, rows[depth - 1][col - 2] + edits.transpose)
            next[col] = cost
            best = min(best, cost)
        }
        rowMinima[depth + 1] = best
        val canTranspose = if (best <= radius || !pruneTranspositions)
            rowMinima[depth] + edits.transpose <= radius
        else {
            val low = maxOf(2, depth - band + 2)
            val high = minOf(columns - 1, depth + band + 2)
            (low..high).any { col -> scalar == edits.symbols[col - 1] && prior[col - 2] + edits.transpose <= radius }
        }
        if (best <= radius || canTranspose) {
            descend(table, start, end, bytes + utf8Length(scalar), depth + 1, scalar)
        }
    }
}

/** Scores neighboring keys in normalized geometry and keeps the original DOWN key as the literal. */
class TrajectorySpatialModel(private val refined: Boolean = false) : SpatialModel {
    override fun observe(geometry: KeyboardGeometry, touch: TouchSample, shift: ShiftState): SpatialObservation? =
        observeAdjusted(geometry, touch, shift) { SpatialAdjustment() }

    internal fun observeAdjusted(geometry: KeyboardGeometry, touch: TouchSample, shift: ShiftState,
                                 adjustment: (Int) -> SpatialAdjustment): SpatialObservation? {
        val raw = geometry.hit(touch.down)?.spec?.takeIf { it.action == KeyAction.TYPE }?.text(shift) ?: return null
        val duration = touch.durationMs.coerceAtMost(260) / 260.0
        val drift = if (refined) .24 + .16 * duration else .16 + .28 * duration
        val adjustments = mutableMapOf<Int, SpatialAdjustment>()
        val options = geometry.keys.asSequence().filter { it.spec.action == KeyAction.TYPE }.map { key ->
            val bounds = key.bounds
            val personal = adjustments.getOrPut(bounds.top) { adjustment(bounds.top) }
            val dx = (touch.down.x - bounds.center.x) / bounds.width - personal.x
            val dy = (touch.down.y - bounds.center.y) / bounds.height - personal.y
            val vx = (touch.dx / bounds.width).coerceIn(-1.0, 1.0)
            val vy = (touch.dy / bounds.height).coerceIn(-1.0, 1.0)
            val x = dx + drift * vx
            val y = dy + drift * vy
            // A short tap provides less position evidence. Widen the inter-row likelihood slightly.
            val varianceX = (.20 + if (refined) .035 * (1 - duration) else 0.0) * personal.scaleX + .08 * abs(vx)
            val varianceY = (.16 + if (refined) .035 * (1 - duration) else 0.0) * personal.scaleY + .08 * abs(vy)
            val cost = .8 * (x * x / varianceX + y * y / varianceY) + .2 * (dx * dx + dy * dy)
            key.spec.text(shift) to cost
        }.sortedWith(compareBy<Pair<String, Double>> { it.second }.thenBy { it.first }).toList()
        val nearest = options.first().second
        val candidates = (options.take(6) + options.filter { it.first == raw })
            .associate { (symbol, cost) -> symbol to exp((nearest - cost).coerceAtLeast(-30.0)) }
        val total = candidates.values.sum()
        return SpatialObservation(raw, candidates.mapValues { it.value / total }, touch)
    }
}
