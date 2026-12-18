package com.flexyboard.app.ui.theme

import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object Design {
    val gap = 8.dp
    val inset = 20.dp
    val section = 24.dp
    val pageInset = 16.dp
    val readableWidth = 640.dp
    val fabClearance = 80.dp
    val icon = 24.dp
    val control = 48.dp
    val tonalElevation = 1.dp
}

private val shapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)
private val baselineType = Typography()
private val type = Typography(
    headlineLarge = baselineType.headlineLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.9).sp),
    headlineMedium = baselineType.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.55).sp),
    titleMedium = baselineType.titleMedium.copy(fontWeight = FontWeight.SemiBold)
)

internal val LocalKeyboardColors = staticCompositionLocalOf { AppearanceTokens.fallback(false) }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FlexyTheme(dark: Boolean, dynamic: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val keyboard = remember(context, configuration, dark, dynamic) {
        AppearanceTokens.colors(context, dark, dynamic)
    }
    val palette = remember(context, configuration, dark, dynamic) {
        if (dynamic) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            val base = if (dark) darkColorScheme() else lightColorScheme()
            base.copy(
                primary = Color(keyboard.accent),
                onPrimary = Color(keyboard.onAccent),
                primaryContainer = Color(keyboard.accentContainer),
                onPrimaryContainer = Color(keyboard.onAccentContainer),
                surface = Color(keyboard.surface),
                background = Color(keyboard.surface),
                onBackground = Color(keyboard.onSurface),
                onSurface = Color(keyboard.onSurface),
                surfaceVariant = Color(keyboard.panel),
                onSurfaceVariant = Color(keyboard.muted),
                surfaceContainer = Color(keyboard.key),
                surfaceContainerHigh = Color(keyboard.panel),
                outline = Color(keyboard.outline),
                outlineVariant = if (dark) Color(0xff47594e) else Color(0xffc4d2c8),
                surfaceTint = Color(keyboard.accent),
                secondary = if (dark) Color(0xffb2cebf) else Color(0xff425f51),
                onSecondary = if (dark) Color(0xff20372c) else Color.White,
                secondaryContainer = if (dark) Color(0xff324b3e) else Color(0xffd5e9db),
                onSecondaryContainer = if (dark) Color(0xffd5e9db) else Color(0xff20372c)
            )
        }
    }
    CompositionLocalProvider(LocalKeyboardColors provides keyboard) {
        MaterialExpressiveTheme(colorScheme = palette, typography = type, shapes = shapes, content = content)
    }
}
