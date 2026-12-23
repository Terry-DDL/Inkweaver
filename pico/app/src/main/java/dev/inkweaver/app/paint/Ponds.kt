package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.FoliageBuilder.Companion.blend
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Flat pictures that lie on the ground with a rim around them: a pond with carp, a frozen pond and a raked garden. */
internal object Ponds {
    private const val TURN = 2 * PI.toFloat()
    private fun rgb(c: Int) = Painter.rgb(c)

    /** Above the ground and its contact shadows. */
    private const val LEVEL = 0.03f

    /** The outline of a natural pond at angle [a]: about 2 m, never a circle. */
    private fun shore(a: Float) = 1.86f + 0.17f * sin(a * 2 + 0.6f) + 0.1f * sin(a * 3 + 2.1f)

    /** Rings from the middle to [edge], each with its height, colour and ink. */
    private fun FoliageBuilder.sheet(sides: Int, edge: (Float) -> Float, rings: FloatArray, tint: (Int) -> FloatArray, ink: (Int) -> Float, lift: (Int) -> Float = { 0f }) {
        val middle = vertex(0f, LEVEL + lift(-1), 0f, tint(-1), ink(-1))
        var last = IntArray(0)
        for (n in rings.indices) {
            val now = IntArray(sides) { s -> (TURN * s / sides).let { a -> val r = edge(a) * rings[n]; vertex(cos(a) * r, LEVEL + lift(n), sin(a) * r, tint(n), ink(n), 0.96f + 0.08f * Noise.value(cos(a) * r * 1.4f, 3f, sin(a) * r * 1.4f)) } }
            for (s in 0 until sides) {
                val t = (s + 1) % sides
                if (n == 0) triangle(middle, now[t], now[s]) else { triangle(last[s], now[t], now[s]); triangle(last[s], last[t], now[t]) }
            }
            last = now
        }
    }

    /** An arc drawn with one stroke that swells and thins. */
    private fun FoliageBuilder.arc(x: Float, z: Float, r: Float, from: Float, to: Float, wide: Float, c: FloatArray, ink: Float, steps: Int) {
        var a = -1; var b = -1
        for (i in 0..steps) {
            val t = i.toFloat() / steps; val q = from + (to - from) * t; val w = wide * (0.15f + sin(t * PI.toFloat()))
            val p = vertex(x + cos(q) * (r - w), LEVEL + 0.008f, z + sin(q) * (r - w), c, ink); val n = vertex(x + cos(q) * (r + w), LEVEL + 0.008f, z + sin(q) * (r + w), c, ink)
            if (i > 0) { triangle(a, n, b); triangle(a, p, n) }
            a = p; b = n
        }
    }

    /** Rounded stones in uneven sizes around the water. Two gaps let the grass and the path come to the edge. */
    private fun ItemBuilder.rim(seed: Long, tints: IntArray) {
        val d = Dice(seed); val count = pick(24, 24, 18, 12)
        solid(line = if (level < 2) 0.7f else 0f) {
            for (i in 0 until count) {
                val a = TURN * (i + d.range(-0.25f, 0.25f)) / count; val r = d.range(0.15f, 0.29f) * pick(1f, 1f, 1.2f, 1.6f)
                val far = shore(a) + 0.1f
                if (abs(cos(a / 2 + 0.4f)) < 0.13f) continue
                val pale = tints[i % tints.size]
                ball(cos(a) * far, r * 0.12f, sin(a) * far, r * d.range(0.9f, 1.25f), r * d.range(0.55f, 0.85f), r, pick(4, 3, 3, 2), pick(8, 7, 5, 4)) { up -> color(pale, 0.72f + 0.34f * up.coerceAtLeast(0f)) }
            }
        }
    }

    private val WATER = listOf(rgb(0x1d5f6c), rgb(0x2c7d84), rgb(0x59a5a0), rgb(0xa9d2bd))

    /** Dark water with a pale rim, ripples and three carp. Lotus grows in it as items of its own. */
    fun pond(b: ItemBuilder) = with(b) {
        foliage(FoliageBuilder().apply {
            val steps = pick(12, 9, 6, 4)
            sheet(pick(36, 26, 18, 12), ::shore, floatArrayOf(0.45f, 0.75f, 0.92f, 1.03f), { WATER[(it.coerceAtLeast(0))] }, { floatArrayOf(0.55f, 0.55f, 0.42f, 0.25f, 0.1f)[it + 1] })
            val foam = rgb(0xd8ecdc)
            for (i in 0 until pick(9, 7, 5, 3)) { val a = i * 2.4f; val r = 0.35f + 0.13f * i; arc(cos(a) * 0.3f, sin(a) * 0.3f, r, a, a + 1.5f, 0.009f, foam, 0.06f, steps) }
            if (level < 3) for (i in 0..2) (i * 2.1f + 0.9f).let { a -> carp(cos(a) * 1.02f, sin(a) * 0.95f, a + 1.9f + i * 0.3f, 0.52f - i * 0.07f, i) }
        })
        rim(7001, intArrayOf(0x8ea3a0, 0xc9bda0, 0x6f8c96, 0xa9a894))
    }

