package flexyboard.engine

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.security.MessageDigest

internal fun fixturePack(
    tag: String,
    words: List<String>,
    counts: Map<List<String>, Int>,
): ByteArray {
    val ordered = words.distinct().sortedWith { a, b ->
        java.util.Arrays.compareUnsigned(a.toByteArray(), b.toByteArray())
    }
    val encoded = ordered.map(String::toByteArray)
    val ids = ordered.withIndex().associate { it.value to it.index }
    val body = ByteArrayOutputStream()
    DataOutputStream(body).use { out ->
        out.writeByte(tag.length)
        out.writeBytes(tag)
        out.writeInt(ordered.size)
        out.writeInt(encoded.sumOf { it.size })
        var offset = 0
        out.writeInt(offset)
        for (form in encoded) {
            offset += form.size
            out.writeInt(offset)
        }
        encoded.forEach(out::write)
        for (order in 1..3) {
            val rows = counts.entries.filter { it.key.size == order }.sortedWith { a, b ->
                for ((left, right) in a.key.zip(b.key)) {
                    val difference = ids.getValue(left).compareTo(ids.getValue(right))
                    if (difference != 0) return@sortedWith difference
                }
                0
            }
            out.writeInt(rows.size)
            for ((gram, count) in rows) {
                gram.forEach { out.writeInt(ids.getValue(it)) }
                out.writeInt(count)
            }
        }
    }
    return wrapPack(body.toByteArray())
}

private fun wrapPack(body: ByteArray): ByteArray {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { file ->
        file.writeBytes("FLM1")
        file.writeInt(body.size)
        file.write(MessageDigest.getInstance("SHA-256").digest(body))
        file.write(body)
    }
    return bytes.toByteArray()
}

private fun correction09D1Checks() {
    val en = InputLanguage.EN
    val words = listOf("later", "latter", "letter", "letters", "travel", "travels", "unrecognizable",
        "unrecognizably", "write", "written")
    val counts = mapOf(listOf("write") to 1000, listOf("letter") to 90, listOf("write", "letter") to 85,
        listOf("later") to 100, listOf("unrecognizable") to 10)
    val pack = LanguagePack.decode(fixturePack(en.tag, words, counts))
    fun with(profile: CorrectionProfile, budget: CorrectionBudget = CorrectionBudget()) =
        IndexedLanguageModel(listOf(pack), budget = budget, profiles = mapOf(en to profile), nanoTime = { 0L })
    fun query(raw: String) = WordQuery(en, raw, emptyList(), listOf("write"))

    val unbanded = with(CorrectionProfile.FOCUSED)
    val banded = with(CorrectionProfile.BANDED)
    val refined = with(CorrectionProfile.COMPACT)
    val corpus = words.flatMap { word -> word.indices.flatMap { index ->
        listOf(word.removeRange(index, index + 1), word.substring(0, index) + word[index] + word.substring(index),
            word.take(index) + "x" + word.drop(index + 1)) + listOfNotNull(
            word.takeIf { index < it.lastIndex }?.let {
                it.take(index) + it[index + 1] + it[index] + it.drop(index + 2)
            },
        )
    } }
    for (raw in corpus) {
        val slow = unbanded.rank(query(raw))
        val fast = banded.rank(query(raw))
        check(fast.ranked == slow.ranked && fast.automatic == slow.automatic)
    }

    check(editShape("latter", "letter") == EditShape.SUBSTITUTION)
    check(editShape("trvael", "travel") == EditShape.SWAP)
    check(editShape("leter", "letter") == EditShape.REPEAT)
    check(editShape("trvel", "travel") == EditShape.MISSING)
    check(editShape("travxel", "travel") == EditShape.EXTRA)
    check(editShape("letex", "letter") == EditShape.COMPOUND)
    check(refined.rank(query("leter")).ranked.first().editCost == .53)
    check(refined.rank(query("leter")).automatic == "letter")
    check(refined.rank(query("Leter")).automatic == null)
    check(refined.rank(query("later")).automatic == null)
    check(refined.rank(query("leтer")).automatic == null)
    val stopped = with(CorrectionProfile.COMPACT, CorrectionBudget(maxNodes = 1)).rank(query("leter"))
    check(stopped.automatic == null && stopped.budgetExhausted && stopped.visited <= 1)

    val personal = PersonalLearningDictionary()
    check(personal.remember(en, "leter") == DictionaryWrite.ADDED)
    check(refined.boundary(query("leter"), personal).automatic == null)
    val geometry = KeyboardGeometry(StandardLayouts.forLanguage(en), KeyboardPage.LETTERS, KeyboardSize(472, 192))
    val h = geometry.keys.single { it.spec.id == "h" }.bounds
    val tap = TouchSample(Point(h.right - .2, h.center.y), Point(h.right + 3.0, h.center.y - 5), 24)
    val fixed = checkNotNull(TrajectorySpatialModel().observe(geometry, tap, ShiftState.OFF))
    val modern = checkNotNull(TrajectorySpatialModel(refined = true).observe(geometry, tap, ShiftState.OFF))
    check(modern.raw == fixed.raw && modern.touch == fixed.touch && modern.weights != fixed.weights)
    check(kotlin.math.abs(modern.weights.values.sum() - 1.0) < .000001)
    check(!EngineSettings().spatialAdaptation)
}

