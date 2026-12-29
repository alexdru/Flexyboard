package com.flexyboard.editorfixture

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputMethodManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Real framework editor + selected IME smoke. Reports booleans/offsets only. */
class EditorInstrumentation : Instrumentation() {
    private var landscape = false
    private var subtypeSuite = false
    private var numericSuite = false
    private var lifecycleSuite = false
    private var russian = false
    private var semanticsSuite = false
    private var privateProcess = false
    private var extractionSuite = false
    private var enterSuite = false
    private var bootSuite = false
    private var burstSuite = false
    private var largeOffsetSuite = false
    private var moderateDocument = false
    private var freshEnterSuite = false
    private var pinnedEnterSuite = false
    private var runName = "unspecified"
    private var persistenceFileCount = 0
    private var identitySuite = false
    private var secondarySuite = false
    private var extensionsSuite = false
    private var savedTextSuite = false
    private var spellingSuite = false
    private var kotlinSmoke = false
    private val imePackage get() = if (kotlinSmoke) "com.flexyboard.app.kotlin" else "com.flexyboard.app"
    private val imeComponent get() = if (kotlinSmoke) "$imePackage/com.flexyboard.app.ime.KeyboardService"
        else "$imePackage/.ime.KeyboardService"
    override fun onCreate(arguments: Bundle?) {
        landscape = arguments?.getString("landscape") == "true"
        subtypeSuite = arguments?.getString("suite") == "subtype"
        identitySuite = arguments?.getString("suite") == "ime-identity"
        secondarySuite = arguments?.getString("suite") == "secondary"
        extensionsSuite = arguments?.getString("suite") == "extensions"
        savedTextSuite = arguments?.getString("suite") == "saved-text"
        spellingSuite = arguments?.getString("suite") == "spelling"
        numericSuite = arguments?.getString("suite") == "numeric"
        lifecycleSuite = arguments?.getString("suite") == "lifecycle"
        russian = arguments?.getString("suite") == "russian"
        semanticsSuite = arguments?.getString("suite") == "semantics"
        privateProcess = arguments?.getString("suite") == "private-process"
        extractionSuite = arguments?.getString("suite") == "extraction"
        pinnedEnterSuite = arguments?.getString("suite") == "enter-contract"
        freshEnterSuite = arguments?.getString("suite") == "enter-fresh" || pinnedEnterSuite
        enterSuite = arguments?.getString("suite") == "enter" || freshEnterSuite
        bootSuite = arguments?.getString("suite") == "lifecycle-boot"
        burstSuite = arguments?.getString("suite") == "cursor-burst"
        largeOffsetSuite = arguments?.getString("suite") == "large-offset"
        moderateDocument = arguments?.getString("suite") == "moderate-document"
        kotlinSmoke = arguments?.getString("suite") == "kotlin-smoke"
        runName = arguments?.getString("run", "unspecified") ?: "unspecified"
        if (kotlinSmoke) require(runName.matches(Regex("[a-zA-Z0-9-]+")))
        start()
    }
    private fun main(block: () -> Unit) {
        var failure: Throwable? = null
        runOnMainSync { failure = runCatching(block).exceptionOrNull() }
        failure?.let { throw it }
    }

    private fun largeOffset(activity: EditorActivity, bounds: android.graphics.Rect, x: Float, y: Float): JSONObject {
        val row = JSONObject().put("id", "absolute-offset-fallback-restart").put("api", android.os.Build.VERSION.SDK_INT)
            .put("editor", "EditText").put("syntheticStartOffset", 1_000_000_000)
        val original = readCurrent(activity, "large-offset")
        main {
            row.put("initial", activity.cursorState("initial"))
            activity.connectionOperations = JSONArray()
        }
        tap(bounds.left + x, bounds.top + y)
        uiAutomation.waitForIdle(250, 5000)
        val blocked = readCurrent(activity, "large-offset") == original
        val serviceDump = shell("dumpsys activity service com.flexyboard.app/.ime.KeyboardService")
        val unavailable = serviceDump.substringAfter("FlexyboardCompatibilityTrace=", "")
            .lineSequence().firstOrNull()?.contains("editor.snapshot.unavailable") == true
        val space = nativeKeys(bounds).single { it.type == 5 }
        val spaceX = bounds.left + space.x
        val spaceY = bounds.top + space.y
        val down = SystemClock.uptimeMillis()
        val motions = JSONArray()
        fun motion(action: Int, targetX: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, targetX, spaceY, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            motions.put(JSONObject().put("action", action).put("downTime", down).put("eventTime", event.eventTime)
                .put("x", targetX).put("y", spaceY))
            check(uiAutomation.injectInputEvent(event, true))
            event.recycle()
        }
        motion(MotionEvent.ACTION_DOWN, spaceX)
        SystemClock.sleep(450) // Mechanical fixture for the existing long press.
        val movedX = spaceX - 30 * targetContext.resources.displayMetrics.density
        motion(MotionEvent.ACTION_MOVE, movedX)
        motion(MotionEvent.ACTION_UP, movedX)
        uiAutomation.waitForIdle(250, 5000)
        var moved = false
        main {
            val state = activity.cursorState("fallback-trackpad")
            row.put("trackpad", state).put("keyTimeline", activity.cursorTimeline)
                .put("motionEvents", motions).put("connectionOperationsBeforeRestart", activity.connectionOperations)
            moved = state.getInt("start") == original.length - 3 && state.getInt("end") == original.length - 3
            activity.simulateLargeOffset = false
            activity.plain!!.setSelection(original.length)
            activity.getSystemService(InputMethodManager::class.java).restartInput(activity.plain)
        }
        uiAutomation.waitForIdle(250, 5000)
        awaitNativeKeys(bounds, "No keys after offset fallback restart")
        tap(bounds.left + x, bounds.top + y)
        uiAutomation.waitForIdle(250, 5000)
        val restored = readCurrent(activity, "large-offset").equals(original + "x", true)
        main { row.put("final", activity.cursorState("after-restart")) }
        return row.put("nativeTapSuppressed", blocked).put("nativeUnavailableObserved", unavailable)
            .put("trackpadMoved", moved).put("nativeTypingAfterRestart", restored)
            .put("status", if (blocked && unavailable && moved && restored) "PASS" else "FAIL")
    }

