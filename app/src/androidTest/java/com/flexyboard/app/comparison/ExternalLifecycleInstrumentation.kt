package com.flexyboard.app.comparison

import android.app.Instrumentation
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Survives the death/recreation of the separate synthetic editor host. No production input hooks. */
class ExternalLifecycleSuite(private val runner: Instrumentation, private val runName: String) {
    private val uiAutomation get() = runner.uiAutomation
    private val targetContext get() = runner.targetContext
    private var bootPipe: ParcelFileDescriptor? = null
    private val host = "com.flexyboard.editorfixture"
    private fun shell(command: String): String = uiAutomation.executeShellCommand(command).use {
        java.io.FileInputStream(it.fileDescriptor).bufferedReader().use { reader -> reader.readText() }
    }
    private fun await(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 12000
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        error("External lifecycle condition not observed; host=" + state().toString())
    }
    private fun find(root: AccessibilityNodeInfo?, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (root == null) return null
        if (predicate(root)) return root
        for (index in 0 until root.childCount) find(root.getChild(index), predicate)?.let { return it }
        return null
    }
    private fun node(predicate: (AccessibilityNodeInfo) -> Boolean) =
        uiAutomation.windows.mapNotNull { find(it.root, predicate) }.firstOrNull()
    private fun state(): JSONObject = try {
        JSONObject(shell("run-as $host cat files/lifecycle-state.json"))
    } catch (_: Exception) { JSONObject() }
    private fun panel(): android.graphics.Rect {
        var result: android.graphics.Rect? = null
        await {
            result = node { it.contentDescription?.toString() == "Flexyboard" }?.let {
                android.graphics.Rect().also { rect -> it.getBoundsInScreen(rect) }
            }
            result != null
        }
        return checkNotNull(result)
    }
    private fun stopHost() {
        shell("am force-stop $host")
        bootPipe?.close(); bootPipe = null
    }
    private fun boot() {
        stopHost()
        bootPipe = uiAutomation.executeShellCommand(
            "am instrument -w -e suite lifecycle-boot $host.test/$host.EditorInstrumentation")
        await { state().optInt("pid", 0) > 0 && state().optBoolean("seedMatches") &&
            node { it.packageName?.toString() == host && it.isEditable } != null }
        node { it.packageName?.toString() == host && it.isEditable }!!.apply {
            performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        await {
            val bounds = node { it.contentDescription?.toString() == "Flexyboard" }?.let {
                android.graphics.Rect().also { r -> it.getBoundsInScreen(r) }
            }
            try { bounds != null && !bounds.isEmpty && keys(bounds).isNotEmpty() }
            catch (_: IllegalStateException) { false }
        }
    }
    private fun motion(down: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
        try { check(uiAutomation.injectInputEvent(event, true)) { "Motion injection rejected: action=$action" } } finally { event.recycle() }
    }
    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        motion(down, MotionEvent.ACTION_DOWN, x, y); SystemClock.sleep(40)
        motion(down, MotionEvent.ACTION_UP, x, y); SystemClock.sleep(40)
    }
    private data class Key(val type: Int, val x: Float, val y: Float)
    private fun keys(bounds: android.graphics.Rect): List<Key> {
        val dump = shell("dumpsys activity service com.flexyboard.app/.ime.KeyboardService")
        val size = checkNotNull(Regex("native=([0-9.]+) x ([0-9.]+)").find(dump))
        check(size.groupValues[1].toFloat() == bounds.width().toFloat() &&
            size.groupValues[2].toFloat() == bounds.height().toFloat())
        return dump.lineSequence().map { it.trim() }.filter { it.startsWith("FLKey ") }.map {
            val xy = it.substringAfter("center=").substringBefore(" ").split(",").map(String::toFloat)
            Key(it.substringAfter("type=").substringBefore(" ").toInt(), xy[0], xy[1])
        }.toList()
    }
    private fun snapshot(value: JSONObject) = listOf("length", "selectionStart", "selectionEnd",
        "composingStart", "composingEnd").map { value.optInt(it, -99) }
    fun run() {
        require(runName.matches(Regex("[a-zA-Z0-9-]+")))
        val rows = JSONArray()
        var complete = true
        try {
            check(android.os.Build.HARDWARE == "ranchu" && shell("getprop ro.kernel.qemu").trim() == "1")
            val avd = shell("getprop ro.boot.qemu.avd_name").trim()
            check(android.os.Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a")
            val pages = shell("getconf PAGE_SIZE").trim()
            val sdk = android.os.Build.VERSION.SDK_INT
            check("$avd/$sdk/$pages" in setOf(
                "Medium_Phone_API_36.0/36/4096", "Medium_Phone_API_37.0/37/4096",
                "Flexyboard_API_31_ARM64/31/4096", "Flexyboard_ARM64_16K/36/16384"))
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            // Starting instrumentation in the target package restarts its :ime on API36.
            // Admit a fresh IME binding after the runner is alive, before any measured scenario.
            val fallback = shell("ime list -s -a").lineSequence().firstOrNull {
                it == "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME" ||
                    it == "com.android.inputmethod.latin/.LatinIME"
            } ?: error("Missing system keyboard")
            shell("ime set $fallback")
            shell("ime set com.flexyboard.app/.ime.KeyboardService")
            for (boundary in listOf("process", "view", "geometry")) for (trackpad in listOf(false, true)) {
                boot()
                node { it.className?.toString() == "android.widget.Button" && it.text?.toString() == "RU → EN" }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                uiAutomation.waitForIdle(500, 10000)
                var bounds = panel()
                val oldPanelIdentity = node { it.contentDescription?.toString() == "Flexyboard" }?.hashCode()
                val nativeKeys = keys(bounds)
                val letters = nativeKeys.filter { it.type == 1 }.groupBy { it.y }.toSortedMap()
                    .values.map { it.sortedBy { key -> key.x } }
                check(letters.map { it.size } == listOf(10, 9, 7))
                check(node { it.packageName?.toString() == host && it.isEditable }!!.performAction(
                    AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, 6)
                    }))
                await { state().optInt("selectionStart") == 0 && state().optInt("selectionEnd") == 6 }
                val labels = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
                for (char in "hello") {
                    val row = labels.indexOfFirst { char in it }
                    val key = letters[row][labels[row].indexOf(char)]
                    tap(bounds.left + key.x, bounds.top + key.y)
                }
                await { state().optBoolean("helloMatches") }
                val old = state()
                val space = nativeKeys.single { it.type == 5 }
                val x = bounds.left + space.x; val y = bounds.top + space.y
                val down = SystemClock.uptimeMillis()
                var releaseX = x; var releaseY = y
                if (trackpad) {
                    motion(down, MotionEvent.ACTION_DOWN, x, y)
                    SystemClock.sleep(450)
                    await { node { it.className?.toString() == "android.widget.Button" &&
                        it.text?.toString() in listOf("EN → RU", "RU → EN") } == null }
                }
                val boundaryStart = SystemClock.uptimeMillis()
                when (boundary) {
                    "process" -> boot()
                    "view" -> {
                        shell("run-as $host touch files/lifecycle-recreate")
                        await { state().optInt("generation") > old.getInt("generation") }
                        node { it.packageName?.toString() == host && it.isEditable }?.apply {
                            performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                            performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        }
                        panel()
                    }
                    "geometry" -> {
                        shell("run-as $host touch files/lifecycle-landscape")
                        await {
                            val rect = node { it.contentDescription?.toString() == "Flexyboard" }?.let {
                                android.graphics.Rect().also { r -> it.getBoundsInScreen(r) }
                            }
                            rect != null && rect.width() > 1500
                        }
                        var newKeys = emptyList<Key>()
                        await {
                            bounds = panel()
                            try { newKeys = keys(bounds); bounds.width() > 1500 && newKeys.isNotEmpty() }
                            catch (_: IllegalStateException) { false }
                        }
                        val newSpace = newKeys.single { it.type == 5 }
                        releaseX = bounds.left + newSpace.x; releaseY = bounds.top + newSpace.y
                    }
                }
                uiAutomation.waitForIdle(500, 10000)
                val beforeRelease = state()
                val releaseStart = SystemClock.uptimeMillis()
                if (trackpad) {
                    motion(down, MotionEvent.ACTION_MOVE, releaseX - 30 * targetContext.resources.displayMetrics.density, releaseY)
                    motion(down, MotionEvent.ACTION_UP, releaseX, releaseY)
                }
                uiAutomation.waitForIdle(500, 10000)
                val after = state()
                val unchanged = snapshot(beforeRelease) == snapshot(after)
                val changed = when (boundary) {
                    "process" -> old.getInt("pid") != after.getInt("pid")
                    "view" -> old.getInt("generation") < after.getInt("generation")
                    else -> bounds.width() > 1500
                }
                val pass = changed && unchanged && if (boundary == "geometry") after.getBoolean("helloMatches")
                    else after.getBoolean("seedMatches")
                rows.put(JSONObject().put("id", boundary + if (trackpad) "-trackpad" else "-composing")
                    .put("api", android.os.Build.VERSION.SDK_INT).put("editor", "real EditText in separate host")
                    .put("initialState", old).put("beforeOldRelease", beforeRelease).put("afterOldRelease", after)
                    .put("boundaryObserved", changed).put("oldReleaseHasNoEffect", unchanged)
                    .put("trackpadHeld", trackpad).put("oldDownTime", down)
                    .put("imePanelIdentityChanged", oldPanelIdentity != node { it.contentDescription?.toString() == "Flexyboard" }?.hashCode())
                    .put("boundaryStartMs", boundaryStart).put("releaseStartMs", releaseStart)
                    .put("afterReleaseMs", SystemClock.uptimeMillis())
                    .put("status", if (pass) "PASS" else "FAIL"))
                complete = complete && pass
                stopHost()
            }
        } catch (error: Throwable) {
            complete = false
            rows.put(JSONObject().put("status", "FAIL")
                .put("reason", error.javaClass.simpleName + ": " + error.message)
                .put("stack", JSONArray(error.stackTrace.take(6).map { it.toString() })))
        } finally {
            try {
                val now = SystemClock.uptimeMillis()
                motion(now, MotionEvent.ACTION_CANCEL, 0f, 0f)
                stopHost()
            } catch (_: Exception) {}
        }
        File(targetContext.getExternalFilesDir(null), runName + ".json").writeText(
            JSONObject().put("run", runName).put("complete", complete).put("rows", rows).toString(2))
        runner.finish(if (complete) -1 else 0, Bundle())
    }
}
