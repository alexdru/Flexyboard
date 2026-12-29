package com.flexyboard.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import com.flexyboard.app.engine.Candidate
import com.flexyboard.app.engine.CandidateChannel
import com.flexyboard.app.engine.Point
import com.flexyboard.app.engine.PressPosition
import com.flexyboard.app.ui.theme.AppearanceColors
import com.flexyboard.app.ui.theme.AppearanceTokens
import java.io.PrintWriter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** A single visual row. The native channels retain distinct indices, candidates and press geometry. */
class SuggestionStrip(
    context: Context,
    private val correctionSelected: (Int) -> Unit,
    private val candidateSelected: (Candidate, PressPosition) -> Unit,
    private val owner: () -> Any?,
    private val locale: () -> Locale,
    private val pageSwipe: Boolean = false
) : View(context) {
    private data class Word(val channel: Int, val index: Int, val text: String, val candidate: Candidate? = null)
    private data class Cell(val word: Word, val start: Float, val end: Float, val label: String)
    private data class Entry(val generation: Long, val word: Word, val press: PressPosition)
    private data class Touch(
        val owner: Any, val generation: Long, val word: Word?, val point: Point, val time: Long, val offset: Float
    )

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val highlight = RectF()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var colors = AppearanceTokens.fallback(false)
    private var generation = 0L
    private var suggestionType = CLEAR
    private var corrections = emptyList<String>()
    private val candidates = mutableMapOf<CandidateChannel, List<Candidate>>()
    private var selected = 0
    private var cells = emptyList<Cell>()
    private var offset = 0f
    private var touch: Touch? = null
    private var dragged = false
    private val contentEnd get() = cells.lastOrNull()?.end ?: 0f
    private val hasOverflow get() = pageSwipe && contentEnd > width
    private val candidateWidth get() = if (hasOverflow)
        (width - 48 * resources.displayMetrics.density).coerceAtLeast(0f) else width.toFloat()
    private val maxOffset get() = (contentEnd - candidateWidth).coerceAtLeast(0f)
    private val more = Word(-1, -1, context.getString(com.flexyboard.app.R.string.extension_more_candidates))

    internal fun cancelTouch() { touch = null }

    private fun advanceCandidates(): Boolean {
        if (!hasOverflow) return false
        if (offset >= maxOffset) return scrollRow(0f)
        val next = cells.firstOrNull { it.start > offset && it.end > offset + candidateWidth }?.start
        return scrollRow(next ?: maxOffset)
    }

    private val accessibility = VirtualControls(this, owner, ::virtualWords, activate = { entry ->
        entry.generation == generation && choose(entry.word, entry.press)
    })

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }

    internal fun applyColors(value: AppearanceColors) {
        if (value == colors) return
        colors = value
        invalidate()
    }

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = accessibility

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        if (!accessibility.hover(event)) return super.dispatchHoverEvent(event)
        touch = null
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (pageSwipe) return
        info.isScrollable = maxOffset > 0
        if (offset < maxOffset) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (offset > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (pageSwipe) return super.performAccessibilityAction(action, arguments)
        val direction = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1
            else -> return super.performAccessibilityAction(action, arguments)
        }
        return scrollRow(offset + direction * width * .78f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        touch = null
        updateCandidates()
    }

    override fun onDetachedFromWindow() {
        touch = null
        accessibility.detach()
        super.onDetachedFromWindow()
    }

    fun suggestions(words: List<String>, selected: Int, type: Int) {
        if (type == CLEAR) {
            clear()
            return
        }
        val replaceContext = (suggestionType != type && suggestionType != CLEAR) ||
            (type != PUNCTUATION && !candidates[CandidateChannel.NEXT_WORD].isNullOrEmpty())
        if (type == PUNCTUATION) candidates.remove(CandidateChannel.CURRENT_WORD)
        else candidates.remove(CandidateChannel.NEXT_WORD)
        suggestionType = type
        corrections = words
        this.selected = selected
        updateCandidates(replaceContext)
    }

    fun selected(index: Int) {
        if (selected == index) return
        selected = index
        updateCandidates()
    }

    fun predictions(channel: CandidateChannel, words: List<Candidate>) {
        val other = if (channel == CandidateChannel.CURRENT_WORD) CandidateChannel.NEXT_WORD
            else CandidateChannel.CURRENT_WORD
        val replaceContext = words.isNotEmpty() && !candidates[other].isNullOrEmpty()
        if (words.isNotEmpty()) {
            candidates.remove(other)
            if ((channel == CandidateChannel.NEXT_WORD && suggestionType != PUNCTUATION) ||
                (channel == CandidateChannel.CURRENT_WORD && suggestionType == PUNCTUATION)) {
                corrections = emptyList()
                suggestionType = CLEAR
            }
        }
        candidates[channel] = words
        updateCandidates(replaceContext)
    }

    fun combinedCandidates(words: List<Candidate>) {
        corrections = emptyList()
        suggestionType = CLEAR
        candidates.clear()
        candidates[CandidateChannel.CURRENT_WORD] = words
        updateCandidates(resetScroll = true)
    }

    fun clear() {
        corrections = emptyList()
        candidates.clear()
        selected = 0
        suggestionType = CLEAR
        updateCandidates(resetScroll = true)
    }

    fun resetAccessibilityOwner() {
        generation++
        accessibility.reset()
        touch = null
    }

    private fun updateCandidates(resetScroll: Boolean = false) {
        generation++
        if (resetScroll) offset = 0f
        rebuild()
    }

    private fun rebuild() {
        val current = candidates[CandidateChannel.CURRENT_WORD].orEmpty()
        val next = candidates[CandidateChannel.NEXT_WORD].orEmpty()
        val words = buildList {
            for (slot in 0 until maxOf(corrections.size, current.size, next.size)) {
                corrections.getOrNull(slot)?.let { add(Word(0, slot, it)) }
                current.getOrNull(slot)?.let { add(Word(1, it.nativeIndex, it.text, it)) }
                next.getOrNull(slot)?.let { add(Word(2, it.nativeIndex, it.text, it)) }
            }
        }.filter { it.text.isNotBlank() }
        val density = resources.displayMetrics.density
        val minCell = 48f * density
        val maxCell = maxOf(minCell, minOf(168f * density, width * .62f))
        val side = 11f * density
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 15f, resources.displayMetrics)
            .coerceAtMost(height * .57f)
        var start = 0f
        cells = words.map { word ->
            paint.isFakeBoldText = isSelected(word)
            val size = (paint.measureText(word.text) + 2 * side).coerceIn(minCell, maxCell)
            val label = TextUtils.ellipsize(word.text, paint, size - 2 * side, TextUtils.TruncateAt.END).toString()
            Cell(word, start, start + size, label).also { start = it.end }
        }
        offset = offset.coerceAtMost(maxOffset)
        postInvalidateOnAnimation()
        accessibility.changed()
    }

    private fun isSelected(word: Word) = if (word.channel == 0) word.index == selected
        else corrections.isEmpty() && word.channel == 1 && word.candidate?.type == 2

    private fun choose(word: Word, press: PressPosition): Boolean {
        if (owner() == null) return false
        if (word == more) return advanceCandidates()
        val candidate = word.candidate
        if (candidate == null) correctionSelected(word.index) else candidateSelected(candidate, press)
        return true
    }

    private fun press(cell: Cell, start: Point, end: Point, duration: Long): PressPosition =
        PressPosition(start, end, duration, Point((cell.start + cell.end) / 2 - offset, height / 2f),
            cell.end - cell.start, height.toFloat())

    private fun virtualWords(): List<VirtualControl<Entry>> = buildList {
        val language = locale()
        for (cell in cells) {
            val left = (cell.start - offset).coerceAtLeast(0f)
            val right = (cell.end - offset).coerceAtMost(candidateWidth)
            if (right <= left) continue
            val center = Point((left + right) / 2, height / 2f)
            val bounds = Rect(left.roundToInt(), 0, right.roundToInt(), height)
            add(VirtualControl(Entry(generation, cell.word, press(cell, center, center, 0)), cell.word.text, bounds,
                language, isSelected(cell.word)))
        }
        if (hasOverflow) {
            val center = Point((candidateWidth + width) / 2f, height / 2f)
            add(VirtualControl(Entry(generation, more, PressPosition(center, center, 0)),
                more.text, Rect(candidateWidth.roundToInt(), 0, width, height), language))
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(colors.panel)
        val baseline = height / 2f - (paint.ascent() + paint.descent()) / 2
        val inset = 3 * resources.displayMetrics.density
        val saved = canvas.save()
        canvas.clipRect(0f, 0f, candidateWidth, height.toFloat())
        for (cell in cells) {
            val left = cell.start - offset
            val right = cell.end - offset
            if (right <= 0 || left >= candidateWidth) continue
            val active = isSelected(cell.word)
            if (active) {
                highlight.set(left + inset, inset, right - inset, height - inset)
                paint.color = colors.accentContainer
                canvas.drawRoundRect(highlight, inset * 4, inset * 4, paint)
            }
            paint.color = if (active) colors.onAccentContainer else colors.muted
            paint.isFakeBoldText = active
            canvas.drawText(cell.label, (left + right) / 2, baseline, paint)
        }
        canvas.restoreToCount(saved)
        if (hasOverflow) {
            paint.color = colors.onSurface
            paint.isFakeBoldText = false
            canvas.drawText(if (offset >= maxOffset) "↺" else "›", (candidateWidth + width) / 2f, baseline, paint)
        }
    }

    private fun cellAt(x: Float): Cell? = when {
        x < 0 || x >= width -> null
        x >= candidateWidth -> Cell(more, candidateWidth + offset, width + offset, "")
        else -> cells.firstOrNull { x + offset >= it.start && x + offset < it.end }
    }

    private fun scrollRow(value: Float): Boolean {
        val next = value.coerceIn(0f, maxOffset)
        if (next == offset) return false
        offset = next
        invalidate()
        accessibility.changed()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touch = owner()?.let { Touch(it, generation, cellAt(event.x)?.word, Point(event.x, event.y), event.eventTime, offset) }
                dragged = false
            }
            MotionEvent.ACTION_MOVE -> {
                val down = touch ?: return true
                if (owner() !== down.owner) { touch = null; return true }
                val dx = event.x - down.point.x
                if (abs(dx) >= slop) dragged = true
                if (dragged && !pageSwipe) scrollRow(down.offset - dx)
            }
            MotionEvent.ACTION_UP -> {
                val down = touch
                touch = null
                val cell = cellAt(event.x)
                if (down != null && !dragged && event.y >= 0 && event.y < height &&
                    owner() === down.owner && down.generation == generation && cell != null && cell.word == down.word
                ) {
                    choose(cell.word, press(cell, down.point, Point(event.x, event.y), event.eventTime - down.time))
                    performClick()
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> touch = null
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    private companion object {
        const val PUNCTUATION = 1
        const val CLEAR = 2
    }

    /** Numeric geometry only, for the debug fixture tapping the real channel and index. */
    fun describeCells(out: PrintWriter) {
        cells.filter { it.end > offset && it.start < offset + candidateWidth }.forEach {
            val x = (maxOf(it.start - offset, 0f) + minOf(it.end - offset, candidateWidth)) / 2f
            out.println("SuggestionCell channel=${it.word.channel} index=${it.word.index} center=$x,${height / 2f}")
        }
    }
}
