package com.flexyboard.app.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class PersonalDictionaryStoreTest {
    @Test fun independentlyOpenedOwnersKeepConcurrentChangesAndLocaleSeparation() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(app.cacheDir.toPath(), "dictionary-test-").toFile()
        val workers = Executors.newFixedThreadPool(2)
        try {
            val first = PersonalDictionaryStore(app, directory).forLanguage("en-US")
            val second = PersonalDictionaryStore(app, directory).forLanguage("en-US")
            val start = CountDownLatch(1)
            val added = listOf(first to "Qev", second to "Zyx").map { (owner, prefix) ->
                workers.submit {
                    check(start.await(5, TimeUnit.SECONDS))
                    repeat(24) { index -> assertEquals(DictionaryResult.SAVED, owner.save(prefix + index)) }
                }
            }
            start.countDown()
            added.forEach { it.get(15, TimeUnit.SECONDS) }

            val reopened = PersonalDictionaryStore(app, directory).forLanguage("en-US")
            assertEquals(48, reopened.words().size)
            assertTrue(reopened.words().containsAll((0 until 24).flatMap { listOf("Qev${it}", "Zyx${it}") }))

            val russian = PersonalDictionaryStore(app, directory).forLanguage("ru-RU")
            assertEquals(DictionaryResult.SAVED, russian.save("Жавпуксент"))
            reopened.remove(setOf("Qev0", "Zyx0"))
            assertEquals(46, second.words().size)
            assertEquals(setOf("Жавпуксент"), russian.words())
        } finally {
            workers.shutdownNow()
            directory.deleteRecursively()
        }
    }
}
