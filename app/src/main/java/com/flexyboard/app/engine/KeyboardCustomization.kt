package com.flexyboard.app.engine

import org.json.JSONArray
import org.json.JSONObject

enum class KeyboardTheme { APP, SYSTEM, MATERIAL_YOU, FLEXYBOARD, LIGHT, DARK, AMOLED, MINIMAL }
enum class KeyFont(val family: String) { SYSTEM("sans-serif"), CONDENSED("sans-serif-condensed") }
enum class KeyWeight(val weight: Int) { REGULAR(400), MEDIUM(500), SEMIBOLD(600) }
enum class ToolbarAction { SELECT_ALL, COPY, CURSOR, PASTE, CUT, EMOJI, LANGUAGE }
enum class KeyboardColor { BACKGROUND, KEY, TEXT, ACCENT }
enum class FeedbackIntensity { SYSTEM, LIGHT, MEDIUM, STRONG }

data class ToolbarSettings(
    val visible: Boolean = true,
    val compact: Boolean = false,
    val actions: Set<ToolbarAction> = ToolbarAction.entries.toSet()
) {
    val heightDp get() = if (compact) 48 else 52
}

data class KeyboardAppearance(
    val theme: KeyboardTheme = KeyboardTheme.FLEXYBOARD,
    val colors: Map<KeyboardColor, Int> = emptyMap(),
    val radiusDp: Int = 10,
    val insetDp: Int = 2,
    val outerPaddingDp: Int = 5,
    val backgrounds: Boolean? = null,
    val heightPercent: Int = 100,
    val font: KeyFont = KeyFont.SYSTEM,
    val weight: KeyWeight = KeyWeight.MEDIUM,
    val labelSp: Int = 23,
    val secondarySp: Int = 10,
    val secondary: Boolean = false,
    val secondaryInput: Boolean = true,
    val spaceLanguage: Boolean = true,
    val highlight: Boolean = true,
    val toolbar: ToolbarSettings = ToolbarSettings(compact = true)
) {
    val panelHeightDp get() = panelHeightDp(shortLandscape = false)
    fun panelHeightDp(shortLandscape: Boolean): Int = (if (shortLandscape) 150 else 240) * heightPercent / 100
    val keyBackgrounds get() = backgrounds ?: (theme != KeyboardTheme.MINIMAL)

    fun normalized() = copy(
        colors = colors.mapValues { (_, value) -> value or 0xff000000.toInt() },
        radiusDp = radiusDp.coerceIn(0, 16),
        insetDp = insetDp.coerceIn(0, 4),
        outerPaddingDp = outerPaddingDp.coerceIn(0, 12),
        heightPercent = heightPercent.coerceIn(80, 120),
        labelSp = labelSp.coerceIn(16, 28),
        secondarySp = secondarySp.coerceIn(8, 14)
    )

    fun resetTypography() = copy(
        font = KeyFont.SYSTEM, weight = KeyWeight.MEDIUM, labelSp = 23,
        secondarySp = 10, secondary = false
    )
}

data class HapticSettings(
    val enabled: Boolean = true,
    val keys: Boolean = true,
    val gestures: Boolean = true,
    val actions: Boolean = true,
    val repeatDelete: Boolean = false,
    val trackpad: Boolean = true,
    val cursor: Boolean = false,
    val keyIntensity: FeedbackIntensity = FeedbackIntensity.SYSTEM,
    val gestureIntensity: FeedbackIntensity = FeedbackIntensity.SYSTEM
)

private inline fun <reified T : Enum<T>> JSONObject.choice(key: String, default: T): T =
    enumValues<T>().firstOrNull { it.name == optString(key) } ?: default

