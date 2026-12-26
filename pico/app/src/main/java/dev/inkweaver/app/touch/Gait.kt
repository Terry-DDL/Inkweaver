package dev.inkweaver.app.touch

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot

/**
 * When each foot of a body steps, from nothing but the number and the places of its legs. A gait is read at a [pace]
 * between 0 walk, 1 trot and 2 run, so that one flows into the next.
 */
class Gait(legs: List<BodySpec.Leg>, pivotZ: Float, legLength: Float, trunkLong: Float) {
    private val count = legs.size
    /** The row of each leg from the back; the leg across from it, or -1. */
    val row = IntArray(count)
    val partner = IntArray(count) { -1 }
    private val offsets: Array<FloatArray>
    /** Share of the cycle on the ground: slowest walk, fastest walk, trot, run. */
    private val duties: FloatArray
    private val standing: IntArray
    /** Whether its build lets it leave the ground at speed. */
    val runs: Boolean

    init {
        val fromBack = legs.indices.sortedBy { legs[it].hip[0] }
        var rows = 0
        var last = 0f
        for (i in fromBack) {
            // Hips nearer to each other than a third of a leg are one pair of hips.
            if (rows == 0 || legs[i].hip[0] - last > 0.35f * legLength) { rows++; last = legs[i].hip[0] }
            row[i] = rows - 1
        }
        val right = BooleanArray(count) { legs[it].ankle[2] > pivotZ }
        for (i in 0 until count) {
            val across = (0 until count).filter { it != i && row[it] == row[i] }
            if (across.size == 1 && right[across[0]] != right[i]) partner[i] = across[0]
        }
        val pairs = partner.none { it < 0 }
        // To fly takes one or two pairs of legs that stand under the body (within about 25 degrees of upright)
        // and are not tiny against its trunk. Whoever has not only hurries.
        runs = pairs && rows <= 2 && legLength > 0.35f * trunkLong && legs.all {
            hypot(it.ankle[0] - it.hip[0], it.ankle[2] - it.hip[2]) < 0.42f * (it.upper + it.lower)
        }
        fun table(at: (Int) -> Float) = FloatArray(count) { frac(at(it)) }
        val half = FloatArray(count) { if (right[it]) 0.5f else 0f }
        if (pairs && rows == 1) {
            // Two legs take turns.
            duties = floatArrayOf(0.7f, 0.6f, if (runs) 0.42f else 0.55f, if (runs) 0.32f else 0.52f)
            offsets = Array(3) { table { half[it] } }
        } else if (pairs && rows == 2) {
            // Lateral sequence, diagonal pairs, bound.
            duties = floatArrayOf(0.77f, 0.64f, if (runs) 0.45f else 0.54f, if (runs) 0.28f else 0.52f)
            offsets = arrayOf(
                table { half[it] + 0.25f * row[it] }, table { half[it] + 0.5f * row[it] },
                table { 0.2f * half[it] + 0.5f * row[it] },
            )
        } else if (pairs) {
            // Many rows: a wave from the back, each leg after the one behind it; with six legs at speed, tripods.
            duties = floatArrayOf(0.75f, 0.66f, 0.56f, 0.52f)
            offsets = Array(3) { p -> table { half[it] + row[it] * (1f - duties[p + 1]) } }
        } else {
            // Legs without a partner: one after another, neighbours far apart in time.
            val one = 1f - 0.95f / count.coerceAtLeast(1)
            duties = if (count == 1) floatArrayOf(0.6f, 0.55f, 0.5f, 0.45f)
            else floatArrayOf(maxOf(one, 0.7f), maxOf(one, 0.6f), 0.55f, 0.45f)
            val apart = if (count >= 5) 2 else 1
            offsets = Array(3) { table { i -> fromBack.indexOf(i) * apart % count.toFloat() / count } }
        }
        // Whoever cannot fly does not bound: it hurries on in its trot.
        if (!runs) offsets[2] = offsets[1]
        standing = IntArray(3) { p ->
            (0 until 200).minOf { n -> offsets[p].count { frac(n / 200f + 0.0013f - it) >= 1f - duties[p + 1] } }
                .coerceAtLeast(if (p == 0 && count > 1) 1 else 0)
        }
    }

    /** [quick] is 0 for the slowest walk, 1 for the fastest. */
    fun duty(pace: Float, quick: Float): Float {
        if (pace < 1f) return mix(mix(duties[0], duties[1], quick.coerceIn(0f, 1f)), duties[2], pace)
        return mix(duties[2], duties[3], (pace - 1f).coerceAtMost(1f))
    }

    /**
     * The bounce of a body whose feet leave the ground together: its height over the way it goes without, as a share of
     * g / rate^2, in the trot (1) or the run (2). Falling freely while no foot stands, and turned round by the standing feet without a jolt.
     */
    fun bounce(phase: Float, gait: Int): Float {
        val duty = duties[gait + 1]
        val swing = 1f - duty
        val off = offsets[gait]
        // How long since the last foot left, and until the next one lands.
        fun since(at: Float) = off.minOf { frac(at - it) }
        fun until(at: Float) = off.minOf { frac(it + swing - at) }
        fun left(at: Float, back: Boolean) = off.maxOf {
            val s = frac(at - it - swing)
            if (s < duty) (if (back) s else duty - s) else 0f
        }
        if (left(phase, false) == 0f) return 0.5f * since(phase) * until(phase)
        // To where the standing begins and ends.
        var before = 0f
        var after = 0f
        for (n in 0..count) {
            val more = left(phase - before - STEP, true)
            if (more > 0f) before += STEP + more
            val on = left(phase + after + STEP, false)
            if (on > 0f) after += STEP + on
        }
        val long = before + after
        if (long >= 1f) return 0f
        val flewBefore = since(phase - before - STEP) + STEP
        val fliesAfter = until(phase + after + STEP) + STEP
        val u = (before / long).coerceIn(0f, 1f)
        return long * 0.5f * (-flewBefore * u * (1f - u) * (1f - u) - fliesAfter * u * u * (1f - u))
    }

    fun offset(leg: Int, pace: Float): Float {
        val a = floor(pace).toInt().coerceIn(0, 1)
        val from = offsets[a][leg]
        val way = frac(offsets[a + 1][leg] - from + 0.5f) - 0.5f
        return frac(from + way * (pace - a))
    }

    /** The fewest feet that may stand; between two gaits the lower of both. */
    fun mustStand(pace: Float): Int {
        val a = floor(pace).toInt().coerceIn(0, 2)
        return if (abs(pace - a) < 1e-3f || a == 2) standing[a] else minOf(standing[a], standing[a + 1])
    }

    companion object {
        private const val STEP = 0.002f
        fun frac(v: Float) = v - floor(v)
        fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
    }
}
