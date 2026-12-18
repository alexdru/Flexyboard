package com.flexyboard.app.extensions

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.flexyboard.app.R
import com.flexyboard.app.editor.EditorLease
import com.flexyboard.app.ui.theme.AppearanceColors
import kotlin.math.abs

internal data class ExtensionControl(
    val label: String,
    val text: String = "",
    val icon: Int = 0,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val accessibilityActions: Map<Int, Pair<String, (EditorLease?) -> Unit>> = emptyMap(),
    val language: Boolean = false,
    val perform: (EditorLease?) -> Unit = {}
)

/** This view owns every stream whose DOWN lands on a page. */
internal class ExtensionBarView(
    context: Context,
    private val controller: ExtensionBarController,
    private val owner: () -> EditorLease?,
    private val controls: (ExtensionPageId) -> List<ExtensionControl>,
    private val onPage: (ExtensionPageId) -> Unit,
    private val preview: Boolean = false,
    private val onLanguageMotion: (MotionEvent) -> Unit = {}
) : FrameLayout(context) {
    private val row = LinearLayout(context).apply { layoutDirection = LAYOUT_DIRECTION_LTR }
    private val gesture = PageGesture(ViewConfiguration.get(context).scaledTouchSlop.toFloat())
    private var selectedButton: View? = null
    private var languageButton: Button? = null
    private var lease: EditorLease? = null
    private var palette: AppearanceColors? = null
    private var labels = context
    private var page: ExtensionPageId? = null
    private var predictions: com.flexyboard.app.ui.SuggestionStrip? = null
    private val predictionPage get() = predictions?.takeIf { page == ExtensionPageId.PREDICTIONS }

    fun installPredictions(view: com.flexyboard.app.ui.SuggestionStrip) {
        predictions = view
        view.visibility = GONE
        addView(view, LayoutParams(-1, -1))
    }

    init {
        addView(row, LayoutParams(-1, -1))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun render(context: Context, colors: AppearanceColors) {
        labels = context
        palette = colors
        setBackgroundColor(colors.panel)
        rebuild()
    }

    fun cancelGesture() {
        gesture.cancel()
        predictions?.cancelTouch()
        selectedButton?.isPressed = false
        selectedButton = null
        lease = null
        if (row.translationX != 0f) {
            row.animate().cancel()
            row.translationX = 0f
        }
    }

    fun updateLanguage(text: String, enabled: Boolean) {
        languageButton?.let {
            it.text = text
            it.isEnabled = enabled
            palette?.let { colors -> it.setTextColor(if (enabled) colors.onSurface else colors.muted) }
        }
    }

    private fun rebuild() {
        val colors = palette ?: return
        val current = controller.current
        page = current
        languageButton = null
        row.removeAllViews()
        val showsPredictions = predictionPage != null
        predictions?.visibility = if (showsPredictions) VISIBLE else GONE
        row.visibility = if (showsPredictions) GONE else VISIBLE
        if (current != null) {
            accessibilityPaneTitle = labels.getString(current.label)
            controls(current).forEach { control ->
                val button = Button(labels).apply {
                    isAllCaps = false
                    setPadding(0, 0, 0, 0)
                    minimumWidth = 0
                    minimumHeight = 0
                    text = if (control.icon != 0 && control.text.isEmpty()) control.label else control.text
                    textSize = if (control.text.length > 3) 12f else 17f
                    contentDescription = control.label
                    setTextColor(when {
                        control.icon != 0 && control.text.isEmpty() -> Color.TRANSPARENT
                        control.enabled -> colors.onSurface
                        else -> colors.muted
                    })
                    isSelected = control.selected
                    isEnabled = control.enabled
                    isFocusable = !preview
                    if (control.icon != 0) {
                        val icon = labels.getDrawable(control.icon)?.mutate()
                        val size = dp(21)
                        icon?.setBounds(0, 0, size, size)
                        icon?.setTint(if (!control.enabled) colors.muted else if (control.selected) colors.accent else colors.onSurface)
                        // A single centered drawable avoids font-metric dependent vertical alignment.
                        val layer = android.graphics.drawable.LayerDrawable(arrayOf(icon!!)).apply {
                            setLayerSize(0, size, size)
                            setLayerGravity(0, Gravity.CENTER)
                        }
                        background = ripple(colors, layer)
                    } else {
                        background = ripple(colors, null)
                    }
                    fun invoke(action: (EditorLease?) -> Unit): Boolean {
                        if (!isShown || !isAttachedToWindow || controller.current != current || preview || !isEnabled) return false
                        val currentLease = lease ?: owner() ?: return false
                        if (!currentLease.matches(owner())) return false
                        action(currentLease)
                        return true
                    }
                    setOnClickListener { invoke(control.perform) }
                    if (control.accessibilityActions.isNotEmpty()) {
                        accessibilityDelegate = object : AccessibilityDelegate() {
                            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                                super.onInitializeAccessibilityNodeInfo(host, info)
                                control.accessibilityActions.forEach { (id, action) ->
                                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(id, action.first))
                                }
                            }

                            override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean =
                                control.accessibilityActions[action]?.let { invoke(it.second) }
                                    ?: super.performAccessibilityAction(host, action, args)
                        }
                    }
                }
                if (control.language) languageButton = button
                row.addView(button, LinearLayout.LayoutParams(0, -1, 1f))
            }
        }
        invalidate()
    }

    private fun ripple(colors: AppearanceColors, content: android.graphics.drawable.Drawable?) =
        RippleDrawable(ColorStateList.valueOf(colors.onSurface and 0xffffff or 0x24000000),
            content, ColorDrawable(Color.WHITE))

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelGesture()
                lease = owner()
                gesture.down(event.x, event.y)
                predictionPage?.onTouchEvent(event)
                selectedButton = buttonAt(event.x, event.y)?.takeIf { it.isEnabled && lease != null }
                selectedButton?.isPressed = true
                if (selectedButton != null && selectedButton === languageButton) onLanguageMotion(event)
            }
            MotionEvent.ACTION_MOVE -> {
                if (selectedButton != null && selectedButton === languageButton) onLanguageMotion(event)
                val dx = gesture.move(event.x, event.y)
                if (gesture.state != PageGesture.State.TAP) {
                    selectedButton?.isPressed = false
                    predictionPage?.cancelTouch()
                }
                if (gesture.state == PageGesture.State.SWIPE) {
                    val neighbor = controller.neighbor(if (dx < 0) 1 else -1)
                    row.translationX = if (neighbor == null) dx * .12f else dx.coerceIn(-width.toFloat(), width.toFloat())
                }
            }
            MotionEvent.ACTION_UP -> {
                if (selectedButton != null && selectedButton === languageButton) onLanguageMotion(event)
                val dx = gesture.move(event.x, event.y)
                if (preview || lease?.matches(owner()) == true) {
                    when (gesture.state) {
                        PageGesture.State.SWIPE -> if (abs(dx) >= minOf(dp(36).toFloat(), width * .18f)) {
                            navigate(if (dx < 0) 1 else -1)
                        }
                        PageGesture.State.TAP -> {
                            val strip = predictionPage
                            if (strip != null) strip.onTouchEvent(event)
                            else selectedButton?.takeIf { it === buttonAt(event.x, event.y) }?.performClick()
                        }
                        PageGesture.State.CANCELLED -> Unit
                    }
                }
                selectedButton?.isPressed = false
                selectedButton = null
                lease = null
                gesture.cancel()
                predictions?.cancelTouch()
                if (row.translationX != 0f) row.animate().translationX(0f).setDuration(150).start()
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                if (selectedButton != null && selectedButton === languageButton) onLanguageMotion(event)
                cancelGesture()
            }
        }
        return true
    }

    private fun buttonAt(x: Float, y: Float): View? {
        if (row.visibility != VISIBLE || y < 0 || y >= row.height - row.paddingBottom) return null
        for (index in 0 until row.childCount) {
            val child = row.getChildAt(index)
            if (x >= child.left && x < child.right) return child
        }
        return null
    }

    private fun navigate(direction: Int): Boolean {
        if (!isShown || !preview && owner() == null) return false
        val next = controller.neighbor(direction) ?: return false
        if (!controller.select(next)) return false
        onPage(next)
        if (page != next) rebuild()
        row.translationX = (width - abs(row.translationX)).coerceAtLeast(0f) * direction
        row.animate().translationX(0f).setDuration(150).start()
        sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isScrollable = controller.pages.size > 1
        if (controller.neighbor(1) != null) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (controller.neighbor(-1) != null) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> navigate(1)
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> navigate(-1)
        else -> super.performAccessibilityAction(action, arguments)
    }

    private fun dp(value: Int): Int = dp(value.toFloat()).toInt()
    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
