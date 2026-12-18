package com.flexyboard.app.ui.theme

import android.content.Context
import androidx.core.graphics.ColorUtils
import com.flexyboard.app.engine.KeyboardAppearance
import com.flexyboard.app.engine.KeyboardColor
import com.flexyboard.app.engine.KeyboardSettings
import com.flexyboard.app.engine.KeyboardTheme

private val neutralLight = AppearanceColors(
    0xff305786.toInt(), -1, 0xffd4e5fb.toInt(), 0xff173b63.toInt(),
    0xfff7f9fc.toInt(), 0xffe1e5ec.toInt(), 0xfffafcff.toInt(),
    0xff1b222d.toInt(), 0xff46536a.toInt(), 0xff647184.toInt()
)
private val neutralDark = AppearanceColors(
    0xffa2c9fb.toInt(), 0xff10355b.toInt(), 0xff354e6b.toInt(), 0xffd5e7fc.toInt(),
    0xff141820.toInt(), 0xff232831.toInt(), 0xff373f4b.toInt(),
    0xffeef2f8.toInt(), 0xffbecadc.toInt(), 0xff8692a3.toInt()
)

private val flexyLight = AppearanceTokens.fallback(false).copy(
    panel = 0xffe6eee8.toInt(),
    surface = 0xfff9fcf8.toInt(),
    key = 0xfffcfefa.toInt(),
    accentContainer = 0xffcbe7d8.toInt(),
    accent = 0xff27624f.toInt()
)
private val flexyDark = AppearanceTokens.fallback(true).copy(
    panel = 0xff17251f.toInt(),
    surface = 0xff253b31.toInt(),
    key = 0xff2b3d34.toInt(),
    accentContainer = 0xff325446.toInt(),
    accent = 0xffa3e2ca.toInt()
)

internal fun keyboardPalette(context: Context, settings: KeyboardSettings, style: KeyboardAppearance = settings.appearance): AppearanceColors {
    val systemDark = ThemeMode.SYSTEM.isDark(context.resources.configuration)
    val appDark = settings.themeMode.isDark(context.resources.configuration)
    val base = when (style.theme) {
        KeyboardTheme.APP -> AppearanceTokens.colors(context, appDark, settings.dynamicColor)
        KeyboardTheme.SYSTEM -> if (systemDark) neutralDark else neutralLight
        KeyboardTheme.MATERIAL_YOU -> AppearanceTokens.colors(context, systemDark, true)
        KeyboardTheme.FLEXYBOARD -> if (systemDark) flexyDark else flexyLight
        KeyboardTheme.LIGHT -> neutralLight
        KeyboardTheme.DARK -> neutralDark
        KeyboardTheme.AMOLED -> neutralDark.copy(surface = 0xff000000.toInt(),
            panel = 0xff000000.toInt(), key = 0xff191b20.toInt(), accentContainer = 0xff193b54.toInt())
        KeyboardTheme.MINIMAL -> if (systemDark) neutralDark else neutralLight
    }
    return customPalette(base, style.colors) ?: base
}

internal fun customPalette(base: AppearanceColors, values: Map<KeyboardColor, Int>): AppearanceColors? {
    if (values.isEmpty()) return base
    val panel = values[KeyboardColor.BACKGROUND] ?: base.panel
    val key = values[KeyboardColor.KEY] ?: base.key
    val text = values[KeyboardColor.TEXT] ?: base.onSurface
    val accent = values[KeyboardColor.ACCENT] ?: base.accent
    if (ColorUtils.calculateContrast(text, panel) < 4.5 ||
        ColorUtils.calculateContrast(text, key) < 4.5 ||
        ColorUtils.calculateContrast(accent, panel) < 3
    ) return null
    val onAccent = if (ColorUtils.calculateContrast(-1, accent) >= 4.5) -1 else 0xff000000.toInt()
    val modifier = ColorUtils.blendARGB(panel, accent, .18f)
    val onModifier = if (ColorUtils.calculateContrast(text, modifier) >= 4.5) text
        else if (ColorUtils.calculateContrast(-1, modifier) >= 4.5) -1 else 0xff000000.toInt()
    return base.copy(panel = panel, surface = panel, key = key, onSurface = text, muted = text,
        accent = accent, onAccent = onAccent, accentContainer = modifier, onAccentContainer = onModifier)
}

internal fun AppearanceColors.role(role: KeyboardColor): Int = when (role) {
    KeyboardColor.BACKGROUND -> panel
    KeyboardColor.KEY -> key
    KeyboardColor.TEXT -> onSurface
    KeyboardColor.ACCENT -> accent
}
