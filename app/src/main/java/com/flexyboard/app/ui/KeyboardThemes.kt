package com.flexyboard.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.flexyboard.app.R
import com.flexyboard.app.engine.KeyFont
import com.flexyboard.app.engine.KeyWeight
import com.flexyboard.app.engine.KeyboardAppearance
import com.flexyboard.app.engine.KeyboardColor
import com.flexyboard.app.engine.KeyboardSettings
import com.flexyboard.app.engine.KeyboardTheme
import com.flexyboard.app.engine.ToolbarAction
import com.flexyboard.app.ui.theme.Design
import com.flexyboard.app.ui.theme.customPalette
import com.flexyboard.app.ui.theme.keyboardPalette
import com.flexyboard.app.ui.theme.role
import kotlin.math.roundToInt

@Composable
internal fun KeyboardThemes(
    settings: KeyboardSettings, edit: (SettingsEdit) -> Unit, customization: Boolean = false
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val style = settings.appearance
    var draft by remember { mutableStateOf<KeyboardAppearance?>(null) }
    val shown = draft ?: style
    val palette = remember(context, configuration, settings.themeMode, settings.dynamicColor, shown) {
        keyboardPalette(context, settings, shown)
    }
    var language by rememberSaveable(settings.active) { mutableStateOf(settings.active) }
    var colorRole by rememberSaveable { mutableStateOf<KeyboardColor?>(null) }
    val update: ((KeyboardAppearance) -> KeyboardAppearance) -> Unit = { edit(SettingsEdit.KeyboardStyle(it)) }

    BodyNote(stringResource(R.string.keyboard_style_boundary))
    KeyboardPreview(language, style = shown, colors = palette, extensions = settings.extensionBar, keyboardSettings = settings)
    SettingChoices(listOf("en-US", "ru-RU"), language, { stringResource(languageLabel(it)) }) { language = it }

    if (customization) {
        KeyboardCustomizationControls(style, shown, update) { draft = it }
        return
    }

    Heading(stringResource(R.string.keyboard_theme_picker))
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Design.gap),
        verticalArrangement = Arrangement.spacedBy(Design.gap),
        maxItemsInEachRow = 2
    ) {
        KeyboardTheme.entries.forEach { theme ->
            val selected = style.theme == theme
            val sample = remember(context, configuration, settings.themeMode, settings.dynamicColor, theme) {
                keyboardPalette(context, settings, KeyboardAppearance(theme = theme))
            }
            Surface(
                Modifier.weight(1f).selectable(selected, role = Role.RadioButton) {
                    update { if (it.theme == theme) it else it.copy(theme = theme, colors = emptyMap(), backgrounds = null) }
                },
                shape = MaterialTheme.shapes.medium,
                color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer
            ) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(Design.gap)) {
                    Column(
                        Modifier.fillMaxWidth().background(Color(sample.panel), RoundedCornerShape(5.dp)).padding(5.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        repeat(2) {
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                repeat(7) {
                                    Box(Modifier.weight(1f).height(6.dp).background(
                                        Color(if (theme == KeyboardTheme.MINIMAL) sample.muted else sample.key),
                                        RoundedCornerShape(2.dp)
                                    ))
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(theme.label()), Modifier.weight(1f))
                        if (selected) Symbol(R.drawable.ic_check)
                    }
                }
            }
        }
    }
    SettingGroup(stringResource(R.string.keyboard_colors)) {
        KeyboardColor.entries.forEach { role ->
            ListItem(
                modifier = Modifier.clickable(role = Role.Button) { colorRole = role },
                leadingContent = { Box(Modifier.size(24.dp).background(Color(palette.role(role)), MaterialTheme.shapes.small)) },
                trailingContent = { Symbol(R.drawable.ic_chevron) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
            ) { Text(stringResource(role.label())) }
        }
        TextButton(onClick = { update { it.copy(colors = emptyMap()) } }) {
            Text(stringResource(R.string.restore_theme_colors))
        }
    }
    TextButton(onClick = { update { KeyboardAppearance(toolbar = it.toolbar) } }) {
        Text(stringResource(R.string.reset_keyboard_style))
    }

    colorRole?.let { role ->
        KeyboardColorDialog(
            role, palette.role(role), dismiss = { colorRole = null },
            validate = { color ->
                val base = keyboardPalette(context, settings, style.copy(colors = emptyMap()))
                customPalette(base, style.colors + (role to color)) != null
            },
            save = { color ->
                update { it.copy(colors = it.colors + (role to color)) }
                colorRole = null
            }
        )
    }
}

