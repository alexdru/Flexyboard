package lab

enum class Policy { NORMAL, NO_LEARNING, PASSWORD, SEARCH }
enum class Phase { EMPTY, RAW, AUTOMATIC, SELECTED, ACCEPTED }

// Word-local projection. The Android host alone may apply a change to an editor.
data class Frame(val generation: Long, val text: String, val composing: IntRange?,
                 val alternatives: List<String>, val selected: Int?, val phase: Phase,
                 val prediction: String?) {
    val cursor get() = text.length
}

class PersonalWords {
    private val words = mutableMapOf<Language, MutableSet<String>>()
    fun contains(language: Language, word: String) = words[language]?.contains(word) == true
    internal fun add(language: Language, word: String) = words.getOrPut(language) { mutableSetOf() }.add(word)
    fun remove(language: Language, word: String) = words[language]?.remove(word) == true
}

class Composition(private val layout: Layout, private val decoder: Decoder,
                  private val personal: PersonalWords, private val policy: Policy = Policy.NORMAL,
                  private val auto: Boolean = true, private val learning: Boolean = true) {
    private val input = mutableListOf<Observation>()
    private var generation = 0L
    private var phase = Phase.EMPTY
    private var raw = ""
    private var options = emptyList<String>()
    private var selected = 0
    private var suffix = ""
    private var previous: String? = null
    private val chosen get() = options.getOrNull(selected).orEmpty()
    private val normal get() = policy == Policy.NORMAL

    // Every generation has a fresh frame. Identity also rejects frames from another session.
    var frame = Frame(0, "", null, emptyList(), null, Phase.EMPTY, null)
        private set

    private fun publish(): Frame {
        val composing = if (chosen.isNotEmpty() && policy != Policy.SEARCH && phase != Phase.ACCEPTED)
            chosen.indices else null
        frame = Frame(++generation, chosen + suffix, composing,
            if (normal) options.toList() else emptyList(),
            if (normal && options.isNotEmpty()) selected else null, phase,
            if (normal && suffix == " ") decoder.lexicon.find(chosen)?.next else null)
        return frame
    }

    private fun reset() {
        input.clear()
        raw = ""
        options = emptyList()
        selected = 0
        suffix = ""
        phase = Phase.EMPTY
    }

    fun invalidate(): Frame {
        reset()
        previous = null
        return publish()
    }

    fun tap(tap: Tap): Frame {
        require(policy != Policy.PASSWORD) // Host bypasses the composition engine entirely.
        val observation = layout.observe(tap, decoder.model.sigma)
        if (phase == Phase.SELECTED && suffix.isEmpty()) useSpelling(chosen)
        if (suffix.isNotEmpty() || phase == Phase.ACCEPTED) {
            previous = if (suffix == " " && normal) chosen else null
            reset()
        }
        check(input.size < 64)
        input.add(observation)
        raw += observation.nearest
        options = listOf(raw) + decoder.lexicon.prefix(raw).map { it.word }.filter { it != raw }
        selected = 0
        phase = Phase.RAW
        return publish()
    }

    fun space(): Frame {
        if (input.isEmpty() || suffix.isNotEmpty()) return frame
        if (phase == Phase.RAW) {
            val ranked = decoder.rank(decoder.generate(input), previous)
            val best = ranked.firstOrNull()
            val model = decoder.model
            options = listOf(raw) + ranked.map { it.text }.filter { it != raw }.take(5)
            if (auto && policy != Policy.SEARCH && raw.length >= 4 &&
                decoder.lexicon.find(raw) == null && !(normal && personal.contains(layout.language, raw)) &&
                best != null && best.cost <= model.ceiling &&
                (ranked.getOrNull(1)?.cost ?: Double.POSITIVE_INFINITY) - best.cost >= model.margin) {
                selected = options.indexOf(best.text)
                phase = Phase.AUTOMATIC
            } else phase = Phase.SELECTED
        }
        suffix = " "
        return publish()
    }

    fun cycle(source: Frame, down: Boolean): Frame {
        if (source !== frame || options.size < 2 || phase == Phase.ACCEPTED || policy == Policy.NO_LEARNING)
            return frame
        val step = if (down) 1 else -1
        selected = (selected + step + options.size) % options.size
        phase = Phase.SELECTED
        return publish()
    }

    fun accept(source: Frame, index: Int, remember: Boolean = false): Frame {
        if (source !== frame || !normal || index !in options.indices || phase == Phase.ACCEPTED) return frame
        if (remember && (!learning || options[index] != raw)) return frame
        selected = index
        if (remember) personal.add(layout.language, raw)
        phase = Phase.ACCEPTED
        return publish()
    }

    // Edits keep literal letters only. No spatial evidence is invented for accepted characters.
    private fun useSpelling(text: String) {
        reset()
        raw = text
        for (c in text) input.add(Observation(c, mapOf(c to 1.0)))
        options = listOf(text)
        phase = Phase.RAW
    }

    fun backspace(undo: Boolean = false): Frame {
        if (suffix.isNotEmpty()) {
            if (undo && phase == Phase.AUTOMATIC) selected = 0
            suffix = ""
        } else if (chosen.isEmpty()) return frame
        else {
            // The chosen spelling may have a different length. Drop stale touch evidence.
            val left = chosen.dropLast(1)
            if (left.isEmpty()) reset() else useSpelling(left)
            return publish()
        }
        phase = Phase.SELECTED
        return publish()
    }
}
