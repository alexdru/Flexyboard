package com.flexyboard.app.ime

import android.inputmethodservice.InputMethodService
import android.content.Intent
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.LinearLayout
import com.flexyboard.app.R
import com.flexyboard.app.diagnostics.InputDiagnostics
import com.flexyboard.app.editor.EditorActionDispatcher
import com.flexyboard.app.editor.EditorLease
import com.flexyboard.app.editor.ExtensionAction
import com.flexyboard.app.editor.EditorComposer
import com.flexyboard.app.editor.InputConnectionPort
import com.flexyboard.app.engine.*
import com.flexyboard.app.engine.legacy.NativeEngineDriver
import com.flexyboard.app.input.AndroidHapticOutput
import com.flexyboard.app.input.FeedbackEvent
import com.flexyboard.app.input.InputRouter
import com.flexyboard.app.input.KeyboardHaptics
import com.flexyboard.app.input.TrackpadController
import com.flexyboard.app.input.TrackpadEditor
import com.flexyboard.app.input.TrackpadTimer
import com.flexyboard.app.ui.EmojiPanel
import com.flexyboard.app.ui.SavedTextPanel
import com.flexyboard.app.extensions.SavedTextIme
import com.flexyboard.app.extensions.savedTextPreview
import com.flexyboard.app.ui.KeyboardPanel
import com.flexyboard.app.ui.SuggestionStrip
import com.flexyboard.app.extensions.*
import com.flexyboard.app.ui.SetupActivity
import com.flexyboard.app.ui.label
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import com.flexyboard.app.ui.theme.isShortLandscape
import com.flexyboard.app.ui.theme.keyboardPalette

class KeyboardService : InputMethodService() {
    private lateinit var registry: LanguageRegistry
    private val inputLanguage by lazy { InputLanguageAttribution(this) }
    private lateinit var session: EngineSession
    private lateinit var composer: EditorComposer
    private lateinit var port: InputConnectionPort
    private var policy = FieldPolicy()
    private var inputActive = false
    private var viewActive = false
    private var panel: KeyboardPanel? = null
    private var emojiPanel: EmojiPanel? = null
    private var emojiCatalog: EmojiCatalog? = null
    private var emojiLoad: Job? = null
    private val interceptedSearchKeys = mutableSetOf<Int>()
    private val emojiGlyphPaint = android.graphics.Paint()
    private var openPage: EditorLease? = null
    private var editorEpoch = 0L
    private val extensionPages = ExtensionBarController()
    private var toolbar: ExtensionBarView? = null
    private var extensionUi: android.content.Context? = null
    private val settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val writes = Channel<(KeyboardSettings) -> KeyboardSettings>(Channel.UNLIMITED)
    private var pendingAutocorrection: Boolean? = null
    private var pendingSensitivity: SwipeSensitivity? = null
    private var extensionSelection: Pair<Int, Int>? = null
    private val editorActions = EditorActionDispatcher(::editorLease, ::extensionField,
        { extensionSelection }, ::synchronizeEditor, { composer.start != composer.end })
    private var savedTextPanel: SavedTextPanel? = null
    private val savedText: SavedTextIme by lazy {
        SavedTextIme(this, settingsScope, ::editorLease, ::extensionField, ::refreshSavedTextPanel, {
            android.widget.Toast.makeText(this, R.string.saved_text_error, android.widget.Toast.LENGTH_SHORT).show()
        })
    }
    private var strip: SuggestionStrip? = null
    private var selectedSuggestion = 0
    private var suggestionCount = 0
    private var languageTag = "en-US"
    private lateinit var settingsStore: KeyboardSettingsStore
    private var settings = KeyboardSettings()
    private var width = 0f
    private var height = 0f
    private val haptics by lazy {
        KeyboardHaptics(AndroidHapticOutput(this) { surface }, result = { event, accepted ->
            if (InputDiagnostics.enabled || InputDiagnostics.compatibilityEnabled)
                InputDiagnostics.record("haptic.result", event.ordinal, if (accepted) 1 else 0)
        })
    }

    private fun feedback(event: FeedbackEvent) {
        if (accessibilityOwner() == null || panel?.feedbackAllowed != true) return
        haptics.settings = settings.haptics
        haptics.play(event)
    }

    private fun accessibilityOwner() = if (inputActive && viewActive) currentInputConnection else null
    private fun editorLease() = accessibilityOwner()?.let { EditorLease(it, session.generation, editorEpoch) }
    private fun extensionField() = ExtensionContext(currentInputEditorInfo?.inputType ?: InputType.TYPE_NULL, policy)
    private fun keyboardLocale() = java.util.Locale.forLanguageTag(session.language ?: languageTag)

    private fun resetAccessibilityOwner() {
        editorEpoch++
        extensionSelection = null
        toolbar?.cancelGesture()
        closeExtensionMenu()
        savedText.stop()
        closeEmoji()
        haptics.reset()
        panel?.resetAccessibilityOwner()
        strip?.resetAccessibilityOwner()
    }

