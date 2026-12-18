package com.flexyboard.app.ui

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigation3.rememberListDetailSceneStrategy
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.flexyboard.app.R
import com.flexyboard.app.engine.AppLanguage
import com.flexyboard.app.ui.theme.Design
import kotlinx.serialization.Serializable

@Serializable
internal enum class SettingsRoute(val title: Int, val icon: Int = 0) : NavKey {
    ONBOARDING(R.string.app_name),
    HOME(R.string.app_name),
    TYPING(R.string.screen_typing, R.drawable.ic_typing),
    GESTURES(R.string.screen_gestures, R.drawable.ic_gestures),
    LANGUAGES(R.string.screen_languages, R.drawable.ic_languages),
    THEMES(R.string.screen_themes, R.drawable.ic_appearance),
    HAPTICS(R.string.screen_haptics, R.drawable.ic_tool_vibrate),
    APPEARANCE(R.string.screen_appearance, R.drawable.ic_appearance),
    EXTENSIONS(R.string.screen_extensions, R.drawable.ic_tool_emoji),
    PRIVACY(R.string.screen_privacy, R.drawable.ic_privacy),
    ABOUT(R.string.screen_about, R.drawable.ic_about),
    TRYOUT(R.string.screen_preview),
    CUSTOMIZATION(R.string.screen_customization),
    APP_LANGUAGE(R.string.screen_app_language, R.drawable.ic_languages),
    DICTIONARY(R.string.personal_dictionary, R.drawable.ic_typing),
    SPELL_CHECKING(R.string.spell_checking, R.drawable.ic_languages),
    CLIPBOARD(R.string.extension_clipboard, R.drawable.ic_tool_paste),
    SNIPPETS(R.string.screen_snippets, R.drawable.ic_typing)
}

internal val sections = listOf(SettingsRoute.LANGUAGES, SettingsRoute.TYPING, SettingsRoute.GESTURES,
    SettingsRoute.APPEARANCE, SettingsRoute.EXTENSIONS, SettingsRoute.HAPTICS, SettingsRoute.APP_LANGUAGE, SettingsRoute.PRIVACY, SettingsRoute.ABOUT)

private val appearanceChildren = setOf(SettingsRoute.THEMES, SettingsRoute.CUSTOMIZATION)
private val languageChildren = setOf(SettingsRoute.DICTIONARY, SettingsRoute.SPELL_CHECKING)
private val extensionChildren = setOf(SettingsRoute.CLIPBOARD, SettingsRoute.SNIPPETS)

internal fun SettingsRoute.catalogRoute() = when (this) {
    in appearanceChildren -> SettingsRoute.APPEARANCE
    in languageChildren -> SettingsRoute.LANGUAGES
    in extensionChildren -> SettingsRoute.EXTENSIONS
    else -> this
}

