package com.flexyboard.app.comparison

import android.app.Activity
import com.flexyboard.app.diagnostics.InputDiagnostics
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import androidx.test.runner.AndroidJUnitRunner
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Test APK only. Injects actual touchscreen MotionEvents through UiAutomation.
 * Records only the debug fixture editor. No global input logging or native hooks.
 */
class ComparisonInstrumentation : AndroidJUnitRunner() {
    private val ownIme get() = android.content.ComponentName(targetContext,
        com.flexyboard.app.ime.KeyboardService::class.java).flattenToShortString()
    private lateinit var args: Bundle
    private var comparisonRun = false
    private lateinit var activity: ComparisonActivity
    private lateinit var output: File
    private val results = JSONArray()
    private var events = JSONArray()
    private var checkpoints = JSONArray()
    private var second = false
    private var panel = Rect()
    private var original = false
    private var scenarioId = ""
    private val recoveries = JSONArray()
    private data class KeyBounds(val type: Int, val x: Float, val y: Float, val width: Float, val height: Float)
    private var nativeKeys = emptyList<KeyBounds>()
    private val editor get() = if (second) activity.other else activity.editor

    override fun onCreate(arguments: Bundle?) {
        args = arguments ?: Bundle()
        comparisonRun = args.containsKey("suite") || args.containsKey("run")
        // The comparison filter is a fixture ID prefix, not an AndroidJUnitRunner class filter.
        super.onCreate(if (comparisonRun) Bundle() else args)
    }
    private fun savedTextFixture() {
        check(android.os.Build.HARDWARE == "ranchu")
        val run = checkNotNull(args.getString("run"))
        require(run.matches(Regex("run-[a-z0-9-]+")))
        val store = com.flexyboard.app.extensions.SavedTextStore(targetContext)
        val state = File(targetContext.cacheDir, "$run-clipboard-enabled")
        val suffix = run.takeLast(8)
        val id = "fixture-$run"
        if (args.getString("mode") == "cleanup") {
            if (state.isFile) {
                val enabled = state.readText().toBooleanStrict()
                val synthetic = listOf("text", "compose", "compose-state", "web-input")
                    .map { "08C 👨‍👩‍👧‍👦 $suffix $it" }.toSet()
                store.history { it.copy(enabled = enabled, clips = it.clips.filterNot { clip -> clip.text in synthetic }) }
                store.snippets { it.filterNot { row -> row.id == id } }
                state.delete()
            }
        } else {
            check(args.getString("mode") == "seed" && !state.exists())
            state.writeText(store.history().enabled.toString())
            store.history { it.copy(enabled = true) }
            store.snippets { it + com.flexyboard.app.extensions.Snippet(id, "08C snippet $suffix",
                "example.test 👩‍🔬", com.flexyboard.app.extensions.SnippetKind.PHRASE, true, System.currentTimeMillis()) }
        }
        finish(-1, Bundle().apply { putBoolean("complete", true) })
    }

