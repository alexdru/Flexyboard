package com.flexyboard.app.engine

import java.io.File
import com.flexyboard.app.diagnostics.InputDiagnostics

data class Point(val x: Float, val y: Float)
data class KeyShape(val id: Int, val keyboard: Int, val type: Int, val x: Float, val y: Float,
    val width: Float, val height: Float, val labels: List<String>, val hint: String = "") {
    fun contains(point: Point) = point.x >= x - width / 2 && point.x < x + width / 2 &&
        point.y >= y - height / 2 && point.y < y + height / 2
}
internal val KeyShape.opensEmoji: Boolean
    get() = (type == 13 && keyboard in 0..1) || (type == 20 && keyboard in 2..3)

internal enum class KeyboardDestination { LETTERS, NUMBERS, SYMBOLS }

internal val KeyShape.destination: KeyboardDestination?
    get() = when (type) {
        8 -> KeyboardDestination.SYMBOLS
        12 -> KeyboardDestination.LETTERS
        15 -> KeyboardDestination.NUMBERS
        else -> null
    }

data class PressPosition(val start: Point, val end: Point, val duration: Long,
    val center: Point = end, val width: Float = 0f, val height: Float = 0f)
data class FieldPolicy(val textType: Int = 0, val correction: Int = 1, val action: Int = 4,
    val punctuation: Int = 2, val capitalization: Int = 0, val allowComposing: Boolean = true,
    val autoCorrecting: Boolean = true, val numberMode: Boolean = false,
    val variation: Int = 0, val privateField: Boolean = false,
    val showCandidates: Boolean = !privateField && textType !in setOf(1, 4, 7))
data class Candidate(val text: String, val type: Int = -1, val nativeIndex: Int = -1, val frameId: Long = -1)
enum class CandidateChannel { CURRENT_WORD, NEXT_WORD }
interface EngineEvents {
    fun layoutChanged()
    fun suggestions(words: List<String>, selected: Int, type: Int)
    fun selected(index: Int)
    fun predictions(channel: CandidateChannel, words: List<Candidate>)
    fun combinedCandidates(words: List<Candidate>) = predictions(CandidateChannel.CURRENT_WORD, words)
    fun languageRequested(forward: Boolean)
    fun deleteKey()
    fun editorContextUnavailable() {}
}
interface EngineDriver : AutoCloseable {
    val touchVersion: Any? get() = null
    fun geometry(width: Float, height: Float)
    fun configure(policy: FieldPolicy, options: NativeTypingOptions)
    fun start()
    fun finish()
    fun keys(): List<KeyShape>
    fun nearest(point: Point): KeyShape?
    fun tap(press: PressPosition)
    fun swipe(press: PressPosition, angle: Float): Boolean
    fun backspace(distance: Float)
    fun space()
    fun suggestion(next: Boolean)
    fun candidate(candidate: Candidate, press: PressPosition)
    fun selection(start: Int, end: Int)
    fun prepareEditorContext(): Boolean = true
    val editorContextAvailable: Boolean get() = true
    fun loseEditorContext() {}
    fun capitalization(): Int
    fun capitalize(mode: Int)
    fun punctuation(right: Boolean)
    fun punctuationAlternatives(): List<String> = emptyList()
    fun insertSymbol(symbol: String): Boolean = false
    fun inspectDictionary() {}
    fun fixtureCommand(action: String) {}
}
class CallbackGate { var active = true; private set
    fun close() { active = false }
    internal fun admitsPreferenceWrite(privateField: Boolean) = active && !privateField
}
data class PreparedLanguage(val spec: LanguageSpec, val pack: File, val state: File)

