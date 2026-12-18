@file:Suppress("UNUSED_PARAMETER")
package com.flexyboard.app.diagnostics

import android.content.Context
import java.io.PrintWriter

/** Release has no recorder and cannot enable experimental settings or geometry. */
object InputDiagnostics {
    const val enabled = false
    const val compatibilityEnabled = false
    fun bind(context: Context, isFixture: Boolean, compatibilityPackage: String? = null) {}
    fun record(name: String, vararg values: Number) {}
    fun shownSuggestions(words: List<String>) {}
    fun dump(out: PrintWriter) {}
    fun dictionary(words: Set<String>, privateField: Boolean,
        knowsWord: (String) -> Boolean, wordType: (String) -> Int) {}
    fun dictionaryDirectory(context: Context): java.io.File? = null
    fun removeSynthetic(action: String) = false
    fun language(default: String) = default
    fun panelHeight(default: Int) = default
    fun punctuation(default: Int) = default
    fun legacyLayout(default: Boolean) = default
    fun tripleSpace(default: Boolean) = default
    fun tripleSpaceOverride(): Boolean? = null
    fun dragHold(default: Boolean) = default
    fun gestureLength(default: Float) = default
    fun noisePreference(key: String?, owner: Int, active: Boolean, privateField: Boolean,
        admitted: Boolean, changed: () -> Boolean) {}
}
