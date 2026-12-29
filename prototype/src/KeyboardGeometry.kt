package flexyboard.engine

import kotlin.math.exp
import kotlin.math.roundToInt

enum class InputLanguage(val tag: String) { EN("en-US"), RU("ru-RU") }
enum class KeyboardPage { LETTERS, SYMBOLS, MORE_SYMBOLS, NUMERIC, EMOJI }
enum class ShiftState { OFF, ONCE, CAPS_LOCK }
enum class KeyAction { TYPE, SHIFT, SPACE, BACKSPACE, ENTER, LANGUAGE, PAGE }

data class KeySpec(
    val id: String,
    val label: String,
    val shifted: String = label,
    val secondary: List<String> = emptyList(),
    val weight: Int = 1,
    val action: KeyAction = KeyAction.TYPE,
    val targetPage: KeyboardPage? = null,
) {
    init { require(weight > 0 && id.isNotBlank() && (action == KeyAction.PAGE) == (targetPage != null)) }
    fun text(shift: ShiftState) = if (shift == ShiftState.OFF) label else shifted
}

data class KeyRow(val keys: List<KeySpec>, val heightWeight: Int = 1) {
    init { require(keys.isNotEmpty() && heightWeight > 0) }
}

data class KeyboardLayout(
    val id: String,
    val version: Int,
    val language: InputLanguage,
    val pages: Map<KeyboardPage, List<KeyRow>>,
) {
    init {
        require(id.isNotBlank() && version > 0)
        require(KeyboardPage.entries.all { page ->
            val rows = pages[page].orEmpty()
            val keys = rows.flatMap { it.keys }
            keys.isNotEmpty() && keys.map { it.id }.distinct().size == keys.size
        })
    }
}

object StandardLayouts {
    fun forLanguage(language: InputLanguage): KeyboardLayout {
        fun letters(chars: String) = chars.map { key ->
            val secondary = if (language == InputLanguage.RU) when (key) {
                'ь' -> listOf("ъ", "Ъ")
                'е' -> listOf("ё", "Ё")
                else -> emptyList()
            } else emptyList()
            KeySpec(key.toString(), key.toString(), key.uppercase(), secondary)
        }
        fun symbols(chars: String) = chars.map { KeySpec(it.toString(), it.toString()) }
        fun page(id: String, label: String, target: KeyboardPage) =
            KeySpec(id, label, action = KeyAction.PAGE, targetPage = target)
        val shift = KeySpec("shift", "⇧", weight = 2, action = KeyAction.SHIFT)
        val delete = KeySpec("delete", "⌫", weight = 2, action = KeyAction.BACKSPACE)
        val space = KeySpec("space", language.tag.substringBefore('-').uppercase(), weight = 5, action = KeyAction.SPACE)
        val enter = KeySpec("enter", "↵", weight = 2, action = KeyAction.ENTER)
        val alphabet = page("abc", "ABC", KeyboardPage.LETTERS)
        val numbers = page("symbols", "123", KeyboardPage.SYMBOLS)
        val more = page("more", "#+=", KeyboardPage.MORE_SYMBOLS)
        val emoji = page("emoji", "🙂", KeyboardPage.EMOJI)
        val switch = KeySpec("language", "🌐", action = KeyAction.LANGUAGE)
        val rows = when (language) {
            InputLanguage.EN -> listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
            InputLanguage.RU -> listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбю")
        }
        return KeyboardLayout("standard-${language.tag}", 1, language, mapOf(
            KeyboardPage.LETTERS to listOf(
                KeyRow(letters(rows[0])), KeyRow(letters(rows[1])),
                KeyRow(listOf(shift) + letters(rows[2]) + delete),
                KeyRow(listOf(numbers, switch, emoji, space, enter)),
            ),
            KeyboardPage.SYMBOLS to listOf(
                KeyRow(symbols("1234567890")), KeyRow(symbols("@#%&*-+()")),
                KeyRow(listOf(more) + symbols("!?.,:;") +
                    if (language == InputLanguage.RU) listOf(KeySpec("ъ", "ъ", secondary = listOf("Ъ")), delete)
                    else listOf(delete)),
                KeyRow(listOf(alphabet, switch, emoji, space, enter)),
            ),
            KeyboardPage.MORE_SYMBOLS to listOf(
                KeyRow(symbols("~`|•√π÷×¶∆")), KeyRow(symbols("£¢€¥^°={}")),
                KeyRow(listOf(numbers) + symbols("_\\[]<>") + delete),
                KeyRow(listOf(alphabet, switch, emoji, space, enter)),
            ),
            KeyboardPage.NUMERIC to listOf(
                KeyRow(symbols("123") + delete), KeyRow(symbols("456") + enter),
                KeyRow(symbols("789")), KeyRow(symbols("-0.,+")),
            ),
            KeyboardPage.EMOJI to listOf(
                KeyRow(listOf("😀", "🙂", "😂", "❤️", "👍").map { KeySpec(it, it) }),
                KeyRow(listOf("🎉", "🔥", "😊", "🤔", "👩‍💻").map { KeySpec(it, it) }),
                KeyRow(listOf(alphabet, numbers, space, delete, enter)),
            ),
        ))
    }
}

