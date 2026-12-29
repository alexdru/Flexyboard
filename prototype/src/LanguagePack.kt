package flexyboard.engine

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import kotlin.math.min

internal fun languageKey(text: String) = comparisonKey(text).replace('’', '\'')

private const val MAGIC = 0x464c4d31 // FLM1
private const val HEADER = 40
private const val MAX_BYTES = 192 * 1024 * 1024
private const val MAX_WORD_BYTES = 256
private val localeTag = Regex("[a-z]{2,3}(?:-[A-Za-z0-9]{2,8}){0,3}")

internal class WordTable(
    private val dictionary: PackedWords,
    private val subset: IntArray? = null,
) {
    val size get() = subset?.size ?: dictionary.size

    fun id(index: Int) = subset?.get(index) ?: index
    fun length(index: Int) = dictionary.length(id(index))
    fun scalar(index: Int, byteOffset: Int) = dictionary.scalar(id(index), byteOffset)

    // At a shared prefix, the next scalar is monotone. An exact leaf sorts first.
    fun lowerScalar(from: Int, to: Int, byteOffset: Int, target: Int): Int {
        var low = from
        var high = to
        while (low < high) {
            val middle = (low + high) ushr 1
            if (scalar(middle, byteOffset) < target) low = middle + 1 else high = middle
        }
        return low
    }
}

internal fun utf8Length(scalar: Int) = when {
    scalar < 0x80 -> 1
    scalar < 0x800 -> 2
    scalar < 0x10000 -> 3
    else -> 4
}

internal class PackedWords(
    private val storage: ByteBuffer,
    private val offsets: Int,
    private val pool: Int,
    val size: Int,
    poolSize: Int,
) {
    private fun offset(index: Int) = storage.getInt(offsets + index * Int.SIZE_BYTES)
    fun length(id: Int) = offset(id + 1) - offset(id)
    private fun byte(at: Int) = storage.get(pool + at).toInt() and 255

    init {
        require(offset(0) == 0 && offset(size) == poolSize)
        for (index in 0 until size) {
            val start = offset(index)
            val end = offset(index + 1)
            require(start >= 0 && end <= poolSize && end - start in 1..MAX_WORD_BYTES)
            if (index > 0) require(compare(index - 1, start, end) < 0)
            var cursor = start
            while (cursor < end) {
                val lead = byte(cursor)
                val width = when (lead) {
                    in 1..0x7f -> 1
                    in 0xc2..0xdf -> 2
                    in 0xe0..0xef -> 3
                    in 0xf0..0xf4 -> 4
                    else -> throw IllegalArgumentException("Invalid UTF-8 lead byte")
                }
                require(width <= end - cursor)
                for (tail in 1 until width) require(byte(cursor + tail) in 0x80..0xbf)
                val value = decode(cursor, width)
                require(value !in 0xd800..0xdfff && value <= 0x10ffff && utf8Length(value) == width)
                cursor += width
            }
        }
    }

    private fun compare(previous: Int, otherStart: Int, otherEnd: Int): Int {
        val start = offset(previous)
        val count = min(offset(previous + 1) - start, otherEnd - otherStart)
        for (i in 0 until count) {
            val difference = byte(start + i) - byte(otherStart + i)
            if (difference != 0) return difference
        }
        return length(previous) - (otherEnd - otherStart)
    }

    private fun decode(at: Int, width: Int): Int {
        if (width == 1) return byte(at)
        var code = byte(at) and (0x7f shr width)
        for (i in 1 until width) code = (code shl 6) or (byte(at + i) and 63)
        return code
    }

    fun scalar(id: Int, byteOffset: Int): Int {
        val at = offset(id) + byteOffset
        if (at == offset(id + 1)) return -1
        val lead = byte(at)
        val width = when {
            lead < 0x80 -> 1
            lead < 0xe0 -> 2
            lead < 0xf0 -> 3
            else -> 4
        }
        return decode(at, width)
    }

    fun spelling(id: Int): String {
        val result = ByteArray(length(id))
        storage.duplicate().apply { position(pool + offset(id)) }.get(result)
        return String(result, UTF_8)
    }

    fun lower(key: ByteArray): Int {
        var left = 0
        var right = size
        while (left < right) {
            val middle = (left + right) ushr 1
            if (compare(middle, key) < 0) left = middle + 1 else right = middle
        }
        return left
    }

    private fun compare(id: Int, key: ByteArray): Int {
        val start = offset(id)
        val length = length(id)
        for (i in 0 until min(length, key.size)) {
            val diff = byte(start + i) - (key[i].toInt() and 255)
            if (diff != 0) return diff
        }
        return length - key.size
    }

    fun startsWith(id: Int, key: ByteArray): Boolean {
        if (length(id) < key.size) return false
        val start = offset(id)
        return key.indices.all { i -> byte(start + i) == (key[i].toInt() and 255) }
    }

    fun find(key: String): Int {
        val bytes = key.toByteArray(UTF_8)
        val index = lower(bytes)
        return if (index < size && compare(index, bytes) == 0) index else -1
    }
}

