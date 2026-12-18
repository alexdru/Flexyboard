package com.flexyboard.app

import com.flexyboard.app.engine.*
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class PackStoreTest {
    private val bytes = "Synthetic resource only".toByteArray()
    private val spec get() = LanguageSpec("en-US", "QWERTY", bytes.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) })
    @Test fun languageToLayoutAndPinnedInputsMatch() {
        assertEquals("QWERTY", Languages.get("en-US").layout)
        assertEquals("Russian", Languages.get("ru-RU").layout)
        assertEquals(5774244L, Languages.get("ru-RU").size)
        assertThrows(NoSuchElementException::class.java) { Languages.get("unknown") }
    }
    @Test fun verifiedCopyIsReusedWithoutOpeningSourceAgain() {
        val directory = Files.createTempDirectory("pack-test").toFile()
        try {
            var opens = 0
            val store = PackStore(directory) { opens++; bytes.inputStream() }
            val pack = store.prepare(spec)
            assertArrayEquals(bytes, pack.readBytes())
            store.prepare(spec)
            assertEquals(1, opens)
            assertTrue(store.verify(pack, spec))
        } finally { directory.deleteRecursively() }
    }
    @Test fun rejectedReplacementDoesNotOverwriteExistingFile() {
        val directory = Files.createTempDirectory("pack-test").toFile()
        try {
            val target = java.io.File(directory, "en-US.jet").apply { writeText("old") }
            val store = PackStore(directory) { "bad".byteInputStream() }
            assertThrows(IllegalStateException::class.java) { store.prepare(spec) }
            assertEquals("old", target.readText())
            assertEquals(setOf("en-US.jet", ".pack.lock"), directory.list()?.toSet())
        } finally { directory.deleteRecursively() }
    }
    @Test fun installRecoversInterruptedStageAndRejectsOversizeOrCancelledDocuments() {
        val directory = Files.createTempDirectory("pack-install-test").toFile()
        try {
            val store = PackStore(directory) { bytes.inputStream() }
            val stale = java.io.File(directory, ".en-US.staging").apply { writeText("partial") }
            val installed = store.install(spec, { bytes.inputStream() })
            assertFalse(stale.exists())
            assertArrayEquals(bytes, installed.readBytes())
            assertThrows(PackInstallException::class.java) {
                store.install(spec, { (bytes + byteArrayOf(0)).inputStream() })
            }
            assertThrows(java.util.concurrent.CancellationException::class.java) {
                store.install(spec, { bytes.inputStream() }) { throw java.util.concurrent.CancellationException() }
            }
            assertFalse(stale.exists())
            assertArrayEquals(bytes, installed.readBytes())
        } finally { directory.deleteRecursively() }
    }

    @Test fun installRejectsUnsafeOrUnapprovedMetadataBeforeOpeningDocument() {
        val directory = Files.createTempDirectory("pack-metadata-test").toFile()
        val store = PackStore(directory) { error("No asset expected") }
        try {
            for (invalid in listOf(
                spec.copy(tag = "../ru-RU"), spec.copy(size = Long.MAX_VALUE),
                spec.copy(packVersion = "4.55"), spec.copy(sha256 = "not-a-digest"),
                spec.copy(availability = PackAvailability.LICENSE_UNVERIFIED)
            )) {
                assertThrows(IllegalArgumentException::class.java) {
                    store.install(invalid, { error("No file expected") })
                }
            }
            assertEquals(listOf("en-US", "ru-RU"), Languages.all.map { it.tag })
            assertEquals(2, Languages.all.map { it.androidSubtypeId }.distinct().size)
        } finally { directory.deleteRecursively() }
    }

    @Test fun sizeAndHashBothRequired() {
        val directory = Files.createTempDirectory("pack-test").toFile()
        try {
            val pack = java.io.File(directory, "pack").apply { writeBytes(bytes) }
            val store = PackStore(directory) { bytes.inputStream() }
            assertFalse(store.verify(pack, spec.copy(size = spec.size + 1)))
            assertFalse(store.verify(pack, spec.copy(sha256 = "0".repeat(64))))
        } finally { directory.deleteRecursively() }
    }
}