fun main() {
    val words = listOf("are", "café", "cat", "cut", "cats", "friend", "good", "hello", "home", "i",
        "morning", "see", "soon", "you", "𐐨")
    val counts = mapOf(
        listOf("you") to 7000, listOf("hello") to 3000, listOf("home") to 400,
        listOf("friend") to 380, listOf("good", "morning") to 1200, listOf("see", "you") to 1000,
        listOf("you", "are") to 220, listOf("see", "you", "soon") to 600,
    )
    val encoded = fixturePack("en-US", words, counts)
    val en = LanguagePack.decode(encoded)
    val ru = LanguagePack.decode(fixturePack("ru-RU", listOf("ёж", "ежи", "окно", "окна", "окну", "открой"),
        mapOf(listOf("окно") to 100, listOf("окна") to 200, listOf("открой", "окно") to 1000)))
    fun model(order: ContextOrder) = IndexedLanguageModel(listOf(en, ru), order, nanoTime = { 0L })
    val enTag = InputLanguage.EN
    val ruTag = InputLanguage.RU
    val main = model(ContextOrder.TRIGRAM)

    check(main.contains(enTag, "CAFE\u0301") && main.contains(enTag, "𐐀"))
    check(main.contains(ruTag, "ЁЖ") && !main.contains(enTag, "ёж"))
    check(main.complete(ruTag, "ок", 2) == listOf("окна", "окно"))
    check(main.complete(enTag, "CA", 4) == listOf("CAFÉ", "CAT", "CATS"))
    check(main.complete(enTag, "𐐨", 2) == listOf("𐐨"))

    check(model(ContextOrder.UNIGRAM).next(enTag, listOf("good"), 1) == listOf("you"))
    check(model(ContextOrder.BIGRAM).next(enTag, listOf("good"), 1) == listOf("morning"))
    check(model(ContextOrder.BIGRAM).next(enTag, listOf("see", "you"), 1) == listOf("are"))
    check(main.next(enTag, listOf("see", "you"), 1) == listOf("soon"))
    check(main.next(enTag, listOf("unknown", "you"), 1) == listOf("are"))
    check(main.next(enTag, listOf("you", "missing"), 1) == listOf("you"))
    check(main.next(ruTag, listOf("открой"), 1) == listOf("окно"))

    for ((literal, expected) in listOf("hlelo" to "hello", "helllo" to "hello", "helo" to "hello", "cafe" to "café")) {
        val query = WordQuery(enTag, literal, emptyList(), emptyList())
        val result = main.rank(query)
        check(result.ranked.any { it.spelling == expected }) { "$literal: $result" }
        check(main.rank(query) == result)
    }
    check(main.rank(WordQuery(enTag, "hello", emptyList(), emptyList())).automatic == null)
    check(main.rank(WordQuery(enTag, "Hlelo", emptyList(), emptyList())).automatic == null)
    val stopped = IndexedLanguageModel(listOf(en), budget = CorrectionBudget(maxNodes = 1), nanoTime = { 0L })
        .rank(WordQuery(enTag, "helo", emptyList(), emptyList()))
    check(stopped.visited <= 1 && stopped.budgetExhausted && stopped.automatic == null)
    var ticks = 0L
    val timeout = IndexedLanguageModel(listOf(en), budget = CorrectionBudget(maxNanos = 1), nanoTime = { ticks++ })
        .rank(WordQuery(enTag, "helo", emptyList(), emptyList()))
    check(timeout.budgetExhausted && timeout.visited == 0 && timeout.automatic == null)

    check(runCatching { LanguagePack.decode(encoded.copyOf().apply { this[lastIndex] = 0 }) }.isFailure)
    check(runCatching { LanguagePack.decode(encoded.copyOf(39)) }.isFailure)
    check(runCatching { LanguagePack.decode(encoded, "0".repeat(64)) }.isFailure)
    val altered = encoded.copyOfRange(40, encoded.size).apply { this[17] = 1 }
    check(runCatching { LanguagePack.decode(wrapPack(altered)) }.isFailure)
    val file = Files.createTempFile("flexyboard-language", ".flm")
    try {
        Files.write(file, encoded)
        val digest = MessageDigest.getInstance("SHA-256").digest(encoded).joinToString("") { "%02x".format(it) }
        check(LanguagePack.open(file, digest).vocabularySize == words.size)
        val mapped = LanguagePack.mapImmutable(file, digest)
        check(mapped.words.find("café") == en.words.find("café"))
        check(mapped.trigramCount == en.trigramCount)
        check(runCatching { LanguagePack.mapImmutable(file, "0".repeat(64)) }.isFailure)
    } finally { Files.deleteIfExists(file) }

    val personal = MemoryDictionary()
    check(personal.remember(enTag, "helloza") == DictionaryWrite.ADDED)
    val observedDictionary = object : PersonalLexicon by personal {
        var reads = 0
        override fun complete(language: InputLanguage, prefix: String, limit: Int): List<String> {
            reads++
            return personal.complete(language, prefix, limit)
        }
        override fun contains(language: InputLanguage, spelling: String): Boolean {
            reads++
            return personal.contains(language, spelling)
        }
    }
    val engine = InputEngine(main, observedDictionary)
    fun type(policy: EditorPolicy): EditorSimulator {
        val editor = EditorSimulator()
        engine.start(editor.snapshot(), policy = policy)
        val edit = checkNotNull(engine.dispatch(checkNotNull(engine.version), EngineAction.Type("hell")).edit)
        check(engine.acknowledge(editor.apply(edit)).accepted)
        return editor
    }
    type(EditorPolicy())
    check(engine.frame?.entries?.any { it.kind == CandidateKind.PREFIX && it.text == "helloza" } == true)
    check(observedDictionary.reads > 0)
    for (policy in listOf(EditorPolicy(noPersonalizedLearning = true), EditorPolicy(kind = FieldKind.PASSWORD),
        EditorPolicy(noSuggestions = true))) {
        val before = observedDictionary.reads
        val editor = type(policy)
        val space = checkNotNull(engine.dispatch(checkNotNull(engine.version), EngineAction.Space).edit)
        check(engine.acknowledge(editor.apply(space)).accepted)
        check(engine.frame?.entries?.isEmpty() == true && observedDictionary.reads == before)
    }
    check(personal.remove(enTag, "helloza"))
    check(personal.complete(enTag, "hell", 1).isEmpty())

    val geometry = KeyboardGeometry(StandardLayouts.forLanguage(enTag), KeyboardPage.LETTERS, KeyboardSize(360, 180))
    val h = geometry.keys.single { it.spec.id == "h" }.bounds
    val sample = TouchSample(Point(h.right - .2, h.center.y), Point(h.right + 5.0, h.center.y - 5), 65)
    val observed = checkNotNull(TrajectorySpatialModel().observe(geometry, sample, ShiftState.OFF))
    check(observed.raw == "h" && observed.touch == sample && "j" in observed.weights)
    check(kotlin.math.abs(observed.weights.values.sum() - 1.0) < .000001)
    correction09D1Checks()
    println("Language packs, trie ranges, Unicode, budgets, context backoff and personal layer passed")
}
