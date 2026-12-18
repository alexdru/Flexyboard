package com.flexyboard.app.comparison

import android.content.Context
import android.content.ContextWrapper
import android.text.InputType
import com.flexyboard.app.engine.KeyboardSettings
import com.flexyboard.app.engine.KeyboardSettingsStore
import com.flexyboard.app.engine.SwipeSensitivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors

internal object InputSettingsScenarios {
    private fun step(type: String, vararg fields: Pair<String, Any>) =
        JSONObject().put("type", type).apply { fields.forEach { (name, value) -> put(name, value) } }

    private fun checkPoint(name: String) = step("checkpoint", "name" to name)
    private fun key(key: String) = step("key", "key" to key)
    private fun word(text: String) = step("word", "text" to text)
    private fun settings(tag: String, vararg fields: Pair<String, Any>) =
        step("settings", "active" to tag, "enabled" to JSONArray(listOf(tag)), *fields)

    private fun scenario(id: String, steps: List<JSONObject>, initial: String = "") =
        JSONObject().put("id", id).put("initial", initial).put("actions", JSONArray(steps))

    private fun gesture(name: String, direction: String, span: Double, expected: String,
        vararg fields: Pair<String, Any>) = step("swipe", "probe" to name, "direction" to direction,
        "span" to span, "expected" to expected, "duration" to 75, "steps" to 5, *fields)

    fun create(landscape: Boolean): JSONArray {
        val scenarios = JSONArray()
        val languages = listOf("en-US", "ru-RU")
        for (tag in languages) for (level in SwipeSensitivity.entries) {
            val steps = mutableListOf(settings(tag, "swipeSensitivity" to level.id))
            for (direction in listOf("left", "right", "up", "down")) {
                for ((name, span) in listOf("short" to .092, "medium" to .112, "long" to .16)) {
                    val probe = "$direction-$name"
                    val expected = if (span > .1 * level.thresholdFactor) direction else "none"
                    steps += gesture(probe, direction, span, expected)
                    steps += checkPoint(probe)
                }
            }
            steps += gesture("slow-left", "left", .13, "none", "duration" to 720, "steps" to 12)
            steps += checkPoint("slow-left")
            steps += gesture("diagonal", "right", .16, "right", "dy" to -.2, "rowY" to .625)
            steps += checkPoint("diagonal")
            steps += gesture("space-left", "left", .16, "left", "rowY" to .875)
            steps += checkPoint("space-left")
            steps += gesture("edge-left", "left", .16, "left", "startX" to .97, "rowY" to .125)
            steps += checkPoint("edge-left")
            steps += gesture("tiny", "right", .014, "none")
            steps += checkPoint("tiny")
            steps += step("hold", "key" to "space", "duration" to 420)
            steps += checkPoint("hold-space")
            scenarios.put(scenario("gesture-${tag.take(2)}-${level.id}", steps,
                if (tag == "en-US") "one two" else "раз два"))
        }
        if (landscape) return scenarios

        for (tag in languages) for (enabled in listOf(true, false)) {
            val typo = if (tag == "en-US") "keybaord" else "првиет"
            val letter = if (tag == "en-US") "h" else "п"
            scenarios.put(scenario("correction-${tag.take(2)}-$enabled", listOf(
                settings(tag, "autocorrection" to enabled, "backspaceUndo" to true),
                word(typo), checkPoint("typed"), key("space"), checkPoint("space"),
                key("delete"), checkPoint("undo"), key(letter), key("period"),
                checkPoint("period"), key("enter")
            )))
            for (kind in listOf("password", "visible-password", "numeric-password", "no-suggestions",
                "no-learning", "email", "url", "web")) {
                val text = if (kind == "numeric-password") emptyList() else listOf(word(typo), key("space"))
                if (tag == "en-US") scenarios.put(scenario("field-$kind-$enabled",
                    listOf(settings(tag, "autocorrection" to enabled),
                        step("field", "kind" to kind, "noLearning" to (kind == "no-learning"))) + text))
            }
        }

        scenarios.put(scenario("candidate-en-off", listOf(settings("en-US", "autocorrection" to false),
            word("keybaord"), checkPoint("typed"), step("candidateExact", "text" to "keyboard"))))

        for (tag in languages) for (double in listOf(true, false)) for (repeat in listOf(true, false)) {
            val seed = if (tag == "en-US") "hello" else "привет"
            scenarios.put(scenario("punctuation-${tag.take(2)}-$double-$repeat", listOf(
                settings(tag, "doubleSpacePunctuation" to double, "repeatedPunctuation" to repeat),
                word(seed), step("spaceSeries"), key("period"), checkPoint("period"),
                step("swipe", "direction" to "right"), step("swipe", "direction" to "right"),
                checkPoint("right"), key("delete"), checkPoint("delete"),
                step("selection", "start" to 0, "end" to 2), key(seed.first().toString()),
                checkPoint("replace"), step("external", "text" to "", "start" to 0, "end" to 0), key("space")
            )))
        }
        for (enabled in listOf(true, false)) {
            scenarios.put(scenario("backspace-undo-$enabled", listOf(
                settings("en-US", "autocorrection" to true, "backspaceUndo" to enabled),
                word("keybaord"), key("space"), checkPoint("corrected"), key("delete")
            )))
        }
        scenarios.put(scenario("save-during-composing", listOf(
            settings("en-US", "autocorrection" to true), word("keybaord"), checkPoint("before-save"),
            settings("en-US", "autocorrection" to false, "swipeSensitivity" to "higher", "restart" to false),
            checkPoint("after-save"), key("space"), checkPoint("before-reopen"),
            step("external", "text" to "", "start" to 0, "end" to 0),
            settings("en-US"), word("keybaord"), key("space")
        )))
        for (toolbar in listOf(false, true)) {
            scenarios.put(scenario("switch-select-delete-${if (toolbar) "toolbar" else "editor"}", listOf(
                settings("en-US"), step("quickEditorSwitch", "toolbar" to toolbar), checkPoint("selected"),
                key("delete"), checkPoint("deleted"), key("h")
            ), "temporary sample"))
        }
        return scenarios
    }

