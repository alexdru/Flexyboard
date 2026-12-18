package com.flexyboard.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.flexyboard.app.R
import com.flexyboard.app.engine.KeyboardSettings
import com.flexyboard.app.extensions.EditingAction
import com.flexyboard.app.extensions.ExtensionPageId
import com.flexyboard.app.extensions.ExtensionRegistry
import com.flexyboard.app.extensions.ExtensionSettings
import com.flexyboard.app.ui.theme.keyboardPalette
import com.flexyboard.app.ui.theme.Design

@Composable
internal fun ExtensionsScreen(
    settings: KeyboardSettings,
    edit: (SettingsEdit) -> Unit,
    navigate: ((SettingsRoute) -> Unit)? = null
) {
    val extensions = settings.extensionBar
    val change: ((ExtensionSettings) -> ExtensionSettings) -> Unit = { edit(SettingsEdit.Extensions(it)) }
    KeyboardPreview(settings.active, style = settings.appearance,
        colors = keyboardPalette(LocalContext.current, settings), extensions = extensions, keyboardSettings = settings)
    SettingGroup(stringResource(R.string.screen_extensions)) {
        SettingSwitch(stringResource(R.string.toolbar_visible), extensions.visible, { value ->
            change { it.copy(visible = value) }
        })
        SettingSwitch(stringResource(R.string.toolbar_compact), extensions.compact, { value ->
            change { it.copy(compact = value) }
        })
        SettingSwitch(stringResource(R.string.extension_wrap), extensions.wrap, { value ->
            change { it.copy(wrap = value) }
        })
        SettingSwitch(stringResource(R.string.extension_remember), extensions.remember, { value ->
            change { it.copy(remember = value) }
        })
        SettingSwitch(stringResource(R.string.extension_page_feedback), extensions.pageFeedback, { value ->
            change { it.copy(pageFeedback = value) }
        })
        val available = ExtensionRegistry.pages(extensions, null)
        if (available.isNotEmpty()) {
            val current = extensions.defaultPage.takeIf { it in available } ?: available.first()
            ExtensionChoice(stringResource(R.string.extension_default), current, available, { stringResource(it.label) }) { page ->
                change { it.copy(defaultPage = page) }
            }
        }
    }

    if (navigate != null) SettingGroup {
        SectionLink(stringResource(R.string.extension_clipboard), stringResource(R.string.clip_enable),
            R.drawable.ic_tool_paste, onClick = { navigate(SettingsRoute.CLIPBOARD) })
        SectionLink(stringResource(R.string.screen_snippets), stringResource(R.string.snippet_add),
            R.drawable.ic_typing, onClick = { navigate(SettingsRoute.SNIPPETS) })
    }

    SettingGroup(stringResource(R.string.extension_pages)) {
        extensions.order.forEachIndexed { index, page ->
            val name = stringResource(page.label)
            SettingSwitch(name, page in extensions.enabled, { enabled ->
                change { it.copy(enabled = if (enabled) it.enabled + page else it.enabled - page) }
            })
            OrderButtons(name, index, extensions.order.lastIndex) { offset ->
                change { it.copy(order = it.order.moved(page, offset)) }
            }
        }
        TextButton(onClick = { change {
            it.copy(order = ExtensionPageId.entries.toList(), enabled = ExtensionPageId.entries.toSet(),
                defaultPage = ExtensionPageId.PREDICTIONS, lastPage = null)
        } }) { Text(stringResource(R.string.extension_reset)) }
    }

    SettingGroup(stringResource(R.string.extension_editing)) {
        val actions = extensions.editing + EditingAction.entries.filterNot { it in extensions.editing }
        actions.forEachIndexed { index, action ->
            val name = stringResource(action.label)
            val enabled = action in extensions.editing
            SettingSwitch(name, enabled, { value ->
                change { it.copy(editing = if (value) (it.editing + action).distinct() else it.editing - action) }
            })
            if (enabled) OrderButtons(name, index, extensions.editing.lastIndex) { offset ->
                change { it.copy(editing = it.editing.moved(action, offset)) }
            }
        }
    }

    SettingGroup(stringResource(R.string.extension_numbers)) {
        SettingSwitch(stringResource(R.string.extension_zero_first), extensions.zeroFirst, { value ->
            change { it.copy(zeroFirst = value) }
        })
    }

    SettingGroup(stringResource(R.string.extension_quick)) {
        SettingSwitch(stringResource(R.string.toolbar_language), extensions.languageButton, { value ->
            change { it.copy(languageButton = value) }
        })
    }

    SettingGroup(stringResource(R.string.toolbar_emoji)) {
        SettingSwitch(stringResource(R.string.emoji_history), extensions.history, { value ->
            change { it.copy(history = value) }
        })
        ExtensionChoice(stringResource(R.string.emoji_history_size), extensions.historySize,
            (listOf(12, 24, 48, 96) + extensions.historySize).distinct().sorted(), { it.toString() }) { limit ->
            change { it.copy(historySize = limit) }
        }
        ExtensionChoice(stringResource(R.string.emoji_tone), extensions.tone, (0..5).toList(), {
            if (it == 0) stringResource(R.string.emoji_tone_default) else TONES[it - 1]
        }) { tone -> change { it.copy(tone = tone) } }
        SettingSwitch(stringResource(R.string.emoji_auto_return), extensions.autoReturn, { value ->
            change { it.copy(autoReturn = value) }
        })
        TextButton(enabled = extensions.recents.isNotEmpty(), onClick = { change { it.copy(recents = emptyList()) } }) {
            Text(stringResource(R.string.emoji_clear_history))
        }
        TextButton(enabled = extensions.favorites.isNotEmpty(), onClick = { change { it.copy(favorites = emptyList()) } }) {
            Text(stringResource(R.string.emoji_clear_favorites))
        }
    }
}

private val TONES = listOf("👍🏻", "👍🏼", "👍🏽", "👍🏾", "👍🏿")

@Composable
private fun OrderButtons(name: String, index: Int, last: Int, move: (Int) -> Unit) {
    Row(Modifier.padding(horizontal = Design.pageInset)) {
        for ((offset, label) in listOf(-1 to R.string.extension_move_up, 1 to R.string.extension_move_down)) {
            val title = stringResource(label)
            TextButton(
                onClick = { move(offset) },
                enabled = index + offset in 0..last,
                modifier = Modifier.weight(1f).semantics { contentDescription = "$title · $name" }
            ) { Text(title) }
        }
    }
}

@Composable
private fun <T> ExtensionChoice(title: String, selected: T, values: List<T>, label: @Composable (T) -> String, choose: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = Design.pageInset, vertical = Design.gap)) {
        Text(title)
        Box {
            OutlinedButton(onClick = { expanded = true }) { Text(label(selected)) }
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                values.forEach { value ->
                    DropdownMenuItem(text = { Text(label(value)) }, onClick = {
                        expanded = false
                        choose(value)
                    })
                }
            }
        }
    }
}

private fun <T> List<T>.moved(item: T, offset: Int): List<T> {
    val index = indexOf(item)
    val next = index + offset
    return if (index >= 0 && next in indices) toMutableList().apply {
        removeAt(index)
        add(next, item)
    } else this
}
