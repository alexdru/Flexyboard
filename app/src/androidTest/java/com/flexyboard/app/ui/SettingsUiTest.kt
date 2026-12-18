package com.flexyboard.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.flexyboard.app.R
import com.flexyboard.app.engine.AppLanguage
import com.flexyboard.app.engine.KeyboardSettings
import com.flexyboard.app.ui.theme.FlexyTheme
import com.flexyboard.app.ui.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val resourcesReady = LocalResources(PackStatus.READY, PackStatus.READY)
    private val state = mutableStateOf(
        SettingsUiState(KeyboardSettings(onboardingComplete = true), ImeStatus.SELECTED, resourcesReady)
    )
    private val appLanguage = mutableStateOf(AppLanguage.SYSTEM)
    private var enableRequests = 0
    private var pickerRequests = 0
    private var checkRequests = 0

    private fun start(restoration: StateRestorationTester? = null, savedText: SavedTextSettingsModel? = null) {
        val content: @androidx.compose.runtime.Composable () -> Unit = {
            val ui = state.value
            FlexyTheme(ui.settings?.themeMode == ThemeMode.DARK, ui.settings?.dynamicColor ?: true) {
                SettingsApp(
                    ui,
                    edit = { change ->
                        state.value = ui.copy(settings = change.apply(checkNotNull(ui.settings)).normalized())
                    },
                    retrySettings = {},
                    verifyResources = { checkRequests++ },
                    dismissProblem = {},
                    enableIme = { enableRequests++ },
                    selectIme = { pickerRequests++ },
                    appLanguage = appLanguage.value,
                    setAppLanguage = { appLanguage.value = it },
                    savedTextModel = savedText
                )
            }
        }
        if (restoration == null) compose.setContent(content) else restoration.setContent(content)
    }

    private fun label(id: Int) = compose.activity.getString(id)
    private fun node(id: Int) = compose.onNodeWithText(label(id))
    private fun switch(id: Int) = compose.onNode(hasText(label(id)) and isToggleable())
    private fun click(id: Int) { node(id).performScrollTo().performClick() }

    @Test fun onboardingReflectsFrameworkStatusAndResourceErrors() {
        state.value = state.value.copy(settings = KeyboardSettings(), ime = ImeStatus.DISABLED)
        start()
        click(R.string.open_settings)
        compose.runOnIdle {
            check(enableRequests == 1)
            state.value = state.value.copy(ime = ImeStatus.ENABLED)
        }
        click(R.string.choose_keyboard)
        compose.runOnIdle {
            check(pickerRequests == 1)
            state.value = state.value.copy(ime = ImeStatus.SELECTED,
                resources = LocalResources(PackStatus.READY, PackStatus.UNAVAILABLE))
        }
        click(R.string.verify_resources)
        compose.runOnIdle {
            check(checkRequests == 1)
            state.value = state.value.copy(resources = resourcesReady)
        }
        compose.onNodeWithTag("system_test_field").performScrollTo().assertExists()
        click(R.string.open_flexyboard)
        node(R.string.status_selected).assertExists()
    }

    @Test fun keyboardSettingsAndResetUseCheckedSemantics() {
        start()
        click(R.string.screen_typing)
        switch(R.string.autocorrection).assertIsOn().performClick()
        switch(R.string.autocorrection).assertIsOff()
        switch(R.string.double_space_punctuation).performClick().assertIsOff()
        switch(R.string.repeated_punctuation).performClick().assertIsOn()
        click(R.string.reset_input_settings)
        node(R.string.reset_description).assertExists()
        compose.onNode(hasText(label(R.string.reset_input_settings)) and hasClickAction() and
            hasAnyAncestor(isDialog())).performClick()
        switch(R.string.autocorrection).assertIsOn()
        switch(R.string.double_space_punctuation).assertIsOn()
        switch(R.string.repeated_punctuation).assertIsOff()
        switch(R.string.backspace_undo).assertIsOff()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        click(R.string.screen_gestures)
        node(R.string.swipe_sensitivity_higher).performClick().assertIsSelected()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        click(R.string.screen_languages)
        val locale = compose.activity.resources.configuration.locales[0]
        val russian = java.util.Locale.forLanguageTag("ru-RU").getDisplayLanguage(locale)
            .replaceFirstChar { it.titlecase(locale) }
        compose.onNode(hasText(russian) and isToggleable()).performScrollTo().performClick().assertIsOff()
    }

    @Test fun extensionsControlVisibilityOrderAndDigitLayout() {
        start()
        click(R.string.screen_extensions)
        capture("extensions-settings")
        val numbersUp = compose.onNodeWithContentDescription(label(R.string.extension_move_up) + " · " +
            label(R.string.extension_numbers))
        numbersUp.performScrollTo()
        capture("extensions-order")
        switch(R.string.toolbar_visible).performScrollTo().performClick().assertIsOff()
        switch(R.string.extension_zero_first).performScrollTo().performClick().assertIsOn()
        numbersUp.performScrollTo().performClick()
        compose.runOnIdle {
            val settings = checkNotNull(state.value.settings)
            check(!settings.extensionBar.visible)
            check(settings.extensionBar.order.take(2).map { it.id } == listOf("predictions", "numbers"))
            check(settings.extensionBar.digits == "0123456789")
            check(settings.appearance.toolbar.visible)
        }
    }

    @Test fun savedTextSettingsNavigateAndPersistExplicitEdits() {
        val folder = java.nio.file.Files.createTempDirectory(compose.activity.cacheDir.toPath(), "settings-test").toFile()
        val context = object : android.content.ContextWrapper(compose.activity.applicationContext) {
            override fun getNoBackupFilesDir() = folder
        }
        val model = SavedTextSettingsModel(com.flexyboard.app.extensions.SavedTextStore(context))
        try {
            start(savedText = model)
            capture("home")
            click(R.string.screen_extensions)
            compose.onNode(hasAnyDescendant(hasText(label(R.string.clip_enable))) and hasClickAction(),
                useUnmergedTree = true).performScrollTo().performClick()
            compose.waitUntil(5_000) { !model.historyState.value.busy }
            switch(R.string.clip_enable).assertIsOff().performClick()
            compose.waitUntil(5_000) { model.historyState.value.value.enabled }
            switch(R.string.clip_enable).assertIsOn()
            capture("clipboard-settings")
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            click(R.string.screen_snippets)
            compose.waitUntil(5_000) { !model.snippetState.value.busy }
            click(R.string.snippet_add)
            compose.onNode(hasText(label(R.string.snippet_title)) and hasSetTextAction()).performTextInput("Fixture greeting")
            compose.onNode(hasText(label(R.string.snippet_body)) and hasSetTextAction()).performTextInput("Hello\nexample.test")
            compose.onNode(hasText(label(R.string.saved_text_save)) and hasClickAction()).performClick()
            compose.waitUntil(5_000) { model.snippetState.value.value.isNotEmpty() }
            compose.onNode(isDialog()).assertDoesNotExist()
            compose.onNodeWithText("Fixture greeting").assertExists()
            capture("snippets-settings")
            click(R.string.saved_text_delete)
            compose.onNode(hasText(label(R.string.saved_text_delete)) and hasAnyAncestor(isDialog())).performClick()
            compose.waitUntil(5_000) { model.snippetState.value.value.isEmpty() }
            compose.onNodeWithText("Fixture greeting").assertDoesNotExist()
        } finally {
            folder.deleteRecursively()
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val runner = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val output = androidx.test.platform.app.InstrumentationRegistry.getArguments()
            .getString("evidence", "task08a-extensions")
        require(output.matches(Regex("[a-z0-9-]+")))
        val directory = java.io.File(runner.targetContext.getExternalFilesDir(null), output).apply { mkdirs() }
        runner.uiAutomation.waitForIdle(350, 3000)
        val bitmap = checkNotNull(runner.uiAutomation.takeScreenshot())
        java.io.File(directory, "$name.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    @Test fun appearanceChildrenKeepKeyboardAndAppOptionsIndependent() {
        start()
        click(R.string.screen_appearance)
        click(R.string.keyboard_theme_picker)
        click(R.string.keyboard_theme_amoled)
        node(R.string.keyboard_theme_amoled).assertIsSelected()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        click(R.string.screen_customization)
        switch(R.string.space_language_label).performScrollTo().assertIsOn().performClick().assertIsOff()
        switch(R.string.secondary_input).performScrollTo().assertIsOn()
        compose.runOnIdle { check(state.value.settings?.themeMode == ThemeMode.SYSTEM) }
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        click(R.string.screen_haptics)
        switch(R.string.haptic_enabled).performClick().assertIsOff()
        click(R.string.haptic_reset)
        switch(R.string.haptic_enabled).assertIsOn()
    }

    @Test fun appLanguageSelectionKeepsActiveKeyboardLanguage() {
        state.value = state.value.copy(settings = KeyboardSettings(onboardingComplete = true, active = "ru-RU"))
        start()
        click(R.string.screen_app_language)
        compose.onNodeWithText("English").performClick().assertIsSelected()
        compose.runOnIdle {
            check(appLanguage.value == AppLanguage.ENGLISH)
            check(state.value.settings?.active == "ru-RU")
        }
    }

    @Test fun appearanceNavigationAndEditorRestore() {
        val restoration = StateRestorationTester(compose)
        start(restoration)
        click(R.string.screen_appearance)
        node(R.string.theme_dark).performClick().assertIsSelected()
        switch(R.string.dynamic_colors).performClick().assertIsOff()
        click(R.string.keyboard_theme_picker)
        compose.onNode(hasContentDescription(compose.activity.getString(
            R.string.visual_preview_access, label(R.string.language_en)
        ))).assertExists()
        restoration.emulateSavedInstanceStateRestore()
        node(R.string.keyboard_theme_amoled).assertExists()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithContentDescription(label(R.string.test_keyboard)).performClick()
        compose.onNodeWithTag("system_test_field").performTextInput("hello")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("system_test_field").assert(hasText("hello"))
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        node(R.string.theme_dark).assertIsSelected()
        switch(R.string.dynamic_colors).assertIsOff()
    }
}
