package com.flexyboard.app.extensions

import com.flexyboard.app.R
import com.flexyboard.app.engine.ToolbarAction
import com.flexyboard.app.engine.ToolbarSettings
import org.json.JSONArray
import org.json.JSONObject

enum class ExtensionPageId(val id: String, val label: Int, val icon: Int) {
    PREDICTIONS("predictions", R.string.extension_predictions, R.drawable.ic_typing),
    EDITING("editing", R.string.extension_editing, R.drawable.ic_tool_select),
    NUMBERS("numbers", R.string.extension_numbers, R.drawable.ic_typing),
    QUICK("quick", R.string.extension_quick, R.drawable.ic_appearance),
    EMOJI("emoji", R.string.toolbar_emoji, R.drawable.ic_tool_emoji),
    CLIPBOARD("clipboard", R.string.extension_clipboard, R.drawable.ic_tool_paste),
    SNIPPETS("snippets", R.string.extension_snippets, R.drawable.ic_typing)
}

enum class EditingAction(val label: Int, val icon: Int = 0) {
    SELECT_ALL(R.string.select_all, R.drawable.ic_tool_select),
    COPY(R.string.copy, R.drawable.ic_tool_copy),
    CUT(R.string.cut, R.drawable.ic_tool_cut),
    PASTE(R.string.paste, R.drawable.ic_tool_paste),
    LEFT(R.string.extension_cursor_left),
    RIGHT(R.string.extension_cursor_right)
}

data class ExtensionSettings(
    val visible: Boolean = true,
    val compact: Boolean = true,
    val wrap: Boolean = false,
    val remember: Boolean = false,
    val pageFeedback: Boolean = true,
    val order: List<ExtensionPageId> = ExtensionPageId.entries.toList(),
    val enabled: Set<ExtensionPageId> = ExtensionPageId.entries.toSet(),
    val defaultPage: ExtensionPageId = ExtensionPageId.PREDICTIONS,
    val lastPage: ExtensionPageId? = null,
    val editing: List<EditingAction> = EditingAction.entries.toList(),
    val languageButton: Boolean = true,
    val zeroFirst: Boolean = false,
    val history: Boolean = true,
    val historySize: Int = 48,
    val recents: List<String> = emptyList(),
    val favorites: List<String> = emptyList(),
    val tone: Int = 0,
    val autoReturn: Boolean = false
) {
    val heightDp get() = if (compact) 48 else 52
    val digits get() = if (zeroFirst) "0123456789" else "1234567890"

    fun normalized() = copy(
        order = (order + ExtensionPageId.entries).distinct(),
        editing = editing.distinct(),
        historySize = historySize.coerceIn(12, 96),
        recents = recents.distinct().filter(::validSequence).take(historySize.coerceIn(12, 96)),
        favorites = favorites.distinct().filter(::validSequence).take(96),
        tone = tone.coerceIn(0, 5)
    )

    fun used(glyph: String) = if (history && validSequence(glyph))
        copy(recents = (listOf(glyph) + recents.filterNot { it == glyph }).take(historySize))
    else this

    fun favorite(glyph: String) = if (!validSequence(glyph)) this else copy(
        favorites = if (glyph in favorites) favorites - glyph else (listOf(glyph) + favorites).take(96)
    )

    private fun validSequence(glyph: String) = glyph.isNotBlank() && glyph.length <= 64 &&
        glyph.none(Char::isISOControl)

    companion object {
        fun fromToolbar(toolbar: ToolbarSettings): ExtensionSettings {
            val actions = toolbar.actions
            val editing = EditingAction.entries.filter {
                when (it) {
                    EditingAction.LEFT, EditingAction.RIGHT -> ToolbarAction.CURSOR in actions
                    else -> ToolbarAction.valueOf(it.name) in actions
                }
            }
            return ExtensionSettings(
                visible = toolbar.visible,
                compact = toolbar.compact,
                enabled = ExtensionPageId.entries.filter {
                    when (it) {
                        ExtensionPageId.EDITING -> editing.isNotEmpty()
                        ExtensionPageId.EMOJI -> ToolbarAction.EMOJI in actions
                        else -> true
                    }
                }.toSet(),
                editing = editing,
                languageButton = ToolbarAction.LANGUAGE in actions
            )
        }
    }
}

private fun JSONObject.strings(key: String): List<String>? = optJSONArray(key)?.let { array ->
    (0 until array.length()).mapNotNull { array.opt(it) as? String }
}

internal fun decodeExtensions(value: JSONObject): ExtensionSettings {
    fun page(id: String) = ExtensionPageId.entries.firstOrNull { it.id == id }
    val defaults = ExtensionSettings()
    val savedOrder = value.strings("order")
    val order = savedOrder?.mapNotNull(::page) ?: defaults.order
    return ExtensionSettings(
        visible = value.optBoolean("visible", defaults.visible),
        compact = value.optBoolean("compact", defaults.compact),
        wrap = value.optBoolean("wrap"),
        remember = value.optBoolean("remember"),
        pageFeedback = value.optBoolean("pageFeedback", true),
        order = if (ExtensionPageId.PREDICTIONS in order) order else listOf(ExtensionPageId.PREDICTIONS) + order,
        enabled = value.strings("enabled")?.mapNotNull(::page)?.toSet()?.let { saved ->
            // Pages added after the saved schema are enabled until the user configures them.
            saved + ExtensionPageId.entries.filter { it.id !in value.strings("order").orEmpty() }
        } ?: defaults.enabled,
        defaultPage = page(value.optString("default")) ?: defaults.defaultPage,
        lastPage = page(value.optString("last")),
        editing = value.strings("editing")?.mapNotNull { key ->
            EditingAction.entries.firstOrNull { it.name == key }
        } ?: defaults.editing,
        languageButton = value.optBoolean("languageButton", true),
        zeroFirst = value.optBoolean("zeroFirst"),
        history = value.optBoolean("history", true),
        historySize = value.optInt("historySize", 48),
        recents = value.strings("recents").orEmpty(),
        favorites = value.strings("favorites").orEmpty(),
        tone = value.optInt("tone"),
        autoReturn = value.optBoolean("autoReturn")
    ).normalized()
}

internal fun ExtensionSettings.encode(): JSONObject = JSONObject()
    .put("visible", visible).put("compact", compact)
    .put("wrap", wrap).put("remember", remember).put("pageFeedback", pageFeedback)
    .put("order", JSONArray(order.map { it.id })).put("enabled", JSONArray(enabled.map { it.id }))
    .put("default", defaultPage.id).put("last", lastPage?.id)
    .put("editing", JSONArray(editing.map { it.name })).put("languageButton", languageButton)
    .put("zeroFirst", zeroFirst).put("history", history).put("historySize", historySize)
    .put("recents", JSONArray(recents)).put("favorites", JSONArray(favorites))
    .put("tone", tone).put("autoReturn", autoReturn)
