package com.flexyboard.app.ui

object NavigationClearance {
    fun panelHeight(requested: Int, available: Int, occupied: Int): Int =
        (available.toLong() - occupied).coerceIn(0L, requested.coerceAtLeast(0).toLong()).toInt()
}
