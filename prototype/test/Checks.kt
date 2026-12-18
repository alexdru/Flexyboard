package lab

fun main() {
    var count = 0
    fun test(name: String, run: () -> Unit) {
        try { run() } catch (e: Throwable) { throw AssertionError(name, e) }
        count++
    }
    for (language in Language.entries) {
        val layout = grid(language)
        val lexicon = load(language)
        val decoder = Decoder(lexicon)
        val personal = PersonalWords()
        val en = language == Language.EN
        val good = if (en) "hello" else "привет"
        val typo = if (en) "helol" else "првиет"
        val next = if (en) "world" else "мир"
        fun typed(word: String, policy: Policy = Policy.NORMAL, auto: Boolean = true, learn: Boolean = true) =
            Composition(layout, decoder, personal, policy, auto, learn).also { it.type(layout, word) }

        test("geometry $language") {
            for (key in layout.keys.values) check(layout.hit(key.center) == key)
            check(layout.hit(Point(11.9, 0.0)) == null && layout.hit(Point(1068.0, 0.0)) == null)
            check(layout.hit(Point(12.0, 0.0)) == layout.keys.values.first())
            check(layout.hit(Point(12.0, 480.0)) == null)
        }
        test("spatial $language") {
            val a = layout.keys.values.first()
            val b = layout.keys.values.elementAt(1)
            val dist = layout.observe(Tap(a.center, b.center, 68), .3).probabilities
            check(kotlin.math.abs(dist.values.sum() - 1) < 1e-10)
            check(dist.getValue(a.char) > .4 && dist.getValue(b.char) > .4)
        }
        test("lookup $language") {
            check(lexicon.entries.size == 50 && lexicon.find(good) != null && lexicon.find(typo) == null)
            check(lexicon.prefix(good.take(3)).any { it.word == good })
            check(lexicon.prefix("000").isEmpty())
            check(lexicon.prefix("яяя").isEmpty())
        }
        test("prefix accept $language") {
            val s = typed(good.take(3))
            val f = s.frame
            check(s.accept(f, f.alternatives.indexOf(good)).text == good)
            check(s.space().text == "$good ")
        }
        test("composing and prediction $language") {
            val s = typed(good)
            check(s.frame.text == good && s.frame.composing == good.indices)
            val f = s.space()
            check(f.prediction == next && f.cursor == good.length + 1)
            s.type(layout, next)
            check(s.frame.text == next && s.frame.prediction == null)
        }
        test("cycles $language") {
            val s = typed(typo)
            val f = s.space()
            check(f.text == "$good " && f.phase == Phase.AUTOMATIC && f.alternatives.first() == typo)
            val raw = s.cycle(f, false)
            check(raw.text == "$typo ")
            check(s.cycle(raw, true).text == "$good ")
            check(s.cycle(raw, false) === s.frame && s.frame.text == "$good ")
        }
        test("backspace $language") {
            for (undo in listOf(false, true)) {
                val s = typed(typo)
                s.space()
                val word = if (undo) typo else good
                check(s.backspace(undo).text == word && s.frame.composing == word.indices)
                check(s.backspace().text == word.dropLast(1))
            }
        }
        test("owner $language") {
            val a = typed(typo)
            val b = typed(typo)
            val stale = a.space()
            b.space()
            check(b.accept(stale, 0, true).text == "$good ")
            check(a.invalidate().text.isEmpty())
            check(a.cycle(stale, true).text.isEmpty())
            check(!personal.contains(language, typo))
        }
        test("policy $language") {
            val limited = typed(typo, Policy.SEARCH)
            check(limited.frame.composing == null && limited.space().text == "$typo ")
            check(limited.frame.alternatives.isEmpty() && limited.cycle(limited.frame, true).text == "$good ")
            val off = typed(typo, auto = false)
            check(off.space().text == "$typo ")
            val disabled = typed(typo, learn = false)
            disabled.accept(disabled.space(), 0, true)
            check(!personal.contains(language, typo))
            check(runCatching { typed(typo, Policy.PASSWORD) }.isFailure)
        }
        test("explicit and private $language") {
            val s = typed(typo)
            val original = s.cycle(s.space(), false)
            check(!personal.contains(language, typo))
            check(s.accept(original, 0, true).phase == Phase.ACCEPTED)
            check(personal.contains(language, typo))
            check(!personal.contains(if (en) Language.RU else Language.EN, typo))
            check(typed(typo).space().text == "$typo ")
            val private = typed(typo, Policy.NO_LEARNING)
            val f = private.space()
            check(f.alternatives.isEmpty() && f.prediction == null && f.text == "$good ")
            check(private.accept(f, 0, true) === f)
            check(personal.remove(language, typo) && typed(typo).space().text == "$good ")
        }
        test("known words $language") {
            for (entry in lexicon.entries) check(typed(entry.word).space().text == entry.word + " ")
        }
        test("literal continuation $language") {
            val state = typed(typo)
            state.space()
            state.backspace()
            state.tap(layout.taps(good).first())
            check(state.frame.text == good + good.first())
        }
        test("out of field $language") {
            val state = typed(good)
            val before = state.frame
            check(runCatching { state.tap(Tap(Point(0.0, 0.0))) }.isFailure)
            check(state.frame === before)
        }
        test("repeatable $language") {
            check(typed(typo).space() == typed(typo).space())
        }
    }
    test("RU hard sign") {
        val main = grid(Language.RU)
        val symbols = Layout(Language.RU, 900.0, 450.0, symbols = true)
        check('ъ' !in main.keys && main.keys.getValue('ь').secondary == "ъ")
        check(symbols.hit(symbols.keys.getValue('ъ').center)?.char == 'ъ')
    }
    test("malformed lexicons") {
        for (text in listOf("", "a 0", "a 1\na 2", "b 2 c"))
            check(runCatching { Lexicon(text.reader()) }.isFailure)
    }
    println("$count tests passed")
    evaluate()
    // Synthetic names outside the dictionary, including near-collisions. Never used for tuning.
    for ((language, names) in mapOf(Language.EN to "nello luma zorin kora roven milo greem riva",
                                  Language.RU to "миро рива зора луна мира тома ярик нико")) {
        val layout = grid(language)
        val decoder = Decoder(load(language))
        val falseCorrections = names.split(' ').count { word ->
            check(decoder.lexicon.find(word) == null)
            val s = Composition(layout, decoder, PersonalWords())
            s.type(layout, word)
            s.space().text != word + " "
        }
        println("$language synthetic OOV changed $falseCorrections/8")
    }
}
