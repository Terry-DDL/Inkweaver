package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.FoliageBuilder.Companion.STEM
import dev.inkweaver.app.paint.FoliageBuilder.Companion.STEM_TIP
import dev.inkweaver.app.paint.FoliageBuilder.Companion.blend
import dev.inkweaver.app.paint.FoliageBuilder.Companion.make
import dev.inkweaver.app.paint.StandingBrush.bud
import dev.inkweaver.app.paint.StandingBrush.curvedBloom
import dev.inkweaver.app.paint.StandingBrush.curvedLeaf
import kotlin.math.cos
import kotlin.math.sin

/** Plants of a painted shore at scale 1, standing on y = 0. The grasses are those of [Grasses] in blue and green. */
internal object ShorePlants {
    private fun rgb(c: Int) = Painter.rgb(c)

    /** Lyme grass in malachite and azurite, which stands out against warm sand. */
    val SUNNY = Grasses.Greens(rgb(0x2c6e62), rgb(0x67a585), rgb(0xe0dc9c), rgb(0x23506c))
    val SHADED = Grasses.Greens(rgb(0x20505e), rgb(0x3b7a7e), rgb(0x9cbf9c), rgb(0x1b3f60))
    val DISTANT = Grasses.Greens(rgb(0x4d8478), rgb(0x7dab8c), rgb(0xc6cf98), rgb(0x3d6c78))

    /** Dabs for distant flowers: iris, chrysanthemum and bindweed. */
    val DABS = listOf(rgb(0x6a5fb0), rgb(0xfbf2dc), rgb(0xe9809c), rgb(0x3f6fb8), rgb(0xecb83c))

    /** Three sizes of curved azurite and violet iris with closed buds above arching sword leaves. */
    fun iris() = make(233) { d ->
        for (i in 0 until 6) {
            val a = i * 1.05f + d.range(-0.22f, 0.22f); val h = d.range(0.28f, 0.48f)
            curvedLeaf(
                cos(a) * 0.045f, -0.02f, sin(a) * 0.045f, a, h * 0.62f, h, h * 0.22f, 0.042f,
                SHADED.foot, SUNNY.body, if (i % 3 == 0) SUNNY.tip else SUNNY.body, 0.72f,
            )
        }
        val heights = floatArrayOf(0.56f, 0.46f, 0.37f)
        val scales = floatArrayOf(1.08f, 0.88f, 0.70f)
        for (i in 0 until 3) {
            val a = i * 2.2f + 0.7f; val x = cos(a) * 0.11f; val z = sin(a) * 0.11f; val h = heights[i]
            stem(x, z, h, a, 0.055f, 0.012f)
            val azure = i != 1
            val throat = rgb(if (azure) 0x162b64 else 0x351e62)
            val deep = rgb(if (azure) 0x2b56aa else 0x6246a6)
            val pale = rgb(if (azure) 0x8cb8ec else 0xbca4e8)
            val sc = scales[i]
            // Three arching drooping falls with deep indigo-gold throat, and three cupped upright standards.
            curvedBloom(x, h, z, 0f, 1f, 0f, 0.092f * sc, a, 3, throat, rgb(0xf2c244), deep, 0.85f, 0.42f, wide = 1.02f, cup = -0.18f, curl = 0.28f, detailed = false)
            curvedBloom(x, h + 0.008f, z, 0f, 1f, 0f, 0.056f * sc, a + 1.05f, 3, throat, deep, pale, 0.82f, 0.16f, wide = 0.98f, cup = 1.38f, curl = 0.20f, detailed = false)
        }
        for (i in 0..1) {
            val a = 1.7f + i * 3.0f; val x = cos(a) * 0.09f; val z = sin(a) * 0.09f; val h = 0.32f + i * 0.07f
            stem(x, z, h, a, 0.04f, 0.010f)
            bud(x, h, z, cos(a) * 0.18f, 1f, sin(a) * 0.18f, 0.018f, 0.058f, a, SHADED.foot, rgb(0x4a429a), rgb(0x9cb8ec))
        }
    }

