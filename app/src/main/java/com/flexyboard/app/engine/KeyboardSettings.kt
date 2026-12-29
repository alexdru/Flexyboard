package com.flexyboard.app.engine

import android.content.Context
import android.util.AtomicFile
import com.flexyboard.app.extensions.ExtensionSettings
import com.flexyboard.app.extensions.decodeExtensions
import com.flexyboard.app.extensions.encode
import com.flexyboard.app.ui.theme.ThemeMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

/** Stable storage keys and multipliers for the existing distance and velocity gates. */
enum class SwipeSensitivity(val id: String, val thresholdFactor: Float) {
    LOWER("lower", 1.2f), STANDARD("standard", 1f), HIGHER("higher", .8f);

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: STANDARD
    }
}

enum class AppLanguage(val tag: String) {
    SYSTEM(""), ENGLISH("en"), RUSSIAN("ru");

    companion object {
        fun fromTag(tag: String?) = entries.firstOrNull { it.tag == tag?.substringBefore('-') } ?: SYSTEM
    }
}

data class NativeTypingOptions(
    val doubleSpacePunctuation: Boolean = true,
    val tripleSpaceAddsSpace: Boolean = true,
    val backspaceUndo: Boolean = false,
    val wordLearning: Boolean = true,
    val manualWordAdds: Boolean = true
)

/** Available packs are immutable; the user's ordered enabled pool is independent. */
data class KeyboardSettings(
    val enabled: List<String> = Languages.all.filter { it.availability == PackAvailability.BUILT_IN }.map { it.tag },
    val active: String = "en-US",
    val languageGesture: Boolean = true,
    val typingGesture: Boolean = true,
    val dragHold: Boolean = false,
    val backspaceUndo: Boolean = false,
    val repeatedPunctuation: Boolean = false,
    val doubleSpacePunctuation: Boolean = true,
    val swipeSensitivity: SwipeSensitivity = SwipeSensitivity.STANDARD,
    val autocorrection: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val onboardingComplete: Boolean = false,
    val appearance: KeyboardAppearance = KeyboardAppearance(),
    val haptics: HapticSettings = HapticSettings(),
    val legacyAppLanguage: AppLanguage = AppLanguage.SYSTEM,
    val extensions: ExtensionSettings? = null,
    val wordLearning: Boolean = true,
    val manualWordAdds: Boolean = true,
    val saferCorrection: Boolean = true
) {
    val extensionBar get() = extensions ?: ExtensionSettings.fromToolbar(appearance.toolbar)

    fun editExtensions(change: (ExtensionSettings) -> ExtensionSettings): KeyboardSettings =
        copy(extensions = change(extensionBar).normalized())

    fun normalized(): KeyboardSettings {
        val pool = enabled.filter { tag -> Languages.all.any { it.tag == tag && it.availability == PackAvailability.BUILT_IN } }
            .distinct().ifEmpty { listOf("en-US") }
        return copy(enabled = pool, active = active.takeIf { it in pool } ?: pool.first(),
            appearance = appearance.normalized(), extensions = extensions?.normalized())
    }
    /** An in-app keyboard language choice must still be in the current local pool. */
    fun withActiveLanguage(tag: String?): KeyboardSettings? {
        val state = normalized()
        return tag?.takeIf { it in state.enabled }?.let { state.copy(active = it) }
    }
    fun next(forward: Boolean): String {
        val state = normalized()
        val index = state.enabled.indexOf(state.active)
        return state.enabled[(index + (if (forward) 1 else -1) + state.enabled.size) % state.enabled.size]
    }
    fun resetInput() = KeyboardSettings(
        enabled = enabled, active = active, themeMode = themeMode,
        dynamicColor = dynamicColor, onboardingComplete = onboardingComplete,
        appearance = appearance, haptics = haptics, legacyAppLanguage = legacyAppLanguage, extensions = extensions
    )

    val nativeOptions get() = NativeTypingOptions(
        doubleSpacePunctuation, tripleSpaceAddsSpace, backspaceUndo, wordLearning, manualWordAdds
    )

    // Original "keep adding punctuation" is the inverse of this native key.
    val tripleSpaceAddsSpace get() = !repeatedPunctuation
}

