package flexyboard.engine

import kotlin.math.abs

internal data class SpatialAdjustment(val x: Double = 0.0, val y: Double = 0.0,
                                      val scaleX: Double = 1.0, val scaleY: Double = 1.0)

/** Optional in-memory calibration for the standard letter layouts. Never changes the DOWN hit. */
class PersonalSpatialModel(private val base: TrajectorySpatialModel = TrajectorySpatialModel()) : SpatialModel {
    private data class Bucket(val language: InputLanguage, val row: Int, val shortTap: Boolean)
    private class Stats {
        var count = 0
        var x = 0.0
        var y = 0.0
        var xx = 0.0
        var yy = 0.0

        fun add(dx: Double, dy: Double) {
            count = (count + 1).coerceAtMost(128)
            val alpha = 1.0 / count
            x += alpha * (dx - x)
            y += alpha * (dy - y)
            xx += alpha * (dx * dx - xx)
            yy += alpha * (dy * dy - yy)
        }

        fun estimate(): SpatialAdjustment {
            if (count < MINIMUM) return SpatialAdjustment()
            val weight = count / (count + 12.0)
            return SpatialAdjustment(
                (x * weight).coerceIn(-.20, .20), (y * weight).coerceIn(-.20, .20),
                (1 + weight * ((xx - x * x) / .04 - 1)).coerceIn(.90, 1.10),
                (1 + weight * ((yy - y * y) / .04 - 1)).coerceIn(.90, 1.10),
            )
        }
    }

    private val buckets = mutableMapOf<Bucket, Stats>()

    fun reset(language: InputLanguage? = null) {
        buckets.keys.removeAll { language == null || it.language == language }
    }

    private fun rows(geometry: KeyboardGeometry) =
        geometry.keys.filter { it.spec.action == KeyAction.TYPE }.map { it.bounds.top }.distinct().sorted().take(3)

    override fun observe(geometry: KeyboardGeometry, touch: TouchSample, shift: ShiftState): SpatialObservation? {
        if (geometry.page != KeyboardPage.LETTERS) return base.observe(geometry, touch, shift)
        val rows = rows(geometry)
        return base.observeAdjusted(geometry, touch, shift) { top ->
            buckets[Bucket(geometry.language, rows.indexOf(top), touch.durationMs < 70)]?.estimate() ?: SpatialAdjustment()
        }
    }

    internal fun confirm(geometry: KeyboardGeometry, spelling: String, observations: List<WordTouch>) {
        if (geometry.page != KeyboardPage.LETTERS) return
        val rows = rows(geometry)
        for ((offset, observation) in observations) {
            val hit = geometry.hit(observation.touch.down) ?: continue
            val row = rows.indexOf(hit.bounds.top)
            val letter = spelling.getOrNull(offset)?.takeIf(Char::isLetter)?.toString() ?: continue
            if (row < 0 || !letter.equals(observation.raw, ignoreCase = true) ||
                !letter.equals(hit.spec.label, ignoreCase = true)) continue
            val bounds = hit.bounds
            val dx = (observation.touch.down.x - bounds.center.x) / bounds.width
            val dy = (observation.touch.down.y - bounds.center.y) / bounds.height
            if (abs(dx) > .40 || abs(dy) > .40) continue
            buckets.getOrPut(Bucket(geometry.language, row, observation.touch.durationMs < 70), ::Stats).add(dx, dy)
        }
    }

    companion object {
        internal const val MINIMUM = 24
    }
}
