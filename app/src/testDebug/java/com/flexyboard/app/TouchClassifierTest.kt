package com.flexyboard.app

import com.flexyboard.app.engine.*
import com.flexyboard.app.input.*
import org.junit.Assert.*
import org.junit.Test

class TouchClassifierTest {
    private class TimerLog : GestureTimers {
        val pending = mutableListOf<Triple<Int, Long, Int>>()
        val cancelled = mutableListOf<Int>()
        override fun schedule(kind: Int, pointer: Int, delay: Long, iteration: Int) { pending += Triple(kind, delay, iteration) }
        override fun cancel(kind: Int) { cancelled += kind }
    }
    private class Target : GestureTarget {
        val events = mutableListOf<Gesture>()
        var keyType = 1
        override var thresholdX = 20f
        override var thresholdY = 15f
        override val dragLength = 20f
        override fun nearest(point: Point) = KeyShape(if (point.x < 100) 1 else 2, 0, keyType,
            if (point.x < 100) 50f else 150f, 50f, 100f, 100f, listOf("x"))
        override fun dispatch(gesture: Gesture): Boolean {
            events += gesture
            return gesture.type !in setOf(GestureType.UP, GestureType.MOVE)
        }
    }
    private fun frame(action: TouchAction, x: Float, time: Long, pointer: Int = 0) =
        TouchFrame(action, pointer, Point(x, 50f), time, 1000)
    @Test fun upRunsDetectorBeforeTapAndSendsUnsnappedCoordinatesAndTime() {
        val target = Target(); val classifier = TouchClassifier(target, TimerLog())
        classifier.event(frame(TouchAction.DOWN, 11f, 1000)) { false }
        var detectorCalled = false
        classifier.event(frame(TouchAction.UP, 15f, 1057)) { detectorCalled = true; false }
        val tap = target.events.single { it.type == GestureType.TAP }
        assertTrue(detectorCalled)
        assertEquals(Point(11f, 50f), tap.start.point)
        assertEquals(Point(15f, 50f), tap.end?.point)
        assertEquals(57L, tap.duration)
    }
    @Test fun consumedFlingDoesNotAlsoProduceTap() {
        val target = Target(); val classifier = TouchClassifier(target, TimerLog())
        classifier.event(frame(TouchAction.DOWN, 80f, 1000)) { false }
        classifier.event(frame(TouchAction.UP, 0f, 1100)) {
            classifier.fling(Point(80f, 50f), Point(0f, 50f), 0, 0, -1000f, 0f, 100)
        }
        assertEquals(1, target.events.count { it.type == GestureType.LEFT })
        assertEquals(0, target.events.count { it.type == GestureType.TAP })
    }
    @Test fun horizontalDirectionHasOriginalPriorityAndStrictThresholds() {
        val target = Target(); val classifier = TouchClassifier(target, TimerLog())
        assertFalse(classifier.fling(Point(0f, 0f), Point(20f, 0f), 0, 0, 1000f, 0f, 20))
        assertFalse(classifier.fling(Point(0f, 0f), Point(30f, 0f), 0, 0, 80f, 0f, 20))
        assertTrue(classifier.fling(Point(80f, 80f), Point(0f, 0f), 0, 0, -1000f, -5000f, 20))
        assertEquals(GestureType.LEFT, target.events.last().type)
        assertFalse(classifier.fling(Point(80f, 80f), Point(0f, 0f), 1, 2, -1000f, -5000f, 20))
    }
    @Test fun secondPointerFlushesPreviousTapExactlyOnce() {
        val target = Target(); val classifier = TouchClassifier(target, TimerLog())
        classifier.event(frame(TouchAction.DOWN, 11f, 1000, 0)) { false }
        classifier.event(frame(TouchAction.DOWN, 30f, 1020, 1)) { false }
        classifier.event(frame(TouchAction.UP, 11f, 1030, 0)) { false }
        classifier.event(frame(TouchAction.UP, 30f, 1040, 1)) { false }
        assertEquals(2, target.events.count { it.type == GestureType.TAP })
        assertEquals(0L, target.events.first { it.type == GestureType.TAP }.duration)
    }
    @Test fun dragChangesActiveTouchAndCancelSuppressesTap() {
        val target = Target(); val timers = TimerLog()
        val classifier = TouchClassifier(target, timers)
        classifier.event(frame(TouchAction.DOWN, 10f, 1000)) { false }
        classifier.event(frame(TouchAction.MOVE, 140f, 1020)) { false }
        assertEquals(1, target.events.count { it.type == GestureType.DRAG })
        classifier.event(frame(TouchAction.CANCEL, 140f, 1030)) { false }
        classifier.event(frame(TouchAction.UP, 140f, 1040)) { false }
        assertEquals(0, target.events.count { it.type == GestureType.TAP })
        assertTrue(timers.cancelled.containsAll(listOf(1, 2, 3, 4)))
    }
    @Test fun holdLongHoldAndDeleteRepeatUseOriginalDelays() {
        val target = Target(); val timers = TimerLog()
        val classifier = TouchClassifier(target, timers)
        classifier.event(frame(TouchAction.DOWN, 10f, 1000)) { false }
        assertTrue(timers.pending.contains(Triple(1, 300L, 0)))
        classifier.timer(1, 0)
        assertEquals(GestureType.HOLD, target.events.last().type)
        assertTrue(timers.pending.contains(Triple(3, 400L, 0)))
        classifier.timer(3, 0)
        assertEquals(GestureType.LONG_HOLD, target.events.last().type)
        classifier.reset()
        target.keyType = 6
        classifier.event(frame(TouchAction.DOWN, 10f, 2000)) { false }
        assertTrue(timers.pending.contains(Triple(2, 400L, 0)))
        classifier.timer(2, 0)
        assertEquals(GestureType.REPEAT, target.events.last().type)
        assertTrue(timers.pending.contains(Triple(2, 45L, 0)))
    }
    @Test fun deleteReleaseAfterRepeatStillUsesOriginalTapRoute() {
        val target = Target().apply { keyType = 6 }; val timers = TimerLog()
        val classifier = TouchClassifier(target, timers)
        classifier.event(frame(TouchAction.DOWN, 50f, 1000)) { false }
        classifier.timer(2, 0)
        classifier.timer(2, 0)
        classifier.event(frame(TouchAction.UP, 50f, 1800)) { false }
        assertEquals(listOf(GestureType.DOWN, GestureType.REPEAT, GestureType.REPEAT,
            GestureType.UP, GestureType.TAP), target.events.map { it.type })
        classifier.timer(2, 0) // Stale message after UP cannot repeat.
        assertEquals(2, target.events.count { it.type == GestureType.REPEAT })
    }
    @Test fun cancelAndResetStopRepeatsAndNeverSynthesizeReleaseTap() {
        for (cancel in listOf(true, false)) {
            val target = Target().apply { keyType = 6 }
            val timers = TimerLog(); val classifier = TouchClassifier(target, timers)
            classifier.event(frame(TouchAction.DOWN, 50f, 1000)) { false }
            classifier.timer(2, 0)
            if (cancel) classifier.event(frame(TouchAction.CANCEL, 50f, 1600)) { false }
            else classifier.reset() // onFinishInputView / hide.
            classifier.timer(2, 0)
            classifier.event(frame(TouchAction.UP, 50f, 1800)) { false }
            assertEquals(1, target.events.count { it.type == GestureType.REPEAT })
            assertFalse(target.events.any { it.type == GestureType.TAP })
        }
    }
    @Test fun leavingKeyBeforeHoldCancelsHoldButDoesNotInventASwipe() {
        val target = Target(); val timers = TimerLog()
        val classifier = TouchClassifier(target, timers)
        classifier.event(frame(TouchAction.DOWN, 150f, 1000)) { false }
        classifier.event(frame(TouchAction.MOVE, 50f, 1250)) { false }
        var detectorCalled = false
        classifier.event(frame(TouchAction.UP, 50f, 1500)) { detectorCalled = true; false }
        assertTrue(detectorCalled)
        assertTrue(timers.cancelled.contains(1))
        assertEquals(Point(50f, 50f), target.events.single { it.type == GestureType.TAP }.start.point)
    }
    @Test fun dragHoldCanDeleteWithoutFlingAndConsumesPendingTap() {
        val target = Target(); val classifier = TouchClassifier(target, TimerLog(),
            GestureOptions(dragHoldEnabled = true))
        classifier.event(frame(TouchAction.DOWN, 150f, 1000)) { false }
        classifier.event(frame(TouchAction.MOVE, 50f, 1250)) { false }
        classifier.timer(4, 0)
        classifier.event(frame(TouchAction.UP, 50f, 1700)) { false }
        assertTrue(target.events.any { it.type == GestureType.DRAG_HOLD })
        assertFalse(target.events.any { it.type == GestureType.TAP })
    }
    @Test fun dragHoldAccelerationAndDoubleTapRemainSeparateEvents() {
        val target = Target(); val timers = TimerLog()
        val classifier = TouchClassifier(target, timers, GestureOptions(dragHoldEnabled = true))
        classifier.event(frame(TouchAction.DOWN, 80f, 1000)) { false }
        classifier.event(frame(TouchAction.MOVE, 40f, 1020)) { false }
        classifier.timer(4, 0, 5)
        assertEquals(GestureType.DRAG_HOLD, target.events.last().type)
        assertTrue(timers.pending.contains(Triple(4, 60L, 6)))
        classifier.reset(); target.keyType = 2
        classifier.event(frame(TouchAction.DOWN, 10f, 2000)) { false }
        classifier.event(frame(TouchAction.UP, 10f, 2020)) { false }
        classifier.event(frame(TouchAction.DOWN, 10f, 2100)) { false }
        assertEquals(1, target.events.count { it.type == GestureType.DOUBLE_TAP })
    }
    @Test fun bothDistanceAndVelocityGatesScaleOnBothAxes() {
        val target = Target()
        val classifier = TouchClassifier(target, TimerLog())
        val origin = Point(100f, 50f)
        for (level in SwipeSensitivity.entries) {
            val x = 20f * level.thresholdFactor
            val y = 15f * level.thresholdFactor
            target.thresholdX = x
            target.thresholdY = y
            for (sign in listOf(-1, 1)) {
                assertFalse(classifier.fling(origin, Point(origin.x + sign * (x + 1), origin.y),
                    0, 0, sign * 4 * x, 0f, 100))
                assertTrue(classifier.fling(origin, Point(origin.x + sign * (x + 1), origin.y),
                    0, 0, sign * (4 * x + 1), 0f, 100))
                assertEquals(if (sign < 0) GestureType.LEFT else GestureType.RIGHT, target.events.last().type)
                assertFalse(classifier.fling(origin, Point(origin.x, origin.y + sign * (y - 1)),
                    0, 0, 0f, sign * (4 * y + 1), 100))
                assertTrue(classifier.fling(origin, Point(origin.x, origin.y + sign * (y + 1)),
                    0, 0, 0f, sign * (4 * y + 1), 100))
                assertEquals(if (sign < 0) GestureType.UP_SWIPE else GestureType.DOWN_SWIPE, target.events.last().type)
            }
        }
    }
}
