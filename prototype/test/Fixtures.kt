package lab

import java.io.File

fun file(language: Language) = File("data/${language.tag}.txt")
fun load(language: Language) = file(language).bufferedReader().use { Lexicon(it) }
fun grid(language: Language) = Layout(language, 1080.0, 480.0, 12.0)
fun Layout.taps(word: String) = word.map { Tap(keys.getValue(it).center) }
fun Composition.type(layout: Layout, word: String) = layout.taps(word).forEach { tap(it) }

// Disjoint word lists fixed before running evaluation. Only calibration selects sigma.
val calibration = mapOf(Language.EN to "hello paper river green", Language.RU to "привет река набор ручка")
val evaluation = mapOf(
    Language.EN to "light right night might sound round found house mouse read road tree free stone phone quiet quick chair water apple cloud smile music bread book look cook pool test best rest keyboard",
    Language.RU to "точка дочка ночка почка бочка кошка ложка мошка книга книги книгу книгой книжка слово слова слову город голод холод голос колос замок песок свет цвет снег небо лето время вода вход выход"
)

enum class ErrorKind { EXACT, BOUNDARY, OFFSET, NEIGHBOR, SWAP, MISSING }

fun Layout.sample(word: String, kind: ErrorKind, seed: Int): List<Tap> {
    val points = taps(word).toMutableList()
    val pos = seed % (word.length - 1)
    fun shift(i: Int, fraction: Double) {
        val key = keys.getValue(word[i])
        val p = key.center
        val dx = key.width * fraction
        val x = if (hit(Point(p.x + dx, p.y)) != null) p.x + dx else p.x - dx
        points[i] = Tap(Point(x, p.y))
    }
    when (kind) {
        ErrorKind.EXACT -> Unit
        ErrorKind.BOUNDARY -> shift(pos, if (seed % 2 == 0) .53 else -.53)
        ErrorKind.OFFSET -> points.indices.forEach { shift(it, .32) }
        ErrorKind.NEIGHBOR -> shift(pos, if (seed % 2 == 0) 1.0 else -1.0)
        ErrorKind.SWAP -> {
            val j = (0 until word.lastIndex).map { (it + pos) % word.lastIndex }.first { word[it] != word[it + 1] }
            points[j] = points[j + 1].also { points[j + 1] = points[j] }
        }
        ErrorKind.MISSING -> points.removeAt(pos)
    }
    return points
}

fun evaluate() {
    val decoders = Language.entries.associateWith { Decoder(load(it)) }
    fun measure(words: Map<Language, String>, sigma: Double, report: Boolean): Int {
        var top = 0
        for ((language, list) in words) {
            val layout = grid(language)
            val decoder = decoders.getValue(language)
            for (kind in ErrorKind.entries) {
                val counts = IntArray(7)
                for ((i, target) in list.split(' ').withIndex()) {
                    check(decoder.lexicon.find(target) != null)
                    val taps = layout.sample(target, kind, i)
                    val input = taps.map { layout.observe(it, sigma) }
                    val raw = input.joinToString("") { it.nearest.toString() }
                    fun rank(spatial: Boolean) = decoder.rank(decoder.generate(input, spatial)).map { it.text }
                    val edit = rank(false)
                    val spatial = rank(true)
                    if (raw == target) counts[0]++
                    if (edit.firstOrNull() == target) counts[1]++
                    if (spatial.firstOrNull() == target) counts[2]++
                    if (target in spatial.take(3)) counts[3]++
                    if (target in spatial.take(5)) counts[4]++
                    if (report) {
                        val state = Composition(layout, decoder, PersonalWords())
                        taps.forEach { state.tap(it) }
                        if (state.space().text == "$target ") counts[5]++
                    }
                    counts[6]++
                }
                top += counts[2]
                if (report) println("$language $kind A B C C3 C5 AUTO N = ${counts.joinToString(" ")}")
            }
        }
        return top
    }
    for (language in Language.entries)
        check(calibration.getValue(language).split(' ').intersect(evaluation.getValue(language).split(' ').toSet()).isEmpty())
    val scores = listOf(.30, .23, .38).associateWith { measure(calibration, it, false) }
    val sigma = scores.maxBy { it.value }.key
    println("calibration=$scores selected=$sigma")
    check(sigma == Model().sigma) { "Update default sigma from calibration before evaluation" }
    measure(evaluation, sigma, true)
}
