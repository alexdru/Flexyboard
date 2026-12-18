package com.flexyboard.editorfixture

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.provider.Settings
import android.text.SpanWatcher
import android.text.Spannable
import android.text.Spanned
import android.text.style.SuggestionSpan
import android.view.inputmethod.InputMethodManager
import android.view.textservice.SentenceSuggestionsInfo
import android.view.textservice.SpellCheckerSession
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo
import android.view.textservice.TextServicesManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Synthetic framework and actual EditText evidence. Both IMEs see the same corpus. */
internal class SpellingSuite(private val test: Instrumentation, private val name: String) {
    private val sentences = listOf(
        "Hello Keyboard Application Development Helo Keybaord Applicaton",
        "Привет Клавиатура Приложение Разработка Проверка Корректность Првиет Клавиатра Преложение Приложние",
        "Hello привет клавиатурой разработчики ёлка Елена из-за don't 2026 https://example.test test@example.test"
    )

    fun run() {
        val result = JSONObject()
        var success = false
        try {
            check(android.os.Build.HARDWARE == "ranchu" && android.os.Build.VERSION.SDK_INT == 37)
            val activity = test.startActivitySync(Intent(test.targetContext, EditorActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as EditorActivity
            val services = activity.getSystemService(TextServicesManager::class.java)
            val imm = activity.getSystemService(InputMethodManager::class.java)
            val resolver = activity.contentResolver
            result.put("ime", Settings.Secure.getString(resolver, Settings.Secure.DEFAULT_INPUT_METHOD))
                .put("systemLocale", android.content.res.Resources.getSystem().configuration.locales.toLanguageTags())
                .put("appLocale", activity.resources.configuration.locales.toLanguageTags())
                .put("checker", services.currentSpellCheckerInfo?.id)
                .put("checkerEnabled", services.isSpellCheckerEnabled)
                .put("selectedCheckerSubtype", Settings.Secure.getString(resolver, "selected_spell_checker_subtype"))
            val ready = CountDownLatch(1)
            val reportedSpans = CountDownLatch(1)
            val text = sentences.joinToString(". ") + ". "
            test.runOnMainSync {
                activity.select("multiline")
                val edit = checkNotNull(activity.plain)
                edit.requestFocus()
                edit.viewTreeObserver.addOnGlobalLayoutListener {
                    if (edit.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true) ready.countDown()
                }
                activity.window.insetsController?.show(android.view.WindowInsets.Type.ime())
                edit.text.setSpan(object : SpanWatcher {
                    override fun onSpanAdded(text: Spannable, what: Any, start: Int, end: Int) {
                        if (what is SuggestionSpan) reportedSpans.countDown()
                    }
                    override fun onSpanChanged(text: Spannable, what: Any, oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int) = Unit
                    override fun onSpanRemoved(text: Spannable, what: Any, start: Int, end: Int) = Unit
                }, 0, 0, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
            }
            result.put("imeVisible", ready.await(5, TimeUnit.SECONDS))
            result.put("imeLocale", imm.currentInputMethodSubtype?.languageTag)
            result.put("imeSubtype", imm.currentInputMethodSubtype?.hashCode())
            val spelling = JSONArray()
            spelling.put(checker(services, null, true))
            spelling.put(checker(services, Locale.US, false))
            spelling.put(checker(services, Locale.forLanguageTag("ru-RU"), false))
            result.put("spelling", spelling)
            test.runOnMainSync {
                val edit = checkNotNull(activity.plain)
                result.put("inputType", edit.inputType).put("imeOptions", edit.imeOptions)
                edit.text.replace(0, edit.length(), text)
                edit.setSelection(edit.length())
                // TextView resolves its TextServices locale asynchronously. Drive
                // user-like changes across frames so the newly opened session sees the corpus.
                var attempts = 0
                val frame = android.view.Choreographer.getInstance()
                fun recheck() {
                    if (reportedSpans.count > 0 && attempts++ < 10) {
                        edit.text.replace(0, edit.length(), text)
                        edit.setSelection(edit.length())
                        frame.postFrameCallback { recheck() }
                    }
                }
                frame.postFrameCallback { recheck() }
            }
            result.put("spanCallback", reportedSpans.await(5, TimeUnit.SECONDS))
            test.waitForIdleSync()
            test.runOnMainSync {
                val edit = checkNotNull(activity.plain)
                val editable = edit.text
                val spans = editable.getSpans(0, editable.length, SuggestionSpan::class.java)
                    .map { span ->
                        val start = editable.getSpanStart(span)
                        val end = editable.getSpanEnd(span)
                        JSONObject().put("start", start).put("end", end).put("flags", span.flags)
                            .put("word", text.substring(start, end)).put("locale", span.localeObject?.toLanguageTag())
                            .put("suggestions", JSONArray(span.suggestions.toList()))
                    }
                result.put("editText", JSONObject().put("textUnchanged", editable.toString() == text)
                    .put("spans", JSONArray(spans)))
            }
            test.uiAutomation.takeScreenshot()?.let { screenshot ->
                File(test.targetContext.filesDir, "$name.png").outputStream().use {
                    screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                screenshot.recycle()
            }
            test.runOnMainSync { activity.finish() }
            success = true
        } catch (failure: Exception) {
            result.put("failure", failure.javaClass.simpleName).put("message", failure.message)
        } finally {
            File(test.targetContext.filesDir, "$name.json").writeText(result.toString(2))
            test.finish(if (success) Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle().apply {
                putString("report", "$name.json")
                putString("status", if (success) "COMPLETE" else "FAILED")
            })
        }
    }

    private fun checker(services: TextServicesManager, locale: Locale?, useSettings: Boolean): JSONObject {
        val row = JSONObject().put("requested", locale?.toLanguageTag() ?: "settings")
        val response = CountDownLatch(1)
        var received: Array<out SentenceSuggestionsInfo>? = null
        val listener = object : SpellCheckerSession.SpellCheckerSessionListener {
            override fun onGetSuggestions(results: Array<out SuggestionsInfo>?) = Unit
            override fun onGetSentenceSuggestions(results: Array<out SentenceSuggestionsInfo>?) {
                received = results
                response.countDown()
            }
        }
        var session: SpellCheckerSession? = null
        test.runOnMainSync { session = services.newSpellCheckerSession(null, locale, listener, useSettings) }
        val checker = session ?: return row.put("session", false)
        try {
            test.runOnMainSync {
                checker.getSentenceSuggestions(sentences.map { TextInfo(it) }.toTypedArray(), 4)
            }
            val started = android.os.SystemClock.elapsedRealtime()
            val completed = response.await(5, TimeUnit.SECONDS)
            return row.put("session", true).put("reply", completed)
                .put("responseWaitMs", android.os.SystemClock.elapsedRealtime() - started).put("words", JSONArray(
                received.orEmpty().mapIndexed { index, sentence ->
                    val text = sentences[index]
                    JSONArray((0 until sentence.suggestionsCount).map { i ->
                        val info = sentence.getSuggestionsInfoAt(i)
                        val start = sentence.getOffsetAt(i)
                        val length = sentence.getLengthAt(i)
                        JSONObject().put("start", start).put("length", length)
                            .put("word", text.substring(start, start + length))
                            .put("attributes", info.suggestionsAttributes).put("suggestions", JSONArray(
                                (0 until info.suggestionsCount).map(info::getSuggestionAt)
                            ))
                    })
                }
            ))
        } finally {
            test.runOnMainSync { checker.close() }
        }
    }
}
