package com.flexyboard.app.input

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewConfiguration
import com.flexyboard.app.diagnostics.InputDiagnostics
import com.flexyboard.app.engine.Point
import kotlin.math.abs

/** Android motion adapter for the experimental layout and shared popup/trackpad controls. */
class AndroidTouchInput(context: Context, private val target: InputRouter) {
    private class Press(val id: Int, val start: Touch, val at: Long, val owner: Long, var version: Any?) {
        var held = false
        var position = start.point
    }

    private val handler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var press: Press? = null
    private var options = GestureOptions()

    fun configure(options: GestureOptions) {
        cancel()
        this.options = options
    }

    fun cancel() {
        handler.removeCallbacksAndMessages(null)
        press = null
        target.cancelHold()
    }

    fun onTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancel()
                val point = point(event, event.actionIndex)
                val version = target.touchVersion ?: return true
                val active = Press(event.getPointerId(event.actionIndex), Touch(point, target.nearest(point)),
                    event.eventTime, target.ownerGeneration, version)
                if (InputDiagnostics.enabled) InputDiagnostics.record("kotlin.touch.down", point.x, point.y,
                    active.start.key?.id ?: -1, active.owner)
                press = active
                if (target.dispatch(Gesture(GestureType.DOWN, active.start))) {
                    handler.postDelayed({ hold(active) }, options.longPressDelay)
                } else active.held = true
                active.version = target.touchVersion
            }
            MotionEvent.ACTION_MOVE -> press?.let { active ->
                val index = event.findPointerIndex(active.id)
                if (index >= 0 && valid(active)) {
                    active.position = point(event, index)
                    if (!active.held && moved(active)) handler.removeCallbacksAndMessages(null)
                    target.dispatch(Gesture(if (active.held) GestureType.MOVE else GestureType.DRAG,
                        active.start, Touch(active.position, target.nearest(active.position), active.held)))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> press?.let { active ->
                if (event.getPointerId(event.actionIndex) == active.id) {
                    handler.removeCallbacksAndMessages(null)
                    if (InputDiagnostics.enabled) InputDiagnostics.record("kotlin.touch.up",
                        if (valid(active)) 1 else 0, active.start.key?.id ?: -1, active.owner)
                    if (valid(active)) release(active, point(event, event.actionIndex), event.eventTime)
                    cancel()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                target.trackpad?.cancel()
                cancel()
            }
        }
        return true
    }

    private fun valid(active: Press) = press === active && active.owner == target.ownerGeneration &&
        (active.version == target.touchVersion || target.trackpad?.active == true)

    private fun moved(active: Press) =
        abs(active.position.x - active.start.point.x) > slop || abs(active.position.y - active.start.point.y) > slop

    private fun hold(active: Press) {
        if (!valid(active) || moved(active)) return
        val key = active.start.key ?: return
        when (key.type) {
            6 -> {
                active.held = true
                repeatDelete(active)
            }
            else -> {
                target.dispatch(Gesture(GestureType.HOLD, active.start))
                active.held = target.trackpad?.active == true || target.hasSecondaryPopup
            }
        }
    }

    private fun repeatDelete(active: Press) {
        if (!valid(active) || moved(active)) return
        target.dispatch(Gesture(GestureType.REPEAT, active.start))
        active.version = target.touchVersion
        handler.postDelayed({ repeatDelete(active) }, 65)
    }

    private fun release(active: Press, point: Point, time: Long) {
        val duration = (time - active.at).coerceAtLeast(0)
        val end = Touch(point, target.nearest(point), active.held)
        val dx = point.x - active.start.point.x
        val dy = point.y - active.start.point.y
        val direction = when {
            abs(dx) >= abs(dy) && abs(dx) >= target.thresholdX -> if (dx > 0) GestureType.RIGHT else GestureType.LEFT
            abs(dy) > abs(dx) && abs(dy) >= target.thresholdY -> if (dy > 0) GestureType.DOWN_SWIPE else GestureType.UP_SWIPE
            else -> null
        }
        if (!active.held) {
            if (direction != null) target.dispatch(Gesture(direction, active.start, end, duration))
            else if (active.start.key != null)
                target.dispatch(Gesture(GestureType.TAP, active.start, end.copy(key = active.start.key), duration))
        }
        target.dispatch(Gesture(GestureType.UP, end, end, duration))
    }

    private fun point(event: MotionEvent, index: Int) = Point(event.getX(index), event.getY(index))
}
