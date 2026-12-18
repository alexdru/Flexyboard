package com.flexyboard.app.ui

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.platform.LocalConfiguration
import com.flexyboard.app.engine.KeyboardSettings
import com.flexyboard.app.ui.theme.FlexyTheme
import com.flexyboard.app.ui.theme.ThemeMode

private val readyResources = LocalResources(PackStatus.READY, PackStatus.READY)
private val settings = KeyboardSettings(onboardingComplete = true)

@Preview(name = "Onboarding · compact · EN", widthDp = 384, heightDp = 840, locale = "en")
@Preview(name = "Onboarding · dark · RU", widthDp = 384, heightDp = 840,
    uiMode = Configuration.UI_MODE_NIGHT_YES, locale = "ru")
@Composable
private fun OnboardingPreview() {
    FlexyTheme(ThemeMode.SYSTEM.isDark(LocalConfiguration.current), dynamic = false) {
        SettingsPage("Flexyboard") {
            Onboarding(SettingsUiState(settings, ImeStatus.DISABLED, readyResources), {}, {}, {}, {})
        }
    }
}

@Preview(name = "Home · medium · EN", widthDp = 700, heightDp = 900, locale = "en", wallpaper = 2)
@Preview(name = "Home · expanded · landscape", widthDp = 1100, heightDp = 720, locale = "en", wallpaper = 1)
@Preview(name = "Home · RTL · large type", widthDp = 384, heightDp = 840, fontScale = 1.6f, locale = "ar")
@Composable
private fun HomePreview() {
    FlexyTheme(dark = false, dynamic = true) {
        SettingsApp(SettingsUiState(settings, ImeStatus.SELECTED, readyResources), {}, {}, {}, {}, {}, {})
    }
}

@Preview(name = "Appearance · RU · dark", widthDp = 384, heightDp = 820,
    uiMode = Configuration.UI_MODE_NIGHT_YES, locale = "ru")
@Composable
private fun AppearancePreview() {
    FlexyTheme(dark = true, dynamic = false) {
        SettingsPage("Внешний вид") { AppearanceSettings(settings.copy(active = "ru-RU"), {}, {}) }
    }
}

@Preview(name = "Onboarding · enabled · pack error", widthDp = 384, heightDp = 860, locale = "en")
@Composable
private fun ResourceErrorPreview() {
    FlexyTheme(dark = false, dynamic = false) {
        SettingsPage("Flexyboard") {
            Onboarding(
                SettingsUiState(settings, ImeStatus.ENABLED, LocalResources(PackStatus.READY, PackStatus.UNAVAILABLE)),
                {}, {}, {}, {}
            )
        }
    }
}

@Preview(name = "Loading settings", widthDp = 384, heightDp = 700, locale = "en")
@Composable
private fun LoadingPreview() {
    FlexyTheme(dark = false, dynamic = false) {
        SettingsApp(SettingsUiState(), {}, {}, {}, {}, {}, {})
    }
}
