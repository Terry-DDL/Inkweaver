package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.FoliageBuilder.Companion.blend
import dev.inkweaver.app.paint.FoliageBuilder.Companion.make
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Low weeds, corals and anemones of the seabed at scale 1, standing on y = 0. The current bends weeds toward +x, as it
 * does the larger ones in [Underwater], so their copies turn only a little.
 */
internal object SeaPlants {
    private fun rgb(c: Int) = Painter.rgb(c)

    val MALACHITE = Grasses.Greens(rgb(0x15594f), rgb(0x35a07c), rgb(0xb4e2a0), rgb(0x124a5e))
    val OLIVE = Grasses.Greens(rgb(0x3a5a2c), rgb(0x8aa648), rgb(0xe8d878), rgb(0x24483a))
    val DISTANT = Grasses.Greens(rgb(0x1f6660), rgb(0x4d9f84), rgb(0x9fcf9c), rgb(0x1d5668))

    /** Short sea grass for the ground under the viewer: fans that lean with the current. */
    fun lawn(g: Grasses.Greens) = make(251) { d ->
        for (fan in 0 until 4) {
            val a = fan * 2.4f; val r = 0.3f * sqrt((fan + 0.5f) / 4); val x = cos(a) * r; val z = sin(a) * r
            for (i in 0 until 5) {
                val b = (i - 2) * 0.55f + d.range(-0.2f, 0.2f); val h = d.range(0.065f, 0.115f)
                blade(x + (i - 2) * 0.006f, -0.02f, z + (i - 2) * 0.012f, b, h, h * d.range(0.4f, 0.8f), 0.019f, g.foot, blend(g.body, g.tip, d.range(0f, 0.8f)), if (i % 2 == 0) 0.85f else 0.45f, false, b + 1.4f)
            }
        }
    }

    /** Knee-high ribbons in one long bend. */
    fun ribbons(g: Grasses.Greens) = make(257) { d ->
        for (i in 0 until 10) {
            val a = i * 2.4f; val r = 0.16f * sqrt((i + 0.5f) / 10); val b = d.range(-0.6f, 0.6f); val h = d.range(0.32f, 0.72f)
            val line = i % 5 == 4
            blade(cos(a) * r, -0.02f, sin(a) * r, b, h, h * d.range(0.3f, 0.62f), if (line) 0.014f else 0.03f, if (line) g.line else g.foot, if (line) g.body else blend(g.body, g.tip, d.range(0.1f, 1f)), if (i % 2 == 0) 0.88f else 0.5f, true, d.range(0.7f, 2.4f))
        }
    }

    /** Azurite feathers. */
    fun feather() = make(263) { d ->
        for (i in 0 until 3) {
            val z = (i - 1) * 0.08f; val x = d.range(-0.05f, 0.05f); val h = d.range(0.26f, 0.44f); val lean = h * 0.45f; val b = (i - 1) * 0.4f
            val foot = rgb(0x1c3f7c); val body = rgb(if (i == 1) 0x3f86c8 else 0x2f68b4); val tip = rgb(0xa8d8ec)
            blade(x, -0.02f, z, b, h, lean, 0.014f, foot, body, 0.9f, true, b + 1.5f)
            for (n in 0 until 10) {
                val u = 0.25f + 0.07f * n; val side = if (n % 2 == 0) 1f else -1f
                // The curved stem passes 0.3 of its lean at 0.6 of its height.
                val at = if (u < 0.6f) lean * u * 0.5f else lean * (0.3f + (u - 0.6f) * 1.75f)
                val long = 0.1f * (1.25f - u)
                blade(x + cos(b) * at, h * u, z + sin(b) * at, b + side * 1.15f, long * 0.7f, long, 0.022f, body, tip, if (n % 3 == 0) 0.7f else 0.35f, false, b + side * 1.15f + 1.57f)
            }
        }
    }

