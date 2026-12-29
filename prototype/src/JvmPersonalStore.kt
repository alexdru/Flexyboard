package flexyboard.engine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.util.zip.CRC32

class CorruptPersonalStore internal constructor(cause: Throwable? = null) :
    IOException("Invalid personal dictionary snapshot", cause)

/** Use a private directory on a filesystem that supports atomic replacement. Sidecars are reserved. */
class JvmPersonalStore(file: Path) : PersonalStore {
    private val file = file.toAbsolutePath().normalize()
    private val lock = this.file.resolveSibling(this.file.fileName.toString() + ".lock")
    private val staged = this.file.resolveSibling(this.file.fileName.toString() + ".pending")

    override fun load(): PersonalSnapshot = locked(::read)

    override fun replace(expectedRevision: Long, snapshot: PersonalSnapshot): Boolean = locked {
        require(expectedRevision in 0 until Long.MAX_VALUE && snapshot.revision == expectedRevision + 1)
        if (read().revision != expectedRevision) return@locked false
        write(snapshot)
        true
    }

    /** Explicit recovery for corrupt v1 contents. An unknown version is preserved for a compatible reader. */
    fun resetCorrupt(): Boolean = locked {
        try {
            read()
            false
        } catch (_: CorruptPersonalStore) {
            write(PersonalSnapshot())
            true
        }
    }

    private fun <T> locked(block: () -> T): T = synchronized(processLock) {
        FileChannel.open(lock, CREATE, WRITE).use { channel ->
            channel.lock().use {
                Files.deleteIfExists(staged)
                block()
            }
        }
    }

    private fun read(): PersonalSnapshot {
        val bytes = try {
            val size = Files.size(file)
            if (size !in 12L..MAX_BYTES.toLong()) throw CorruptPersonalStore()
            val result = ByteArray(size.toInt())
            DataInputStream(Files.newInputStream(file)).use {
                it.readFully(result)
                if (it.read() != -1) throw CorruptPersonalStore()
            }
            result
        } catch (_: NoSuchFileException) {
            return PersonalSnapshot()
        }
        if (bytes.size !in 12..MAX_BYTES) throw CorruptPersonalStore()
        val input = DataInputStream(ByteArrayInputStream(bytes))
        if (input.readInt() != MAGIC) throw CorruptPersonalStore()
        if (input.readInt() != VERSION) throw IOException("Unsupported personal dictionary format")
        val expected = input.readInt()
        if (expected != checksum(bytes, 12)) throw CorruptPersonalStore()
        return try {
            val revision = input.readLong()
            val words = List(input.count(PERSONAL_WORD_CAP)) {
                PersonalUsage(InputLanguage.entries[input.readUnsignedByte()], input.readUTF(),
                    decodeSource(input.readUnsignedByte()), input.readUnsignedByte())
            }
            val transitions = List(input.count(PERSONAL_TRANSITION_CAP)) {
                PersonalTransition(InputLanguage.entries[input.readUnsignedByte()], input.readUTF(), input.readUTF(),
                    input.readUnsignedByte())
            }
            PersonalSnapshot(revision, words, transitions).also {
                require(input.available() == 0)
                validate(it)
            }
        } catch (failure: Exception) {
            throw CorruptPersonalStore(failure)
        }
    }

    private fun write(snapshot: PersonalSnapshot) {
        validate(snapshot)
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { output ->
            output.writeLong(snapshot.revision)
            output.writeInt(snapshot.words.size)
            for (word in snapshot.words) {
                output.writeByte(word.language.ordinal)
                output.writeUTF(word.spelling)
                output.writeByte(when (word.source) {
                    null -> 0
                    PersonalEntrySource.MANUAL -> 1
                    PersonalEntrySource.AUTOMATIC -> 2
                })
                output.writeByte(word.confirmations)
            }
            output.writeInt(snapshot.transitions.size)
            for (edge in snapshot.transitions) {
                output.writeByte(edge.language.ordinal)
                output.writeUTF(edge.from)
                output.writeUTF(edge.to)
                output.writeByte(edge.count)
            }
        }
        val bytes = buffer.toByteArray()
        Files.createFile(staged)
        try {
            java.io.FileOutputStream(staged.toFile()).use { stream ->
                val output = DataOutputStream(stream)
                output.writeInt(MAGIC)
                output.writeInt(VERSION)
                output.writeInt(checksum(bytes, 0))
                output.write(bytes)
                output.flush()
                stream.fd.sync()
            }
            Files.move(staged, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(staged)
        }
    }

    private fun validate(snapshot: PersonalSnapshot) {
        require(snapshot.revision in 0 until Long.MAX_VALUE)
        val keys = hashSetOf<Pair<InputLanguage, String>>()
        require(snapshot.words.groupingBy { it.language }.eachCount().values.all { it <= PERSONAL_WORD_CAP })
        for (word in snapshot.words) {
            require(personalWord(word.spelling) && normalized(word.spelling) == word.spelling)
            val key = requireNotNull(personalKey(word.spelling))
            require(keys.add(word.language to key))
            val minimum = when (word.source) {
                null -> 1
                PersonalEntrySource.MANUAL -> 0
                PersonalEntrySource.AUTOMATIC -> PersonalLearningDictionary.AUTO_THRESHOLD
            }
            require(word.confirmations in minimum..PERSONAL_COUNT_CAP)
        }
        val edges = hashSetOf<Triple<InputLanguage, String, String>>()
        require(snapshot.transitions.groupingBy { it.language }.eachCount().values.all { it <= PERSONAL_TRANSITION_CAP })
        for (edge in snapshot.transitions) {
            require(edge.count in 1..PERSONAL_COUNT_CAP && edges.add(Triple(edge.language, edge.from, edge.to)))
            require(edge.language to edge.from in keys && edge.language to edge.to in keys)
        }
    }

    private fun DataInputStream.count(cap: Int): Int =
        readInt().also { require(it in 0..cap * InputLanguage.entries.size) }

    private fun decodeSource(value: Int): PersonalEntrySource? = when (value) {
        0 -> null
        1 -> PersonalEntrySource.MANUAL
        2 -> PersonalEntrySource.AUTOMATIC
        else -> throw CorruptPersonalStore()
    }

    companion object {
        private val processLock = Any()
        private const val MAGIC = 0x46425044 // FBPD
        private const val VERSION = 1
        private const val MAX_BYTES = 5 * 1024 * 1024

        private fun checksum(bytes: ByteArray, offset: Int) =
            CRC32().apply { update(bytes, offset, bytes.size - offset) }.value.toInt()
    }
}
