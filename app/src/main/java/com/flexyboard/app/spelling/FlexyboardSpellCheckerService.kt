package com.flexyboard.app.spelling

import android.service.textservice.SpellCheckerService
import android.view.textservice.SentenceSuggestionsInfo
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo
import com.flexyboard.app.engine.PersonalDictionaryStore
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** Android binds this service on demand, independently of the IME and its JNI state. */
class FlexyboardSpellCheckerService : SpellCheckerService() {
    private val lexicons = SpellingLanguage.entries.associateWith { language ->
        lazy {
            try {
                assets.open("spelling/${language.tag}.lex").use(SpellingLexicon::read)
            } catch (_: IOException) {
                null
            }
        }
    }
    private val dictionaries by lazy { PersonalDictionaryStore(this) }

    override fun createSession(): Session = LocalSession()

    private inner class LocalSession : Session() {
        private val generation = AtomicInteger()
        @Volatile private var closed = false
        private var sessionLanguage: SpellingLanguage? = null

        override fun onCreate() {
            sessionLanguage = SpellingLanguage.fromLocale(locale)
        }

        override fun onGetSuggestions(textInfo: TextInfo, suggestionsLimit: Int): SuggestionsInfo =
            onGetSuggestionsMultiple(arrayOf(textInfo), suggestionsLimit, false).first()

        override fun onGetSuggestionsMultiple(
            textInfos: Array<out TextInfo>,
            suggestionsLimit: Int,
            sequentialWords: Boolean
        ): Array<SuggestionsInfo> {
            val cancelled = cancellationCheck()
            val dictionary = if (cancelled()) null else dictionary()
            val output = Array(minOf(textInfos.size, MAX_BATCH)) { index ->
                val request = textInfos[index]
                val result = dictionary?.check(request.text.orEmpty(), suggestionsLimit, cancelled)
                suggestions(request, result)
            }
            return if (cancelled()) Array(output.size) { suggestions(textInfos[it], null) } else output
        }

        override fun onGetSentenceSuggestionsMultiple(
            textInfos: Array<out TextInfo>,
            suggestionsLimit: Int
        ): Array<SentenceSuggestionsInfo> {
            val cancelled = cancellationCheck()
            val dictionary = if (cancelled()) null else dictionary()
            val output = Array(minOf(textInfos.size, MAX_BATCH)) { index ->
                val request = textInfos[index]
                val words = dictionary?.sentence(request.text.orEmpty(), suggestionsLimit, cancelled).orEmpty()
                SentenceSuggestionsInfo(words.map { suggestions(request, it.word) }.toTypedArray(),
                    words.map { it.start }.toIntArray(), words.map { it.length }.toIntArray())
            }
            return if (cancelled()) Array(output.size) {
                SentenceSuggestionsInfo(emptyArray(), intArrayOf(), intArrayOf())
            } else output
        }

        override fun onCancel() { generation.incrementAndGet() }

        override fun onClose() {
            closed = true
            onCancel()
        }

        private fun cancellationCheck(): () -> Boolean {
            val started = generation.get()
            return { closed || started != generation.get() }
        }

        private fun dictionary(): SpellingDictionary? {
            if (sessionLanguage == null) return null
            val personal = SpellingLanguage.entries.associateWith { language ->
                val tag = if (language == SpellingLanguage.ENGLISH) "en-US" else "ru-RU"
                try { dictionaries.forLanguage(tag).words() } catch (_: IOException) { emptySet() }
            }
            return SpellingDictionary({ lexicons.getValue(it).value }, personal)
        }

        private fun suggestions(request: TextInfo, word: SpellingWord?): SuggestionsInfo {
            val flags = when (word?.status) {
                SpellingStatus.KNOWN -> SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY
                SpellingStatus.TYPO -> SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO
                else -> 0
            }
            val replacements = word?.takeIf { it.status != SpellingStatus.UNCHECKED }?.corrections?.toTypedArray()
            return SuggestionsInfo(flags, replacements, request.cookie, request.sequence)
        }
    }

    private companion object { const val MAX_BATCH = 32 }
}
