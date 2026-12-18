package com.flexyboard.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import com.flexyboard.app.R
import com.flexyboard.app.engine.FeedbackIntensity
import com.flexyboard.app.engine.HapticSettings
import com.flexyboard.app.input.AndroidHapticOutput
import com.flexyboard.app.input.FeedbackEvent
import com.flexyboard.app.input.KeyboardHaptics
import com.flexyboard.app.ui.theme.Design

@Composable
internal fun HapticScreen(settings: HapticSettings, edit: (SettingsEdit) -> Unit) {
    val view = LocalView.current
    val context = LocalContext.current
    val output = remember(context, view) { AndroidHapticOutput(context) { view } }
    val feedback = remember(output) { KeyboardHaptics(output) }
    val update: ((HapticSettings) -> HapticSettings) -> Unit = { edit(SettingsEdit.Haptics(it)) }

    SettingGroup {
        SettingSwitch(stringResource(R.string.haptic_enabled), settings.enabled,
            { value -> update { it.copy(enabled = value) } })
    }
    if (!output.available) BodyNote(stringResource(R.string.haptic_no_motor))
    if (settings.enabled) {
        SettingGroup {
            SettingSwitch(stringResource(R.string.haptic_keys), settings.keys, { value -> update { it.copy(keys = value) } })
            SettingSwitch(stringResource(R.string.haptic_gestures), settings.gestures, { value -> update { it.copy(gestures = value) } })
            SettingSwitch(stringResource(R.string.haptic_special), settings.actions, { value -> update { it.copy(actions = value) } })
            SettingSwitch(stringResource(R.string.haptic_delete), settings.repeatDelete, { value -> update { it.copy(repeatDelete = value) } })
            SettingSwitch(stringResource(R.string.haptic_trackpad), settings.trackpad, { value -> update { it.copy(trackpad = value) } })
            if (settings.trackpad) {
                SettingSwitch(stringResource(R.string.haptic_cursor), settings.cursor, { value -> update { it.copy(cursor = value) } })
            }
        }
        SettingGroup {
            Column(Modifier.padding(Design.pageInset), verticalArrangement = Arrangement.spacedBy(Design.gap)) {
                Heading(stringResource(R.string.haptic_key_intensity))
                if (output.supportsIntensity(FeedbackEvent.KEY)) {
                    SettingChoices(FeedbackIntensity.entries, settings.keyIntensity,
                        { stringResource(it.label()) }) { value -> update { it.copy(keyIntensity = value) } }
                } else if (output.available) BodyNote(stringResource(R.string.haptic_system_only))
                OutlinedButton(onClick = { feedback.settings = settings; feedback.play(FeedbackEvent.KEY) },
                    enabled = output.available && settings.keys) { Text(stringResource(R.string.haptic_try_keys)) }
                Heading(stringResource(R.string.haptic_gesture_intensity))
                if (output.supportsIntensity(FeedbackEvent.GESTURE)) {
                    SettingChoices(FeedbackIntensity.entries, settings.gestureIntensity,
                        { stringResource(it.label()) }) { value -> update { it.copy(gestureIntensity = value) } }
                } else if (output.available) BodyNote(stringResource(R.string.haptic_system_only))
                OutlinedButton(onClick = { feedback.settings = settings; feedback.play(FeedbackEvent.GESTURE) },
                    enabled = output.available && settings.gestures) { Text(stringResource(R.string.haptic_try_gestures)) }
            }
        }
    }
    TextButton(onClick = { update { HapticSettings() } }) { Text(stringResource(R.string.haptic_reset)) }
}

private fun FeedbackIntensity.label() = when (this) {
    FeedbackIntensity.SYSTEM -> R.string.haptic_system
    FeedbackIntensity.LIGHT -> R.string.haptic_light
    FeedbackIntensity.MEDIUM -> R.string.haptic_medium
    FeedbackIntensity.STRONG -> R.string.haptic_strong
}
