package com.flexyboard.app.engine

import android.content.Context
import flexyboard.engine.*
import java.io.File
import java.io.IOException

internal fun kotlinPersonalStore(context: Context) =
    JvmPersonalStore(File(context.filesDir, "kotlin-personal.bin").toPath())

internal fun variantDictionary(context: Context, tag: String): UserDictionary {
    val language = InputLanguage.entries.single { it.tag == tag }
    val store = kotlinPersonalStore(context)

    fun PersonalSnapshot.visible() = words.filter { it.language == language && it.source != null }
        .associate { it.spelling to if (it.source == PersonalEntrySource.MANUAL) WordOrigin.MANUAL else WordOrigin.LEARNED }

    fun replace(update: (PersonalSnapshot) -> PersonalSnapshot) {
        repeat(4) {
            val current = store.load()
            val next = update(current)
            if (next == current || store.replace(current.revision, next.copy(revision = current.revision + 1))) return
        }
        throw IOException("Personal dictionary changed during update")
    }

    return UserDictionary(
        read = { store.load().visible() },
        update = { change ->
            replace { snapshot ->
                val old = snapshot.visible()
                val updated = old.toMutableMap().also(change)
                val keys = updated.keys.map(::comparisonKey)
                if (keys.distinct().size != keys.size || updated.keys.any { !personalWord(it) }) {
                    throw IOException("Invalid or duplicate spelling")
                }
                val removed = (old.keys - updated.keys).map(::comparisonKey).toSet()
                val added = updated.filterKeys { it !in old }
                val addedKeys = added.keys.map(::comparisonKey).toSet()
                val retained = snapshot.words.filterNot {
                    it.language == language && comparisonKey(it.spelling) in (removed + addedKeys)
                }
                val words = retained + added.keys.map { PersonalUsage(language, normalized(it), PersonalEntrySource.MANUAL, 0) }
                if (words.size > PERSONAL_WORD_CAP) throw IOException("Personal dictionary is full")
                snapshot.copy(words = words, transitions = snapshot.transitions.filterNot {
                    it.language == language && (it.from in removed || it.to in removed)
                })
            }
        },
        clearAll = {
            replace { snapshot ->
                snapshot.copy(words = snapshot.words.filterNot { it.language == language },
                    transitions = snapshot.transitions.filterNot { it.language == language })
            }
        },
    )
}
