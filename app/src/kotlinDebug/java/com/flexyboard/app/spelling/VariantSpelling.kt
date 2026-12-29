package com.flexyboard.app.spelling

import android.content.res.AssetManager
import com.flexyboard.app.engine.openModel
import flexyboard.engine.InputLanguage
import flexyboard.engine.languageKey

internal fun loadSpellingVocabulary(assets: AssetManager, language: SpellingLanguage): SpellingVocabulary? {
    val tag = if (language == SpellingLanguage.RUSSIAN) InputLanguage.RU else InputLanguage.EN
    val pack = runCatching { assets.openModel(tag) }.getOrNull() ?: return null
    return SpellingVocabulary { pack.words.find(languageKey(it)) >= 0 }
}
