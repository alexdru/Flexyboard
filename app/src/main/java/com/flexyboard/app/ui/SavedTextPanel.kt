package com.flexyboard.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.flexyboard.app.R
import com.flexyboard.app.extensions.ClipHistory
import com.flexyboard.app.extensions.MAX_PINNED_CLIPS
import com.flexyboard.app.extensions.Snippet
import com.flexyboard.app.extensions.savedTextPreview
import com.flexyboard.app.ui.theme.AppearanceColors

@SuppressLint("ViewConstructor")
internal class SavedTextPanel(
    context: Context,
    private val colors: AppearanceColors,
    private val clipboard: Boolean,
    private val close: () -> Unit,
    private val feedback: () -> Unit,
    private val insert: (String) -> Unit,
    private val paste: () -> Unit,
    private val edit: ((ClipHistory) -> ClipHistory) -> Unit
) : LinearLayout(context) {
    private class Entry(val id: String, val label: String, val text: String, val pinned: Boolean)

    private var history = ClipHistory()
    private var snippets: List<Snippet> = emptyList()
    private var query = ""
    private var searching = false
    private var russian = false
    private var pinned = false
    private var confirm: Int? = null
    private val title = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(colors.onSurface)
    }
    private val header = LinearLayout(context)
    private val actions = LinearLayout(context)
    private val keys = LinearLayout(context).apply { orientation = VERTICAL }
    private val list = ListView(context)
    private val adapter = Entries()

    init {
        orientation = VERTICAL
        setBackgroundColor(colors.panel)
        addView(header, LayoutParams(-1, dp(44)))
        addView(actions, LayoutParams(-1, dp(44)))
        addView(title, LayoutParams(-1, 0, 1f))
        addView(list, LayoutParams(-1, 0, 1f))
        addView(keys, LayoutParams(-1, -2))
        list.adapter = adapter
        list.emptyView = title
        list.divider = null
        render()
    }

    fun update(history: ClipHistory, snippets: List<Snippet>) {
        this.history = history
        this.snippets = snippets
        if (confirm == null) render()
    }

    private fun render() {
        header.removeAllViews()
        header.addView(button("ABC", R.string.emoji_back_to_keyboard) { close() }, LayoutParams(dp(54), -1))
        header.addView(button(query.ifEmpty { label(R.string.saved_text_search) }, R.string.saved_text_search, searching) {
            feedback()
            searching = !searching
            if (!searching) query = ""
            render()
        }, LayoutParams(0, -1, 1f))
        if (searching) header.addView(button("⌫", R.string.emoji_search_erase) { erase() }, LayoutParams(dp(48), -1))
        actions.removeAllViews()
        actions.visibility = if (clipboard && !searching) VISIBLE else GONE
        if (actions.visibility == VISIBLE) {
            val confirmation = confirm
            if (confirmation != null) {
                actions.addView(button(label(R.string.saved_text_cancel)) { confirm = null; render() }, weighted())
                actions.addView(button(label(confirmation)) {
                    edit { it.copy(clips = if (confirmation == R.string.clip_clear_all) emptyList()
                        else it.clips.filter { clip -> clip.pinned }) }
                    confirm = null
                    render()
                }, weighted())
            } else {
                actions.addView(button(label(if (pinned) R.string.clip_pinned else R.string.clip_recent),
                    selected = pinned) { pinned = !pinned; feedback(); render() }, weighted())
                actions.addView(button(label(R.string.paste), R.string.clip_system_paste) { paste() }, weighted())
                if (history.clips.isNotEmpty())
                    actions.addView(button(label(if (pinned) R.string.clip_clear_all else R.string.clip_clear_recent)) {
                        confirm = if (pinned) R.string.clip_clear_all else R.string.clip_clear_recent
                        render()
                    }, weighted())
            }
        }
        renderKeys()
        showResults()
    }

    private fun renderKeys() {
        keys.removeAllViews()
        if (!searching) return
        val rows = if (russian) listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбюёъ")
            else listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        for (letters in rows) {
            val row = LinearLayout(context)
            for (letter in letters) row.addView(button(letter.toString()) { append(letter.toString()) }, weighted())
            keys.addView(row, LayoutParams(-1, dp(28)))
        }
        keys.addView(LinearLayout(context).apply {
            addView(button(if (russian) "RU → EN" else "EN → RU", R.string.toolbar_language) {
                russian = !russian; feedback(); renderKeys()
            }, weighted())
            addView(button("␣", R.string.emoji_search_space) { append(" ") }, weighted())
            addView(button("✓", R.string.emoji_search_done) { keys.removeAllViews(); feedback() }, weighted())
        }, LayoutParams(-1, dp(32)))
    }

    fun handleSearchKey(code: Int, event: KeyEvent): Boolean {
        if (!searching || !isShown) return false
        when (code) {
            KeyEvent.KEYCODE_DEL -> erase()
            KeyEvent.KEYCODE_ENTER -> keys.removeAllViews()
            else -> if (event.unicodeChar > 0 && !Character.isISOControl(event.unicodeChar))
                append(String(Character.toChars(event.unicodeChar)))
        }
        return true
    }

    private fun append(text: String) {
        if (query.length + text.length <= 64) {
            query += text
            updateQuery()
        }
    }

    private fun erase() {
        if (query.isNotEmpty()) {
            query = query.substring(0, query.offsetByCodePoints(query.length, -1))
            updateQuery()
        }
    }

    private fun updateQuery() {
        feedback()
        (header.getChildAt(1) as Button).text = query.ifEmpty { label(R.string.saved_text_search) }
        showResults()
        list.setSelection(0)
    }

    private fun showResults() {
        adapter.rows = if (clipboard) history.clips.asSequence()
            .filter { if (searching) true else it.pinned == pinned }
            .filter { it.text.contains(query, ignoreCase = true) }
            .map { Entry(it.id, savedTextPreview(it.text), it.text, it.pinned) }.toList()
        else snippets.asSequence().filter {
            it.title.contains(query, true) || it.text.contains(query, true)
        }.map { Entry(it.id, it.title, it.text, it.favorite) }.toList()
        title.text = label(when {
            clipboard && !history.enabled -> R.string.clip_off
            query.isNotEmpty() -> R.string.saved_text_no_results
            else -> R.string.clip_empty
        })
        adapter.notifyDataSetChanged()
    }

    private inner class Entries : BaseAdapter() {
        var rows: List<Entry> = emptyList()
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val entry = getItem(position)
            val row = (convertView as? LinearLayout ?: LinearLayout(context)).apply {
                removeAllViews()
                minimumHeight = dp(48)
            }
            row.addView(button(entry.label.ifBlank { savedTextPreview(entry.text.trimStart()) }, R.string.paste) {
                if (isShown) insert(entry.id)
            }, weighted())
            if (clipboard) {
                row.addView(button(if (entry.pinned) "★" else "☆",
                    if (entry.pinned) R.string.clip_unpin else R.string.clip_pin, entry.pinned) {
                    if (isShown) edit { it.togglePin(entry.id) }
                }.apply {
                    isEnabled = entry.pinned || history.clips.count { it.pinned } < MAX_PINNED_CLIPS
                }, LayoutParams(dp(48), -1))
                row.addView(button("×", R.string.saved_text_delete) {
                    if (isShown) edit { it.copy(clips = it.clips.filterNot { clip -> clip.id == entry.id }) }
                }, LayoutParams(dp(48), -1))
            }
            return row
        }
    }

    private fun button(text: String, description: Int = 0, selected: Boolean = false, action: () -> Unit) =
        Button(context).apply {
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(4), 0, dp(4), 0)
            setTextColor(if (selected) colors.onAccent else colors.onSurface)
            backgroundTintList = android.content.res.ColorStateList.valueOf(if (selected) colors.accent else colors.surface)
            this.text = text
            textSize = 12f
            isSelected = selected
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            if (description != 0 && description != R.string.paste) contentDescription = label(description)
            setOnClickListener { if (isShown) action() }
        }

    private fun weighted() = LayoutParams(0, -1, 1f)
    private fun label(id: Int) = context.getString(id)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
