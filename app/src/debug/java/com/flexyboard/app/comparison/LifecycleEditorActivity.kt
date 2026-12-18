package com.flexyboard.app.comparison

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout

/** A numeric-only lifecycle fixture. The two manifests differ in rotation handling. */
open class LifecycleEditorActivity : Activity() {
    private companion object {
        val firstId = View.generateViewId()
        val secondId = View.generateViewId()
    }

    lateinit var form: LinearLayout
        private set
    lateinit var first: EditText
        private set
    lateinit var second: EditText
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        first = field(firstId, intent.getBooleanExtra("private", false))
        second = field(secondId, true)
        form.addView(first)
        form.addView(second)
        setContentView(form)
        first.requestFocus()
    }

    fun replaceSecond() {
        form.removeView(second)
        second = field(secondId, true)
        form.addView(second)
        second.requestFocus()
    }

    private fun field(identity: Int, privateField: Boolean) = object : EditText(this) {
        override fun onCreateInputConnection(info: EditorInfo) = super.onCreateInputConnection(info)?.also {
            info.privateImeOptions = "flexyboard-comparison"
        }
    }.apply {
        id = identity
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        imeOptions = if (privateField) EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING else 0
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }
}

class RetainedLifecycleEditorActivity : LifecycleEditorActivity()
