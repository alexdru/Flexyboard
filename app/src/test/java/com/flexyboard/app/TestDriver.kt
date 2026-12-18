package com.flexyboard.app

import com.flexyboard.app.engine.*

open class TestDriver(val calls: MutableList<String> = mutableListOf()) : EngineDriver {
    var consumed = false
    var lastPress: PressPosition? = null
    var lastAngle = 0f
    var onTap: (() -> Unit)? = null
    val letter = KeyShape(1, 0, 1, 50f, 50f, 100f, 100f, listOf("a"))
    override fun geometry(width: Float, height: Float) { calls += "geometry" }
    override fun configure(policy: FieldPolicy, options: NativeTypingOptions) { calls += "configure" }
    override fun start() { calls += "start" }
    override fun finish() { calls += "finish" }
    override fun close() { calls += "dispose" }
    override fun keys() = listOf(letter)
    override fun nearest(point: Point) = letter
    override fun tap(press: PressPosition) { lastPress = press; calls += "tap"; onTap?.invoke() }
    override fun swipe(press: PressPosition, angle: Float): Boolean {
        lastPress = press; lastAngle = angle; calls += "swipe"; return consumed
    }
    override fun backspace(distance: Float) { calls += "delete:$distance" }
    override fun space() { calls += "space" }
    override fun suggestion(next: Boolean) { calls += if (next) "next" else "previous" }
    override fun candidate(candidate: Candidate, press: PressPosition) { calls += "candidate" }
    override fun selection(start: Int, end: Int) { calls += "selection" }
    override fun capitalization() = 0
    override fun capitalize(mode: Int) { calls += "caps:$mode" }
    override fun punctuation(right: Boolean) { calls += "punct:$right" }
}
fun prepared(tag: String) = PreparedLanguage(Languages.get(tag), java.io.File("synthetic.jet"), java.io.File("synthetic-state"))
