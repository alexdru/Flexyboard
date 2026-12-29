package com.flexyboard.app.spelling

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

internal fun interface SpellingVocabulary {
    operator fun contains(word: String): Boolean
}

/** Immutable front-coded inventory. Every 32nd word starts a searchable block. */
internal class SpellingLexicon private constructor(
    private val offsets: IntArray,
    private val forms: ByteArray
) : SpellingVocabulary {
    override fun contains(word: String): Boolean {
        val key = word.toByteArray(Charsets.UTF_8)
        var low = 0
        var high = offsets.lastIndex
        while (low <= high) {
            val middle = (low + high) ushr 1
            val offset = offsets[middle]
            val difference = compare(key, forms, offset + 2, forms[offset + 1].toInt() and 255)
            if (difference == 0) return true
            if (difference > 0) low = middle + 1 else high = middle - 1
        }
        if (high < 0) return false
        val end = offsets.getOrElse(high + 1) { forms.size }
        var position = offsets[high]
        var decodedLength = 0
        val decoded = ByteArray(MAX_FORM_BYTES)
        while (position < end) {
            if (position + 2 > end) return false
            val prefix = forms[position++].toInt() and 255
            val suffix = forms[position++].toInt() and 255
            if (prefix > decodedLength || prefix + suffix > decoded.size || position + suffix > end) return false
            forms.copyInto(decoded, prefix, position, position + suffix)
            position += suffix
            decodedLength = prefix + suffix
            val difference = compare(key, decoded, 0, decodedLength)
            if (difference == 0) return true
            if (difference < 0) return false
        }
        return false
    }

    private fun compare(key: ByteArray, bytes: ByteArray, offset: Int, length: Int): Int {
        for (index in 0 until minOf(key.size, length)) {
            val difference = (key[index].toInt() and 255) - (bytes[offset + index].toInt() and 255)
            if (difference != 0) return difference
        }
        return key.size - length
    }

    companion object {
        private const val BLOCK_WORDS = 32
        private const val MAX_FORM_BYTES = 255
        private const val MAGIC = 0x46424c31 // FBL1

        fun read(input: InputStream): SpellingLexicon =
            DataInputStream(GZIPInputStream(input).buffered()).use { data ->
                if (data.readInt() != MAGIC) throw IOException("Unrecognized spelling lexicon")
                val words = data.readInt()
                val blocks = data.readInt()
                val size = data.readInt()
                if (words !in 1..3_000_000 || blocks != (words + BLOCK_WORDS - 1) / BLOCK_WORDS ||
                    size !in 3..(32 * 1024 * 1024)) throw IOException("Invalid spelling lexicon header")
                val offsets = IntArray(blocks) { data.readInt() }
                val forms = ByteArray(size).also(data::readFully)
                if (data.read() != -1) throw IOException("Unexpected spelling lexicon data")
                var previous = -1
                for (offset in offsets) {
                    if (offset <= previous || offset !in 0..size - 3 || forms[offset] != 0.toByte() ||
                        (forms[offset + 1].toInt() and 255) !in 1..size - offset - 2) {
                        throw IOException("Invalid spelling lexicon offset")
                    }
                    previous = offset
                }
                if (offsets.first() != 0) throw IOException("Invalid spelling lexicon first block")
                SpellingLexicon(offsets, forms)
            }
    }
}
