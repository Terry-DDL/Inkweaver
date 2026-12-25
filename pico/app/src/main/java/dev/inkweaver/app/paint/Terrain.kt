package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Rocks, mountains and clouds. */
internal object Terrain {
    private val ROCK = Pigment.Gradient(0xcfa56a, 0x3a8a86, 0.62f)
    private val MOUNTAIN = Pigment.Gradient(0x6fab7e, 0x1c6a98, 0.64f)
    private const val STROKE = 0x173f4c

    /** A boulder cut by a few planes, so that it has faces and ledges instead of being a ball. */
    fun rock(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(811L + variant * 41)
        val tall = floatArrayOf(0.95f, 0.72f, 1.2f)[variant]
        val planes = List(9) {
            val a = it * 2.4f + d.range(-0.4f, 0.4f)
            val up = d.range(-0.1f, 0.85f)
            val w = sqrt(1 - up * up)
            floatArrayOf(cos(a) * w, up, sin(a) * w, d.range(0.76f, 0.98f))
        } + floatArrayOf(0.14f, 0.97f, 0.2f, floatArrayOf(0.7f, 0.66f, 0.78f)[variant])
        val k = variant * 13.7f
        fun point(polar: Float, a: Float): FloatArray {
            val x = sin(polar) * cos(a); val y = cos(polar); val z = -sin(polar) * sin(a)
            var r = 1.12f
            for (p in planes) {
                val facing = x * p[0] + y * p[1] + z * p[2]
                if (facing > 0.2f) r = min(r, p[3] / facing)
            }
            r *= 0.9f + 0.2f * Noise.value(x * 2.1f + k, y * 2.1f, z * 2.1f) + 0.09f * Noise.value(x * 5.3f + k, y * 5.3f + 4, z * 5.3f)
            return floatArrayOf(x * r * 1.4f, max(y * r * tall, -0.3f), z * r * 1.1f)
        }
        val rings = pick(15, 10, 7, 5)
        val sides = pick(26, 16, 11, 7)
        solid(ROCK) {
            val top = point(0f, 0f).let { vertex(it[0], it[1], it[2]) }
            // Rings stop just below the ground, where nobody sees that the rock is open.
            for (i in 1..rings) for (s in 0 until sides) point(i * 1.95f / rings, 2 * PI.toFloat() * s / sides).let { vertex(it[0], it[1], it[2]) }
            for (s in 0 until sides) {
                val t = (s + 1) % sides
                triangle(top, top + 1 + s, top + 1 + t)
                for (i in 1 until rings) {
                    val up = top + 1 + (i - 1) * sides
                    triangle(up + s, up + sides + s, up + sides + t); triangle(up + s, up + sides + t, up + t)
                }
            }
        }
        strokes(pick(26, 12, 0, 0)) {
            val a = d.range(0f, 6.28f)
            val from = d.range(0.45f, 1.0f)
            val long = d.range(0.16f, 0.42f)
            val slip = d.range(-0.12f, 0.12f)
            Stroke(d.range(0.007f, 0.016f)) { u -> point(from + long * u, a + slip * u) }
        }
    }

    /** Seeded blue-green shan shui mountain, height ~1 at the summit. Scale is height in metres. */
    fun mountain(b: ItemBuilder, variant: Int, seed: Long = variant.toLong() * 9973L + 7L) =
        Mountains.build(b, variant, seed)

    private class Stroke(val width: Float, val at: (Float) -> FloatArray)

    /** Thin tapered brush strokes laid just above a surface that faces up and away from the axis. */
    private fun ItemBuilder.strokes(count: Int, next: () -> Stroke) {
        if (count == 0) return
        solid(dark = 0.1f, line = 0f) {
            color(STROKE)
            repeat(count) { stroke(next()) }
        }
    }

    private fun MeshBuffer.stroke(s: Stroke) {
        if (s.width == 0f) return
        val p = Array(4) { s.at(it / 3f) }
        if (p.any { it[1] < 0.02f }) return
        val tx = p[3][0] - p[0][0]; val ty = p[3][1] - p[0][1]; val tz = p[3][2] - p[0][2]
        // Outward direction of the slope: up, minus its part along the stroke.
        val l2 = max(tx * tx + ty * ty + tz * tz, 1e-9f)
        val ox = p[0][0]; val oz = p[0][2]
        val away = max(hypot(ox, oz), 1e-4f)
        var nx = ox / away * 0.6f; var ny = 0.8f; var nz = oz / away * 0.6f
        val along = (nx * tx + ny * ty + nz * tz) / l2
        nx -= tx * along; ny -= ty * along; nz -= tz * along
        val nl = max(length(nx, ny, nz), 1e-5f)
        nx /= nl; ny /= nl; nz /= nl
        val sx = ty * nz - tz * ny; val sy = tz * nx - tx * nz; val sz = tx * ny - ty * nx
        val sl = max(length(sx, sy, sz), 1e-6f)
        val lift = s.width * 1.3f
        val rows = Array(4) { i ->
            val w = s.width * WIDTHS[i] / sl
            val n = if (i == 0 || i == 3) 1 else 2
            IntArray(n) { side ->
                val f = if (n == 1) 0f else if (side == 0) -w else w
                vertex(p[i][0] + nx * lift + sx * f, p[i][1] + ny * lift + sy * f, p[i][2] + nz * lift + sz * f)
            }
        }
        // side = along x normal, so left, right, next turns counter-clockwise seen from outside.
        triangle(rows[0][0], rows[1][1], rows[1][0])
        triangle(rows[1][0], rows[1][1], rows[2][1]); triangle(rows[1][0], rows[2][1], rows[2][0])
        triangle(rows[2][0], rows[2][1], rows[3][0])
    }

    private val WIDTHS = floatArrayOf(0f, 1f, 0.7f, 0f)

    /** Three wisps. They face +z, and the assembly turns them toward the viewer. */
    fun cloud(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(313L + variant * 17)
        for (i in 0 until pick(3, 3, 2, 2)) {
            val x = d.range(-1.9f, 1.9f); val y = (i - 1) * 0.55f; val z = d.range(-0.8f, 0.8f)
            val wide = d.range(7f, 11f); val h = d.range(1.9f, 2.9f)
            sheet(PaintTexture.MIST, floatArrayOf(x, y - h / 2, z, x, y + h / 2, z), 1f, 0f, wide, MIST, MIST, 0.85f)
        }
    }

    /** Placeholder white. The assembly replaces it with the mood's mist colour. */
    private val MIST = floatArrayOf(1f, 1f, 1f)
}
