package com.flexyboard.app.ui

import android.view.inputmethod.EditorInfo
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.flexyboard.app.R
import com.flexyboard.app.engine.DictionaryResult
import com.flexyboard.app.engine.Languages
import com.flexyboard.app.engine.MAX_WORD_LENGTH
import com.flexyboard.app.engine.WordOrigin
import com.flexyboard.app.ui.theme.Design
import java.io.IOException

/** Keep text entered into settings out of whichever IME is handling these fields. */
@Composable
internal fun WithoutWordLearning(content: @Composable () -> Unit) {
    InterceptPlatformTextInput(
        interceptor = { request, next ->
            next.startInputMethod { info ->
                request.createInputConnection(info).also {
                    info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
            }
        },
        content = content
    )
}

@Composable
internal fun PersonalDictionaryScreen(
    state: DictionaryUiState,
    activeTag: String,
    actions: LanguageActions
) {
    var tag by rememberSaveable { mutableStateOf(activeTag) }
    var selected by rememberSaveable(tag) { mutableStateOf<List<String>>(arrayListOf()) }
    var selecting by rememberSaveable(tag) { mutableStateOf(false) }
    var deletion by rememberSaveable(tag) { mutableStateOf<String?>(null) }
    var editing by rememberSaveable(tag) { mutableStateOf<String?>(null) }
    val search = rememberTextFieldState()
    LifecycleResumeEffect(tag) {
        actions.dictionary(tag, null)
        onPauseOrDispose { }
    }

    val query = search.text.toString().trim()
    val current = state.takeIf { it.tag == tag }
    val all = current?.entries.orEmpty()
    val words = remember(all, query) {
        all.keys.filter { it.contains(query, ignoreCase = true) }.sortedWith(String.CASE_INSENSITIVE_ORDER)
    }
    val busy = current == null || current.busy
    val enabled = !busy && !current.error
    val activeSelection = remember(selected, all) { selected.filter { it in all }.toHashSet() }
    val resolver = LocalContext.current.contentResolver
    var transferTag by rememberSaveable { mutableStateOf(activeTag) }
    val exportWords = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val language = transferTag
        if (uri != null) actions.dictionary(language) { dictionary ->
            val bytes = buildString {
                appendLine("Flexyboard-words-v1 " + language)
                dictionary.entries().filterValues { it == WordOrigin.MANUAL }.keys.sorted().forEach { appendLine(it) }
            }
            resolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use { it.write(bytes) }
                ?: throw IOException("Document unavailable")
            null
        }
    }
    val importWords = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val language = transferTag
        if (uri != null) actions.dictionary(language) { dictionary ->
            val data = resolver.openInputStream(uri)?.use { stream ->
                val buffer = ByteArray(4096)
                val output = java.io.ByteArrayOutputStream()
                while (output.size() <= 256 * 1024) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
                ?: throw IOException("Document unavailable")
            if (data.size > 256 * 1024) DictionaryResult.INVALID
            else {
                val lines = data.decodeToString().lineSequence().iterator()
                if (!lines.hasNext() || lines.next() != "Flexyboard-words-v1 " + language) DictionaryResult.INVALID
                else dictionary.importManual(lines.asSequence().filter { it.isNotBlank() }.toSet())
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(Design.gap)) {
        SettingChoices(Languages.all.map { it.tag }, tag, label = { stringResource(languageLabel(it)) },
            select = { tag = it })
        WithoutWordLearning {
            OutlinedTextField(
                state = search, modifier = Modifier.fillMaxWidth(), lineLimits = TextFieldLineLimits.SingleLine,
                label = { Text(stringResource(R.string.search_dictionary)) },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false)
            )
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (current?.error == true) {
            BodyNote(stringResource(R.string.dictionary_storage_error))
            TextButton(onClick = { actions.dictionary(tag, null) }) { Text(stringResource(R.string.retry_action)) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Design.gap)) {
            if (selecting) {
                TextButton(onClick = {
                    selecting = false
                    selected = arrayListOf()
                }) { Text(stringResource(R.string.cancel_action)) }
                TextButton(enabled = enabled && words.isNotEmpty(), onClick = {
                    selected = ArrayList((selected + words).distinct())
                }) { Text(stringResource(R.string.dictionary_select_visible)) }
                Button(enabled = enabled && activeSelection.isNotEmpty(), onClick = { deletion = "selection" }) {
                    Text(stringResource(R.string.dictionary_delete_count, activeSelection.size))
                }
            } else {
                Button(enabled = enabled, onClick = { editing = "" }) { Text(stringResource(R.string.dictionary_add)) }
                TextButton(enabled = enabled && all.isNotEmpty(), onClick = { selecting = true }) {
                    Text(stringResource(R.string.dictionary_select))
                }
                TextButton(enabled = enabled && (all.isNotEmpty() || com.flexyboard.app.BuildConfig.KOTLIN_ENGINE),
                    onClick = { deletion = "all" }) {
                    Text(stringResource(R.string.dictionary_clear))
                }
                TextButton(enabled = enabled && WordOrigin.MANUAL in all.values, onClick = {
                    transferTag = tag
                    exportWords.launch("flexyboard-words-" + tag + ".txt")
                }) { Text(stringResource(R.string.dictionary_export)) }
                if (com.flexyboard.app.BuildConfig.KOTLIN_ENGINE) TextButton(enabled = enabled, onClick = {
                    transferTag = tag
                    importWords.launch(arrayOf("text/plain"))
                }) { Text(stringResource(R.string.dictionary_import)) }
            }
        }
        BodyNote(stringResource(R.string.dictionary_word_count, all.size))
        if (enabled && words.isEmpty()) BodyNote(stringResource(
            if (all.isEmpty()) R.string.dictionary_empty else R.string.dictionary_no_results
        ))
            }
        }
        items(words, key = { it }) { word ->
                val origin = all.getValue(word)
                val checked = word in activeSelection
                val toggle = {
                    selected = ArrayList(if (checked) selected - word else selected + word)
                }
                ListItem(
                    supportingContent = { BodyNote(stringResource(when (origin) {
                        WordOrigin.EXISTING -> R.string.dictionary_origin_existing
                        WordOrigin.MANUAL -> R.string.dictionary_origin_manual
                        WordOrigin.LEARNED -> R.string.dictionary_origin_learned
                    })) },
                    modifier = if (selecting) {
                        Modifier.toggleable(checked, enabled = enabled, role = Role.Checkbox,
                            onValueChange = { toggle() })
                    } else Modifier.clickable(enabled = enabled) { editing = word },
                    leadingContent = if (selecting) {
                        { Checkbox(checked, onCheckedChange = null) }
                    } else null,
                    trailingContent = if (!selecting) {
                        { TextButton(enabled = enabled, onClick = {
                            selected = arrayListOf(word)
                            deletion = "single"
                        }) { Text(stringResource(R.string.dictionary_delete)) } }
                    } else null
                ) { Text(word) }
        }
    }

    editing?.let { old ->
        key(tag, old) {
            DictionaryWordDialog(old, current, onClose = { editing = null }, onSave = { word ->
                actions.dictionary(tag) { it.save(word, old.ifEmpty { null }) }
            })
        }
    }
    deletion?.let { mode ->
        val clear = mode == "all"
        val dismiss = {
            if (!selecting) selected = arrayListOf()
            deletion = null
        }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(if (clear) R.string.dictionary_clear else R.string.dictionary_delete)) },
            text = {
                Text(stringResource(
                    if (clear) R.string.dictionary_clear_confirm else R.string.dictionary_delete_confirm,
                    if (clear) all.size else activeSelection.size, stringResource(languageLabel(tag))
                ))
            },
            confirmButton = {
                TextButton(onClick = {
                    val targets = activeSelection.toSet()
                    actions.dictionary(tag) {
                        if (clear) it.clear() else it.remove(targets)
                        null
                    }
                    selecting = false
                    dismiss()
                }) { Text(stringResource(R.string.dictionary_delete)) }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel_action)) } }
        )
    }
}

