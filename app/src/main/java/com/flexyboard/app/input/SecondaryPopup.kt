package com.flexyboard.app.input

import com.flexyboard.app.engine.KeyShape
import com.flexyboard.app.engine.Point

/** Only literal secondary glyphs supplied by the engine can become hint actions. */
internal fun secondaryHint(key: KeyShape): String? = key.hint.takeIf {
    (key.type == 1 || key.type == 14) && it.isNotBlank() && it != key.labels.firstOrNull() &&
        it.codePointCount(0, it.length) == 1 && !Character.isLetter(it.codePointAt(0)) &&
        !Character.isISOControl(it.codePointAt(0))
}

/** Extra access through the existing secondary popup; the native letter layout stays intact. */
internal fun hardSignAlternative(language: String?, key: KeyShape): String? {
    if (language != "ru-RU" || key.type != 1) return null
    return when (key.labels.firstOrNull()) {
        "ь" -> "ъ"
        "Ь" -> "Ъ"
        else -> null
    }
}

/** Geometry remains local to the existing keyboard canvas. */
internal class SecondaryPopup(
    val key: KeyShape,
    val owner: Any,
    val symbols: List<String>,
    width: Float,
    height: Float,
    density: Float
) {
    val cellWidth = minOf(maxOf(44f * density, key.width), width / symbols.size)
    val left = (key.x - cellWidth / 2).coerceIn(0f, (width - cellWidth * symbols.size).coerceAtLeast(0f))
    val right = left + cellWidth * symbols.size
    private val cellHeight = minOf(key.height, 48 * density)
    private val keyTop = key.y - key.height / 2
    private val keyBottom = key.y + key.height / 2
    val top = if (keyTop >= cellHeight) keyTop - cellHeight
        else minOf(keyBottom, height - cellHeight).coerceAtLeast(0f)
    val bottom = top + cellHeight

    var selected: Int? = hit(Point(key.x, key.y))

    fun hit(point: Point): Int? {
        if (key.contains(point) && (point.y < top || point.y >= bottom)) return 0
        if (point.x >= left && point.x < right &&
            point.y >= minOf(top, keyTop) && point.y < maxOf(bottom, keyBottom)
        ) return ((point.x - left) / cellWidth).toInt().coerceIn(symbols.indices)
        return 0.takeIf { key.contains(point) }
    }
}