data class Point(val x: Double, val y: Double) {
    val finite get() = x.isFinite() && y.isFinite()
}
data class TouchSample(val down: Point, val up: Point, val durationMs: Long) {
    init { require(durationMs >= 0 && down.finite && up.finite) }
    val dx get() = up.x - down.x
    val dy get() = up.y - down.y
}

data class KeyBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val center get() = Point((left.toDouble() + right) / 2, (top.toDouble() + bottom) / 2)
    operator fun contains(point: Point) =
        point.x >= left && point.x < right && point.y >= top && point.y < bottom
}

data class KeyGeometry(val spec: KeySpec, val bounds: KeyBounds)
data class KeyboardSize(val width: Int, val height: Int, val left: Int = 0, val right: Int = 0,
                        val horizontalGap: Int = 0, val verticalGap: Int = 0) {
    init {
        require(width > 0 && height > 0 && left >= 0 && right >= 0 && left.toLong() + right < width)
        require(horizontalGap >= 0 && verticalGap >= 0)
    }
}

class KeyboardGeometry(layout: KeyboardLayout, val page: KeyboardPage, val size: KeyboardSize) {
    val language = layout.language
    val bounds = KeyBounds(size.left, 0, size.width - size.right, size.height)
    val keys: List<KeyGeometry> = buildList {
        val rows = layout.pages.getValue(page)
        val keyboardSize = this@KeyboardGeometry.size
        val heights = edges(rows.map { it.heightWeight }, bounds.height, keyboardSize.verticalGap)
        rows.forEachIndexed { rowIndex, row ->
            val widths = edges(row.keys.map { it.weight }, bounds.width, keyboardSize.horizontalGap)
            row.keys.forEachIndexed { index, spec ->
                val x = bounds.left + widths[index] + index * keyboardSize.horizontalGap
                val y = heights[rowIndex] + rowIndex * keyboardSize.verticalGap
                add(KeyGeometry(spec, KeyBounds(x, y, x + widths[index + 1] - widths[index],
                    y + heights[rowIndex + 1] - heights[rowIndex])))
            }
        }
    }

    fun hit(point: Point): KeyGeometry? = keys.firstOrNull { point in it.bounds }

    private fun edges(weights: List<Int>, length: Int, gap: Int): List<Int> {
        val usable = length - gap.toLong() * (weights.size - 1)
        require(usable >= weights.size) { "Keyboard is too small for its rows and gaps" }
        val total = weights.sumOf { it.toLong() }
        val edges = weights.runningFold(0L) { sum, weight -> sum + weight }
            .map { (it.toDouble() * usable / total).roundToInt() }
        require(edges.zipWithNext().all { (left, right) -> right > left })
        return edges
    }
}

data class SpatialObservation(val raw: String, val weights: Map<String, Double>, val touch: TouchSample)

fun interface SpatialModel {
    fun observe(geometry: KeyboardGeometry, touch: TouchSample, shift: ShiftState): SpatialObservation?
}

class DirectionalSpatialModel : SpatialModel {
    override fun observe(geometry: KeyboardGeometry, touch: TouchSample, shift: ShiftState): SpatialObservation? {
        val hit = geometry.hit(touch.down) ?: return null
        if (hit.spec.action != KeyAction.TYPE) return null
        // DOWN supplies the literal key. A bounded drift nudges alternatives on both axes.
        val drift = .2 + .25 * (touch.durationMs.coerceAtMost(250) / 250.0)
        val x = touch.down.x + touch.dx.coerceIn(-hit.bounds.width.toDouble(), hit.bounds.width.toDouble()) * drift
        val y = touch.down.y + touch.dy.coerceIn(-hit.bounds.height.toDouble(), hit.bounds.height.toDouble()) * drift
        val weights = geometry.keys.asSequence().filter { it.spec.action == KeyAction.TYPE }.map { key ->
            val dx = (x - key.bounds.center.x) / key.bounds.width
            val dy = (y - key.bounds.center.y) / key.bounds.height
            key.spec.text(shift) to exp(- (dx * dx + dy * dy) / .32)
        }.sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
            .take(6).toMap()
        val raw = hit.spec.text(shift)
        val candidates = if (raw in weights) weights else weights + (raw to 0.0)
        val total = candidates.values.sum()
        return SpatialObservation(raw, candidates.mapValues { it.value / total }, touch)
    }
}
