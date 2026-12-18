package com.flexyboard.app.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.flexyboard.app.R
import com.flexyboard.app.ui.theme.Design

@Composable
internal fun Onboarding(
    state: SettingsUiState,
    enableIme: () -> Unit,
    selectIme: () -> Unit,
    verifyResources: () -> Unit,
    complete: () -> Unit
) {
    val language = checkNotNull(state.settings).active
    var tried by rememberSaveable { mutableStateOf(false) }
    PageHeading(stringResource(R.string.start_title), stringResource(R.string.start_description))
    KeyboardPreview(language)

    val enabled = state.ime == ImeStatus.ENABLED || state.ime == ImeStatus.SELECTED
    val selected = state.ime == ImeStatus.SELECTED
    SettingGroup(stringResource(R.string.setup_steps)) {
        CheckRow(stringResource(R.string.enable_step),
            stringResource(if (enabled) R.string.step_done else statusLabel(state.ime)), enabled)
        CheckRow(stringResource(R.string.select_step),
            stringResource(if (selected) R.string.step_done else R.string.step_pending), selected)
        CheckRow(stringResource(R.string.resource_step),
            stringResource(resourceLabel(state.resources)), state.resources.ready)
        CheckRow(stringResource(R.string.try_step),
            stringResource(if (tried) R.string.step_done else R.string.step_pending), tried)
    }

    Column(verticalArrangement = Arrangement.spacedBy(Design.gap)) {
        if (!state.resources.runtimeSupported) BodyNote(stringResource(R.string.runtime_limited))
        if (state.resources.hasUnavailablePack) {
            OutlinedButton(onClick = verifyResources) { Text(stringResource(R.string.verify_resources)) }
        }
        when {
            state.ime == ImeStatus.DISABLED || state.ime == ImeStatus.ENABLED ->
                ConnectionAction(state.ime, enableIme, selectIme)
            selected && state.resources.ready -> Editor(onPracticed = { tried = true })
        }
        if (selected && state.resources.ready) {
            Button(onClick = complete, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.open_flexyboard))
            }
        } else {
            TextButton(onClick = complete) { Text(stringResource(R.string.browse_settings)) }
        }
    }
}

@Composable
internal fun Home(
    state: SettingsUiState,
    current: SettingsRoute,
    enableIme: () -> Unit,
    selectIme: () -> Unit,
    navigate: (SettingsRoute) -> Unit,
    verifyResources: () -> Unit
) {
    val settings = checkNotNull(state.settings)
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Column(Modifier.fillMaxWidth().padding(Design.inset),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.main_status), style = MaterialTheme.typography.labelLarge)
            AnimatedContent(state.ime, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, label = "IME connection") {
                Text(stringResource(statusLabel(it)), style = MaterialTheme.typography.titleLarge)
            }
            if (state.ime != ImeStatus.SELECTED) {
                ConnectionAction(state.ime, enableIme, selectIme)
            }
        }
    }
    ResourceStatus(state.resources, verifyResources)
    SettingGroup(stringResource(R.string.settings_sections)) {
        sections.forEach { route ->
            SectionLink(
                stringResource(route.title),
                when (route) {
                    SettingsRoute.TYPING -> stringResource(R.string.desc_typing)
                    SettingsRoute.GESTURES -> stringResource(R.string.desc_gestures)
                    SettingsRoute.LANGUAGES -> stringResource(R.string.desc_languages, stringResource(languageLabel(settings.active)))
                    SettingsRoute.HAPTICS -> stringResource(R.string.desc_haptics)
                    SettingsRoute.APPEARANCE -> stringResource(R.string.desc_appearance)
                    SettingsRoute.APP_LANGUAGE -> stringResource(R.string.desc_app_language)
                    SettingsRoute.EXTENSIONS -> stringResource(R.string.desc_extensions)
                    SettingsRoute.PRIVACY -> stringResource(R.string.desc_privacy)
                    SettingsRoute.ABOUT -> stringResource(R.string.desc_about)
                    else -> error("Expected settings section")
                },
                route.icon, onClick = { navigate(route) }, selected = current == route
            )
        }
    }
}

@Composable
internal fun Tryout(
    state: SettingsUiState,
    enableIme: () -> Unit,
    selectIme: () -> Unit,
    verifyResources: () -> Unit
) {
    if (!shortLandscapeEditor()) {
        PageHeading(stringResource(R.string.real_editor), stringResource(R.string.real_editor_help))
    }
    if (state.ime == ImeStatus.SELECTED && state.resources.runtimeSupported && state.resources.ready) {
        Editor()
    } else {
        if (state.ime != ImeStatus.SELECTED) {
            BodyNote(stringResource(R.string.test_select_hint))
            ConnectionAction(state.ime, enableIme, selectIme)
        }
        ResourceStatus(state.resources, verifyResources)
        if (state.resources.english == PackStatus.CHECKING || state.resources.russian == PackStatus.CHECKING) {
            BodyNote(stringResource(R.string.resource_checking))
        }
    }
}

@Composable
private fun Editor(onPracticed: (() -> Unit)? = null) {
    val text = rememberTextFieldState()
    val hasText = text.text.isNotEmpty()
    if (hasText && onPracticed != null) {
        androidx.compose.runtime.LaunchedEffect(Unit) { onPracticed() }
    }
    OutlinedTextField(
        state = text,
        modifier = Modifier.fillMaxWidth().testTag("system_test_field"),
        label = { Text(stringResource(R.string.test_hint)) },
        inputTransformation = InputTransformation.maxLengthReject(1000)
    )
    if (hasText) {
        TextButton(onClick = text::clearText) { Text(stringResource(R.string.erase_test_text)) }
    }
}

@Composable
private fun ConnectionAction(status: ImeStatus, enable: () -> Unit, select: () -> Unit) {
    when (status) {
        ImeStatus.DISABLED -> Button(onClick = enable) { Text(stringResource(R.string.open_settings)) }
        ImeStatus.ENABLED -> Button(onClick = select) { Text(stringResource(R.string.choose_keyboard)) }
        else -> Unit
    }
}

@Composable
private fun ResourceStatus(resources: LocalResources, verifyResources: () -> Unit) {
    if (!resources.runtimeSupported) BodyNote(stringResource(R.string.runtime_limited))
    if (resources.hasUnavailablePack) {
        BodyNote(stringResource(R.string.resources_error))
        OutlinedButton(onClick = verifyResources) { Text(stringResource(R.string.verify_resources)) }
    }
}

private val LocalResources.hasUnavailablePack get() =
    english == PackStatus.UNAVAILABLE || russian == PackStatus.UNAVAILABLE

@StringRes
private fun statusLabel(status: ImeStatus) = when (status) {
    ImeStatus.UNKNOWN -> R.string.status_unknown
    ImeStatus.MISSING -> R.string.status_missing
    ImeStatus.DISABLED -> R.string.status_disabled
    ImeStatus.ENABLED -> R.string.status_enabled
    ImeStatus.SELECTED -> R.string.status_selected
}

@StringRes
private fun resourceLabel(resources: LocalResources) = when {
    resources.hasUnavailablePack -> R.string.resource_missing
    resources.english == PackStatus.CHECKING || resources.russian == PackStatus.CHECKING -> R.string.resource_checking
    else -> R.string.resource_ready
}
