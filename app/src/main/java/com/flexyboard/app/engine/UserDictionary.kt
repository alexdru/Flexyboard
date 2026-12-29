package com.flexyboard.app.engine

enum class WordOrigin(val id: String) { EXISTING("existing"), MANUAL("manual"), LEARNED("learned") }

enum class DictionaryResult { SAVED, INVALID, DUPLICATE, MISSING, FULL }

internal const val MAX_WORD_LENGTH = 64
internal const val MAX_DICTIONARY_WORDS = 10_000

/** A single token for the native newline-delimited protocol. The saved spelling is exact. */
internal fun validDictionaryWord(word: String): Boolean {
    if (word.isEmpty() || word.length > MAX_WORD_LENGTH) return false
    var hasLetter = false
    var previousWasWord = false
    var offset = 0
    while (offset < word.length) {
        val point = word.codePointAt(offset)
        val letter = Character.isLetter(point)
        val type = Character.getType(point)
        val mark = type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt()
        when {
            letter || Character.isDigit(point) -> previousWasWord = true
            mark && previousWasWord -> Unit
            point in WORD_JOINERS && previousWasWord -> previousWasWord = false
            else -> return false
        }
        hasLetter = hasLetter || letter
        offset += Character.charCount(point)
    }
    return hasLetter && previousWasWord
}

private val WORD_JOINERS = setOf('-'.code, '\''.code, '’'.code, '‐'.code)

/** Mutations are applied to the latest locked disk state of one language. */
class UserDictionary internal constructor(
    private val read: () -> Map<String, WordOrigin>,
    private val clearAll: (() -> Unit)? = null,
    private val update: ((MutableMap<String, WordOrigin>) -> Unit) -> Unit
) {
    fun entries(): Map<String, WordOrigin> = read()
    fun words(): Set<String> = entries().keys

    fun save(word: String, previous: String? = null): DictionaryResult {
        if (!validDictionaryWord(word)) return DictionaryResult.INVALID
        var result = DictionaryResult.SAVED
        update { entries ->
            result = when {
                previous != null && previous !in entries -> DictionaryResult.MISSING
                word == previous -> DictionaryResult.SAVED
                word in entries -> DictionaryResult.DUPLICATE
                previous == null && entries.size >= MAX_DICTIONARY_WORDS -> DictionaryResult.FULL
                else -> {
                    if (previous != null) entries.remove(previous)
                    entries[word] = WordOrigin.MANUAL
                    DictionaryResult.SAVED
                }
            }
        }
        return result
    }

    fun remove(words: Set<String>) = update { it.keys.removeAll(words) }

    fun clear() = clearAll?.invoke() ?: update { it.clear() }

    fun importManual(words: Set<String>): DictionaryResult {
        if (words.any { !validDictionaryWord(it) }) return DictionaryResult.INVALID
        var result = DictionaryResult.SAVED
        update { entries ->
            val added = words - entries.keys
            if (added.size > MAX_DICTIONARY_WORDS - entries.size) result = DictionaryResult.FULL
            else added.forEach { entries[it] = WordOrigin.MANUAL }
        }
        return result
    }

    internal fun changed(
        kind: Int,
        word: String?,
        privateField: Boolean,
        learning: Boolean = true,
        manual: Boolean = true,
        expected: Map<String, WordOrigin>? = null
    ): Boolean {
        if (privateField || word == null || !validDictionaryWord(word)) return false
        if (kind !in 0..2 || (kind == 0 && !manual) || (kind == 2 && !learning)) return false
        var applied = false
        update { entries ->
            // The editor owner may predate a concurrent edit by Settings.
            if (expected != null && expected[word] != entries[word]) return@update
            when (kind) {
                0 -> if (word in entries || entries.size < MAX_DICTIONARY_WORDS) entries[word] = WordOrigin.MANUAL
                1 -> entries.remove(word)
                2 -> if (entries.size < MAX_DICTIONARY_WORDS) entries.putIfAbsent(word, WordOrigin.LEARNED)
            }
            applied = kind == 1 || word in entries
        }
        return applied
    }
}
