package com.flexyboard.app.ui.theme

import android.content.Context
import android.content.res.Configuration
import android.os.Build

internal val Configuration.isShortLandscape: Boolean
    get() = orientation == Configuration.ORIENTATION_LANDSCAPE && screenHeightDp < 480

enum class ThemeMode(val id: String) {
    SYSTEM("system"), LIGHT("light"), DARK("dark");

    fun isDark(configuration: Configuration): Boolean = when (this) {
        SYSTEM -> configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        LIGHT -> false
        DARK -> true
    }

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

internal data class AppearanceColors(
    val accent: Int,
    val onAccent: Int,
    val accentContainer: Int,
    val onAccentContainer: Int,
    val surface: Int,
    val panel: Int,
    val key: Int,
    val onSurface: Int,
    val muted: Int,
    val outline: Int
)

internal object AppearanceTokens {
    private val light = AppearanceColors(
        0xff285b4c.toInt(), 0xffffffff.toInt(), 0xffb1efda.toInt(), 0xff07392e.toInt(),
        0xfff6faf5.toInt(), 0xffdce8df.toInt(), 0xfff0f6f0.toInt(), 0xff17211c.toInt(),
        0xff44534a.toInt(), 0xff718179.toInt()
    )
    private val dark = AppearanceColors(
        0xff9ad4c0.toInt(), 0xff0b372b.toInt(), 0xff214c3e.toInt(), 0xffbcecdc.toInt(),
        0xff111a16.toInt(), 0xff293a32.toInt(), 0xff374a40.toInt(), 0xffe0ebe3.toInt(),
        0xffbccdc3.toInt(), 0xff8da097.toInt()
    )

    val keyRadiusDp = 7
    val keyInsetDp = 1

    fun fallback(darkMode: Boolean) = if (darkMode) dark else light

    fun colors(context: Context, darkMode: Boolean, dynamic: Boolean): AppearanceColors {
        if (!dynamic) return fallback(darkMode)
        fun color(lightId: Int, darkId: Int) = context.getColor(if (darkMode) darkId else lightId)
        if (Build.VERSION.SDK_INT >= 34) {
            return AppearanceColors(
                color(android.R.color.system_primary_light, android.R.color.system_primary_dark),
                color(android.R.color.system_on_primary_light, android.R.color.system_on_primary_dark),
                color(android.R.color.system_primary_container_light, android.R.color.system_primary_container_dark),
                color(android.R.color.system_on_primary_container_light, android.R.color.system_on_primary_container_dark),
                color(android.R.color.system_surface_light, android.R.color.system_surface_dark),
                color(android.R.color.system_surface_container_high_light, android.R.color.system_surface_container_high_dark),
                color(android.R.color.system_surface_container_low_light, android.R.color.system_surface_container_highest_dark),
                color(android.R.color.system_on_surface_light, android.R.color.system_on_surface_dark),
                color(android.R.color.system_on_surface_variant_light, android.R.color.system_on_surface_variant_dark),
                color(android.R.color.system_outline_light, android.R.color.system_outline_dark)
            )
        }
        return AppearanceColors(
            color(android.R.color.system_accent1_600, android.R.color.system_accent1_200),
            color(android.R.color.system_accent1_0, android.R.color.system_accent1_800),
            color(android.R.color.system_accent1_100, android.R.color.system_accent1_700),
            color(android.R.color.system_accent1_900, android.R.color.system_accent1_100),
            color(android.R.color.system_neutral1_10, android.R.color.system_neutral1_900),
            color(android.R.color.system_neutral1_100, android.R.color.system_neutral1_800),
            color(android.R.color.system_neutral1_10, android.R.color.system_neutral1_700),
            color(android.R.color.system_neutral1_900, android.R.color.system_neutral1_100),
            color(android.R.color.system_neutral2_700, android.R.color.system_neutral2_200),
            color(android.R.color.system_neutral2_500, android.R.color.system_neutral2_400)
        )
    }
}
