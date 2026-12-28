package dev.inkweaver.app.form

import kotlin.math.sqrt
import kotlin.math.atan2
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * How high the ground lies (IW-53). It is level out to [level] metres, where the person and the creature walk, then rises
 * and falls in long lines that fit the composition, and is level again before the far ridges. One function for the ground,
 * the things that stand on it and the plants.
 */
class Land internal constructor(
    /** Null for level ground everywhere. */
    val way: Composition?,
    val level: Float = LEVEL,
    private val sea: Boolean = false,
    seed: Long = 0L,
    /** A summit above the clouds: level to an uneven rim, then it falls away and there is no more ground. */
    val summit: Boolean = false,
) {
    private val turn = ((seed and 0xffff) % 628) / 100f

    val flat get() = way == null && !summit

    /**
     * Metres from where the person stands ([WorldLayout.VIEWER_Z]) to the rim of a summit toward [angle] (atan2 of
     * z and x about that place): [level] ahead, [BEHIND] or as far at the back, uneven.
     */
    fun edge(angle: Float): Float {
        if (!summit) return Float.MAX_VALUE
        val back = (1f + sin(angle)) / 2f
        val uneven = 0.28f * sin(angle * 3f + turn) + 0.15f * sin(angle * 7f + 2f * turn) + 0.07f * sin(angle * 13f - turn)
        return level + (max(BEHIND, level) - level) * back + uneven
    }

    /** Where the ground of a summit ends, at the foot of the fall, measured like [edge]. */
    fun end(angle: Float): Float = if (summit) edge(angle) + FALL_WIDTH else Float.MAX_VALUE

    /** Whether a circle of [wide] metres around the place lies on the summit, short of the rim. */
    fun onTop(x: Float, z: Float, wide: Float = 0f): Boolean {
        if (!summit) return true
        val dz = z - WorldLayout.VIEWER_Z
        val r = hypot(x, dz)
        val to = atan2(dz, x)
        if (wide <= 0f) return r <= edge(to)
        // Well inside the least the rim can be.
        if (r + wide <= level - UNEVEN) return true
        // The circle's far side along every direction that it covers, not only the one of its middle.
        val span = if (r > wide) asin(wide / r) else PI.toFloat()
        return (-SPAN_STEPS..SPAN_STEPS).all {
            val d = span * it / SPAN_STEPS
            val across = r * sin(d)
            r * cos(d) + sqrt(max(0f, wide * wide - across * across)) <= edge(to + d)
        }
    }

    fun height(x: Float, z: Float): Float {
        if (summit) {
            val dz = z - WorldLayout.VIEWER_Z
            val a = atan2(dz, x)
            val r = hypot(x, dz)
            val rim = edge(a)
            // The meadow lifts a little toward the rim at both sides.
            val lift = SIDE_LIFT * cos(a) * cos(a) * smooth(rim - LIFT_OVER, rim, r)
            val out = ((r - rim) / FALL_WIDTH).coerceIn(0f, 1f)
            val deep = 8.5f + 1.5f * sin(a * 5f + 3f * turn)
            return lift - deep * out * sqrt(out)
        }
        val way = way ?: return 0f
        val r = hypot(x, z)
        if (r <= level || r >= END) return 0f
        val rise = smooth(level, level + BLEND, r) * (1f - smooth(FADE, END, r))
        val lines = 0.55f * sin(x * 0.17f + z * 0.07f + turn) + 0.4f * sin(z * 0.13f - x * 0.05f + 2f * turn)
        val px = way.landmarkX
        val pz = way.landmarkZ
        val shape = when (way) {
            // Up to the peak: one broad swell under the landmark, with a shoulder that leads to it.
            Composition.TALL_PEAK -> (if (sea) 4f else 3.4f) * bump(x - px, z - pz, 14f) + 1.4f * bump(x - px * 1.6f, z - pz * 0.3f, 10f) + 0.6f
            // A valley that closes: the sides climb away from the way to the landmark, higher the farther they are.
            Composition.DEEP_VALLEY -> {
                val axis = px * (-z / -pz).coerceIn(0f, 1f)
                val side = smooth(5f, 19f, abs(x - axis))
                val far = smooth(4f, 36f, -z)
                side * (1.5f + 2.2f * far) + 2.6f * smooth(-pz + 4f, -pz + 16f, -z) + 0.2f
            }
            // A shore that opens: a long low rise on one side, and the ground falling away toward the other.
            Composition.OPEN_SHORE -> 2.4f * smooth(7f, 22f, -x - z * 0.15f) - (if (sea) 2.6f else 1.6f) * smooth(8f, 30f, x * 0.8f - z * 0.5f)
        }
        return (rise * (shape + lines)).coerceIn(-LIMIT, LIMIT)
    }

    /** The highest ground under a thing [wide] metres round at [x], [z]. */
    fun highest(x: Float, z: Float, wide: Float): Float {
        var high = height(x, z)
        for (ring in 1..2) for (i in 0 until 8) {
            val a = i * (kotlin.math.PI.toFloat() / 4f)
            high = maxOf(high, height(x + cos(a) * wide * ring / 2, z + sin(a) * wide * ring / 2))
        }
        return high
    }

    /** The lowest ground within [wide] metres of a place, so that nothing set there has a side in the air. */
    fun lowest(x: Float, z: Float, wide: Float): Float {
        var low = height(x, z)
        if (flat) return low
        for (ring in 1..2) for (i in 0 until 8) {
            val a = i * PI.toFloat() / 4 + ring * 0.4f
            low = min(low, height(x + cos(a) * wide * ring / 2, z + sin(a) * wide * ring / 2))
        }
        return low
    }

    private fun bump(dx: Float, dz: Float, wide: Float) = exp(-(dx * dx + dz * dz) / (wide * wide))

    private fun smooth(from: Float, to: Float, v: Float) = max(0f, min(1f, (v - from) / (to - from))).let { it * it * (3 - 2 * it) }

    companion object {
        /** Radius of the level circle, and the least it may be. */
        const val LEVEL = 9f
        const val BLEND = 9f
        /** Farther than this the ground is level again, so that the far ridges keep their feet. */
        const val FADE = 50f
        const val END = 66f
        const val LIMIT = 4f
        /** How far out from its rim the side of a summit still has ground. */
        const val FALL_WIDTH = 3f
        /** Metres from the person to the rim of a summit, ahead and behind. */
        const val RIM_AHEAD = 4f
        const val BEHIND = 7f
        /** The most the rim falls short of its radius. */
        private const val UNEVEN = 0.5f
        private const val SPAN_STEPS = 24
        private const val SIDE_LIFT = 0.45f
        private const val LIFT_OVER = 2.5f
        /** The deepest a summit falls. */
        const val FALL = 10f
        val FLAT = Land(null)
    }
}
