package flexyboard.engine

import java.io.IOException

/** Storage receives complete snapshots and atomically replaces exactly the expected revision. */
interface PersonalStore {
    @Throws(IOException::class)
    fun load(): PersonalSnapshot

    @Throws(IOException::class)
    fun replace(expectedRevision: Long, snapshot: PersonalSnapshot): Boolean
}

data class PersonalUsage(
    val language: InputLanguage,
    val spelling: String,
    val source: PersonalEntrySource?,
    val confirmations: Int,
)

data class PersonalTransition(val language: InputLanguage, val from: String, val to: String, val count: Int)

data class PersonalSnapshot(
    val revision: Long = 0,
    val words: List<PersonalUsage> = emptyList(),
    val transitions: List<PersonalTransition> = emptyList(),
)

enum class LearningWrite { COUNTED, LEARNED, REFUSED }

internal const val PERSONAL_WORD_CAP = 2048
internal const val PERSONAL_TRANSITION_CAP = 4096
internal const val PERSONAL_COUNT_CAP = 255

internal fun personalWord(text: String) = text.length <= 64 && isWord(text)
internal fun personalKey(text: String) = comparisonKey(text).takeIf(::personalWord)

/** One serialized engine owns this view. A lost storage revision drops the update and reloads. */
class PersonalLearningDictionary(private val store: PersonalStore? = null) : PersonalLexicon {
    private var snapshot = store?.load() ?: PersonalSnapshot()
    private var words = indexWords()

    private fun indexWords() = snapshot.words.associateBy { it.language to comparisonKey(it.spelling) }

    fun entries(): List<PersonalEntry> = words.mapNotNull { (key, value) ->
        value.source?.let { PersonalEntry(key.first, value.spelling, key.second, it, value.confirmations) }
    }.sortedWith(compareBy(PersonalEntry::language, PersonalEntry::comparisonKey))

    override fun contains(language: InputLanguage, spelling: String) =
        words[language to comparisonKey(spelling)]?.source != null

    override fun frequency(language: InputLanguage, spelling: String) =
        words[language to comparisonKey(spelling)]?.confirmations ?: 0

    override fun complete(language: InputLanguage, prefix: String, limit: Int): List<String> {
        if (prefix.isEmpty() || limit <= 0) return emptyList()
        val key = comparisonKey(prefix)
        return words.asSequence().filter { (id, value) ->
            id.first == language && value.source != null && id.second.startsWith(key)
        }.sortedWith(compareByDescending<Map.Entry<Pair<InputLanguage, String>, PersonalUsage>> {
            it.value.confirmations
        }.thenBy { it.key.second }).take(limit).map { it.value.spelling }.toList()
    }

    override fun predict(language: InputLanguage, previous: List<String>, limit: Int): List<String> {
        val from = previous.lastOrNull()?.let(::comparisonKey) ?: return emptyList()
        if (limit <= 0) return emptyList()
        return snapshot.transitions.asSequence().filter { it.language == language && it.from == from && it.count >= 2 }
            .sortedWith(compareByDescending<PersonalTransition> { it.count }.thenBy { it.to })
            .mapNotNull { words[language to it.to]?.spelling }.take(limit).toList()
    }

    override fun remember(language: InputLanguage, spelling: String): DictionaryWrite {
        val spellingNfc = normalized(spelling)
        val key = personalKey(spellingNfc)?.takeIf { personalWord(spellingNfc) } ?: return DictionaryWrite.REFUSED
        val old = words[language to key]
        if (old?.source != null) return DictionaryWrite.ALREADY_PRESENT
        val entry = PersonalUsage(language, spellingNfc, PersonalEntrySource.MANUAL, old?.confirmations ?: 0)
        return if (save(putWord(key, entry) ?: return DictionaryWrite.REFUSED, snapshot.transitions))
            DictionaryWrite.ADDED else DictionaryWrite.REFUSED
    }

