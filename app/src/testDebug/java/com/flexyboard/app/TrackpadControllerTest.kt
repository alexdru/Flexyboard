package com.flexyboard.app

import com.flexyboard.app.input.*
import com.flexyboard.app.engine.*
import org.junit.Assert.*
import org.junit.Test

class TrackpadControllerTest {
    @Test fun missingBoundsNeverDestroySelectionOnSelectTargetEnterThenExit() {
        var selections = 0
        val editor = object : TrackpadEditor {
            override fun bounds(): TrackpadBounds? = null
            override fun arrow(right: Boolean) {}
            override fun selection(start: Int, end: Int) { error("Cannot restore unknown selection") }
            override fun selectAll() { selections++ }
        }
        val trackpad = TrackpadController(editor, Timer(), 1f, { _, _ -> }, { it.y < 0 })
        trackpad.begin(Point(500f, 200f))
        trackpad.move(Point(500f, -1f))
        trackpad.move(Point(500f, 200f))
        trackpad.end(Point(500f, 200f))
        assertEquals(0, selections)
    }
    @Test fun partialFragmentEndDoesNotStopAndroidMovementOrCountUtf16Units() {
        var selection = 8
        var arrows = 0
        val editor = object : TrackpadEditor {
            override fun bounds() = TrackpadBounds(8, selection, selection, false)
            override fun hasTextAfterCursor() = true
            override fun arrow(right: Boolean) { arrows++; selection += if (right) 2 else -2 }
            override fun selection(start: Int, end: Int) {}
            override fun selectAll() {}
        }
        val trackpad = TrackpadController(editor, Timer(), 1f, { _, _ -> }).apply { width = 1000f }
        trackpad.begin(Point(500f, 200f))
        trackpad.move(Point(530f, 200f))
        assertEquals(3, arrows)
        assertEquals(14, selection)
    }
    @Test fun nonCollapsedSelectionAtEndStillLetsAndroidCollapseIt() {
        var arrows = 0
        val editor = object : TrackpadEditor {
            override fun bounds() = TrackpadBounds(8, 3, 8)
            override fun arrow(right: Boolean) { arrows++ }
            override fun selection(start: Int, end: Int) {}
            override fun selectAll() {}
        }
        val trackpad = TrackpadController(editor, Timer(), 1f, { _, _ -> }).apply { width = 1000f }
        trackpad.begin(Point(500f, 200f))
        trackpad.move(Point(510f, 200f))
        assertEquals(1, arrows)
    }
    private class Timer : TrackpadTimer {
        var callback: (() -> Unit)? = null
        var delay = 0L
        override fun schedule(delay: Long, action: () -> Unit) { this.delay = delay; callback = action }
        override fun cancel() { callback = null }
        fun fire() { val action = callback; callback = null; action?.invoke() }
    }
    private class Editor : TrackpadEditor {
        var cursor = 11
        var limit = 11
        var calls = mutableListOf<String>()
        override fun bounds() = TrackpadBounds(limit, cursor, cursor)
        override fun arrow(right: Boolean) { cursor += if (right) 1 else -1; calls += "arrow" }
        override fun selectAll() { calls += "all" }
        override fun selection(start: Int, end: Int) { calls += "selection:$start:$end" }
    }
    private fun controller(editor: Editor, timer: Timer) = TrackpadController(editor, timer, 2.625f,
        { _, _ -> }, { it.y < 0 }).apply { width = 1080f; begin(Point(540f, 400f)) }
    @Test fun horizontalStepsMoveRealEditorAndPreserveRemainder() {
        val editor = Editor(); val trackpad = controller(editor, Timer())
        trackpad.move(Point(432f, 400f)); assertEquals(7, editor.cursor)
        trackpad.move(Point(435f, 400f)); assertEquals(7, editor.cursor)
        trackpad.move(Point(540f, 400f)); assertEquals(11, editor.cursor)
    }
    @Test fun verticalTravelDoesNotInventUpDownCursorMovement() {
        val editor = Editor(); val trackpad = controller(editor, Timer())
        trackpad.move(Point(540f, 100f)); assertEquals(11, editor.cursor); assertTrue(editor.calls.isEmpty())
    }
    @Test fun replacingConnectionDuringFirstDpadStopsBurstAndConsumesOldRelease() {
        val old = Any()
        val next = Any()
        var activeConnection = old
        val calls = mutableListOf<Any>()
        var position = 10
        val editor = object : TrackpadEditor {
            override fun owner() = activeConnection
            override fun bounds() = TrackpadBounds(20, position, position)
            override fun arrow(right: Boolean) {
                calls += activeConnection
                position++
                activeConnection = next
            }
            override fun selectAll() = error("Stale Select All")
            override fun selection(start: Int, end: Int) = error("Stale selection")
        }
        val trackpad = TrackpadController(editor, Timer(), 1f, { _, _ -> }, { it.y < 0 }).apply { width = 1000f }
        trackpad.begin(Point(500f, 200f))
        trackpad.move(Point(530f, 200f))
        assertEquals(listOf(old), calls)
        assertTrue(trackpad.end(Point(530f, -1f)))
        trackpad.begin(Point(500f, 200f))
        trackpad.move(Point(530f, 200f))
        assertEquals(listOf(old, next, next, next), calls)
    }

