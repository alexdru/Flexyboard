package com.flexyboard.app.ui

import android.content.Context
import android.graphics.Insets
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.io.PrintWriter
import com.flexyboard.app.ui.theme.AppearanceColors
import com.flexyboard.app.ui.theme.AppearanceTokens
import com.flexyboard.app.ui.theme.isShortLandscape

/** Owns navigation clearance, outside the native panel coordinate system. */
class ImeSurface(context: Context, private val enforceNavigationContrast: (Boolean) -> Unit) : LinearLayout(context) {
    private var colors = AppearanceTokens.fallback(false)
    private var isDark = false
    private var trackpadTitle = context.getString(com.flexyboard.app.R.string.trackpad_title)
    private var trackpadSelect = context.getString(com.flexyboard.app.R.string.trackpad_select_all)

    internal fun updateLabels(context: Context) {
        trackpadTitle = context.getString(com.flexyboard.app.R.string.trackpad_title)
        trackpadSelect = context.getString(com.flexyboard.app.R.string.trackpad_select_all)
    }
    private var canvasPanel: KeyboardPanel? = null
    private var panelHost: FrameLayout? = null
    private var extensionMenu: FrameLayout? = null
    internal fun panelPoint(point: com.flexyboard.app.engine.Point): com.flexyboard.app.engine.Point {
        val host = panelHost ?: return point
        val keyboard = canvasPanel ?: return point
        return com.flexyboard.app.engine.Point(point.x + host.left + keyboard.left, point.y + host.top + keyboard.top)
    }

    internal fun setKeyboardPadding(pixels: Int) {
        val keyboard = canvasPanel ?: return
        val params = keyboard.layoutParams as FrameLayout.LayoutParams
        if (params.leftMargin == pixels && params.rightMargin == pixels) return
        keyboard.cancelInput()
        params.leftMargin = pixels
        params.rightMargin = pixels
        keyboard.layoutParams = params
    }

    internal fun installPanel(keyboard: KeyboardPanel, emoji: EmojiPanel, height: Int) {
        canvasPanel = keyboard
        val host = FrameLayout(context).apply {
            addView(keyboard, FrameLayout.LayoutParams(-1, -1))
            addView(emoji, FrameLayout.LayoutParams(-1, -1))
            emoji.visibility = View.GONE
        }
        panelHost = host
        addView(host, LayoutParams(-1, height))
    }

