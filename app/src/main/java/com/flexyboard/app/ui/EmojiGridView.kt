package com.flexyboard.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import com.flexyboard.app.extensions.EmojiEntry

/** A list of recycled rows with ordinary accessible buttons as its cells. */
@SuppressLint("ViewConstructor")
internal class EmojiGridView(
    context: Context,
    private val cellSize: Int,
    private val bind: (Button, EmojiEntry) -> Unit
) : ListView(context) {
    private var columns = 1
    private var entries = emptyList<EmojiEntry>()
    private val rows = object : BaseAdapter() {
        override fun getCount() = (entries.size + columns - 1) / columns
        override fun getItem(position: Int) = position * columns
        override fun getItemId(position: Int) = position.toLong()
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? LinearLayout ?: LinearLayout(context).apply {
                layoutParams = LayoutParams(-1, cellSize)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            while (row.childCount < columns) {
                val button = Button(context).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }
                row.addView(button, LinearLayout.LayoutParams(0, -1, 1f))
            }
            val first = getItem(position)
            for (index in 0 until row.childCount) {
                val button = row.getChildAt(index) as Button
                val entry = entries.getOrNull(first + index).takeIf { index < columns }
                button.visibility = when {
                    index >= columns -> GONE
                    entry == null -> INVISIBLE
                    else -> VISIBLE
                }
                if (entry != null) bind(button, entry)
            }
            return row
        }
    }

    init {
        divider = null
        dividerHeight = 0
        itemsCanFocus = true
        setSelector(ColorDrawable(Color.TRANSPARENT))
        adapter = rows
    }

    fun show(values: List<EmojiEntry>, scrollToTop: Boolean) {
        if (entries != values) {
            entries = values
            rows.notifyDataSetChanged()
        }
        if (scrollToTop) setSelection(0)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val count = (w / cellSize).coerceAtLeast(1)
        if (count != columns) {
            columns = count
            rows.notifyDataSetChanged()
        }
    }
}
