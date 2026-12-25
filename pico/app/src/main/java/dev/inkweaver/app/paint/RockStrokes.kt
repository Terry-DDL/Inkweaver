package dev.inkweaver.app.paint

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/**
 * The texture strokes of rock (cun) as one picture that repeats without a seam: sheaves of long strokes that run down
 * the slope, swell, run dry and end in dots of moss. It multiplies the mineral colour of mountains and stones.
 */
internal object RockStrokes {
    private const val SHEAVES = 34
    private const val MOSS = 26

    /** How light each pixel is, 0 to 1, row by row. */
    fun paint(size: Int): FloatArray {
        val out = FloatArray(size * size)
        val unit = size / 512f
        for (y in 0 until size) for (x in 0 until size) {
            // Pigment settles in soft grains; whole periods keep the edges together.
            val a = wave(x, y, size, 5, 3) * 0.6f + wave(x, y, size, 13, 9) * 0.4f
            out[y * size + x] = 0.95f + (a - 0.5f) * 0.16f
        }
        val d = Dice(4711)
        repeat(SHEAVES) {
            val x0 = d.range(0f, 512f); val y0 = d.range(0f, 512f); val lean = d.range(-0.32f, 0.32f)
            val count = 4 + (d.next() * 5).toInt()
            for (k in 0 until count) stroke(
                out, size, unit, x0 + k * d.range(9f, 17f), y0 + k * d.range(-9f, 16f), d.range(70f, 190f), lean + d.range(-0.06f, 0.06f),
                d.range(1.3f, 3.6f), d.range(0.26f, 0.62f), d.range(0f, 6f),
            )
        }
        repeat(MOSS) {
            val x0 = d.range(0f, 512f); val y0 = d.range(0f, 512f)
            repeat(3 + (d.next() * 5).toInt()) { dot(out, size, unit, x0 + d.range(-26f, 26f), y0 + d.range(-12f, 12f), d.range(2.6f, 5.4f), d.range(0.35f, 0.6f)) }
        }
        return out
    }

    private fun wave(x: Int, y: Int, size: Int, across: Int, seed: Int): Float {
        val u = x.toFloat() / size * across; val v = y.toFloat() / size * across
        val i = u.toInt(); val j = v.toInt()
        fun s(t: Float) = t * t * (3 - 2 * t)
        fun at(p: Int, q: Int) = Noise.value((p % across).toFloat(), (q % across).toFloat(), seed.toFloat())
        val a = Painter.mix(at(i, j), at(i + 1, j), s(u - i)); val b = Painter.mix(at(i, j + 1), at(i + 1, j + 1), s(u - i))
        return Painter.mix(a, b, s(v - j))
    }

    private fun darken(out: FloatArray, size: Int, x: Int, y: Int, k: Float) {
        val p = Math.floorMod(y, size) * size + Math.floorMod(x, size)
        out[p] *= 1 - k
    }

    /** One stroke from its head at ([x0], [y0]) downward. Its lit side stays a little lighter, which gives the fold a body. */
    private fun stroke(out: FloatArray, size: Int, unit: Float, x0: Float, y0: Float, long: Float, lean: Float, wide: Float, dark: Float, phase: Float) {
        val steps = (long * unit).toInt()
        for (s in 0..steps) {
            val t = s.toFloat() / steps
            val x = (x0 + lean * long * t + sin(t * 5 + phase) * 5f) * unit
            val half = max(0.6f, wide * unit * sin(PI.toFloat() * (t * 0.94f + 0.03f)))
            // The brush runs dry toward the end.
            val dry = if (t > 0.5f && Noise.value(s * 0.45f, phase * 9, 1f) < (t - 0.5f) * 1.1f) 0.25f else 1f
            val y = ((y0 + long * t) * unit).toInt()
            for (o in -(half + 1).toInt()..(half * 4 + 1).toInt()) {
                val core = (half + 0.5f - abs(o.toFloat())).coerceIn(0f, 1f)
                // A pale wash beside the stroke, on its shaded side only.
                val wash = if (o > 0) (1 - o / (half * 4 + 1)).coerceAtLeast(0f) * 0.12f else 0f
                darken(out, size, x.toInt() + o, y, max(core * dark * dry, wash * dark * 2))
            }
        }
    }

    private fun dot(out: FloatArray, size: Int, unit: Float, x: Float, y: Float, r: Float, dark: Float) {
        val q = r * unit
        for (j in -(q + 1).toInt()..(q + 1).toInt()) for (i in -(q * 1.5f + 1).toInt()..(q * 1.5f + 1).toInt()) {
            val e = 1 - length(i / (q * 1.5f), j / q, 0f)
            if (e > 0) darken(out, size, (x * unit).toInt() + i, (y * unit).toInt() + j, (e * 3).coerceAtMost(1f) * dark)
        }
    }
}
