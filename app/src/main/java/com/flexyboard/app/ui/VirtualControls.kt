package com.flexyboard.app.ui

import android.graphics.Rect
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.LocaleSpan
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.widget.Button
import java.util.Locale

internal data class VirtualControl<T>(
    val value: T,
    val label: String,
    val bounds: Rect,
    val locale: Locale,
    val selected: Boolean = false,
    val stateDescription: String? = null,
)

/** One virtual tree per canvas. Old IDs never address a replacement layout or editor. */
internal class VirtualControls<T>(
    private val host: View,
    private val owner: () -> Any?,
    private val controls: () -> List<VirtualControl<T>>,
    private val activate: (T) -> Boolean,
    private val longActivate: ((T) -> Boolean)? = null,
    private val canLongActivate: (T) -> Boolean = { false },
) : AccessibilityNodeProvider() {
    private val manager = host.context.getSystemService(AccessibilityManager::class.java)
    private val windows = host.context.getSystemService(WindowManager::class.java)
    private val screen = IntArray(2)
    private var snapshotOwner: Any? = null
    private var snapshot = emptyList<VirtualControl<T>>()
    private var firstId = 1
    private var focused = View.NO_ID
    private var hovered = View.NO_ID
    private var dirty = true
    private var posted = false
    private val publish = Runnable {
        posted = false
        if (manager.isEnabled) refresh()
    }

    fun changed() {
        dirty = true
        if (!posted && manager.isEnabled && host.isAttachedToWindow) {
            posted = host.post(publish)
        }
    }

    fun reset() {
        replace(null, emptyList())
        changed()
    }

    fun detach() {
        host.removeCallbacks(publish)
        posted = false
        replace(null, emptyList())
        dirty = true
    }

    private fun refresh() {
        val currentOwner = owner().takeIf { host.isShown && host.windowVisibility == View.VISIBLE }
        if (!dirty && currentOwner === snapshotOwner) return
        dirty = false
        val next = if (currentOwner == null) emptyList() else controls()
        if (currentOwner !== snapshotOwner || next != snapshot) replace(currentOwner, next)
    }

    private fun replace(currentOwner: Any?, next: List<VirtualControl<T>>) {
        if (snapshotOwner === currentOwner && snapshot == next) return
        clearExploration()
        firstId += snapshot.size
        snapshotOwner = currentOwner
        snapshot = next
        if (!manager.isEnabled) return
        val event = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED).apply {
            contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE
            setSource(host)
        }
        dispatch(event)
    }

    fun clearExploration() {
        val oldFocus = focused
        val oldHover = hovered
        focused = View.NO_ID
        hovered = View.NO_ID
        send(oldFocus, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
        send(oldHover, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
    }

    private fun visibleBounds(control: VirtualControl<T>): Rect? {
        val visible = Rect()
        if (!host.getLocalVisibleRect(visible) || !visible.intersect(control.bounds)) return null
        host.getLocationOnScreen(screen)
        visible.offset(screen[0], screen[1])
        if (!visible.intersect(windows.maximumWindowMetrics.bounds)) return null
        visible.offset(-screen[0], -screen[1])
        return visible
    }

    override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
        refresh()
        if (virtualViewId == HOST_VIEW_ID) return AccessibilityNodeInfo(host).apply {
            host.onInitializeAccessibilityNodeInfo(this)
            snapshot.forEachIndexed { index, control ->
                if (visibleBounds(control) != null) addChild(host, firstId + index)
            }
        }
        val control = snapshot.getOrNull(virtualViewId - firstId) ?: return null
        val bounds = visibleBounds(control) ?: return null
        return AccessibilityNodeInfo().apply {
            setSource(host, virtualViewId)
            setParent(host)
            packageName = host.context.packageName
            className = Button::class.java.name
            text = localizedLabel(control)
            stateDescription = control.stateDescription
            isEnabled = host.isEnabled
            isVisibleToUser = true
            isFocusable = true
            isClickable = true
            isSelected = control.selected
            isAccessibilityFocused = virtualViewId == focused
            @Suppress("DEPRECATION") // Older accessibility clients can still read parent-relative bounds.
            setBoundsInParent(bounds)
            bounds.offset(screen[0], screen[1])
            setBoundsInScreen(bounds)
            addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            if (canLongActivate(control.value)) {
                isLongClickable = true
                addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK)
            }
            addAction(if (isAccessibilityFocused) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS
                else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
        }
    }

    override fun findFocus(focus: Int): AccessibilityNodeInfo? =
        if (focus == AccessibilityNodeInfo.FOCUS_ACCESSIBILITY && focused != View.NO_ID) {
            createAccessibilityNodeInfo(focused)
        } else null

    override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
        if (virtualViewId == HOST_VIEW_ID) return host.performAccessibilityAction(action, arguments)
        refresh()
        val control = snapshot.getOrNull(virtualViewId - firstId) ?: return false
        if (!host.isEnabled || visibleBounds(control) == null) return false
        return when (action) {
            AccessibilityNodeInfo.ACTION_CLICK -> {
                val clicked = event(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
                if (!activate(control.value)) false else {
                    dispatch(clicked)
                    true
                }
            }
            AccessibilityNodeInfo.ACTION_LONG_CLICK -> {
                if (!canLongActivate(control.value)) return false
                val clicked = event(virtualViewId, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED)
                if (longActivate?.invoke(control.value) != true) false else {
                    dispatch(clicked)
                    true
                }
            }
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                if (!manager.isEnabled || focused == virtualViewId) return false
                val old = focused
                focused = virtualViewId
                send(old, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                send(focused, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                true
            }
            AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                if (focused != virtualViewId) return false
                focused = View.NO_ID
                send(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                true
            }
            else -> false
        }
    }

    fun hover(event: MotionEvent): Boolean {
        if (!manager.isTouchExplorationEnabled) return false
        refresh()
        val index = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) -1 else {
            snapshot.indexOfFirst { visibleBounds(it)?.contains(event.x.toInt(), event.y.toInt()) == true }
        }
        val target = if (index < 0) View.NO_ID else firstId + index
        if (hovered != target) {
            val old = hovered
            hovered = target
            send(target, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
            send(old, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
        }
        return true
    }

    private fun localizedLabel(control: VirtualControl<T>) = SpannableString(control.label).apply {
        setSpan(LocaleSpan(control.locale), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun event(id: Int, type: Int): AccessibilityEvent? {
        if (!manager.isEnabled) return null
        val control = snapshot.getOrNull(id - firstId) ?: return null
        return AccessibilityEvent(type).apply {
            className = Button::class.java.name
            isEnabled = host.isEnabled
            if (type != AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED &&
                type != AccessibilityEvent.TYPE_VIEW_HOVER_EXIT) text.add(localizedLabel(control))
            setSource(host, id)
        }
    }

    private fun send(id: Int, type: Int) = dispatch(event(id, type))

    private fun dispatch(event: AccessibilityEvent?) {
        if (event == null || !manager.isEnabled) return
        event.packageName = host.context.packageName
        host.parent?.requestSendAccessibilityEvent(host, event)
    }
}
