package com.flexyboard.app.input

import com.flexyboard.app.engine.KeyShape
import com.flexyboard.app.engine.Point
import com.flexyboard.app.engine.PressPosition

internal val SHIFT_KEY_TYPES = setOf(2, 22, 23)

enum class GestureType { DOWN, TAP, DRAG, HOLD, LONG_HOLD, REPEAT, LEFT, RIGHT, DOWN_SWIPE, UP_SWIPE, DOUBLE_TAP, MOVE, UP, DRAG_HOLD }
enum class TouchAction { DOWN, MOVE, UP, CANCEL, OTHER }
data class TouchFrame(val action: TouchAction, val pointer: Int, val point: Point, val eventTime: Long, val downTime: Long)
data class Touch(val point: Point, val key: KeyShape?, var held: Boolean = false)
data class Gesture(val type: GestureType, val start: Touch, val end: Touch? = null, val duration: Long = 0) {
    fun press(): PressPosition {
        val last = end ?: start
        return PressPosition(start.point, last.point, duration,
            last.key?.let { Point(it.x, it.y) } ?: Point(0f, 0f),
            last.key?.width ?: 0f, last.key?.height ?: 0f)
    }
}
interface GestureTarget {
    fun nearest(point: Point): KeyShape?
    fun dispatch(gesture: Gesture): Boolean
    fun cancelHold(): Boolean = false
    val thresholdX: Float
    val thresholdY: Float
    val dragLength: Float
}
interface GestureTimers {
    fun schedule(kind: Int, pointer: Int, delay: Long, iteration: Int = 0)
    fun cancel(kind: Int)
}
data class GestureOptions(val longPressDelay: Long = 300, val dragHoldEnabled: Boolean = false,
    val dragHoldDelay: Long = 300)