    fun persistence(seed: Boolean): JSONArray {
        val steps = if (seed) listOf(settings("ru-RU", "swipeSensitivity" to "higher", "autocorrection" to false,
            "repeatedPunctuation" to true, "backspaceUndo" to false))
        else listOf(gesture("short-right", "right", .092, "right"), checkPoint("short-right"))
        val fixture = scenario(if (seed) "seed-settings" else "probe-settings", steps, "раз два")
        return JSONArray().put(fixture.put("keepSettings", true))
    }

    fun inputType(action: JSONObject): Int {
        val text = InputType.TYPE_CLASS_TEXT
        return when (action.optString("kind")) {
            "password" -> text or InputType.TYPE_TEXT_VARIATION_PASSWORD
            "visible-password" -> text or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            "numeric-password" -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            "no-suggestions" -> text or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            "email" -> text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            "url" -> text or InputType.TYPE_TEXT_VARIATION_URI
            "web" -> text or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
            else -> if (action.optBoolean("password")) text or InputType.TYPE_TEXT_VARIATION_PASSWORD else text
        }
    }

    fun storage(context: Context) {
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "input-settings-test-").toFile()
        try {
            val isolated = object : ContextWrapper(context) {
                override fun getFilesDir() = directory
            }
            val first = KeyboardSettingsStore(isolated)
            val second = KeyboardSettingsStore(isolated)
            val base = File(directory, "keyboard-settings.json")
            val old = JSONObject().put("enabled", JSONArray(listOf("ru-RU", "en-US"))).put("active", "ru-RU")
                .put("languageGesture", false).put("repeatedPunctuation", true)
            base.writeText(old.toString())
            val migrated = first.load()
            check(migrated.enabled == listOf("ru-RU", "en-US") && migrated.active == "ru-RU")
            check(!migrated.languageGesture && migrated.repeatedPunctuation)
            check(migrated.swipeSensitivity == SwipeSensitivity.STANDARD && migrated.autocorrection)
            base.writeText(old.put("swipeSensitivity", 999).put("autocorrection", JSONObject()).toString())
            check(first.load() == migrated)
            val saved = migrated.copy(swipeSensitivity = SwipeSensitivity.HIGHER, autocorrection = false)
            first.save(saved)
            File(directory, "keyboard-settings.json.new").writeText("interrupted atomic write")
            check(second.load() == saved)
            val executor = Executors.newFixedThreadPool(2)
            try {
                val language = executor.submit { first.update { it.copy(active = "en-US") } }
                val typing = executor.submit { second.update { it.copy(backspaceUndo = false) } }
                language.get()
                typing.get()
                check(first.load() == saved.copy(active = "en-US", backspaceUndo = false))
            } finally {
                executor.shutdownNow()
            }
            val reset = second.update { it.resetInput() }
            check(reset == KeyboardSettings(enabled = listOf("ru-RU", "en-US"), active = "en-US",
                appearance = migrated.appearance))
        } finally {
            directory.deleteRecursively()
        }
    }
}
