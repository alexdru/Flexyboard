package com.flexyboard.app.comparison

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KotlinImeRuntimeTest {
    private val runner get() = InstrumentationRegistry.getInstrumentation()
    private val ui get() = runner.uiAutomation

    @Test fun composingReplacementRestartAndPrivateFields() {
        check(Settings.Secure.getString(runner.targetContext.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            .startsWith(runner.targetContext.packageName + "/"))
        ui.serviceInfo = ui.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val activity = runner.startActivitySync(Intent(runner.targetContext, ComparisonActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ComparisonActivity
        val editor = activity.editor
        val imm = activity.getSystemService(InputMethodManager::class.java)
        try {
            idle()
            val showStart = SystemClock.uptimeMillis()
            main {
                editor.requestFocus()
                activity.window.insetsController?.show(WindowInsets.Type.ime())
                imm.showSoftInput(editor, 0)
            }
            key("h")
            idle()
            android.util.Log.i("FlexyboardKotlinBench", "showToStableKeyMs=" + (SystemClock.uptimeMillis() - showStart))
            assertTrue(checkNotNull(find("h")).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            idle()
            val first = tap("e")
            "llo".forEach { tap(it.toString()) }
            assertEquals("hello", main { editor.text.toString() })
            val operations = main { org.json.JSONArray(editor.operations.toString()) }
            val firstCommit = (0 until operations.length()).map(operations::getJSONObject).firstOrNull {
                it.getLong("uptimeMs") >= first && it.getString("operation") in setOf("setComposingText", "commitText")
            }
            if (firstCommit != null) android.util.Log.i("FlexyboardKotlinBench",
                "firstKeyToEditorMs=" + (firstCommit.getLong("uptimeMs") - first))
            ui.executeShellCommand("dumpsys meminfo " + runner.targetContext.packageName + ":ime").use { fd ->
                java.io.FileInputStream(fd.fileDescriptor).bufferedReader().useLines { lines ->
                    lines.firstOrNull { "TOTAL PSS:" in it }?.let {
                        android.util.Log.i("FlexyboardKotlinBench", it.trim())
                    }
                }
            }
            assertEquals(0, main { BaseInputConnection.getComposingSpanStart(editor.text) })
            assertEquals(5, main { BaseInputConnection.getComposingSpanEnd(editor.text) })
            swipe("e", "u")
            assertEquals("hello ", main { editor.text.toString() })
            assertEquals(0, main { BaseInputConnection.getComposingSpanStart(editor.text) })
            assertEquals(5, main { BaseInputConnection.getComposingSpanEnd(editor.text) })
            swipe("u", "e")
            assertEquals("", main { editor.text.toString() })

            main {
                editor.setText("🙂xy")
                editor.setSelection(2, 3)
                imm.restartInput(editor)
            }
            idle()
            tap("a")
            assertEquals("🙂ay", main { editor.text.toString() })

            main {
                activity.other.requestFocus()
                imm.restartInput(activity.other)
            }
            idle()
            tap("b")
            assertEquals("🙂ay", main { editor.text.toString() })
            assertEquals("b", main { activity.other.text.toString() })

            for ((type, flags) in listOf(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD to 0,
                InputType.TYPE_CLASS_TEXT to EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS to 0,
            )) {
                main {
                    activity.other.inputType = type
                    activity.other.imeOptions = flags
                    activity.other.setText("")
                    imm.restartInput(activity.other)
                }
                idle()
                tap("z")
                assertEquals("z", main { activity.other.text.toString() })
                assertNull(find("z", candidateOnly = true))
                if (flags == 0) assertEquals(-1, main { BaseInputConnection.getComposingSpanStart(activity.other.text) })
            }
        } catch (failure: Throwable) {
            val directory = checkNotNull(runner.targetContext.getExternalFilesDir(null))
            val trace = main { editor.operations.toString(2) }
            java.io.File(directory, "kotlin-runtime-operations.json").writeText(trace)
            val component = android.content.ComponentName(runner.targetContext,
                com.flexyboard.app.ime.KeyboardService::class.java).flattenToShortString()
            ui.executeShellCommand("dumpsys activity service $component").use { fd ->
                java.io.FileInputStream(fd.fileDescriptor).bufferedReader().useLines { lines ->
                    java.io.File(directory, "kotlin-runtime-trace.txt").writeText(
                        lines.firstOrNull { "FlexyboardParityTrace=" in it }.orEmpty())
                }
            }
            throw failure
        } finally {
            main { activity.finish() }
        }
    }

    private fun find(label: String, candidateOnly: Boolean = false): AccessibilityNodeInfo? {
        fun scan(node: AccessibilityNodeInfo?, candidate: Boolean): AccessibilityNodeInfo? {
            node ?: return null
            val isCandidate = candidate || node.contentDescription?.toString() in setOf("Predictions", "Предсказания")
            if ((!candidateOnly || isCandidate) &&
                (label.equals(node.contentDescription?.toString(), ignoreCase = true) ||
                    label.equals(node.text?.toString(), ignoreCase = true)))
                return node
            return (0 until node.childCount).firstNotNullOfOrNull { scan(node.getChild(it), isCandidate) }
        }
        return ui.windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .firstNotNullOfOrNull { scan(it.root, false) }
    }

    private fun key(label: String): Rect {
        val deadline = SystemClock.uptimeMillis() + 5000
        do {
            find(label)?.let { return Rect().also(it::getBoundsInScreen) }
            SystemClock.sleep(35)
        } while (SystemClock.uptimeMillis() < deadline)
        error("Keyboard key unavailable: $label")
    }

    private fun tap(label: String): Long {
        val bounds = key(label)
        val time = SystemClock.uptimeMillis()
        motion(MotionEvent.ACTION_DOWN, bounds.centerX(), bounds.centerY(), time)
        SystemClock.sleep(35)
        motion(MotionEvent.ACTION_UP, bounds.centerX(), bounds.centerY(), time)
        idle()
        return time
    }

    private fun swipe(from: String, to: String) {
        val start = key(from)
        val end = key(to)
        val time = SystemClock.uptimeMillis()
        motion(MotionEvent.ACTION_DOWN, start.centerX(), start.centerY(), time)
        motion(MotionEvent.ACTION_MOVE, end.centerX(), end.centerY(), time)
        motion(MotionEvent.ACTION_UP, end.centerX(), end.centerY(), time)
        idle()
    }

    private fun motion(action: Int, x: Int, y: Int, down: Long) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x.toFloat(), y.toFloat(), 0)
        try {
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            assertTrue(ui.injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }

    private fun idle() = ui.waitForIdle(150, 5000)

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        runner.runOnMainSync { result = runCatching(block) }
        return checkNotNull(result).getOrThrow()
    }
}
