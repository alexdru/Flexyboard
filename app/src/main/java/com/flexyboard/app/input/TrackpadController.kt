package com.flexyboard.app.input

import com.flexyboard.app.engine.Point
import java.lang.ref.WeakReference
import kotlin.math.abs

/** Only numeric extracted bounds live here; neither editor text nor an InputConnection is retained. */
data class TrackpadBounds(val end: Int, val selectionStart: Int, val selectionEnd: Int,
    val complete: Boolean = true)
interface TrackpadEditor {
    fun owner(): Any? = this
    fun bounds(): TrackpadBounds?
    fun hasTextAfterCursor(): Boolean? = null
    fun arrow(right: Boolean)
    fun selectAll()
    fun selection(start: Int, end: Int)
}
interface TrackpadTimer {
    fun schedule(delay: Long, action: () -> Unit)
    fun cancel()
}

/**
 * k.d.p + v.b: HOLD on non-temporary Space, 10dp horizontal steps, 40dp edges,
 * 32ms edge repeat. Vertical travel only enters/exits the panel's Select All target.
 */
class TrackpadController(private val editor: TrackpadEditor, private val timer: TrackpadTimer,
    private val density: Float, private val changed: (Boolean, Point) -> Unit,
    private val selectTarget: (Point) -> Boolean = { false },
    private val feedback: () -> Unit = {}) {
    var active = false; private set
    private var generation = 0L
    private var anchor = Point(0f, 0f)
    private var point = anchor
    private var editorOwner: WeakReference<Any>? = null
    private var saved: TrackpadBounds? = null
    private var selecting = false
    private var repeating = false
    var width = 0f

    fun begin(point: Point): Boolean {
        if (active) return true
        cancel()
        active = true
        anchor = point
        this.point = point
        editorOwner = editor.owner()?.let { WeakReference(it) }
        changed(true, point)
        return true
    }
    private fun ownsEditor(owner: Long): Boolean {
        if (!active || generation != owner) return false
        val expected = editorOwner?.get() ?: return false
        if (editor.owner() === expected) return true
        // Consume the remainder of this touch, including UP, even after losing the editor.
        editorOwner = null
        saved = null
        return false
    }

    fun move(point: Point) {
        val owner = generation
        if (!ownsEditor(owner)) return
        this.point = point
        val inside = selectTarget(point)
        if (inside != selecting) {
            selecting = inside
            if (inside) {
                val bounds = editor.bounds()
                if (!ownsEditor(owner)) return
                saved = bounds
                // Do not replace a selection we cannot restore when the finger leaves the target.
                if (bounds != null) editor.selectAll()
            } else {
                val bounds = saved
                saved = null
                if (bounds != null) editor.selection(bounds.selectionStart, bounds.selectionEnd)
            }
        }
        if (!ownsEditor(owner)) return
        changed(true, point)
        if (!ownsEditor(owner)) return
        if (saved != null) { anchor = point; return }
        val direction = when {
            point.x < 40f * density -> -1
            point.x > width - 40f * density -> 1
            else -> 0
        }
        if (direction != 0) { repeatEdge(direction); return }
        timer.cancel(); repeating = false
        var dx = point.x - anchor.x
        val step = 10f * density
        while (abs(dx) >= step) {
            shift(dx > 0, owner)
            if (!ownsEditor(owner)) return
            anchor = Point(anchor.x + if (dx > 0) step else -step, anchor.y)
            dx = point.x - anchor.x
        }
    }
    private fun shift(right: Boolean, owner: Long) {
        if (!ownsEditor(owner)) return
        val bounds = editor.bounds() ?: return
        if (bounds.selectionStart == bounds.selectionEnd &&
            ((!right && bounds.selectionEnd == 0) ||
                (right && (if (bounds.complete) bounds.selectionEnd == bounds.end else editor.hasTextAfterCursor() != true)))) return
        // Android owns UTF-16 cursor movement, selection collapse and document boundaries.
        // A partial fragment is not the document end, and a DPAD step need not be one code unit.
        if (!ownsEditor(owner)) return
        editor.arrow(right)
        if (ownsEditor(owner)) feedback()
    }
    private fun repeatEdge(direction: Int) {
        if (repeating) return
        repeating = true
        val owner = generation
        timer.schedule(32) {
            if (ownsEditor(owner)) {
                repeating = false
                shift(direction > 0, owner)
                if (ownsEditor(owner)) repeatEdge(direction)
            }
        }
    }
    /** UP updates the selection target before hiding, as in the original manager. */
    fun end(point: Point): Boolean {
        if (!active) return false
        // Release does not process additional horizontal displacement.
        val owner = generation
        val inside = selectTarget(point)
        if (ownsEditor(owner)) {
            if (selecting && !inside) saved?.let { editor.selection(it.selectionStart, it.selectionEnd) }
            else if (inside && (!selecting || saved == null)) editor.selectAll()
        }
        if (owner == generation) cancel()
        return true
    }
    fun cancel() {
        generation++
        timer.cancel(); repeating = false
        val wasActive = active
        active = false; editorOwner = null; saved = null; selecting = false
        if (wasActive) changed(false, point)
    }
}
