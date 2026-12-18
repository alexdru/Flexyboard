package com.flexyboard.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.flexyboard.app.R
import com.flexyboard.app.extensions.ClipHistory
import com.flexyboard.app.extensions.ClipRetention
import com.flexyboard.app.extensions.MAX_PINNED_CLIPS
import com.flexyboard.app.extensions.MAX_SAVED_TEXT
import com.flexyboard.app.extensions.MAX_SNIPPETS
import com.flexyboard.app.extensions.SavedTextStore
import com.flexyboard.app.extensions.Snippet
import com.flexyboard.app.extensions.SnippetKind
import com.flexyboard.app.extensions.savedTextPreview
import com.flexyboard.app.extensions.validSavedText
import com.flexyboard.app.ui.theme.Design
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class SavedTextSettingsModel(private val store: SavedTextStore) : ViewModel() {
    data class Data<T>(val value: T, val busy: Boolean = true, val error: Boolean = false)

    private val lock = Mutex()
    private val history = MutableStateFlow(Data(ClipHistory()))
    private val snippets = MutableStateFlow(Data(emptyList<Snippet>()))
    val historyState = history.asStateFlow()
    val snippetState = snippets.asStateFlow()

    fun history(change: (ClipHistory) -> ClipHistory = { it }) =
        update(history) { store.history(change = change) }

    fun snippets(change: (List<Snippet>) -> List<Snippet> = { it }, done: () -> Unit = {}) =
        update(snippets, done) { store.snippets(change) }

    private fun <T> update(state: MutableStateFlow<Data<T>>, done: () -> Unit = {}, run: () -> T) {
        viewModelScope.launch {
            lock.withLock {
                state.value = state.value.copy(busy = true, error = false)
                val value = try { withContext(Dispatchers.IO) { run() } }
                    catch (_: IOException) { null }
                state.value = if (value == null) state.value.copy(busy = false, error = true)
                    else Data(value, busy = false)
                if (value != null) done()
            }
        }
    }
}

@Composable
internal fun ClipboardSettings(model: SavedTextSettingsModel) {
    val data by model.historyState.collectAsStateWithLifecycle()
    val history = data.value
    var confirmation by remember { mutableStateOf<Int?>(null) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var onlyPinned by remember { mutableStateOf(false) }
    val query = remember { TextFieldState() }
    LifecycleResumeEffect(model) {
        model.history()
        onPauseOrDispose { }
    }
    val ready = !data.busy && !data.error
    val clipRows = history.clips.filter {
        (!onlyPinned || it.pinned) && it.text.contains(query.text, ignoreCase = true)
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Design.gap)) {
        item {
            SettingGroup {
                if (ready) SettingSwitch(stringResource(R.string.clip_enable), history.enabled, description =
                    stringResource(R.string.clip_privacy), onChange = { enabled ->
                        if (enabled) model.history { it.copy(enabled = true) }
                        else confirmation = R.string.clip_disable
                    })
                else SavedTextStatus(data, reload = { model.history() })
            }
        }
        if (history.enabled) {
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Design.gap)) {
                    SavedTextChoice(R.string.clip_retention, history.retention, ClipRetention.entries,
                        { stringResource(it.label) }) { retention -> model.history { it.copy(retention = retention) } }
                    SavedTextChoice(R.string.clip_limit, history.limit, listOf(20, 50, 100), { it.toString() }) { limit ->
                        model.history { it.copy(limit = limit) }
                    }
                }
            }
            item {
                if (ready) SettingGroup {
                    SettingSwitch(stringResource(R.string.clip_deduplicate), history.deduplicate,
                        { enabled -> model.history { it.copy(deduplicate = enabled) } })
                }
                SavedTextSearch(query)
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Design.gap)) {
                    FilterChip(onlyPinned, { onlyPinned = !onlyPinned }, { Text(stringResource(R.string.clip_pinned)) })
                    TextButton(onClick = { confirmation = R.string.clip_clear_recent },
                        enabled = ready && history.clips.any { !it.pinned }) { Text(stringResource(R.string.clip_clear_recent)) }
                    TextButton(onClick = { confirmation = R.string.clip_clear_all },
                        enabled = ready && history.clips.isNotEmpty()) { Text(stringResource(R.string.clip_clear_all)) }
                    if (selected.isNotEmpty()) TextButton(
                        onClick = { confirmation = R.string.saved_text_delete_selected }, enabled = ready
                    ) { Text(stringResource(R.string.saved_text_delete_selected)) }
                }
            }
            if (clipRows.isEmpty()) item {
                BodyNote(stringResource(if (query.text.isEmpty()) R.string.clip_empty else R.string.saved_text_no_results))
            }
            items(clipRows, key = { it.id }) { clip ->
                SettingGroup {
                    ListItem(headlineContent = {
                        Text(savedTextPreview(clip.text.trimStart()), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Design.gap)) {
                        FilterChip(clip.id in selected, {
                            selected = if (clip.id in selected) selected - clip.id else selected + clip.id
                        }, { Text(stringResource(R.string.saved_text_select)) })
                        TextButton(onClick = { model.history { it.togglePin(clip.id) } }, enabled = ready &&
                            (clip.pinned || history.clips.count { it.pinned } < MAX_PINNED_CLIPS)) {
                            Text(stringResource(if (clip.pinned) R.string.clip_unpin else R.string.clip_pin))
                        }
                        TextButton(onClick = {
                            selected = selected - clip.id
                            model.history { it.copy(clips = it.clips.filterNot { row -> row.id == clip.id }) }
                        }, enabled = ready) { Text(stringResource(R.string.saved_text_delete)) }
                    }
                }
            }
        }
    }
    confirmation?.let { action ->
        SavedTextConfirm(if (action == R.string.clip_disable) action else R.string.clip_clear_question,
            { confirmation = null }) {
            val ids = selected
            confirmation = null
            selected = emptySet()
            model.history {
                when (action) {
                    R.string.clip_disable -> it.copy(enabled = false, clips = emptyList())
                    R.string.clip_clear_all -> it.copy(clips = emptyList())
                    R.string.clip_clear_recent -> it.copy(clips = it.clips.filter { clip -> clip.pinned })
                    else -> it.copy(clips = it.clips.filterNot { clip -> clip.id in ids })
                }
            }
        }
    }
}

