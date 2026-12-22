package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.FoliageBuilder.Companion.STEM
import dev.inkweaver.app.paint.FoliageBuilder.Companion.STEM_TIP
import dev.inkweaver.app.paint.FoliageBuilder.Companion.blend
import dev.inkweaver.app.paint.FoliageBuilder.Companion.make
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

    /** Three azurite and violet flowers above a fan of sword leaves. */
    fun iris() = make(233) { d ->
        for (i in 0 until 8) {
            val a = i * 0.8f + d.range(-0.2f, 0.2f); val h = d.range(0.28f, 0.5f)
            blade(cos(a) * 0.05f, -0.02f, sin(a) * 0.05f, a, h, h * d.range(0.2f, 0.45f), 0.034f, SHADED.foot, if (i % 3 == 0) SUNNY.tip else SUNNY.body, if (i % 2 == 0) 0.85f else 0.5f, i < 5, a + d.range(0.8f, 1.6f))
        }
        for (i in 0 until 3) {
            val a = i * 2.2f + 0.7f; val x = cos(a) * 0.11f; val z = sin(a) * 0.11f; val h = d.range(0.42f, 0.6f)
            stem(x, z, h, a, 0.06f, 0.012f)
            val azure = i != 1
            val deep = rgb(if (azure) 0x2750a0 else 0x59419a); val pale = rgb(if (azure) 0x7fa8e4 else 0xa892dc)
            // Three petals hang and three stand, as in every painted iris.
            bloom(x, h, z, 0f, 1f, 0f, 0.092f, a, 3, rgb(0xf4c84a), deep, 0.15f, 0.8f, 1.05f, -0.45f, full = true)
            bloom(x, h, z, 0f, 1f, 0f, 0.052f, a + 1.05f, 3, deep, pale, 0.7f, 0.25f, 1f, 1.7f, full = true)
        }
    }

    /** A low cushion of gold and white wild chrysanthemums. */
    fun chrysanthemum() = make(239) { d ->
        for (i in 0 until 7) {
            val a = i * 0.9f; blade(cos(a) * 0.05f, -0.02f, sin(a) * 0.05f, a, d.range(0.07f, 0.13f), 0.1f, 0.045f, SHADED.foot, SUNNY.body, 0.7f, false, a + 1.4f)
        }
        for (i in 0 until 5) {
            val a = i * 2.4f; val r = 0.05f + i * 0.026f; val x = cos(a) * r; val z = sin(a) * r; val h = d.range(0.12f, 0.21f)
            stem(x, z, h, a, 0.03f, 0.008f)
            val gold = i % 5 < 3
            val nx = cos(a) * 0.45f; val nz = sin(a) * 0.45f
            bloom(x, h, z, nx, 1f, nz, d.range(0.044f, 0.056f), d.range(0f, 1f), 8, rgb(if (gold) 0xc47a1c else 0xe6c25a), rgb(if (gold) 0xf5c53c else 0xfcf5e2), 0.85f, if (gold) 0.3f else 0.04f, 0.85f, 0.16f)
        }
    }

    /** Beach bindweed: runners along the sand with round leaves and pink trumpets. Low enough for the viewer's ring. */
    fun bindweed() = make(241) { d ->
        for (i in 0 until 3) {
            val a = i * 2.1f + 0.3f; val bend = d.range(-0.5f, 0.5f); val long = d.range(0.36f, 0.5f)
            fun x(t: Float) = cos(a + bend * t) * long * t
            fun z(t: Float) = sin(a + bend * t) * long * t
            val side = a + 1.57f
            for (n in 0 until 3) {
                // The runner, one flat stroke from leaf to leaf.
                val s = n / 3f; val e = (n + 1) / 3f; val w = 0.007f
                val p = vertex(x(s) - cos(side) * w, 0.012f, z(s) - sin(side) * w, STEM, 0.8f); val q = vertex(x(s) + cos(side) * w, 0.012f, z(s) + sin(side) * w, STEM, 0.8f)
                triangle(p, q, vertex(x(e), 0.014f, z(e), STEM_TIP, 0.5f))
                for (k in 0..1) {
                    val b = a + if (k == 0) 1.1f else -1.1f; val r = d.range(0.032f, 0.045f)
                    petal(x(e) + cos(b) * r, 0.03f, z(e) + sin(b) * r, b, r, 0.02f, SHADED.foot, if ((n + k) % 2 == 0) SUNNY.body else blend(SHADED.body, SUNNY.body, 0.4f))
                }
            }
            val t = 0.6f; val nx = cos(a + 1) * 0.5f; val nz = sin(a + 1) * 0.5f
            bloom(x(t), 0.055f, z(t), nx, 1f, nz, d.range(0.05f, 0.06f), a, 5, rgb(0xfff0e4), rgb(if (i == 1) 0xf3a3bb else 0xdc5c8a), 0.05f, 0.45f, 1.1f, 0.32f, full = true)
        }
    }
}
