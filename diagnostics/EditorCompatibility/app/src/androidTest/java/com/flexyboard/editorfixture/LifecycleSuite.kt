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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Cross-application ownership tests using only the two local Flexyboard fixture applications. */
class LifecycleSuite(private val runner: Instrumentation, private val runName: String) {
    private val automation get() = runner.uiAutomation
    private fun main(action: () -> Unit) = runner.runOnMainSync(action)
    private fun shell(command: String): String = automation.executeShellCommand(command).use {
        java.io.FileInputStream(it.fileDescriptor).bufferedReader().use { reader -> reader.readText() }
    }
    private fun dump() = shell("dumpsys activity service com.flexyboard.app/.ime.KeyboardService")
    private fun find(root: AccessibilityNodeInfo?, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (root == null) return null
        if (predicate(root)) return root
        for (index in 0 until root.childCount) find(root.getChild(index), predicate)?.let { return it }
        return null
    }
    private fun node(predicate: (AccessibilityNodeInfo) -> Boolean) =
        automation.windows.mapNotNull { find(it.root, predicate) }.firstOrNull()
    private fun await(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        error("Lifecycle condition not observed")
    }
    private fun panel(): android.graphics.Rect {
        var bounds: android.graphics.Rect? = null
        await {
            bounds = node { it.contentDescription?.toString() == "Flexyboard" }?.let {
                android.graphics.Rect().also { rect -> it.getBoundsInScreen(rect) }
            }
            bounds != null
        }
        return checkNotNull(bounds)
    }
    private fun motion(down: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
        try { check(automation.injectInputEvent(event, true)) } finally { event.recycle() }
    }
    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        motion(down, MotionEvent.ACTION_DOWN, x, y); SystemClock.sleep(40)
        motion(down, MotionEvent.ACTION_UP, x, y); SystemClock.sleep(40)
    }
    private fun read(activity: EditorActivity, kind: String): String {
        var text = ""
        if (kind == "web-input") {
            val done = CountDownLatch(1)
            main { activity.web!!.evaluateJavascript("document.getElementById('e').value", {
                text = org.json.JSONTokener(it).nextValue() as String; done.countDown()
            }) }
            check(done.await(3, TimeUnit.SECONDS))
        } else main { text = activity.plain?.text?.toString() ?: activity.composeValue.text }
        return text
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
            for (kind in listOf("text", "compose", "compose-state", "web-input")) for (trackpad in listOf(false, true)) {
                main { activity.select(kind) }
                runner.waitForIdleSync()
                if (kind == "web-input") await {
                    var ready = false; main { ready = activity.webReady }; ready
                }
                await {
                    var ready = false
                    main {
                        val view = activity.plain ?: activity.web ?: activity.currentFocus
                        view?.requestFocus()
                        ready = view != null && activity.getSystemService(InputMethodManager::class.java).isActive(view)
                        if (ready) activity.getSystemService(InputMethodManager::class.java).showSoftInput(view, 0)
                    }
                    ready
                }
                automation.waitForIdle(500, 10000)
                var bounds = panel()
                val active = JSONObject(shell("run-as com.flexyboard.app cat files/keyboard-settings.json")).getString("active")
                if (active == "ru-RU") {
                    val language = toolbarActionBounds(automation, "RU → EN")
                    tap(language.exactCenterX(), language.exactCenterY())
                    automation.waitForIdle(500, 10000); bounds = panel()
                }
                data class Key(val type: Int, val x: Float, val y: Float)
                val keys = dump().lineSequence().map { it.trim() }.filter { it.startsWith("FLKey ") }.map { line ->
                    val type = line.substringAfter("type=").substringBefore(" ").toInt()
                    val xy = line.substringAfter("center=").substringBefore(" ").split(",").map { it.toFloat() }
                    Key(type, xy[0], xy[1])
                }.toList()
                val letters = keys.filter { it.type == 1 }.groupBy { it.y }.toSortedMap().values.map { it.sortedBy { key -> key.x } }
                check(letters.map { it.size } == listOf(10, 9, 7))
                for (char in "hello") {
                    val labels = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
                    val row = labels.indexOfFirst { char in it }
                    val key = letters[row][labels[row].indexOf(char)]
                    tap(bounds.left + key.x, bounds.top + key.y)
                }
                automation.waitForIdle(250, 5000)
                val before = read(activity, kind)
                val space = keys.single { it.type == 5 }
                val x = bounds.left + space.x; val y = bounds.top + space.y
                val down = SystemClock.uptimeMillis()
                if (trackpad) {
                    motion(down, MotionEvent.ACTION_DOWN, x, y)
                    SystemClock.sleep(450)
                }
                main { activity.startActivity(Intent().setClassName("com.flexyboard.app", "com.flexyboard.app.ui.SetupActivity")) }
                await { node { it.packageName?.toString() == "com.flexyboard.app" && it.className?.toString() == "android.widget.EditText" } != null }
                val target = checkNotNull(node { it.packageName?.toString() == "com.flexyboard.app" && it.className?.toString() == "android.widget.EditText" })
                target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                await { dump().contains("packageName=com.flexyboard.app ") }
                panel()
                val targetBefore = node { it.packageName?.toString() == "com.flexyboard.app" && it.className?.toString() == "android.widget.EditText" }?.text?.toString().orEmpty()
                if (trackpad) {
                    motion(down, MotionEvent.ACTION_MOVE, x - 30 * runner.targetContext.resources.displayMetrics.density, y)
                    motion(down, MotionEvent.ACTION_UP, x, y)
                    automation.waitForIdle(250, 5000)
                }
                val targetAfter = node { it.packageName?.toString() == "com.flexyboard.app" && it.className?.toString() == "android.widget.EditText" }?.text?.toString().orEmpty()
                val backgroundUnchanged = read(activity, kind) == before
                main { activity.startActivity(Intent(activity, EditorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
                await {
                    var focused = false; main { focused = activity.window.decorView.hasWindowFocus() }; focused
                }
                await { dump().contains("packageName=com.flexyboard.editorfixture ") }
                automation.waitForIdle(250, 5000)
                val returnedUnchanged = read(activity, kind) == before
                val pass = before.equals("hello", true) && backgroundUnchanged && returnedUnchanged && targetBefore == targetAfter
                rows.put(JSONObject().put("id", "app-switch-" + kind + if (trackpad) "-trackpad" else "-composing")
                    .put("api", android.os.Build.VERSION.SDK_INT).put("editor", kind).put("initialLength", 0)
                    .put("fixtureMatches", before.equals("hello", true)).put("oldEditorUnchangedWhileBackground", backgroundUnchanged)
                    .put("newEditorUnaffectedByOldRelease", targetBefore == targetAfter)
                    .put("returnedEditorUnchanged", returnedUnchanged).put("status", if (pass) "PASS" else "FAIL"))
                complete = complete && pass
            }
            main { activity.finish() }
        } catch (error: Throwable) {
            complete = false
            rows.put(JSONObject().put("status", "FAIL").put("reason", error.javaClass.simpleName + ": " + error.message)
                .put("stack", JSONArray(error.stackTrace.take(6).map { it.toString() })))
        } finally {
            val now = SystemClock.uptimeMillis()
            try { motion(now, MotionEvent.ACTION_CANCEL, 0f, 0f) } catch (_: Exception) { }
        }
        File(runner.targetContext.getExternalFilesDir(null), "lifecycle.json").writeText(
            JSONObject().put("run", runName).put("rows", rows).put("complete", complete).toString(2))
        runner.finish(if (complete) -1 else 0, Bundle())
    }
}
