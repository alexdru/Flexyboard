package com.flexyboard.app

import com.flexyboard.app.spelling.SpellingDictionary
import com.flexyboard.app.spelling.SpellingLanguage
import com.flexyboard.app.spelling.SpellingLexicon
import com.flexyboard.app.spelling.SpellingStatus
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SpellingDictionaryTest {
    @Test fun bundledInventoriesAcceptWordsAndInflectionsAndRejectTypos() {
        val dictionary = SpellingDictionary({ language -> lexicons.getValue(language) })
        val valid = listOf("Hello", "Keyboard", "Application", "Development", "don't",
            "Привет", "Клавиатура", "Приложение", "Разработка", "Проверка", "Корректность",
            "клавиатурой", "разработчики", "ёлка", "Елена", "из-за", "Преложение")
        for (word in valid) assertEquals(word, SpellingStatus.KNOWN, dictionary.check(word, 5).status)
        val corrections = mapOf("Helo" to "Hello", "Keybaord" to "Keyboard", "Applicaton" to "Application",
            "Првиет" to "Привет", "Клавиатра" to "Клавиатура", "Приложние" to "Приложение")
        for ((word, expected) in corrections) {
            val result = dictionary.check(word, 5)
            assertEquals(word, SpellingStatus.TYPO, result.status)
            assertTrue("$word → ${result.corrections}", expected in result.corrections)
        }
    }

    @Test fun mixedTextPreservesUtf16OffsetsAndSkipsUnsupportedTokens() {
        val dictionary = SpellingDictionary(
            { language -> lexicons.getValue(language) },
            mapOf(SpellingLanguage.ENGLISH to setOf("Qevzuntral"))
        )
        val input = "😀 Hello Првиет Qevzuntral https://example.test a@b.test 2026 東京 їжа"
        val words = dictionary.sentence(input, 3).associate {
            input.substring(it.start, it.start + it.length) to it.word.status
        }
        assertEquals(SpellingStatus.KNOWN, words["Hello"])
        assertEquals(SpellingStatus.TYPO, words["Првиет"])
        assertEquals(SpellingStatus.KNOWN, words["Qevzuntral"])
        for (skipped in listOf("https://example.test", "a@b.test", "2026", "東京", "їжа")) {
            assertEquals(skipped, SpellingStatus.UNCHECKED, words[skipped])
        }
        assertEquals(3, dictionary.sentence(input, 0).first().start)
    }

    @Test fun missingLanguageAndCancellationRemainUnchecked() {
        val dictionary = SpellingDictionary({ null })
        assertEquals(SpellingStatus.UNCHECKED, dictionary.check("Привет", 5).status)
        assertEmptyCancelled(dictionary)
        assertNull(SpellingLanguage.fromLocale("nl_NL"))
        assertEquals(SpellingLanguage.RUSSIAN, SpellingLanguage.fromLocale("ru_RU"))
    }

    private fun assertEmptyCancelled(dictionary: SpellingDictionary) {
        assertTrue(dictionary.sentence("Hello Привет", 5) { true }.isEmpty())
    }

    companion object {
        private val lexicons by lazy {
            SpellingLanguage.entries.associateWith { language ->
                val directory = if (language == SpellingLanguage.RUSSIAN) "baseline" else "main"
                val path = "src/$directory/assets/spelling/${language.tag}.lex"
                File(path).inputStream().use(SpellingLexicon::read)
            }
        }
    }
}