/** AtomicFile with a cross-process lock for read-modify-write and recovery. */
class KeyboardSettingsStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "keyboard-settings.json"))
    private val lockFile = File(context.filesDir, "keyboard-settings.lock")
    private val legacy = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(): KeyboardSettings = locked { read() }

    fun update(change: (KeyboardSettings) -> KeyboardSettings): KeyboardSettings = locked {
        val current = read()
        val updated = change(current).normalized()
        if (updated != current) write(updated)
        updated
    }

    fun save(settings: KeyboardSettings) { locked { write(settings.normalized()) } }

    private fun read(): KeyboardSettings {
        val legacyLanguage = legacy.all["language"] as? String ?: "en-US"
        return try {
            file.openRead().bufferedReader(Charsets.UTF_8).use {
                decodeKeyboardSettings(JSONObject(it.readText()), legacyLanguage)
            }
        } catch (missing: java.io.FileNotFoundException) {
            if (file.baseFile.exists()) throw missing
            KeyboardSettings(active = legacyLanguage).normalized()
        } catch (_: org.json.JSONException) {
            KeyboardSettings(active = legacyLanguage).normalized()
        }
    }

    private fun write(settings: KeyboardSettings) {
        val bytes = encodeKeyboardSettings(settings).toString().toByteArray(Charsets.UTF_8)
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (failure: Throwable) {
            file.failWrite(stream)
            throw failure
        }
    }

    private fun <T> locked(action: () -> T): T = synchronized(processLock) {
        RandomAccessFile(lockFile, "rw").use { lock ->
            lock.channel.lock().use { action() }
        }
    }

    private companion object { val processLock = Any() }
}

internal fun decodeKeyboardSettings(json: JSONObject, legacyLanguage: String): KeyboardSettings {
    val defaults = KeyboardSettings(active = legacyLanguage)
    val enabled = json.optJSONArray("enabled")?.let { list ->
        (0 until list.length()).mapNotNull { list.opt(it) as? String }
    }
    return KeyboardSettings(
        enabled = enabled ?: defaults.enabled,
        active = json.opt("active") as? String ?: defaults.active,
        languageGesture = json.optBoolean("languageGesture", defaults.languageGesture),
        typingGesture = json.optBoolean("typingGesture", defaults.typingGesture),
        dragHold = json.optBoolean("dragHold", defaults.dragHold),
        // Older versions wrote this key even when the value came from their default.
        // Preserve stored choices because their origin cannot be determined.
        backspaceUndo = json.optBoolean("backspaceUndo", defaults.backspaceUndo),
        repeatedPunctuation = json.optBoolean("repeatedPunctuation", defaults.repeatedPunctuation),
        doubleSpacePunctuation = json.optBoolean("doubleSpacePunctuation", defaults.doubleSpacePunctuation),
        swipeSensitivity = SwipeSensitivity.fromId(json.opt("swipeSensitivity") as? String),
        autocorrection = json.optBoolean("autocorrection", defaults.autocorrection),
        themeMode = ThemeMode.fromId(json.opt("themeMode") as? String),
        dynamicColor = json.optBoolean("dynamicColor", defaults.dynamicColor),
        onboardingComplete = json.optBoolean("onboardingComplete", defaults.onboardingComplete),
        appearance = decodeAppearance(json.optJSONObject("keyboardAppearance")),
        haptics = decodeHaptics(json.optJSONObject("haptics")),
        legacyAppLanguage = AppLanguage.fromTag(json.opt("legacyAppLanguage") as? String),
        extensions = json.optJSONObject("extensions")?.let(::decodeExtensions),
        wordLearning = json.optBoolean("wordLearning", defaults.wordLearning),
        manualWordAdds = json.optBoolean("manualWordAdds", defaults.manualWordAdds),
        saferCorrection = json.optBoolean("saferCorrection", defaults.saferCorrection)
    ).normalized()
}

internal fun encodeKeyboardSettings(state: KeyboardSettings): JSONObject =
    JSONObject().put("enabled", JSONArray(state.enabled)).put("active", state.active)
        .put("languageGesture", state.languageGesture).put("typingGesture", state.typingGesture)
        .put("dragHold", state.dragHold).put("backspaceUndo", state.backspaceUndo)
        .put("repeatedPunctuation", state.repeatedPunctuation).put("doubleSpacePunctuation", state.doubleSpacePunctuation)
        .put("swipeSensitivity", state.swipeSensitivity.id).put("autocorrection", state.autocorrection)
        .put("themeMode", state.themeMode.id).put("dynamicColor", state.dynamicColor)
        .put("onboardingComplete", state.onboardingComplete)
        .put("keyboardAppearance", state.appearance.encode()).put("haptics", state.haptics.encode())
        .put("legacyAppLanguage", state.legacyAppLanguage.tag.takeIf(String::isNotEmpty))
        .put("extensions", state.extensions?.encode())
        .put("wordLearning", state.wordLearning).put("manualWordAdds", state.manualWordAdds)
        .put("saferCorrection", state.saferCorrection)
