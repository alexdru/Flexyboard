package lab

import kotlin.math.ceil
import kotlin.system.measureNanoTime

@Volatile private var sink: Any? = null
private fun series(name: String, n: Int = 5000, warm: Int = 2000, op: (Int) -> Any?) {
    repeat(warm) { sink = op(it) }
    val times = LongArray(n) { i -> measureNanoTime { sink = op(i) } }.sortedArray()
    fun percentile(p: Double) = times[ceil(n * p).toInt() - 1]
    println("$name n=$n ns ${percentile(.5)} / ${percentile(.95)}")
}

private fun heap(): Long {
    System.gc()
    return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
}

fun main() {
    println("JVM ${System.getProperty("java.version")} ${System.getProperty("os.arch")}")
    for (lang in Language.entries) {
        val first = measureNanoTime { sink = Decoder(load(lang)) }
        println("$lang first decoder ns $first file bytes ${file(lang).length()}")
        series("reload", 200, 30) { Decoder(load(lang)) }
        val layout = grid(lang)
        val lexicon = load(lang)
        val decoder = Decoder(lexicon)
        val words = evaluation.getValue(lang).split(" ")
        val taps = words.mapIndexed { i, w -> layout.sample(w, ErrorKind.BOUNDARY, i) }
        val frames = taps.map { word -> word.map { layout.observe(it, decoder.model.sigma) } }
        val matches = frames.map { decoder.generate(it) }
        val index = lexicon.entries.associateBy { it.word }
        series("binary") { lexicon.find(words[it % words.size]) }
        series("hash") { index[words[it % words.size]] }
        series("prefix") { lexicon.prefix(words[it % words.size].take(2)) }
        series("one touch") { layout.observe(taps[it % words.size].first(), decoder.model.sigma) }
        series("generate") { decoder.generate(frames[it % words.size]) }
        series("rank") { decoder.rank(matches[it % words.size]) }
        series("space incl typing") { i ->
            val session = Composition(layout, decoder, PersonalWords())
            taps[i % words.size].forEach { session.tap(it) }
            session.space()
        }
        val start = heap()
        val copies = List(1000) { load(lang) }
        sink = copies
        val withWords = heap()
        sink = copies to copies.map { book -> book.entries.associateBy { it.word } }
        val withHash = heap()
        println("retained bytes per lexicon ~${(withWords-start)/1000} extra hash ~${(withHash-withWords)/1000}")
        sink = null
    }
}
