package com.flexyboard.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.viewinterop.AndroidView
import com.flexyboard.app.engine.KeyboardSettings
import com.flexyboard.app.extensions.EditingAction
import com.flexyboard.app.extensions.ExtensionBarController
import com.flexyboard.app.extensions.ExtensionBarView
import com.flexyboard.app.extensions.ExtensionControl
import com.flexyboard.app.extensions.ExtensionPageId
import com.flexyboard.app.extensions.ExtensionSettings
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flexyboard.app.R
import com.flexyboard.app.engine.KeyFont
import com.flexyboard.app.engine.KeyboardAppearance
import com.flexyboard.app.engine.ToolbarAction
import com.flexyboard.app.ui.theme.AppearanceColors
import com.flexyboard.app.ui.theme.LocalKeyboardColors

private val english = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
private val russian = listOf("йцукенгшщзх", "фывапролджэ", "ячсмитьбю")

internal fun languageLabel(tag: String) = if (tag == "ru-RU") R.string.language_ru else R.string.language_en

internal fun keyboardLanguageName(locale: java.util.Locale) = if (locale.language == "ru") "Русский" else "English"

internal fun ToolbarAction.icon() = when (this) {
    ToolbarAction.SELECT_ALL -> R.drawable.ic_tool_select
    ToolbarAction.COPY -> R.drawable.ic_tool_copy
    ToolbarAction.CURSOR -> R.drawable.ic_tool_cursor
    ToolbarAction.PASTE -> R.drawable.ic_tool_paste
    ToolbarAction.CUT -> R.drawable.ic_tool_cut
    ToolbarAction.EMOJI -> R.drawable.ic_tool_emoji
    ToolbarAction.LANGUAGE -> R.drawable.ic_languages
}

internal fun keyIcon(type: Int) = when (type) {
    2, 22, 23 -> R.drawable.ic_key_shift
    3 -> R.drawable.ic_key_enter
    5 -> R.drawable.ic_key_space
    6 -> R.drawable.ic_key_delete
    7, 19 -> R.drawable.ic_key_more
    13, 20 -> R.drawable.ic_tool_emoji
    24, 25 -> R.drawable.ic_languages
    29 -> R.drawable.ic_key_hide
    else -> 0
}

/** Presentation-only snapshot. The real IME still receives native FLKey geometry. */
@Composable
internal fun KeyboardPreview(
    language: String,
    modifier: Modifier = Modifier,
    style: KeyboardAppearance = KeyboardAppearance(),
    colors: AppearanceColors = LocalKeyboardColors.current,
    extensions: ExtensionSettings = ExtensionSettings.fromToolbar(style.toolbar),
    keyboardSettings: KeyboardSettings = KeyboardSettings()
) {
    val russianLayout = language == "ru-RU"
    val label = stringResource(R.string.visual_preview_access, stringResource(languageLabel(language)))
    val gap = (style.insetDp * 2).dp
    val keyRow = Modifier.fillMaxWidth().padding(horizontal = style.outerPaddingDp.dp)
    val rowHeight = (style.panelHeightDp * .68f / 4).dp
    val font = remember(style.font, style.weight) {
        if (style.font == KeyFont.SYSTEM) FontFamily.SansSerif else {
            val base = android.graphics.Typeface.create(style.font.family, android.graphics.Typeface.NORMAL)
            FontFamily(android.graphics.Typeface.create(base, style.weight.weight, false))
        }
    }
    Surface(
        modifier.fillMaxWidth().semantics { contentDescription = label },
        shape = MaterialTheme.shapes.large,
        color = Color(colors.panel),
        contentColor = Color(colors.onSurface)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(Modifier.padding(vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
                if (extensions.visible) {
                    ExtensionPreview(language, extensions, keyboardSettings, colors)
                }
                (if (russianLayout) russian else english).forEachIndexed { index, row ->
                    Row(keyRow, horizontalArrangement = Arrangement.spacedBy(gap)) {
                        if (index == 2) PreviewKey("", Modifier.weight(1.35f), style, colors, rowHeight, font, 2)
                        row.forEachIndexed { column, character ->
                            val hint = if (index == 0 && column < 10 && style.secondary && style.secondaryInput) (1 + column).mod(10).toString() else null
                            PreviewKey(character.toString(), Modifier.weight(1f), style, colors, rowHeight, font, hint = hint)
                        }
                        if (index == 2) PreviewKey("", Modifier.weight(1.35f), style, colors, rowHeight, font, 6)
                    }
                }
                Row(keyRow, horizontalArrangement = Arrangement.spacedBy(gap)) {
                    PreviewKey("?123", Modifier.weight(1.45f), style, colors, rowHeight, font, 8)
                    PreviewKey("", Modifier.weight(.95f), style, colors, rowHeight, font, 13)
                    val space = if (style.spaceLanguage) keyboardLanguageName(java.util.Locale.forLanguageTag(language)) else ""
                    PreviewKey(space, Modifier.weight(4.5f), style, colors, rowHeight, font, 5)
                    PreviewKey(".", Modifier.weight(.95f), style, colors, rowHeight, font)
                    PreviewKey("", Modifier.weight(1.45f), style, colors, rowHeight, font, 3)
                }
            }
        }
    }
}

