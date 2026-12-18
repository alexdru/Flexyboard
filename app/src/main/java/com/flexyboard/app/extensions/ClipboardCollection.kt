package com.flexyboard.app.extensions

import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import com.flexyboard.app.editor.EditorLease

/** Only a fresh primary-clip event may read text; entering a field never imports the current clip. */
internal class ClipboardCollection(
    private val clipboard: ClipboardManager,
    private val owner: () -> EditorLease?,
    private val allowed: () -> Boolean,
    private val accept: (String, Long, Admission) -> Unit
) {
    class Admission {
        @Volatile var active = true
            private set
        fun revoke() { active = false }
    }

    private var listener: ClipboardManager.OnPrimaryClipChangedListener? = null
    private var admission: Admission? = null

    fun start() {
        stop()
        val lease = owner() ?: return
        if (!allowed()) return
        val token = Admission()
        val registered = System.currentTimeMillis()
        var lastTimestamp = registered
        val callback = ClipboardManager.OnPrimaryClipChangedListener {
            if (!token.active || !lease.matches(owner()) || !allowed()) return@OnPrimaryClipChangedListener
            val description = clipboard.primaryClipDescription ?: return@OnPrimaryClipChangedListener
            val timestamp = description.timestamp
            if (timestamp <= lastTimestamp) return@OnPrimaryClipChangedListener
            lastTimestamp = timestamp
            if (!accepts(description)) return@OnPrimaryClipChangedListener
            val clip = clipboard.primaryClip ?: return@OnPrimaryClipChangedListener
            if (clip.description.timestamp != timestamp || !accepts(clip.description) || clip.itemCount != 1)
                return@OnPrimaryClipChangedListener
            val item = clip.getItemAt(0)
            if (item.uri != null || item.intent != null) return@OnPrimaryClipChangedListener
            val text = item.text?.takeIf(::validSavedText)?.toString() ?: return@OnPrimaryClipChangedListener
            if (token.active && lease.matches(owner()) && allowed()) accept(text, timestamp, token)
        }
        clipboard.addPrimaryClipChangedListener(callback)
        admission = token
        listener = callback
    }

    fun stop() {
        admission?.revoke()
        admission = null
        listener?.let(clipboard::removePrimaryClipChangedListener)
        listener = null
    }

    companion object {
        private const val SENSITIVE_COMPAT = "android.content.extra.IS_SENSITIVE"

        fun accepts(description: ClipDescription): Boolean {
            val sensitiveKey = if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else SENSITIVE_COMPAT
            return description.extras?.getBoolean(sensitiveKey, false) != true &&
                description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)
        }
    }
}