@Composable
private fun KeyboardCustomizationControls(
    style: KeyboardAppearance,
    shown: KeyboardAppearance,
    update: ((KeyboardAppearance) -> KeyboardAppearance) -> Unit,
    preview: (KeyboardAppearance?) -> Unit
) {
    SettingGroup(stringResource(R.string.keyboard_shape)) {
        StyleSlider(R.string.keyboard_height, shown.heightPercent, 80..120, "%", style, update,
            preview) { copy(heightPercent = it) }
        StyleSlider(R.string.key_radius, shown.radiusDp, 0..16, " dp", style, update,
            preview) { copy(radiusDp = it) }
        StyleSlider(R.string.key_spacing, shown.insetDp, 0..4, " dp", style, update,
            preview) { copy(insetDp = it) }
        StyleSlider(R.string.keyboard_outer_padding, shown.outerPaddingDp, 0..12, " dp", style, update,
            preview) { copy(outerPaddingDp = it) }
        SettingSwitch(stringResource(R.string.key_backgrounds), shown.keyBackgrounds,
            { value -> update { it.copy(backgrounds = value) } })
        SettingSwitch(stringResource(R.string.key_highlight), shown.highlight,
            { value -> update { it.copy(highlight = value) } })
    }
    SettingGroup(stringResource(R.string.keyboard_key_labels)) {
        SettingSwitch(stringResource(R.string.space_language_label), style.spaceLanguage,
            { value -> update { it.copy(spaceLanguage = value) } })
        SettingSwitch(stringResource(R.string.secondary_input), style.secondaryInput,
            { value -> update { it.copy(secondaryInput = value) } })
    }
    SettingGroup(stringResource(R.string.keyboard_typography)) {
        Column(Modifier.padding(Design.pageInset), verticalArrangement = Arrangement.spacedBy(Design.gap)) {
            Heading(stringResource(R.string.key_font))
            SettingChoices(KeyFont.entries, style.font,
                { stringResource(if (it == KeyFont.SYSTEM) R.string.font_system else R.string.font_condensed) }
            ) { choice -> update { it.copy(font = choice) } }
            Heading(stringResource(R.string.key_weight))
            SettingChoices(KeyWeight.entries, style.weight, { stringResource(when (it) {
                KeyWeight.REGULAR -> R.string.weight_regular
                KeyWeight.MEDIUM -> R.string.weight_medium
                KeyWeight.SEMIBOLD -> R.string.weight_semibold
            }) }) { choice -> update { it.copy(weight = choice) } }
        }
        StyleSlider(R.string.key_font_size, shown.labelSp, 16..28, " sp", style, update,
            preview) { copy(labelSp = it) }
        SettingSwitch(stringResource(R.string.key_secondary), shown.secondary,
            { value -> update { it.copy(secondary = value) } })
        if (shown.secondary) {
            StyleSlider(R.string.key_secondary_size, shown.secondarySp, 8..14, " sp", style, update,
                preview) { copy(secondarySp = it) }
        }
        TextButton(onClick = { update { it.resetTypography() } }) { Text(stringResource(R.string.reset_typography)) }
    }
}

