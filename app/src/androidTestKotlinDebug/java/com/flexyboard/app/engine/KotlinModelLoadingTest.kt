package com.flexyboard.app.engine

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import flexyboard.engine.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class KotlinModelLoadingTest {
    @Test fun packsAndRankerOnArt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for ((language, raw, known) in listOf(
            Triple(InputLanguage.EN, "helol", "hello"),
            Triple(InputLanguage.RU, "првиет", "привет"),
        )) {
            val t0 = SystemClock.elapsedRealtimeNanos()
            val pack = context.assets.openModel(language)
            val t1 = SystemClock.elapsedRealtimeNanos()
            val model = IndexedLanguageModel(listOf(pack), profiles = mapOf(language to CorrectionProfile.SAFER))
            val t2 = SystemClock.elapsedRealtimeNanos()
            assertTrue(model.contains(language, known))
            val query = WordQuery(language, raw, emptyList(), emptyList())
            repeat(20) { model.rank(query) }
            val durations = List(100) {
                val started = SystemClock.elapsedRealtimeNanos()
                model.rank(query)
                SystemClock.elapsedRealtimeNanos() - started
            }.sorted()
            val prediction = List(100) {
                val started = SystemClock.elapsedRealtimeNanos()
                model.next(language, listOf(known), 5)
                SystemClock.elapsedRealtimeNanos() - started
            }.sorted()

            val path = "flm/" + language.tag
            val hash = context.assets.open("$path.sha256").bufferedReader().use { it.readLine() }
            val staged = File.createTempFile("flm-benchmark-", ".flm", context.cacheDir)
            try {
                context.assets.open("$path.flm").use { input -> staged.outputStream().use { input.copyTo(it) } }
                val t3 = SystemClock.elapsedRealtimeNanos()
                val mapped = LanguagePack.mapImmutable(staged.toPath(), hash)
                val t4 = SystemClock.elapsedRealtimeNanos()
                assertEquals(pack.vocabularySize, mapped.vocabularySize)
                Log.i("FlexyboardKotlinBench", "tag=" + language.tag + " words=" + pack.vocabularySize +
                    " heapLoadNs=" + (t1 - t0) + " indexNs=" + (t2 - t1) + " mapValidationNs=" + (t4 - t3) +
                    " rankNs=" + listOf(durations[49], durations[94], durations[98]) +
                    " predictionNs=" + listOf(prediction[49], prediction[94], prediction[98]))
            } finally {
                staged.delete()
            }
        }
    }

    @Test fun androidDictionaryAndEngineShareLanguageSeparatedRevisions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val english = PersonalDictionaryStore(context).forLanguage("en-US")
        val russian = PersonalDictionaryStore(context).forLanguage("ru-RU")
        val initial = "vorkenlax"
        val updated = "vorkenlex"
        val ru = "фрумалекс"
        try {
            assertEquals(DictionaryResult.SAVED, english.save(initial))
            assertEquals(DictionaryResult.SAVED, english.save(updated, previous = initial))
            assertEquals(DictionaryResult.SAVED, russian.save(ru))
            val dictionary = PersonalLearningDictionary(kotlinPersonalStore(context))
            assertFalse(dictionary.contains(InputLanguage.EN, initial))
            assertTrue(dictionary.contains(InputLanguage.EN, updated))
            assertTrue(dictionary.contains(InputLanguage.RU, ru))
            assertFalse(dictionary.contains(InputLanguage.EN, ru))
        } finally {
            english.remove(setOf(initial, updated))
            russian.remove(setOf(ru))
        }
    }
}
