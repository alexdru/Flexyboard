package com.flexyboard.app

import com.flexyboard.app.input.*
import com.flexyboard.app.engine.*
import org.junit.Assert.*
import org.junit.Test

class SessionTouchOwnershipTest {
    @Test fun resetDuringDownCannotRearmOldHold() {
        val scheduled = mutableListOf<Int>()
        val timers = object : GestureTimers {
            override fun schedule(kind: Int, pointer: Int, delay: Long, iteration: Int) { scheduled += kind }
            override fun cancel(kind: Int) {}
        }
        lateinit var classifier: TouchClassifier
        val target = object : GestureTarget {
            override val thresholdX = 10f
            override val thresholdY = 10f
            override val dragLength = 10f
            override fun nearest(point: Point) = KeyShape(1, 0, 5, 50f, 50f, 100f, 100f, listOf(" "))
            override fun dispatch(gesture: Gesture): Boolean {
                if (gesture.type == GestureType.DOWN) classifier.reset()
                return true
            }
        }
        classifier = TouchClassifier(target, timers)
        classifier.event(TouchFrame(TouchAction.DOWN, 0, Point(50f, 50f), 1000, 1000)) { false }
        assertTrue(scheduled.isEmpty())
        classifier.timer(1, 0)
        assertTrue(scheduled.isEmpty())
    }
}
