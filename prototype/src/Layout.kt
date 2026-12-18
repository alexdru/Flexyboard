package lab

import kotlin.math.exp
import kotlin.math.ln

enum class Language(val tag: String, val rows: List<String>) {
    EN("en-US", listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")),
    RU("ru-RU", listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбю"))
}

data class Point(val x: Double, val y: Double)
data class Tap(val start: Point, val end: Point = start, val millis: Long = 0) {
    init { require(millis >= 0) }
    val point = Point((start.x + end.x) / 2, (start.y + end.y) / 2)
}

data class Key(val char: Char, val center: Point, val width: Double, val height: Double) {
    val secondary = when (char) {
        'ь' -> "ъ"
        'е' -> "ё"
        else -> ""
    }
    fun distance(p: Point): Double {
        val x = (p.x - center.x) / width
        val y = (p.y - center.y) / height
        return x * x + y * y
    }
}

data class Observation(val nearest: Char, val probabilities: Map<Char, Double>) {
    fun penalty(c: Char): Double {
        if (c == nearest) return 0.0
        val relative = probabilities.getOrDefault(c, 0.0) / probabilities.getValue(nearest)
        return -ln(relative)
    }
}

// One measured letter grid, with optional cells on a secondary page.
class Layout(val language: Language, width: Double, height: Double, val padding: Double = 0.0,
             symbols: Boolean = false) {
    private val rows = if (!symbols) language.rows else listOf(
        "1234567890", "@#%&*-+()", if (language == Language.RU) "!?.,:;ъ" else "!?.,:;"
    )
    private val inner = width - padding * 2
    private val step = height / rows.size
    init { require(inner > 0 && step > 0 && padding >= 0 && width.isFinite() && height.isFinite()) }
    val keys = rows.flatMapIndexed { row, chars ->
        val w = inner / chars.length
        chars.mapIndexed { i, c -> Key(c, Point(padding + (i + .5) * w, (row + .5) * step), w, step) }
    }.associateBy { it.char }

    fun hit(p: Point): Key? {
        if (p.x < padding || p.x >= padding + inner || p.y < 0 || p.y >= step * rows.size) return null
        if (!p.x.isFinite() || !p.y.isFinite()) return null
        val row = rows[(p.y / step).toInt().coerceAtMost(rows.lastIndex)]
        return keys[row[((p.x - padding) * row.length / inner).toInt().coerceAtMost(row.lastIndex)]]
    }

    fun observe(tap: Tap, sigma: Double): Observation {
        require(sigma.isFinite() && sigma > 0)
        val nearest = requireNotNull(hit(tap.point)).char
        val weights = keys.mapValues { exp(-it.value.distance(tap.point) / (2 * sigma * sigma)) }
        val sum = weights.values.sum()
        require(sum > 0)
        return Observation(nearest, weights.mapValues { it.value / sum })
    }
}
