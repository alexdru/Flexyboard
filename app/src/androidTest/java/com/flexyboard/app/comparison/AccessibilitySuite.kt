package com.flexyboard.app.comparison

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.WindowInsets
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Exercises the virtual tree against the real IME process and a synthetic EditText. */
internal class AccessibilitySuite(private val runner: Instrumentation) {
    private val rows = JSONArray()
    private lateinit var activity: ComparisonActivity
    private lateinit var ui: UiAutomation
    private val manager get() = activity.getSystemService(AccessibilityManager::class.java)
    private val input get() = activity.getSystemService(InputMethodManager::class.java)

    fun run(runName: String, talkback: Boolean, extended: Boolean) {
        check(runName.matches(Regex("[a-zA-Z0-9-]+")))
        check(android.os.Build.HARDWARE == "ranchu")
        val result = JSONObject().put("run", runName).put("api", android.os.Build.VERSION.SDK_INT)
            .put("talkback", talkback).put("extended", extended).put("rows", rows)
        val response = Bundle()
        val store = com.flexyboard.app.engine.KeyboardSettingsStore(runner.targetContext)
        val saved = store.load()
        try {
            store.update { current -> current.editExtensions {
                it.copy(visible = true, defaultPage = com.flexyboard.app.extensions.ExtensionPageId.EDITING,
                    enabled = it.enabled + com.flexyboard.app.extensions.ExtensionPageId.EDITING, remember = false)
            } }
            ui = runner.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            ui.serviceInfo = ui.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            activity = runner.startActivitySync(Intent(runner.targetContext, ComparisonActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ComparisonActivity
            // Instrumentation startup may restart the IME process. Bind the fresh session
            // after this marked editor exists, as the other on-device suites do.
            val fallback = shell("ime list -s -a").lineSequence().firstOrNull {
                it == "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME" ||
                    it == "com.android.inputmethod.latin/.LatinIME"
            } ?: error("Missing system keyboard")
            shell("ime set $fallback")
            check(shell("ime set com.flexyboard.app/.ime.KeyboardService").contains("selected"))
            await("editor window focus") { activity.hasWindowFocus() }
            main {
                activity.editor.requestFocus()
                activity.window.insetsController?.show(WindowInsets.Type.ime())
                input.showSoftInput(activity.editor, InputMethodManager.SHOW_IMPLICIT)
            }
            val screen = activity.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
            awaitNode {
                panel()?.takeIf { screen.contains(bounds(it)) && bounds(it).height() > 0 && it.childCount > 0 }
            }
            if (key("q") == null) {
                check(languageButton("RU → EN").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }
            val first = awaitNode { key("q") }
            if (talkback) {
                talkback(first, runName, extended)
            } else {
                check(!manager.isTouchExplorationEnabled)
                virtualTree(first)
            }
            result.put("complete", true)
        } catch (failure: Throwable) {
            result.put("complete", false).put("failure", failure.stackTraceToString())
            if (::ui.isInitialized) {
                result.put("windows", JSONArray(ui.windows.map { it.type }))
                result.put("focusedWindow", shell("dumpsys window").lineSequence().firstOrNull { it.contains("mCurrentFocus") })
                result.put("visibleKeyLabels", JSONArray(panel()?.let(::children).orEmpty().map { it.text?.toString() }))
            }
            response.putString("failure", failure.stackTraceToString())
        } finally {
            store.save(saved)
        }
        File(runner.targetContext.getExternalFilesDir(null), "accessibility-$runName.json").writeText(result.toString(2))
        runner.finish(if (result.getBoolean("complete")) Activity.RESULT_OK else Activity.RESULT_CANCELED, response)
    }

    private fun virtualTree(first: AccessibilityNodeInfo) {
        val panel = awaitNode(::panel)
        val panelBounds = bounds(panel)
        val keys = children(panel)
        check(keys.size >= 26)
        check(keys.all { it.isClickable && it.isFocusable && it.isVisibleToUser && panelBounds.contains(bounds(it)) })
        check(bounds(first).width() in 1 until panelBounds.width())
        pass("node-bounds", "Native EN keys are individually clickable in the panel",
            JSONObject().put("keys", keys.size).put("panel", panelBounds.toShortString())
                .put("q", bounds(first).toShortString()))

        check(first.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS))
        await("key focus") { key("q")?.isAccessibilityFocused == true }
        check(length() == 0)
        check(first.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        await("one q") { contents().equals("q", ignoreCase = true) }
        pass("focus-and-activate", "Focus leaves EditText empty, click inserts one Q")

        click("Space")
        await("space") { contents().endsWith(" ") }
        click("Backspace")
        await("delete space") { length() == 1 }
        pass("space-backspace", "Space and Backspace execute once")

        val moveLeft = com.flexyboard.app.R.id.access_cursor_left
        val moveRight = com.flexyboard.app.R.id.access_cursor_right
        val cursor = awaitNode { imeRoots().asSequence().flatMap(::descendants)
            .firstOrNull { node -> node.actionList.any { it.id == moveLeft } } }
        check(cursor.performAction(moveLeft))
        await("cursor moved left") { selection() == 0 }
        check(cursor.performAction(moveRight))
        await("cursor moved right") { selection() == 1 }
        pass("toolbar-cursor", "Accessible cursor actions apply both Android DPAD directions")

        val shift = awaitNode { key("Shift") }
        check(shift.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
        await("native caps lock") { key("Shift")?.stateDescription?.toString() == "Caps Lock" }
        check(!shift.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
        click("Shift")
        await("caps lock reset") { key("Shift")?.stateDescription?.toString() != "Caps Lock" }
        pass("shift-caps-lock", "Long action enables native Caps Lock and invalidates the prior Shift node")

        val oldKey = awaitNode { key("q") }
        click("Symbols")
        await("symbols keys") { key("q") == null && key("1") != null }
        check(!oldKey.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        click("1")
        await("symbol insertion") { contents().endsWith("1") }
        pass("symbols-and-stale-key", "Symbol activation works and cached EN key is rejected")

        main {
            activity.other.requestFocus()
            input.restartInput(activity.other)
            input.showSoftInput(activity.other, InputMethodManager.SHOW_IMPLICIT)
        }
        awaitNode { key("q") }
        check(!oldKey.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        val oldOwnerKey = awaitNode { key("q") }
        main {
            activity.editor.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            activity.editor.setText("qevzuntral")
            activity.editor.setSelection(activity.editor.length())
            activity.editor.requestFocus()
            input.restartInput(activity.editor)
            input.showSoftInput(activity.editor, InputMethodManager.SHOW_IMPLICIT)
        }
        await("password input") { key("q") != null && !oldOwnerKey.refresh() }
        check(!oldOwnerKey.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        val imeNodes = imeRoots().flatMap { descendants(it).toList() }
        check(imeNodes.none { it.text?.contains("qevzuntral") == true || it.contentDescription?.contains("qevzuntral") == true })
        check(imeNodes.none { it.isClickable && it.text?.toString()?.equals("qevzuntral", true) == true })
        pass("owner-and-password", "Previous editor actions are rejected and no password text appears in the IME tree")

        val language = languageButton("EN → RU")
        val english = awaitNode { key("Space") }
        check(language.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        val russian = awaitNode { key("Пробел") }
        check(!english.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        check(bounds(russian).width() > 0)
        pass("language-generation", "RU keyboard exposes Russian names and revokes EN nodes")

        main { input.hideSoftInputFromWindow(activity.editor.windowToken, 0) }
        await("hidden IME") { panel() == null }
        check(!russian.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        main { input.showSoftInput(activity.editor, InputMethodManager.SHOW_IMPLICIT) }
        awaitNode(::panel)
        pass("hide-show", "Hidden nodes reject actions and the keyboard tree is recreated")
        if (key("Пробел") != null) check(languageButton("RU → EN").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        awaitNode { key("q") }
    }

    private fun talkback(first: AccessibilityNodeInfo, runName: String, extended: Boolean) {
        await("touch exploration enabled") { manager.isTouchExplorationEnabled }
        val directory = runner.targetContext.getExternalFilesDir(null)
        fun requestTouch(stage: String, position: Rect) {
            val ready = File(directory, "accessibility-$runName-$stage")
            val temporary = File(directory, "accessibility-$runName-$stage.tmp")
            temporary.writeText("${position.centerX()} ${position.centerY()}")
            check(temporary.renameTo(ready))
        }

        fun exploreAndActivate(node: AccessibilityNodeInfo, suffix: String) {
            val position = bounds(node)
            val contentsBefore = contents()
            val label = node.text?.toString()
            check(!label.isNullOrBlank())
            var observedHover = false
            ui.executeAndWaitForEvent({
                requestTouch("explore$suffix", position)
            }, { event ->
                if (event.eventType == AccessibilityEvent.TYPE_VIEW_HOVER_ENTER &&
                    event.packageName?.toString() == activity.packageName &&
                    (event.text.any { it.toString() == label } || event.source?.text?.toString() == label)) {
                    observedHover = true
                }
                observedHover && event.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_END
            }, 45_000)
            await("TalkBack accessibility focus for $label") {
                ui.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.let {
                    it.text?.toString() == label && bounds(it) == position
                } == true
            }
            check(contents() == contentsBefore)
            var observedClick = false
            var interactionEnded = false
            ui.executeAndWaitForEvent({
                requestTouch("activate$suffix", position)
            }, { event ->
                if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED &&
                    event.packageName?.toString() == activity.packageName) observedClick = true
                if (event.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_END) interactionEnded = true
                observedClick && interactionEnded
            }, 45_000)
        }

        exploreAndActivate(first, if (extended) "-letter" else "")
        pass("talkback-explore", "A hardware touch reaches Q and TalkBack focuses it without inserting text")
        await("TalkBack double tap inserts Q once", 45_000) { contents().equals("q", true) }
        check(length() == 1)
        pass("talkback-double-tap", "TalkBack double tap inserts exactly one Q")
        if (!extended) return

        exploreAndActivate(awaitNode { key("Space") }, "-space")
        await("TalkBack Space") { length() == 2 && contents().endsWith(" ") }
        exploreAndActivate(awaitNode { key("Backspace") }, "-delete")
        await("TalkBack Backspace") { contents().equals("q", true) }
        pass("talkback-space-backspace", "The dedicated Space and Backspace each execute once")

        val shift = awaitNode { key("Shift") }
        val letterBeforeShift = awaitNode { key("q") }.text.toString()
        exploreAndActivate(shift, "-shift")
        await("TalkBack Shift changes visible key case") {
            key("q")?.text?.toString()?.let { it != letterBeforeShift && it.equals(letterBeforeShift, true) } == true
        }
        check(length() == 1)
        pass("talkback-shift", "Activation changes the visible letter case without inserting text",
            JSONObject().put("before", letterBeforeShift).put("after", key("q")?.text?.toString()))

        exploreAndActivate(awaitNode { key("Symbols") }, "-symbols")
        await("TalkBack Symbols") { key("q") == null && key("1") != null }
        exploreAndActivate(awaitNode { key("1") }, "-digit")
        await("TalkBack symbol insertion") { length() == 2 && contents().endsWith("1") }
        pass("talkback-symbols", "The symbols layout appears and digit 1 inserts once")

        exploreAndActivate(languageButton("EN → RU"), "-language")
        awaitNode { key("Пробел") }
        exploreAndActivate(awaitNode { key("й") }, "-russian")
        await("TalkBack Cyrillic") { length() == 3 && contents().last().lowercaseChar() == 'й' }
        pass("talkback-language-cyrillic", "The toolbar switches language and a Russian virtual key inserts once")

        exploreAndActivate(awaitNode { key("Ввод") }, "-enter")
        await("TalkBack Enter") { contents().endsWith("\n") }
        check(contents().count { it == '\n' } == 1)
        pass("talkback-enter", "Enter inserts one line break")

        main { input.hideSoftInputFromWindow(activity.editor.windowToken, 0) }
        await("hidden TalkBack IME") { panel() == null }
        main { input.showSoftInput(activity.editor, InputMethodManager.SHOW_IMPLICIT) }
        awaitNode(::panel)
        pass("talkback-hide-show", "The window and virtual tree close and reopen with TalkBack enabled")
    }

    private fun shell(command: String): String = ui.executeShellCommand(command).use {
        java.io.FileInputStream(it.fileDescriptor).bufferedReader().use { reader -> reader.readText() }
    }

    private fun languageButton(label: String) = awaitNode {
        imeRoots().asSequence().flatMap(::descendants).firstOrNull { it.text?.toString() == label }
    }

    private fun click(label: String) = check(awaitNode { key(label) }.performAction(AccessibilityNodeInfo.ACTION_CLICK))

    private fun imeRoots() = ui.windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        .mapNotNull { it.root }

    private fun panel() = imeRoots().asSequence().flatMap(::descendants)
        .firstOrNull { it.contentDescription?.toString() == "Flexyboard" }

    private fun key(label: String) = panel()?.let(::children)?.firstOrNull { it.text?.toString().equals(label, true) }
    private fun children(node: AccessibilityNodeInfo) = (0 until node.childCount).mapNotNull(node::getChild)
    private fun descendants(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> =
        sequenceOf(node) + children(node).asSequence().flatMap(::descendants)

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)

    private fun awaitNode(find: () -> AccessibilityNodeInfo?): AccessibilityNodeInfo {
        var node: AccessibilityNodeInfo? = null
        await("accessibility node") { node = find(); node != null }
        return checkNotNull(node)
    }

    private fun await(description: String, timeoutMs: Long = 8_000, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(30)
        }
        error("Condition not observed: $description")
    }

    private fun pass(id: String, expectation: String, observed: JSONObject = JSONObject()) {
        rows.put(JSONObject().put("id", id).put("status", "PASS").put("expected", expectation).put("observed", observed))
    }

    private fun selection(): Int {
        var selection = -1
        main { selection = activity.editor.selectionStart }
        return selection
    }

    private fun length() = contents().length
    private fun contents(): String {
        var text = ""
        main { text = activity.editor.text.toString() }
        return text
    }

    private fun main(action: () -> Unit) = runner.runOnMainSync(action)
}