@Composable
private fun StyleSlider(
    label: Int, value: Int, range: IntRange, unit: String, saved: KeyboardAppearance,
    update: ((KeyboardAppearance) -> KeyboardAppearance) -> Unit,
    preview: (KeyboardAppearance?) -> Unit,
    change: KeyboardAppearance.(Int) -> KeyboardAppearance
) {
    val title = stringResource(label)
    var pending by remember { mutableStateOf<Int?>(null) }
    val slider = rememberSliderState(value.toFloat(), steps = if (range.last - range.first <= 6) range.last - range.first - 1 else 0,
        trackRange = range.first.toFloat()..range.last.toFloat())
    SideEffect { slider.value = value.toFloat() }
    Column(Modifier.fillMaxWidth().padding(horizontal = Design.pageInset)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f))
            Text("$value$unit", style = MaterialTheme.typography.labelLarge)
        }
        Slider(
            state = slider,
            onValueChange = {
                val next = it.roundToInt()
                slider.value = next.toFloat()
                pending = next
                preview(saved.change(next))
            },
            onValueChangeFinished = {
                pending?.let { next -> update { it.change(next) } }
                pending = null
                preview(null)
            },
            modifier = Modifier.semantics { contentDescription = title }
        )
    }
}

@Composable
private fun KeyboardColorDialog(role: KeyboardColor, original: Int, dismiss: () -> Unit,
    validate: (Int) -> Boolean, save: (Int) -> Unit) {
    val field = rememberTextFieldState("%06X".format(original and 0xffffff))
    val hex = field.text.toString().trim().removePrefix("#")
    val color = hex.takeIf { it.length == 6 }?.toIntOrNull(16)?.or(0xff000000.toInt())
    val valid = color != null && validate(color)
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(role.label())) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Design.gap)) {
                OutlinedTextField(state = field, label = { Text(stringResource(R.string.color_hex)) }, isError = !valid)
                if (color != null) Box(Modifier.fillMaxWidth().height(34.dp).background(Color(color), MaterialTheme.shapes.small))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Design.gap)) {
                    colorSwatches.forEach { swatch ->
                        val label = "#%06X".format(swatch and 0xffffff)
                        Surface(onClick = { field.setTextAndPlaceCursorAtEnd(label.drop(1)) },
                            modifier = Modifier.size(48.dp).semantics { contentDescription = label },
                            shape = MaterialTheme.shapes.medium, color = Color(swatch)) {}
                    }
                }
                if (color != null && !valid) BodyNote(stringResource(R.string.color_contrast))
            }
        },
        confirmButton = {
            TextButton(onClick = { color?.let(save) }, enabled = valid) { Text(stringResource(R.string.color_apply)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) } }
    )
}

private val colorSwatches = listOf(0xff15201b, 0xff293a32, 0xfffafaff, 0xffe2ece5, 0xff285b4c, 0xffb1efda).map { it.toInt() }

internal fun KeyboardTheme.label() = when (this) {
    KeyboardTheme.APP -> R.string.keyboard_theme_app
    KeyboardTheme.SYSTEM -> R.string.theme_system
    KeyboardTheme.MATERIAL_YOU -> R.string.keyboard_theme_material
    KeyboardTheme.FLEXYBOARD -> R.string.app_name
    KeyboardTheme.LIGHT -> R.string.theme_light
    KeyboardTheme.DARK -> R.string.theme_dark
    KeyboardTheme.AMOLED -> R.string.keyboard_theme_amoled
    KeyboardTheme.MINIMAL -> R.string.keyboard_theme_minimal
}

private fun KeyboardColor.label() = when (this) {
    KeyboardColor.BACKGROUND -> R.string.color_background
    KeyboardColor.KEY -> R.string.color_key
    KeyboardColor.TEXT -> R.string.color_text
    KeyboardColor.ACCENT -> R.string.color_accent
}

internal fun ToolbarAction.label() = when (this) {
    ToolbarAction.SELECT_ALL -> R.string.select_all
    ToolbarAction.COPY -> R.string.copy
    ToolbarAction.CURSOR -> R.string.cursor
    ToolbarAction.PASTE -> R.string.paste
    ToolbarAction.CUT -> R.string.cut
    ToolbarAction.EMOJI -> R.string.toolbar_emoji
    ToolbarAction.LANGUAGE -> R.string.toolbar_language
}
