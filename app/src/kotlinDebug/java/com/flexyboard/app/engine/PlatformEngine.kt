package com.flexyboard.app.engine

import android.content.Context
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection

internal class PlatformEngine(
    context: Context,
    @Suppress("UNUSED_PARAMETER") port: com.flexyboard.app.editor.InputConnectionPort,
    private val connection: () -> InputConnection?,
    events: EngineEvents,
) : AutoCloseable {
    private val resources = KotlinModels(context)
    private val store = kotlinPersonalStore(context)
    private var info = EditorInfo()
    private var settings = KeyboardSettings()
    private var policy = FieldPolicy()
    private var driver: KotlinDriver? = null
    private var owner = 0L
    val session = EngineSession(
        { tag -> PreparedLanguage(Languages.get(tag), context.filesDir, context.filesDir) },
        { resource, gate ->
            KotlinDriver(resource.spec.tag, gate, connection, events, resources, { ++owner }) {
                runCatching { flexyboard.engine.PersonalLearningDictionary(store) }
                    .getOrElse { flexyboard.engine.PersonalLearningDictionary() }
            }.also {
                it.bind(info, settings, policy)
                driver = it
            }
        },
    )
    val composing get() = driver?.composing == true

    fun configure(info: EditorInfo, policy: FieldPolicy, settings: KeyboardSettings) {
        this.info = info
        this.settings = settings
        this.policy = policy
        driver?.bind(info, settings, policy)
        session.configure(policy, settings.nativeOptions)
    }

    fun reset() {}

    fun prepareView(info: EditorInfo) {}

    fun synchronize(selectionChanged: (Pair<Int, Int>?) -> Unit) {
        selectionChanged(driver?.synchronize()?.let { it.anchor to it.focus })
    }

    fun selection(oldStart: Int, oldEnd: Int, start: Int, end: Int, composingStart: Int, composingEnd: Int) {
        driver?.selection(start, end, composingStart, composingEnd)
    }

    override fun close() {
        session.close()
        resources.close()
    }
}
