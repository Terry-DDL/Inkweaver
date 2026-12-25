package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.FoliageBuilder.Companion.blend
import dev.inkweaver.app.paint.FoliageBuilder.Companion.make
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** What lies on sand, on the shore and on the seabed, at scale 1: pebbles, shells and the ripples between them. */
internal object Stones {
    private fun rgb(c: Int) = Painter.rgb(c)

    /** A painted stone: dark ink where it meets the sand, its pigment, and a pale crown. */
    class Tint(foot: Int, body: Int, crown: Int) {
        val foot = rgb(foot); val body = rgb(body); val crown = rgb(crown)
    }

    private val AZURE = Tint(0x2a3b4a, 0x6b8798, 0xc6d3cf)
    private val IVORY = Tint(0x7a6250, 0xe3d3b6, 0xfdf6e6)
    val OCHRE = Tint(0x5f3a2a, 0xa9775a, 0xe0c0a0)
    private val INK = Tint(0x222a34, 0x4f6272, 0x9fb1b8)

    /** Dry stones of the desert: chalk, sandstone and grey, all matt. */
    val CHALK = Tint(0x9a8468, 0xd6c5a4, 0xe9dabd)
    private val SAND = Tint(0x8f6c4a, 0xc9a67a, 0xdcc199)
    private val GREY = Tint(0x7d746b, 0xb0a89c, 0xcbc4b8)

    private const val TURN = 2 * PI.toFloat()

    private fun FoliageBuilder.stone(d: Dice, x: Float, z: Float, r: Float, h: Float, t: Tint, sides: Int) {
        val turn = d.range(0f, TURN); val long = d.range(1.1f, 1.45f)
        fun ring(q: Float, y: Float, c: FloatArray, lit: FloatArray, ink: Float) = IntArray(sides) { n ->
            val a = TURN * n / sides
            val u = cos(a) * q * r * long; val v = sin(a) * q * r / long * d.range(0.86f, 1.12f)
            val px = u * cos(turn) - v * sin(turn); val pz = u * sin(turn) + v * cos(turn)
            // The side toward the light is paler.
            val s = (0.5f + 0.9f * (px * Painter.LIGHT[0] + pz * Painter.LIGHT[2]) / (q * r * long)).coerceIn(0f, 1f)
            // Uneven, like a wash that dried on paper.
            vertex(x + px, y, z + pz, blend(c, lit, s * 0.6f), ink * (1.15f - 0.5f * s), d.range(0.88f, 1.06f))
        }
        val low = ring(1f, -0.012f, t.foot, t.body, 0.92f)
        val high = ring(0.8f, h * 0.66f, t.body, t.crown, 0.5f)
        val top = vertex(x, h, z, t.crown, 0.1f)
        for (n in 0 until sides) {
            val m = (n + 1) % sides
            triangle(low[n], high[n], high[m]); triangle(low[n], high[m], low[m]); triangle(high[n], top, high[m])
        }
    }

    /** Four small stones of different colours. */
    fun pebbles() = make(211) { d ->
        for ((i, t) in listOf(AZURE, IVORY, INK, OCHRE).withIndex()) {
            val a = i * 2.4f; val r = 0.2f * i.coerceAtLeast(1) / 3 + 0.04f
            val q = d.range(0.035f, 0.07f)
            stone(d, cos(a) * r, sin(a) * r, q, q * d.range(0.6f, 0.85f), t, 5)
        }
    }

    /** Five small dull stones, close together. */
    fun gravel() = make(217) { d ->
        for ((i, t) in listOf(SAND, CHALK, GREY, SAND, CHALK).withIndex()) {
            val a = i * 2.4f; val r = 0.045f * i; val q = d.range(0.018f, 0.045f)
            stone(d, cos(a) * r, sin(a) * r, q, q * d.range(0.5f, 0.75f), t, 5)
        }
    }

    /** A broad flat stone with a small one beside it. */
    fun slab(large: Tint = AZURE, small: Tint = IVORY) = make(223) { d ->
        stone(d, 0f, 0f, 0.21f, 0.075f, large, 9)
        stone(d, 0.27f, 0.12f, 0.085f, 0.055f, small, 6)
    }

