package com.flexyboard.app.comparison

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.flexyboard.app.engine.KeyboardSettingsStore
import com.flexyboard.app.extensions.ExtensionSettings
import com.flexyboard.app.extensions.ExtensionPageId
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExtensionsRuntimeTest {
    private val runner: Instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val ime get() = android.content.ComponentName(runner.targetContext,
        com.flexyboard.app.ime.KeyboardService::class.java).flattenToShortString()
    private lateinit var ui: UiAutomation
    private lateinit var activity: ComparisonActivity
    private lateinit var evidence: File

    @Test fun pageGesturesAndEditorActionsUseRealIme() {
        check(android.os.Build.HARDWARE == "ranchu")
        ui = runner.uiAutomation
        ui.serviceInfo = ui.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val output = InstrumentationRegistry.getArguments().getString("evidence", "task08a-extensions")
        require(output.matches(Regex("[a-z0-9-]+")))
        evidence = File(runner.targetContext.getExternalFilesDir(null), output).apply { mkdirs() }
        val store = KeyboardSettingsStore(runner.targetContext)
        val before = store.load()
        store.update { it.copy(extensions = ExtensionSettings(wrap = true, defaultPage = ExtensionPageId.EDITING)) }
        val previousIme = shell("settings get secure default_input_method").trim()
        val fallback = shell("ime list -s -a").lineSequence().first {
            it.startsWith("com.google.android.inputmethod.latin/") || it.startsWith("com.android.inputmethod.latin/")
        }
        var fixtureClipboardTimestamp: Long? = null
        try {
            activity = runner.startActivitySync(Intent(runner.targetContext, ComparisonActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ComparisonActivity
            shell("ime set $fallback")
            check(shell("ime set $ime").contains("selected"))
            await { activity.hasWindowFocus() }
            runner.runOnMainSync {
                activity.editor.requestFocus()
                activity.window.insetsController?.show(WindowInsets.Type.ime())
                activity.getSystemService(InputMethodManager::class.java)
                    .showSoftInput(activity.editor, InputMethodManager.SHOW_IMPLICIT)
            }
            find("Select all", "Всё")
            ui.waitForIdle(500, 5000)
            val bounds = bounds(find("Select all", "Всё"))
            val width = activity.resources.displayMetrics.widthPixels
            val bar = Rect(0, bounds.top, width, bounds.bottom)
            val nativeBefore = geometry()
            val modeBefore = snapshot()
            screenshot("editing")
            tap(find("Emoji", "Эмодзи"))
            find("Grinning face", "широко улыбается")
            screenshot("emoji-special-key")
            tap(find("ABC"))
            find("Select all", "Всё")
            assertEquals(nativeBefore, geometry())
            assertEquals(modeBefore.toString(), snapshot().toString())

            swipe(bar, left = true, cancel = true)
            find("Select all", "Всё")
            assertEquals(modeBefore.toString(), snapshot().toString())
            swipe(bar, left = true)
            find("1")
            assertEquals(nativeBefore, geometry())
            assertEquals(modeBefore.toString(), snapshot().toString())
            screenshot("numbers")
            "1234567890".forEach { digit -> tap(find(digit.toString())) }
            await { snapshot().getString("text") == "1234567890" }
            runner.runOnMainSync { activity.editor.setSelection(2, 5) }
            tap(find("7"))
            await { snapshot().getString("text") == "12767890" }

            swipe(bar, left = true)
            find("Open Flexyboard settings", "Открыть настройки Flexyboard")
            screenshot("quick-settings")
            swipe(bar, left = true)
            find("Open emoji catalog", "Открыть каталог эмодзи")
            screenshot("emoji-page")
            swipe(bar, left = true)
            find("Clipboard", "Буфер обмена")
            swipe(bar, left = true)
            find("Snippets", "Шаблоны")
            swipe(bar, left = true)
            assertEquals(nativeBefore, geometry())
            screenshot("predictions")
            swipe(bar, left = true)
            find("Select all", "Всё")
            repeat(4) { swipe(bar, left = false) }
            find("Open emoji catalog", "Открыть каталог эмодзи")
            assertEquals(nativeBefore, geometry())

            val openedAt = SystemClock.uptimeMillis()
            tap(find("Open emoji catalog", "Открыть каталог эмодзи"))
            find("Grinning face", "широко улыбается")
            val openMs = SystemClock.uptimeMillis() - openedAt
            screenshot("emoji-catalog")
            val categories = listOf(
                "Smileys & Emotion" to "Лица и эмоции",
                "People & Body" to "Люди и тело",
                "Animals & Nature" to "Животные и природа",
                "Food & Drink" to "Еда и напитки",
                "Travel & Places" to "Путешествия и места",
                "Activities" to "Занятия",
                "Objects" to "Предметы",
                "Symbols" to "Символы",
                "Flags" to "Флаги"
            )
            val area = bounds(find("Smileys & Emotion", "Лица и эмоции"))
            val tabs = Rect(0, area.top, bar.width(), area.bottom)
            categories.forEachIndexed { index, (english, russian) ->
                if (index == 7) swipe(tabs, left = true)
                val tab = find(english, russian)
                if (index < 7) tap(tab)
                else assertTrue(tab.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                await("Category $english selected") { find(english, russian).isSelected }
            }
            screenshot("emoji-category-flags")
            swipe(tabs, left = false)
            tap(find("Smileys & Emotion", "Лица и эмоции"))
            tap(find("Search emoji", "Поиск эмодзи"))
            val editorBeforeSearch = snapshot().toString()
            "heart".forEach { tap(find(it.toString())) }
            tap(find("Show results", "Показать результаты"))
            ui.waitForIdle(180, 2500)
            val heart = find("red heart", "красное сердце", "❤️")
            screenshot("emoji-search")
            assertEquals(editorBeforeSearch, snapshot().toString())
            tap(heart)
            await { snapshot().getString("text") == "127❤️67890" }
            tap(find("Delete", "Удалить", "⌫"))
            await { snapshot().getString("text") == "12767890" }

            tap(find("heart"))
            tap(find("Search emoji", "Поиск эмодзи"))
            tap(find("RU → EN", "EN → RU"))
            val searchKeyboardTop = bounds(find("ABC")).bottom
            "огонь".forEach { tap(find(it.toString(), below = searchKeyboardTop)) }
            tap(find("Show results", "Показать результаты"))
            ui.waitForIdle(180, 2500)
            val fire = find("🔥")
            screenshot("emoji-search-ru")
            tap(fire)
            await { snapshot().getString("text") == "127🔥67890" }
            tap(find("огонь"))
            tap(find("Recent", "Недавние"))
            find("🔥")
            screenshot("emoji-recents")
            val fireNode = find("🔥")
            assertTrue(fireNode.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
            ui.waitForIdle(180, 2500)
            tap(find("Add to favorites", "Добавить в избранное"))
            tap(find("Favorites", "Избранное"))
            find("🔥")
            screenshot("emoji-favorites")
            tap(find("People & Body", "Люди и тело", "👋"))
            val wave = find("waving hand", "машет рукой")
            assertTrue(wave.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
            ui.waitForIdle(180, 2500)
            find("👋🏽")
            screenshot("emoji-variants")
            tap(find("👋🏽"))
            await { snapshot().getString("text") == "127🔥👋🏽67890" }
            tap(find("Delete", "Удалить", "⌫"))
            await { snapshot().getString("text") == "127🔥67890" }

            fun searchEnglish(query: String, switchFromRussian: Boolean) {
                tap(find("Search emoji", "Поиск эмодзи"))
                if (switchFromRussian) tap(find("RU → EN"))
                query.forEach { letter ->
                    tap(if (letter == ' ') find("Space", "Пробел", "␣") else find(letter.toString()))
                }
                tap(find("Show results", "Показать результаты"))
                ui.waitForIdle(180, 2500)
            }
            searchEnglish("family", switchFromRussian = true)
            tap(find("👨‍👩‍👧‍👦"))
            await("ZWJ family inserted whole") { snapshot().getString("text") == "127🔥👨‍👩‍👧‍👦67890" }
            screenshot("emoji-zwj")
            tap(find("Delete", "Удалить", "⌫"))
            await("ZWJ family removed whole") { snapshot().getString("text") == "127🔥67890" }
            tap(find("family"))
            searchEnglish("united kingdom", switchFromRussian = false)
            tap(find("🇬🇧"))
            tap(find("🇬🇧"))
            await("Two flags inserted whole") { snapshot().getString("text") == "127🔥🇬🇧🇬🇧67890" }
            repeat(2) { tap(find("Delete", "Удалить", "⌫")) }
            await("Both flags removed whole") { snapshot().getString("text") == "127🔥67890" }
            tap(find("ABC"))
            val reopenAt = SystemClock.uptimeMillis()
            tap(find("Open emoji catalog", "Открыть каталог эмодзи"))
            find("Grinning face", "широко улыбается")
            val reopenMs = SystemClock.uptimeMillis() - reopenAt
            tap(find("ABC"))
            find("Open emoji catalog", "Открыть каталог эмодзи")
            repeat(4) { swipe(bar, left = true) }
            tap(find("Select all", "Всё"))
            await {
                val selection = snapshot().getJSONArray("selection")
                selection.getInt(0) == 0 && selection.getInt(1) == 10
            }
            tap(find("Copy", "Копия"))
            tap(find("Cut", "Вырезать"))
            await { snapshot().getString("text").isEmpty() }
            runner.runOnMainSync {
                fixtureClipboardTimestamp = activity.getSystemService(android.content.ClipboardManager::class.java)
                    .primaryClipDescription?.timestamp
            }
            tap(find("Paste", "Вставить"))
            await { snapshot().getString("text") == "127🔥67890" }
            val cursor = find("Move cursor left", "Курсор влево", "←")
            tap(cursor)
            await { snapshot().getJSONArray("selection").getInt(0) == 9 }
            tap(find("Move cursor right", "Курсор вправо", "→"))
            await { snapshot().getJSONArray("selection").getInt(0) == 10 }

            val regular = snapshot()
            val recents = store.load().extensionBar.recents
            val favorites = store.load().extensionBar.favorites
            assertTrue("🔥" in recents)
            assertTrue("🔥" in favorites)
            runner.runOnMainSync {
                activity.other.inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                    android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
                activity.other.requestFocus()
                activity.getSystemService(InputMethodManager::class.java).restartInput(activity.other)
            }
            ui.waitForIdle(350, 5000)
            find("Select all", "Всё")
            swipe(bar, left = true)
            tap(find("9"))
            await("Numeric password accepted 9") {
                var value = ""
                runner.runOnMainSync { value = activity.other.text.toString() }
                value == "9"
            }
            swipe(bar, left = true)
            find("Open Flexyboard settings", "Открыть настройки Flexyboard")
            swipe(bar, left = true)
            find("Select all", "Всё")
            assertEquals(recents, store.load().extensionBar.recents)
            assertEquals(favorites, store.load().extensionBar.favorites)
            assertEquals(regular.getString("text"), snapshot().getString("text"))
            File(evidence, "ime-frames.txt").writeText(shell("dumpsys gfxinfo com.flexyboard.app framestats"))
            File(evidence, "ime-memory.txt").writeText(shell("dumpsys meminfo com.flexyboard.app:ime"))
            val record = JSONObject().put("apkGeometry", nativeBefore)
                .put("extensionBounds", bar.toShortString()).put("firstVisibleCatalogMs", openMs)
                .put("reopenedCatalogMs", reopenMs)
                .put("final", snapshot()).put("complete", true)
            File(evidence, "runtime.json").writeText(record.toString(2))
        } catch (failure: Throwable) {
            screenshot("failed")
            val tree = ui.windows.mapNotNull { it.root }.asSequence().flatMap(::nodes).joinToString("\n") {
                "${it.className} ${bounds(it)} text=${it.text} description=${it.contentDescription} visible=${it.isVisibleToUser} clickable=${it.isClickable} enabled=${it.isEnabled}"
            }
            File(evidence, "failure-tree.txt").writeText(tree)
            File(evidence, "failure-geometry.txt").writeText(shell("dumpsys activity service $ime"))
            throw failure
        } finally {
            if (previousIme.isNotEmpty() && previousIme != "null") shell("ime set $previousIme")
            store.update { it.copy(extensions = before.extensions) }
            if (::activity.isInitialized) runner.runOnMainSync {
                val manager = activity.getSystemService(android.content.ClipboardManager::class.java)
                if (fixtureClipboardTimestamp != null && manager.primaryClipDescription?.timestamp == fixtureClipboardTimestamp)
                    manager.clearPrimaryClip()
                activity.finish()
            }
        }
    }

    @Test fun visualProfilesAndQuickSettingsUseActualIme() {
        check(android.os.Build.HARDWARE == "ranchu")
        ui = runner.uiAutomation
        ui.serviceInfo = ui.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val output = InstrumentationRegistry.getArguments().getString("evidence", "task08a-visual")
        require(output.matches(Regex("[a-z0-9-]+")))
        evidence = File(runner.targetContext.getExternalFilesDir(null), output).apply { mkdirs() }
        val store = KeyboardSettingsStore(runner.targetContext)
        val before = store.load()
        val previousIme = shell("settings get secure default_input_method").trim()
        val fallback = shell("ime list -s -a").lineSequence().first {
            it.startsWith("com.google.android.inputmethod.latin/") || it.startsWith("com.android.inputmethod.latin/")
        }
        val fixture = runner.startActivitySync(Intent(runner.targetContext, RetainedLifecycleEditorActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as RetainedLifecycleEditorActivity
        val theme = com.flexyboard.app.engine.KeyboardTheme.FLEXYBOARD
        try {
            store.update {
                it.copy(extensions = ExtensionSettings(defaultPage = ExtensionPageId.EDITING), autocorrection = true,
                    swipeSensitivity = com.flexyboard.app.engine.SwipeSensitivity.STANDARD,
                    appearance = it.appearance.copy(theme = theme, heightPercent = 80),
                    haptics = it.haptics.copy(enabled = true))
            }
            shell("ime set $fallback")
            check(shell("ime set $ime").contains("selected"))
            await { fixture.hasWindowFocus() }
            fun showEditor() {
                runner.runOnMainSync {
                    fixture.first.requestFocus()
                    val manager = fixture.getSystemService(InputMethodManager::class.java)
                    manager.restartInput(fixture.first)
                    fixture.window.insetsController?.show(WindowInsets.Type.ime())
                    manager.showSoftInput(fixture.first, InputMethodManager.SHOW_IMPLICIT)
                }
                find("Select all", "Всё")
                ui.waitForIdle(400, 5000)
            }

            check(ui.setRotation(UiAutomation.ROTATION_FREEZE_0))
            showEditor()
            screenshot("theme-flexyboard-80-compact")
            val control = bounds(find("Select all", "Всё"))
            val bar = Rect(0, control.top, fixture.resources.displayMetrics.widthPixels, control.bottom)
            val beforeQuick = geometry()
            swipe(bar, left = true)
            swipe(bar, left = true)
            tap(find("Auto ✓", "Авто ✓"))
            await("Auto correction saved") { !store.load().autocorrection }
            find("Auto …", "Авто …")
            tap(find("Haptics ✓", "Отклик ✓"))
            await("Haptics saved") { !store.load().haptics.enabled }
            find("Haptics ○", "Отклик ○")
            tap(find("Theme", "Тема"))
            val material = runner.targetContext.getString(com.flexyboard.app.R.string.keyboard_theme_material)
            tap(find(material, "Material You", requireClickable = false))
            await("Theme saved") {
                store.load().appearance.theme == com.flexyboard.app.engine.KeyboardTheme.MATERIAL_YOU
            }
            tap(find("↔"))
            tap(find("Higher", "Больше", requireClickable = false))
            await("Swipe sensitivity saved") {
                store.load().swipeSensitivity == com.flexyboard.app.engine.SwipeSensitivity.HIGHER
            }
            find("↔ …")
            assertEquals(beforeQuick, geometry())
            screenshot("quick-settings-pending")

            store.update { it.copy(extensions = it.extensionBar.copy(compact = false),
                appearance = it.appearance.copy(theme = com.flexyboard.app.engine.KeyboardTheme.DARK, heightPercent = 120)) }
            showEditor()
            screenshot("theme-dark-120-standard")

            store.update { it.copy(appearance = it.appearance.copy(theme = com.flexyboard.app.engine.KeyboardTheme.MATERIAL_YOU)) }
            showEditor()
            screenshot("theme-material-you-120")

            store.update { it.copy(appearance = it.appearance.copy(theme = com.flexyboard.app.engine.KeyboardTheme.LIGHT)) }
            check(ui.setRotation(UiAutomation.ROTATION_FREEZE_90))
            await("Landscape applied") {
                fixture.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            }
            showEditor()
            screenshot("theme-light-landscape-120")
        } finally {
            if (previousIme.isNotEmpty() && previousIme != "null") shell("ime set $previousIme")
            ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
            store.update { it.copy(extensions = before.extensions, autocorrection = before.autocorrection,
                swipeSensitivity = before.swipeSensitivity, appearance = before.appearance, haptics = before.haptics) }
            runner.runOnMainSync { fixture.finish() }
        }
    }

    @Test fun russianHardSignPopupUsesNativeInsertion() {
        check(android.os.Build.HARDWARE == "ranchu")
        ui = runner.uiAutomation
        ui.serviceInfo = ui.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val app = runner.targetContext
        val output = InstrumentationRegistry.getArguments().getString("evidence", "run-08c-russian")
        require(output.matches(Regex("[a-z0-9-]+")))
        evidence = File(app.getExternalFilesDir(null), output).apply { mkdirs() }
        val store = KeyboardSettingsStore(app)
        val before = store.load()
        val previousIme = shell("settings get secure default_input_method").trim()
        try {
            store.update { it.copy(
                active = "ru-RU", enabled = listOf("en-US", "ru-RU"),
                extensions = ExtensionSettings(defaultPage = ExtensionPageId.EDITING),
                appearance = it.appearance.copy(theme = com.flexyboard.app.engine.KeyboardTheme.AMOLED, secondaryInput = true)
            ) }
            activity = runner.startActivitySync(Intent(app, ComparisonActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ComparisonActivity
            check(shell("ime set $ime").contains("selected"))
            await { activity.hasWindowFocus() }
            runner.runOnMainSync {
                activity.editor.requestFocus()
                activity.editor.privateImeOptions = null
                activity.editor.setText("подезд")
                activity.editor.setSelection(3)
                activity.getSystemService(InputMethodManager::class.java).restartInput(activity.editor)
                activity.window.insetsController?.show(WindowInsets.Type.ime())
            }
            find("Select all", "Всё")
            ui.waitForIdle(450, 5000)
            val english = runCatching { find("EN → RU") }.getOrNull()
            if (english != null) tap(english)
            find("ь", "Ь")
            ui.waitForIdle(350, 5000)
            val soft = bounds(find("ь", "Ь"))
            if (com.flexyboard.app.BuildConfig.KOTLIN_ENGINE) {
                assertFalse(ui.windows.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                    .mapNotNull { it.root }.asSequence().flatMap(::nodes)
                    .any { it.isClickable && it.text?.toString()?.equals("ъ", ignoreCase = true) == true })
            } else find("ъ", "Ъ")
            screenshot("russian-letters-amoled")
            val down = SystemClock.uptimeMillis()
            fun motion(action: Int, at: Rect) {
                val event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                    at.exactCenterX(), at.exactCenterY(), 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                try { assertTrue(ui.injectInputEvent(event, true)) } finally { event.recycle() }
            }
            motion(android.view.MotionEvent.ACTION_DOWN, soft)
            var released = false
            try {
                val clearance = (48 * activity.resources.displayMetrics.density).toInt() + 1
                val popup = bounds(find("ъ", "Ъ", below = soft.top - clearance))
                assertNotEquals("Popup hard sign must have its own bounds", soft, popup)
                screenshot("russian-hard-sign-popup")
                motion(android.view.MotionEvent.ACTION_MOVE, popup)
                motion(android.view.MotionEvent.ACTION_UP, popup)
                released = true
            } finally {
                if (!released) motion(android.view.MotionEvent.ACTION_CANCEL, soft)
            }
            await("Native popup forms подъезд") { snapshot().getString("text") == "подъезд" }
        } catch (failure: Throwable) {
            screenshot("russian-popup-failed")
            throw failure
        } finally {
            if (previousIme.isNotEmpty() && previousIme != "null") shell("ime set $previousIme")
            store.update { it.copy(active = before.active, enabled = before.enabled,
                extensions = before.extensions, appearance = before.appearance) }
            if (::activity.isInitialized) runner.runOnMainSync { activity.finish() }
        }
    }

    @Test fun savedTextUsesRealClipboardAndEditor() {
        check(android.os.Build.HARDWARE == "ranchu")
        ui = runner.uiAutomation
        ui.serviceInfo = ui.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val app = runner.targetContext
        val output = InstrumentationRegistry.getArguments().getString("evidence", "run-08c-saved-text")
        require(output.matches(Regex("[a-z0-9-]+")))
        evidence = File(app.getExternalFilesDir(null), output).apply { mkdirs() }
        val settings = KeyboardSettingsStore(app)
        val saved = com.flexyboard.app.extensions.SavedTextStore(app)
        val before = settings.load().extensions
        val historyBefore = saved.history()
        val previousIme = shell("settings get secure default_input_method").trim()
        val clipboard = app.getSystemService(android.content.ClipboardManager::class.java)
        val marker = "flexyboard-fixture-" + java.util.UUID.randomUUID()
        val clip = "Fixture clipboard\n👨‍👩‍👧‍👦 Second line"
        val blocked = "Fixture sensitive " + marker
        val snippet = com.flexyboard.app.extensions.Snippet(marker, "Fixture signature", "Alex • example.test",
            com.flexyboard.app.extensions.SnippetKind.SIGNATURE, true, System.currentTimeMillis())
        try {
            settings.update { it.copy(extensions = ExtensionSettings(
                defaultPage = com.flexyboard.app.extensions.ExtensionPageId.CLIPBOARD,
                enabled = setOf(com.flexyboard.app.extensions.ExtensionPageId.CLIPBOARD,
                    com.flexyboard.app.extensions.ExtensionPageId.SNIPPETS))) }
            saved.history { it.copy(enabled = true) }
            saved.snippets { it + snippet }
            activity = runner.startActivitySync(Intent(app, ComparisonActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ComparisonActivity
            check(shell("ime set $ime").contains("selected"))
            await { activity.hasWindowFocus() }
            runner.runOnMainSync {
                activity.editor.requestFocus()
                activity.getSystemService(InputMethodManager::class.java).restartInput(activity.editor)
                activity.window.insetsController?.show(WindowInsets.Type.ime())
            }
            find("Clipboard", "Буфер обмена")
            ui.waitForIdle(500, 5000)
            val opener = find("Clipboard", "Буфер обмена")
            val bounds = bounds(opener)
            val bar = Rect(0, bounds.top, activity.resources.displayMetrics.widthPixels, bounds.bottom)
            // Clipboard disabled state is never shown once repository and listener admission finish.
            tap(opener)
            if (historyBefore.clips.none { !it.pinned })
                find("No saved text", "Нет сохранённого текста", requireClickable = false)
            tap(find("ABC", "Back to keyboard", "Вернуться к клавиатуре"))
            fun copy(value: String, sensitive: Boolean = false) {
                val data = android.content.ClipData.newPlainText(marker, value)
                if (sensitive) data.description.extras = android.os.PersistableBundle().apply {
                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                }
                runner.runOnMainSync { clipboard.setPrimaryClip(data) }
            }
            copy(blocked, sensitive = true)
            copy(clip)
            val preview = com.flexyboard.app.extensions.savedTextPreview(clip)
            find(preview)
            assertFalse(saved.history().clips.any { it.text == blocked })
            screenshot("clipboard-extension")
            tap(find("Clipboard", "Буфер обмена"))
            find("ABC", below = bar.bottom)
            find(preview, below = bar.bottom)
            screenshot("clipboard-history")
            activate(find("Pin", "Закрепить"))
            await("Pinned synthetic clip") { saved.history().clips.any { it.text == clip && it.pinned } }
            activate(find("Recent", "Недавние"))
            find("Unpin", "Открепить")
            screenshot("clipboard-pinned")
            activate(find("Search", "Поиск", below = bar.bottom))
            find("⌫", below = bar.bottom)
            activate(find("f", below = bar.bottom))
            assertTrue(snapshot().getString("text").isEmpty())
            screenshot("clipboard-search")
            tap(find(preview, below = bar.bottom))
            await("Whole clipboard text") { snapshot().getString("text") == clip }

            swipe(bar, left = true)
            find("Snippets", "Шаблоны")
            screenshot("snippets-extension")
            runner.runOnMainSync { activity.editor.setSelection(0, "Fixture".length) }
            tap(find("Fixture signature"))
            val expected = snippet.text + clip.removePrefix("Fixture")
            await("Snippet replaced the selection") { snapshot().getString("text") == expected }

            runner.runOnMainSync {
                activity.other.imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                activity.other.requestFocus()
                activity.getSystemService(InputMethodManager::class.java).restartInput(activity.other)
            }
            await("No-learning editor acquired focus") {
                var focused = false
                runner.runOnMainSync { focused = activity.other.hasFocus() }
                focused
            }
            copy("Private editor " + marker)
            // A fresh normal editor must not import the clipboard left by the private editor.
            runner.runOnMainSync {
                activity.editor.requestFocus()
                activity.getSystemService(InputMethodManager::class.java).restartInput(activity.editor)
            }
            find("Clipboard", "Буфер обмена")
            assertFalse(saved.history().clips.any { it.text.contains(marker) })
        } catch (failure: Throwable) {
            screenshot("saved-text-failed")
            throw failure
        } finally {
            if (::activity.isInitialized) runner.runOnMainSync {
                if (clipboard.primaryClipDescription?.label?.toString() == marker) clipboard.clearPrimaryClip()
                activity.finish()
            }
            saved.history { state -> state.copy(enabled = historyBefore.enabled,
                clips = state.clips.filterNot { it.text == clip || it.text.contains(marker) }) }
            saved.snippets { rows -> rows.filterNot { it.id == marker } }
            settings.update { it.copy(extensions = before) }
            if (previousIme.isNotEmpty() && previousIme != "null") shell("ime set $previousIme")
        }
    }

    private fun geometry(): List<String> = shell("dumpsys activity service $ime")
        .lineSequence().map(String::trim).filter {
            it.startsWith("Flexyboard geometry:") || it.startsWith("FLKey ") ||
                it.startsWith("ExtensionBarView @") || it.startsWith("KeyboardPanel @") ||
                it.startsWith("Extensions page=")
        }.map { if (it.startsWith("Extensions page=")) it.substringAfter(' ') else it }
        .map { if (it.startsWith("page=")) it.substringAfter(' ') else if (it.startsWith("FLKey ")) it.substringAfter("center=") else it }
        .toList().also { check(it.size > 25) }

    private fun snapshot(): JSONObject {
        lateinit var value: JSONObject
        runner.runOnMainSync { value = activity.editor.snapshot() }
        return value
    }

    private fun screenshot(name: String) {
        ui.waitForIdle(190, 2500)
        val image = checkNotNull(ui.takeScreenshot())
        File(evidence, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    private fun find(vararg labels: String, matchDescription: Boolean = true,
                     requireClickable: Boolean = true, below: Int = 0): AccessibilityNodeInfo {
        var found: AccessibilityNodeInfo? = null
        await("Visible IME control ${labels.joinToString()}") {
            found = ui.windows.filter {
                it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD || it.type == AccessibilityWindowInfo.TYPE_APPLICATION
            }.mapNotNull { it.root }.asSequence().flatMap(::nodes).firstOrNull {
                    it.isVisibleToUser && it.isEnabled && (!requireClickable || it.isClickable) && bounds(it).top >= below &&
                        (labels.any { label -> label.equals(it.text?.toString(), ignoreCase = true) } ||
                            matchDescription && labels.any { label -> label.equals(it.contentDescription?.toString(), ignoreCase = true) })
                }
            found != null
        }
        return checkNotNull(found)
    }

    private fun nodes(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(root)
        for (index in 0 until root.childCount) root.getChild(index)?.let { yieldAll(nodes(it)) }
    }

    private fun activate(node: AccessibilityNodeInfo) {
        assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        ui.waitForIdle(190, 2500)
    }

    private fun tap(node: AccessibilityNodeInfo) = bounds(node).let { rect ->
        shell("input touchscreen -d 0 tap ${rect.centerX()} ${rect.centerY()}")
    }

    private fun swipe(rect: Rect, left: Boolean, cancel: Boolean = false) {
        val from = rect.left + rect.width() * if (left) .80f else .20f
        val to = rect.left + rect.width() * if (left) .20f else .80f
        val y = rect.centerY()
        if (cancel) {
            shell("input touchscreen -d 0 motionevent DOWN $from $y && " +
                "input touchscreen -d 0 motionevent MOVE $to $y && input touchscreen -d 0 motionevent CANCEL $to $y")
        } else {
            shell("input touchscreen -d 0 swipe $from $y $to $y 180")
        }
        ui.waitForIdle(190, 2500)
    }

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))
        .bufferedReader().use { it.readText() }

    private fun await(label: String = "Editor checkpoint", condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 6000
        do {
            if (condition()) return
            SystemClock.sleep(30)
        } while (SystemClock.uptimeMillis() < end)
        error("$label did not converge")
    }
}
