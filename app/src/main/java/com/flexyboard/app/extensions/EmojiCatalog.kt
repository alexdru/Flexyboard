package com.flexyboard.app.extensions

import android.content.Context
import com.flexyboard.app.R
import java.text.Normalizer
import java.util.Locale

internal enum class EmojiCategory(val label: Int, val symbol: String) {
    SMILEYS(R.string.emoji_smileys, "😀"),
    PEOPLE(R.string.emoji_people, "👋"),
    ANIMALS(R.string.emoji_animals, "🐶"),
    FOOD(R.string.emoji_food, "🍎"),
    TRAVEL(R.string.emoji_travel, "🚗"),
    ACTIVITIES(R.string.emoji_activities, "⚽"),
    OBJECTS(R.string.emoji_objects, "💡"),
    SYMBOLS(R.string.emoji_symbols, "❤️"),
    FLAGS(R.string.emoji_flags, "🏁")
}

internal data class EmojiEntry(
    val category: EmojiCategory,
    val glyph: String,
    val base: String,
    val genderBase: String,
    val english: String,
    val russian: String,
    val keywords: String
) {
    fun name(locale: Locale) = if (locale.language == "ru") russian.ifEmpty { english } else english
    fun tone(): Int {
        val modifiers = glyph.codePoints().filter { it in 0x1F3FB..0x1F3FF }.distinct().toArray()
        return if (modifiers.size == 1) modifiers[0] - 0x1F3FA else 0
    }

    private val searchable = normalize("$english $russian $keywords")
    fun matches(tokens: List<String>) = tokens.all { it in searchable }
}

internal class EmojiCatalog private constructor(val all: List<EmojiEntry>) {
    val byGlyph = all.associateBy { it.glyph }
    val bases = all.filter { it.base.isEmpty() }
    val categories = bases.groupBy { it.category }
    private val toned = all.filter { it.base.isNotEmpty() }.groupBy { it.base }
    private val gendered = all.filter { it.genderBase.isNotEmpty() }.groupBy { it.genderBase }

    fun search(query: String): List<EmojiEntry> {
        val tokens = normalize(query).split(' ').filter(String::isNotEmpty)
        val direct = byGlyph[query.trim()]
        if (tokens.isEmpty()) return listOfNotNull(direct)
        return bases.filter { it.matches(tokens) || it == direct }
    }

    fun variants(entry: EmojiEntry): List<EmojiEntry> {
        val base = byGlyph[entry.base] ?: entry
        val neutral = byGlyph[base.genderBase] ?: base
        return (listOf(neutral) + gendered[neutral.glyph].orEmpty()).flatMap {
            listOf(it) + toned[it.glyph].orEmpty()
        }.distinctBy { it.glyph }
    }

    fun preferred(entry: EmojiEntry, tone: Int): EmojiEntry =
        if (tone == 0 || entry.base.isNotEmpty()) entry
        else toned[entry.glyph].orEmpty().firstOrNull { it.tone() == tone } ?: entry

    companion object {
        const val ASSET = "emoji/catalog.tsv"
        fun load(context: Context): EmojiCatalog = context.assets.open(ASSET)
            .bufferedReader(Charsets.UTF_8).use(::parse)

        fun parse(source: java.io.BufferedReader): EmojiCatalog {
            val entries = source.lineSequence().filter(String::isNotBlank).map { line ->
                val row = line.split('\t', limit = 8)
                require(row.size == 8 && row[1].isNotEmpty())
                EmojiEntry(EmojiCategory.entries[row[0].toInt()], row[1], row[2],
                    row[3], row[4], row[5], "${row[6]} ${row[7]}")
            }.toList()
            val catalog = EmojiCatalog(entries)
            require(entries.size == catalog.byGlyph.size && entries.all {
                (it.base.isEmpty() || it.base in catalog.byGlyph) &&
                    (it.genderBase.isEmpty() || it.genderBase in catalog.byGlyph)
            })
            return catalog
        }
    }
}

private val nonWords = Regex("[^\\p{L}\\p{N}]+")
private fun normalize(input: String): String = Normalizer.normalize(input, Normalizer.Form.NFKC)
    .lowercase(Locale.ROOT).replace('ё', 'е').replace(nonWords, " ").trim()