    override fun onCreate() {
        setTheme(R.style.Theme_Flexyboard_Ime)
        super.onCreate()
        window?.window?.let { androidx.core.view.WindowCompat.setDecorFitsSystemWindows(it, false) }
        // Remove only abandoned private-session directories from an earlier IME process.
        cacheDir.listFiles()?.filter { it.isDirectory && it.name.startsWith("private-engine-") }
            ?.forEach { it.deleteRecursively() }
        registry = LanguageRegistry(this)
        settingsStore = KeyboardSettingsStore(this)
        settings = settingsStore.load()
        languageTag = settings.active
        settingsScope.launch {
            for (write in writes) {
                val saved = withContext(Dispatchers.IO) {
                    try {
                        settingsStore.update(write)
                    } catch (_: java.io.IOException) {
                        null
                    }
                }
                if (saved == null) {
                    android.widget.Toast.makeText(this@KeyboardService, R.string.input_settings_error,
                        android.widget.Toast.LENGTH_SHORT).show()
                    continue
                }
                pendingAutocorrection = saved.autocorrection.takeIf { it != settings.autocorrection }
                pendingSensitivity = saved.swipeSensitivity.takeIf { it != settings.swipeSensitivity }
                val paletteChanged = saved.appearance != settings.appearance
                settings = settings.copy(extensions = saved.extensionBar, haptics = saved.haptics,
                    appearance = saved.appearance)
                emojiPanel?.takeIf { openPage != null }?.updateSettings(saved.extensionBar)
                if (paletteChanged) updateAppearance() else renderExtensions()
            }
        }
        port = InputConnectionPort(this, { if (inputActive) currentInputConnection else null },
            { sendKeyChar('\n') },
            { java.util.Locale.forLanguageTag(session.language ?: languageTag) },
            { extensionSelection })
        composer = EditorComposer(port)
        val events = object : EngineEvents {
            override fun layoutChanged() { panel?.keysChanged() }
            override fun suggestions(words: List<String>, selected: Int, type: Int) {
                if (!policy.showCandidates) return
                suggestionCount = if (type == 2) 0 else words.size
                selectedSuggestion = selected
                strip?.suggestions(words, selected, type)
                if (InputDiagnostics.compatibilityEnabled && type != 2) InputDiagnostics.shownSuggestions(words)
            }
            override fun selected(index: Int) { selectedSuggestion = index; strip?.selected(index) }
            override fun predictions(channel: CandidateChannel, words: List<Candidate>) {
                if (policy.showCandidates) {
                    strip?.predictions(channel, words)
                    if (InputDiagnostics.compatibilityEnabled) InputDiagnostics.shownSuggestions(words.map { it.text })
                }
            }
            override fun languageRequested(forward: Boolean) { changeLanguage(forward) }
            override fun deleteKey() { if (inputActive) port.key(KeyEvent.KEYCODE_DEL) }
            override fun editorContextUnavailable() {
                suggestionCount = 0
                strip?.clear()
            }
        }
        session = EngineSession(
            { tag -> PreparedLanguage(Languages.get(tag), registry.prepare(tag), registry.stateDirectory(tag)) },
            { resource, gate ->
                NativeEngineDriver.create(this, resource, gate, composer, events, policy, settings.nativeOptions)
            }
        )
    }
    private fun guarded(action: () -> Unit): Boolean {
        val success = try { action(); true } catch (_: Exception) { false } catch (_: LinkageError) { false }
        panel?.available = session.language != null
        panel?.invalidate()
        return success
    }
    private fun bindDiagnostics(info: EditorInfo) {
        InputDiagnostics.bind(this, info.packageName == packageName && info.privateImeOptions == "flexyboard-comparison",
            info.packageName.takeIf { info.privateImeOptions == "flexyboard-compatibility" })
    }

