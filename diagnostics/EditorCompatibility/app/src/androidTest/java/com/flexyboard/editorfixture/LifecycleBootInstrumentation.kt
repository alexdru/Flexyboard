package com.flexyboard.editorfixture

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.AtomicFile
import android.view.inputmethod.BaseInputConnection
import org.json.JSONObject
import java.io.File

/** Controlled synthetic host process; never acquires UiAutomation or writes editor contents. */
class LifecycleBootSuite(private val runner: Instrumentation) : Application.ActivityLifecycleCallbacks {
    private val targetContext get() = runner.targetContext
    private fun runOnMainSync(action: () -> Unit) = runner.runOnMainSync(action)
    private var activity: EditorActivity? = null
    private var generation = 0
    private var seededActivity: Activity? = null
    fun run() {
        check(android.os.Build.HARDWARE == "ranchu")
        (targetContext.applicationContext as Application).registerActivityLifecycleCallbacks(this)
        val actions = listOf("recreate", "landscape", "portrait")
        actions.forEach { File(targetContext.filesDir, "lifecycle-" + it).delete() }
        runner.startActivitySync(Intent(targetContext, EditorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        while (true) {
            for (action in actions) {
                val command = File(targetContext.filesDir, "lifecycle-" + action)
                if (!command.exists()) continue
                command.delete()
                runOnMainSync {
                    when (action) {
                        "recreate" -> activity?.recreate()
                        "landscape" -> activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        "portrait" -> activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }
                }
            }
            var snapshot = JSONObject()
            runOnMainSync {
                val field = activity?.plain
                val text = field?.text
                val manager = targetContext.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                val served = field != null && manager.isActive(field)
                val imeVisible = field?.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true
                if (served && field!!.hasWindowFocus() && field.isFocused && !imeVisible) manager.showSoftInput(field, 0)
                snapshot = JSONObject().put("served", served).put("imeVisible", imeVisible).put("pid", android.os.Process.myPid()).put("generation", generation)
                    .put("length", text?.length ?: -1).put("selectionStart", field?.selectionStart ?: -1)
                    .put("selectionEnd", field?.selectionEnd ?: -1)
                    .put("composingStart", text?.let { BaseInputConnection.getComposingSpanStart(it) } ?: -1)
                    .put("composingEnd", text?.let { BaseInputConnection.getComposingSpanEnd(it) } ?: -1)
                    .put("helloMatches", text?.toString()?.equals("hello", true) == true)
                    .put("seedMatches", text?.toString() == "abcdef")
            }
            val file = AtomicFile(File(targetContext.filesDir, "lifecycle-state.json"))
            val stream = file.startWrite()
            try { stream.write(snapshot.toString().toByteArray()); file.finishWrite(stream) }
            catch (error: Throwable) { file.failWrite(stream); throw error }
            SystemClock.sleep(50)
        }
    }
    override fun onActivityCreated(value: Activity, state: Bundle?) {
        if (value is EditorActivity) {
            activity = value
            generation++
        }
    }
    override fun onActivityResumed(value: Activity) {
        if (value is EditorActivity && seededActivity !== value) {
            seededActivity = value
            value.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            value.plain!!.setText("abcdef")
            value.plain!!.setSelection(3)
        }
    }
    override fun onActivityStarted(value: Activity) {}
    override fun onActivityPaused(value: Activity) {}
    override fun onActivityStopped(value: Activity) {}
    override fun onActivitySaveInstanceState(value: Activity, state: Bundle) {}
    override fun onActivityDestroyed(value: Activity) {}
}
