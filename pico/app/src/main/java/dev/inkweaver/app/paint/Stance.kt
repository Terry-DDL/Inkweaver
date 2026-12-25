package dev.inkweaver.app.paint

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The form a body takes toward a person (IW-59), laid over any posed skin in canonical `+x`-front space: the front
 * stands higher or lower than the back, the upper body leans, it makes itself wide, and the front of a long body turns
 * in a curve. Every move depends only on the place, smoothly, so nothing can tear and nothing goes into the ground.
 */
internal class Stance private constructor(
    private val back: Float, private val length: Float, private val ground: Float, height: Float, halfWidth: Float,
) {
    /** A short high body tips less, a wide one curves less: the skin is never strained by more than it can take. */
    private val tipShare = (TIP_ROOM * length / height.coerceAtLeast(0.05f)).coerceAtMost(1f)
    private val mostTurn = (CURVE_ROOM * length / halfWidth.coerceAtLeast(0.05f)).coerceAtMost(MAX_TURN)
    private var tip = 0f
    private var lean = 0f
    private var spread = 0f
    /** The turn of the front, in radians of `atan2(z, x)`. */
    var turn = 0f; private set

    val active: Boolean get() = abs(tip) + abs(lean) + abs(spread) + abs(turn) > 0.002f

    fun reset() {
        tip = 0f; lean = 0f; spread = 0f; turn = 0f
    }

    fun update(dt: Float, tip: Float, lean: Float, spread: Float, turn: Float) {
        this.tip = tip * tipShare; this.lean = lean; this.spread = spread
        // The front end never sweeps faster than this.
        val most = TURN_SPEED / length.coerceAtLeast(1f) * dt.coerceIn(0f, 0.05f)
        this.turn += (eased(turn).coerceIn(-mostTurn, mostTurn) - this.turn).coerceIn(-most, most)
    }

    /** The face need not be dead on them: a few degrees less curve strains the skin much less. */
    private fun eased(want: Float) = want - want.coerceIn(-SHORT, SHORT)

    fun apply(positions: FloatArray) {
        val pivot = back + length * PIVOT
        var i = 0
        while (i < positions.size) {
            var x = positions[i]
            val y = positions[i + 1]
            var z = positions[i + 2]
            val u = (x - back) / length
            val front = smooth(u)
            val up = (y - ground).coerceAtLeast(0f)
            positions[i + 1] = y + up * tip * (2f * front - 1f)
            x += lean * up
            z *= 1f + spread
            // Evenly along the body: no place bends more than the rest.
            val a = turn * u.coerceIn(0f, 1f)
            if (a != 0f) {
                val c = cos(a); val s = sin(a)
                val dx = x - pivot
                x = pivot + dx * c - z * s
                z = dx * s + z * c
            }
            positions[i] = x
            positions[i + 2] = z
            i += 3
        }
    }

    companion object {
        private const val PIVOT = 0.5f
        private const val SHORT = 0.14f
        private const val MAX_TURN = 1.05f
        private const val TIP_ROOM = 1f
        private const val CURVE_ROOM = 0.33f
        private const val TURN_SPEED = 1.8f

        private fun smooth(v: Float): Float {
            val t = v.coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        fun of(meshes: List<FloatArray>, ground: Float): Stance? {
            var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
            var top = ground
            var wide = 0f
            var count = 0
            for (m in meshes) for (i in m.indices step 3) {
                lo = minOf(lo, m[i]); hi = maxOf(hi, m[i])
                top = maxOf(top, m[i + 1])
                wide += abs(m[i + 2]); count++
            }
            // Twice the mean distance from the middle is about the half width of the trunk, whatever sticks far out.
            return if (hi - lo < 0.05f) null else Stance(lo, hi - lo, ground, top - ground, 2f * wide / count)
        }
    }
}