@Composable
internal fun SnippetsSettings(model: SavedTextSettingsModel) {
    val data by model.snippetState.collectAsStateWithLifecycle()
    val query = remember { TextFieldState() }
    var open by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<Snippet?>(null) }
    var delete by remember { mutableStateOf<String?>(null) }
    LifecycleResumeEffect(model) {
        model.snippets()
        onPauseOrDispose { }
    }
    val snippets = data.value
    val grouped = snippets.filter {
        it.title.contains(query.text, true) || it.text.contains(query.text, true)
    }.groupBy { it.kind }

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Design.gap)) {
        item {
            BodyNote(stringResource(R.string.snippet_privacy))
            SavedTextStatus(data, reload = { model.snippets() })
        }
        item { SavedTextSearch(query) }
        item {
            Button(onClick = { draft = null; open = true }, enabled = snippets.size < MAX_SNIPPETS && !data.error) {
                Text(stringResource(R.string.snippet_add))
            }
            if (snippets.size >= MAX_SNIPPETS) BodyNote(stringResource(R.string.saved_text_limit))
        }
        for (kind in SnippetKind.entries) {
            val group = grouped[kind] ?: continue
            item(key = kind.name) { Heading(stringResource(kind.label)) }
            items(group, key = { it.id }) { snippet ->
                val siblings = snippets.filter { it.kind == kind }
                val index = siblings.indexOf(snippet)
                SettingGroup {
                    ListItem(headlineContent = { Text(snippet.title) }, supportingContent = {
                        Text(snippet.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Design.gap)) {
                        TextButton(onClick = { draft = snippet; open = true }) { Text(stringResource(R.string.snippet_edit)) }
                        TextButton(onClick = {
                            draft = snippet.copy(id = "")
                            open = true
                        }, enabled = snippets.size < MAX_SNIPPETS) { Text(stringResource(R.string.snippet_duplicate)) }
                        TextButton(onClick = { delete = snippet.id }) { Text(stringResource(R.string.saved_text_delete)) }
                        TextButton(onClick = { model.snippets({ moveSnippet(it, snippet.id, -1) }) },
                            enabled = index > 0) { Text(stringResource(R.string.snippet_up)) }
                        TextButton(onClick = { model.snippets({ moveSnippet(it, snippet.id, 1) }) },
                            enabled = index in 0 until siblings.lastIndex) { Text(stringResource(R.string.snippet_down)) }
                    }
                    SettingSwitch(stringResource(R.string.snippet_quick), snippet.favorite, { favorite ->
                        model.snippets({ rows -> rows.map {
                            if (it.id == snippet.id) it.copy(favorite = favorite, modified = System.currentTimeMillis()) else it
                        } })
                    })
                }
            }
        }
    }
    if (open) SnippetEditor(draft, data.busy, data.error, { open = false }) { title, value, kind, quick ->
        val id = draft?.id.orEmpty()
        val entry = Snippet(id.ifEmpty { UUID.randomUUID().toString() }, title, value, kind, quick, System.currentTimeMillis())
        model.snippets({ rows ->
            if (id.isEmpty()) rows + entry else rows.map { if (it.id == id) entry else it }
        }) { open = false }
    }
    delete?.let { id ->
        SavedTextConfirm(R.string.snippet_delete_question, { delete = null }) {
            model.snippets({ it.filterNot { row -> row.id == id } }) { delete = null }
        }
    }
}

