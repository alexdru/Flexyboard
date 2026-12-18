package com.flexyboard.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.flexyboard.app.R
import com.flexyboard.app.extensions.EmojiCatalog
import com.flexyboard.app.extensions.EmojiCategory
import com.flexyboard.app.extensions.EmojiEntry
import com.flexyboard.app.extensions.ExtensionSettings
import com.flexyboard.app.ui.theme.AppearanceColors
import com.flexyboard.app.ui.theme.AppearanceTokens
import java.util.Locale

/** Search owns its own keys and never binds an editor or creates an InputConnection. */
@SuppressLint("ViewConstructor")
internal class EmojiPanel(
    context: Context,
    private val onBack: () -> Unit,
    private val onDelete: () -> Unit,
    private val onFeedback: () -> Unit,
    private val onFavorite: (String) -> Unit,
    private val onEmoji: (String) -> Unit
) : LinearLayout(context) {
    private var labels = context
    private var colors = AppearanceTokens.fallback(false)
    private var options = ExtensionSettings()
    private var catalog: EmojiCatalog? = null
    private var loadFailed = false
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphs = mutableMapOf<String, Boolean>()
    private var locale: Locale = context.resources.configuration.locales[0]
    private var category = EmojiCategory.SMILEYS.ordinal
    private var query = ""
    private var russianKeys = false
    private var searching = false
    private val variants = LinearLayout(context).apply {
        orientation = VERTICAL
        visibility = GONE
    }
    private var restoreSearchKeys = false
    private val header = LinearLayout(context)
    private val categories = LinearLayout(context)
    private val categoryScroller = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(categories)
    }
    private val message = TextView(context).apply { gravity = Gravity.CENTER }
    private val grid = EmojiGridView(context, dp(45), ::bindCell)
    private val input = LinearLayout(context).apply { orientation = VERTICAL }

    private fun bindCell(button: Button, entry: EmojiEntry) {
        styleButton(button, entry.glyph, entry.name(locale), false, 24f)
        button.accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                    android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK,
                    labels.getString(R.string.emoji_choose_variant)))
            }
        }
        button.setOnClickListener { if (button.isShown) onEmoji(entry.glyph) }
        button.setOnLongClickListener { showOptions(entry); true }
    }

    init {
        orientation = VERTICAL
        layoutDirection = LAYOUT_DIRECTION_LTR
        addView(header, LayoutParams(-1, dp(42)))
        addView(categoryScroller, LayoutParams(-1, dp(38)))
        addView(message, LayoutParams(-1, 0, 1f))
        addView(grid, LayoutParams(-1, 0, 1f))
        addView(input, LayoutParams(-1, -2))
        addView(variants, LayoutParams(-1, 0, 1f))
    }

    fun prepare(settings: ExtensionSettings, value: EmojiCatalog?, failed: Boolean = false) {
        options = settings
        catalog = value
        loadFailed = failed
        render()
    }

    fun updateSettings(settings: ExtensionSettings) {
        if (options == settings) return
        val historyTabs = options.history != settings.history
        options = settings
        if (variants.visibility != VISIBLE) {
            if (historyTabs) render() else results(scrollToTop = false)
        }
    }

    fun reset() {
        header.visibility = VISIBLE
        variants.visibility = GONE
        variants.removeAllViews()
        searching = false
        query = ""
        category = EmojiCategory.SMILEYS.ordinal
        grid.show(emptyList(), scrollToTop = true)
    }

    fun updateLabels(context: Context) {
        labels = context
        locale = context.resources.configuration.locales[0]
    }

    fun applyColors(value: AppearanceColors) {
        colors = value
        setBackgroundColor(value.panel)
        if (visibility == VISIBLE && variants.visibility != VISIBLE) render()
    }

    private fun render() {
        input.visibility = if (searching) VISIBLE else GONE
        layoutHeader()
        renderCategories()
        if (searching) renderKeys() else input.removeAllViews()
        results()
    }

    private fun layoutHeader() {
        header.removeAllViews()
        header.addView(control("ABC", R.string.emoji_back_to_keyboard) { onBack() }, LayoutParams(dp(54), -1))
        val label = when {
            !searching -> labels.getString(R.string.emoji_search)
            query.isEmpty() -> labels.getString(R.string.emoji_search)
            else -> query
        }
        header.addView(control(label, R.string.emoji_search, searching, description = label) {
            onFeedback()
            searching = !searching
            query = ""
            render()
        }, LayoutParams(0, -1, 1f))
        header.addView(control("⌫", if (searching && input.visibility == VISIBLE) R.string.emoji_search_erase else R.string.emoji_delete) {
            if (searching && input.visibility == VISIBLE) eraseQuery() else onDelete()
        }, LayoutParams(dp(54), -1))
    }

    private fun renderCategories() {
        categoryScroller.visibility = if (searching) GONE else VISIBLE
        if (searching) return
        categories.removeAllViews()
        fun tab(id: Int, icon: String, label: Int) {
            categories.addView(control(icon, label, category == id, size = 21f) {
                if (id == category) return@control
                category = id
                onFeedback()
                renderCategories()
                results()
            }, LayoutParams(dp(46), -1))
        }
        if (options.history) tab(RECENTS, "◷", R.string.emoji_recent)
        tab(FAVORITES, "★", R.string.emoji_favorites)
        EmojiCategory.entries.forEach { tab(it.ordinal, it.symbol, it.label) }
    }

    private fun renderKeys() {
        input.removeAllViews()
        val rows = if (russianKeys) listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбюёъ")
        else listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        rows.forEach { chars ->
            val row = LinearLayout(labels)
            input.addView(row, LayoutParams(-1, dp(32)))
            chars.forEach { letter ->
                row.addView(control(letter.toString(), description = letter.toString()) { appendQuery(letter.toString()) },
                    LayoutParams(0, -1, 1f))
            }
        }
        val row = LinearLayout(labels)
        input.addView(row, LayoutParams(-1, dp(36)))
        row.addView(control(if (russianKeys) "RU → EN" else "EN → RU", R.string.toolbar_language) {
            russianKeys = !russianKeys
            onFeedback()
            renderKeys()
        }, LayoutParams(dp(76), -1))
        row.addView(control("␣", R.string.emoji_search_space) { appendQuery(" ") }, LayoutParams(0, -1, 1f))
        row.addView(control("✓", R.string.emoji_search_done) {
            onFeedback()
            finishSearchInput()
        }, LayoutParams(dp(54), -1))
    }

    fun handleSearchKey(code: Int, event: KeyEvent): Boolean {
        if (!searching) return false
        if (variants.visibility == VISIBLE) return true
        when (code) {
            KeyEvent.KEYCODE_DEL -> eraseQuery()
            KeyEvent.KEYCODE_ENTER -> finishSearchInput()
            else -> {
                val point = event.unicodeChar
                if (point > 0 && !Character.isISOControl(point)) appendQuery(String(Character.toChars(point)))
            }
        }
        return true
    }

    private fun finishSearchInput() {
        input.visibility = GONE
        layoutHeader()
    }

    fun backWithinPanel(): Boolean {
        if (variants.visibility == VISIBLE) {
            dismissVariants()
            return true
        }
        if (!searching) return false
        searching = false
        query = ""
        render()
        return true
    }

    private fun appendQuery(text: String) {
        if (query.length + text.length <= 64) {
            query += text
            inputChanged()
        }
    }

    private fun eraseQuery() {
        if (query.isEmpty()) return
        query = query.substring(0, query.offsetByCodePoints(query.length, -1))
        inputChanged()
    }

    private fun inputChanged() {
        onFeedback()
        val title = query.ifEmpty { labels.getString(R.string.emoji_search) }
        (header.getChildAt(1) as? Button)?.apply {
            text = title
            contentDescription = title
        }
        results()
    }

    private fun results(scrollToTop: Boolean = true) {
        val current = catalog
        val results = if (current == null) emptyList() else when {
            searching && query.isNotBlank() -> current.search(query)
            category == RECENTS -> options.recents.mapNotNull(current.byGlyph::get)
            category == FAVORITES -> options.favorites.mapNotNull(current.byGlyph::get)
            else -> current.categories[EmojiCategory.entries[category]].orEmpty()
        }
        val shown = results.map { entry ->
            val preferred = if (category < 0 && !searching) entry else current?.preferred(entry, options.tone) ?: entry
            preferred.takeIf { hasGlyph(it.glyph) } ?: entry
        }.filter { hasGlyph(it.glyph) }.distinctBy { it.glyph }
        grid.show(shown, scrollToTop)
        grid.visibility = if (shown.isEmpty()) GONE else VISIBLE
        message.visibility = if (shown.isEmpty()) VISIBLE else GONE
        if (shown.isEmpty()) {
            message.setTextColor(colors.muted)
            message.text = labels.getString(when {
                loadFailed -> R.string.emoji_load_error
                current == null -> R.string.emoji_loading
                searching -> R.string.emoji_no_results
                else -> R.string.emoji_empty
            })
        }
    }

    private fun hasGlyph(glyph: String) = glyphs.getOrPut(glyph) { glyphPaint.hasGlyph(glyph) }

    private fun showOptions(entry: EmojiEntry) {
        if (!isShown || variants.visibility == VISIBLE) return
        val choices = catalog?.variants(entry)?.filter { hasGlyph(it.glyph) }.orEmpty()
        onFeedback()
        restoreSearchKeys = input.visibility == VISIBLE
        header.visibility = GONE
        categoryScroller.visibility = GONE
        grid.visibility = GONE
        message.visibility = GONE
        input.visibility = GONE
        variants.visibility = VISIBLE
        val commands = LinearLayout(labels)
        variants.addView(commands, LayoutParams(-1, dp(48)))
        commands.addView(control("←", R.string.emoji_close_variants) {
            onFeedback()
            dismissVariants()
        }, LayoutParams(dp(54), -1))
        val favoriteLabel = if (entry.glyph in options.favorites) R.string.emoji_remove_favorite else R.string.emoji_add_favorite
        commands.addView(control(labels.getString(favoriteLabel), favoriteLabel) {
            dismissVariants()
            onFavorite(entry.glyph)
        }, LayoutParams(0, -1, 1f))
        if (choices.size > 1) {
            val variantGrid = EmojiGridView(labels, dp(44)) { button, variant ->
                styleButton(button, variant.glyph, variant.name(locale), false, 24f)
                button.setOnClickListener {
                    dismissVariants()
                    onEmoji(variant.glyph)
                }
            }
            variantGrid.show(choices, scrollToTop = true)
            variants.addView(variantGrid, LayoutParams(-1, 0, 1f))
        }
    }

    private fun dismissVariants() {
        header.visibility = VISIBLE
        variants.visibility = GONE
        variants.removeAllViews()
        input.visibility = if (searching && restoreSearchKeys) VISIBLE else GONE
        layoutHeader()
        renderCategories()
        results(scrollToTop = false)
    }

    private fun control(
        text: String, label: Int = 0, selected: Boolean = false, size: Float = 16f,
        description: String = if (label == 0) text else labels.getString(label),
        action: () -> Unit
    ) = Button(labels).apply {
        styleButton(this, text, description, selected, size)
        setOnClickListener { action() }
    }

    private fun styleButton(button: Button, title: String, description: String, selected: Boolean, size: Float) =
        button.apply {
            text = title
            contentDescription = description
            textSize = size
            gravity = Gravity.CENTER
            isAllCaps = false
            isFocusable = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
            isSelected = selected
            minWidth = 0
            minHeight = 0
            minimumWidth = 0
            minimumHeight = 0
            setPadding(0, 0, 0, 0)
            setTextColor(if (selected) colors.onAccent else colors.onSurface)
            background = RippleDrawable(
                ColorStateList.valueOf(colors.onSurface and 0xffffff or 0x24000000),
                if (selected) ColorDrawable(colors.accent) else null,
                ColorDrawable(Color.WHITE)
            )
        }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val RECENTS = -2
        const val FAVORITES = -1
    }
}