    /** Two scallops and an auger. */
    fun shells() = make(227) { d ->
        for (i in 0..1) {
            val x = if (i == 0) -0.07f else 0.1f; val z = if (i == 0) 0.02f else -0.08f
            val aim = i * 2.2f + 0.4f; val r = if (i == 0) 0.068f else 0.05f
            val ribs = 6
            val pale = rgb(0xfdf0dd); val band = rgb(if (i == 0) 0xdf7f72 else 0xe0a05c); val seam = rgb(0x8c4038)
            val hinge = vertex(x, 0.012f, z, seam, 0.8f)
            fun rib(q: Float, y: Float, c: FloatArray, dark: Float) = IntArray(ribs + 1) { n ->
                val a = aim + (n.toFloat() / ribs - 0.5f) * 2.5f
                val groove = n % 2 == 1
                vertex(x + cos(a) * r * q, y - if (groove) 0.004f else 0f, z + sin(a) * r * q, if (groove) band else c, if (groove) dark else 0.05f)
            }
            val mid = rib(0.9f, 0.036f, pale, 0.5f); val rim = rib(1.55f, 0.006f, pale, 0.65f)
            for (n in 0 until ribs) {
                triangle(hinge, mid[n + 1], mid[n])
                triangle(mid[n], mid[n + 1], rim[n + 1]); triangle(mid[n], rim[n + 1], rim[n])
            }
        }
        // The auger lies on its side.
        val a = 2.6f; val dx = cos(a); val dz = sin(a)
        val rings = 4
        var last = IntArray(0)
        for (n in 0 until rings) {
            val r = 0.024f * (1 - n * 0.24f); val along = n * 0.034f
            val now = IntArray(4) { k ->
                val b = k * PI.toFloat() / 2
                vertex(0.02f + dx * along - dz * cos(b) * r, 0.02f + sin(b) * r, 0.12f + dz * along + dx * cos(b) * r, rgb(if (n % 2 == 0) 0xf3dcb8 else 0xb9683e), if (n % 2 == 0) 0.12f else 0.7f)
            }
            if (n > 0) for (k in 0..3) { val m = (k + 1) % 4; triangle(last[k], now[k], now[m]); triangle(last[k], now[m], last[m]) }
            last = now
        }
        val tip = vertex(0.02f + dx * 0.14f, 0.018f, 0.12f + dz * 0.14f, rgb(0x8c4a30), 0.8f)
        for (k in 0..3) triangle(last[k], tip, last[(k + 1) % 4])
    }

    /** Colours of a ripple: the sand itself, its lit side and the brush line in its shadow. The sand must match [GroundLight]. */
    class Sand(val ground: FloatArray, val crest: FloatArray, val line: FloatArray)

    val WARM = Sand(rgb(0xf4d494), rgb(0xf8deaa), rgb(0xf0cb86))
    val COOL = Sand(rgb(0xf0ce8a), rgb(0xf4d69c), rgb(0xe8c47e))

    /** One whisper-soft sand wave along x, narrow and warm-matched so it never reads as a brown plank (IW-76 3c). */
    fun ripple(s: Sand) = make(229) { d ->
        val steps = 6
        var last = IntArray(0)
        for (n in 0..steps) {
            val t = n.toFloat() / steps
            val swell = sin(t * PI.toFloat()).coerceAtLeast(0f)
            val wide = 0.006f + 0.008f * swell; val stray = 0.012f * sin(t * 5.5f) + d.range(-0.003f, 0.003f)
            val endDip = if (n == 0 || n == steps) -0.020f else 0f
            fun at(off: Float, y: Float, c: FloatArray, ink: Float) = vertex((t - 0.5f) * WAVE, y + endDip, off * wide + stray, c, ink)
            val now = intArrayOf(
                at(-1f, -0.018f, s.ground, 0f), at(-0.15f, 0.0004f + 0.0012f * swell, blend(s.ground, s.crest, 0.10f * swell), 0f),
                at(0.3f, 0.0004f + 0.0008f * swell, blend(s.ground, s.line, 0.08f * swell), 0f), at(1f, -0.018f, s.ground, 0f),
            )
            if (n > 0) for (k in 0..2) { triangle(last[k], now[k], now[k + 1]); triangle(last[k], now[k + 1], last[k + 1]) }
            last = now
        }
    }

    /** Length of a [ripple], kept short with dipped edges so dunes never leave floating ribbon ends (IW-74). */
    private const val WAVE = 0.88f
}
