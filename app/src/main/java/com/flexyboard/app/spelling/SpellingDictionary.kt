package com.flexyboard.app.spelling

import java.text.Normalizer
import java.util.Locale

internal enum class SpellingLanguage(val tag: String, val alphabet: String) {
    ENGLISH("en", "abcdefghijklmnopqrstuvwxyz"),
    RUSSIAN("ru", "абвгдеёжзийклмнопрстуфхцчшщъыьэюя");

    companion object {
        fun fromLocale(locale: String) = entries.firstOrNull {
            it.tag == Locale.forLanguageTag(locale.replace('_', '-')).language
        }
    }
}

internal enum class SpellingStatus { KNOWN, TYPO, UNCHECKED }
internal data class SpellingWord(val status: SpellingStatus, val corrections: List<String> = emptyList())
internal data class SpellingToken(val start: Int, val length: Int, val word: SpellingWord)

/** Spell checking is independent of the typing model and never records a query. */
internal class SpellingDictionary(
    private val lexicon: (SpellingLanguage) -> SpellingVocabulary?,
    private val personal: Map<SpellingLanguage, Set<String>> = emptyMap()
) {
    fun check(word: String, limit: Int, cancelled: () -> Boolean = { false }): SpellingWord {
        if (word.length !in 1..MAX_WORD_UTF16 || cancelled()) return UNCHECKED
        val normalized = clean(word)
        val language = languageOf(normalized) ?: return UNCHECKED
        if (word in personal[language].orEmpty()) return KNOWN
        val dictionary = lexicon(language) ?: return UNCHECKED
        val lower = normalized.lowercase(Locale.ROOT)
        if (lower in dictionary || (language == SpellingLanguage.RUSSIAN &&
                'ё' in lower && lower.replace('ё', 'е') in dictionary)) return KNOWN
        if (lower.contains('-') && lower.split('-').all { it in dictionary }) return KNOWN
        val corrections = if (limit > 0 && lower.length <= MAX_CORRECTION_LENGTH) {
            near(lower, language.alphabet).takeWhile { !cancelled() }.filter { it in dictionary }.distinct()
                .take(limit.coerceAtMost(MAX_CORRECTIONS))
                .map { matchCase(it, normalized) }.toList()
        } else emptyList()
        return if (cancelled()) UNCHECKED else SpellingWord(SpellingStatus.TYPO, corrections)
    }

    fun sentence(text: String, limit: Int, cancelled: () -> Boolean = { false }): List<SpellingToken> {
        if (text.length > MAX_SENTENCE_UTF16 || cancelled()) return emptyList()
        var typoCount = 0
        val found = TOKENS.findAll(text).take(MAX_TOKENS).map { token ->
            val suggestions = if (typoCount < MAX_WORDS_WITH_CORRECTIONS) limit else 0
            val result = check(token.value, suggestions, cancelled)
            if (result.status == SpellingStatus.TYPO) typoCount++
            SpellingToken(token.range.first, token.value.length, result)
        }.toList()
        return if (cancelled()) emptyList() else found
    }

    private fun languageOf(word: String): SpellingLanguage? {
        var detected: SpellingLanguage? = null
        val points = word.codePoints().iterator()
        while (points.hasNext()) {
            val point = points.nextInt()
            if (point == '-'.code || point == '\''.code || Character.getType(point) == Character.NON_SPACING_MARK.toInt()) continue
            if (!Character.isLetter(point)) return null
            val language = when (Character.UnicodeScript.of(point)) {
                Character.UnicodeScript.LATIN -> SpellingLanguage.ENGLISH
                Character.UnicodeScript.CYRILLIC -> {
                    if (Character.toLowerCase(point).toChar() !in SpellingLanguage.RUSSIAN.alphabet) return null
                    SpellingLanguage.RUSSIAN
                }
                else -> return null
            }
            if (detected != null && detected != language) return null
            detected = language
        }
        return detected
    }

    private fun near(word: String, alphabet: String) = sequence {
        for (index in 0 until word.lastIndex) {
            if (word[index] != word[index + 1]) {
                yield(word.substring(0, index) + word[index + 1] + word[index] + word.substring(index + 2))
            }
        }
        for (index in word.indices) {
            yield(word.removeRange(index, index + 1))
            yield(word.substring(0, index) + word[index] + word.substring(index))
        }
        for (index in word.indices) {
            for (letter in alphabet) {
                if (word[index] != letter) yield(word.replaceRange(index, index + 1, letter.toString()))
            }
        }
        for (index in 0..word.length) {
            for (letter in alphabet) yield(word.substring(0, index) + letter + word.substring(index))
        }
    }

    private fun clean(word: String) =
        Normalizer.normalize(word.replace('’', '\'').replace('‐', '-'), Normalizer.Form.NFC)

    private fun matchCase(word: String, original: String): String = when {
        original.all { !it.isLetter() || it.isUpperCase() } -> word.uppercase(Locale.ROOT)
        original.first().isUpperCase() -> word.replaceFirstChar(Char::uppercaseChar)
        else -> word
    }

    private companion object {
        const val MAX_WORD_UTF16 = 64
        const val MAX_SENTENCE_UTF16 = 8192
        const val MAX_TOKENS = 96
        const val MAX_CORRECTIONS = 5
        const val MAX_WORDS_WITH_CORRECTIONS = 12
        const val MAX_CORRECTION_LENGTH = 24
        val TOKENS = Regex(
            """(?i:(?:[a-z][a-z0-9+.-]*://|www\.)\S+)|(?<![\p{L}\p{M}\p{N}._%+'-])[\p{L}\p{M}\p{N}._%+'-]{1,64}@[\p{L}\p{M}\p{N}.-]{1,253}|[\p{L}\p{M}\p{N}]+(?:['’\-‐][\p{L}\p{M}\p{N}]+)*"""
        )
        val KNOWN = SpellingWord(SpellingStatus.KNOWN)
        val UNCHECKED = SpellingWord(SpellingStatus.UNCHECKED)
    }
}
