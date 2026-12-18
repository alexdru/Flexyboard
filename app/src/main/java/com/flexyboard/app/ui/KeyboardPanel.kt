package com.flexyboard.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.flexyboard.app.engine.KeyboardAppearance
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeProvider
import com.flexyboard.app.R
import com.flexyboard.app.engine.KeyShape
import com.flexyboard.app.engine.KeyboardDestination
import com.flexyboard.app.engine.destination
import com.flexyboard.app.engine.opensEmoji
import com.flexyboard.app.input.AndroidTouchInput
import com.flexyboard.app.input.Gesture
import com.flexyboard.app.input.GestureType
import com.flexyboard.app.input.InputRouter
import com.flexyboard.app.input.SecondaryPopup
import java.util.Locale
import com.flexyboard.app.ui.theme.AppearanceColors
import com.flexyboard.app.ui.theme.AppearanceTokens

/** Draw native geometry directly. No layout-derived character dispatch or coordinate snapping. */
class KeyboardPanel(context: Context, private val router: InputRouter,
    private val keys: () -> List<KeyShape>, private val resized: (Float, Float) -> Unit,
    private val editorOwner: () -> Any?, private val locale: () -> Locale,
    private val capitalization: () -> Int) : View(context) {
    private val input = AndroidTouchInput(context, router)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyBounds = RectF()
    private var popup: SecondaryPopup? = null

    private sealed interface Control {
        data class Key(val key: KeyShape) : Control
        data class Symbol(val popup: SecondaryPopup, val index: Int) : Control
    }
    private var baselineFromCenter = 0f
    private var baselineFromTop = 0f
    private val keyIcons = (0..29).mapNotNull { type ->
        val resource = keyIcon(type)
        if (resource == 0) null else context.getDrawable(resource)?.mutate()?.let { type to it }
    }.toMap()
    private var appearance = KeyboardAppearance()
    private var colors = AppearanceTokens.fallback(false)
    internal var engineError = context.getString(R.string.engine_error)
    var feedbackAllowed = true
        private set
    var hover: KeyShape? = null
        set(value) { field = value; invalidate() }
    var available = true
        set(value) {
            if (field == value) return
            field = value
            keysChanged()
        }
    private val accessibility = VirtualControls(this, {
        if (available && router.trackpad?.active != true) editorOwner() else null
    }, ::virtualKeys, activate = { control ->
        when (control) {
            is Control.Key -> router.activateKey(control.key)
            is Control.Symbol -> selectSecondary(control.popup, control.index)
        }
    }, longActivate = { control ->
        (control as? Control.Key)?.key?.let { key ->
            if (key.type == 2 || key.type == 22) router.activateCapsLock(key)
            else router.openSecondary(key)
        } == true
    }, canLongActivate = { control ->
        (control as? Control.Key)?.key?.let {
            it.type == 2 || it.type == 22 || router.secondaryOptions(it).isNotEmpty()
        } == true
    })
    private val accessibilityManager = context.getSystemService(AccessibilityManager::class.java)
    private val exploration = AccessibilityManager.TouchExplorationStateChangeListener {
        cancelInput()
        accessibility.clearExploration()
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = context.getString(R.string.app_name)
        setBackgroundColor(colors.panel)
        updateTypeface()
        router.onSecondaryHold = ::openPopup
        router.onSecondaryGesture = ::handlePopupGesture
        router.onCancelSecondary = ::closePopup
    }
    internal fun applyAppearance(value: AppearanceColors, style: KeyboardAppearance) {
        if (value == colors && style == appearance) return
        val typographyChanged = style.font != appearance.font || style.weight != appearance.weight
        appearance = style
        if (typographyChanged) updateTypeface()
        colors = value
        setBackgroundColor(value.panel)
        invalidate()
    }

    private fun updateTypeface() {
        paint.typeface = Typeface.create(Typeface.create(appearance.font.family, Typeface.NORMAL), appearance.weight.weight, false)
        paint.textSize = 100f
        val metrics = paint.fontMetrics
        baselineFromCenter = -(metrics.ascent + metrics.descent) / 200f
        baselineFromTop = -metrics.ascent / 100f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cancelInput()
        router.width = w.toFloat(); router.height = h.toFloat()
        resized(w.toFloat(), h.toFloat())
        accessibility.changed()
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!available) {
            paint.color = colors.onSurface
            paint.textAlign = Paint.Align.LEFT
            paint.textSize = scaledSp(15f)
            canvas.drawText(engineError, 8f, height / 2f, paint)
            return
        }
        val density = resources.displayMetrics.density
        val radius = appearance.radiusDp * density
        val labelSize = scaledSp(appearance.labelSp.toFloat())
        val hintSize = scaledSp(appearance.secondarySp.toFloat())
        val emojiEnabled = router.emojiAvailable()
        for (key in keys()) {
            val left = key.x - key.width / 2
            val top = key.y - key.height / 2
            val inset = minOf(appearance.insetDp * density, key.width / 5, key.height / 5)
            val pressed = appearance.highlight && hover?.id == key.id && hover?.keyboard == key.keyboard
            val modifier = key.type in accentTypes || key.opensEmoji
            val enter = key.type == 3
            val filled = appearance.keyBackgrounds || pressed || enter
            keyBounds.set(left + inset, top + inset, left + key.width - inset, top + key.height - inset)
            if (filled) {
                paint.color = when {
                    pressed || enter -> colors.accent
                    modifier -> colors.accentContainer
                    else -> colors.key
                }
                canvas.drawRoundRect(keyBounds, radius, radius, paint)
            }
            val foreground = when {
                key.opensEmoji && !emojiEnabled -> colors.muted
                pressed || enter -> colors.onAccent
                filled && modifier -> colors.onAccentContainer
                else -> colors.onSurface
            }
            val icon = keyIcons[key.type]
            if (key.type == 5 && appearance.spaceLanguage) {
                val language = locale()
                val primary = keyboardLanguageName(language)
                paint.color = foreground
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = minOf(scaledSp(13f), keyBounds.height() * .48f)
                val availableWidth = keyBounds.width() - 6 * density
                val label = if (paint.measureText(primary) <= availableWidth) primary
                    else if (language.language == "ru") "RU" else "EN"
                canvas.drawText(label, key.x, key.y + baselineFromCenter * paint.textSize, paint)
            } else if (icon != null) {
                val half = (minOf(22 * density, keyBounds.width() * .64f, keyBounds.height() * .60f) / 2).toInt()
                icon.setTint(foreground)
                icon.setBounds(key.x.toInt() - half, key.y.toInt() - half, key.x.toInt() + half, key.y.toInt() + half)
                icon.draw(canvas)
            } else {
                val label = when (key.destination) {
                    KeyboardDestination.LETTERS -> if (locale().language == "ru") "АБВ" else "ABC"
                    KeyboardDestination.NUMBERS -> if (key.keyboard == 3) "123" else "?123"
                    KeyboardDestination.SYMBOLS -> "=\\<"
                    null -> key.labels.firstOrNull().orEmpty()
                }
                paint.color = foreground
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = minOf(labelSize, key.height * .44f, keyBounds.width() * .72f)
                val available = keyBounds.width() - 2 * density
                val measured = paint.measureText(label)
                if (available > 0 && measured > available) paint.textSize *= available / measured
                canvas.drawText(label, key.x, key.y + baselineFromCenter * paint.textSize, paint)
            }
            val hint = if (appearance.secondary) router.visualHint(key) else null
            if (hint != null) {
                paint.color = foreground
                paint.textAlign = Paint.Align.RIGHT
                paint.textSize = minOf(hintSize, keyBounds.height() * .20f, keyBounds.width() * .42f)
                canvas.drawText(hint, keyBounds.right - 2 * density, keyBounds.top + baselineFromTop * paint.textSize, paint)
            }
        }
        drawPopup(canvas, density)
    }

    private fun drawPopup(canvas: Canvas, density: Float) {
        val current = popup ?: return
        val radius = 8 * density
        paint.color = colors.surface
        canvas.drawRoundRect(current.left, current.top, current.right, current.bottom, radius, radius, paint)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = minOf(scaledSp(18f), (current.bottom - current.top) * .55f, current.cellWidth * .65f)
        for ((index, glyph) in current.symbols.withIndex()) {
            val left = current.left + index * current.cellWidth
            val selected = index == current.selected
            if (selected) {
                paint.color = colors.accent
                val inset = density
                canvas.drawRoundRect(left + inset, current.top + inset, left + current.cellWidth - inset,
                    current.bottom - inset, radius, radius, paint)
            }
            paint.color = if (selected) colors.onAccent else colors.onSurface
            canvas.drawText(glyph, left + current.cellWidth / 2,
                (current.top + current.bottom) / 2 + baselineFromCenter * paint.textSize, paint)
        }
    }

    private fun openPopup(key: KeyShape): Boolean {
        val owner = editorOwner() ?: return false
        if (!available || width <= 0 || height <= 0 || keys().none { it == key }) return false
        val options = router.secondaryOptions(key)
        if (options.isEmpty()) return false
        popup = SecondaryPopup(key, owner, options, width.toFloat(), height.toFloat(), resources.displayMetrics.density)
        keysChanged()
        return true
    }

    private fun closePopup(): Boolean {
        if (popup == null) return false
        popup = null
        hover = null
        accessibility.changed()
        return true
    }

    private fun selectSecondary(current: SecondaryPopup, index: Int?): Boolean {
        if (popup !== current) return false
        closePopup()
        return if (index != null && editorOwner() === current.owner && available) {
            router.insertSecondary(current.symbols[index])
        } else false
    }

    private fun handlePopupGesture(gesture: Gesture): Boolean {
        val current = popup ?: return false
        when (gesture.type) {
            GestureType.MOVE -> {
                current.selected = current.hit(checkNotNull(gesture.end).point)
                invalidate()
            }
            GestureType.UP -> selectSecondary(current, current.hit(gesture.start.point))
            GestureType.DOWN -> closePopup()
            else -> Unit
        }
        // The popup owns the original hold stream, including release outside its bounds.
        return true
    }

    private fun scaledSp(value: Float) = android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics
    )

    private companion object {
        val accentTypes = setOf(2, 3, 6, 8, 12, 15, 22, 23, 24, 25)
    }

    // Clickable children are virtual. A canvas click would duplicate raw MotionEvent dispatch.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!available) return true
        feedbackAllowed = event.actionMasked != MotionEvent.ACTION_CANCEL
        return try { input.onTouch(event) } finally { feedbackAllowed = true }
    }
    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider = accessibility

    override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (popup != null) info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS)
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
        if (action == android.view.accessibility.AccessibilityNodeInfo.ACTION_DISMISS && closePopup()) return true
        return super.performAccessibilityAction(action, arguments)
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        accessibility.hover(event) || super.dispatchHoverEvent(event)

    fun keysChanged() {
        val current = popup
        if (current != null && keys().none { it == current.key }) {
            closePopup()
            input.cancel()
        }
        invalidate()
        accessibility.changed()
    }

    fun resetAccessibilityOwner() {
        if (closePopup()) input.cancel()
        accessibility.reset()
    }

    private fun virtualKeys(): List<VirtualControl<Control>> {
        val language = locale()
        popup?.let { current ->
            return current.symbols.mapIndexed { index, glyph ->
                val left = current.left + index * current.cellWidth
                val bounds = android.graphics.Rect()
                RectF(left, current.top, left + current.cellWidth, current.bottom).roundOut(bounds)
                VirtualControl(Control.Symbol(current, index), glyph, bounds, language, index == current.selected)
            }
        }
        // The spoken language follows the active native keyboard, independent of system UI locale.
        fun label(english: Int, russian: Int) =
            context.getString(if (language.language == "ru") russian else english)
        val caps = capitalization()
        return keys().mapNotNull { key ->
            if (key.opensEmoji && !router.emojiAvailable()) return@mapNotNull null
            // Remaining optional native panels have no host implementation.
            if (key.type in setOf(7, 13, 19, 20) && !key.opensEmoji) return@mapNotNull null
            val label = when (key.type) {
                2, 22, 23 -> label(R.string.access_shift, R.string.access_shift_ru)
                3 -> label(R.string.access_enter, R.string.access_enter_ru)
                5 -> label(R.string.access_space, R.string.access_space_ru)
                6 -> label(R.string.access_delete, R.string.access_delete_ru)
                8 -> label(R.string.access_more_symbols, R.string.access_more_symbols_ru)
                12 -> label(R.string.access_letters, R.string.access_letters_ru)
                13, 20 -> label(R.string.access_emoji, R.string.access_emoji_ru)
                15 -> if (key.keyboard == 3) label(R.string.access_numbers, R.string.access_numbers_ru)
                    else label(R.string.access_symbols, R.string.access_symbols_ru)
                24, 25 -> label(R.string.access_language, R.string.access_language_ru)
                29 -> label(R.string.access_hide, R.string.access_hide_ru)
                else -> key.labels.firstOrNull().orEmpty()
            }
            if (label.isBlank() || key.width <= 0 || key.height <= 0) return@mapNotNull null
            val bounds = android.graphics.Rect()
            RectF(key.x - key.width / 2, key.y - key.height / 2,
                key.x + key.width / 2, key.y + key.height / 2).roundOut(bounds)
            val shift = key.type in com.flexyboard.app.input.TouchClassifier.SHIFT_TYPES
            val state = if (shift) when (caps) {
                1 -> label(R.string.access_shift_on, R.string.access_shift_on_ru)
                2 -> label(R.string.access_caps_lock, R.string.access_caps_lock_ru)
                else -> null
            } else if (key.type == 5) keyboardLanguageName(language) else null
            VirtualControl(Control.Key(key), label, bounds, language, shift && state != null, state)
        }
    }

    fun configure(settings: com.flexyboard.app.engine.KeyboardSettings) {
        cancelInput()
        router.settings = settings
        input.configure(com.flexyboard.app.input.GestureOptions(
            dragHoldEnabled = com.flexyboard.app.diagnostics.InputDiagnostics.dragHold(settings.dragHold)))
    }
    fun cancelInput() { closePopup(); router.trackpad?.cancel(); input.cancel(); hover = null }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        accessibilityManager.addTouchExplorationStateChangeListener(exploration)
        accessibility.changed()
    }

    override fun onDetachedFromWindow() {
        accessibilityManager.removeTouchExplorationStateChangeListener(exploration)
        cancelInput()
        accessibility.detach()
        super.onDetachedFromWindow()
    }
}
