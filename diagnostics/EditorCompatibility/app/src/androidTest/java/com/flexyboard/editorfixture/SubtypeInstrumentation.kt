package com.flexyboard.editorfixture

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Uses the real system picker; no direct call to KeyboardService and no settings-provider writes. */
class SubtypeSuite(private val runner: Instrumentation, private val runName: String) {
    private val targetContext get() = runner.targetContext
    private val uiAutomation get() = runner.uiAutomation
    private fun runOnMainSync(action: () -> Unit) = runner.runOnMainSync(action)
    private fun startActivitySync(intent: Intent) = runner.startActivitySync(intent)
    private fun sendKeyDownUpSync(code: Int) = runner.sendKeyDownUpSync(code)
    private fun finish(code: Int, result: Bundle) = runner.finish(code, result)
    private fun shell(command: String): String = uiAutomation.executeShellCommand(command).use {
        java.io.FileInputStream(it.fileDescriptor).bufferedReader().use { reader -> reader.readText() }
    }
    private fun readActive(): String? = try {
        JSONObject(shell("run-as com.flexyboard.app cat files/keyboard-settings.json")).optString("active")
    } catch (_: Exception) { null }
    private fun measuredPanel(): android.graphics.Rect? {
        fun find(node: AccessibilityNodeInfo?): android.graphics.Rect? {
            if (node == null) return null
            if (node.contentDescription?.toString() == "Flexyboard")
                return android.graphics.Rect().also { node.getBoundsInScreen(it) }
            for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
            return null
        }
        val until = SystemClock.uptimeMillis() + 5000
        while (SystemClock.uptimeMillis() < until) {
            uiAutomation.windows.mapNotNull { find(it.root) }.firstOrNull()?.let { return it }
            SystemClock.sleep(50)
        }
        return null
    }
    private fun show(activity: EditorActivity) {
        val until = SystemClock.uptimeMillis() + 10000
        var served = false
        while (!served && SystemClock.uptimeMillis() < until) {
            runOnMainSync {
                activity.plain!!.requestFocus()
                val manager = activity.getSystemService(InputMethodManager::class.java)
                served = manager.isActive(activity.plain)
                if (served) manager.showSoftInput(activity.plain, 0)
            }
            if (!served) SystemClock.sleep(50)
        }
        check(served) { "Subtype editor not served" }
        check(measuredPanel() != null) { "No ready IME panel" }
    }
    fun runIdentity() {
        val row = JSONObject()
        var success = false
        try {
            check(android.os.Build.HARDWARE == "ranchu")
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            val activity = startActivitySync(Intent(targetContext, EditorActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as EditorActivity
            val manager = activity.getSystemService(InputMethodManager::class.java)
            val own = manager.enabledInputMethodList.single { it.packageName == "com.flexyboard.app" }
            check(own.subtypeCount <= 1) { "Expected at most one runtime subtype" }
            row.put("declaredSubtypes", own.subtypeCount)
            val active = readActive() ?: "en-US"
            val before = android.provider.Settings.Secure.getString(targetContext.contentResolver, "default_input_method")
            check(before != own.id) { "Start with a different IME selected" }
            runOnMainSync { manager.showInputMethodPicker() }
            val deadline = SystemClock.uptimeMillis() + 5000
            val matches = mutableListOf<AccessibilityNodeInfo>()
            fun scan(node: AccessibilityNodeInfo?) {
                if (node == null) return
                if (node.text?.toString() == "Flexyboard") matches.add(node)
                for (index in 0 until node.childCount) scan(node.getChild(index))
            }
            while (matches.isEmpty() && SystemClock.uptimeMillis() < deadline) {
                val root = uiAutomation.rootInActiveWindow
                if (root?.packageName?.toString() in setOf("android", "com.android.systemui")) scan(root)
                if (matches.isEmpty()) SystemClock.sleep(50)
            }
            row.put("pickerRows", matches.size)
            check(matches.size == 1) { "Flexyboard picker row count: ${matches.size}" }
            var item = matches.single()
            while (!item.isClickable) item = checkNotNull(item.parent)
            check(item.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            show(activity)
            row.put("selected", android.provider.Settings.Secure.getString(targetContext.contentResolver,
                "default_input_method") == own.id)
            row.put("storedLanguageUnchanged", (readActive() ?: "en-US") == active)
            runOnMainSync { manager.restartInput(activity.plain) }
            show(activity)
            row.put("languageAfterRestartInput", (readActive() ?: "en-US") == active)
            row.put("platformLanguage", manager.currentInputMethodSubtype?.languageTag)
            row.put("platformLanguageMatches", manager.currentInputMethodSubtype?.languageTag == active)
            success = row.getBoolean("selected") && row.getBoolean("storedLanguageUnchanged") &&
                row.getBoolean("languageAfterRestartInput") && row.getBoolean("platformLanguageMatches")
            runOnMainSync { activity.finish() }
        } catch (failure: Throwable) {
            row.put("reason", failure.javaClass.simpleName + ": " + failure.message)
        }
        row.put("status", if (success) "PASS" else "FAIL")
        File(targetContext.getExternalFilesDir(null), "ime-identity.json").writeText(
            JSONObject().put("run", runName).put("complete", success).put("rows", JSONArray().put(row)).toString(2))
        finish(-1, Bundle())
    }

    fun run() {
        val rows = JSONArray()
        try {
            check(android.os.Build.HARDWARE == "ranchu")
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            val activity = startActivitySync(Intent(targetContext, EditorActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as EditorActivity
            for ((tag, labels) in listOf("ru-RU" to listOf("Russian", "Русский"),
                "en-US" to listOf("English", "Английский"))) {
                show(activity)
                uiAutomation.waitForIdle(500, 10000)
                runOnMainSync { activity.getSystemService(InputMethodManager::class.java).showInputMethodPicker() }
                uiAutomation.waitForIdle(500, 10000)
                val imeLabels = activity.getSystemService(InputMethodManager::class.java).inputMethodList
                    .map { it.loadLabel(activity.packageManager).toString() }.toSet()
                val manager = activity.getSystemService(InputMethodManager::class.java)
                val ownIme = manager.inputMethodList.first { it.packageName == "com.flexyboard.app" }
                val ownNames = (0 until ownIme.subtypeCount).map { ownIme.getSubtypeAt(it) }
                    .filter { it.languageTag == tag }.map {
                        it.getDisplayName(activity, ownIme.packageName, ownIme.serviceInfo.applicationInfo).toString()
                    }
                val otherNames = manager.enabledInputMethodList.filter { it.packageName != ownIme.packageName }.flatMap { ime ->
                    manager.getEnabledInputMethodSubtypeList(ime, true).map {
                        it.getDisplayName(activity, ime.packageName, ime.serviceInfo.applicationInfo).toString()
                    }
                }.toSet()
                val uniqueLabels = (labels + ownNames).filter { it !in otherNames }.toSet()
                var ownGroup = false
                fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                    if (node == null) return null
                    val text = node.text?.toString().orEmpty()
                    if (text == "Flexyboard" || node.contentDescription?.toString() == "Flexyboard") ownGroup = true
                    else if (text in imeLabels) ownGroup = false
                    if ((ownGroup && labels.any { text.contains(it, true) }) || text in uniqueLabels) return node
                    for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
                    return null
                }
                val pickerUntil = SystemClock.uptimeMillis() + 5000
                var node: AccessibilityNodeInfo? = null
                var pickerRoot: AccessibilityNodeInfo? = null
                while (SystemClock.uptimeMillis() < pickerUntil && node == null) {
                    ownGroup = false
                    val picker = uiAutomation.windows.firstOrNull {
                        it.title?.toString()?.contains("IME Switcher", true) == true
                    }?.root ?: uiAutomation.rootInActiveWindow
                    pickerRoot = picker
                    node = find(picker)
                    if (node == null) SystemClock.sleep(50)
                }
                if (node == null) {
                    val labelsSeen = JSONArray()
                    fun labelsOf(root: AccessibilityNodeInfo?) {
                        if (root == null) return
                        if (!root.text.isNullOrEmpty()) labelsSeen.put(root.text.toString())
                        for (index in 0 until root.childCount) labelsOf(root.getChild(index))
                    }
                    labelsOf(pickerRoot)
                    rows.put(JSONObject().put("tag", tag).put("status", "PENDING").put("pickerLabels", labelsSeen)
                        .put("reason", "Requested own language row not observed; picker readiness pending"))
                    sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                    continue
                }
                var clickable: AccessibilityNodeInfo = checkNotNull(node)
                while (!clickable.isClickable) {
                    clickable = clickable.parent ?: break
                }
                check(clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                val until = SystemClock.uptimeMillis() + 5000
                var active: String? = null
                while (SystemClock.uptimeMillis() < until) {
                    val raw = uiAutomation.executeShellCommand("run-as com.flexyboard.app cat files/keyboard-settings.json").use {
                        java.io.FileInputStream(it.fileDescriptor).bufferedReader().use { reader -> reader.readText() }
                    }
                    active = try { JSONObject(raw).optString("active") } catch (_: Exception) { null }
                    if (active == tag) break
                    SystemClock.sleep(50)
                }
                val ownSelected = android.provider.Settings.Secure.getString(targetContext.contentResolver,
                    "default_input_method").startsWith("com.flexyboard.app/")
                @Suppress("DEPRECATION")
                val systemTag = activity.getSystemService(InputMethodManager::class.java).currentInputMethodSubtype?.languageTag
                rows.put(JSONObject().put("tag", tag).put("api", android.os.Build.VERSION.SDK_INT)
                    .put("systemTag", systemTag).put("systemSubtypeMatches", systemTag == tag)
                    .put("ownSelected", ownSelected).put("activeMatches", active == tag)
                    .put("status", if (ownSelected && active == tag) "PASS" else "FAIL"))
                val serviceDump = shell("dumpsys activity service com.flexyboard.app/.ime.KeyboardService")
                serviceDump.lineSequence().map { it.trim() }.firstOrNull {
                    it.startsWith("FlexyboardCompatibilityTrace=")
                }?.substringAfter("=")?.let {
                    rows.getJSONObject(rows.length() - 1).put("callbackTrace", JSONArray(it))
                }
                runOnMainSync {
                    activity.getSystemService(InputMethodManager::class.java).restartInput(activity.plain)
                }
                uiAutomation.waitForIdle(500, 10000)
                val last = rows.getJSONObject(rows.length() - 1)
                last.put("activeAfterRestartInput", readActive() == tag)
                val pidBefore = checkNotNull(shell("pidof com.flexyboard.app:ime").trim().toIntOrNull()) {
                    "No own IME PID before restart"
                }
                last.put("imePidBefore", pidBefore)
                // Preserve the selected IME/subtype; ime set without a subtype changes that state.
                shell("run-as com.flexyboard.app kill -9 $pidBefore")
                val processUntil = SystemClock.uptimeMillis() + 10000
                var pidAfter: Int? = null
                while (SystemClock.uptimeMillis() < processUntil) {
                    pidAfter = shell("pidof com.flexyboard.app:ime").trim().toIntOrNull()
                    if (pidAfter != null && pidAfter != pidBefore) break
                    SystemClock.sleep(50)
                }
                show(activity)
                uiAutomation.waitForIdle(500, 10000)
                @Suppress("DEPRECATION")
                val systemAfterRestart = activity.getSystemService(InputMethodManager::class.java).currentInputMethodSubtype?.languageTag
                last.put("systemTagAfterProcessRestart", systemAfterRestart)
                last.put("systemSubtypeAfterProcessRestartMatches", systemAfterRestart == tag)
                last.put("imePidAfter", pidAfter)
                last.put("newImeProcess", pidAfter != null && pidBefore != pidAfter)
                last.put("activeAfterProcessRestart", readActive() == tag)
                val afterRestartDump = shell("dumpsys activity service com.flexyboard.app/.ime.KeyboardService")
                val negativeProbe = JSONObject(afterRestartDump.lineSequence().map { it.trim() }
                    .first { it.startsWith("FlexyboardCompatibilityProbe=") }.substringAfter("="))
                last.put("privateWordAbsentAfterProcessRestart", !negativeProbe.getBoolean("stored") &&
                    !negativeProbe.getBoolean("nativeLower") && !negativeProbe.getBoolean("nativeTitle"))
                runOnMainSync {
                    activity.plain!!.setText("")
                    activity.plain!!.setSelection(0)
                    activity.getSystemService(InputMethodManager::class.java).restartInput(activity.plain)
                    activity.getSystemService(InputMethodManager::class.java).showSoftInput(activity.plain, 0)
                }
                uiAutomation.waitForIdle(500, 10000)
                fun panel(node: AccessibilityNodeInfo?): android.graphics.Rect? {
                    if (node == null) return null
                    if (node.contentDescription?.toString() == "Flexyboard")
                        return android.graphics.Rect().also { node.getBoundsInScreen(it) }
                    for (index in 0 until node.childCount) panel(node.getChild(index))?.let { return it }
                    return null
                }
                val bounds = measuredPanel()
                if (bounds != null) {
                    val x = bounds.left + bounds.width() * .05f
                    val y = bounds.top + bounds.height() * .125f
                    val down = SystemClock.uptimeMillis()
                    for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                        val event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                        event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                        check(uiAutomation.injectInputEvent(event, true))
                        event.recycle()
                        SystemClock.sleep(40)
                    }
                    uiAutomation.waitForIdle(250, 5000)
                    runOnMainSync {
                        val text = activity.plain!!.text
                        last.put("languageInputMatches", text.toString().equals(if (tag == "ru-RU") "й" else "q", true))
                        val spans = text.getSpans(0, text.length, android.text.style.SuggestionSpan::class.java)
                        last.put("suggestionLocaleMatches", spans.any { it.localeObject?.toLanguageTag() == tag })
                    }
                }
                if (!last.optBoolean("languageInputMatches") || !last.optBoolean("suggestionLocaleMatches"))
                    last.put("status", "FAIL")
                if (!last.optBoolean("privateWordAbsentAfterProcessRestart") || !last.optBoolean("systemSubtypeAfterProcessRestartMatches") || !last.optBoolean("newImeProcess") || !last.optBoolean("activeAfterRestartInput") ||
                    !last.optBoolean("activeAfterProcessRestart")) last.put("status", "FAIL")
            }
            runOnMainSync { activity.finish() }
        } catch (failure: Throwable) {
            rows.put(JSONObject().put("status", "FAIL").put("reason", failure.javaClass.simpleName + ": " + failure.message))
        }
        File(targetContext.getExternalFilesDir(null), "subtype.json").writeText(JSONObject().put("run", runName).put("rows", rows).toString(2))
        finish(-1, Bundle())
    }
}
