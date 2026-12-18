package com.flexyboard.app.extensions

import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.os.FileObserver
import android.provider.Settings
import com.flexyboard.app.editor.EditorLease
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SavedTextIme(
    private val context: Context,
    private val scope: CoroutineScope,
    private val owner: () -> EditorLease?,
    private val field: () -> ExtensionContext,
    private val changed: () -> Unit,
    private val failed: () -> Unit
) {
    private val store = SavedTextStore(context)
    private var reload: Job? = null
    var history = ClipHistory()
        private set
    var snippets: List<Snippet> = emptyList()
        private set

    private val imeId = ComponentName(context, context.javaClass).flattenToShortString()
    private val collection = ClipboardCollection(context.getSystemService(ClipboardManager::class.java),
        owner, { history.enabled && field().collectClips && isSelected() }) { text, timestamp, admission ->
        scope.launch {
            val result = access {
                store.history(admitted = { admission.active }) { before ->
                    if (admission.active) before.record(text, timestamp) else before
                }
            }
            if (admission.active && result != null) refresh()
        }
    }

    private val observer = object : FileObserver(store.directory, MOVED_TO or DELETE) {
        override fun onEvent(event: Int, path: String?) {
            if (path == "clipboard-v1.enc" || path == "snippets-v1.enc") scope.launch { refresh() }
        }
    }

    fun start() {
        observer.startWatching()
        refresh()
    }

    fun stop() {
        collection.stop()
        observer.stopWatching()
        reload?.cancel()
        history = ClipHistory()
        snippets = emptyList()
    }

    fun refresh() {
        val lease = owner() ?: return
        if (!field().savedText) return
        reload?.cancel()
        reload = scope.launch {
            val nextHistory = access { store.history() } ?: ClipHistory()
            val nextSnippets = access { store.snippets() }.orEmpty()
            if (!lease.matches(owner()) || !field().savedText) return@launch
            val enableChanged = nextHistory.enabled != history.enabled
            val contentChanged = nextHistory != history || nextSnippets != snippets
            history = nextHistory
            snippets = nextSnippets
            if (enableChanged) collection.start()
            if (contentChanged) changed()
        }
    }

    fun insert(lease: EditorLease, page: ExtensionPageId, id: String, commit: (String) -> Unit) {
        if (!lease.matches(owner()) || !field().savedText) return
        scope.launch {
            val text = access {
                if (page == ExtensionPageId.CLIPBOARD) store.history().clips.firstOrNull { it.id == id }?.text
                else store.snippets().firstOrNull { it.id == id }?.text
            }
            if (!lease.matches(owner()) || !field().savedText) return@launch
            if (text == null) { failed(); refresh() } else commit(text)
        }
    }

    fun edit(lease: EditorLease, change: (ClipHistory) -> ClipHistory, applied: () -> Unit) {
        if (!lease.matches(owner()) || !field().savedText) return
        scope.launch {
            val result = access { store.history(change = change) }
            if (!lease.matches(owner())) return@launch
            if (result == null) failed() else applied()
            refresh()
        }
    }

    private fun isSelected(): Boolean =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) == imeId

    private suspend fun <T> access(block: () -> T): T? = withContext(Dispatchers.IO) {
        try { block() } catch (_: IOException) { null }
    }
}
