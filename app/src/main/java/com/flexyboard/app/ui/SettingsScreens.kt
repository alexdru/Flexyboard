package com.flexyboard.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.flexyboard.app.BuildConfig
import com.flexyboard.app.R
import com.flexyboard.app.engine.AppLanguage
import com.flexyboard.app.engine.KeyboardSettings
import com.flexyboard.app.engine.SwipeSensitivity
import com.flexyboard.app.ui.theme.Design
import com.flexyboard.app.ui.theme.ThemeMode

@Composable
internal fun Typing(
    settings: KeyboardSettings,
    edit: (SettingsEdit) -> Unit,
    navigate: (SettingsRoute) -> Unit,
    tryTyping: () -> Unit
) {
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    SettingGroup(stringResource(R.string.section_correction)) {
        InputSwitch(R.string.autocorrection, settings.autocorrection, InputToggle.AUTOCORRECTION, edit)
        if (com.flexyboard.app.BuildConfig.KOTLIN_ENGINE)
            InputSwitch(R.string.safer_correction, settings.saferCorrection, InputToggle.SAFER_CORRECTION, edit)
        SettingSwitch(
            stringResource(R.string.backspace_undo), settings.backspaceUndo,
            onChange = { edit(SettingsEdit.Input(InputToggle.BACKSPACE_UNDO, it)) },
            description = stringResource(R.string.backspace_undo_help)
        )
    }
    SettingGroup(stringResource(R.string.punctuation_settings)) {
        InputSwitch(R.string.double_space_punctuation, settings.doubleSpacePunctuation, InputToggle.DOUBLE_SPACE, edit)
        SettingSwitch(
            stringResource(R.string.repeated_punctuation), settings.repeatedPunctuation,
            onChange = { edit(SettingsEdit.Input(InputToggle.REPEATED_PUNCTUATION, it)) },
            description = stringResource(R.string.repeated_punctuation_help)
        )
    }
    SettingGroup(stringResource(R.string.section_learning)) {
        SettingSwitch(stringResource(R.string.word_learning), settings.wordLearning,
            { edit(SettingsEdit.Input(InputToggle.WORD_LEARNING, it)) }, stringResource(R.string.word_learning_help))
        SettingSwitch(stringResource(R.string.manual_word_adds), settings.manualWordAdds,
            { edit(SettingsEdit.Input(InputToggle.MANUAL_WORD_ADDS, it)) }, stringResource(R.string.manual_word_adds_help))
    }
    LanguageTools(navigate)
    ApplyNote(tryTyping)
    OutlinedButton(onClick = { confirmReset = true }) { Text(stringResource(R.string.reset_input_settings)) }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(stringResource(R.string.reset_input_settings)) },
            text = { Text(stringResource(R.string.reset_description)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    edit(SettingsEdit.ResetInput)
                }) { Text(stringResource(R.string.reset_input_settings)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.cancel_action)) }
            }
        )
    }
}

@Composable
internal fun Gestures(settings: KeyboardSettings, edit: (SettingsEdit) -> Unit, tryTyping: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Design.gap)) {
        Heading(stringResource(R.string.swipe_sensitivity))
        BodyNote(stringResource(R.string.swipe_sensitivity_help))
        SettingChoices(
            SwipeSensitivity.entries, settings.swipeSensitivity,
            label = {
                stringResource(when (it) {
                    SwipeSensitivity.LOWER -> R.string.swipe_sensitivity_lower
                    SwipeSensitivity.STANDARD -> R.string.swipe_sensitivity_standard
                    SwipeSensitivity.HIGHER -> R.string.swipe_sensitivity_higher
                })
            },
            select = { edit(SettingsEdit.Sensitivity(it)) }
        )
    }
    SettingGroup(stringResource(R.string.section_space)) {
        InputSwitch(R.string.language_gesture, settings.languageGesture, InputToggle.SPACE_LANGUAGE, edit)
        InputSwitch(R.string.typing_gesture, settings.typingGesture, InputToggle.SPACE_TYPING, edit)
        InputSwitch(R.string.drag_hold, settings.dragHold, InputToggle.DRAG_HOLD, edit)
    }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.fillMaxWidth().padding(Design.inset),
            horizontalArrangement = Arrangement.spacedBy(Design.gap), verticalAlignment = Alignment.Top) {
            Symbol(R.drawable.ic_gestures)
            Info(stringResource(R.string.gesture_tip_title), stringResource(R.string.gesture_tip))
        }
    }
    ApplyNote(tryTyping)
}

