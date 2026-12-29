package flexyboard.engine

import java.text.Normalizer
import java.util.Locale

interface StaticLexicon {
    fun contains(language: InputLanguage, spelling: String): Boolean
    fun complete(language: InputLanguage, prefix: String, limit: Int): List<String>
}

data class WordQuery(
    val language: InputLanguage,
    val raw: String,
    val observations: List<WordTouch>,
    val previous: List<String>,
)

/** Offset in the literal UTF-16 word. Hardware and accessibility input can leave gaps. */
data class WordTouch(val offset: Int, val observation: SpatialObservation)

data class WordCandidates(val alternatives: List<String>, val automatic: String? = null)

interface LanguageModel {
    fun isReady(language: InputLanguage): Boolean = true
    val lexicon: StaticLexicon
    fun boundary(query: WordQuery): WordCandidates
    fun next(language: InputLanguage, previous: List<String>, limit: Int): List<String>
}

/** An optional view supplied only in editor policies that allow personalization. */
interface PersonalCandidateModel : LanguageModel {
    fun boundary(query: WordQuery, personal: PersonalLexicon): WordCandidates

    fun next(language: InputLanguage, previous: List<String>, limit: Int, personal: PersonalLexicon): List<String> =
        (personal.predict(language, previous, limit) + next(language, previous, limit)).distinct().take(limit.coerceAtLeast(0))
}

enum class PersonalEntrySource { MANUAL, AUTOMATIC }

data class PersonalEntry(
    val language: InputLanguage,
    val spelling: String,
    val comparisonKey: String,
    val source: PersonalEntrySource = PersonalEntrySource.MANUAL,
    val confirmations: Int = 1,
) {
    init { require(confirmations >= 0) }
}
enum class DictionaryWrite { ADDED, ALREADY_PRESENT, REFUSED }

interface PersonalDictionary {
    fun contains(language: InputLanguage, spelling: String): Boolean
    fun remember(language: InputLanguage, spelling: String): DictionaryWrite
    fun remove(language: InputLanguage, spelling: String): Boolean
}

interface PersonalLexicon : PersonalDictionary {
    fun complete(language: InputLanguage, prefix: String, limit: Int): List<String>
    fun frequency(language: InputLanguage, spelling: String): Int = 0
    fun predict(language: InputLanguage, previous: List<String>, limit: Int): List<String> = emptyList()
}

internal fun isWord(text: String): Boolean = text.isNotEmpty() &&
    text.codePoints().allMatch {
        Character.isLetterOrDigit(it) || it == 39 || it == 0x2019 ||
            Character.getType(it) in 6..8
    } && text.codePoints().anyMatch(Character::isLetter)

internal fun normalized(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC)
internal fun comparisonKey(text: String) = normalized(normalized(text).lowercase(Locale.ROOT))

class MemoryDictionary(restored: Iterable<PersonalEntry> = emptyList()) : PersonalLexicon {
    private val entries = mutableMapOf<Pair<InputLanguage, String>, PersonalEntry>()

    init {
        restored.forEach { entry ->
            if (entry.spelling.length <= 64 && isWord(entry.spelling) &&
                comparisonKey(entry.spelling) == entry.comparisonKey) {
                entries.putIfAbsent(entry.language to entry.comparisonKey,
                    entry.copy(spelling = normalized(entry.spelling)))
            }
        }
    }

    fun entries(): List<PersonalEntry> = entries.values.sortedWith(
        compareBy(PersonalEntry::language, PersonalEntry::comparisonKey),
    )

    override fun contains(language: InputLanguage, spelling: String) = (language to comparisonKey(spelling)) in entries

    override fun complete(language: InputLanguage, prefix: String, limit: Int): List<String> {
        val key = comparisonKey(prefix)
        if (key.isEmpty() || limit <= 0) return emptyList()
        return entries.values.asSequence().filter { it.language == language && it.comparisonKey.startsWith(key) }
            .sortedBy(PersonalEntry::comparisonKey).take(limit).map(PersonalEntry::spelling).toList()
    }

    override fun remember(language: InputLanguage, spelling: String): DictionaryWrite {
        if (spelling.length > 64 || !isWord(spelling)) return DictionaryWrite.REFUSED
        val key = comparisonKey(spelling)
        return if (entries.putIfAbsent(language to key, PersonalEntry(language, normalized(spelling), key)) == null)
            DictionaryWrite.ADDED else DictionaryWrite.ALREADY_PRESENT
    }

    override fun remove(language: InputLanguage, spelling: String) =
        entries.remove(language to comparisonKey(spelling)) != null
}
