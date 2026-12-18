package com.flexyboard.app.comparison

import android.content.ClipDescription
import android.content.ContextWrapper
import android.os.PersistableBundle
import android.text.InputType
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.SurroundingText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.flexyboard.app.editor.InputConnectionPort
import com.flexyboard.app.extensions.ClipboardCollection
import com.flexyboard.app.extensions.ClipRetention
import com.flexyboard.app.extensions.SavedTextStore
import com.flexyboard.app.extensions.Snippet
import com.flexyboard.app.extensions.SnippetKind
import com.flexyboard.app.ime.FieldPolicies
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SavedTextContractTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun sensitiveAndNonTextClipsAreRejected() {
        val plain = ClipDescription("synthetic", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN))
        assertTrue(ClipboardCollection.accepts(plain))
        plain.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        assertFalse(ClipboardCollection.accepts(plain))
        assertFalse(ClipboardCollection.accepts(ClipDescription("synthetic", arrayOf("text/uri-list"))))
    }

    @Test fun ownedLegacyQueriesAreBoundedAndNeverSynthesizeMissingText() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val view = View(context)
            var before: String? = "abc"
            var after: String? = "xyz"
            var selected: String? = "👨‍👩‍👧‍👦"
            var owner: InputConnection? = object : BaseInputConnection(view, false) {
                override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? = null
                override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? = null
                override fun getTextBeforeCursor(n: Int, flags: Int) = before
                override fun getTextAfterCursor(n: Int, flags: Int) = after
                override fun getSelectedText(flags: Int) = selected
            }
            var selection = 3 to (3 + checkNotNull(selected).length)
            val port = InputConnectionPort(context, { owner }, {}, observedSelection = { selection })
            assertEquals("abc${selected}xyz", port.snapshot()?.text)
            selected = null
            assertNull(port.snapshot())
            assertEquals(selection.first, port.trackpadBounds()?.selectionStart)
            selection = 3 to 3
            after = null
            assertNull(port.snapshot())
            after = ""
            before = "abc"
            assertEquals("abc", port.snapshot()?.text)
            owner = null
            assertNull(port.snapshot())
            assertNull(port.trackpadBounds())
        }
    }

    @Test fun editorPolicySeparatesSearchCompletionAndPrivateMessaging() {
        val search = EditorInfo().apply {
            inputType = 0x2a0001
            imeOptions = 0x10000003
        }
        val searchPolicy = FieldPolicies.from(search)
        assertEquals(0, searchPolicy.action)
        assertEquals(5, searchPolicy.textType)
        assertEquals(1, searchPolicy.correction)
        assertFalse(searchPolicy.showCandidates)
        assertFalse(searchPolicy.autoCorrecting)
        assertFalse(searchPolicy.privateField)

        val messaging = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE or
                InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        val messagePolicy = FieldPolicies.from(messaging)
        assertEquals(3, messagePolicy.action)
        assertTrue(messagePolicy.privateField)
        assertTrue(messagePolicy.allowComposing)
        assertTrue(messagePolicy.autoCorrecting)
        assertFalse(messagePolicy.showCandidates)

        val completion = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE
        }
        val completionPolicy = FieldPolicies.from(completion)
        assertFalse(completionPolicy.showCandidates)
        assertFalse(completionPolicy.autoCorrecting)
        assertTrue(completionPolicy.allowComposing)
    }

    @Test fun encryptedFilesPreserveConcurrentUpdatesAcrossStoreInstances() {
        val folder = Files.createTempDirectory(context.cacheDir.toPath(), "saved-text-test").toFile()
        val isolated = object : ContextWrapper(context) {
            override fun getNoBackupFilesDir() = folder
        }
        val store = SavedTextStore(isolated, now = { 1_000L })
        val executor = Executors.newFixedThreadPool(2)
        try {
            store.history { it.copy(enabled = true, retention = ClipRetention.MANUAL) }
            val ready = CountDownLatch(1)
            val first = executor.submit {
                ready.await()
                store.history { it.record("synthetic first", 500L) }
            }
            val second = executor.submit {
                ready.await()
                SavedTextStore(isolated, now = { 1_000L }).history { it.record("synthetic second", 900L) }
            }
            ready.countDown()
            first.get()
            second.get()
            assertEquals(listOf("synthetic second", "synthetic first"), store.history().clips.map { it.text })
            store.history(admitted = { false }) { it.record("revoked", 999L) }
            assertFalse(store.history().clips.any { it.text == "revoked" })
            val snippet = Snippet("test", "Fixture", "synthetic 👨‍👩‍👧‍👦\ntext", SnippetKind.PHRASE, true, 1L)
            store.snippets { it + snippet }
            assertEquals(listOf(snippet), SavedTextStore(isolated).snippets())
            assertFalse(folder.resolve("snippets-v1.enc").readBytes().decodeToString().contains("synthetic"))
            assertFalse(folder.resolve("clipboard-v1.enc").readBytes().decodeToString().contains("synthetic"))
            store.snippets { emptyList() }
            store.history { it.copy(enabled = false) }
            assertTrue(store.snippets().isEmpty())
            assertTrue(store.history().clips.isEmpty())
        } finally {
            executor.shutdownNow()
            folder.deleteRecursively()
        }
    }
}