    @Test fun reentrantCancellationCannotDispatchOrRearmOldEdgeRepeat() {
        val timer = Timer()
        lateinit var controller: TrackpadController
        val editor = object : TrackpadEditor {
            override fun bounds() = TrackpadBounds(20, 10, 10)
            override fun arrow(right: Boolean) { controller.cancel() }
            override fun selectAll() {}
            override fun selection(start: Int, end: Int) {}
        }
        controller = TrackpadController(editor, timer, 1f, { _, _ -> }).apply { width = 1000f }
        controller.begin(Point(500f, 200f))
        controller.move(Point(0f, 200f))
        timer.fire()
        assertFalse(controller.active)
        assertNull(timer.callback)
    }

    @Test fun boundariesStopArrowsButEdgeTimerKeepsOriginalSchedule() {
        val editor = Editor(); val timer = Timer(); val trackpad = controller(editor, timer)
        trackpad.move(Point(1070f, 400f)); assertEquals(32L, timer.delay)
        timer.fire(); assertEquals(11, editor.cursor); assertTrue(editor.calls.isEmpty())
        trackpad.move(Point(500f, 400f)); assertNull(timer.callback); assertEquals(10, editor.cursor)
    }
    @Test fun cancelInvalidatesEvenAlreadyDequeuedCallback() {
        val editor = Editor(); val timer = Timer(); val trackpad = controller(editor, timer)
        trackpad.move(Point(0f, 400f)); val stale = timer.callback!!
        trackpad.cancel(); stale(); assertEquals(11, editor.cursor); assertNull(timer.callback)
        assertFalse(trackpad.active)
    }
    @Test fun selectAllExitRestoresOriginalSelectionAndReleaseCanKeepAll() {
        val editor = Editor(); val trackpad = controller(editor, Timer())
        trackpad.move(Point(540f, -1f)); assertEquals(listOf("all"), editor.calls)
        trackpad.move(Point(540f, 400f)); assertEquals("selection:11:11", editor.calls.last())
        trackpad.move(Point(540f, -1f)); assertTrue(trackpad.end(Point(540f, -1f)))
        assertEquals("all", editor.calls.last()); assertFalse(trackpad.active)
    }
    @Test fun handledHoldConsumesReleaseWhileShortTapStillUsesNative() {
        val editor = Editor(); val timer = Timer()
        val trackpad = TrackpadController(editor, timer, 1f, { _, _ -> })
        val driver = TestDriver()
        val session = EngineSession(::prepared) { _, _ -> driver }
        session.switchLanguage("en-US"); driver.calls.clear()
        val router = InputRouter(session, {}, {}, {}, trackpad = trackpad)
        val touch = Touch(Point(50f, 50f), driver.letter.copy(type = 5))
        router.dispatch(Gesture(GestureType.TAP, touch))
        assertEquals(listOf("tap"), driver.calls); driver.calls.clear()
        assertFalse(router.dispatch(Gesture(GestureType.HOLD, touch)))
        assertTrue(router.dispatch(Gesture(GestureType.UP, touch)))
        assertTrue(driver.calls.isEmpty())
    }
    @Test fun secondaryPointerCannotLeaveAnOrdinaryTapAfterTrackpadRelease() {
        val editor = Editor(); val trackpad = TrackpadController(editor, Timer(), 1f, { _, _ -> })
        val driver = object : TestDriver() {
            override fun nearest(point: Point) = letter.copy(type = if (point.x < 100f) 5 else 1)
        }
        val session = EngineSession(::prepared) { _, _ -> driver }
        session.switchLanguage("en-US"); driver.calls.clear()
        val router = InputRouter(session, {}, {}, {}, trackpad = trackpad)
        val classifier = TouchClassifier(router, object : GestureTimers {
            override fun schedule(kind: Int, pointer: Int, delay: Long, iteration: Int) {}
            override fun cancel(kind: Int) {}
        })
        fun frame(action: TouchAction, id: Int, x: Float, time: Long) =
            TouchFrame(action, id, Point(x, 50f), time, 1000)
        classifier.event(frame(TouchAction.DOWN, 0, 50f, 1000)) { false }
        classifier.timer(1, 0)
        assertTrue(trackpad.active)
        classifier.event(frame(TouchAction.DOWN, 1, 150f, 1450)) { false }
        classifier.event(frame(TouchAction.UP, 0, 50f, 1550)) { false }
        classifier.event(frame(TouchAction.UP, 1, 150f, 1600)) { false }
        assertFalse(trackpad.active)
        assertTrue(driver.calls.isEmpty())
    }
    @Test fun missingExtractedTextConsumesModeWithoutUnsafeMovement() {
        val timer = Timer()
        val editor = object : TrackpadEditor {
            override fun bounds(): TrackpadBounds? = null
            override fun arrow(right: Boolean) { error("No extracted bounds") }
            override fun selection(start: Int, end: Int) {}
            override fun selectAll() {}
        }
        val trackpad = TrackpadController(editor, timer, 1f, { _, _ -> }).apply { width = 1000f }
        trackpad.begin(Point(500f, 400f)); trackpad.move(Point(300f, 400f))
        assertTrue(trackpad.end(Point(300f, 400f)))
    }
}
