package com.flexyboard.editorfixture

import android.app.UiAutomation
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Resolve real touch coordinates from the toolbar's accessible actions across both geometries. */
internal fun toolbarActionBounds(automation: UiAutomation, vararg labels: String): Rect =
    Rect().also(toolbarActionNode(automation, *labels)::getBoundsInScreen)

internal fun toolbarActionNode(automation: UiAutomation, vararg labels: String): AccessibilityNodeInfo {
    fun find(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && node.isEnabled && predicate(node)) return node
            return (0 until node.childCount).firstNotNullOfOrNull { visit(node.getChild(it)) }
        }
        return automation.windows.asSequence().filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .mapNotNull { visit(it.root) }.firstOrNull()
    }

    fun button() = find {
        it.className?.toString() == "android.widget.Button" &&
            (it.text?.toString() in labels || it.contentDescription?.toString() in labels)
    }

    button()?.let { return it }
    val predictions = find { it.paneTitle?.toString() in setOf("Predictions", "Предсказания") }
    if (predictions?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) == true) {
        automation.waitForIdle(200, 3_000)
    }
    return checkNotNull(button()) { "Missing IME toolbar action: ${labels.joinToString()}" }
}