    /** A carp seen from above, painted just under the surface. It bends like a brush stroke. */
    private fun FoliageBuilder.carp(x: Float, z: Float, a: Float, long: Float, nth: Int) {
        val ivory = rgb(0xfaf0e0); val red = rgb(0xe0452a); val ink = rgb(0x2c2a30)
        val wide = floatArrayOf(0.02f, 0.115f, 0.15f, 0.12f, 0.06f, 0.025f)
        var l = -1; var m = -1; var r = -1
        fun at(t: Float, off: Float): FloatArray {
            val bend = a + 0.9f * (t - 0.5f); val along = (0.5f - t) * long
            return floatArrayOf(x + cos(bend) * along - sin(bend) * off, z + sin(bend) * along + cos(bend) * off)
        }
        fun put(t: Float, off: Float, c: FloatArray, dark: Float) = at(t, off).let { vertex(it[0], LEVEL + 0.012f, it[1], c, dark) }
        for (i in wide.indices) {
            val t = i / 5f * 0.82f; val w = wide[i] * long
            val back = if (nth == 1) (if (i % 3 == 1) ink else ivory) else if ((i + nth) % 3 != 0) red else ivory
            val nl = put(t, -w, blend(back, ivory, 0.5f), 0.3f); val nm = put(t, 0f, back, if (back === red) 0.6f else if (back === ink) 0.95f else 0.05f); val nr = put(t, w, blend(back, ivory, 0.5f), 0.3f)
            if (i > 0) { triangle(l, nm, m); triangle(l, nl, nm); triangle(m, nr, r); triangle(m, nm, nr) }
            l = nl; m = nm; r = nr
        }
        for (s in floatArrayOf(-1f, 1f)) {
            triangle(put(0.78f, 0f, red, 0.5f), put(1f, s * 0.16f * long, ivory, 0.15f), put(0.92f, 0f, ivory, 0.2f))
            triangle(put(0.2f, s * 0.12f * long, ivory, 0.2f), put(0.42f, s * 0.27f * long, ivory, 0.1f), put(0.34f, s * 0.13f * long, blend(red, ivory, 0.6f), 0.3f))
        }
    }

    private val ICE = listOf(rgb(0x7fb2c8), rgb(0x9cc8d8), rgb(0xc4e0e6), rgb(0xf4fafb))

    /** Ice with cracks, and snow blown over its edge. */
    fun frozen(b: ItemBuilder) = with(b) {
        foliage(FoliageBuilder().apply {
            sheet(pick(36, 26, 18, 12), ::shore, floatArrayOf(0.45f, 0.72f, 0.9f, 1.06f), { ICE[it.coerceAtLeast(0)] }, { floatArrayOf(0.34f, 0.3f, 0.22f, 0.1f, 0f)[it + 1] }, { if (it == 3) 0.03f else 0f })
            val d = Dice(7101); val dark = rgb(0x4f86a4); val white = rgb(0xffffff)
            for (i in 0 until pick(9, 7, 5, 3)) {
                // A crack runs in three bends from near the middle, thinner toward its end.
                var a = i * 2.4f; var x = cos(a) * 0.12f; var z = sin(a) * 0.12f
                for (n in 0..2) {
                    a += d.range(-0.55f, 0.55f); val long = d.range(0.3f, 0.5f); val w = 0.017f - n * 0.004f
                    val ex = x + cos(a) * long; val ez = z + sin(a) * long
                    for (k in 0..1) { val c = if (k == 0) dark else white; val o = k * 0.014f; triangle(vertex(x - sin(a) * w + o, LEVEL + 0.006f, z + cos(a) * w + o, c, if (k == 0) 0.7f else 0f), vertex(x + sin(a) * w + o, LEVEL + 0.006f, z - cos(a) * w + o, c, if (k == 0) 0.7f else 0f), vertex(ex + o, LEVEL + 0.006f, ez + o, c, if (k == 0) 0.4f else 0f)) }
                    x = ex; z = ez
                }
            }
        })
        rim(7103, intArrayOf(0xf2f7fa, 0xe3eef5, 0x9fb4c2, 0xf6fafc))
    }

    /** Pale sand combed in rings around the rocks that stand in it, inside a low border. */
    fun raked(b: ItemBuilder) = with(b) {
        val sides = pick(44, 32, 22, 12); val rings = pick(13, 9, 6, 3)
        val ground = rgb(0xf3e3bd); val crest = rgb(0xfff6dc); val line = rgb(0xc59e64)
        foliage(FoliageBuilder().apply {
            sheet(sides, { 2f }, floatArrayOf(0.5f, 1f), { ground }, { 0.05f })
            for (n in 1..rings) {
                val r = 1.94f * n / (rings + 0.6f); val w = 1.94f / rings * 0.17f
                var last = IntArray(0)
                for (s in 0..sides) {
                    val a = TURN * s / sides
                    // The rings give way to the large rock and to the two small ones, see the set piece.
                    val q = r + 0.09f * sin(a * 3 + 1) * (1 - r / 2.1f)
                    val now = IntArray(3) { k -> val o = q + (k - 1) * w; vertex(cos(a) * o, LEVEL + if (k == 1) 0.022f else 0.003f, sin(a) * o, if (k == 0) ground else if (k == 1) crest else line, floatArrayOf(0.05f, 0.03f, 0.5f)[k]) }
                    if (s > 0) for (k in 0..1) { triangle(last[k], now[k + 1], now[k]); triangle(last[k], last[k + 1], now[k + 1]) }
                    last = now
                }
            }
        })
        solid(line = if (level < 2) 0.6f else 0f) {
            val count = pick(26, 22, 16, 10)
            for (i in 0 until count) { val a = TURN * i / count; color(if (i % 3 == 0) 0x8a9a98 else 0xb8b09a); box(cos(a) * 2.1f, 0.03f, -sin(a) * 2.1f, 0.082f, 0.075f, TURN * 2.1f / count * 0.47f, a) }
        }
    }
}
