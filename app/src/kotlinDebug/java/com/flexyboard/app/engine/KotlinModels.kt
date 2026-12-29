package com.flexyboard.app.engine

import android.content.Context
import android.content.res.AssetManager
import android.os.SystemClock
import com.flexyboard.app.diagnostics.InputDiagnostics
import flexyboard.engine.*
import kotlinx.coroutines.*

internal class KotlinModels(context: Context) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val models = mutableMapOf<InputLanguage, List<IndexedLanguageModel>>()
    private val assets = context.assets

    init {
        for (language in InputLanguage.entries) scope.launch {
            val result = withContext(Dispatchers.IO) {
                val started = SystemClock.elapsedRealtimeNanos()
                val pack = runCatching {
                    assets.openModel(language)
                }.getOrNull()
                val loaded = pack?.let {
                    listOf(CorrectionProfile.BANDED, CorrectionProfile.SAFER).map { profile ->
                        IndexedLanguageModel(listOf(it), profiles = mapOf(language to profile))
                    }
                }
                InputDiagnostics.record("kotlin.model", language.ordinal,
                    SystemClock.elapsedRealtimeNanos() - started, pack?.byteSize ?: 0)
                loaded
            }
            if (result != null) models[language] = result
        }
    }

    /** The engine thread reads a complete index or literal mode while the loader is working. */
    fun forProfile(safer: Boolean): LanguageModel {
        val empty = IndexedLanguageModel(emptyList())
        fun model(language: InputLanguage) = models[language]?.get(if (safer) 1 else 0) ?: empty
        return object : LanguageModel, StaticLexicon, PersonalCandidateModel {
            override fun isReady(language: InputLanguage) = language in models
            override val lexicon get() = this
            override fun contains(language: InputLanguage, spelling: String) = model(language).contains(language, spelling)
            override fun complete(language: InputLanguage, prefix: String, limit: Int) =
                model(language).complete(language, prefix, limit)
            override fun boundary(query: WordQuery) = model(query.language).boundary(query)
            override fun boundary(query: WordQuery, personal: PersonalLexicon) = model(query.language).boundary(query, personal)
            override fun next(language: InputLanguage, previous: List<String>, limit: Int) =
                model(language).next(language, previous, limit)
            override fun next(language: InputLanguage, previous: List<String>, limit: Int, personal: PersonalLexicon) =
                model(language).next(language, previous, limit, personal)
        }
    }

    override fun close() {
        scope.cancel()
        models.clear()
    }
}

internal fun AssetManager.openModel(language: InputLanguage): LanguagePack {
    val path = "flm/" + language.tag
    val hash = open("$path.sha256").bufferedReader().use { it.readLine() }
    require(hash.matches(Regex("[0-9a-f]{64}")))
    return open("$path.flm").use { LanguagePack.open(it, hash) }.also { require(it.tag == language.tag) }
}
