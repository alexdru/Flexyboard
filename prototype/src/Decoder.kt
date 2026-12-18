package lab

import java.io.Reader
import kotlin.math.abs
import kotlin.math.ln

data class Entry(val word: String, val weight: Int, val next: String? = null)

class Lexicon(reader: Reader) {
    val entries = reader.readLines().map { line ->
        val fields = line.split(' ')
        require(fields.size in 2..3 && fields[0].length in 1..64 && fields[0].all(Char::isLetter))
        Entry(fields[0], fields[1].toInt().also { require(it > 0) }, fields.getOrNull(2))
    }.sortedBy { it.word }

    init {
        require(entries.isNotEmpty() && entries.zipWithNext().none { it.first.word == it.second.word })
        require(entries.all { it.next == null || find(it.next) != null })
    }
    fun find(word: String) = entries.getOrNull(entries.binarySearchBy(word) { it.word })
    fun prefix(start: String, limit: Int = 5): List<Entry> {
        val index = entries.binarySearchBy(start) { it.word }
        return entries.listIterator(if (index < 0) index.inv() else index).asSequence()
            .takeWhile { it.word.startsWith(start) }.sortedByDescending { it.weight }.take(limit).toList()
    }
}

// Costs are dimensionless. Edit-only uses the same prior and candidate limit.
data class Model(val sigma: Double = .30, val spatial: Double = .16, val frequency: Double = .13,
                 val context: Double = .22, val margin: Double = .18, val ceiling: Double = 1.2)
data class Match(val entry: Entry, val distance: Double)
data class Choice(val text: String, val cost: Double)

class Decoder(val lexicon: Lexicon, val model: Model = Model()) {
    // Optimal string alignment with touch-dependent substitution, using three rolling rows.
    private fun distance(input: List<Observation>, word: String, spatial: Boolean): Double {
        var older = DoubleArray(word.length + 1)
        var last = DoubleArray(word.length + 1) { it.toDouble() }
        var row = DoubleArray(word.length + 1)
        for ((i, event) in input.withIndex()) {
            row[0] = i + 1.0
            for ((j, c) in word.withIndex()) {
                val sub = when {
                    event.nearest == c -> 0.0
                    !spatial -> 1.0
                    else -> (.12 + model.spatial * event.penalty(c)).coerceIn(.12, 1.0)
                }
                var cost = minOf(last[j] + sub, last[j + 1] + 1, row[j] + 1)
                if (i > 0 && j > 0 && event.nearest == word[j - 1] && input[i - 1].nearest == c)
                    cost = minOf(cost, older[j - 1] + 1)
                row[j + 1] = cost
            }
            val temp = older
            older = last
            last = row
            row = temp
        }
        return last.last()
    }

    fun generate(input: List<Observation>, spatial: Boolean = true): List<Match> {
        require(input.size in 1..64)
        return lexicon.entries.mapNotNull {
            if (abs(it.word.length - input.size) > 2) return@mapNotNull null
            val cost = distance(input, it.word, spatial)
            if (cost <= 2.0) Match(it, cost) else null
        }
    }

    fun rank(matches: List<Match>, previous: String? = null): List<Choice> {
        val predicted = previous?.let { lexicon.find(it)?.next }
        return matches.map { (entry, distance) ->
            val bonus = if (entry.word == predicted) model.context else 0.0
            Choice(entry.word, distance - model.frequency * ln(entry.weight / 100.0) - bonus)
        }.sortedWith(compareBy(Choice::cost, Choice::text))
    }
}