    /** Cinnabar weed with forked fronds. */
    fun forked() = make(269) { d ->
        for (i in 0 until 6) {
            val b = d.range(-0.9f, 0.9f); val x = d.range(-0.09f, 0.09f); val z = (i - 2.5f) * 0.045f; val h = d.range(0.09f, 0.16f)
            val foot = rgb(0x7a2030); val body = rgb(if (i % 2 == 0) 0xc8432e else 0xb83a56); val tip = rgb(if (i % 2 == 0) 0xffab74 else 0xf7a3a4)
            var reach = h * 0.35f
            blade(x, -0.02f, z, b, h, reach, 0.02f, foot, body, 0.92f, false, b + 1.5f)
            for (s in floatArrayOf(-1f, 1f)) {
                val c = b + s * 0.75f; val l = h * 0.8f
                blade(x + cos(b) * reach * 0.8f, h * 0.8f, z + sin(b) * reach * 0.8f, c, l, l * 0.55f, 0.02f, body, blend(body, tip, 0.5f), 0.75f, false, c + 1.5f)
                for (t in floatArrayOf(-1f, 1f)) {
                    val e = c + t * 0.6f; val m = h * 0.55f
                    blade(x + cos(b) * reach * 0.8f + cos(c) * l * 0.42f, h * 0.8f + l * 0.76f, z + sin(b) * reach * 0.8f + sin(c) * l * 0.42f, e, m, m * 0.5f, 0.018f, body, tip, 0.4f, false, e + 1.5f)
                }
            }
        }
    }

    /** A small bush of coral twigs that end in pale buds. */
    fun twigs(foot: Int, body: Int, tip: Int) = make(271) { d ->
        for (i in 0 until 11) {
            val a = i * 2.4f; val out = 0.075f * sqrt(i / 11f)
            val h = (0.23f - out * 1.2f) * d.range(0.7f, 1.1f); val lean = out * d.range(1.2f, 2f); val r = d.range(0.009f, 0.013f)
            fun ring(t: Float, q: Float, c: FloatArray, ink: Float) = IntArray(3) { k ->
                val b = k * 2 * PI.toFloat() / 3 + a
                // Paler on the side toward the light.
                val lit = 0.92f - 0.2f * cos(b)
                vertex(cos(a) * (out + lean * t) + cos(b) * r * q, h * t - 0.01f, sin(a) * (out + lean * t) + sin(b) * r * q, c, ink * (1.6f - lit), lit)
            }
            val low = ring(0f, 1.3f, rgb(foot), 0.9f); val high = ring(0.8f, 1f, rgb(body), 0.55f)
            val end = vertex(cos(a) * (out + lean), h, sin(a) * (out + lean), rgb(tip), 0.05f)
            for (k in 0..2) { val m = (k + 1) % 3; triangle(low[k], high[k], high[m]); triangle(low[k], high[m], low[m]); triangle(high[k], end, high[m]) }
        }
    }

    /** Anemones open like chrysanthemums, low enough for the viewer's ring. */
    fun anemones() = make(277) { d ->
        for (i in 0 until 3) {
            val a = i * 2.2f + 0.5f; val x = cos(a) * 0.12f; val z = sin(a) * 0.12f; val r = d.range(0.062f, 0.085f)
            val heart = rgb(if (i == 1) 0xb8741e else 0x9c2f4c); val rim = rgb(if (i == 1) 0xffeab4 else 0xffc9c8)
            bloom(x, 0.018f, z, 0.1f, 1f, 0.1f, r, a, 11, heart, rim, 0.85f, 0.12f, 0.62f, 0.45f)
            bloom(x, 0.028f, z, 0.1f, 1f, 0.1f, r * 0.6f, a + 0.3f, 7, heart, blend(rim, heart, 0.2f), 0.9f, 0.3f, 0.6f, 1.1f)
        }
    }

    /** Dabs of coral colour that stand for a whole reef. */
    val DABS = listOf(rgb(0xd8553c), rgb(0xf6d9c0), rgb(0xe58a94), rgb(0xe2a748), rgb(0x3f7fc0))
}
