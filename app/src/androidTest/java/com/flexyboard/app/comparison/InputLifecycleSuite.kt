package com.flexyboard.app.comparison

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import com.flexyboard.app.diagnostics.InputDiagnostics
import com.flexyboard.app.engine.KeyboardSettingsStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal class InputLifecycleSuite(private val runner: Instrumentation, private val run: String) {
    private val automation get() = runner.uiAutomation
    private val context get() = runner.targetContext
    private val rows = JSONArray()
    private lateinit var activity: LifecycleEditorActivity
    private val ime = "com.flexyboard.app/.ime.KeyboardService"
    private val noiseKeys = listOf("en-US", "ru-RU").flatMap { tag ->
        listOf("mean_x", "mean_y", "std_x", "std_y").map { "${tag}noise_$it" }
    }

    private fun shell(command: String): String = automation.executeShellCommand(command).use {
        java.io.FileInputStream(it.fileDescriptor).bufferedReader().use { reader -> reader.readText() }
    }

    private fun main(action: () -> Unit) {
        var result = Result.success(Unit)
        runner.runOnMainSync { result = runCatching(action) }
        result.getOrThrow()
    }

    private fun await(label: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(30)
        }
        error("Timeout waiting for $label")
    }

    private fun idle() = automation.waitForIdle(200, 5000)

    private fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            node ?: return null
            if (predicate(node)) return node
            for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
            return null
        }
        return automation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .firstNotNullOfOrNull { find(it.root) }
    }

    private fun panel() = findNode { it.contentDescription?.toString() == "Flexyboard" }
        ?.let { Rect().also(it::getBoundsInScreen) }

    private fun service() = shell("dumpsys activity service $ime")

    private fun trace(dump: String = service()): List<JSONObject> {
        val source = dump.lineSequence().firstOrNull { it.trimStart().startsWith("FlexyboardParityTrace=") }
            ?.substringAfter("=") ?: return emptyList()
        val entries = JSONObject(source).getJSONArray("entries")
        return (0 until entries.length()).map(entries::getJSONObject)
    }

    private fun editor() = if (activity.second.hasFocus()) activity.second else activity.first

    private fun snapshot(stage: String): JSONObject {
        val dump = service()
        val window = shell("dumpsys input_method")
        val latest = trace(dump).lastOrNull {
            it.getString("boundary") in setOf("lifecycle.startInput", "lifecycle.startInputView")
        }?.getJSONArray("values")
        val state = JSONObject().put("stage", stage).put("uptimeMs", SystemClock.uptimeMillis())
            .put("panel", panel()?.toShortString())
            .put("mInputShown", Regex("""mInputShown=(true|false)""").find(window)?.groupValues?.get(1)?.toBoolean())
            .put("nativeGeometry", Regex("""native=([0-9.]+) x ([0-9.]+)""").find(dump)?.groupValues?.drop(1))
            .put("generation", latest?.optLong(0)).put("connection", latest?.optInt(1))
        main {
            val edit = editor()
            state.put("activity", System.identityHashCode(activity)).put("editor", System.identityHashCode(edit))
                .put("orientation", activity.resources.configuration.orientation)
                .put("windowFocus", activity.hasWindowFocus()).put("editorFocus", edit.hasFocus())
                .put("imeInsetsVisible", edit.rootWindowInsets?.isVisible(WindowInsets.Type.ime()))
                .put("length", edit.length()).put("selection", JSONArray(listOf(edit.selectionStart, edit.selectionEnd)))
                .put("composing", JSONArray(listOf(BaseInputConnection.getComposingSpanStart(edit.text),
                    BaseInputConnection.getComposingSpanEnd(edit.text))))
        }
        return state
    }

    private fun show(edit: EditText) {
        main {
            activity.form.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
            check(edit.requestFocus())
            activity.getSystemService(InputMethodManager::class.java).showSoftInput(edit, 0)
        }
        var previous: Rect? = null
        await("visible IME with stable native geometry") {
            var visible = false
            main { visible = edit.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true && edit.hasFocus() }
            val bounds = panel()
            val stable = bounds != null && bounds == previous
            previous = bounds
            if (visible && stable && bounds != null) {
                val dump = service()
                dump.contains("native=${bounds.width().toFloat()} x ${bounds.height().toFloat()}") && dump.contains("FLKey ")
            } else false
        }
        idle()
    }

    private fun hide() {
        main { activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(editor().windowToken, 0) }
        await("hidden Flexyboard") { panel() == null }
    }

    private fun key(type: Int): Pair<Float, Float> {
        var stableBounds: android.graphics.Rect? = null
        await("panel for key type $type") {
            stableBounds = panel()
            stableBounds?.let { service().contains("native=${it.width().toFloat()} x ${it.height().toFloat()}") } == true
        }
        val bounds = checkNotNull(stableBounds)
        val line = service().lineSequence().map(String::trim).first {
            it.startsWith("FLKey ") && it.contains(" type=$type ")
        }
        val center = line.substringAfter("center=").substringBefore(" ").split(",").map(String::toFloat)
        return bounds.left + center[0] to bounds.top + center[1]
    }

    private fun motion(action: Int, at: Pair<Float, Float>, down: Long) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.first, at.second, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        try { check(automation.injectInputEvent(event, true)) } finally { event.recycle() }
    }

    private fun tap(at: Pair<Float, Float>) {
        val down = SystemClock.uptimeMillis()
        motion(MotionEvent.ACTION_DOWN, at, down)
        val remainingContact = down + 35 - SystemClock.uptimeMillis()
        if (remainingContact > 0) SystemClock.sleep(remainingContact)
        motion(MotionEvent.ACTION_UP, at, down)
        idle()
    }

    private fun launch(type: Class<out LifecycleEditorActivity>, privateField: Boolean = false) {
        InputDiagnostics.saveControls(context)
        activity = runner.startActivitySync(Intent(context, type).putExtra("private", privateField)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LifecycleEditorActivity
        await("editor window focus") {
            var focused = false
            main { focused = activity.hasWindowFocus() }
            focused
        }
        show(activity.first)
    }

    private fun rotate(rotation: Int, orientation: Int, monitor: Instrumentation.ActivityMonitor,
        retained: Boolean) {
        val previous = activity
        check(automation.setRotation(rotation))
        await("editor orientation $orientation") {
            val candidate = if (retained) previous else monitor.lastActivity as? LifecycleEditorActivity
            var ready = false
            main {
                ready = candidate != null && (retained || candidate !== previous) &&
                    candidate.resources.configuration.orientation == orientation && candidate.hasWindowFocus()
            }
            if (ready) activity = checkNotNull(candidate)
            ready
        }
        idle()
    }

    private fun rotation(retained: Boolean, mode: String) {
        val type = if (retained) RetainedLifecycleEditorActivity::class.java else LifecycleEditorActivity::class.java
        val monitor = runner.addMonitor(type.name, null, false)
        try {
            launch(type)
            if (mode == "language") {
                val toggle = findNode { it.text?.toString() in listOf("EN → RU", "RU → EN") }
                check(toggle?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
                idle()
            }
            tap(key(1))
            if (mode == "intentional-hide") hide()
            if (mode == "focus-lost") main {
                activity.form.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                check(activity.form.requestFocus())
                check(!activity.first.hasFocus() && !activity.second.hasFocus())
            }
            val points = JSONArray().put(snapshot("portrait-before"))
            val space = if (mode == "trackpad") key(5) else null
            val down = SystemClock.uptimeMillis()
            if (space != null) {
                motion(MotionEvent.ACTION_DOWN, space, down)
                await("trackpad entry") { trace().any { it.getString("boundary") == "trackpad.state" &&
                    it.getJSONArray("values").optInt(0) == 1 } }
            }
            rotate(UiAutomation.ROTATION_FREEZE_90, Configuration.ORIENTATION_LANDSCAPE, monitor, retained)
            if (space != null) motion(MotionEvent.ACTION_CANCEL, space, down)
            points.put(snapshot("landscape"))
            rotate(UiAutomation.ROTATION_FREEZE_0, Configuration.ORIENTATION_PORTRAIT, monitor, retained)
            points.put(snapshot("portrait-after"))
            show(activity.first)
            val before = snapshot("explicit-reopen")
            points.put(before)
            tap(key(1))
            val after = snapshot("typed-after")
            points.put(after)
            rows.put(JSONObject().put("id", "rotation-${if (retained) "retained" else "recreated"}-$mode")
                .put("observations", points).put("typingAfterReopen", after.getInt("length") > before.getInt("length"))
                .put("trace", JSONArray(trace().filter { it.getString("boundary").startsWith("lifecycle.") ||
                    it.getString("boundary") in setOf("session.owner", "native.geometry", "trackpad.state", "system.subtype",
                        "editor.snapshot.unavailable", "touch.received", "router.dispatch", "native.sendTap.begin") })))
        } finally {
            if (::activity.isInitialized) main { activity.finish() }
            runner.removeMonitor(monitor)
            check(automation.setRotation(UiAutomation.ROTATION_FREEZE_0))
            idle()
        }
    }

    private fun noise(): JSONObject {
        val xml = shell("run-as com.flexyboard.app cat shared_prefs/engine-state.xml")
        return JSONObject().apply {
            for (key in noiseKeys) {
                val declaration = Regex("""name="${Regex.escape(key)}"\s+value="([^"]+)" """.trimEnd())
                    .find(xml)?.groupValues?.get(1)?.toDoubleOrNull()
                if (declaration != null && declaration.isFinite()) put(key, declaration)
            }
        }
    }

    private fun privacy() {
        val stages = JSONArray()
        fun capture(label: String) {
            idle()
            stages.put(snapshot(label).put("noise", noise()))
        }
        launch(RetainedLifecycleEditorActivity::class.java)
        capture("normal-empty")
        show(activity.second)
        capture("normal-to-private-empty")
        main {
            activity.first.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        show(activity.first)
        show(activity.second)
        capture("private-a-to-private-b")
        main { activity.replaceSecond() }
        show(activity.second)
        capture("private-recreated-empty")
        tap(key(1))
        capture("private-after-tap")
        hide()
        capture("private-hidden")
        show(activity.second)
        capture("private-shown-again")
        main { activity.getSystemService(InputMethodManager::class.java).restartInput(activity.second) }
        capture("private-restartInput")
        val monitor = runner.addMonitor(RetainedLifecycleEditorActivity::class.java.name, null, false)
        try {
            rotate(UiAutomation.ROTATION_FREEZE_90, Configuration.ORIENTATION_LANDSCAPE, monitor, true)
            capture("private-landscape")
            rotate(UiAutomation.ROTATION_FREEZE_0, Configuration.ORIENTATION_PORTRAIT, monitor, true)
            capture("private-portrait")
        } finally { runner.removeMonitor(monitor) }
        main { activity.first.imeOptions = 0 }
        show(activity.first)
        capture("private-to-normal")
        val trace = trace().filter { it.getString("boundary") in setOf("preference.noiseWrite", "native.owner", "session.owner") ||
            it.getString("boundary").startsWith("lifecycle.") }
        val unexpected = trace.count { it.getString("boundary") == "preference.noiseWrite" &&
            it.getJSONArray("values").let { values -> values.getInt(3) == 1 && values.getInt(4) == 1 } }
        rows.put(JSONObject().put("id", "private-noise").put("stages", stages).put("noiseKeys", JSONArray(noiseKeys))
            .put("trace", JSONArray(trace)).put("admittedPrivateWrites", unexpected))
        check(unexpected == 0)
    }

    fun execute() {
        require(run.matches(Regex("run-[a-zA-Z0-9-]+")))
        val store = KeyboardSettingsStore(context)
        val saved = store.load()
        var failure: String? = null
        try {
            check(android.os.Build.HARDWARE == "ranchu" && android.os.Build.VERSION.SDK_INT == 37 &&
                android.os.Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a")
            check(shell("getprop ro.boot.qemu.avd_name").trim() == "Medium_Phone_API_37.0" &&
                shell("getprop ro.kernel.qemu").trim() == "1" && shell("getconf PAGE_SIZE").trim() == "4096")
            val fallback = shell("ime list -s -a").lineSequence()
                .first { it == "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME" ||
                    it == "com.android.inputmethod.latin/.LatinIME" }
            shell("ime set $fallback")
            shell("ime set $ime")
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            check(automation.setRotation(UiAutomation.ROTATION_FREEZE_0))
            InputDiagnostics.forceEnglish = false
            store.update { current -> current.editExtensions {
                it.copy(visible = true, defaultPage = com.flexyboard.app.extensions.ExtensionPageId.EDITING,
                    enabled = it.enabled + com.flexyboard.app.extensions.ExtensionPageId.EDITING, remember = false)
            } }
            for ((retained, mode) in listOf(true to "composing", false to "composing", true to "trackpad",
                true to "language", true to "focus-lost", false to "intentional-hide")) {
                try {
                    rotation(retained, mode)
                    if (!rows.getJSONObject(rows.length() - 1).getBoolean("typingAfterReopen"))
                        failure = "Typing after explicit reopen did not reach the fixture"
                } catch (error: Exception) {
                    failure = "Incomplete rotation controls"
                    rows.put(JSONObject().put("id", "rotation-$retained-$mode").put("error", error.stackTraceToString()))
                }
            }
            InputDiagnostics.forceEnglish = true
            store.update { it.copy(enabled = (it.enabled + "en-US").distinct()) }
            privacy()
        } catch (error: Throwable) {
            failure = error.stackTraceToString()
        } finally {
            if (::activity.isInitialized) main { activity.finish() }
            automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
            store.save(saved)
        }
        File(context.getExternalFilesDir(null), "$run.json").writeText(JSONObject().put("run", run)
            .put("complete", failure == null).put("failure", failure).put("rows", rows).toString(2))
        runner.finish(if (failure == null) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
    }
}