    override fun onStart() {
        if (!comparisonRun) {
            super.onStart()
            return
        }
        if (args.getString("suite") == "saved-text-fixture") {
            savedTextFixture()
            return
        }
        if (args.getString("suite") == "accessibility") {
            AccessibilitySuite(this).run(args.getString("run") ?: error("Missing run name"),
                args.getString("talkback") == "true", args.getString("extended") == "true")
            return
        }
        if (args.getString("suite") == "snapshot-stress") {
            SnapshotStressSuite(this).run(args.getString("run", "standalone"))
            return
        }
        if (args.getString("suite") == "external-lifecycle") {
            ExternalLifecycleSuite(this, args.getString("run") ?: error("Missing run name")).run()
            return
        }
        if (args.getString("suite") == "input-lifecycle") {
            InputLifecycleSuite(this, args.getString("run") ?: error("Missing run name")).execute()
            return
        }
        val summary = Bundle()
        try {
            check(android.os.Build.HARDWARE == "ranchu") { "Emulator-only comparison" }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo
            InputDiagnostics.forceEnglish = args.getString("forceEnglish", "true").toBooleanStrict()
            InputDiagnostics.isolatedWords = args.getString("isolatedWords")
            InputDiagnostics.heightOverride = args.getString("height", "0").toInt()
            InputDiagnostics.punctuationOverride = args.getString("punctuationMode", "-1").toInt()
            InputDiagnostics.tripleSpaceOverride = args.getString("tripleSpace")?.toBooleanStrict()
            InputDiagnostics.legacyLayoutOverride = args.getString("legacyLayout")?.toBooleanStrict()
            InputDiagnostics.dragHoldOverride = args.getString("dragHold", "false").toBooleanStrict()
            InputDiagnostics.gestureLengthOverride = args.getString("gestureLength")?.toFloat()
            InputDiagnostics.saveControls(targetContext)
            // Open the marked editor before selecting the fresh IME: constructor controls are
            // admitted only by its EditorInfo, never by an unrelated previously focused field.
            landscape = args.getString("orientation") == "landscape"
            if (landscape) {
                check(uiAutomation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90))
                uiAutomation.waitForIdle(200, 5000)
            }
            activity = startActivitySync(Intent(targetContext, ComparisonActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ComparisonActivity
            args.getString("ime")?.let { requested ->
                check(requested in listOf(ownIme,
                    "com.syntellia.fleksy.keyboard/.Fleksy"))
                uiAutomation.executeShellCommand("ime set $requested").use { descriptor ->
                    java.io.FileInputStream(descriptor.fileDescriptor).use { it.readBytes() }
                }
                SystemClock.sleep(400)
            }
            val ime = Settings.Secure.getString(targetContext.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            original = ime.startsWith("com.syntellia.fleksy.keyboard/")
            check(original || ime.startsWith(targetContext.packageName + "/")) { "Unexpected IME: $ime" }
            val runName = args.getString("run", if (original) "original" else "flexyboard")
            check(runName.matches(Regex("[a-zA-Z0-9-]+")))
            output = File(targetContext.getExternalFilesDir(null), "comparison/$runName").apply { mkdirs() }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            show()
            panel = measuredPanel()
            val portraitPadding = if (original) 0 else {
                val style = com.flexyboard.app.engine.KeyboardSettingsStore(targetContext).load().appearance
                (style.outerPaddingDp * targetContext.resources.displayMetrics.density).toInt()
            }
            check(if (landscape) panel.width() > 1500 && panel.height() > 0
                else panel.width() == 1080 - 2 * portraitPadding &&
                    panel.height() in 500..700 && panel.left == portraitPadding) {
                "Unmeasured device/panel: $panel"
            }
            if (!original) {
                refreshNativeKeys()
            }
            val metadata = JSONObject().put("ime", ime).put("api", android.os.Build.VERSION.SDK_INT)
                .put("fingerprint", android.os.Build.FINGERPRINT)
                .put("densityDpi", targetContext.resources.displayMetrics.densityDpi)
                .put("panel", JSONArray(listOf(panel.left, panel.top, panel.right, panel.bottom)))
                .put("editorInputType", activity.editor.inputType)
                .put("editorPid", android.os.Process.myPid())
                .put("debugImeProcess", ":ime; IPC to editor, matching original architecture")
                .put("dragHoldOverride", InputDiagnostics.dragHoldOverride)
                .put("gestureLengthOverride", InputDiagnostics.gestureLengthOverride)
                .put("forceEnglish", InputDiagnostics.forceEnglish)
                .put("isolatedWords", InputDiagnostics.isolatedWords)
                .put("heightOverride", InputDiagnostics.heightOverride)
                .put("punctuationOverride", InputDiagnostics.punctuationOverride)
                .put("tripleSpaceOverride", InputDiagnostics.tripleSpaceOverride)
                .put("legacyLayoutOverride", InputDiagnostics.legacyLayoutOverride)
                .put("coordinateModel", "Flexyboard: live FLKey bounds; original: relative centres estimated from rendered layout")
                .put("nativeKeys", JSONArray(nativeKeys.map { JSONArray(listOf(it.type, it.x, it.y, it.width, it.height)) }))
                .put("suggestionObservability", "accessibility and screenshots only; drawn selection/native index may be unavailable")
            File(output, "environment.json").writeText(metadata.toString(2))
            val fixture = args.getString("fixture", "scenarios.json")
            val list = if (fixture == "input-settings") {
                check(!original)
                InputSettingsScenarios.storage(targetContext)
                InputSettingsScenarios.create(landscape)
            } else if (fixture in setOf("input-settings-seed", "input-settings-probe")) {
                check(!original)
                InputSettingsScenarios.persistence(fixture == "input-settings-seed")
            } else {
                JSONObject(context.assets.open(fixture).bufferedReader().use { it.readText() }).getJSONArray("scenarios")
            }
            for (index in 0 until list.length()) {
                val scenario = list.getJSONObject(index)
                scenarioId = scenario.getString("id")
                val filter = args.getString("filter", "")
                if (filter.isNotEmpty() && !scenarioId.contains(filter)) continue
                if (original && scenario.optString("only") == "flexyboard") continue
                runScenario(scenario)
                sendStatus(0, Bundle().apply { putString("completed", scenarioId) })
                File(output, "results.json").writeText(JSONObject().put("environment", metadata)
                    .put("results", results).toString(2))
            }
            for (mode in listOf("edge", "offset", "neighbor")) {
                check(point("space", mode) == point("space")) { "Accuracy mode must not move a separator" }
            }
            check(results.length() > 0) { "No scenarios matched" }
            File(output, "status.json").writeText(JSONObject().put("complete", true)
                .put("scenarioCount", results.length()).put("recoveries", recoveries).toString(2))
            summary.putString("results", output.absolutePath)
            summary.putInt("scenarios", results.length())
            finish(Activity.RESULT_OK, summary)
        } catch (failure: Throwable) {
            if (::output.isInitialized) File(output, "status.json").writeText(JSONObject().put("complete", false)
                .put("scenarioCount", results.length()).put("failedScenario", scenarioId)
                .put("failure", failure.stackTraceToString()).put("recoveries", recoveries).toString(2))
            summary.putString("failure", failure.stackTraceToString())
            sendStatus(-2, summary)
            finish(Activity.RESULT_CANCELED, summary)
        }
    }

    private var landscape = false
    private var russianKeys = false

    private fun refreshNativeKeys() {
        nativeKeys = readImeDump().lineSequence().map(String::trim).filter { it.startsWith("FLKey ") }.map { line ->
            val fields = line.split(" ").drop(1).associate { item ->
                val pair = item.split("=", limit = 2); pair[0] to pair[1]
            }
            val centre = fields.getValue("center").split(",").map(String::toFloat)
            val size = fields.getValue("size").split(",").map(String::toFloat)
            KeyBounds(fields.getValue("type").toInt(), centre[0], centre[1], size[0], size[1])
        }.toList()
        check(nativeKeys.isNotEmpty()) { "Missing native FLKey geometry" }
    }
    private fun main(action: () -> Unit) = runOnMainSync(action)
    private fun show() {
        main {
            editor.requestFocus()
            activity.getSystemService(InputMethodManager::class.java).showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT)
        }
        SystemClock.sleep(450)
        waitForIdleSync()
    }
    private fun findPanel(): Rect {
        var previous: Rect? = null
        val expectedHeight = if (original) 535 else InputDiagnostics.heightOverride.takeIf { it > 0 } ?: 630
        repeat(15) {
            for (window in uiAutomation.windows) {
                if (window.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
                fun search(node: AccessibilityNodeInfo?): Rect? {
                    if (node == null) return null
                    if (node.viewIdResourceName?.endsWith(":id/keyboardPanel") == true ||
                        node.contentDescription?.toString() == "Flexyboard") {
                        return Rect().also { node.getBoundsInScreen(it) }
                    }
                    for (i in 0 until node.childCount) search(node.getChild(i))?.let { return it }
                    return null
                }
                search(window.root)?.let { candidate ->
                    val geometryReady = if (landscape) candidate.width() > 1500 &&
                        candidate.height() > 0 && candidate.bottom <= 1080
                        else candidate.height() == expectedHeight && candidate.top >= 0 && candidate.bottom <= 2400
                    if (geometryReady) {
                        if (candidate == previous) return candidate
                        previous = candidate
                    }
                }
            }
            SystemClock.sleep(200)
        }
        error("IME keyboard panel is not visible")
    }
    private fun measuredPanel(): Rect {
        return try { findPanel() } catch (failure: IllegalStateException) {
            // Test-only recovery before a fixture; never hide a failure inside an input sequence.
            recoveries.put(JSONObject().put("beforeScenario", scenarioId)
                .put("uptimeMs", SystemClock.uptimeMillis()).put("reason", failure.message))
            val requested = args.getString("ime") ?: throw failure
            val fallback = "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"
            for (ime in listOf(fallback, requested)) {
                uiAutomation.executeShellCommand("ime set $ime").use { descriptor ->
                    java.io.FileInputStream(descriptor.fileDescriptor).use { it.readBytes() }
                }
                SystemClock.sleep(300)
            }
            show()
            findPanel()
        }
    }
    private fun point(key: String, mode: String = "center"): Pair<Float, Float> {
        val rows = if (russianKeys) listOf("йцукенгшщзхъ", "фывапролджэ", "ячсмитьбю")
            else listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        var x = 0f
        var y = 0f
        var width = 1f / 9
        val row = rows.indexOfFirst { key.length == 1 && it.contains(key) }
        if (row >= 0) {
            val index = rows[row].indexOf(key)
            x = when (row) { 0 -> (index + .5f) / 10; 1 -> (index + .5f) / 9; else -> (index + 1.5f) / 9 }
            y = (row + .5f) / 4
            if (row == 0) width = .1f
        } else {
            x = when (key) { "shift" -> .0556f; "delete" -> .9444f; "space" -> .5f
                "enter" -> .9444f; "period" -> .806f; else -> error("Unknown fixture key $key") }
            y = if (key == "shift" || key == "delete") .625f else .875f
        }
        if (!original) {
            val types = when (key) {
                "shift" -> setOf(2, 22, 23); "delete" -> setOf(6); "space" -> setOf(5)
                "enter" -> setOf(3); "period" -> setOf(1, 14); else -> setOf(1)
            }
            val nominalX = x * panel.width()
            val nominalY = y * panel.height()
            val russianLetter = if (russianKeys && row >= 0) nativeKeys.filter { it.type == 1 }
                .groupBy { it.y }.toSortedMap().values.elementAt(row)
                .sortedBy { it.x }.getOrNull(rows[row].indexOf(key)) else null
            val shape = russianLetter ?: nativeKeys.filter { it.type in types }.minByOrNull {
                (it.x - nominalX) * (it.x - nominalX) + (it.y - nominalY) * (it.y - nominalY)
            } ?: error("Missing native target for $key")
            x = shape.x / panel.width(); y = shape.y / panel.height(); width = shape.width / panel.width()
        }
        // Word accuracy modes perturb letters, never separators. Native space is much wider
        // than a letter; shifting it by .58 of its width can target the period key instead.
        x += if (row >= 0) when (mode) { "edge" -> width * .42f; "offset" -> width * .58f
            "neighbor" -> if (x + width * .58f < 1f) width * .58f else -width * .58f
            else -> 0f } else 0f
        return Pair(panel.left + x * panel.width(), panel.top + y * panel.height())
    }
    private fun motion(action: Int, point: Pair<Float, Float>, down: Long, scheduled: Long = SystemClock.uptimeMillis()) {
        val remaining = scheduled - SystemClock.uptimeMillis()
        if (remaining > 0) SystemClock.sleep(remaining)
        val time = SystemClock.uptimeMillis()
        val properties = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val coordinates = MotionEvent.PointerCoords().apply { x = point.first; y = point.second; pressure = 1f; size = .1f }
        val event = MotionEvent.obtain(down, time, action, 1, arrayOf(properties), arrayOf(coordinates),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        val injectionBegin = SystemClock.uptimeMillis()
        val accepted = uiAutomation.injectInputEvent(event, false)
        val injectionEnd = SystemClock.uptimeMillis()
        events.put(JSONObject().put("action", action).put("pointerId", 0).put("downTime", down)
            .put("injectionBegin", injectionBegin).put("injectionEnd", injectionEnd)
            .put("eventTime", time).put("scheduledTime", scheduled).put("x", point.first).put("y", point.second).put("injected", accepted))
        event.recycle()
        check(accepted) { "Input injection rejected" }
    }
    private fun tap(key: String, mode: String = "center", interval: Long = 90, duration: Long = 35) {
        val p = point(key, mode)
        val down = SystemClock.uptimeMillis()
        motion(MotionEvent.ACTION_DOWN, p, down)
        motion(MotionEvent.ACTION_UP, p, down, down + duration)
        SystemClock.sleep(interval)
    }
    private fun multiTouch(trackpad: Boolean = false) {
        val down = SystemClock.uptimeMillis()
        fun inject(action: Int, ids: List<Int>, keys: List<String>, offset: Long) {
            val remaining = down + offset - SystemClock.uptimeMillis()
            if (remaining > 0) SystemClock.sleep(remaining)
            val time = SystemClock.uptimeMillis()
            val points = keys.map { point(it) }
            val properties = ids.map { id ->
                MotionEvent.PointerProperties().apply { this.id = id; toolType = MotionEvent.TOOL_TYPE_FINGER }
            }.toTypedArray()
            val coordinates = points.map { p ->
                MotionEvent.PointerCoords().apply { x = p.first; y = p.second; pressure = 1f; size = .1f }
            }.toTypedArray()
            val event = MotionEvent.obtain(down, time, action, ids.size, properties, coordinates,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            val accepted = uiAutomation.injectInputEvent(event, false)
            events.put(JSONObject().put("action", action).put("pointerIds", JSONArray(ids))
                .put("coordinates", JSONArray(points.map { JSONArray(listOf(it.first, it.second)) }))
                .put("downTime", down).put("eventTime", time).put("scheduledTime", down + offset)
                .put("injected", accepted))
            event.recycle()
            check(accepted)
        }
        val first = if (trackpad) "space" else "h"
        val second = if (trackpad) "h" else "e"
        inject(MotionEvent.ACTION_DOWN, listOf(7), listOf(first), 0)
        inject(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            listOf(7, 2), listOf(first, second), if (trackpad) 450 else 25)
        inject(MotionEvent.ACTION_POINTER_UP, listOf(7, 2), listOf(first, second), if (trackpad) 550 else 50)
        inject(MotionEvent.ACTION_UP, listOf(2), listOf(second), if (trackpad) 600 else 75)
        SystemClock.sleep(200)
    }
    private fun swipe(action: JSONObject) {
        val direction = action.getString("direction")
        val span = action.optDouble("span", .55).toFloat()
        val horizontal = direction == "left" || direction == "right"
        val sign = if (direction == "left" || direction == "up") -1 else 1
        val start = Pair(action.optDouble("startX", Double.NaN).takeIf { !it.isNaN() }?.toFloat()?.let { panel.left + it * panel.width() }
            ?: (panel.centerX().toFloat() - if (horizontal) sign * panel.width() * span / 2 else 0f),
            (if (horizontal) panel.top + panel.height() * action.optDouble("rowY", .375).toFloat() else panel.exactCenterY()) -
                if (!horizontal) sign * panel.height() * span / 2 else 0f)
        val duration = action.optLong("duration", 120)
        val down = SystemClock.uptimeMillis()
        action.optString("probe").takeIf { it.isNotEmpty() }?.let { name ->
            probes.put(JSONObject().put("name", name).put("firstEvent", events.length())
                .put("direction", direction).put("span", span.toDouble()).put("duration", duration)
                .put("expected", action.getString("expected")))
        }
        motion(MotionEvent.ACTION_DOWN, start, down)
        val steps = action.optInt("steps", 8).coerceIn(2, 100)
        for (step in 1..steps) {
            val p = Pair(start.first + if (horizontal) sign * panel.width() * span * step / steps else 0f,
                start.second + if (!horizontal) sign * panel.height() * span * step / steps else
                    panel.height() * action.optDouble("dy", 0.0).toFloat() * step / steps)
            motion(if (step == steps) {
                if (action.optBoolean("cancel")) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP
            } else MotionEvent.ACTION_MOVE, p, down, down + duration * step / steps)
        }
        if (action.has("probe")) probes.getJSONObject(probes.length() - 1).put("lastEvent", events.length() - 1)
        SystemClock.sleep(150)
    }
    private fun readImeDump(): String =
        uiAutomation.executeShellCommand("dumpsys activity service $ownIme").use { descriptor ->
            java.io.FileInputStream(descriptor.fileDescriptor).bufferedReader().use { it.readText() }
        }
    private fun checkpoint(name: String) {
        SystemClock.sleep(150)
        val snapshot = JSONObject().put("name", name).put("uptimeMs", SystemClock.uptimeMillis())
        main { snapshot.put("editor", editor.snapshot()).put("otherEditor", (if (second) activity.editor else activity.other).snapshot()) }
        val nodes = JSONArray()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (!node.text.isNullOrEmpty() || node.isSelected || node.viewIdResourceName?.endsWith(":id/trackPadPanel") == true) nodes.put(JSONObject()
                .put("class", node.className).put("id", node.viewIdResourceName)
                .put("text", node.text).put("selected", node.isSelected)
                .put("bounds", Rect().also { node.getBoundsInScreen(it) }.toShortString()))
            for (i in 0 until node.childCount) walk(node.getChild(i))
        }
        uiAutomation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }.forEach { walk(it.root) }
        snapshot.put("imeAccessibility", nodes)
        snapshot.put("syntheticWordStoredEN", com.flexyboard.app.engine.PersonalDictionaryStore(targetContext, InputDiagnostics.fixtureDictionaryDirectory(targetContext))
            .forLanguage("en-US").words().any { it.equals("florptastic", ignoreCase = true) })
        snapshot.put("syntheticWordStoredRU", com.flexyboard.app.engine.PersonalDictionaryStore(targetContext, InputDiagnostics.fixtureDictionaryDirectory(targetContext))
            .forLanguage("ru-RU").words().any { it.equals("florptastic", ignoreCase = true) })
        if (!original) {
            val dump = readImeDump()
            val json = dump.lineSequence().firstOrNull { it.trimStart().startsWith("FlexyboardParityTrace=") }
                ?.substringAfter("FlexyboardParityTrace=")
            if (json != null) {
                val trace = JSONObject(json).getJSONArray("entries")
                val probes = (0 until trace.length()).map { trace.getJSONObject(it) }
                    .filter { it.getString("boundary") == "dictionary.probe" }.takeLast(4)
                snapshot.put("dictionaryProbes", JSONArray(probes))
            }
        }
        checkpoints.put(snapshot)
        if ((scenarioId.startsWith("trackpad-") && name == "active") || scenarioId in listOf("correction-helol", "candidate-tap", "gesture-up-corrected", "gesture-down-corrected")) {
            uiAutomation.takeScreenshot()?.let { bitmap ->
                File(output, "$scenarioId-$name.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            }
        }
    }
    private var probes = JSONArray()

    private fun runScenario(scenario: JSONObject) {
        val settingsStore = com.flexyboard.app.engine.KeyboardSettingsStore(targetContext)
        val before = settingsStore.load()
        try {
            if (!original) {
                val actions = scenario.getJSONArray("actions")
                val usesLanguageControl = (0 until actions.length()).any {
                    val action = actions.getJSONObject(it)
                    action.getString("type") in setOf("language", "rapidLanguages") ||
                        action.getString("type") == "quickEditorSwitch" && action.optBoolean("toolbar")
                }
                val replayUndo = args.getString("referenceBackspaceUndo")?.toBooleanStrict()
                if (usesLanguageControl || replayUndo != null) settingsStore.update { current ->
                    val options = if (usesLanguageControl) current.editExtensions {
                        it.copy(visible = true, order = com.flexyboard.app.extensions.ExtensionPageId.entries.toList(),
                            enabled = it.enabled + setOf(com.flexyboard.app.extensions.ExtensionPageId.PREDICTIONS,
                                com.flexyboard.app.extensions.ExtensionPageId.EDITING),
                            defaultPage = com.flexyboard.app.extensions.ExtensionPageId.EDITING, remember = false)
                    } else current
                    options.copy(backspaceUndo = replayUndo ?: options.backspaceUndo)
                }
            }
            replayScenario(scenario, settingsStore)
        } finally {
            if (!original && !scenario.optBoolean("keepSettings")) settingsStore.save(before)
        }
    }

    private fun selectReplayPage(expected: String, action: Int) {
        if (readImeDump().contains("Extensions page=$expected ")) return
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.paneTitle != null && node.actionList.any { it.id == action }) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it)) }
        }
        val bar = uiAutomation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .firstNotNullOfOrNull { find(it.root) }
        check(bar?.performAction(action) == true) { "Unable to navigate to replay page $expected" }
        uiAutomation.waitForIdle(200, 3_000)
        check(readImeDump().contains("Extensions page=$expected ")) { "Unexpected replay page" }
    }

    private fun languageButtonPoint(): Pair<Float, Float> {
        selectReplayPage("editing", AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.className?.toString() == "android.widget.Button" &&
                node.text?.toString() in listOf("EN → RU", "RU → EN") && node.isEnabled && node.isVisibleToUser
            ) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it)) }
        }
        val button = uiAutomation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .firstNotNullOfOrNull { find(it.root) }
        val rect = Rect().also { checkNotNull(button) { "Visible language toolbar action required" }.getBoundsInScreen(it) }
        return rect.exactCenterX() to rect.exactCenterY()
    }

    private fun suggestionPoint(channel: Int?, index: Int? = null): Pair<Float, Float>? {
        val dump = readImeDump()
        fun bounds(view: String): Rect {
            val match = Regex("""(?m)^\s*$view @(\d+),(\d+) (\d+)x(\d+) padding=""").find(dump)
            val (x, y, width, height) = checkNotNull(match) { "Missing measured $view bounds" }.destructured
            return Rect(x.toInt(), y.toInt(), x.toInt() + width.toInt(), y.toInt() + height.toInt())
        }
        val panelBounds = bounds("KeyboardPanel")
        if (channel == null) {
            check(dump.lineSequence().none { it.trimStart().startsWith("SuggestionCell ") }) {
                "Private field exposed a candidate"
            }
            val bar = bounds("ExtensionBarView")
            return panel.exactCenterX() to (panel.top - (panelBounds.top - bar.exactCenterY()))
        }
        val strip = bounds("SuggestionStrip")
        check(strip.height() > 0 && strip.bottom == panelBounds.top)
        val cell = Regex("""(?m)^\s*SuggestionCell channel=$channel index=(\d+) center=([\d.]+),([\d.]+)""")
            .findAll(dump).firstOrNull { index == null || it.groupValues[1].toInt() == index } ?: return null
        return (panel.left - panelBounds.left + strip.left + cell.groupValues[2].toFloat()) to
            (panel.top - panelBounds.top + strip.top + cell.groupValues[3].toFloat())
    }

    private fun replayScenario(scenario: JSONObject, settingsStore: com.flexyboard.app.engine.KeyboardSettingsStore) {
        events = JSONArray(); checkpoints = JSONArray(); probes = JSONArray(); second = false
        var privateField = false
        russianKeys = args.getString("fixture") == "input-settings-probe" && settingsStore.load().active == "ru-RU"
        main { InputDiagnostics.saveControls(targetContext) }
        main {
            activity.editor.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            activity.editor.imeOptions = 0
            activity.editor.setText(scenario.optString("initial"))
            activity.editor.setSelection(activity.editor.length())
            activity.other.setText("")
            activity.editor.requestFocus()
            activity.getSystemService(InputMethodManager::class.java).restartInput(activity.editor)
            activity.editor.operations.apply { while (length() > 0) remove(0) }
            activity.other.operations.apply { while (length() > 0) remove(0) }
        }
        show()
        val observedPanel = measuredPanel()
        check(observedPanel == panel) { "Geometry changed during run: expected=$panel observed=$observedPanel" }
        checkpoint("initial")
        val actions = scenario.getJSONArray("actions")
        for (i in 0 until actions.length()) {
            val action = actions.getJSONObject(i)
            when (action.getString("type")) {
                "word" -> {
                    val mode = action.optString("mode", "center")
                    for (char in action.getString("text")) tap(if (char == ' ') "space" else char.toString(),
                        mode, if (mode == "fast") 10 else 90, if (mode == "fast") 15 else 35)
                }
                "key" -> tap(action.getString("key"), interval = action.optLong("interval", 90))
                "spaceSeries" -> {
                    for (name in listOf("single", "double", "triple")) {
                        tap("space", interval = 40)
                        main {
                            checkpoints.put(JSONObject().put("name", name).put("uptimeMs", SystemClock.uptimeMillis())
                                .put("editor", editor.snapshot())
                                .put("otherEditor", (if (second) activity.editor else activity.other).snapshot()))
                        }
                    }
                }
                "swipe" -> swipe(action)
                "multi" -> multiTouch()
                "trackpadMulti" -> multiTouch(true)
                "language" -> {
                    check(!original)
                    val p = languageButtonPoint()
                    val down = SystemClock.uptimeMillis()
                    motion(MotionEvent.ACTION_DOWN, p, down)
                    motion(MotionEvent.ACTION_UP, p, down, down + 35)
                    SystemClock.sleep(action.optLong("wait", 350))
                }
                "settings" -> {
                    check(!original)
                    val state = settingsStore.update { current ->
                        val enabled = action.optJSONArray("enabled")?.let { array ->
                            (0 until array.length()).map { array.getString(it) }
                        } ?: current.enabled
                        current.copy(enabled = enabled, active = action.optString("active", current.active),
                            languageGesture = action.optBoolean("languageGesture", current.languageGesture),
                            typingGesture = action.optBoolean("typingGesture", current.typingGesture),
                            dragHold = action.optBoolean("dragHold", current.dragHold),
                            backspaceUndo = action.optBoolean("backspaceUndo", current.backspaceUndo),
                            repeatedPunctuation = action.optBoolean("repeatedPunctuation", current.repeatedPunctuation),
                            doubleSpacePunctuation = action.optBoolean("doubleSpacePunctuation", current.doubleSpacePunctuation),
                            swipeSensitivity = action.optString("swipeSensitivity").takeIf { it.isNotEmpty() }
                                ?.let(com.flexyboard.app.engine.SwipeSensitivity::fromId) ?: current.swipeSensitivity,
                            autocorrection = action.optBoolean("autocorrection", current.autocorrection),
                            wordLearning = action.optBoolean("wordLearning", current.wordLearning),
                            manualWordAdds = action.optBoolean("manualWordAdds", current.manualWordAdds))
                    }
                    if (action.optBoolean("restart", true)) {
                        main { activity.getSystemService(InputMethodManager::class.java).restartInput(editor) }
                        show()
                        if (args.getString("fixture")?.startsWith("input-settings") == true) {
                            russianKeys = state.active == "ru-RU"
                            refreshNativeKeys()
                        }
                    }
                }
                "dictionaryRemove" -> {
                    check(!original)
                    main { activity.getSystemService(InputMethodManager::class.java)
                        .sendAppPrivateCommand(editor, "com.flexyboard.fixture.removeSynthetic", null) }
                }
                "field" -> {
                    check(!original)
                    privateField = action.optBoolean("password") || action.optBoolean("noLearning")
                    main {
                        editor.inputType = InputSettingsScenarios.inputType(action)
                        editor.imeOptions = if (action.optBoolean("noLearning")) android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0
                        activity.getSystemService(InputMethodManager::class.java).restartInput(editor)
                    }
                    show()
                }
                "rapidLanguages" -> {
                    check(!original)
                    val p = languageButtonPoint()
                    val base = SystemClock.uptimeMillis()
                    val count = action.optInt("count", 20)
                    for (index in 0 until count) {
                        val down = base + index * 45
                        motion(MotionEvent.ACTION_DOWN, p, down, down)
                        motion(MotionEvent.ACTION_UP, p, down, down + 20)
                    }
                    // First native key starts 1ms after the final toolbar UP, without a stabilization wait.
                    val first = point("h")
                    val down = base + (count - 1) * 45 + 21
                    motion(MotionEvent.ACTION_DOWN, first, down, down)
                    motion(MotionEvent.ACTION_UP, first, down, down + 20)
                }
                "ruWord" -> {
                    for (p in listOf(Pair(441f, .375f), Pair(539f, .375f), Pair(539f, .625f),
                        Pair(245f, .375f), Pair(405f, .125f), Pair(637f, .625f))) {
                        val screen = Pair(panel.left + p.first / 1080f * panel.width(), panel.top + p.second * panel.height())
                        val down = SystemClock.uptimeMillis()
                        motion(MotionEvent.ACTION_DOWN, screen, down)
                        motion(MotionEvent.ACTION_UP, screen, down, down + 35)
                        SystemClock.sleep(90)
                    }
                }
                "ruSynthetic" -> {
                    check(!original)
                    for (p in listOf(Pair(932f, .375f), Pair(343f, .375f), Pair(245f, .375f), Pair(441f, .375f),
                        Pair(225f, .125f), Pair(315f, .125f), Pair(343f, .625f), Pair(405f, .125f),
                        Pair(495f, .125f), Pair(637f, .625f))) {
                        val screen = Pair(panel.left + p.first / 1080f * panel.width(), panel.top + p.second * panel.height())
                        val down = SystemClock.uptimeMillis()
                        motion(MotionEvent.ACTION_DOWN, screen, down)
                        motion(MotionEvent.ACTION_UP, screen, down, down + 35)
                        SystemClock.sleep(90)
                    }
                }
                "currentEntered" -> {
                    check(!original)
                    // Probe the tool area in private fields and the exact native cell elsewhere.
                    if (!privateField) selectReplayPage("predictions", AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                    val p = checkNotNull(suggestionPoint(channel = if (privateField) null else 1, index = 0)) {
                        "No visible current-word candidate"
                    }
                    val down = SystemClock.uptimeMillis()
                    motion(MotionEvent.ACTION_DOWN, p, down)
                    motion(MotionEvent.ACTION_UP, p, down, down + 35)
                    SystemClock.sleep(200)
                }
                "trackpad" -> {
                    val origin = point("space")
                    var current = origin
                    val down = SystemClock.uptimeMillis()
                    motion(MotionEvent.ACTION_DOWN, origin, down)
                    val moves = action.optJSONArray("moves") ?: JSONArray()
                    for (index in 0 until moves.length()) {
                        val move = moves.getJSONObject(index)
                        current = Pair(origin.first + move.optDouble("dx", 0.0).toFloat(),
                            origin.second + move.optDouble("dy", 0.0).toFloat())
                        motion(MotionEvent.ACTION_MOVE, current, down, down + move.getLong("at"))
                    }
                    val duration = action.optLong("duration", 800)
                    if (action.optBoolean("captureActive")) {
                        val remaining = down + 600 - SystemClock.uptimeMillis()
                        if (remaining > 0) SystemClock.sleep(remaining)
                        checkpoint("active")
                    }
                    if (action.optBoolean("hide")) {
                        val remaining = down + duration - SystemClock.uptimeMillis()
                        if (remaining > 0) SystemClock.sleep(remaining)
                        main { activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(editor.windowToken, 0) }
                        SystemClock.sleep(200)
                    }
                    motion(if (action.optBoolean("cancel")) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP,
                        current, down, down + duration)
                    SystemClock.sleep(250)
                    if (action.optBoolean("hide")) show()
                }
                "hold" -> {
                    val p = point(action.getString("key"))
                    val down = SystemClock.uptimeMillis()
                    motion(MotionEvent.ACTION_DOWN, p, down)
                    val duration = action.getLong("duration")
                    val moveX = action.optDouble("moveX", 0.0).toFloat() * panel.width()
                    if (moveX != 0f) motion(MotionEvent.ACTION_MOVE, Pair(p.first + moveX, p.second), down, down + duration / 2)
                    if (action.optBoolean("hide")) {
                        SystemClock.sleep(maxOf(0, down + duration - SystemClock.uptimeMillis()))
                        main { activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(editor.windowToken, 0) }
                        SystemClock.sleep(200)
                    }
                    motion(if (action.optBoolean("cancel")) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP,
                        Pair(p.first + moveX, p.second), down, down + duration)
                    SystemClock.sleep(250)
                    if (action.optBoolean("hide")) show()
                }
                "cancel", "outside" -> {
                    val p = point(action.getString("key"))
                    val down = SystemClock.uptimeMillis()
                    motion(MotionEvent.ACTION_DOWN, p, down)
                    SystemClock.sleep(50)
                    if (action.getString("type") == "cancel") motion(MotionEvent.ACTION_CANCEL, p, down)
                    else {
                        val out = Pair(p.first, panel.top - 20f)
                        motion(MotionEvent.ACTION_MOVE, out, down)
                        SystemClock.sleep(40)
                        motion(MotionEvent.ACTION_UP, out, down)
                    }
                }
                "selection" -> main { editor.setSelection(action.getInt("start"), action.getInt("end")) }
                "external" -> main {
                    editor.setText(action.getString("text"))
                    editor.setSelection(action.getInt("start"), action.getInt("end"))
                }
                "context" -> main {
                    editor.onTextContextMenuItem(when(action.getString("action")) {
                        "selectAll" -> android.R.id.selectAll; "copy" -> android.R.id.copy
                        "cut" -> android.R.id.cut; else -> android.R.id.paste
                    })
                }
                "hideShow" -> {
                    main { activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(editor.windowToken, 0) }
                    SystemClock.sleep(300)
                    checkpoint("hidden")
                    show()
                }
                "switchEditor" -> { second = !second; show() }
                "quickEditorSwitch" -> {
                    main { check(activity.other.requestFocus()) }
                    waitForIdleSync()
                    main {
                        check(activity.editor.requestFocus())
                        if (!action.optBoolean("toolbar"))
                            check(activity.editor.onTextContextMenuItem(android.R.id.selectAll))
                    }
                    if (action.optBoolean("toolbar")) {
                        fun toolbar(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                            node ?: return null
                            if (node.text?.toString() == activity.getString(com.flexyboard.app.R.string.select_all))
                                return node
                            return (0 until node.childCount).firstNotNullOfOrNull { toolbar(node.getChild(it)) }
                        }
                        val button = uiAutomation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                            .firstNotNullOfOrNull { toolbar(it.root) }
                        check(button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
                    }
                }
                "checkpoint" -> checkpoint(action.getString("name"))
                "candidateExact" -> {
                    val expected = action.getString("text")
                    fun find(node: AccessibilityNodeInfo?): Rect? {
                        if (node == null) return null
                        if (node.isClickable && (node.text?.toString().equals(expected, true) ||
                            node.contentDescription?.toString().equals(expected, true))) {
                            return Rect().also(node::getBoundsInScreen)
                        }
                        return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it)) }
                    }
                    val bounds = uiAutomation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                        .firstNotNullOfOrNull { find(it.root) }
                    if (bounds != null) {
                        val at = bounds.exactCenterX() to bounds.exactCenterY()
                        val down = SystemClock.uptimeMillis()
                        motion(MotionEvent.ACTION_DOWN, at, down)
                        motion(MotionEvent.ACTION_UP, at, down, down + 35)
                    }
                }
                "candidate" -> {
                    // Tap the first visible candidate region, not asserted to represent the same candidate.
                    val p = if (original) Pair(280f, panel.top - 63f) else suggestionPoint(channel = 0)
                    if (p != null) {
                        val down = SystemClock.uptimeMillis()
                        motion(MotionEvent.ACTION_DOWN, p, down); SystemClock.sleep(35); motion(MotionEvent.ACTION_UP, p, down)
                    }
                }
            }
            waitForIdleSync()
            SystemClock.sleep(action.optLong("settle", 100))
        }
        checkpoint("final")
        val result = JSONObject().put("id", scenarioId).put("definition", scenario)
            .put("persistedSettings", settingsStore.load().toString())
            .put("events", events).put("checkpoints", checkpoints)
        if (probes.length() > 0) result.put("gestureProbes", probes)
        main { result.put("operations", JSONArray(activity.editor.operations.toString()))
            .put("otherOperations", JSONArray(activity.other.operations.toString())) }
        if (!original) {
            val dump = readImeDump()
            result.put("geometryDump", JSONArray(dump.lineSequence().map(String::trim).filter {
                it.startsWith("FLKey ") || it.startsWith("Flexyboard geometry:")
            }.toList()))
            val json = dump.lineSequence().firstOrNull { it.trimStart().startsWith("FlexyboardParityTrace=") }
                ?.substringAfter("FlexyboardParityTrace=") ?: error("Missing remote IME trace")
            val remote = JSONObject(json)
            check(remote.getInt("pid") != android.os.Process.myPid()) { "IME/editor must use separate processes" }
            result.put("imePid", remote.getInt("pid")).put("inputTrace", remote.getJSONArray("entries"))
        }
        results.put(result)
    }
}
