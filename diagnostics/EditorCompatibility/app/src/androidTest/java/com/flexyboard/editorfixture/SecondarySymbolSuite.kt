package com.flexyboard.editorfixture

import android.app.Instrumentation
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputMethodManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The system routes real touchscreen events to the IME while this fixture owns the editor. */
internal class SecondarySymbolSuite(private val runner: Instrumentation, private val run: String) {
    private val ui get() = runner.uiAutomation
    private val context get() = runner.targetContext
    private lateinit var activity: EditorActivity
    private val rows = JSONArray()

    fun execute() {
        var complete = false
        try {
            check(android.os.Build.HARDWARE == "ranchu")
            ui.serviceInfo = ui.serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            activity = runner.startActivitySync(Intent(context, EditorActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as EditorActivity
            field("text")
            val initial = keyboardLanguage()
            for ((language, letter) in listOf("English" to "q", "Русский" to "й")) {
                if (keyboardLanguage() != language) click(toolbarActionNode(ui, "EN → RU", "RU → EN"))
                await { keyboardLanguage() == language }
                val key = find(letter, letter.uppercase())
                click(key)
                checkResult("tap-$language", value().equals(letter, ignoreCase = true))
                field("text", "abcd", 2, 2)
                checkResult("popup-$language-middle", hold(find(letter, letter.uppercase()), '1') && value() == "ab1cd")
                field("text", "abcd", 1, 3)
                checkResult("popup-$language-selection", hold(find(letter, letter.uppercase()), '1') && value() == "a1d")
                field("text")
                checkResult("cancel-$language", hold(find(letter, letter.uppercase()), '1', cancel = true) && value().isEmpty())
            }
            if (keyboardLanguage() != initial) click(toolbarActionNode(ui, "EN → RU", "RU → EN"))
            await { keyboardLanguage() == initial }
            val keyLabel = if (initial == "English") "q" else "й"
            for (kind in listOf("password", "no-learning", "no-suggestions")) {
                field(kind)
                val before = value().length
                val popup = hold(find(keyLabel, keyLabel.uppercase()), '1')
                val privacy = kind != "password" || !hasComposing()
                checkResult("field-$kind", popup && value().length == before + 1 && value().last() == '1' && privacy)
            }
            field("text")
            val punctuation = find(".")
            checkResult("drag-to-alternate", hold(punctuation, alternate = true) && value().length == 1 && value() != ".")
            complete = (0 until rows.length()).all { rows.getJSONObject(it).getBoolean("passed") }
            main { activity.finish() }
        } catch (failure: Throwable) {
            rows.put(JSONObject().put("passed", false).put("reason", failure.javaClass.simpleName + ": " + failure.message))
        }
        File(context.getExternalFilesDir(null), "secondary.json").writeText(
            JSONObject().put("run", run).put("complete", complete).put("rows", rows).toString(2))
        runner.finish(-1, Bundle())
    }

    private fun main(action: () -> Unit) {
        var failure: Throwable? = null
        runner.runOnMainSync { failure = runCatching(action).exceptionOrNull() }
        failure?.let { throw it }
    }

    private fun field(kind: String, text: String = "", start: Int = 0, end: Int = start) {
        main {
            activity.select(kind)
            activity.plain!!.setText(text)
            activity.plain!!.setSelection(start, end)
            activity.plain!!.requestFocus()
        }
        val manager = activity.getSystemService(InputMethodManager::class.java)
        await {
            var served = false
            main {
                served = manager.isActive(activity.plain)
                if (served) manager.showSoftInput(activity.plain, 0)
            }
            served
        }
        ui.waitForIdle(300, 5000)
        await { keyboardLanguage() != null }
    }

    private fun value(): String {
        var text = ""
        main { text = activity.plain!!.text.toString() }
        return text
    }

    private fun hasComposing(): Boolean {
        var composing = false
        main { composing = BaseInputConnection.getComposingSpanStart(activity.plain!!.text) >= 0 }
        return composing
    }

    private fun checkResult(id: String, passed: Boolean) {
        rows.put(JSONObject().put("id", id).put("passed", passed))
    }

    private fun traverse(root: AccessibilityNodeInfo?, result: MutableList<AccessibilityNodeInfo>) {
        if (root == null) return
        result += root
        for (index in 0 until root.childCount) traverse(root.getChild(index), result)
    }

    private fun nodes(): List<AccessibilityNodeInfo> = buildList {
        for (window in ui.windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }) traverse(window.root, this)
    }

    private fun keyboardLanguage(): String? = nodes().firstNotNullOfOrNull {
        it.stateDescription?.toString()?.takeIf { label -> label == "English" || label == "Русский" }
    }

    private fun find(vararg names: String): AccessibilityNodeInfo {
        var hit: AccessibilityNodeInfo? = null
        await {
            hit = nodes().firstOrNull { it.text?.toString() in names || it.contentDescription?.toString() in names }
            hit != null
        }
        return checkNotNull(hit)
    }

    private fun panelChildren(): List<AccessibilityNodeInfo> {
        val panel = nodes().firstOrNull { it.contentDescription?.toString() == "Flexyboard" } ?: return emptyList()
        return (0 until panel.childCount).mapNotNull(panel::getChild)
    }

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)

    private fun click(node: AccessibilityNodeInfo) {
        val rect = bounds(node)
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, rect, down)
        touch(MotionEvent.ACTION_UP, rect, down)
        ui.waitForIdle(250, 5000)
    }

    private fun hold(node: AccessibilityNodeInfo, expected: Char? = null, cancel: Boolean = false,
        alternate: Boolean = false): Boolean {
        val rect = bounds(node)
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, rect, down)
        var options = emptyList<AccessibilityNodeInfo>()
        try {
            await {
                val keys = panelChildren()
                if (keys.size in 1..20) options = keys
                options.isNotEmpty()
            }
        } finally {
            val destination = options.getOrNull(if (alternate) 1 else 0)?.let(::bounds)
            if (cancel || destination == null) touch(MotionEvent.ACTION_CANCEL, rect, down)
            else {
                if (alternate) touch(MotionEvent.ACTION_MOVE, destination, down)
                touch(MotionEvent.ACTION_UP, if (alternate) destination else rect, down)
            }
        }
        ui.waitForIdle(250, 5000)
        return options.isNotEmpty() && (expected == null || options.first().text?.toString() == expected.toString()) &&
            (!alternate || options.size >= 2)
    }

    private fun touch(action: Int, rect: Rect, down: Long) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, rect.exactCenterX(), rect.exactCenterY(), 0)
        try {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            check(ui.injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }

    private fun await(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 5000
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return
            SystemClock.sleep(40)
        }
        error("Timed out waiting for fixture state")
    }
}