@Composable
private fun ApplyNote(tryTyping: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Design.gap)) {
        BodyNote(stringResource(R.string.input_settings_apply))
        TextButton(onClick = tryTyping) { Text(stringResource(R.string.test_keyboard)) }
    }
}

@Composable
internal fun AppearanceSettings(
    settings: KeyboardSettings, edit: (SettingsEdit) -> Unit, navigate: (SettingsRoute) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(Design.gap)) {
        Heading(stringResource(R.string.theme_group))
        SettingChoices(
            ThemeMode.entries, settings.themeMode,
            label = {
                stringResource(when (it) {
                    ThemeMode.SYSTEM -> R.string.theme_system
                    ThemeMode.LIGHT -> R.string.theme_light
                    ThemeMode.DARK -> R.string.theme_dark
                })
            },
            select = { edit(SettingsEdit.Theme(it)) }
        )
    }
    SettingGroup {
        SettingSwitch(stringResource(R.string.dynamic_colors), settings.dynamicColor,
            { edit(SettingsEdit.DynamicColor(it)) }, stringResource(R.string.dynamic_help))
    }
    SettingGroup(stringResource(R.string.screen_themes)) {
        SectionLink(stringResource(R.string.keyboard_theme_picker), stringResource(R.string.desc_themes),
            R.drawable.ic_appearance, onClick = { navigate(SettingsRoute.THEMES) })
        SectionLink(stringResource(R.string.screen_customization), stringResource(R.string.desc_customization),
            R.drawable.ic_typing, onClick = { navigate(SettingsRoute.CUSTOMIZATION) })
    }
}

@Composable
internal fun AppLanguageSettings(selected: AppLanguage, select: (AppLanguage) -> Unit) {
    BodyNote(stringResource(R.string.app_language_explanation))
    SettingChoices(AppLanguage.entries, selected, { choice ->
        when (choice) {
            AppLanguage.SYSTEM -> stringResource(R.string.theme_system)
            AppLanguage.ENGLISH -> "English"
            AppLanguage.RUSSIAN -> "Русский"
        }
    }, select)
}

@Composable
internal fun Privacy() {
    PageHeading(stringResource(R.string.privacy_local))
    SettingGroup {
        Column(Modifier.padding(Design.inset), verticalArrangement = Arrangement.spacedBy(Design.inset)) {
            Info(stringResource(R.string.privacy_fields_title), stringResource(R.string.privacy_fields))
            Info(stringResource(R.string.privacy_dictionary_title), stringResource(R.string.privacy_dictionary))
            Info(stringResource(R.string.extension_clipboard), stringResource(R.string.clip_privacy))
            Info(stringResource(R.string.screen_snippets), stringResource(R.string.snippet_privacy))
        }
    }
}

@Composable
internal fun About() {
    PageHeading(stringResource(R.string.app_name), stringResource(R.string.about_version, BuildConfig.VERSION_NAME))
    SettingGroup {
        Column(Modifier.padding(Design.inset), verticalArrangement = Arrangement.spacedBy(Design.inset)) {
            Info(stringResource(R.string.compatibility_title), stringResource(R.string.runtime_limited))
            BodyNote(stringResource(R.string.baseline_limits))
            Info(stringResource(R.string.attribution_title), stringResource(R.string.attribution_text))
        }
    }
}

@Composable
private fun Info(title: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Design.gap)) {
        Heading(title)
        BodyNote(text)
    }
}

@Composable
private fun InputSwitch(
    title: Int,
    checked: Boolean,
    toggle: InputToggle,
    edit: (SettingsEdit) -> Unit
) {
    SettingSwitch(stringResource(title), checked, { edit(SettingsEdit.Input(toggle, it)) })
}

@Composable
internal fun <T> SettingChoices(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    select: (T) -> Unit
) {
    if (LocalDensity.current.fontScale > 1.25f) {
        SettingGroup {
            Column(Modifier.selectableGroup()) {
                options.forEach { option ->
                    ListItem(
                        leadingContent = { RadioButton(selected = option == selected, onClick = null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.selectable(option == selected, role = Role.RadioButton,
                            onClick = { select(option) })
                    ) { Text(label(option)) }
                }
            }
        }
    } else {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = option == selected,
                    onClick = { select(option) },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                    label = { Text(label(option)) }
                )
            }
        }
    }
}
