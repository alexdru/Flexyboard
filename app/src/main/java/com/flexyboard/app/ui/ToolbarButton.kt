package com.flexyboard.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.Button
import com.flexyboard.app.engine.ToolbarAction
import com.flexyboard.app.ui.theme.AppearanceColors

/** Standard button semantics with a centered icon and full-row touch bounds. */
internal class ToolbarButton(context: Context, private val action: ToolbarAction) : Button(context) {
    private val symbol = checkNotNull(context.getDrawable(action.icon())).mutate()
    private var rendered: BitmapDrawable? = null
    private var renderedColor = 0
    private var renderedSize = 0

    init {
        text = context.getString(action.label())
        tooltipText = text
        gravity = Gravity.CENTER
        isAllCaps = false
        minimumWidth = 0
        minimumHeight = 0
        stateListAnimator = null
        backgroundTintList = null
        elevation = 0f
        setPadding(0, 0, 0, 0)
        setTextColor(Color.TRANSPARENT)
        setSingleLine(true)
    }

    fun updateLabel(context: Context) {
        if (action != ToolbarAction.LANGUAGE) text = context.getString(action.label())
    }

    fun applyPalette(palette: AppearanceColors, compact: Boolean) {
        val size = ((if (compact) 20 else 24) * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        if (rendered != null && renderedColor == palette.onSurface && renderedSize == size) return
        renderedColor = palette.onSurface
        renderedSize = size
        // Paint the tint into the icon before adding the themed TextView background and ripple.
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        symbol.setBounds(0, 0, size, size)
        symbol.draw(canvas)
        canvas.drawColor(renderedColor, PorterDuff.Mode.SRC_IN)
        val icon = BitmapDrawable(resources, bitmap).also { it.alpha = if (isEnabled) 255 else 100 }
        rendered = icon
        val content = LayerDrawable(arrayOf(icon)).apply {
            setLayerSize(0, size, size)
            setLayerGravity(0, Gravity.CENTER)
        }
        background = RippleDrawable(ColorStateList.valueOf((renderedColor and 0xffffff) or 0x24000000),
            content, ColorDrawable(Color.WHITE))
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        rendered?.alpha = if (isEnabled) 255 else 100
    }
}
