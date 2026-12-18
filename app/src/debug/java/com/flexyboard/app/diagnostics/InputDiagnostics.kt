package com.flexyboard.app.diagnostics

import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter

/** Numeric-only, in-memory trace, admitted exclusively by the emulator fixture editor. */
object InputDiagnostics {
    val enabled get() = fixture
    private var fixture = false
    private var compatibility = false
    val compatibilityEnabled get() = compatibility
    private var compatibilityProbe: JSONObject? = null
    private var privateWordShown = false
    fun shownSuggestions(words: List<String>) {
        if (compatibility && words.any { it.contains("securewordzx", true) }) privateWordShown = true
    }
    var forceEnglish = true
    var isolatedWords: String? = null
    var heightOverride = 0
    var punctuationOverride = -1
    var tripleSpaceOverride: Boolean? = null
    var legacyLayoutOverride: Boolean? = null
    var dragHoldOverride = false
    var gestureLengthOverride: Float? = null
    private var entries = JSONArray()
    private var generation = -1L
    private fun controls(context: Context) = File(context.filesDir, "parity-controls.json")
    fun saveControls(context: Context) {
        check(Build.HARDWARE == "ranchu")
        controls(context).writeText(JSONObject().put("height", heightOverride)
            .put("punctuation", punctuationOverride).put("tripleSpace", tripleSpaceOverride)
            .put("forceEnglish", forceEnglish).put("legacyLayout", legacyLayoutOverride)
            .put("isolatedWords", isolatedWords)
            .put("dragHold", dragHoldOverride).put("gestureLength", gestureLengthOverride)
            .put("generation", SystemClock.elapsedRealtimeNanos()).toString())
    }
    fun bind(context: Context, isFixture: Boolean, compatibilityPackage: String? = null) {
        val wasCompatibility = compatibility
        compatibility = Build.HARDWARE == "ranchu" && compatibilityPackage == "com.flexyboard.editorfixture" &&
            context.packageManager.checkSignatures(context.packageName, compatibilityPackage) == android.content.pm.PackageManager.SIGNATURE_MATCH
        if (compatibility && !wasCompatibility) clear()
        compatibilityProbe = null
        privateWordShown = false
        fixture = isFixture && Build.HARDWARE == "ranchu"
        if (!fixture) return
        val file = controls(context)
        val json = if (file.isFile) JSONObject(file.readText()) else JSONObject()
        isolatedWords = json.optString("isolatedWords").takeIf { it.matches(WORD_FIXTURE_ID) }
        forceEnglish = json.optBoolean("forceEnglish", true)
        heightOverride = json.optInt("height", 0)
        punctuationOverride = json.optInt("punctuation", -1)
        tripleSpaceOverride = if (json.has("tripleSpace")) json.getBoolean("tripleSpace") else null
        legacyLayoutOverride = if (json.has("legacyLayout")) json.getBoolean("legacyLayout") else null
        dragHoldOverride = json.optBoolean("dragHold", false)
        gestureLengthOverride = json.optDouble("gestureLength").toFloat().takeIf { it in .1f..3f }
        val nextGeneration = json.optLong("generation", 0L)
        if (nextGeneration != generation) { generation = nextGeneration; clear() }
    }
    fun record(name: String, vararg values: Number) {
        if ((fixture || compatibility) && entries.length() < 50000) entries.put(JSONObject()
            .put("uptimeMs", SystemClock.uptimeMillis()).put("boundary", name)
            .put("values", JSONArray(values.toList())))
    }
    private val WORD_FIXTURE_ID = Regex("[a-z0-9-]{1,48}")

    fun dictionaryDirectory(context: Context): File? =
        if (fixture) fixtureDictionaryDirectory(context) else null

    fun fixtureDictionaryDirectory(context: Context): File? =
        isolatedWords?.takeIf { it.matches(WORD_FIXTURE_ID) }?.let { File(context.cacheDir, "fixture-words-$it") }

    fun removeSynthetic(action: String) = fixture && action == "com.flexyboard.fixture.removeSynthetic"
    fun dictionary(words: Set<String>, privateField: Boolean,
        knowsWord: (String) -> Boolean, wordType: (String) -> Int) {
        if (compatibility) {
            val word = "securewordzx"
            compatibilityProbe = JSONObject().put("privateField", privateField)
                .put("privateWordShownInSuggestions", privateWordShown)
                .put("stored", words.any { it.equals(word, true) })
                .put("nativeLower", knowsWord(word))
                .put("nativeTitle", knowsWord(word.replaceFirstChar { it.uppercase() }))
                .put("wordType", wordType(word))
        }
        if (!fixture) return
        for ((index, word) in listOf("qevzuntral", "florptastic", "жавпуксент", "zulqentrax").withIndex()) {
            record("dictionary.probe", index, if (words.any { it.equals(word, true) }) 1 else 0,
                if (knowsWord(word)) 1 else 0, wordType(word),
                if (knowsWord(word.replaceFirstChar { it.uppercase() })) 1 else 0)
        }
    }
    fun clear() { entries = JSONArray() }
    fun snapshot(): JSONArray = JSONArray(entries.toString())
    fun dump(out: PrintWriter) {
        if (compatibility) {
            compatibilityProbe?.let { out.println("FlexyboardCompatibilityProbe=" + it) }
            out.println("FlexyboardCompatibilityTrace=" + entries)
        }
        if (fixture) out.println("FlexyboardParityTrace=" + JSONObject()
            .put("pid", Process.myPid()).put("entries", entries))
    }
    fun language(default: String) = if (fixture && forceEnglish) "en-US" else default
    fun panelHeight(default: Int) = if (fixture && heightOverride in 500..700) heightOverride else default
    fun punctuation(default: Int) = if (fixture && punctuationOverride in 0..2) punctuationOverride else default
    fun legacyLayout(default: Boolean) = if (fixture) legacyLayoutOverride ?: default else default
    fun tripleSpace(default: Boolean) = if (fixture) tripleSpaceOverride ?: default else default
    fun tripleSpaceOverride(): Boolean? = if (fixture) tripleSpaceOverride else null
    fun dragHold(default: Boolean) = if (fixture) dragHoldOverride else default
    fun gestureLength(default: Float) = if (fixture) gestureLengthOverride ?: default else default

    private val noiseKeys = listOf("en-US", "ru-RU").flatMap { locale ->
        listOf("mean_x", "mean_y", "std_x", "std_y").map { "${locale}noise_$it" }
    }

    fun noisePreference(key: String?, owner: Int, active: Boolean, privateField: Boolean,
        admitted: Boolean, changed: () -> Boolean) {
        val index = noiseKeys.indexOf(key ?: return)
        if (index < 0) return
        record("preference.noiseWrite", index, owner, if (active) 1 else 0, if (privateField) 1 else 0,
            if (admitted) 1 else 0, if (admitted && changed()) 1 else 0)
    }
}