    internal fun showExtensionMenu(content: View, width: Int, height: Int) {
        val host = panelHost ?: return
        closeExtensionMenu()
        canvasPanel?.apply {
            cancelInput()
            visibility = INVISIBLE
            resetAccessibilityOwner()
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val overlay = FrameLayout(context)
        overlay.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        overlay.setBackgroundColor(colors.panel)
        overlay.setOnClickListener { closeExtensionMenu() }
        overlay.addView(content, FrameLayout.LayoutParams(
            minOf(width, host.width), minOf(height, host.height), android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
        ))
        extensionMenu = overlay
        host.addView(overlay, FrameLayout.LayoutParams(-1, -1))
    }

    internal fun closeExtensionMenu(): Boolean {
        val menu = extensionMenu ?: return false
        extensionMenu = null
        panelHost?.removeView(menu)
        canvasPanel?.apply {
            visibility = VISIBLE
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            keysChanged()
        }
        return true
    }

    internal fun setEmojiMode(normalHeight: Int, extraHeight: Int) {
        canvasPanel?.let { keyboard ->
            val canvasHeight = if (extraHeight == 0) -1 else keyboard.height
            if (keyboard.layoutParams.height != canvasHeight) {
                keyboard.layoutParams = keyboard.layoutParams.apply { height = canvasHeight }
            }
        }
        setPanelHeight(normalHeight + extraHeight)
    }

    internal fun setPanelHeight(height: Int) {
        val host = panelHost ?: return
        if (host.layoutParams.height != height) host.layoutParams = host.layoutParams.apply { this.height = height }
    }

    init { orientation = VERTICAL; setBackgroundColor(colors.panel) }

    internal fun applyColors(value: AppearanceColors, dark: Boolean) {
        if (colors != value) {
            colors = value
            setBackgroundColor(colors.panel)
        }
        isDark = dark
        updateNavigationBars()
    }

    private fun updateNavigationBars() {
        val lightNavigation = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        windowInsetsController?.setSystemBarsAppearance(if (isDark) 0 else lightNavigation, lightNavigation)
    }
    private val trackpadPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val selectRect = android.graphics.RectF()
    private val locationInWindow = IntArray(2)
    var trackpadPoint: com.flexyboard.app.engine.Point? = null
        set(value) { field = value; invalidate() }
    fun selectTarget(point: com.flexyboard.app.engine.Point): Boolean {
        val density = resources.displayMetrics.density
        trackpadPaint.textSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics)
        val half = trackpadPaint.measureText(trackpadSelect) / 2 + 16 * density
        selectRect.set(width / 2f - half, 16 * density, width / 2f + half,
            40 * density + trackpadPaint.descent() - trackpadPaint.ascent())
        val radius = 70 * density
        return selectRect.left < point.x + radius && selectRect.right > point.x - radius &&
            selectRect.top < point.y + radius && selectRect.bottom > point.y - radius
    }
    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        val point = trackpadPoint
        if (point == null) { super.dispatchDraw(canvas); return }
        val inside = selectTarget(point)
        trackpadPaint.color = if (inside) colors.accent else colors.muted
        canvas.drawRoundRect(selectRect, 8f, 8f, trackpadPaint)
        trackpadPaint.color = if (inside) colors.onAccent else colors.surface; trackpadPaint.textAlign = android.graphics.Paint.Align.CENTER
        canvas.drawText(trackpadSelect,
            width / 2f, selectRect.centerY() - (trackpadPaint.ascent() + trackpadPaint.descent()) / 2, trackpadPaint)
        trackpadPaint.color = colors.onSurface
        canvas.drawText(trackpadTitle, width / 2f, height / 2f, trackpadPaint)
        trackpadPaint.color = 0x66808080
        canvas.drawCircle(point.x, point.y, 70 * resources.displayMetrics.density, trackpadPaint)
    }
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val panel = panelHost ?: return
        if (panel.visibility == GONE) return
        var occupied = paddingTop + paddingBottom
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == GONE) continue
            val params = child.layoutParams as LayoutParams
            occupied += params.topMargin + params.bottomMargin
            if (child !== panel) occupied += child.measuredHeight
        }
        val params = panel.layoutParams
        val requested = params.height
        if (requested < 0) return
        val usableHeight = if (resources.configuration.isShortLandscape) {
            val editorSpace = (96 * resources.displayMetrics.density).toInt()
            minOf(measuredHeight, (resources.displayMetrics.heightPixels - editorSpace).coerceAtLeast(0))
        } else measuredHeight
        val fitted = NavigationClearance.panelHeight(requested, usableHeight, occupied)
        if (fitted == panel.measuredHeight) return
        // Let Android measure the real canvas; native geometry follows onSizeChanged.
        // Keep the requested height so a larger window restores it without coordinate scaling.
        params.height = fitted
        try { super.onMeasure(widthMeasureSpec, heightMeasureSpec) }
        finally { params.height = requested }
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestApplyInsets()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        // The input view fills its frame. These insets are dispatched after any parent offsets.
        // Reserve the IME navigation caption even while its visibility is changing on show.
        val clearance = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars() or
            WindowInsets.Type.tappableElement() or WindowInsets.Type.displayCutout() or WindowInsets.Type.captionBar())
        if (paddingLeft != clearance.left || paddingRight != clearance.right || paddingBottom != clearance.bottom) {
            canvasPanel?.cancelInput()
            setPadding(clearance.left, 0, clearance.right, clearance.bottom)
        }
        updateNavigationBars()
        val navigation = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
        val caption = insets.getInsetsIgnoringVisibility(WindowInsets.Type.captionBar())
        val gestures = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemGestures())
        // The IME caption and side back gestures identify the transparent gesture navigation area.
        // When Android reserves a button bar, allow its own contrast scrim.
        val hasBackGestures = gestures.left > navigation.left || gestures.right > navigation.right
        enforceNavigationContrast(navigation != Insets.NONE && caption.bottom == 0 && !hasBackGestures)
        return super.onApplyWindowInsets(insets)
    }
    internal fun setTouchableRegion(region: android.graphics.Region) {
        getLocationInWindow(locationInWindow)
        val (x, y) = locationInWindow
        region.set(x + paddingLeft, y, x + width - paddingRight, y + height - paddingBottom)
    }

    fun describe(out: PrintWriter) {
        val insets = rootWindowInsets
        out.println("Surface window=${rootView.width}x${rootView.height} density=${resources.displayMetrics.density}")
        for ((label, type) in listOf("nav" to WindowInsets.Type.navigationBars(),
            "gestures" to WindowInsets.Type.systemGestures(), "tappable" to WindowInsets.Type.tappableElement(),
            "caption" to WindowInsets.Type.captionBar())) {
            out.println("$label=${insets?.getInsets(type)}")
        }
        fun tree(view: android.view.View, depth: Int) {
            val xy = IntArray(2); view.getLocationInWindow(xy)
            out.println(" ".repeat(depth) + view.javaClass.simpleName +
                " @${xy[0]},${xy[1]} ${view.width}x${view.height} padding=${view.paddingLeft},${view.paddingTop},${view.paddingRight},${view.paddingBottom}")
            if (view is android.view.ViewGroup) for (i in 0 until view.childCount) tree(view.getChildAt(i), depth + 1)
        }
        tree(this, 0)
    }
}
