package com.flexyboard.app.spelling

import android.content.res.AssetManager

internal fun loadSpellingVocabulary(assets: AssetManager, language: SpellingLanguage): SpellingVocabulary =
    assets.open("spelling/" + language.tag + ".lex").use(SpellingLexicon::read)