    /** Called once for a consumed verified ACK. The editor is already committed if storage refuses. */
    internal fun confirm(language: InputLanguage, spelling: String, unknown: Boolean, previous: String?): LearningWrite {
        val spellingNfc = normalized(spelling)
        val key = personalKey(spellingNfc)?.takeIf { personalWord(spellingNfc) } ?: return LearningWrite.REFUSED
        val old = words[language to key]
        val count = ((old?.confirmations ?: 0) + 1).coerceAtMost(PERSONAL_COUNT_CAP)
        val source = old?.source ?: PersonalEntrySource.AUTOMATIC.takeIf { unknown && count >= AUTO_THRESHOLD }
        val entry = PersonalUsage(language, old?.spelling ?: spellingNfc, source, count)
        val updated = putWord(key, entry) ?: return LearningWrite.REFUSED
        val from = previous?.let(::personalKey)
        val transitions = if (from != null && words.containsKey(language to from) && (!unknown || source != null))
            addTransition(language, from, key) else snapshot.transitions
        return when {
            !save(updated, transitions) -> LearningWrite.REFUSED
            source == PersonalEntrySource.AUTOMATIC && old?.source == null -> LearningWrite.LEARNED
            else -> LearningWrite.COUNTED
        }
    }

    private fun putWord(key: String, value: PersonalUsage): List<PersonalUsage>? {
        val id = value.language to key
        if (words[id] == value) return snapshot.words
        if (id in words) return words.map { (existing, usage) -> if (existing == id) value else usage }
        if (words.keys.count { it.first == value.language } < PERSONAL_WORD_CAP) return snapshot.words + value
        // Keep explicitly saved words. Replace the least confirmed remaining record.
        val linked = snapshot.transitions.asSequence().filter { it.language == value.language }
            .flatMap { sequenceOf(it.from, it.to) }.toSet()
        val victim = words.asSequence().filter { (key, usage) ->
            key.first == value.language && usage.source == null && key.second !in linked
        }.minWithOrNull(compareBy({ it.value.confirmations }, { it.key.second }))?.value ?: return null
        return snapshot.words - victim + value
    }

    private fun addTransition(language: InputLanguage, from: String, to: String): List<PersonalTransition> {
        val all = snapshot.transitions
        val old = all.firstOrNull { it.language == language && it.from == from && it.to == to }
        if (old != null) return if (old.count == PERSONAL_COUNT_CAP) all else all - old + old.copy(count = old.count + 1)
        val matching = all.filter { it.language == language }
        val victim = if (matching.size >= PERSONAL_TRANSITION_CAP)
            matching.minWith(compareBy(PersonalTransition::count, PersonalTransition::from, PersonalTransition::to)) else null
        return (if (victim == null) all else all - victim) + PersonalTransition(language, from, to, 1)
    }

    override fun remove(language: InputLanguage, spelling: String): Boolean {
        val key = comparisonKey(spelling)
        val entry = words[language to key] ?: return false
        return save(snapshot.words - entry,
            snapshot.transitions.filterNot { it.language == language && (it.from == key || it.to == key) })
    }

    fun reset(language: InputLanguage? = null): Boolean = save(
        snapshot.words.filter { language != null && it.language != language },
        snapshot.transitions.filter { language != null && it.language != language },
    )

    private fun save(updated: List<PersonalUsage>, transitions: List<PersonalTransition>): Boolean {
        if (updated == snapshot.words && transitions == snapshot.transitions) return true
        val next = PersonalSnapshot(snapshot.revision + 1, updated, transitions)
        return try {
            if (store?.replace(snapshot.revision, next) == false) {
                snapshot = store.load()
                words = indexWords()
                false
            } else {
                snapshot = next
                words = indexWords()
                true
            }
        } catch (_: IOException) {
            false
        }
    }

    companion object {
        // Three independent uses reduce the chance of saving an isolated correction rejection.
        const val AUTO_THRESHOLD = 3
    }
}