private fun moveSnippet(rows: List<Snippet>, id: String, delta: Int): List<Snippet> {
    val from = rows.indexOfFirst { it.id == id }
    if (from < 0) return rows
    val siblings = rows.indices.filter { rows[it].kind == rows[from].kind }
    val to = siblings.getOrNull(siblings.indexOf(from) + delta) ?: return rows
    return rows.toMutableList().apply { this[from] = rows[to]; this[to] = rows[from] }
}

@Composable
private fun SnippetEditor(
    initial: Snippet?,
    busy: Boolean,
    error: Boolean,
    dismiss: () -> Unit,
    save: (String, String, SnippetKind, Boolean) -> Unit
) {
    val title = remember { TextFieldState(initial?.title.orEmpty()) }
    val text = remember { TextFieldState(initial?.text.orEmpty()) }
    var kind by remember { mutableStateOf(initial?.kind ?: SnippetKind.CUSTOM) }
    var quick by remember { mutableStateOf(initial?.favorite ?: false) }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = dismiss,
        title = { Text(stringResource(if (initial?.id.isNullOrEmpty()) R.string.snippet_add else R.string.snippet_edit)) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Design.gap)) {
                if (error) item { BodyNote(stringResource(R.string.saved_text_error)) }
                item {
                    WithoutWordLearning {
                        OutlinedTextField(title, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.snippet_title)) },
                            lineLimits = TextFieldLineLimits.SingleLine,
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                            inputTransformation = InputTransformation.maxLengthReject(80))
                    }
                }
                item {
                    WithoutWordLearning {
                        OutlinedTextField(text, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.snippet_body)) },
                            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 2, maxHeightInLines = 5),
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                            inputTransformation = InputTransformation.maxLengthReject(MAX_SAVED_TEXT))
                    }
                }
                item {
                    SavedTextChoice(R.string.snippet_category, kind, SnippetKind.entries, { stringResource(it.label) }) { kind = it }
                    SettingSwitch(stringResource(R.string.snippet_quick), quick, { quick = it })
                }
            }
        },
        confirmButton = {
            Button(enabled = !busy && title.text.isNotBlank() && validSavedText(text.text),
                onClick = { save(title.text.toString().trim(), text.text.toString(), kind, quick) }) {
                Text(stringResource(R.string.saved_text_save))
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.saved_text_cancel)) } }
    )
}

@Composable
private fun SavedTextSearch(query: TextFieldState) {
    WithoutWordLearning {
        OutlinedTextField(query, Modifier.fillMaxWidth(), lineLimits = TextFieldLineLimits.SingleLine,
            label = { Text(stringResource(R.string.saved_text_search)) },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            inputTransformation = InputTransformation.maxLengthReject(64))
    }
}

@Composable
private fun SavedTextStatus(data: SavedTextSettingsModel.Data<*>, reload: () -> Unit) {
    if (data.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (data.error) {
        BodyNote(stringResource(R.string.saved_text_error))
        TextButton(onClick = reload) { Text(stringResource(R.string.retry_action)) }
    }
}

@Composable
private fun SavedTextConfirm(title: Int, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss, title = { Text(stringResource(title)) },
        confirmButton = { Button(onClick = confirm) { Text(stringResource(R.string.saved_text_delete)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.saved_text_cancel)) } }
    )
}

@Composable
private fun <T> SavedTextChoice(title: Int, chosen: T, values: List<T>, label: @Composable (T) -> String, choose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        TextButton(onClick = { open = true }) { Text(stringResource(title) + " · " + label(chosen)) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            values.forEach { value ->
                DropdownMenuItem(text = { Text(label(value)) }, onClick = {
                    open = false
                    choose(value)
                })
            }
        }
    }
}