internal fun decodeAppearance(value: JSONObject?): KeyboardAppearance {
    val json = value ?: return KeyboardAppearance(theme = KeyboardTheme.APP, radiusDp = 7,
        insetDp = 1, toolbar = ToolbarSettings())
    val toolbar = json.optJSONObject("toolbar")
    val actions = toolbar?.optJSONArray("actions")?.let { list ->
        (0 until list.length()).mapNotNull { index ->
            ToolbarAction.entries.firstOrNull { it.name == list.optString(index) }
        }.toSet()
    }
    val toolbarActions = if (toolbar != null && !toolbar.has("actionVersion") &&
        actions == ToolbarAction.entries.filterNot { it == ToolbarAction.EMOJI }.toSet()
    ) actions + ToolbarAction.EMOJI else actions
    val colors = json.optJSONObject("colors")
    return KeyboardAppearance(
        theme = json.choice("theme", KeyboardTheme.APP),
        colors = KeyboardColor.entries.mapNotNull { role ->
            (colors?.opt(role.name) as? Number)?.toInt()?.let { role to it }
        }.toMap(),
        radiusDp = json.optInt("radiusDp", 7),
        insetDp = json.optInt("insetDp", 1),
        outerPaddingDp = json.optInt("outerPaddingDp", 5),
        backgrounds = json.opt("backgrounds") as? Boolean,
        heightPercent = json.optInt("heightPercent", 100),
        font = json.choice("font", KeyFont.SYSTEM),
        weight = json.choice("weight", KeyWeight.MEDIUM),
        labelSp = json.optInt("labelSp", 23),
        secondarySp = json.optInt("secondarySp", 10),
        secondary = json.optBoolean("secondary", false),
        secondaryInput = json.optBoolean("secondaryInput", true),
        spaceLanguage = json.optBoolean("spaceLanguage", true),
        highlight = json.optBoolean("highlight", true),
        toolbar = ToolbarSettings(
            toolbar?.optBoolean("visible", true) ?: true,
            toolbar?.optBoolean("compact", false) ?: false,
            toolbarActions ?: ToolbarAction.entries.toSet()
        )
    ).normalized()
}

internal fun KeyboardAppearance.encode(): JSONObject = JSONObject()
    .put("theme", theme.name)
    .put("colors", JSONObject(colors.mapKeys { it.key.name }))
    .put("radiusDp", radiusDp).put("insetDp", insetDp).put("outerPaddingDp", outerPaddingDp)
    .put("backgrounds", backgrounds)
    .put("heightPercent", heightPercent).put("font", font.name).put("weight", weight.name)
    .put("labelSp", labelSp).put("secondarySp", secondarySp).put("secondary", secondary)
    .put("secondaryInput", secondaryInput).put("spaceLanguage", spaceLanguage)
    .put("highlight", highlight)
    .put("toolbar", JSONObject().put("visible", toolbar.visible).put("compact", toolbar.compact)
        .put("actionVersion", 1)
        .put("actions", JSONArray(ToolbarAction.entries.filter { it in toolbar.actions }.map { it.name })))

internal fun decodeHaptics(value: JSONObject?): HapticSettings {
    val json = value ?: return HapticSettings()
    return HapticSettings(
        enabled = json.optBoolean("enabled", true),
        keys = json.optBoolean("keys", true),
        gestures = json.optBoolean("gestures", true),
        actions = json.optBoolean("actions", true),
        repeatDelete = json.optBoolean("repeatDelete", false),
        trackpad = json.optBoolean("trackpad", true),
        cursor = json.optBoolean("cursor", false),
        keyIntensity = json.choice("keyIntensity", FeedbackIntensity.SYSTEM),
        gestureIntensity = json.choice("gestureIntensity", FeedbackIntensity.SYSTEM)
    )
}

internal fun HapticSettings.encode(): JSONObject = JSONObject()
    .put("enabled", enabled).put("keys", keys).put("gestures", gestures).put("actions", actions)
    .put("repeatDelete", repeatDelete).put("trackpad", trackpad).put("cursor", cursor)
    .put("keyIntensity", keyIntensity.name).put("gestureIntensity", gestureIntensity.name)
