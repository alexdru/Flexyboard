package com.flexyboard.editorfixture

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Numeric-only native-key input into real Android editors; no editor-text reports. */
class NumericSuite(private val runner: Instrumentation, private val runName: String) {
    private val automation get() = runner.uiAutomation
    private fun main(action: () -> Unit) = runner.runOnMainSync(action)
    private fun shell(command: String): String = automation.executeShellCommand(command).use {
        java.io.FileInputStream(it.fileDescriptor).bufferedReader().use { reader -> reader.readText() }
    }
    private fun dump() = shell("dumpsys activity service com.flexyboard.app/.ime.KeyboardService")
    private fun panel(): android.graphics.Rect? {
        fun find(node: AccessibilityNodeInfo?): android.graphics.Rect? {
            if (node == null) return null
            if (node.contentDescription?.toString() == "Flexyboard")
                return android.graphics.Rect().also { node.getBoundsInScreen(it) }
            for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
            return null
        }
        return automation.windows.mapNotNull { find(it.root) }.firstOrNull()
    }
    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            check(automation.injectInputEvent(event, true))
            event.recycle()
            SystemClock.sleep(40)
        }
    }
    private fun files(): Map<String, String> {
        val names = shell("run-as com.flexyboard.app find . -type f")
            .lineSequence().filter { it.isNotBlank() }.toList()
        check(names.isNotEmpty() && names.all { it.matches(Regex("[a-zA-Z0-9_./-]+")) })
        return names.associateWith { name ->
            shell("run-as com.flexyboard.app sha256sum $name").trim().also {
                check(Regex("^[a-f0-9]{64} ").containsMatchIn(it))
            }
        }
    }
    fun run() {
        val rows = JSONArray()
        var complete = true
        try {
            check(android.os.Build.HARDWARE == "ranchu")
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            val activity = runner.startActivitySync(Intent(runner.targetContext, EditorActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as EditorActivity
            main { activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            for (kind in listOf("number-password", "number", "phone", "datetime")) {
                main { activity.select(kind) }
                runner.waitForIdleSync()
                var ready = false
                val until = SystemClock.uptimeMillis() + 5000
                while (!ready && SystemClock.uptimeMillis() < until) {
                    main {
                        val manager = activity.getSystemService(InputMethodManager::class.java)
                        if (manager.isActive(activity.plain)) {
                            manager.showSoftInput(activity.plain, 0)
                            ready = true
                        }
                    }
                    if (!ready) SystemClock.sleep(50)
                }
                check(ready)
                automation.waitForIdle(500, 10000)
                var observedPanel: android.graphics.Rect? = null
                var observedDump = ""
                val panelUntil = SystemClock.uptimeMillis() + 10000
                while (SystemClock.uptimeMillis() < panelUntil) {
                    val candidate = panel()
                    val currentDump = dump()
                    val size = Regex("native=([0-9.]+) x ([0-9.]+)").find(currentDump)
                    if (candidate != null && size != null &&
                        candidate.width().toFloat() == size.groupValues[1].toFloat() &&
                        candidate.height().toFloat() == size.groupValues[2].toFloat()) {
                        observedPanel = candidate; observedDump = currentDump; break
                    }
                    main {
                        activity.plain!!.requestFocus()
                        activity.getSystemService(InputMethodManager::class.java).showSoftInput(activity.plain, 0)
                    }
                    SystemClock.sleep(50)
                }
                val bounds = checkNotNull(observedPanel) { "Numeric IME panel did not become observable: $kind" }
                var metadata = observedDump
                var keys = emptyMap<Char, Pair<Float, Float>>()
                fun digits() = metadata.lineSequence().map { it.trim() }
                    .filter { it.startsWith("FlexyboardNumericKey ") }.associate { line ->
                        val digit = line.substringAfter("digit=")[0]
                        val xy = line.substringAfter("center=").split(",").map { it.toFloat() }
                        digit to (xy[0] to xy[1])
                    }
                keys = digits()
                if (keys.size < 10) {
                    // Native type15 is the ordinary user-visible symbols toggle.
                    val toggle = metadata.lineSequence().map { it.trim() }.first { it.startsWith("FLKey ") && " type=15 " in it }
                    val xy = toggle.substringAfter("center=").substringBefore(" ").split(",").map { it.toFloat() }
                    tap(bounds.left + xy[0], bounds.top + xy[1])
                    automation.waitForIdle(250, 5000)
                    metadata = dump(); keys = digits()
                }
                val fixture = "731842"
                check(fixture.all { it in keys }) { "Native digits unavailable: $kind" }
                val privateField = kind == "number-password"
                val before = if (privateField) files() else emptyMap()
                val row = JSONObject().put("id", "numeric-$kind").put("api", android.os.Build.VERSION.SDK_INT)
                    .put("editor", kind).put("initialLength", 0).put("fixture", "six-synthetic-digits")
                rows.put(row)
                for (digit in fixture) {
                    val key = keys.getValue(digit)
                    tap(bounds.left + key.first, bounds.top + key.second)
                }
                automation.waitForIdle(250, 5000)
                main {
                    val text = activity.plain!!.text
                    row.put("fixtureMatches", text.toString() == fixture).put("length", text.length)
                        .put("selectionStart", activity.plain!!.selectionStart).put("selectionEnd", activity.plain!!.selectionEnd)
                        .put("composingStart", android.view.inputmethod.BaseInputConnection.getComposingSpanStart(text))
                }
                val probe = JSONObject(dump().lineSequence().map { it.trim() }
                    .first { it.startsWith("FlexyboardCompatibilityProbe=") }.substringAfter("="))
                row.put("nativePolicyMatches", probe.getBoolean("privateField") == privateField)
                val enter = dump().lineSequence().map { it.trim() }.first { it.startsWith("FLKey ") && " type=3 " in it }
                val enterXY = enter.substringAfter("center=").substringBefore(" ").split(",").map { it.toFloat() }
                tap(bounds.left + enterXY[0], bounds.top + enterXY[1])
                automation.waitForIdle(250, 5000)
                main { row.put("observedEditorAction", activity.lastAction) }
                if (privateField) {
                    val after = files()
                    row.put("persistenceScope", "app-private-regular-files").put("persistenceFileCountBefore", before.size)
                        .put("persistenceFileCountAfter", after.size)
                    row.put("persistenceFilesUnchanged", before == after)
                    row.put("persistenceFileChanges", JSONArray((before.keys + after.keys).sorted()
                        .filter { before[it] != after[it] }
                        .map { it.replace(Regex("private-engine-[a-f0-9-]+"), "private-engine") }))
                    row.put("privateWordAbsentFromPreferences", after.keys.filter { it.removePrefix("./").startsWith("shared_prefs/") }
                        .none { shell("run-as com.flexyboard.app cat $it").contains(fixture) })
                }
                val pass = row.getBoolean("fixtureMatches") && row.getBoolean("nativePolicyMatches") && row.getInt("observedEditorAction") == 6 &&
                    (!privateField || (row.getBoolean("persistenceFilesUnchanged") && row.getBoolean("privateWordAbsentFromPreferences")))
                row.put("status", if (pass) "PASS" else "FAIL")
                complete = complete && pass
            }
            main { activity.finish() }
        } catch (error: Throwable) {
            complete = false
            rows.put(JSONObject().put("status", "FAIL").put("reason", error.javaClass.simpleName + ": " + error.message)
                .put("stack", JSONArray(error.stackTrace.take(6).map { it.toString() })))
        }
        File(runner.targetContext.getExternalFilesDir(null), "numeric.json").writeText(
            JSONObject().put("run", runName).put("complete", complete).put("rows", rows).toString(2))
        runner.finish(if (complete) -1 else 0, Bundle())
    }
}
