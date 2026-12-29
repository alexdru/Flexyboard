package com.flexyboard.app.engine

import android.content.Context
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.flexyboard.app.editor.EditorComposer
import com.flexyboard.app.editor.InputConnectionPort
import com.flexyboard.app.engine.legacy.NativeEngineDriver

internal class PlatformEngine(
    context: Context,
    private val port: InputConnectionPort,
    @Suppress("UNUSED_PARAMETER") connection: () -> InputConnection?,
    events: EngineEvents,
) : AutoCloseable {
    private val registry = LanguageRegistry(context)
    private val composer = EditorComposer(port)
    private var policy = FieldPolicy()
    private var options = NativeTypingOptions()

    val session = EngineSession(
        { tag -> PreparedLanguage(Languages.get(tag), registry.prepare(tag), registry.stateDirectory(tag)) },
        { resource, gate -> NativeEngineDriver.create(context, resource, gate, composer, events, policy, options) },
    )
    val composing get() = composer.start != composer.end

    fun configure(info: EditorInfo, policy: FieldPolicy, settings: KeyboardSettings) {
        this.policy = policy
        options = settings.nativeOptions
        composer.allowComposing = policy.allowComposing
        composer.autoCorrecting = policy.autoCorrecting
        composer.numberMode = policy.numberMode
        composer.fieldVariation = policy.variation
        session.configure(policy, options)
    }

    fun reset() = composer.reset()
    fun prepareView(info: EditorInfo) {
        if (maxOf(info.initialSelStart, info.initialSelEnd) > com.flexyboard.app.editor.MAX_SNAPSHOT_UTF16) {
            session.withDriver { it.loseEditorContext() }
        }
        if (session.withDriver { it.prepareEditorContext() } == true) composer.resetRegion()
        else composer.reset()
    }

    fun synchronize(selectionChanged: (Pair<Int, Int>?) -> Unit) {
        composer.reset()
        val snapshot = port.snapshot()
        selectionChanged(snapshot?.let { it.selectionStart to it.selectionEnd })
        session.withDriver {
            if (snapshot == null) it.loseEditorContext()
            else it.selection(snapshot.selectionStart, snapshot.selectionEnd)
        }
    }

    fun selection(oldStart: Int, oldEnd: Int, start: Int, end: Int, composingStart: Int, composingEnd: Int) {
        session.withDriver {
            it.selection(start, end)
            if (it.editorContextAvailable && oldStart == start && oldEnd == end && start == end &&
                (composingStart != composer.start || composingEnd != composer.end)) composer.restoreRegion()
        }
    }

    override fun close() = session.close()
}