    private fun updatePolicy(info: EditorInfo, refreshExtensions: Boolean = true) {
        policy = FieldPolicies.from(info, settings.autocorrection)
        composer.allowComposing = policy.allowComposing
        composer.autoCorrecting = policy.autoCorrecting
        composer.numberMode = policy.numberMode
        composer.fieldVariation = policy.variation
        session.configure(policy, settings.nativeOptions)
        if (InputDiagnostics.enabled || InputDiagnostics.compatibilityEnabled)
            InputDiagnostics.record("editor.policy", info.inputType, info.imeOptions, policy.textType, policy.correction,
                if (policy.showCandidates) 1 else 0, if (!policy.privateField && settings.wordLearning) 1 else 0,
                if (policy.allowComposing) 1 else 0, session.generation)
        if (refreshExtensions) renderExtensions()
    }
    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        panel?.cancelInput()
        inputActive = false
        resetAccessibilityOwner()
        guarded { session.detachEditor() }
        inputActive = true
        strip?.clear()
        composer.reset()
        guarded {
            bindDiagnostics(attribute)
            loadEditorLanguage()
            updatePolicy(attribute)
            panel?.configure(settings)
            session.switchLanguage(languageTag)
            session.language?.let(inputLanguage::publish)
            InputDiagnostics.record("editor.start", if (languageTag == "ru-RU") 1 else 0, if (restarting) 1 else 0)
            recordOwner("lifecycle.startInput", attribute, restarting)
        }
    }
    private fun loadEditorLanguage() {
        settings = settingsStore.load()
        pendingAutocorrection = null
        pendingSensitivity = null
        languageTag = InputDiagnostics.language(settings.active).takeIf { it in settings.enabled } ?: settings.active
    }
    override fun onCreateInputView(): View {
        panel?.cancelInput()
        resetAccessibilityOwner()
        val ui = com.flexyboard.app.ui.AppLocales.context(this, settings.legacyAppLanguage)
        val layout = com.flexyboard.app.ui.ImeSurface(ui)
        surface = layout
        val tools = ExtensionBarView(ui, extensionPages, ::editorLease, ::extensionControls, ::onExtensionPage,
            onLanguageMotion = { event ->
                if (InputDiagnostics.enabled) InputDiagnostics.record(
                    "language.touch", event.actionMasked, event.eventTime, session.generation
                )
            })
        toolbar = tools
        layout.addView(tools, LinearLayout.LayoutParams(-1, dp(settings.extensionBar.heightDp)))
        strip = SuggestionStrip(ui, { index ->
            guarded {
                val delta = index - selectedSuggestion
                if (suggestionCount > 0 && delta != 0 && kotlin.math.abs(delta) <= suggestionCount) {
                    session.withDriver { driver ->
                        repeat(kotlin.math.abs(delta)) { driver.suggestion(delta > 0) }
                        feedback(FeedbackEvent.ACTION)
                    }
                }
            }
        }, { candidate, press -> guarded {
            session.withDriver { it.candidate(candidate, press); feedback(FeedbackEvent.ACTION) }
        } },
            { accessibilityOwner().takeIf {
                surface == layout && policy.showCandidates && openPage == null &&
                    extensionPages.current == ExtensionPageId.PREDICTIONS && tools.isShown
            } },
            ::keyboardLocale, pageSwipe = true).also(tools::installPredictions)
        val trackpadHandler = android.os.Handler(mainLooper)
        val trackpad = TrackpadController(object : TrackpadEditor {
            override fun owner() = if (inputActive && viewActive) currentInputConnection else null
            override fun bounds() = if (inputActive && viewActive) port.trackpadBounds() else null
            override fun hasTextAfterCursor() = if (inputActive && viewActive) port.hasTextAfterCursor() else null
            override fun arrow(right: Boolean) {
                if (inputActive && viewActive) {
                    val code = if (right) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                    if (InputDiagnostics.enabled || InputDiagnostics.compatibilityEnabled)
                        InputDiagnostics.record("trackpad.dpad", code, session.generation)
                    sendDownUpKeyEvents(code)
                    // Android onUpdateSelection synchronizes the native owner after the editor applies DPAD.
                }
            }
            override fun selectAll() {
                if (inputActive && viewActive &&
                    currentInputConnection?.performContextMenuAction(android.R.id.selectAll) == true) {
                    feedback(FeedbackEvent.TRACKPAD_SELECT)
                }
            }
            override fun selection(start: Int, end: Int) { if (inputActive && viewActive) port.selection(start, end) }
        }, object : TrackpadTimer {
            override fun schedule(delay: Long, action: () -> Unit) {
                if (InputDiagnostics.enabled) InputDiagnostics.record("trackpad.timer.schedule", delay)
                trackpadHandler.postDelayed({
                    if (InputDiagnostics.enabled) InputDiagnostics.record("trackpad.timer.fire")
                    action()
                }, delay)
            }
            override fun cancel() { trackpadHandler.removeCallbacksAndMessages(null) }
        }, resources.displayMetrics.density, { active, point ->
            layout.trackpadPoint = if (active) layout.panelPoint(point) else null
            if (tools.visibility != View.GONE) tools.visibility = if (active) View.INVISIBLE else View.VISIBLE
            panel?.hover = null
            panel?.keysChanged()
            if (InputDiagnostics.enabled) InputDiagnostics.record("trackpad.state", if (active) 1 else 0, point.x, point.y)
        }, { point -> layout.selectTarget(layout.panelPoint(point)) },
            { feedback(FeedbackEvent.CURSOR) })
        val router = InputRouter(session, { forward -> changeLanguage(forward) }, { panel?.hover = it },
            { requestHideSelf(0) }, trackpad = trackpad, feedback = ::feedback,
            secondaryAllowed = { !policy.numberMode },
            emojiAvailable = { editorLease() != null && extensionField().emoji },
            openEmoji = ::toggleEmoji)
        val keyboard = KeyboardPanel(ui, router,
            { session.withDriver { it.keys() }.orEmpty() },
            { w, h ->
                width = w; height = h
                guarded { session.geometry(w, h); if (inputActive && viewActive) session.start() }
            }, { accessibilityOwner().takeIf { surface == layout } }, ::keyboardLocale,
            { session.withDriver { it.capitalization() } ?: 0 })
        panel = keyboard
        keyboard.configure(settings)
        val picker = EmojiPanel(ui,
            onBack = { if (surface === layout && openPage != null) returnFromEmoji() },
            onDelete = { if (surface === layout) dispatchExtension(openPage, ExtensionAction.EmojiDelete) },
            onFeedback = { if (surface === layout && openPage?.matches(editorLease()) == true) feedback(FeedbackEvent.ACTION) },
            onFavorite = { glyph ->
                if (surface === layout && openPage?.matches(editorLease()) == true && extensionField().emoji) {
                    feedback(FeedbackEvent.ACTION)
                    writes.trySend { state -> state.editExtensions { it.favorite(glyph) } }
                }
            },
            onEmoji = { glyph -> if (surface === layout) insertEmoji(glyph) }
        )
        emojiPanel = picker
        layout.installPanel(keyboard, picker, preferredPanelHeight())
        updateAppearance()
        return layout
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun preferredPanelHeight() = InputDiagnostics.panelHeight(
        dp(settings.appearance.panelHeightDp(resources.configuration.isShortLandscape))
    )
    private fun onExtensionPage(page: ExtensionPageId) {
        closeExtensionMenu()
        if (page == ExtensionPageId.CLIPBOARD || page == ExtensionPageId.SNIPPETS) savedText.refresh()
        val options = settings.extensionBar
        if (page == ExtensionPageId.EMOJI) ensureEmojiCatalog()
        if (options.pageFeedback) feedback(FeedbackEvent.ACTION)
        if (options.remember && !policy.privateField) {
            writes.trySend { state ->
                if (state.extensionBar.remember && page in state.extensionBar.enabled)
                    state.editExtensions { it.copy(lastPage = page) }
                else state
            }
        }
    }

    private fun renderExtensions(reset: Boolean = false) {
        val row = toolbar ?: return
        val ui = extensionUi ?: return
        val options = settings.extensionBar
        extensionPages.configure(options, extensionField(), reset)
        row.visibility = when {
            !options.visible || extensionPages.current == null || openPage != null -> View.GONE
            surface?.trackpadPoint != null -> View.INVISIBLE
            else -> View.VISIBLE
        }
        setHeight(row, dp(options.heightDp))
        row.render(ui, keyboardPalette(this, settings))
        if (extensionPages.current == ExtensionPageId.EMOJI && row.visibility == View.VISIBLE) ensureEmojiCatalog()
    }

    private fun extensionControls(page: ExtensionPageId): List<ExtensionControl> {
        val ui = extensionUi ?: return emptyList()
        val options = settings.extensionBar
        fun control(id: Int, text: String = "", icon: Int = 0, enabled: Boolean = true,
                    selected: Boolean = false, perform: (EditorLease?) -> Unit) =
            ExtensionControl(ui.getString(id), text, icon, enabled, selected, perform = perform)
        fun status(id: Int, value: Boolean, pending: Boolean = false, enabled: Boolean = true): String =
            listOf(ui.getString(id), ui.getString(when {
                !enabled -> R.string.extension_unavailable
                value -> R.string.extension_on
                else -> R.string.extension_off
            }), ui.getString(R.string.extension_pending).takeIf { pending }).filterNotNull().joinToString(". ")
        val language = ExtensionControl(ui.getString(R.string.toolbar_language),
            languageButtonText(), enabled = settings.enabled.size > 1, language = true) {
            guarded { changeLanguage(fromToolbar = true) }
        }
        return when (page) {
            ExtensionPageId.PREDICTIONS -> emptyList()
            ExtensionPageId.EDITING -> options.editing.map { action ->
                val item = control(action.label, when (action) {
                    EditingAction.LEFT -> "←"
                    EditingAction.RIGHT -> "→"
                    else -> ""
                }, action.icon, EditorActionDispatcher.admitted(extensionField(), ExtensionAction.Edit(action))) { lease ->
                    dispatchExtension(lease, ExtensionAction.Edit(action))
                }
                if (action == EditingAction.LEFT) item.copy(accessibilityActions = buildMap {
                    put(R.id.access_cursor_left, ui.getString(EditingAction.LEFT.label) to item.perform)
                    if (EditingAction.RIGHT in options.editing) {
                        put(R.id.access_cursor_right, ui.getString(EditingAction.RIGHT.label) to { lease ->
                            dispatchExtension(lease, ExtensionAction.Edit(EditingAction.RIGHT))
                        })
                    }
                }) else item
            } + listOfNotNull(language.takeIf { options.languageButton })
            ExtensionPageId.NUMBERS -> options.digits.map { value ->
                ExtensionControl(value.toString(), value.toString()) { dispatchExtension(it, ExtensionAction.Digit(value), FeedbackEvent.KEY) }
            }
            ExtensionPageId.QUICK -> {
                val auto = pendingAutocorrection ?: settings.autocorrection
                val vibration = settings.haptics.enabled
                val canCorrect = policy.autoCorrecting
                val sensitivityLabels = listOf(R.string.swipe_sensitivity_lower, R.string.swipe_sensitivity_standard,
                    R.string.swipe_sensitivity_higher).map(ui::getString)
                val sensitivity = pendingSensitivity ?: settings.swipeSensitivity
                val swipeLabel = listOfNotNull(ui.getString(R.string.swipe_sensitivity),
                    sensitivityLabels[sensitivity.ordinal],
                    pendingSensitivity?.let { ui.getString(R.string.extension_pending) }).joinToString(". ")
                listOf(
                    ExtensionControl(status(R.string.autocorrection, auto, pendingAutocorrection != null, canCorrect),
                        ui.getString(R.string.extension_auto) + when {
                            !canCorrect -> " ×"
                            pendingAutocorrection != null -> " …"
                            auto -> " ✓"
                            else -> " ○"
                        }, enabled = canCorrect, selected = auto) {
                        feedback(FeedbackEvent.ACTION)
                        writes.trySend { it.copy(autocorrection = !it.autocorrection) }
                    },
                    ExtensionControl(status(R.string.haptic_enabled, vibration),
                        text = ui.getString(R.string.extension_vibration) + if (vibration) " ✓" else " ○",
                        selected = vibration) {
                        feedback(FeedbackEvent.ACTION)
                        writes.trySend { it.copy(haptics = it.haptics.copy(enabled = !it.haptics.enabled)) }
                    },
                    control(R.string.extension_theme, icon = R.drawable.ic_appearance) { lease ->
                        showQuickChoices(lease, KeyboardTheme.entries.map { ui.getString(it.label()) }) { index ->
                            writes.trySend { it.copy(appearance = it.appearance.copy(theme = KeyboardTheme.entries[index])) }
                        }
                    },
                    ExtensionControl(swipeLabel, text = if (pendingSensitivity == null) "↔" else "↔ …") { lease ->
                        showQuickChoices(lease, sensitivityLabels) { index ->
                            writes.trySend { it.copy(swipeSensitivity = SwipeSensitivity.entries[index]) }
                        }
                    },
                    control(R.string.extension_settings_action, text = "⚙︎") {
                        feedback(FeedbackEvent.ACTION)
                        startActivity(Intent(this, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                ) + listOfNotNull(language.takeIf { options.languageButton })
            }
            ExtensionPageId.EMOJI -> listOf(
                control(R.string.emoji_open_catalog, icon = R.drawable.ic_tool_emoji) { toggleEmoji() }
            ) + (options.recents.takeIf { options.history }.orEmpty() + listOf("😀", "😂", "❤️", "👍", "🔥", "🎉"))
                .distinct().filter { emojiGlyphPaint.hasGlyph(it) }.take(6).map { glyph ->
                    val name = emojiCatalog?.byGlyph?.get(glyph)?.name(ui.resources.configuration.locales[0])
                    ExtensionControl(name ?: glyph, glyph) { insertEmoji(glyph, it) }
                }
            ExtensionPageId.CLIPBOARD, ExtensionPageId.SNIPPETS -> {
                val items = if (page == ExtensionPageId.CLIPBOARD) savedText.history.clips
                    .take(3).map { it.id to savedTextPreview(it.text.trimStart()) }
                else savedText.snippets.asSequence().filter { it.favorite }.take(3).map { it.id to it.title }.toList()
                listOf(control(page.label, icon = page.icon) { lease -> openSavedText(page, lease) }) +
                    items.map { (id, label) ->
                        ExtensionControl(label, label) { lease -> insertSavedText(page, id, lease) }
                    }
            }
        }
    }

    private fun refreshSavedTextPanel() {
        savedTextPanel?.takeIf(View::isShown)?.update(savedText.history, savedText.snippets)
        if (extensionPages.current == ExtensionPageId.CLIPBOARD || extensionPages.current == ExtensionPageId.SNIPPETS)
            renderExtensions()
    }

    private fun closeExtensionMenu(): Boolean {
        savedTextPanel = null
        return surface?.closeExtensionMenu() == true
    }

    private fun insertSavedText(page: ExtensionPageId, id: String, lease: EditorLease?) {
        if (lease == null) return
        savedText.insert(lease, page, id) { text ->
            if (dispatchExtension(lease, ExtensionAction.SavedText(text))) closeExtensionMenu()
        }
    }

    private fun openSavedText(page: ExtensionPageId, lease: EditorLease?) {
        val layout = surface ?: return
        val keyboard = panel ?: return
        val ui = extensionUi ?: return
        if (lease?.matches(editorLease()) != true || !extensionField().savedText) return
        closeExtensionMenu()
        val contents = SavedTextPanel(ui, keyboardPalette(this, settings), page == ExtensionPageId.CLIPBOARD,
            close = { feedback(FeedbackEvent.ACTION); closeExtensionMenu() },
            feedback = { if (lease.matches(editorLease())) feedback(FeedbackEvent.ACTION) },
            insert = { id -> insertSavedText(page, id, lease) },
            paste = {
                if (dispatchExtension(lease, ExtensionAction.Edit(EditingAction.PASTE))) closeExtensionMenu()
            },
            edit = { change -> savedText.edit(lease, change) { feedback(FeedbackEvent.ACTION) } })
        savedTextPanel = contents
        contents.update(savedText.history, savedText.snippets)
        layout.showExtensionMenu(contents, keyboard.width, keyboard.height)
        savedText.refresh()
        feedback(FeedbackEvent.ACTION)
    }

    private fun showQuickChoices(lease: EditorLease?, labels: List<String>, choose: (Int) -> Unit) {
        val layout = surface ?: return
        val ui = extensionUi ?: return
        if (lease?.matches(editorLease()) != true) return
        val colors = keyboardPalette(this, settings)
        val list = android.widget.ListView(ui).apply {
            setBackgroundColor(colors.surface)
            adapter = object : android.widget.ArrayAdapter<String>(ui, android.R.layout.simple_list_item_1, labels) {
                override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                    (super.getView(position, convertView, parent) as android.widget.TextView).apply {
                        setTextColor(colors.onSurface)
                        minHeight = dp(48)
                    }
            }
            setOnItemClickListener { _, _, index, _ ->
                layout.closeExtensionMenu()
                if (lease.matches(editorLease())) {
                    feedback(FeedbackEvent.ACTION)
                    choose(index)
                }
            }
        }
        layout.showExtensionMenu(list, dp(232), dp(48 * labels.size))
    }

    private fun dispatchExtension(lease: EditorLease?, action: ExtensionAction,
                                  event: FeedbackEvent = FeedbackEvent.ACTION): Boolean {
        if (lease == null || !editorActions.dispatch(lease, action)) return false
        feedback(event)
        return true
    }

    private fun toggleEmoji() {
        val lease = editorLease() ?: return
        if (!extensionField().emoji) return
        panel?.cancelInput()
        toolbar?.cancelGesture()
        strip?.resetAccessibilityOwner()
        panel?.resetAccessibilityOwner()
        openPage = lease
        val chrome = toolbar?.takeIf { it.visibility == View.VISIBLE }?.height ?: 0
        surface?.setEmojiMode(preferredPanelHeight(), chrome)
        panel?.visibility = View.INVISIBLE
        toolbar?.visibility = View.GONE
        emojiPanel?.apply {
            visibility = View.VISIBLE
            prepare(settings.extensionBar, emojiCatalog)
        }
        ensureEmojiCatalog()
        feedback(FeedbackEvent.ACTION)
    }

    private fun ensureEmojiCatalog() {
        if (emojiCatalog == null && emojiLoad?.isActive != true) {
            emojiLoad = settingsScope.launch {
                val catalog = withContext(Dispatchers.IO) {
                    try {
                        EmojiCatalog.load(this@KeyboardService)
                    } catch (_: java.io.IOException) {
                        null
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                }
                emojiCatalog = catalog
                if (openPage?.matches(editorLease()) == true) {
                    emojiPanel?.prepare(settings.extensionBar, catalog, failed = catalog == null)
                }
                if (catalog != null) renderExtensions()
            }
        }
    }

    private fun returnFromEmoji() {
        feedback(FeedbackEvent.ACTION)
        closeEmoji()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_BACK && !event.isSystem &&
            (savedTextPanel?.handleSearchKey(keyCode, event) == true ||
                openPage?.matches(editorLease()) == true && emojiPanel?.handleSearchKey(keyCode, event) == true)) {
            interceptedSearchKeys.add(keyCode)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (interceptedSearchKeys.remove(keyCode)) return true
        if (keyCode == KeyEvent.KEYCODE_BACK && closeExtensionMenu()) return true
        if (openPage?.matches(editorLease()) == true && keyCode == KeyEvent.KEYCODE_BACK) {
            if (emojiPanel?.backWithinPanel() == true) feedback(FeedbackEvent.ACTION)
            else returnFromEmoji()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun closeEmoji() {
        if (openPage == null) return
        openPage = null
        emojiPanel?.apply { reset(); visibility = View.GONE }
        surface?.setEmojiMode(preferredPanelHeight(), 0)
        panel?.apply {
            visibility = View.VISIBLE
            keysChanged()
        }
        renderExtensions()
    }

    private fun insertEmoji(glyph: String, lease: EditorLease? = openPage) {
        if (lease == null || !lease.matches(editorLease())) return
        val start = extensionSelection?.let { minOf(it.first, it.second) }
        if (!dispatchExtension(lease, ExtensionAction.Emoji(glyph))) return
        val selection = extensionSelection
        if (settings.extensionBar.history && !policy.privateField && start != null &&
            selection?.first == start + glyph.length && selection.first == selection.second &&
            lease.matches(editorLease()) &&
            lease.connection.getTextBeforeCursor(glyph.length, 0)?.toString() == glyph) {
            writes.trySend { state ->
                if (state.extensionBar.history) state.editExtensions { it.used(glyph) } else state
            }
        }
        if (settings.extensionBar.autoReturn) closeEmoji()
    }

    private fun synchronizeEditor() {
        strip?.clear()
        composer.reset()
        guarded {
            val snapshot = port.snapshot()
            extensionSelection = snapshot?.let { it.selectionStart to it.selectionEnd }
            session.withDriver {
                if (snapshot == null) it.loseEditorContext()
                else it.selection(snapshot.selectionStart, snapshot.selectionEnd)
            }
        }
    }
    private fun languageButtonText() = if (settings.enabled.size > 1) {
        if (languageTag == "ru-RU") "RU → EN" else "EN → RU"
    } else if (languageTag == "ru-RU") "RU" else "EN"

    private fun changeLanguage(forward: Boolean = true, fromToolbar: Boolean = false) = session.afterCall {
        val previous = session.language
        val owner = accessibilityOwner()
        val stored = settingsStore.load()
        val target = stored.copy(active = session.language ?: languageTag).next(forward)
        if (target == session.language) return@afterCall
        panel?.cancelInput()
        resetAccessibilityOwner()
        // Session defers a language transition requested by JNI until the outer call returns.
        session.switchLanguage(target)
        val actual = session.language ?: return@afterCall
        languageTag = actual
        inputLanguage.publish(actual)
        val saved = settingsStore.update { it.withActiveLanguage(actual) ?: it }
        settings = settings.copy(enabled = saved.enabled, active = saved.active)
        strip?.clear()
        panel?.configure(settings)
        composer.reset()
        updatePolicy(currentInputEditorInfo ?: EditorInfo(), refreshExtensions = false)
        session.geometry(width, height)
        if (inputActive && viewActive) session.start()
        toolbar?.updateLanguage(languageButtonText(), settings.enabled.size > 1)
        panel?.keysChanged()
        if (inputActive && viewActive) savedText.start()
        if (fromToolbar && owner != null && owner === accessibilityOwner() && previous != actual) {
            feedback(FeedbackEvent.ACTION)
        }
    }
    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        inputActive = true; viewActive = true
        resetAccessibilityOwner()
        extensionSelection = if (info.initialSelStart >= 0 && info.initialSelEnd >= 0)
            info.initialSelStart to info.initialSelEnd else null
        guarded {
            if (maxOf(info.initialSelStart, info.initialSelEnd) > com.flexyboard.app.editor.MAX_SNAPSHOT_UTF16) {
                session.withDriver { it.loseEditorContext() }
            }
            if (session.withDriver { it.prepareEditorContext() } == true) composer.resetRegion()
            else composer.reset()
            bindDiagnostics(info)
            loadEditorLanguage()
            updateAppearance()
            updatePolicy(info)
            renderExtensions(reset = true)
            surface?.setPanelHeight(preferredPanelHeight())
            panel?.configure(settings)
            session.switchLanguage(languageTag)
            session.language?.let(inputLanguage::publish)
            session.geometry(width, height)
            session.start()
            recordOwner("lifecycle.startInputView", info, restarting)
        }
        savedText.start()
    }

    private fun updateAppearance() {
        val style = settings.appearance
        val ui = com.flexyboard.app.ui.AppLocales.context(this, settings.legacyAppLanguage)
        extensionUi = ui
        val colors = keyboardPalette(this, settings)
        panel?.engineError = ui.getString(R.string.engine_error)
        emojiPanel?.updateLabels(ui)
        surface?.updateLabels(ui)
        val dark = androidx.core.graphics.ColorUtils.calculateLuminance(colors.panel) < .179
        surface?.applyColors(colors, dark)
        surface?.setKeyboardPadding(dp(style.outerPaddingDp))
        panel?.applyAppearance(colors, style)
        emojiPanel?.applyColors(colors)
        strip?.applyColors(colors)
        renderExtensions()
    }

    private fun setHeight(view: View, height: Int) {
        if (view.layoutParams.height == height) return
        view.layoutParams = view.layoutParams.apply { this.height = height }
    }

    override fun onConfigurationChanged(configuration: android.content.res.Configuration) {
        recordOwner("lifecycle.configuration.before", currentInputEditorInfo, orientation = configuration.orientation)
        super.onConfigurationChanged(configuration)
        updateAppearance()
        surface?.setPanelHeight(preferredPanelHeight())
        recordOwner("lifecycle.configuration.after", currentInputEditorInfo, orientation = configuration.orientation)
    }

    private fun recordOwner(event: String, info: EditorInfo?, flag: Boolean = false,
        orientation: Int = resources.configuration.orientation) {
        if (::session.isInitialized && (InputDiagnostics.enabled || InputDiagnostics.compatibilityEnabled))
            InputDiagnostics.record(event, session.generation, System.identityHashCode(currentInputConnection),
                info?.inputType ?: 0, info?.imeOptions ?: 0, if (policy.privateField) 1 else 0,
                if (viewActive) 1 else 0, if (isInputViewShown) 1 else 0, if (flag) 1 else 0, orientation,
                width, height)
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (!inputActive || !viewActive) return
        extensionSelection = if (newSelStart >= 0 && newSelEnd >= 0) newSelStart to newSelEnd else null
        if (InputDiagnostics.enabled || InputDiagnostics.compatibilityEnabled)
            InputDiagnostics.record("editor.selection", oldSelStart, oldSelEnd, newSelStart, newSelEnd,
                candidatesStart, candidatesEnd, session.generation)
        guarded {
            session.withDriver {
                it.selection(newSelStart, newSelEnd)
                if (it.editorContextAvailable && oldSelStart == newSelStart &&
                    oldSelEnd == newSelEnd && newSelStart == newSelEnd &&
                    (candidatesStart != composer.start || candidatesEnd != composer.end)) composer.restoreRegion()
            }
        }
    }
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val layout = surface ?: return
        if (!isFullscreenMode && layout.isShown && layout.width > 0 && layout.height > 0) {
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
            layout.setTouchableRegion(outInsets.touchableRegion)
        }
    }

    override fun onWindowHidden() {
        savedText.stop()
        closeExtensionMenu()
        super.onWindowHidden()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        if (inputActive && viewActive) savedText.start()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        recordOwner("lifecycle.finishInputView", currentInputEditorInfo, finishingInput)
        panel?.cancelInput()
        viewActive = false
        resetAccessibilityOwner()
        guarded { if (policy.privateField) session.detachEditor() else session.finish() }
        composer.reset()
        strip?.clear()
        super.onFinishInputView(finishingInput)
    }
    override fun onFinishInput() {
        recordOwner("lifecycle.finishInput", currentInputEditorInfo)
        panel?.cancelInput()
        inputActive = false; viewActive = false
        resetAccessibilityOwner()
        guarded { session.detachEditor() }
        composer.reset(); strip?.clear()
        super.onFinishInput()
    }
    override fun onDestroy() {
        panel?.cancelInput()
        savedText.stop()
        if (::session.isInitialized) session.close()
        closeExtensionMenu()
        writes.close()
        settingsScope.cancel()
        inputActive = false
        super.onDestroy()
    }
    override fun onAppPrivateCommand(action: String?, data: android.os.Bundle?) {
        super.onAppPrivateCommand(action, data)
        if (inputActive && InputDiagnostics.enabled && action != null) session.withDriver { it.fixtureCommand(action) }
    }
    private var surface: com.flexyboard.app.ui.ImeSurface? = null
    override fun dump(fd: java.io.FileDescriptor, out: java.io.PrintWriter, args: Array<out String>) {
        super.dump(fd, out, args)
        session.withDriver { it.inspectDictionary() }
        InputDiagnostics.dump(out)
        out.println("Extensions page=${extensionPages.current?.id} generation=${session.generation}")
        val contextAvailable = session.withDriver { it.editorContextAvailable } == true
        out.println("Flexyboard editor: type=${policy.textType} correction=${policy.correction} " +
            "composing=${policy.allowComposing} candidates=${policy.showCandidates} " +
            "private=${policy.privateField} context=${if (contextAvailable) "native" else "unavailable"}")
        out.println("Flexyboard geometry: native=$width x $height flags=${window?.window?.attributes?.flags}")
        surface?.describe(out)
        if (InputDiagnostics.enabled) strip?.takeIf { it.isShown }?.describeCells(out)
        // Layout metadata only. Never dump editor text or candidate/user dictionary content.
        session.withDriver { driver ->
            driver.keys().forEach { key ->
                out.println("FLKey id=${key.id} keyboard=${key.keyboard} type=${key.type} " +
                    "center=${key.x},${key.y} size=${key.width},${key.height}")
                if (InputDiagnostics.compatibilityEnabled) key.labels.firstOrNull()?.takeIf { it.length == 1 && it[0] in '0'..'9' }?.let {
                    out.println("FlexyboardNumericKey digit=$it center=${key.x},${key.y}")
                }
            }
        }
    }
    override fun onEvaluateFullscreenMode() = false
}