@OptIn(ExperimentalMaterial3AdaptiveApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SettingsApp(
    state: SettingsUiState,
    edit: (SettingsEdit) -> Unit,
    retrySettings: () -> Unit,
    verifyResources: () -> Unit,
    dismissProblem: (SettingsProblem) -> Unit,
    enableIme: () -> Unit,
    selectIme: () -> Unit,
    appLanguage: AppLanguage = AppLanguage.SYSTEM,
    setAppLanguage: (AppLanguage) -> Unit = {},
    languageActions: LanguageActions = LanguageActions(),
    savedTextModel: SavedTextSettingsModel? = null
) {
    val settings = state.settings
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        if (settings == null) {
            Box(Modifier.safeDrawingPadding().fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Design.gap)) {
                    if (state.problem == SettingsProblem.READ) {
                        BodyNote(stringResource(R.string.settings_read_error))
                        Button(onClick = retrySettings) { Text(stringResource(R.string.retry_action)) }
                    } else {
                        CircularProgressIndicator()
                        BodyNote(stringResource(R.string.settings_loading))
                    }
                }
            }
            return@Surface
        }

        val backStack = rememberNavBackStack(SettingsRoute.HOME)
        LaunchedEffect(backStack) {
            if (backStack.getOrNull(1) == SettingsRoute.THEMES) backStack.add(1, SettingsRoute.APPEARANCE)
        }
        val currentLanguage by rememberUpdatedState(appLanguage)
        val updateLanguage by rememberUpdatedState(setAppLanguage)
        // Home is always the stable root. Until completion, only the guided setup is exposed.
        val latestState by rememberUpdatedState(state)
        val latestEdit by rememberUpdatedState(edit)
        val latestLanguageActions by rememberUpdatedState(languageActions)
        val snackbars = remember { SnackbarHostState() }
        val problem = state.problem
        if (problem != null) {
            val message = stringResource(when (problem) {
                SettingsProblem.READ -> R.string.settings_read_error
                SettingsProblem.WRITE -> R.string.input_settings_error
                SettingsProblem.LAST_LANGUAGE -> R.string.language_required
                SettingsProblem.SYSTEM -> R.string.system_error
            })
            LaunchedEffect(problem, message) {
                snackbars.showSnackbar(message)
                dismissProblem(problem)
            }
        }

        val strategy = rememberListDetailSceneStrategy<NavKey>(
            backNavigationBehavior = BackNavigationBehavior.PopLatest
        )
        val decorators = listOf(rememberSaveableStateHolderNavEntryDecorator<NavKey>())
        val goBack: () -> Unit = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) }
        val navigate: (SettingsRoute) -> Unit = { route ->
            val current = backStack.last()
            if (current != route) {
                if (route in sections && backStack.size > 1) {
                    while (backStack.size > 2) backStack.removeAt(backStack.lastIndex)
                    backStack[1] = route
                } else {
                    backStack.add(route)
                }
            }
        }

        val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
        val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
        val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
        val transition = { sign: Int ->
            (fadeIn(effects) + slideInHorizontally(spatial) { sign * it / 8 }) togetherWith
                (fadeOut(effects) + slideOutHorizontally(spatial) { -sign * it / 8 })
        }
        Box(Modifier.fillMaxSize()) {
            NavDisplay(
                transitionSpec = { transition(direction) },
                popTransitionSpec = { transition(-direction) },
                predictivePopTransitionSpec = { edge -> transition(if (edge == 1) 1 else -1) },
                backStack = backStack,
                onBack = goBack,
                sceneStrategies = listOf(strategy),
                entryDecorators = decorators,
                entryProvider = { key ->
                    val route = key as SettingsRoute
                    val metadata = when {
                        route == SettingsRoute.HOME -> ListDetailSceneStrategy.listPane()
                        route in sections || route in appearanceChildren || route in languageChildren || route in extensionChildren ->
                            ListDetailSceneStrategy.detailPane()
                        else -> emptyMap()
                    }
                    NavEntry(key, metadata = metadata) {
                        // NavDisplay retains entries by key. Read changing data inside the entry.
                        val ui = latestState
                        val saved = checkNotNull(ui.settings)
                        val shown = if (route == SettingsRoute.HOME && !saved.onboardingComplete) {
                            SettingsRoute.ONBOARDING
                        } else route
                        key(shown) {
                            SettingsPage(
                                title = stringResource(shown.title),
                                back = goBack.takeUnless { route == SettingsRoute.HOME },
                                keyboardTryout = shown == SettingsRoute.TRYOUT,
                                scrollContent = shown != SettingsRoute.DICTIONARY && shown !in extensionChildren,
                                tryTyping = if (shown == SettingsRoute.HOME &&
                                    backStack.last() == SettingsRoute.HOME ||
                                    shown == SettingsRoute.APPEARANCE || shown == SettingsRoute.EXTENSIONS
                                ) ({ navigate(SettingsRoute.TRYOUT) }) else null
                            ) {
                                when (shown) {
                                    SettingsRoute.ONBOARDING -> Onboarding(
                                        ui, enableIme, selectIme, verifyResources,
                                        complete = { latestEdit(SettingsEdit.CompleteOnboarding) }
                                    )
                                    SettingsRoute.HOME -> Home(
                                        ui, (backStack.last() as SettingsRoute).catalogRoute(), enableIme, selectIme, navigate, verifyResources
                                    )
                                    SettingsRoute.TYPING -> Typing(saved, latestEdit, navigate) { navigate(SettingsRoute.TRYOUT) }
                                    SettingsRoute.GESTURES -> Gestures(saved, latestEdit) { navigate(SettingsRoute.TRYOUT) }
                                    SettingsRoute.LANGUAGES -> LanguageSettings(ui, latestEdit, selectIme, verifyResources,
                                        latestLanguageActions, navigate)
                                    SettingsRoute.DICTIONARY -> PersonalDictionaryScreen(ui.dictionary, saved.active, latestLanguageActions)
                                    SettingsRoute.SPELL_CHECKING -> SpellCheckingSettings(ui.spellChecker, saved.active,
                                        latestLanguageActions.openSpellSettings) { navigate(SettingsRoute.TRYOUT) }
                                    SettingsRoute.THEMES -> KeyboardThemes(saved, latestEdit, customization = false)
                                    SettingsRoute.CUSTOMIZATION -> KeyboardThemes(saved, latestEdit, customization = true)
                                    SettingsRoute.HAPTICS -> HapticScreen(saved.haptics, latestEdit)
                                    SettingsRoute.APPEARANCE -> AppearanceSettings(saved, latestEdit, navigate)
                                    SettingsRoute.APP_LANGUAGE -> AppLanguageSettings(currentLanguage, updateLanguage)
                                    SettingsRoute.EXTENSIONS -> ExtensionsScreen(saved, latestEdit, navigate.takeIf { savedTextModel != null })
                                    SettingsRoute.CLIPBOARD -> savedTextModel?.let { ClipboardSettings(it) } ?: Unit
                                    SettingsRoute.SNIPPETS -> savedTextModel?.let { SnippetsSettings(it) } ?: Unit
                                    SettingsRoute.PRIVACY -> Privacy()
                                    SettingsRoute.ABOUT -> About()
                                    SettingsRoute.TRYOUT -> Tryout(
                                        ui, enableIme, selectIme, verifyResources
                                    )
                                }
                            }
                        }
                    }
                }
            )
            SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(Design.gap))
        }
    }
}