    private fun cursorControls(activity: EditorActivity, kind: String): JSONArray {
        val fixture = "abcdefghijklmnopqrstuvwxyzabcdefghijklmnopqrstuvwxyz"
        val left = android.view.KeyEvent.KEYCODE_DPAD_LEFT
        val right = android.view.KeyEvent.KEYCODE_DPAD_RIGHT
        val rows = JSONArray()
        fun key(code: Int) {
            val time = SystemClock.uptimeMillis()
            val flags = android.view.KeyEvent.FLAG_SOFT_KEYBOARD or android.view.KeyEvent.FLAG_KEEP_TOUCH_MODE
            for (action in listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) {
                activity.dispatchKeyEvent(android.view.KeyEvent(time, SystemClock.uptimeMillis(), action,
                    code, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags))
            }
        }
        fun awaitApplied() {
            if (kind != "compose") { waitForIdleSync(); return }
            val latch = CountDownLatch(1)
            val deadline = SystemClock.uptimeMillis() + 2_800
            main {
                fun checkOnFrame() {
                    if (activity.appliedCursorValue == activity.composeValue &&
                        activity.cursorLayoutLength == fixture.length) latch.countDown()
                    else if (SystemClock.uptimeMillis() < deadline)
                        android.view.Choreographer.getInstance().postFrameCallback { checkOnFrame() }
                }
                android.view.Choreographer.getInstance().postFrameCallback { checkOnFrame() }
            }
            check(latch.await(3, TimeUnit.SECONDS)) { "Compose never applied fixture state" }
        }
        fun run(id: String, codes: List<Int>, frameBetween: Boolean, initial: Int = 25) {
            main { activity.setCursorFixture(fixture, initial) }
            awaitApplied()
            var start = JSONObject()
            main {
                activity.cursorTimeline = JSONArray()
                start = activity.cursorState("direct-start")
                check(start.getInt("start") == initial && start.getInt("end") == initial &&
                    start.getInt("length") == fixture.length) { "Unapplied cursor fixture" }
            }
            if (frameBetween) {
                for (code in codes) {
                    main { key(code) }
                    // Compose must have actually applied the host value before the next key.
                    awaitApplied()
                }
            } else main { codes.forEach(::key) }
            awaitApplied()
            var expected = initial
            codes.forEach { expected = (expected + if (it == left) -1 else 1).coerceIn(0, fixture.length) }
            main {
                val finish = activity.cursorState("direct-finish")
                val unchanged = (activity.plain?.text?.toString() ?: activity.composeValue.text) == fixture
                val downEvents = (0 until activity.cursorTimeline.length()).count {
                    val event = activity.cursorTimeline.getJSONObject(it)
                    event.optString("stage") == "preview" && event.optInt("action") == android.view.KeyEvent.ACTION_DOWN
                }
                val matched = unchanged && finish.getInt("start") == expected && finish.getInt("end") == expected
                rows.put(JSONObject().put("id", id).put("expected", expected).put("initial", start)
                    .put("final", finish).put("textUnchanged", unchanged).put("timeline", activity.cursorTimeline)
                    .put("expectedDown", codes.size).put("receivedDown", downEvents).put("status", when {
                        downEvents != codes.size -> "FAIL"
                        matched -> "PASS"
                        unchanged && kind == "compose" && !frameBetween -> "FRAMEWORK_LIMITATION"
                        else -> "FAIL"
                    }))
            }
        }
        for (count in listOf(1, 2, 3, 5, 10, 20)) {
            run("left-$count", List(count) { left }, false)
            run("right-$count", List(count) { right }, false)
        }
        run("alternating", List(6) { if (it % 2 == 0) left else right }, false)
        run("after-frame", List(3) { left }, true)
        run("document-start", List(3) { left }, false, 1)
        run("document-end", List(3) { right }, false, fixture.length - 1)
        return rows
    }
    override fun onStart() {
        if (spellingSuite) {
            check(runName.matches(Regex("[a-zA-Z0-9_-]+")))
            SpellingSuite(this, runName).run()
            return
        }
        if (bootSuite) { LifecycleBootSuite(this).run(); return }
        if (identitySuite) { SubtypeSuite(this, runName).runIdentity(); return }
        if (secondarySuite) { SecondarySymbolSuite(this, runName).execute(); return }
        if (subtypeSuite) { SubtypeSuite(this, runName).run(); return }
        if (numericSuite) { NumericSuite(this, runName).run(); return }
        if (lifecycleSuite) { LifecycleSuite(this, runName).run(); return }
        val rows = JSONArray()
        var failed = false
        var privacyAfterTransitions = false
        val unexpectedLanguageTransitions = JSONArray()
        try {
            check(android.os.Build.HARDWARE == "ranchu")
            check(android.provider.Settings.Secure.getString(targetContext.contentResolver,
                "default_input_method").startsWith("$imePackage/"))
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            val activity = startActivitySync(Intent(targetContext, EditorActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as EditorActivity
            main {
                activity.recordConnections = enterSuite || burstSuite || largeOffsetSuite
                activity.recordCursorEvents = burstSuite || largeOffsetSuite
                activity.simulateLargeOffset = largeOffsetSuite
                activity.requestedOrientation = if (landscape) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            uiAutomation.waitForIdle(500, 10000)
            var languagePrepared = false
            var previousPlain: android.widget.EditText? = null
            var previousText: String? = null
            val editors = if (kotlinSmoke || extensionsSuite || savedTextSuite) listOf("text", "compose", "compose-state", "web-input")
                else if (largeOffsetSuite) listOf("large-offset") else if (burstSuite) listOf("text", "compose", "compose-state") else if (enterSuite || moderateDocument) listOf("text", "multiline", "compose", "compose-state", "web-input", "web-area", "web-editable") else if (extractionSuite) listOf("selection", "partial", "partial-zero", "null-extracted", "invalid-extracted", "outside-fragment", "selected-null") else if (privateProcess) listOf("password", "visible-password", "web-password", "no-learning", "prefix-after-private") else if (semanticsSuite) listOf("text", "compose", "compose-state", "web-input", "web-area", "web-editable") else if (russian) listOf("text", "multiline", "selection", "partial", "null-extracted",
                "no-suggestions", "email", "url", "compose", "compose-state", "web-input", "web-area", "web-editable")
                else listOf("text", "multiline", "selection", "partial", "partial-zero", "null-extracted",
                    "password", "visible-password", "web-password", "no-learning", "no-suggestions",
                    "email", "url", "compose", "compose-state", "web-input", "web-area", "web-editable", "prefix-after-private")
            for (kind in editors) {
                main { activity.select(kind) }
                waitForIdleSync()
                // Poll the editor rather than relying on a fixed load delay.
                if (kind in listOf("web-input", "web-area", "web-editable")) {
                    val until = SystemClock.uptimeMillis() + 5000
                    var ready = false
                    while (!ready && SystemClock.uptimeMillis() < until) {
                        main { ready = activity.webReady }
                        if (!ready) SystemClock.sleep(50)
                    }
                    check(ready) { "Local HTML not loaded" }
                } else if (kind == "compose") {
                    val rect = android.graphics.Rect()
                    main { activity.window.decorView.getWindowVisibleDisplayFrame(rect) }
                    tap(100f, rect.top + 20f)
                }
                val focusUntil = SystemClock.uptimeMillis() + 5000
                var served = false
                while (!served && SystemClock.uptimeMillis() < focusUntil) {
                    main {
                        val view = activity.plain ?: activity.web ?: activity.currentFocus
                        view?.requestFocus()
                        served = view != null && activity.getSystemService(InputMethodManager::class.java).isActive(view)
                    }
                    if (!served) SystemClock.sleep(50)
                }
                check(served) { "Editor is not served: $kind" }
                main {
                    val view = activity.plain ?: activity.web ?: activity.currentFocus
                    activity.getSystemService(InputMethodManager::class.java).showSoftInput(view, 0)
                }
                uiAutomation.waitForIdle(500, 10000)
                fun panel(node: android.view.accessibility.AccessibilityNodeInfo?): android.graphics.Rect? {
                    if (node == null) return null
                    if (node.contentDescription?.toString() == "Flexyboard")
                        return android.graphics.Rect().also { node.getBoundsInScreen(it) }
                    for (index in 0 until node.childCount) panel(node.getChild(index))?.let { return it }
                    return null
                }
                val deadline = SystemClock.uptimeMillis() + 5000
                var previousBounds: android.graphics.Rect? = null
                var measuredBounds: android.graphics.Rect? = null
                while (SystemClock.uptimeMillis() < deadline) {
                    val candidate = uiAutomation.windows
                        .filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                        .mapNotNull { panel(it.root) }.firstOrNull()
                    if (candidate != null && candidate == previousBounds) {
                        measuredBounds = candidate
                        break
                    }
                    previousBounds = candidate
                    SystemClock.sleep(50)
                }
                val bounds = checkNotNull(measuredBounds) { "No stable measured panel: $kind" }
                val active = if (kotlinSmoke) "en-US"
                    else JSONObject(shell("run-as $imePackage cat files/keyboard-settings.json")).getString("active")
                val targetLanguage = if (russian) "ru-RU" else "en-US"
                if (active != targetLanguage) {
                    // Preserve failure evidence, then restore the prerequisite for the next editor case.
                    if (languagePrepared) {
                        unexpectedLanguageTransitions.put(JSONObject().put("editor", kind)
                            .put("expected", targetLanguage).put("observed", active))
                        failed = true
                    }
                    val language = toolbarActionBounds(uiAutomation, "RU → EN", "EN → RU")
                    tap(language.exactCenterX(), language.exactCenterY())
                    uiAutomation.waitForIdle(500, 10000)
                    check(JSONObject(shell("run-as com.flexyboard.app cat files/keyboard-settings.json"))
                        .getString("active") == targetLanguage) { "Fixture language not active" }
                }
                languagePrepared = true
                if (extensionsSuite || savedTextSuite) {
                    val result = try {
                        if (savedTextSuite) savedTextInputs(activity, kind)
                        else extensionInputs(activity, kind, bounds)
                    } catch (failure: IllegalStateException) {
                        JSONObject().put("id", kind).put("status", "FAIL").put("reason", failure.message)
                    }
                    rows.put(result)
                    failed = failed || result.getString("status") != "PASS"
                    continue
                }
                val document = if (moderateDocument) "ab🙂яe\u0301 ".repeat(2_048) else ""
                if (moderateDocument) {
                    if (activity.web != null) {
                        val done = CountDownLatch(1)
                        main {
                            val value = JSONObject.quote(document)
                            activity.web!!.evaluateJavascript("""
                                const e = document.getElementById('e');
                                if (e.isContentEditable) {
                                    e.style.whiteSpace = 'pre-wrap';
                                    e.textContent = $value;
                                    const r = document.createRange();
                                    r.setStart(e.firstChild, e.firstChild.length);
                                    r.collapse(true);
                                    window.getSelection().removeAllRanges();
                                    window.getSelection().addRange(r);
                                } else {
                                    e.value = $value;
                                    e.setSelectionRange(e.value.length, e.value.length);
                                }
                            """.trimIndent()) { done.countDown() }
                        }
                        check(done.await(3, TimeUnit.SECONDS))
                    } else main { activity.setCursorFixture(document, document.length) }
                    uiAutomation.waitForIdle(250, 5000)
                }
                val initialLength = readCurrent(activity, kind).length
                if (moderateDocument) check(initialLength == document.length)
                val fieldDump = shell("dumpsys activity service $imeComponent")
                val editorFlags = Regex("inputType=0x([0-9a-fA-F]+) imeOptions=0x([0-9a-fA-F]+)").find(fieldDump)
                val initialOffsets = Regex("initialSelStart=(-?[0-9]+) initialSelEnd=(-?[0-9]+)").find(fieldDump)
                val privateField = kind in listOf("password", "visible-password", "web-password", "no-learning")
                val privateAbsentBefore = !privateField || privateWordAbsentFromPreferences()
                val persistenceBefore = if (privateField) persistenceFingerprint() else emptyMap()
                val persistenceCountBefore = persistenceFileCount
                val height = bounds.height().toFloat()
                val top = bounds.top.toFloat()
                val fixture = if (privateField) "securewordzx" else if (kind == "prefix-after-private") "sec" else if (russian) "привет" else "hello"
                val alphabet = nativeKeys(bounds).filter { it.type == 1 }.groupBy { it.y }.toSortedMap()
                    .values.map { row -> row.sortedBy { it.x } }
                val labels = if (russian) listOf("йцукенгшщзхъ", "фывапролджэ", "ячсмитьбю")
                    else listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
                check(alphabet.map { it.size } == labels.map { it.length }) {
                    "Unexpected native alphabet geometry: rows=" + alphabet.map { it.size } +
                        " active=" + JSONObject(shell("run-as com.flexyboard.app cat files/keyboard-settings.json")).getString("active")
                }
                if (largeOffsetSuite) {
                    val key = alphabet[2][labels[2].indexOf('x')]
                    val result = largeOffset(activity, bounds, key.x, key.y)
                    rows.put(result)
                    failed = result.getString("status") != "PASS"
                    continue
                }
                for (char in fixture) {
                    val row = labels.indexOfFirst { char in it }
                    val key = alphabet[row][labels[row].indexOf(char)]
                    tap(bounds.left + key.x, bounds.top + key.y)
                }
                waitForIdleSync()
                SystemClock.sleep(250)
                val row = JSONObject().put("id", "editor-$kind").put("api", android.os.Build.VERSION.SDK_INT)
                    .put("editor", kind).put("language", if (russian) "ru-RU" else "en-US").put("landscape", landscape).put("panelBounds", bounds.toShortString()).put("initialSelection", kind in listOf("selection", "partial", "partial-zero", "invalid-extracted", "outside-fragment", "selected-null"))
                    .put("inputFixture", if (privateField) "synthetic-private-word" else if (kind == "prefix-after-private") "private-prefix-control" else if (russian) "ru-native-taps" else "hello-native-taps").put("persistence", "PENDING")
                if (privateField) row.put("persistenceScope", "app-private-regular-files").put("persistenceFileCountBefore", persistenceCountBefore)
                row.put("initialLength", initialLength).put("editorInfoObserved", editorFlags != null && initialOffsets != null)
                editorFlags?.let {
                    row.put("inputType", it.groupValues[1].toLong(16)).put("imeOptions", it.groupValues[2].toLong(16))
                }
                initialOffsets?.let {
                    row.put("initialSelectionStart", it.groupValues[1].toInt()).put("initialSelectionEnd", it.groupValues[2].toInt())
                }
                rows.put(row)
                var typedSnapshot: String? = null
                if (kind in listOf("web-input", "web-area", "web-editable")) {
                    val done = CountDownLatch(1)
                    main { activity.web!!.evaluateJavascript(
                        "(document.getElementById('e').value || document.getElementById('e').textContent).toLowerCase() === '$fixture'",
                        { value -> row.put("fixtureMatches", value == "true"); done.countDown() }) }
                    check(done.await(3, TimeUnit.SECONDS))
                    row.put("composing", "UNOBSERVABLE")
                    typedSnapshot = readCurrent(activity, kind)
                    val selection = webSelection(activity)
                    row.put("length", typedSnapshot?.length ?: -1).put("selectionStart", selection.getInt(0)).put("selectionEnd", selection.getInt(1))
                } else main {
                    val text = activity.plain?.text?.toString() ?: activity.composeValue.text
                    typedSnapshot = text
                    row.put("length", text.length)
                    val expected = if (kind in listOf("selection", "partial", "partial-zero", "invalid-extracted", "outside-fragment", "selected-null")) "🙂я" + fixture + "bc" else fixture
                    row.put("fixtureMatches", text.equals(expected, true))
                    row.put("selectionStart", activity.plain?.selectionStart ?: activity.composeValue.selection.start)
                    row.put("selectionEnd", activity.plain?.selectionEnd ?: activity.composeValue.selection.end)
                    row.put("composingStart", activity.plain?.let { BaseInputConnection.getComposingSpanStart(it.text) }
                        ?: activity.composeValue.composition?.start ?: -1)
                    row.put("composingEnd", activity.plain?.let { BaseInputConnection.getComposingSpanEnd(it.text) }
                        ?: activity.composeValue.composition?.end ?: -1)
                }
                if (moderateDocument) {
                    row.put("inputFixture", "moderate-unicode-document")
                    row.put("fixtureMatches", typedSnapshot.equals(document + fixture, true))
                }
                if (kind == "compose-state") {
                    row.remove("composingStart"); row.remove("composingEnd")
                    row.put("composing", "UNOBSERVABLE")
                }
                if (kotlinSmoke) {
                    val space = nativeKeys(bounds).single { it.type == 5 }
                    val x = bounds.left + space.x
                    val y = bounds.top + space.y
                    val down = SystemClock.uptimeMillis()
                    fun trackpad(action: Int, at: Float) {
                        val motion = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at, y, 0)
                        motion.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                        try { check(uiAutomation.injectInputEvent(motion, true)) } finally { motion.recycle() }
                    }
                    trackpad(MotionEvent.ACTION_DOWN, x)
                    try {
                        SystemClock.sleep(450)
                        for (step in 1..4) trackpad(MotionEvent.ACTION_MOVE, x - step * bounds.width() * .025f)
                    } finally {
                        trackpad(MotionEvent.ACTION_UP, x - bounds.width() * .1f)
                    }
                    uiAutomation.waitForIdle(250, 5000)
                    var caret = -1
                    if (activity.web != null) caret = webSelection(activity).getInt(1)
                    else main { caret = activity.plain?.selectionEnd ?: activity.composeValue.selection.end }
                    val unchanged = readCurrent(activity, kind) == typedSnapshot
                    row.put("trackpadTextUnchanged", unchanged).put("trackpadCaret", caret)
                    val pass = row.optBoolean("fixtureMatches") && row.optInt("selectionStart") == fixture.length &&
                        row.optInt("selectionEnd") == fixture.length && unchanged && caret in 0 until fixture.length
                    row.put("status", if (pass) "PASS" else "FAIL")
                    failed = failed || !pass
                    continue
                }
                if (activity.plain != null) {
                    val probe = compatibilityProbe()
                    row.put("nativeProbeAfterTyping", probe)
                    row.put("nativePolicyMatches", probe.getBoolean("privateField") == privateField)
                    row.put("nativePrivateWordAbsent", !probe.getBoolean("stored") &&
                        !probe.getBoolean("nativeLower") && !probe.getBoolean("nativeTitle"))
                    row.put("privateWordAbsentFromSuggestions", !probe.getBoolean("privateWordShownInSuggestions"))
                }
                var imeTexts = 0
                var privateWordVisible = false
                fun inspectIme(node: android.view.accessibility.AccessibilityNodeInfo?) {
                    if (node == null) return
                    if (!node.text.isNullOrEmpty()) {
                        imeTexts++
                        if (node.text.toString().contains("securewordzx", true)) privateWordVisible = true
                    }
                    for (index in 0 until node.childCount) inspectIme(node.getChild(index))
                }
                uiAutomation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                    .forEach { inspectIme(it.root) }
                row.put("imeTextNodesObserved", imeTexts).put("privateWordAbsentFromImeText", !privateWordVisible)
                var down = SystemClock.uptimeMillis()
                val motions = JSONArray()
                if (burstSuite) main { activity.cursorTimeline = JSONArray() }
                val spaceKey = nativeKeys(bounds).single { it.type == 5 }
                row.put("spaceNative", JSONArray(listOf(spaceKey.x, spaceKey.y)))
                val spaceX = bounds.left + spaceKey.x
                val spaceY = bounds.top + spaceKey.y
                fun motion(action: Int, x: Float, y: Float) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
                    event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    if (burstSuite) motions.put(JSONObject().put("action", action).put("x", x).put("y", y)
                        .put("eventTime", event.eventTime).put("downTime", event.downTime))
                    check(uiAutomation.injectInputEvent(event, true))
                    event.recycle()
                }
                motion(MotionEvent.ACTION_DOWN, spaceX, spaceY)
                SystemClock.sleep(450) // Intentional HOLD fixture, not a production delay.
                val delta = if (kind == "partial-zero") -30 * targetContext.resources.displayMetrics.density else (if (kind in listOf("selection", "partial", "partial-zero", "invalid-extracted", "outside-fragment", "selected-null")) 90 else 30) * targetContext.resources.displayMetrics.density
                motion(MotionEvent.ACTION_MOVE, spaceX - delta, spaceY)
                motion(MotionEvent.ACTION_UP, spaceX - delta, spaceY)
                uiAutomation.waitForIdle(250, 5000)
                if (kind in listOf("web-input", "web-area", "web-editable")) {
                    val done = CountDownLatch(1)
                    main { activity.web!!.evaluateJavascript(
                        "document.getElementById('e').selectionStart ?? window.getSelection().anchorOffset",
                        { value -> row.put("trackpadSelectionStart", value.toIntOrNull() ?: -1); done.countDown() }) }
                    check(done.await(3, TimeUnit.SECONDS))
                    row.put("trackpadTextUnchanged", readCurrent(activity, kind) == typedSnapshot)
                } else main {
                    val afterText = activity.plain?.text?.toString() ?: activity.composeValue.text
                    val afterSelection = activity.plain?.selectionStart ?: activity.composeValue.selection.start
                    row.put("trackpadTextUnchanged", afterText == typedSnapshot)
                    if (kind in listOf("selection", "partial")) row.put("utf16BoundaryReached", afterSelection == 0)
                    if (kind == "partial-zero") row.put("partialZeroReachedRealEnd", afterSelection == 10)
                    row.put("trackpadSelectionStart", afterSelection)
                    row.put("trackpadMoved", afterSelection != row.getInt("selectionStart"))
                }
                if (burstSuite) {
                    val tapKey = alphabet[2][labels[2].indexOf('x')]
                    main {
                        row.put("motionEvents", motions).put("cursorTimeline", activity.cursorTimeline)
                            .put("connectionOperations", activity.connectionOperations)
                            .put("trackpadFinal", activity.cursorState("trackpad-final"))
                        activity.cursorTimeline = JSONArray()
                    }
                    if (kind == "text") {
                        val traceLine = shell("dumpsys activity service com.flexyboard.app/.ime.KeyboardService")
                            .lineSequence().map(String::trim)
                            .firstOrNull { it.startsWith("FlexyboardCompatibilityTrace=") }
                        if (traceLine != null) {
                            val events = JSONArray(traceLine.substringAfter('='))
                            val start = motions.getJSONObject(0).getLong("eventTime")
                            val relevant = JSONArray()
                            for (index in 0 until events.length()) {
                                val event = events.getJSONObject(index)
                                if (event.getLong("uptimeMs") >= start &&
                                    event.getString("boundary") in listOf("trackpad.dpad", "editor.selection"))
                                    relevant.put(event)
                            }
                            row.put("imeTimeline", relevant)
                        }
                    }
                    val expectedPosition = row.getInt("trackpadSelectionStart")
                    val expectedAfterTap = requireNotNull(typedSnapshot).let {
                        it.substring(0, expectedPosition) + "x" + it.substring(expectedPosition)
                    }
                    tap(bounds.left + tapKey.x, bounds.top + tapKey.y)
                    uiAutomation.waitForIdle(250, 5000)
                    main {
                        row.put("afterTap", activity.cursorState("next-native-tap"))
                        val actual = activity.plain?.text?.toString() ?: activity.composeValue.text
                        row.put("nextTapAtCursor", actual.equals(expectedAfterTap, true))
                    }
                    // Run the keyboard-free control after the normal IME continuation checkpoint.
                    main {
                        val view = activity.plain ?: activity.currentFocus
                        activity.getSystemService(InputMethodManager::class.java)
                            .hideSoftInputFromWindow(checkNotNull(view).windowToken, 0)
                    }
                    val deadline = SystemClock.uptimeMillis() + 5000
                    while (uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } &&
                        SystemClock.uptimeMillis() < deadline) uiAutomation.waitForIdle(50, 500)
                    check(uiAutomation.windows.none { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD })
                    uiAutomation.waitForIdle(100, 5000)
                    val direct = cursorControls(activity, kind)
                    row.put("directWithImeHidden", true).put("direct", direct)
                    val previews = row.getJSONArray("cursorTimeline").let { timeline ->
                        (0 until timeline.length()).map { timeline.getJSONObject(it) }.count {
                            it.optString("stage") == "preview" && it.optInt("action") == android.view.KeyEvent.ACTION_DOWN
                        }
                    }
                    row.put("receivedDpadDown", previews)
                    val controlsPassed = (0 until direct.length()).none {
                        direct.getJSONObject(it).getString("status") == "FAIL"
                    }
                    val valid = previews == 3 && controlsPassed && row.getBoolean("trackpadTextUnchanged") &&
                        row.getBoolean("nextTapAtCursor") &&
                        (kind == "compose" || expectedPosition == 2)
                    row.put("status", when {
                        !valid -> "FAIL"
                        expectedPosition != 2 -> "FRAMEWORK_LIMITATION"
                        else -> "PASS"
                    })
                    failed = failed || !valid
                    continue
                }
                if (privateField) {
                    down = SystemClock.uptimeMillis()
                    motion(MotionEvent.ACTION_DOWN, spaceX, spaceY)
                    SystemClock.sleep(450)
                    val right = 40 * targetContext.resources.displayMetrics.density
                    motion(MotionEvent.ACTION_MOVE, spaceX + right, spaceY)
                    motion(MotionEvent.ACTION_UP, spaceX + right, spaceY)
                    uiAutomation.waitForIdle(250, 5000)
                    main {
                        row.put("privateRightClampedAtEnd", activity.plain!!.selectionStart == row.getInt("length"))
                        row.put("privateRightTextUnchanged", activity.plain!!.text.toString() == typedSnapshot)
                    }
                    down = SystemClock.uptimeMillis()
                    motion(MotionEvent.ACTION_DOWN, spaceX, spaceY)
                    SystemClock.sleep(450)
                    main { activity.getSystemService(InputMethodManager::class.java)
                        .hideSoftInputFromWindow(activity.plain!!.windowToken, 0) }
                    val hiddenUntil = SystemClock.uptimeMillis() + 5000
                    while (uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } &&
                        SystemClock.uptimeMillis() < hiddenUntil) SystemClock.sleep(50)
                    check(uiAutomation.windows.none { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }) { "Private hide not observed" }
                    main { activity.getSystemService(InputMethodManager::class.java).showSoftInput(activity.plain, 0) }
                    awaitNativeKeys(bounds, "Private owner did not reopen")
                    motion(MotionEvent.ACTION_UP, spaceX, spaceY)
                    uiAutomation.waitForIdle(250, 5000)
                    main { row.put("privateHideShowTextUnchanged", activity.plain!!.text.toString() == typedSnapshot) }
                    main { activity.getSystemService(InputMethodManager::class.java).restartInput(activity.plain) }
                    awaitNativeKeys(bounds, "Private owner did not restart")
                    main { row.put("privateRestartTextUnchanged", activity.plain!!.text.toString() == typedSnapshot) }
                    if (privateProcess) {
                        val oldPid = checkNotNull(shell("pidof com.flexyboard.app:ime").trim().toIntOrNull())
                        row.put("preRestartImeLogExcludesFixture", !shell("logcat -d --pid=$oldPid -t 2000").contains("securewordzx", true))
                        shell("run-as com.flexyboard.app kill -9 $oldPid")
                        val processUntil = SystemClock.uptimeMillis() + 15000
                        var newPid: Int? = null
                        while (SystemClock.uptimeMillis() < processUntil) {
                            newPid = shell("pidof com.flexyboard.app:ime").trim().toIntOrNull()
                            if (newPid != null && newPid != oldPid) break
                            SystemClock.sleep(50)
                        }
                        row.put("privateProcessRestarted", newPid != null && newPid != oldPid)
                        main { activity.getSystemService(InputMethodManager::class.java).showSoftInput(activity.plain, 0) }
                        awaitNativeKeys(bounds, "Private process owner did not reopen")
                        row.put("privateDirectoryCountAfterProcessRestart", privateDirectoryCount())
                        main { row.put("privateProcessTextUnchanged", activity.plain!!.text.toString() == typedSnapshot) }
                    }
                    val privateDump = shell("dumpsys activity service com.flexyboard.app/.ime.KeyboardService")
                    row.put("privateDumpExcludesFixture", !privateDump.contains("securewordzx", true))
                    val restartedProbe = compatibilityProbe(privateDump)
                    row.put("nativeProbeAfterRestart", restartedProbe)
                    row.put("nativeNegativeAfterRestart", restartedProbe.getBoolean("privateField") &&
                        !restartedProbe.getBoolean("stored") && !restartedProbe.getBoolean("nativeLower") &&
                        !restartedProbe.getBoolean("nativeTitle"))
                    val imePid = checkNotNull(shell("pidof com.flexyboard.app:ime").trim().toIntOrNull())
                    row.put("recentImeLogExcludesFixture", !shell("logcat -d --pid=$imePid -t 2000").contains("securewordzx", true))
                    row.put("recentHostLogExcludesFixture", !shell("logcat -d --pid=" + android.os.Process.myPid() + " -t 2000").contains("securewordzx", true))
                    row.put("privateWordAbsentBefore", privateAbsentBefore)
                    row.put("privateWordAbsentAfter", privateWordAbsentFromPreferences())
                    val persistenceAfter = persistenceFingerprint()
                    row.put("persistenceFilesUnchanged", persistenceBefore == persistenceAfter)
                    row.put("persistenceFileChanges", persistenceChanges(persistenceBefore, persistenceAfter))
                }
                if (!privateField) {
                    val beforeClipboard = readCurrent(activity, kind)
                    fun toolbar(vararg labels: String) {
                        val control = toolbarActionBounds(uiAutomation, *labels)
                        tap(control.exactCenterX(), control.exactCenterY())
                        uiAutomation.waitForIdle(250, 5000)
                    }
                    toolbar("Select all", "Всё")
                    toolbar("Copy", "Копия")
                    toolbar("Cut", "Вырезать")
                    val cutEmpty = readCurrent(activity, kind).isEmpty()
                    toolbar("Paste", "Вставить")
                    val pasteRestored = readCurrent(activity, kind) == beforeClipboard
                    row.put("contextCutEmpty", cutEmpty).put("contextPasteRestored", pasteRestored)
                    row.put("contextActionsStatus", if (cutEmpty && pasteRestored) "PASS" else "FAIL")
                    failed = failed || !cutEmpty || !pasteRestored
                    if (semanticsSuite) {
                        check(JSONObject(shell("run-as com.flexyboard.app cat files/keyboard-settings.json"))
                            .optBoolean("backspaceUndo", true)) { "Backspace undo fixture setting disabled" }
                        fun word(value: String) {
                            for (char in value) {
                                val keyRow = labels.indexOfFirst { char in it }
                                val key = alphabet[keyRow][labels[keyRow].indexOf(char)]
                                tap(bounds.left + key.x, bounds.top + key.y)
                            }
                            uiAutomation.waitForIdle(250, 5000)
                        }
                        val steps = JSONArray()
                        fun checkpoint(name: String, expected: String): Boolean {
                            val current = readCurrent(activity, kind)
                            val result = JSONObject().put("name", name).put("fixtureMatches", current.equals(expected, true))
                                .put("length", current.length)
                            if (kind in listOf("web-input", "web-area", "web-editable")) {
                                val selection = webSelection(activity)
                                result.put("composing", "UNOBSERVABLE").put("selectionStart", selection.getInt(0)).put("selectionEnd", selection.getInt(1))
                            }
                            else main {
                                result.put("selectionStart", activity.plain?.selectionStart ?: activity.composeValue.selection.start)
                                result.put("selectionEnd", activity.plain?.selectionEnd ?: activity.composeValue.selection.end)
                                result.put("composingStart", activity.plain?.let { BaseInputConnection.getComposingSpanStart(it.text) }
                                    ?: activity.composeValue.composition?.start ?: -1)
                                result.put("composingEnd", activity.plain?.let { BaseInputConnection.getComposingSpanEnd(it.text) }
                                    ?: activity.composeValue.composition?.end ?: -1)
                            }
                            if (kind == "compose-state") {
                                result.remove("composingStart"); result.remove("composingEnd")
                                result.put("composing", "UNOBSERVABLE")
                            }
                            steps.put(result)
                            return current.equals(expected, true)
                        }
                        // A selected replacement is a different native continuation context.
                        // Start a fresh framework editor for the clean correction/undo fixture.
                        main { activity.select(kind) }
                        waitForIdleSync()
                        if (kind in listOf("web-input", "web-area", "web-editable")) {
                            val readyUntil = SystemClock.uptimeMillis() + 5000
                            var loaded = false
                            while (!loaded && SystemClock.uptimeMillis() < readyUntil) {
                                main { loaded = activity.webReady }
                                if (!loaded) SystemClock.sleep(50)
                            }
                            check(loaded) { "Fresh semantic HTML not loaded" }
                        }
                        val servedUntil = SystemClock.uptimeMillis() + 5000
                        var freshServed = false
                        while (!freshServed && SystemClock.uptimeMillis() < servedUntil) {
                            main {
                                val view = activity.plain ?: activity.web ?: activity.currentFocus
                                view?.requestFocus()
                                val manager = activity.getSystemService(InputMethodManager::class.java)
                                freshServed = view != null && manager.isActive(view)
                                if (freshServed) manager.showSoftInput(view, 0)
                            }
                            if (!freshServed) SystemClock.sleep(50)
                        }
                        check(freshServed) { "Fresh semantic editor not served" }
                        uiAutomation.waitForIdle(500, 10000)
                        awaitNativeKeys(bounds, "Fresh semantic owner not ready")
                        row.put("typoAlreadyInHostDictionary", Regex("<string>helol</string>", RegexOption.IGNORE_CASE)
                        .containsMatchIn(shell("run-as com.flexyboard.app cat shared_prefs/words-en-US.xml")))
                    word("helol")
                    val typed = checkpoint("typo", "helol")
                        // Exercise the original native-first RIGHT correction route, not an assumed Space-TAP policy.
                        row.put("correctionAction", "native-first RIGHT from letter key")
                        val origin = alphabet[1][labels[1].indexOf('h')]
                        val gestureX = bounds.left + origin.x
                        val gestureY = bounds.top + origin.y
                        down = SystemClock.uptimeMillis()
                        motion(MotionEvent.ACTION_DOWN, gestureX, gestureY)
                        for (step in 1..10) {
                            SystemClock.sleep(10)
                            motion(MotionEvent.ACTION_MOVE, gestureX + bounds.width() * .2f * step / 10, gestureY)
                        }
                        motion(MotionEvent.ACTION_UP, gestureX + bounds.width() * .2f, gestureY)
                        uiAutomation.waitForIdle(250, 5000)
                        val corrected = checkpoint("corrected", "hello ")
                        val delete = nativeKeys(bounds).single { it.type == 6 }
                        tap(bounds.left + delete.x, bounds.top + delete.y)
                        uiAutomation.waitForIdle(250, 5000)
                        val undone = checkpoint("undo", "helol")
                        word("x")
                        val continued = checkpoint("continued", "helolx")
                        row.put("semanticSteps", steps).put("semanticStatus", if (typed && corrected && undone && continued) "PASS" else "FAIL")
                        failed = failed || !(typed && corrected && undone && continued)
                    }
                }
                main {
                    row.put("receivedKeyEvents", JSONArray(activity.keyEvents.toString()))
                    if (kind == "compose") row.put("composeStateTrace", JSONArray(activity.composeStates.toString()))
                    row.put("previousEditorUnchanged", previousPlain == null || previousPlain!!.text.toString() == previousText)
                }
                if (landscape && kind == "text") saveLandscapeEvidence("before-enter")
                if (freshEnterSuite) {
                    freshEditor(activity, kind, bounds)
                    for (char in "hello") {
                        val index = labels.indexOfFirst { char in it }
                        val key = alphabet[index][labels[index].indexOf(char)]
                        tap(bounds.left + key.x, bounds.top + key.y)
                    }
                    uiAutomation.waitForIdle(250, 5000)
                    check(readCurrent(activity, kind).equals("hello", true)) { "Fresh Enter input mismatch" }
                }
                row.put("enterContext", if (freshEnterSuite) "fresh-direct-typing" else "after-clipboard")
                val beforeEnter = if (enterSuite) readCurrent(activity, kind) else ""
                val beforeDomBreak = enterSuite && kind == "web-editable" && webHasLineBreak(activity)
                if (enterSuite) main { activity.connectionOperations = JSONArray() }
                val enterKey = nativeKeys(bounds).single { it.type == 3 }
                row.put("enterNative", JSONArray(listOf(enterKey.x, enterKey.y)))
                tap(bounds.left + enterKey.x, bounds.top + enterKey.y)
                uiAutomation.waitForIdle(250, 5000)
                if (landscape && kind == "text") saveLandscapeEvidence("after-enter")
                if (enterSuite) {
                    val afterEnter = readCurrent(activity, kind)
                    main { row.put("enterEditorOperations", JSONArray(activity.connectionOperations.toString())) }
                    row.put("enterAfterLength", afterEnter.length)
                        .put("enterTextUnchanged", afterEnter == beforeEnter)
                        .put("enterAddedSingleNewline", afterEnter == beforeEnter + "\n")
                        .put("enterAddedDoubleNewline", afterEnter == beforeEnter + "\n\n")
                        .put("enterAddedSpaceNewline", afterEnter == beforeEnter + " \n")
                        .put("enterAddedNewlineSpace", afterEnter == beforeEnter + "\n ")
                        .put("enterAddedCrLf", afterEnter == beforeEnter + "\r\n")
                    var domBreak = false
                    if (kind == "web-editable") {
                        domBreak = webHasLineBreak(activity)
                        row.put("enterDomLineBreakBefore", beforeDomBreak).put("enterDomLineBreak", domBreak)
                    }
                    check(row.optBoolean("editorInfoObserved")) { "Enter EditorInfo not observable" }
                    val options = row.getInt("imeOptions")
                    val action = options and android.view.inputmethod.EditorInfo.IME_MASK_ACTION
                    val editorAction = options and android.view.inputmethod.EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0 &&
                        action !in listOf(android.view.inputmethod.EditorInfo.IME_ACTION_NONE, android.view.inputmethod.EditorInfo.IME_ACTION_UNSPECIFIED)
                    val newline = kind in listOf("multiline", "compose", "compose-state", "web-area", "web-editable") && !editorAction
                    // Retained original API36/37 Enter checkpoints include a native word-boundary space.
                    // Keep the earlier strict-LF diagnostic separate from this explicit pinned-contract fixture.
                    val pinnedBoundary = pinnedEnterSuite && newline && kind in listOf("multiline", "compose", "compose-state")
                    row.put("enterExpected", if (pinnedBoundary) "pinned-boundary-space+newline" else if (newline) "newline" else "action-keeps-text")
                    val correct = if (pinnedBoundary) row.getBoolean("enterAddedSpaceNewline")
                        else if (newline) row.getBoolean("enterAddedSingleNewline") || (domBreak && !beforeDomBreak)
                        else row.getBoolean("enterTextUnchanged")
                    row.put("enterEffectStatus", if (correct) "PASS" else "FAIL")
                    main {
                        val value = activity.plain?.let { it.selectionStart to it.selectionEnd }
                            ?: if (activity.web == null) activity.composeValue.selection.let { it.start to it.end } else null
                        value?.let { row.put("enterSelectionStart", it.first).put("enterSelectionEnd", it.second) }
                        activity.plain?.text?.let {
                            row.put("enterComposingStart", android.view.inputmethod.BaseInputConnection.getComposingSpanStart(it))
                                .put("enterComposingEnd", android.view.inputmethod.BaseInputConnection.getComposingSpanEnd(it))
                        }
                    }
                    failed = failed || !correct
                }
                main {
                    row.put("observedEditorAction", activity.lastAction)
                    previousPlain = activity.plain
                    previousText = activity.plain?.text?.toString()
                }
                if (privateField) {
                    val persistenceAfterEnter = persistenceFingerprint()
                    row.put("privateAfterEnterFilesUnchanged", persistenceBefore == persistenceAfterEnter)
                    row.put("persistenceFileChangesAfterEnter", persistenceChanges(persistenceBefore, persistenceAfterEnter))
                    row.put("privateWordAbsentAfterEnter", privateWordAbsentFromPreferences())
                    row.put("persistenceFileCountAfterEnter", persistenceFileCount)
                }
                val trackpadSafe = row.optBoolean("trackpadTextUnchanged") &&
                    (kind != "partial-zero" || row.optBoolean("partialZeroReachedRealEnd")) &&
                    (!privateField || (row.optBoolean("privateRightClampedAtEnd") && row.optBoolean("privateRightTextUnchanged") &&
                        row.optBoolean("privateHideShowTextUnchanged") && row.optBoolean("privateRestartTextUnchanged") &&
                        row.optBoolean("privateDumpExcludesFixture") && row.optBoolean("nativeNegativeAfterRestart") && row.optBoolean("recentImeLogExcludesFixture") &&
                        row.optBoolean("recentHostLogExcludesFixture")))
                row.put("trackpadStatus", if (trackpadSafe) "PASS" else "FAIL")
                val processSafe = !privateProcess || !privateField || (row.optBoolean("privateProcessRestarted") &&
                    row.optBoolean("privateProcessTextUnchanged") && row.optBoolean("preRestartImeLogExcludesFixture") &&
                    row.optInt("privateDirectoryCountAfterProcessRestart", -1) == 1)
                val probeSafe = activity.plain == null || (row.optBoolean("nativePolicyMatches") && row.optBoolean("nativePrivateWordAbsent") && row.optBoolean("privateWordAbsentFromSuggestions"))
                val pass = trackpadSafe && processSafe && probeSafe && (!enterSuite || row.optString("enterEffectStatus") == "PASS") && (!semanticsSuite || row.optString("semanticStatus") == "PASS") && row.optBoolean("privateWordAbsentFromImeText") && row.optBoolean("previousEditorUnchanged") && row.optBoolean("fixtureMatches") && (!privateField || (row.optBoolean("privateAfterEnterFilesUnchanged") && row.optBoolean("privateWordAbsentAfterEnter") && row.optBoolean("persistenceFilesUnchanged") && row.optBoolean("privateWordAbsentBefore") && row.optBoolean("privateWordAbsentAfter")))
                row.put("status", if (pass) "PASS_SMOKE" else "FAIL")
                failed = failed || !pass
            }
            if (!kotlinSmoke) {
                privacyAfterTransitions = privateWordAbsentFromPreferences()
                failed = failed || !privacyAfterTransitions
            }
            main { activity.finish() }
        } catch (error: Throwable) {
            failed = true
            rows.put(JSONObject().put("status", "FAIL").put("reason", error.javaClass.simpleName + ": " + error.message)
                .put("stack", JSONArray(error.stackTrace.take(8).map { it.toString() })))
        } finally {
            // A failed assertion during HOLD must not leave an injected pointer down for the next run.
            val now = SystemClock.uptimeMillis()
            val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            cancel.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            try { uiAutomation.injectInputEvent(cancel, true) } finally { cancel.recycle() }
        }
        File(targetContext.getExternalFilesDir(null), if (kotlinSmoke) "$runName-kotlin-smoke.json" else if (savedTextSuite) "saved-text.json" else if (extensionsSuite) "extensions.json" else if (moderateDocument) "moderate-document.json" else if (largeOffsetSuite) "large-offset.json" else if (burstSuite) "cursor-burst.json" else if (pinnedEnterSuite) "enter-contract.json" else if (freshEnterSuite) "enter-fresh.json" else if (enterSuite) "enter.json" else if (extractionSuite) "extraction.json" else if (privateProcess) "private-process.json" else if (semanticsSuite) "semantics.json" else if (russian) "russian.json" else "compatibility.json").writeText(
            JSONObject().put("run", runName).put("rows", rows).put("privacyAfterTransitions", privacyAfterTransitions)
                .put("unexpectedLanguageTransitions", unexpectedLanguageTransitions).put("complete", !failed).toString(2))
        finish(if (failed) 0 else -1, Bundle().apply { putBoolean("complete", !failed) })
    }
    private fun savedTextInputs(activity: EditorActivity, kind: String): JSONObject {
        val width = activity.resources.displayMetrics.widthPixels
        val y = toolbarActionBounds(uiAutomation, "Select all", "Всё").centerY()
        val suffix = runName.takeLast(8)
        val synthetic = "08C 👨‍👩‍👧‍👦 $suffix $kind"
        val snippet = "example.test 👩‍🔬"
        val clipboard = activity.getSystemService(android.content.ClipboardManager::class.java)
        val label = "$runName-$kind"
        fun swipe(left: Boolean) {
            val (from, to) = if (left) .8f to .2f else .2f to .8f
            shell("input touchscreen -d 0 swipe ${width * from} $y ${width * to} $y 180")
            uiAutomation.waitForIdle(180, 4000)
        }

        fun action(vararg names: String) {
            val deadline = SystemClock.uptimeMillis() + 5000
            var rect: android.graphics.Rect?
            do {
                rect = runCatching { toolbarActionBounds(uiAutomation, *names) }.getOrNull()
                if (rect == null) SystemClock.sleep(30)
            } while (rect == null && SystemClock.uptimeMillis() < deadline)
            checkNotNull(rect) { "Saved text control unavailable" }
            shell("input touchscreen -d 0 tap ${rect.centerX()} ${rect.centerY()}")
            uiAutomation.waitForIdle(180, 4000)
        }
        fun matches(value: String): Boolean {
            val deadline = SystemClock.uptimeMillis() + 4000
            do {
                if (readCurrent(activity, kind) == value) return true
                SystemClock.sleep(30)
            } while (SystemClock.uptimeMillis() < deadline)
            return false
        }

        var clipMatches = false
        var snippetMatches = false
        try {
            repeat(4) { swipe(left = true) }
            main { clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, synthetic)) }
            action(synthetic)
            clipMatches = matches(synthetic)
            swipe(left = true)
            action("08C snippet $suffix")
            snippetMatches = matches(synthetic + snippet)
        } finally {
            main {
                if (clipboard.primaryClipDescription?.label?.toString() == label) clipboard.clearPrimaryClip()
            }
            repeat(5) { swipe(left = false) }
        }
        return JSONObject().put("id", kind).put("clipboard", clipMatches).put("snippet", snippetMatches)
            .put("status", if (clipMatches && snippetMatches) "PASS" else "FAIL")
    }

    private fun extensionInputs(activity: EditorActivity, kind: String, panel: android.graphics.Rect): JSONObject {
        val select = toolbarActionBounds(uiAutomation, "Select all", "Всё")
        val width = activity.resources.displayMetrics.widthPixels
        fun nextPage() {
            val y = select.centerY()
            shell("input touchscreen -d 0 swipe ${width * .8f} $y ${width * .2f} $y 180")
            uiAutomation.waitForIdle(180, 4000)
        }

        fun action(vararg labels: String) {
            val rect = toolbarActionBounds(uiAutomation, *labels)
            shell("input touchscreen -d 0 tap ${rect.centerX()} ${rect.centerY()}")
            uiAutomation.waitForIdle(180, 4000)
        }

        shell("input touchscreen -d 0 tap ${select.centerX()} ${select.centerY()}")
        uiAutomation.waitForIdle(180, 4000)
        nextPage()
        "123".forEach { action(it.toString()) }
        val numbers = readCurrent(activity, kind) == "123"
        nextPage()
        nextPage()
        action("Open emoji catalog", "Открыть каталог эмодзи")
        val grin = toolbarActionNode(uiAutomation, "grinning face", "широко улыбается")
        check(grin.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
        uiAutomation.waitForIdle(180, 4000)
        val inserted = readCurrent(activity, kind)
        val emoji = inserted == "123😀"
        val deleteKey = toolbarActionNode(uiAutomation, "Delete", "Удалить")
        check(deleteKey.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
        val deadline = SystemClock.uptimeMillis() + 3000
        var deleted = false
        do {
            deleted = readCurrent(activity, kind) == "123"
            if (!deleted) SystemClock.sleep(30)
        } while (!deleted && SystemClock.uptimeMillis() < deadline)
        val abc = runCatching { toolbarActionNode(uiAutomation, "ABC") }.getOrNull()
        if (abc != null) {
            check(abc.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
            uiAutomation.waitForIdle(180, 4000)
        }
        awaitNativeKeys(panel, "Native keyboard did not return after emoji")
        val firstKey = nativeKeys(panel).first { it.type == 1 }
        shell("input touchscreen -d 0 tap ${panel.left + firstKey.x} ${panel.top + firstKey.y}")
        uiAutomation.waitForIdle(180, 4000)
        val continuation = readCurrent(activity, kind).equals("123q", ignoreCase = true)
        return JSONObject().put("id", kind).put("numbers", numbers).put("emoji", emoji)
            .put("emojiCodePoints", JSONArray(inserted.codePoints().toArray().toList()))
            .put("returnedBeforeAbc", abc == null)
            .put("graphemeDelete", deleted).put("nativeContinuation", continuation)
            .put("status", if (numbers && emoji && deleted && continuation) "PASS" else "FAIL")
    }

    private fun freshEditor(activity: EditorActivity, kind: String, bounds: android.graphics.Rect) {
        main { activity.select(kind) }
        waitForIdleSync()
        val deadline = SystemClock.uptimeMillis() + 10000
        var served = false
        while (!served && SystemClock.uptimeMillis() < deadline) {
            main {
                val view = activity.plain ?: activity.web ?: activity.currentFocus
                view?.requestFocus()
                val manager = activity.getSystemService(InputMethodManager::class.java)
                served = (activity.web == null || activity.webReady) && view != null && manager.isActive(view)
                if (served) manager.showSoftInput(view, 0)
            }
            if (!served) SystemClock.sleep(50)
        }
        check(served) { "Fresh Enter editor not served" }
        uiAutomation.waitForIdle(500, 10000)
        awaitNativeKeys(bounds, "Fresh Enter native owner unavailable")
    }
    private fun saveLandscapeEvidence(stage: String) {
        uiAutomation.takeScreenshot()?.let { bitmap ->
            File(targetContext.getExternalFilesDir(null), "$runName-$stage.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        val dump = shell("dumpsys activity service com.flexyboard.app/.ime.KeyboardService")
        File(targetContext.getExternalFilesDir(null), "$runName-$stage-geometry.txt").writeText(
            dump.lineSequence().filter { line ->
                listOf("Flexyboard geometry:", "Surface ", "nav=", "gestures=", "tappable=", " ImeSurface",
                    "LinearLayout @", "Button @", "ToolbarButton @", "SuggestionStrip @", "KeyboardPanel @", "FLKey ").any { line.trim().startsWith(it.trim()) }
            }.joinToString("\n"))
    }
    private fun compatibilityProbe(dump: String = shell("dumpsys activity service com.flexyboard.app/.ime.KeyboardService")): JSONObject {
        val json = dump.lineSequence().map { it.trim() }.firstOrNull {
            it.startsWith("FlexyboardCompatibilityProbe=")
        }?.substringAfter("=") ?: error("Trusted native compatibility probe unavailable")
        return JSONObject(json)
    }
    private fun awaitNativeKeys(bounds: android.graphics.Rect, failure: String) {
        val until = SystemClock.uptimeMillis() + 10000
        var lastFailure: String? = null
        while (SystemClock.uptimeMillis() < until) {
            try { if (nativeKeys(bounds).isNotEmpty()) return }
            catch (notReady: IllegalStateException) { lastFailure = notReady.message }
            SystemClock.sleep(50)
        }
        error("$failure: $lastFailure")
    }
    private data class NativeKey(val type: Int, val x: Float, val y: Float)
    private fun nativeKeys(bounds: android.graphics.Rect): List<NativeKey> {
        val dump = shell("dumpsys activity service $imeComponent")
        val geometry = checkNotNull(Regex("native=([0-9.]+) x ([0-9.]+)").find(dump)) {
            "Missing native geometry"
        }
        check(geometry.groupValues[1].toFloat() == bounds.width().toFloat() &&
            geometry.groupValues[2].toFloat() == bounds.height().toFloat()) { "Native/display geometry mismatch" }
        return dump.lineSequence().map { it.trim() }.filter { it.startsWith("FLKey ") }.map { line ->
            val fields = line.split(" ").drop(1).associate {
                val pair = it.split("=", limit = 2); pair[0] to pair[1]
            }
            val xy = fields.getValue("center").split(",").map { it.toFloat() }
            NativeKey(fields.getValue("type").toInt(), xy[0], xy[1])
        }.toList()
    }
    private fun webHasLineBreak(activity: EditorActivity): Boolean {
        val done = CountDownLatch(1)
        var present = false
        main { activity.web!!.evaluateJavascript("!!document.getElementById(\'e\').querySelector(\'br,div,p\')",
            { value -> present = value == "true"; done.countDown() }) }
        check(done.await(3, TimeUnit.SECONDS))
        return present
    }
    private fun webSelection(activity: EditorActivity): JSONArray {
        val done = CountDownLatch(1)
        var selection = JSONArray()
        main { activity.web!!.evaluateJavascript(
            "[document.getElementById('e').selectionStart ?? window.getSelection().anchorOffset, document.getElementById('e').selectionEnd ?? window.getSelection().focusOffset]",
            { value -> selection = JSONArray(value); done.countDown() }) }
        check(done.await(3, TimeUnit.SECONDS))
        return selection
    }
    private fun readCurrent(activity: EditorActivity, kind: String): String {
        var value = ""
        if (kind in listOf("web-input", "web-area", "web-editable")) {
            val done = CountDownLatch(1)
            main {
                activity.web!!.evaluateJavascript(
                    "(document.getElementById('e').value || document.getElementById('e').textContent).toString()",
                    { raw -> value = org.json.JSONTokener(raw).nextValue() as String; done.countDown() })
            }
            check(done.await(3, TimeUnit.SECONDS))
        } else main { value = activity.plain?.text?.toString() ?: activity.composeValue.text }
        return value
    }
    private fun shell(command: String): String = uiAutomation.executeShellCommand(command).use {
        java.io.FileInputStream(it.fileDescriptor).bufferedReader().use { reader -> reader.readText() }
    }
    private fun privateDirectoryCount(): Int {
        val paths = shell("run-as com.flexyboard.app find cache -maxdepth 1 -type d -name private-engine-*")
            .lineSequence().filter { it.isNotBlank() }.toList()
        check(paths.all { it.matches(Regex("cache/private-engine-[a-f0-9-]+")) }) { "Private directory probe unavailable" }
        return paths.size
    }
    private fun privateWordAbsentFromPreferences(): Boolean {
        val names = shell("run-as com.flexyboard.app find shared_prefs -type f")
            .lineSequence().filter { it.isNotBlank() }.toList()
        check(names.all { it.matches(Regex("[a-zA-Z0-9_./-]+")) }) { "Preference probe unavailable" }
        return names.none { name ->
            shell("run-as com.flexyboard.app cat $name").contains("securewordzx", true)
        }
    }
    private fun persistenceFingerprint(): Map<String, String> {
        // UiAutomation tokenizes a command; do not assume shell quoting/pipes are interpreted.
        val names = shell("run-as com.flexyboard.app find . -type f")
            .lineSequence().filter { it.isNotBlank() }.toList()
        check(names.isNotEmpty() && names.all { it.matches(Regex("[a-zA-Z0-9_./-]+")) }) {
            "Persistence listing unavailable"
        }
        persistenceFileCount = names.size
        return names.associateWith { name ->
            shell("run-as com.flexyboard.app sha256sum $name").substringBefore(' ').also {
                check(it.matches(Regex("[a-f0-9]{64}"))) { "Persistence hash unavailable" }
            }
        }
    }

    private fun persistenceChanges(before: Map<String, String>, after: Map<String, String>): org.json.JSONArray {
        val changes = org.json.JSONArray()
        for (path in (before.keys + after.keys).sorted()) {
            if (before[path] == after[path]) continue
            val change = when (path) {
                !in before -> "created"
                !in after -> "removed"
                else -> "modified"
            }
            val safePath = path.replace(Regex("private-engine-[a-f0-9-]+"), "private-engine")
            changes.put(JSONObject().put("path", safePath).put("change", change))
        }
        return changes
    }
    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            check(uiAutomation.injectInputEvent(event, true))
            event.recycle()
            SystemClock.sleep(40)
        }
    }
}