@Composable
private fun ExtensionPreview(language: String, options: ExtensionSettings, settings: KeyboardSettings, colors: AppearanceColors) {
    val controller = remember { ExtensionBarController() }
    val currentOptions = androidx.compose.runtime.rememberUpdatedState(options)
    val currentSettings = androidx.compose.runtime.rememberUpdatedState(settings)
    val currentLanguage = androidx.compose.runtime.rememberUpdatedState(language)
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(options.heightDp.dp),
        factory = { context ->
            ExtensionBarView(context, controller, { null }, { page ->
                val saved = currentOptions.value
                val languageKey = ExtensionControl(context.getString(R.string.toolbar_language),
                    if (currentLanguage.value == "ru-RU") "RU → EN" else "EN → RU")
                when (page) {
                    ExtensionPageId.PREDICTIONS -> {
                        val words = if (currentLanguage.value == "ru-RU") listOf("Привет", "как", "сегодня")
                            else listOf("Hello", "how", "today")
                        words.mapIndexed { index, word -> ExtensionControl(word, word, selected = index == 0) }
                    }
                    ExtensionPageId.EDITING -> saved.editing.map { action ->
                        ExtensionControl(context.getString(action.label), when (action) {
                            EditingAction.LEFT -> "←"
                            EditingAction.RIGHT -> "→"
                            else -> ""
                        }, action.icon)
                    } + listOfNotNull(languageKey.takeIf { saved.languageButton })
                    ExtensionPageId.NUMBERS -> saved.digits.map { ExtensionControl(it.toString(), it.toString()) }
                    ExtensionPageId.QUICK -> listOf(
                        ExtensionControl(context.getString(R.string.autocorrection),
                            context.getString(R.string.extension_auto) + if (currentSettings.value.autocorrection) " ✓" else " ○"),
                        ExtensionControl(context.getString(R.string.haptic_enabled),
                            context.getString(R.string.extension_vibration) +
                                if (currentSettings.value.haptics.enabled) " ✓" else " ○"),
                        ExtensionControl(context.getString(R.string.extension_theme), icon = R.drawable.ic_appearance),
                        ExtensionControl(context.getString(R.string.extension_swipe), "↔"),
                        ExtensionControl(context.getString(R.string.extension_settings_action), "⚙︎")
                    ) + listOfNotNull(languageKey.takeIf { saved.languageButton })
                    ExtensionPageId.EMOJI -> listOf(ExtensionControl(context.getString(R.string.emoji_open_catalog),
                        icon = R.drawable.ic_tool_emoji)) + listOf("😀", "😂", "❤️", "👍", "🔥", "🎉").map { ExtensionControl(it, it) }
                    ExtensionPageId.CLIPBOARD, ExtensionPageId.SNIPPETS -> listOf(
                        ExtensionControl(context.getString(page.label), icon = page.icon),
                        ExtensionControl(context.getString(if (page == ExtensionPageId.CLIPBOARD)
                            R.string.saved_text_preview_clip else R.string.saved_text_preview_snippet),
                            context.getString(if (page == ExtensionPageId.CLIPBOARD)
                                R.string.saved_text_preview_clip else R.string.saved_text_preview_snippet))
                    )
                }
            }, {}, preview = true)
        },
        update = {
            controller.configure(options, null)
            it.render(it.context, colors)
        }
    )
}

@Composable
private fun PreviewKey(
    label: String, modifier: Modifier, style: KeyboardAppearance, colors: AppearanceColors,
    height: androidx.compose.ui.unit.Dp, font: FontFamily, type: Int = 1, hint: String? = null
) {
    val accent = type in listOf(2, 3, 6, 8, 13)
    val filled = style.keyBackgrounds || type == 3
    val keyColor = when {
        !filled -> Color.Transparent
        type == 3 -> Color(colors.accent)
        accent -> Color(colors.accentContainer)
        else -> Color(colors.key)
    }
    val text = when {
        type == 3 -> colors.onAccent
        filled && accent -> colors.onAccentContainer
        else -> colors.onSurface
    }
    Surface(modifier.height(height), shape = RoundedCornerShape(style.radiusDp.dp), color = keyColor,
        contentColor = Color(text)) {
        Box(contentAlignment = Alignment.Center) {
            val icon = keyIcon(type)
            if (icon != 0 && label.isEmpty()) Icon(painterResource(icon), null, Modifier.size(16.dp))
            else Text(label, fontFamily = font, fontSize = when (type) {
                5 -> 10.sp
                8 -> (style.labelSp * .50f).sp
                else -> (style.labelSp * .68f).sp
            },
                fontWeight = FontWeight(style.weight.weight), maxLines = 1, overflow = TextOverflow.Clip)
            if (hint != null) Text(hint, Modifier.align(Alignment.TopEnd).padding(end = 2.dp),
                color = Color(colors.muted), fontFamily = font, fontSize = (style.secondarySp * .72f).sp)
        }
    }
}
