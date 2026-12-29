package com.flexyboard.app.ui

import android.net.Uri
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.res.stringResource
import com.flexyboard.app.R
import com.flexyboard.app.engine.DictionaryResult
import com.flexyboard.app.engine.Languages
import com.flexyboard.app.engine.UserDictionary
import com.flexyboard.app.ui.theme.Design
import java.text.NumberFormat
import java.util.Locale

internal data class LanguageActions(
    val dictionary: (String, ((UserDictionary) -> DictionaryResult?)?) -> Unit = { _, _ -> },
    val importPack: (String, Uri) -> Unit = { _, _ -> },
    val cancelImport: () -> Unit = {},
    val openSpellSettings: () -> Unit = {}
)

@Composable
internal fun LanguageSettings(
    state: SettingsUiState,
    edit: (SettingsEdit) -> Unit,
    selectIme: () -> Unit,
    verifyResources: () -> Unit,
    actions: LanguageActions,
    navigate: (SettingsRoute) -> Unit
) {
    val settings = checkNotNull(state.settings)
    val query = rememberTextFieldState()
    var importTag by rememberSaveable { mutableStateOf<String?>(null) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { document ->
        val tag = importTag
        importTag = null
        if (document != null && tag != null) actions.importPack(tag, document)
    }

    SettingGroup(stringResource(R.string.enabled_languages)) {
        SettingChoices(settings.enabled, settings.active, label = { catalogLanguageName(it) },
            select = { edit(SettingsEdit.ActiveLanguage(it)) })
    }
    Column(verticalArrangement = Arrangement.spacedBy(Design.gap)) {
        val labels = Languages.all.associate { it.tag to catalogLanguageName(it.tag) }
        BodyNote(stringResource(R.string.switch_order, settings.enabled.joinToString(" → ") { labels.getValue(it) }))
        if (settings.enabled.size > 1) {
            OutlinedButton(onClick = { edit(SettingsEdit.ReverseLanguageOrder) }) {
                Text(stringResource(R.string.reverse_languages))
            }
        }
    }

    val filter = query.text.toString().trim()
    Column(verticalArrangement = Arrangement.spacedBy(Design.gap)) {
        Heading(stringResource(R.string.language_catalog))
        WithoutWordLearning {
            OutlinedTextField(
                state = query, modifier = Modifier.fillMaxWidth(), lineLimits = TextFieldLineLimits.SingleLine,
                label = { Text(stringResource(R.string.search_languages)) },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false)
            )
        }
        val matches = Languages.all.filter { language ->
            catalogLanguageName(language.tag).contains(filter, ignoreCase = true) ||
                language.nativeName.contains(filter, ignoreCase = true) || language.tag.contains(filter, ignoreCase = true)
        }
        if (matches.isEmpty()) BodyNote(stringResource(R.string.no_matching_languages))
        matches.forEach { language ->
            val status = state.resources.forLanguage(language.tag)
            val processing = state.packImport?.status == ImportStatus.VERIFYING
            SettingGroup {
                SettingSwitch(catalogLanguageName(language.tag), language.tag in settings.enabled,
                    { edit(SettingsEdit.Language(language.tag, it)) },
                    if (com.flexyboard.app.BuildConfig.KOTLIN_ENGINE) language.layout + " · FLM1"
                    else stringResource(R.string.language_resource_metadata, language.nativeName, language.layout,
                        language.packVersion, NumberFormat.getNumberInstance().format(language.size)))
                val statusText = stringResource(when (status) {
                    PackStatus.CHECKING -> R.string.resource_checking
                    PackStatus.READY -> R.string.lang_package_ready
                    PackStatus.UNAVAILABLE -> R.string.lang_package_missing
                })
                ListItem(
                    supportingContent = { BodyNote(statusText) },
                    trailingContent = {
                        if (!com.flexyboard.app.BuildConfig.KOTLIN_ENGINE) TextButton(enabled = !processing, onClick = {
                            importTag = language.tag
                            importer.launch(arrayOf("*/*"))
                        }) { Text(stringResource(R.string.pack_restore_from_file)) }
                    }
                ) { Text(stringResource(R.string.pack_built_in)) }
                state.packImport?.takeIf { it.tag == language.tag }?.let { import ->
                    val message = stringResource(when (import.status) {
                        ImportStatus.VERIFYING -> R.string.pack_import_verifying
                        ImportStatus.READY -> R.string.pack_import_ready
                        ImportStatus.INTEGRITY -> R.string.pack_import_integrity
                        ImportStatus.INSUFFICIENT_SPACE -> R.string.pack_import_space
                        ImportStatus.STORAGE -> R.string.pack_import_error
                        ImportStatus.CANCELLED -> R.string.pack_import_cancelled
                    })
                    ListItem(
                        supportingContent = if (processing) {
                            { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        } else null,
                        trailingContent = if (processing) {
                            { TextButton(onClick = actions.cancelImport) { Text(stringResource(R.string.cancel_action)) } }
                        } else null
                    ) { Text(message) }
                }
            }
        }
        OutlinedButton(onClick = verifyResources) { Text(stringResource(R.string.verify_resources)) }
        Heading(stringResource(R.string.additional_languages))
        BodyNote(stringResource(R.string.pack_source_unavailable))
    }

    SettingGroup(stringResource(R.string.section_space)) {
        SettingSwitch(stringResource(R.string.space_language_label), settings.appearance.spaceLanguage, {
            checked -> edit(SettingsEdit.KeyboardStyle { it.copy(spaceLanguage = checked) })
        })
        SettingSwitch(stringResource(R.string.language_gesture), settings.languageGesture,
            { edit(SettingsEdit.Input(InputToggle.SPACE_LANGUAGE, it)) })
    }
    LanguageTools(navigate)
    if (state.ime == ImeStatus.SELECTED || state.ime == ImeStatus.ENABLED) {
        TextButton(onClick = selectIme) { Text(stringResource(R.string.choose_keyboard)) }
    }
}

@Composable
private fun catalogLanguageName(tag: String): String {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    return Locale.forLanguageTag(tag).getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
}

@Composable
internal fun LanguageTools(navigate: (SettingsRoute) -> Unit) {
    SettingGroup {
        SectionLink(stringResource(R.string.personal_dictionary), stringResource(R.string.dictionary_help),
            R.drawable.ic_typing, onClick = { navigate(SettingsRoute.DICTIONARY) })
        SectionLink(stringResource(R.string.spell_checking), stringResource(R.string.spell_checking_link),
            R.drawable.ic_languages, onClick = { navigate(SettingsRoute.SPELL_CHECKING) })
    }
}

@Composable
internal fun SpellCheckingSettings(
    status: SpellCheckerUiState?,
    active: String,
    openSystemSettings: () -> Unit,
    tryTyping: () -> Unit
) {
    SettingGroup(stringResource(R.string.spell_checking_android)) {
        ListItem(supportingContent = status?.label?.let { label -> { Text(label) } }) {
            Text(stringResource(when (status?.enabled) {
                true -> R.string.spell_checking_enabled
                false -> R.string.spell_checking_disabled
                null -> R.string.spell_checking_unknown
            }))
        }
        val en = status?.languages.orEmpty().any { Locale.forLanguageTag(it).language == "en" }
        val ru = status?.languages.orEmpty().any { Locale.forLanguageTag(it).language == "ru" }
        if (en || ru) {
            val languages = listOfNotNull(
                if (en) stringResource(R.string.language_en) else null,
                if (ru) stringResource(R.string.language_ru) else null
            )
            ListItem { Text(stringResource(R.string.spell_checking_reported_languages, languages.joinToString())) }
        }
    }
    BodyNote(stringResource(R.string.spell_checking_active, stringResource(languageLabel(active))))
    BodyNote(stringResource(R.string.spell_checker_local))
    BodyNote(stringResource(R.string.spell_checker_choose))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Design.gap)) {
        OutlinedButton(onClick = openSystemSettings) { Text(stringResource(R.string.spell_checking_open_settings)) }
        TextButton(onClick = tryTyping) { Text(stringResource(R.string.test_keyboard)) }
    }
    // EditText exposes framework spell-check underlines in the test field itself.
    val hint = stringResource(R.string.spell_checking_try)
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    val hintColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        AndroidView(
            modifier = Modifier.fillMaxWidth(),
            factory = { context ->
                EditText(context).apply {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
                    imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    minLines = 2
                    isSaveEnabled = false
                }
            },
            update = {
                it.hint = hint
                it.setTextColor(color)
                it.setHintTextColor(hintColor)
            }
        )
    }
}
