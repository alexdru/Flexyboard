package com.flexyboard.app.extensions

import android.text.InputType
import com.flexyboard.app.engine.FieldPolicy

internal data class ExtensionContext(val inputType: Int, val policy: FieldPolicy) {
    private val kind get() = inputType and InputType.TYPE_MASK_CLASS
    val editing get() = kind != InputType.TYPE_NULL
    val numbers get() = kind in setOf(InputType.TYPE_CLASS_TEXT, InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE)
    val emoji get() = !policy.privateField && kind == InputType.TYPE_CLASS_TEXT &&
        policy.textType !in setOf(1, 2, 3, 7) && policy.punctuation != 1
    val clipboard get() = editing && policy.textType != 1
    val savedText get() = !policy.privateField && kind == InputType.TYPE_CLASS_TEXT
    val collectClips get() = savedText && policy.punctuation != 1
}

internal object ExtensionRegistry {
    fun pages(settings: ExtensionSettings, field: ExtensionContext?): List<ExtensionPageId> =
        settings.order.filter {
            it in settings.enabled && when (it) {
                ExtensionPageId.PREDICTIONS -> field?.policy?.showCandidates != false
                ExtensionPageId.EDITING -> settings.editing.isNotEmpty() && field?.editing != false
                ExtensionPageId.NUMBERS -> field?.numbers != false
                ExtensionPageId.QUICK -> true
                ExtensionPageId.EMOJI -> field?.emoji != false
                ExtensionPageId.CLIPBOARD, ExtensionPageId.SNIPPETS -> field?.savedText != false
            }
        }.ifEmpty {
            listOfNotNull(ExtensionPageId.PREDICTIONS.takeIf { field?.policy?.showCandidates != false })
        }
}

internal class ExtensionBarController {
    var pages: List<ExtensionPageId> = emptyList()
        private set
    var current: ExtensionPageId? = null
        private set
    private var wrap = false

    fun configure(settings: ExtensionSettings, field: ExtensionContext?, reset: Boolean = false) {
        pages = ExtensionRegistry.pages(settings, field)
        wrap = settings.wrap
        val initial = settings.lastPage.takeIf { settings.remember } ?: settings.defaultPage
        current = listOf(current.takeUnless { reset }, initial, settings.defaultPage, pages.firstOrNull())
            .firstOrNull { it in pages }
    }

    fun neighbor(direction: Int): ExtensionPageId? {
        if (pages.size < 2) return null
        val index = pages.indexOf(current) + direction
        return if (wrap) pages[Math.floorMod(index, pages.size)] else pages.getOrNull(index)
    }

    fun select(page: ExtensionPageId): Boolean {
        if (page == current || page !in pages) return false
        current = page
        return true
    }
}

internal class PageGesture(private val slop: Float) {
    enum class State { TAP, SWIPE, CANCELLED }

    private var startX = 0f
    private var startY = 0f
    var state = State.CANCELLED
        private set

    fun down(x: Float, y: Float) {
        startX = x
        startY = y
        state = State.TAP
    }

    fun move(x: Float, y: Float): Float {
        val dx = x - startX
        val dy = y - startY
        if (state == State.TAP && maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) > slop) {
            state = if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) State.SWIPE else State.CANCELLED
        }
        return dx
    }

    fun cancel() { state = State.CANCELLED }
}
