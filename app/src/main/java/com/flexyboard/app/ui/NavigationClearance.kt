package com.flexyboard.app.ui

data class EdgeSpace(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

/** Insets and bounds are physical window pixels. Never sum overlapping system areas. */
object NavigationClearance {
    fun panelHeight(requested: Int, available: Int, occupied: Int): Int =
        (available.toLong() - occupied).coerceIn(0L, requested.coerceAtLeast(0).toLong()).toInt()

    fun calculate(windowWidth: Int, windowHeight: Int, left: Int, top: Int,
        width: Int, height: Int, navigation: EdgeSpace, tappable: EdgeSpace): EdgeSpace {
        return calculate(windowWidth, windowHeight, left, top, width, height,
            maxOf(navigation.left, tappable.left), maxOf(navigation.right, tappable.right),
            maxOf(navigation.bottom, tappable.bottom))
    }

    fun calculate(windowWidth: Int, windowHeight: Int, left: Int, top: Int, width: Int, height: Int,
        insetLeft: Int, insetRight: Int, insetBottom: Int): EdgeSpace = EdgeSpace(
        (insetLeft - left).coerceIn(0, width.coerceAtLeast(0)), 0,
        (left + width - (windowWidth - insetRight)).coerceIn(0, width.coerceAtLeast(0)),
        (top + height - (windowHeight - insetBottom)).coerceIn(0, height.coerceAtLeast(0)),
    )
}
