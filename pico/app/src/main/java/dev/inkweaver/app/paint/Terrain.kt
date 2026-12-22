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

    private class Summit(val x: Float, val z: Float, val h: Float, val wide: Float)

    /** Height 1 at the summit and a flat skirt, so neighbours merge into a range. Scale is height in metres. */
    fun mountain(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(97L + variant * 61)
        val summits = when (variant) {
            // A broad massif with shoulders, a group of steep towers, and a long jagged crest.
            0 -> listOf(Summit(0f, 0f, 1f, 1.02f), Summit(0.42f, 0.2f, 0.56f, 0.72f), Summit(-0.45f, 0.12f, 0.44f, 0.7f), Summit(0.1f, -0.45f, 0.5f, 0.72f))
            1 -> listOf(Summit(0f, 0f, 1f, 0.62f), Summit(0.36f, 0.14f, 0.7f, 0.46f), Summit(-0.34f, 0.2f, 0.52f, 0.46f), Summit(0.05f, -0.4f, 0.62f, 0.46f), Summit(0f, 0f, 0.3f, 1.2f))
            else -> listOf(Summit(0.16f, 0f, 1f, 0.84f), Summit(-0.24f, 0.08f, 0.8f, 0.66f), Summit(0.56f, -0.08f, 0.52f, 0.58f), Summit(-0.6f, 0.12f, 0.42f, 0.56f), Summit(0f, 0f, 0.26f, 1.2f))
        }
        val k = variant * 31 + 11
        val steep = if (variant == 1) 1.05f else 1.4f
        fun raw(x: Float, z: Float): Float {
            var h = 0f
            for (s in summits) {
                val r = hypot(x - s.x, z - s.z) / s.wide
                val v = if (variant == 1 && s.wide < 1f) (1 - min(1f, r).pow(2.1f)).pow(1.5f) else max(0f, 1 - r).pow(steep)
                h = max(h, s.h * v)
            }
            // Bent creases become spurs and gullies that run down the slopes.
            val bend = Noise.value(x * 2.4f + k, z * 2.4f, 3f) * 0.55f
            val crag = Noise.ridged(x * 2.7f + bend + k, z * 2.7f - bend, k, 4)
            return h * (0.66f + 0.5f * crag) * Painter.step(1.24f, 0.8f, hypot(x, z))
        }
        val rings = pick(27, 19, 12, 7)
        val sides = pick(66, 46, 30, 16)
        val peak = (0..40).maxOf { i -> (0..40).maxOf { j -> raw(i / 20f - 1, j / 20f - 1) } }
        fun point(x: Float, z: Float) = floatArrayOf(x, raw(x, z) / peak - 0.02f, z)
        solid(MOUNTAIN, dark = -0.05f) {
            val top = point(0f, 0f).let { vertex(it[0], it[1], it[2]) }
            for (i in 1..rings) {
                val r = 1.25f * (i.toFloat() / rings).pow(1.12f)
                for (s in 0 until sides) {
                    val a = 2 * PI.toFloat() * (s + (i % 2) * 0.5f) / sides
                    point(cos(a) * r, -sin(a) * r).let { vertex(it[0], it[1], it[2]) }
                }
            }
            for (s in 0 until sides) {
                val t = (s + 1) % sides
                triangle(top, top + 1 + s, top + 1 + t)
                for (i in 1 until rings) {
                    val up = top + 1 + (i - 1) * sides
                    val low = up + sides
                    if (i % 2 == 0) { triangle(up + s, low + s, low + t); triangle(up + s, low + t, up + t) }
                    else { triangle(up + s, low + s, up + t); triangle(up + t, low + s, low + t) }
                }
            }
        }
        strokes(pick(170, 80, 30, 0)) {
            val a = d.range(0f, 6.28f)
            val r = 0.75f * sqrt(d.next()) + 0.05f
            var x = cos(a) * r; var z = sin(a) * r
            val step = d.range(0.03f, 0.075f)
            val path = Array(4) {
                val here = point(x, z)
                // Strokes follow the water: straight down the slope.
                val gx = raw(x + 0.02f, z) - raw(x - 0.02f, z); val gz = raw(x, z + 0.02f) - raw(x, z - 0.02f)
                val g = max(hypot(gx, gz), 1e-5f)
                x -= gx / g * step; z -= gz / g * step
                here
            }
            Stroke(if (path[0][1] - path[3][1] > 0.05f) d.range(0.003f, 0.0065f) else 0f) { u -> path[(u * 3 + 0.5f).toInt()] }
        }
    }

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