/** Serial, reentrant native owner. Lifecycle changes requested from JNI wait until its stack unwinds. */
class EngineSession(
    private val prepare: (String) -> PreparedLanguage,
    private val factory: (PreparedLanguage, CallbackGate) -> EngineDriver
) : AutoCloseable {
    private val owner = Thread.currentThread()
    private var driver: EngineDriver? = null
    private var gate: CallbackGate? = null
    private var depth = 0
    private val pending = java.util.ArrayDeque<() -> Unit>()
    private var transitioning = false
    var generation = 0L; private set
    var language: String? = null; private set
    var closed = false; private set
    private var width = 0f
    private var height = 0f
    private var policy = FieldPolicy()
    private var options = NativeTypingOptions()
    private var typing = false

    fun <T> withDriver(block: (EngineDriver) -> T): T? {
        check(Thread.currentThread() === owner) { "Session thread mismatch" }
        if (closed) return null
        val current = driver ?: return null
        depth++
        try { return block(current) } finally {
            depth--
            drain()
        }
    }
    private fun lifecycle(action: () -> Unit) {
        check(Thread.currentThread() === owner) { "Session thread mismatch" }
        if (depth > 0) pending.addLast(action) else {
            try { action() } finally { drain() }
        }
    }
    private fun drain() {
        if (depth != 0 || transitioning) return
        transitioning = true
        try { while (pending.isNotEmpty()) pending.removeFirst().invoke() }
        finally { transitioning = false }
    }
    /** Revoke callbacks before ending the old editor; teardown must not target its successor. */
    fun detachEditor() {
        check(Thread.currentThread() === owner) { "Session thread mismatch" }
        // Revoke immediately even when teardown must wait for the current native stack.
        gate?.close()
        lifecycle {
            typing = false
            release()
        }
    }
    fun afterCall(action: () -> Unit) = lifecycle(action)
    fun switchLanguage(tag: String) = lifecycle {
        if (closed) return@lifecycle
        if (tag == language && driver != null) return@lifecycle
        if (InputDiagnostics.enabled) InputDiagnostics.record("session.switch.begin", generation, if (tag == "ru-RU") 1 else 0)
        depth++
        try {
            // Hash/file admission happens before disposing the working instance.
            val prepared = prepare(tag)
            val previous = language
            release()
            try { create(prepared) } catch (failure: Throwable) {
                if (previous != null) try {
                    create(prepare(previous))
                    if (typing) withDriver { it.start() }
                } catch (restore: Throwable) { failure.addSuppressed(restore) }
                throw failure
            }
        } finally {
            depth--
            if (InputDiagnostics.enabled) InputDiagnostics.record("session.switch.end", generation, if (language == "ru-RU") 1 else 0)
        }
    }
    private fun create(resource: PreparedLanguage) {
        val nextGate = CallbackGate()
        gate = nextGate
        try {
            val next = factory(resource, nextGate)
            driver = next
            language = resource.spec.tag
            generation++
            if (InputDiagnostics.enabled || InputDiagnostics.compatibilityEnabled)
                InputDiagnostics.record("session.owner", generation, System.identityHashCode(nextGate))
            withDriver {
                it.geometry(width, height)
                it.configure(policy, options)
            }
        } catch (failure: Throwable) { release(); throw failure }
    }
    fun geometry(width: Float, height: Float) {
        this.width = width; this.height = height
        withDriver { it.geometry(width, height) }
    }
    fun configure(policy: FieldPolicy, options: NativeTypingOptions = NativeTypingOptions()) = lifecycle {
        this.policy = policy
        this.options = options
        withDriver { it.configure(policy, options) }
    }
    fun start() { typing = true; withDriver { it.start() } }
    fun finish() { typing = false; withDriver { it.finish() } }
    private fun release() {
        val old = driver
        if (InputDiagnostics.enabled) InputDiagnostics.record("session.release", generation)
        driver = null
        // Finish while callbacks still have a live editor. No destructor runs on a native input stack.
        depth++
        try { old?.finish() } finally {
            gate?.close()
            gate = null
            try { old?.close() } finally { language = null; depth-- }
        }
    }
    override fun close() = lifecycle {
        if (!closed) {
            closed = true; typing = false
            depth++
            try { release() } finally { depth-- }
        }
    }
}
