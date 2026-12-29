package com.flexyboard.app.engine

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile

/** The legacy preferences are a migration source. Writes only target the locked AtomicFile. */
class PersonalDictionaryStore(context: Context, private val isolatedDirectory: File? = null) {
    private val app = context.applicationContext

    fun forLanguage(tag: String): UserDictionary {
        Languages.get(tag)
        if (isolatedDirectory == null) variantDictionary(app, tag)?.let { return it }
        val directory = isolatedDirectory ?: app.filesDir
        val file = AtomicFile(File(directory, "personal-words-$tag.tsv"))
        val lock = File(directory, "personal-words-$tag.lock")

        fun readLegacy(): Map<String, WordOrigin> {
            if (isolatedDirectory != null) return emptyMap()
            return app.getSharedPreferences("words-$tag", Context.MODE_PRIVATE).getStringSet("words", emptySet())
                .orEmpty().asSequence().filter(::validDictionaryWord).sorted().take(MAX_DICTIONARY_WORDS)
                .associateWith { WordOrigin.EXISTING }
        }

        fun read(): Map<String, WordOrigin> = try {
            file.openRead().bufferedReader(Charsets.UTF_8).use { input ->
                if (input.readLine() != "1") throw IOException("Unsupported personal dictionary format")
                buildMap {
                    input.lineSequence().forEach { line ->
                        val word = line.substringAfter('\t', "")
                        val origin = WordOrigin.entries.firstOrNull { it.id == line.substringBefore('\t') }
                        if (origin == null || !validDictionaryWord(word) || size >= MAX_DICTIONARY_WORDS) {
                            throw IOException("Invalid personal dictionary record")
                        }
                        put(word, origin)
                    }
                }
            }
        } catch (missing: FileNotFoundException) {
            if (file.baseFile.exists()) throw missing
            readLegacy()
        }

        return UserDictionary(
            read = {
                // A first-read shortcut only reads the migration source. AtomicFile.openRead
                // can remove a staged write and must always hold the lock.
                if (!file.baseFile.exists() && !lock.exists()) readLegacy() else locked(lock, ::read)
            },
            update = { change ->
                if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
                    throw IOException("Cannot create personal dictionary directory")
                }
                locked(lock) {
                    val current = read()
                    val updated = current.toMutableMap()
                    change(updated)
                    if (updated != current) write(file, updated)
                }
            }
        )
    }

    private fun write(file: AtomicFile, entries: Map<String, WordOrigin>) {
        val bytes = buildString {
            appendLine("1")
            entries.forEach { (word, origin) -> append(origin.id).append('\t').appendLine(word) }
        }.toByteArray(Charsets.UTF_8)
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (failure: Throwable) {
            file.failWrite(stream)
            throw failure
        }
    }

    private fun <T> locked(file: File, action: () -> T): T = synchronized(processLock) {
        RandomAccessFile(file, "rw").use { lock -> lock.channel.lock().use { action() } }
    }

    private companion object { val processLock = Any() }
}