    /** A low cushion of curved gold and ivory wild chrysanthemums in three sizes with buds. */
    fun chrysanthemum() = make(239) { d ->
        for (i in 0 until 5) {
            val a = i * 1.26f + 0.2f
            curvedLeaf(cos(a) * 0.04f, -0.01f, sin(a) * 0.04f, a, 0.13f, 0.09f, 0.045f, 0.048f, SHADED.foot, SUNNY.body, SUNNY.tip, 0.68f)
        }
        val sizes = floatArrayOf(0.058f, 0.048f, 0.042f, 0.036f)
        val heights = floatArrayOf(0.20f, 0.17f, 0.145f, 0.12f)
        for (i in 0 until 4) {
            val a = i * 2.35f; val r = 0.05f + i * 0.028f; val x = cos(a) * r; val z = sin(a) * r; val h = heights[i]
            stem(x, z, h, a, 0.03f, 0.008f)
            val gold = i % 2 == 0
            val nx = cos(a) * 0.40f; val nz = sin(a) * 0.40f
            curvedBloom(
                x, h, z, nx, 1f, nz, sizes[i], d.range(0f, 1f), 7,
                rgb(if (gold) 0x7a420c else 0x9c6e18),
                rgb(if (gold) 0xe8a626 else 0xf2e2b8),
                rgb(if (gold) 0xfde27a else 0xfffaf0),
                0.88f, 0.10f, wide = 0.88f, cup = 0.34f, curl = 0.16f, detailed = false,
            )
        }
        for (i in 0..1) {
            val a = 1.1f + i * 3.1f; val x = cos(a) * 0.10f; val z = sin(a) * 0.10f; val h = 0.105f + i * 0.03f
            stem(x, z, h, a, 0.022f, 0.006f)
            bud(x, h, z, cos(a) * 0.3f, 1f, sin(a) * 0.3f, 0.015f, 0.032f, a, SHADED.foot, rgb(0xe4a228), rgb(0xfdf0a8))
        }
    }

    /** Beach bindweed: runners along the sand with curved leaves and three sizes of pink trumpets + buds (low for walking ring). */
    fun bindweed() = make(241) { d ->
        val sizes = floatArrayOf(0.062f, 0.048f, 0.036f)
        for (i in 0 until 3) {
            val a = i * 2.1f + 0.3f; val bend = d.range(-0.5f, 0.5f); val long = d.range(0.36f, 0.5f)
            fun x(t: Float) = cos(a + bend * t) * long * t
            fun z(t: Float) = sin(a + bend * t) * long * t
            val side = a + 1.57f
            for (n in 0 until 3) {
                val s = n / 3f; val e = (n + 1) / 3f; val w = 0.007f
                val p = vertex(x(s) - cos(side) * w, 0.012f, z(s) - sin(side) * w, STEM, 0.8f); val q = vertex(x(s) + cos(side) * w, 0.012f, z(s) + sin(side) * w, STEM, 0.8f)
                triangle(p, q, vertex(x(e), 0.014f, z(e), STEM_TIP, 0.5f))
                for (k in 0..1) {
                    val b = a + if (k == 0) 1.1f else -1.1f; val r = d.range(0.032f, 0.045f)
                    petal(x(e) + cos(b) * r, 0.028f, z(e) + sin(b) * r, b, r, 0.018f, SHADED.foot, if ((n + k) % 2 == 0) SUNNY.body else blend(SHADED.body, SUNNY.body, 0.4f))
                }
            }
            val t = 0.6f; val nx = cos(a + 1f) * 0.45f; val nz = sin(a + 1f) * 0.45f
            curvedBloom(
                x(t), 0.044f, z(t), nx, 1f, nz, sizes[i], a, 5,
                rgb(0x7a1c3d), rgb(if (i == 1) 0xeb84a6 else 0xd84e82), rgb(0xfff0ec),
                0.88f, 0.14f, wide = 1.06f, cup = 0.56f, curl = 0.18f, detailed = false,
            )
            if (i < 2) {
                val bt = 0.84f
                bud(x(bt), 0.030f, z(bt), cos(a) * 0.35f, 1f, sin(a) * 0.35f, 0.014f, 0.038f, a, SHADED.foot, rgb(0xd84e82), rgb(0xffe6ee))
            }
        }
    }
}
