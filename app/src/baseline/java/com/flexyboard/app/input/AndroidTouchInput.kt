package com.flexyboard.app.input

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import com.flexyboard.app.engine.Point
import com.flexyboard.app.diagnostics.InputDiagnostics

/** Framework detector retained on API 31+; only custom timers/classification live in the core. */
class AndroidTouchInput(context: Context, target: GestureTarget) {
    private val handler: Handler = Handler(Looper.getMainLooper()) { message ->
        if (InputDiagnostics.enabled) InputDiagnostics.record("timer.fire", message.what, message.arg1, message.arg2)
        classifier.timer(message.what, message.arg1, message.arg2); true
    }
    val classifier: TouchClassifier = TouchClassifier(target, object : GestureTimers {
        override fun schedule(kind: Int, pointer: Int, delay: Long, iteration: Int) {
            if (InputDiagnostics.enabled) InputDiagnostics.record("timer.schedule", kind, pointer, delay, iteration)
            handler.sendMessageDelayed(handler.obtainMessage(kind, pointer, iteration), delay)
        }
        override fun cancel(kind: Int) { if (InputDiagnostics.enabled) InputDiagnostics.record("timer.cancel", kind); handler.removeMessages(kind) }
    }, GestureOptions(dragHoldEnabled = InputDiagnostics.dragHold(false)))
    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent) = true
        override fun onFling(start: MotionEvent?, end: MotionEvent, vx: Float, vy: Float): Boolean {
            start ?: return false
            if (InputDiagnostics.enabled) InputDiagnostics.record("detector.fling", vx, vy, end.eventTime, end.downTime,
                target.thresholdX, target.thresholdY)
            return classifier.fling(Point(start.x, start.y), Point(end.x, end.y),
                start.getPointerId(start.actionIndex), end.getPointerId(end.actionIndex),
                vx, vy, end.eventTime - end.downTime)
        }
    }).apply { setIsLongpressEnabled(false); setOnDoubleTapListener(null) }
    fun onTouch(event: MotionEvent): Boolean {
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> TouchAction.DOWN
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> TouchAction.UP
            MotionEvent.ACTION_MOVE -> TouchAction.MOVE
            MotionEvent.ACTION_CANCEL -> TouchAction.CANCEL
            else -> TouchAction.OTHER
        }
        if (InputDiagnostics.enabled) {
            InputDiagnostics.record("touch.received", event.actionMasked, event.eventTime, event.downTime,
                event.x, event.y, event.getPointerId(event.actionIndex))
            // Framework batching/resampling is separate from injection timestamps.
            for (sample in 0 until event.historySize) {
                InputDiagnostics.record("touch.history", event.getHistoricalEventTime(sample),
                    event.getHistoricalX(sample), event.getHistoricalY(sample), event.getPointerId(0))
            }
        }
        val pointer = event.getPointerId(event.actionIndex)
        // Preserve original j.b.b helper: ID as index when in range, otherwise index zero.
        val index = if (pointer < event.pointerCount) pointer else 0
        classifier.event(TouchFrame(action, pointer, Point(event.getX(index), event.getY(index)),
            event.eventTime, event.downTime)) { detector.onTouchEvent(event) }
        // The keyboard owns this stream even where the original classifier returns false.
        return true
    }
    fun configure(options: GestureOptions) { cancel(); classifier.options = options }
    fun cancel() { classifier.reset(); handler.removeCallbacksAndMessages(null) }
}