internal class CountTable(
    private val storage: ByteBuffer,
    private val start: Int,
    val size: Int,
    val order: Int,
    vocabulary: Int,
) {
    private val width = (order + 1) * Int.SIZE_BYTES
    fun value(row: Int, column: Int) = storage.getInt(start + row * width + column * Int.SIZE_BYTES)
    fun word(row: Int) = value(row, order - 1)
    fun count(row: Int) = value(row, order)

    fun unigramCount(id: Int): Int {
        var low = 0
        var high = size
        while (low < high) {
            val middle = (low + high) ushr 1
            val candidate = word(middle)
            if (candidate == id) return count(middle)
            if (candidate < id) low = middle + 1 else high = middle
        }
        return 0
    }

    init {
        for (row in 0 until size) {
            require(count(row) > 0)
            var comparison = 0
            for (column in 0 until order) {
                val id = value(row, column)
                require(id in 0 until vocabulary)
                if (row > 0 && comparison == 0) comparison = id.compareTo(value(row - 1, column))
            }
            require(row == 0 || comparison > 0)
        }
    }

    fun range(vararg prefix: Int): IntRange {
        fun lower(upper: Boolean): Int {
            var left = 0
            var right = size
            while (left < right) {
                val middle = (left + right) ushr 1
                var cmp = 0
                for (column in prefix.indices) {
                    cmp = value(middle, column).compareTo(prefix[column])
                    if (cmp != 0) break
                }
                if (cmp < 0 || upper && cmp == 0) left = middle + 1 else right = middle
            }
            return left
        }
        return lower(false) until lower(true)
    }
}

/** FLM1 is an offline, immutable, bounded file. Expected SHA-256 may come from a trusted catalog. */
class LanguagePack private constructor(
    val tag: String,
    val byteSize: Int,
    internal val words: PackedWords,
    internal val unigrams: CountTable,
    internal val bigrams: CountTable,
    internal val trigrams: CountTable,
) {
    val vocabularySize get() = words.size
    val frequencies get() = unigrams.size
    val bigramCount get() = bigrams.size
    val trigramCount get() = trigrams.size

    companion object {
        fun open(path: Path, expectedSha256: String? = null): LanguagePack =
            Files.newInputStream(path).use { input ->
                val length = Files.size(path)
                require(length in HEADER.toLong()..MAX_BYTES.toLong()) { "Invalid pack size" }
                val bytes = ByteArray(length.toInt())
                java.io.DataInputStream(input).readFully(bytes)
                require(input.read() == -1)
                decode(bytes, expectedSha256)
            }

        internal fun decode(bytes: ByteArray, expectedSha256: String? = null): LanguagePack {
            return parse(ByteBuffer.wrap(bytes).asReadOnlyBuffer(), expectedSha256)
        }

        /** Read the declared, bounded FLM1 byte length before allocating the payload. */
        fun open(stream: java.io.InputStream, expectedSha256: String): LanguagePack {
            val header = ByteArray(HEADER)
            java.io.DataInputStream(stream).let { input ->
                input.readFully(header)
                val metadata = ByteBuffer.wrap(header)
                require(metadata.int == MAGIC)
                val size = metadata.int
                require(size in 1..MAX_BYTES - HEADER)
                val bytes = header.copyOf(HEADER + size)
                input.readFully(bytes, HEADER, size)
                require(input.read() == -1)
                return decode(bytes, expectedSha256)
            }
        }

        /** The verified file must remain immutable for the mapping's lifetime. Replace by renaming a new file. */
        fun mapImmutable(path: Path, expectedSha256: String): LanguagePack =
            FileChannel.open(path, StandardOpenOption.READ).use { channel ->
                val length = channel.size()
                require(length in HEADER.toLong()..MAX_BYTES.toLong()) { "Invalid pack size" }
                parse(channel.map(FileChannel.MapMode.READ_ONLY, 0, length), expectedSha256)
            }

        private fun parse(data: ByteBuffer, expectedSha256: String?): LanguagePack {
            val size = data.limit()
            require(size in HEADER..MAX_BYTES)
            require(data.int == MAGIC && data.int == size - HEADER) { "Invalid FLM1 header" }
            val hash = MessageDigest.getInstance("SHA-256")
            val digest = ByteArray(32).also(data::get)
            hash.update(data.slice())
            require(MessageDigest.isEqual(digest, hash.digest())) { "Corrupt FLM1 payload" }
            if (expectedSha256 != null) {
                hash.update(data.duplicate().apply { position(0) })
                val actual = hash.digest().joinToString("") { "%02x".format(it) }
                require(expectedSha256 == actual) { "Unexpected pack SHA-256" }
            }
            val tagSize = data.get().toInt()
            require(tagSize in 2..40 && data.remaining() >= tagSize + 8)
            val tag = String(ByteArray(tagSize).also(data::get), UTF_8)
            require(localeTag.matches(tag)) { "Invalid language tag" }
            val words = data.int
            val poolSize = data.int
            require(words in 1..5_000_000 && poolSize in words..data.remaining())
            require((words + 1L) * 4 + poolSize <= data.remaining())
            val offsets = data.position()
            val pool = offsets + (words + 1) * 4
            val lexicon = PackedWords(data, offsets, pool, words, poolSize)
            data.position(pool + poolSize)

            fun readCounts(order: Int): CountTable {
                require(data.remaining() >= 4)
                val count = data.int
                val width = (order + 1) * Int.SIZE_BYTES
                require(count in 0..data.remaining() / width)
                val start = data.position()
                data.position(start + count * width)
                return CountTable(data, start, count, order, words)
            }
            val unigram = readCounts(1)
            val bigram = readCounts(2)
            val trigram = readCounts(3)
            require(!data.hasRemaining()) { "Unexpected bytes following FLM1 sections" }
            return LanguagePack(tag, size, lexicon, unigram, bigram, trigram)
        }
    }
}
