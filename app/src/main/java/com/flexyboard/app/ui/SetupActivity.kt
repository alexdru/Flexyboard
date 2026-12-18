package com.flexyboard.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.FileObserver
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.flexyboard.app.engine.AppLanguage
import com.flexyboard.app.engine.KeyboardSettingsStore
import com.flexyboard.app.ime.KeyboardService
import com.flexyboard.app.ui.theme.FlexyTheme
import com.flexyboard.app.ui.theme.ThemeMode

class SetupActivity : ComponentActivity() {
    private val model by viewModels<SettingsViewModel> {
        viewModelFactory { initializer { SettingsViewModel(SettingsRepository(applicationContext)) } }
    }

    private val savedTextModel by viewModels<SavedTextSettingsModel> {
        viewModelFactory { initializer {
            SavedTextSettingsModel(com.flexyboard.app.extensions.SavedTextStore(applicationContext))
        } }
    }

    private val settingsObserver by lazy {
        object : FileObserver(filesDir, MOVED_TO or CLOSE_WRITE or DELETE) {
            override fun onEvent(event: Int, path: String?) {
                if (path == "keyboard-settings.json") runOnUiThread {
                    if (!isDestroyed) model.refreshSettings()
                }
            }
        }
    }

    private var appliedLegacyLanguage = AppLanguage.SYSTEM
    private val systemChoice = mutableStateOf(AppLanguage.SYSTEM)

    override fun attachBaseContext(newBase: Context) {
        if (Build.VERSION.SDK_INT < 33) {
            appliedLegacyLanguage = runCatching { KeyboardSettingsStore(newBase).load().legacyAppLanguage }
                .getOrDefault(AppLanguage.SYSTEM)
        }
        super.attachBaseContext(AppLocales.context(newBase, appliedLegacyLanguage))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        WindowCompat.enableEdgeToEdge(window)
        refreshAppLanguage()
        setContent {
            val state = model.state.collectAsStateWithLifecycle().value
            val language = if (Build.VERSION.SDK_INT >= 33) systemChoice.value
                else state.settings?.legacyAppLanguage ?: appliedLegacyLanguage
            LaunchedEffect(language) {
                if (Build.VERSION.SDK_INT < 33 && language != appliedLegacyLanguage) recreate()
            }
            val dark = (state.settings?.themeMode ?: ThemeMode.SYSTEM).isDark(LocalConfiguration.current)
            SideEffect { updateSystemBars(dark) }
            FlexyTheme(dark, state.settings?.dynamicColor ?: true) {
                SettingsApp(
                    state = state,
                    edit = model::edit,
                    retrySettings = model::refreshSettings,
                    verifyResources = model::verifyResources,
                    dismissProblem = model::dismissProblem,
                    enableIme = ::openInputSettings,
                    selectIme = ::showImePicker,
                    appLanguage = language,
                    setAppLanguage = ::setAppLanguage,
                    savedTextModel = savedTextModel,
                    languageActions = LanguageActions(model::dictionary, model::importPinned, model::cancelImport,
                        ::openSpellSettings)
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        settingsObserver.startWatching()
    }

    override fun onResume() {
        super.onResume()
        refreshAppLanguage()
        refreshStatus()
        model.refreshSpellChecker()
    }

    private fun openSpellSettings() {
        try {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            model.showProblem(SettingsProblem.SYSTEM)
        }
    }

    override fun onStop() {
        settingsObserver.stopWatching()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshStatus()
    }

    private var lastDark: Boolean? = null
    private fun updateSystemBars(dark: Boolean) {
        if (lastDark == dark) return
        lastDark = dark
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    private fun refreshStatus() {
        val manager = getSystemService(InputMethodManager::class.java)
        val own = ComponentName(this, KeyboardService::class.java)
        val registered = manager.inputMethodList.firstOrNull {
            ComponentName(it.packageName, it.serviceName) == own
        }
        val enabled = registered != null && manager.enabledInputMethodList.any { it.id == registered.id }
        val selected = if (Build.VERSION.SDK_INT >= 34) manager.currentInputMethodInfo?.id else
            Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        model.updateIme(when {
            registered == null -> ImeStatus.MISSING
            !enabled -> ImeStatus.DISABLED
            registered.id == selected -> ImeStatus.SELECTED
            else -> ImeStatus.ENABLED
        })
        model.refreshSettings()
    }

    private fun refreshAppLanguage() {
        if (Build.VERSION.SDK_INT >= 33) systemChoice.value = AppLocales.systemChoice(this)
    }

    private fun setAppLanguage(language: AppLanguage) {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                AppLocales.setSystemChoice(this, language)
                refreshAppLanguage()
            } catch (_: IllegalArgumentException) {
                model.showProblem(SettingsProblem.SYSTEM)
            }
        } else model.edit(SettingsEdit.LegacyAppLanguage(language))
    }

    private fun openInputSettings() {
        try {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            model.showProblem(SettingsProblem.SYSTEM)
        }
    }

    private fun showImePicker() {
        getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }
}