@Composable
private fun DictionaryWordDialog(
    previous: String,
    state: DictionaryUiState?,
    onClose: () -> Unit,
    onSave: (String) -> Unit
) {
    val field = rememberTextFieldState(previous)
    var submittedWord by rememberSaveable { mutableStateOf<String?>(null) }
    val busy = state?.busy == true
    val result = state?.result
    val currentWord = field.text.toString()
    val showResult = submittedWord == currentWord && !busy
    LaunchedEffect(submittedWord, result, busy) {
        if (submittedWord != null && result == DictionaryResult.SAVED && !busy) onClose()
    }
    val error = if (showResult) when (result) {
        DictionaryResult.INVALID -> R.string.dictionary_invalid
        DictionaryResult.DUPLICATE -> R.string.dictionary_duplicate
        DictionaryResult.MISSING -> R.string.dictionary_missing
        DictionaryResult.FULL -> R.string.dictionary_full
        else -> if (state?.error == true) R.string.dictionary_storage_error else null
    } else null
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(stringResource(if (previous.isEmpty()) R.string.dictionary_add else R.string.dictionary_edit)) },
        text = {
            WithoutWordLearning {
                OutlinedTextField(
                    state = field, modifier = Modifier.fillMaxWidth(), lineLimits = TextFieldLineLimits.SingleLine,
                    label = { Text(stringResource(R.string.dictionary_word)) },
                    supportingText = error?.let { { Text(stringResource(it)) } },
                    isError = error != null,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    inputTransformation = InputTransformation.maxLengthReject(MAX_WORD_LENGTH)
                )
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && currentWord.isNotEmpty(), onClick = {
                submittedWord = currentWord
                onSave(currentWord)
            }) { Text(stringResource(R.string.dictionary_save)) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onClose) { Text(stringResource(R.string.cancel_action)) }
        }
    )
}
