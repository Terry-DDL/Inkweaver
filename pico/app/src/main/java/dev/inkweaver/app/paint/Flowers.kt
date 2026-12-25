package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.FoliageBuilder.Companion.make
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Flowers of the fields at scale 1, standing on y = 0. Copies of these make the drifts. */
internal object Flowers {
    private fun rgb(c: Int) = Painter.rgb(c)
    private val WHITE = rgb(0xfbf4e6); private val CREAM = rgb(0xf3dfc0); private val YOLK = rgb(0xe9ad34); private val OCHRE = rgb(0xb8781f)
    private val CINNABAR = rgb(0xd8432b); private val FLAME = rgb(0xf2805a); private val WINE = rgb(0x6d1f2a)
    private val AZURE = rgb(0x2a5fa8); private val SKY = rgb(0x86aede); private val VIOLET = rgb(0x5a4a9c)
    private val PINK = rgb(0xf0a6ac); private val ROSE = rgb(0xd9647a)
    private val STEM = FoliageBuilder.STEM; private val STEM_TIP = FoliageBuilder.STEM_TIP

    /** White petals around a gold heart. */
    fun daisy() = make(53) { d ->
        for (i in 0 until 3) {
            val a = i * 2.2f + 0.4f; val r = 0.1f + i * 0.06f
            val x = cos(a) * r; val z = sin(a) * r; val h = d.range(0.2f, 0.34f)
            stem(x, z, h, a, 0.05f)
            val nx = cos(a) * 0.35f; val nz = sin(a) * 0.35f + 0.1f; val q = d.range(0.048f, 0.062f)
            bloom(x, h, z, nx, 1f, nz, q, d.range(0f, 1f), 9, CREAM, WHITE, 0.35f, 0.02f, 0.78f, 0.1f)
            bloom(x + nx * 0.008f, h + 0.009f, z + nz * 0.008f, nx, 1f, nz, q * 0.36f, 0f, 4, YOLK, OCHRE, 0.9f, 0.75f, 1f, 0f)
        }
        for (i in 0 until 4) blade(0f, -0.02f, 0f, i * 1.6f + 0.3f, 0.09f, 0.1f, 0.022f, STEM, STEM_TIP, 0.5f, false)
    }

    /** Tall azurite spires. */
    fun spike() = make(67) { d ->
        for (i in 0 until 2) {
            val a = i * 2.1f; val r = 0.05f + i * 0.07f; val lean = 0.06f
            val x = cos(a) * r; val z = sin(a) * r; val h = d.range(0.4f, 0.62f)
            stem(x, z, h, a, lean, 0.011f)
            for (n in 0 until 9) {
                val u = 0.36f + 0.64f * n / 8
                val b = n * 2.4f + i; val q = 0.034f * (1.15f - 0.75f * u) + 0.007f
                val px = x - cos(a) * lean * (1 - u); val pz = z - sin(a) * lean * (1 - u)
                val c = if (n % 3 == 2) VIOLET else AZURE
                // A floret is a pair of lips on the side of the stem.
                for (s in 0..1) blade(px, h * u, pz, b + s * 0.9f - 0.45f, q * 1.1f, q * 1.35f, q * 1.25f, c, SKY, if (n % 2 == 0) 0.75f else 0.35f, false)
            }
        }
        for (i in 0 until 5) blade(0f, -0.02f, 0f, i * 1.26f, 0.17f, 0.11f, 0.024f, STEM, STEM_TIP, 0.5f, false)
    }

    /** Cinnabar cups on bare stems. */
    fun cup() = make(71) { d ->
        for (i in 0 until 3) {
            val a = i * 2.3f + 1; val r = 0.06f + i * 0.055f
            val x = cos(a) * r; val z = sin(a) * r; val h = d.range(0.26f, 0.44f)
            stem(x, z, h, a, 0.05f)
            val nx = cos(a) * 0.3f; val nz = sin(a) * 0.3f; val q = d.range(0.055f, 0.07f)
            bloom(x, h, z, nx, 1f, nz, q, a, 5, WINE, if (i == 1) FLAME else CINNABAR, 0.95f, 0.22f, 1.05f, 0.75f, full = true)
        }
        for (i in 0 until 5) blade(0f, -0.02f, 0f, i * 1.26f + 0.5f, 0.12f, 0.09f, 0.026f, STEM, STEM_TIP, 0.45f, false)
    }

    /** Small blue stars that stay below the ankle. */
    fun star() = make(83) { d ->
        for (i in 0 until 6) {
            val a = i * 2.4f; val r = 0.24f * sqrt((i + 0.6f) / 6)
            val x = cos(a) * r; val z = sin(a) * r; val h = d.range(0.05f, 0.095f)
            bloom(x, h, z, cos(a) * 0.3f, 1f, sin(a) * 0.3f, d.range(0.026f, 0.036f), a, 5, WHITE, if (i % 3 == 0) SKY else AZURE, 0.05f, 0.6f, 0.62f, 0.12f)
            blade(x, -0.02f, z, a + 1, h + 0.015f, 0.02f, 0.014f, STEM, STEM_TIP, 0.35f, false)
        }
    }

    /** Nodding gold ears. */
    fun ear() = make(97) { d ->
        for (i in 0 until 4) {
            val a = i * 1.7f + 0.2f; val h = d.range(0.44f, 0.68f); val lean = d.range(0.1f, 0.2f)
            blade(cos(a) * 0.03f, -0.02f, sin(a) * 0.03f, a, h, lean, 0.01f, Grasses.SUNNY.foot, YOLK, 0.7f, true, a + 1.4f)
            for (n in 0 until 6) {
                val u = 0.74f + 0.05f * n
                val o = cos(a) * (0.03f + lean * u * u); val p = sin(a) * (0.03f + lean * u * u)
                blade(o, h * u, p, a + if (n % 2 == 0) 0.9f else -0.9f, 0.05f, 0.028f, 0.017f, OCHRE, CREAM, 0.6f, false)
            }
        }
    }

    /** Pale globes left after flowering. */
    fun seedHead() = make(101) { d ->
        for (i in 0 until 2) {
            val a = i * 2.6f; val x = cos(a) * 0.07f; val z = sin(a) * 0.07f; val h = d.range(0.24f, 0.36f)
            stem(x, z, h, a, 0.03f, 0.008f)
            for (n in 0 until 11) {
                val up = 1 - 1.7f * (n + 0.5f) / 11; val w = sqrt(1 - up * up); val b = n * 2.4f
                blade(x, h, z, b, 0.047f * up, 0.047f * w, 0.013f, OCHRE, WHITE, 0.4f, false)
            }
        }
    }

    /** Dabs of colour that stand for a whole drift. */
    fun distant(tints: List<FloatArray> = listOf(WHITE, PINK, FLAME, WHITE, SKY)) = make(103) { d ->
        for (i in 0 until 12) {
            val a = i * 2.4f; val r = 0.9f * sqrt((i + 0.5f) / 12); val h = d.range(0.22f, 0.4f); val q = d.range(0.05f, 0.075f)
            blade(cos(a) * r, h, sin(a) * r, a, -q, q * 0.4f, q * 1.7f, tints[i % 5], tints[i % 5], if (i % 3 == 0) 0.5f else 0.12f, false)
        }
    }

    /** Petals lying in the grass. */
    fun fallen() = make(107) { d ->
        for (i in 0 until 8) {
            val a = i * 2.4f; val r = 0.5f * sqrt((i + 0.5f) / 8)
            petal(cos(a) * r, d.range(0.035f, 0.075f), sin(a) * r, d.range(0f, 6.28f), d.range(0.03f, 0.046f), d.range(-0.02f, 0.02f), ROSE, if (i % 3 == 0) ROSE else if (i % 3 == 1) PINK else WHITE)
        }
    }

    /** Several pads and two flowers, [open] or in bud. */
    fun lotusGroup(open: Boolean) = make(if (open) 137 else 139) { d ->
        for (i in 0 until 6) {
            val a = i * 2.4f; val r = 0.95f * sqrt((i + 0.4f) / 6); val x = cos(a) * r; val z = sin(a) * r
            val q = d.range(0.2f, 0.36f); val y = 0.02f + 0.012f * i
            val c = vertex(x, y - 0.008f, z, rgb(0xa9c77c), 0.12f)
            val start = d.range(0f, 6.28f)
            val rim = IntArray(18) { s -> val b = start + 0.20f + 5.88f * s / 17; vertex(x + cos(b) * q, y + 0.018f, z + sin(b) * q, if (s % 2 == 0) rgb(0x4f8c62) else rgb(0x2f6a58), if (s % 2 == 0) 0.3f else 0.65f) }
            for (s in 0 until 17) triangle(c, rim[s + 1], rim[s])
        }
        for (i in 0..1) {
            val a = 1.2f + i * 3f; val x = cos(a) * 0.45f; val z = sin(a) * 0.45f; val h = d.range(0.3f, 0.55f)
            stem(x, z, h, a, 0.03f, 0.016f)
            if (open || i == 1) bloom(x, h, z, 0.1f, 1f, 0.15f, 0.15f, a, 7, CREAM, PINK, 0.3f, 0.12f, 1.1f, 0.35f, full = true)
            bloom(x, h, z, 0f, 1f, 0f, 0.09f, a + 0.4f, 6, CREAM, ROSE, 0.3f, 0.35f, 1.15f, 1.35f, full = true)
        }
    }

    /** Small pads and two flowers that float on the water. Low enough for the viewer's ring. */
    fun waterLilies() = make(149) { d ->
        for (i in 0 until 5) {
            val a = i * 2.4f; val r = 0.42f * sqrt((i + 0.3f) / 5); val q = d.range(0.1f, 0.17f)
            bloom(cos(a) * r, 0.012f + 0.005f * i, sin(a) * r, 0f, 1f, 0f, q, a, 16, rgb(0x8fbd74), if (i % 2 == 0) rgb(0x3f8468) else rgb(0x5f9a68), 0.15f, 0.55f, 1.02f, 0.03f)
        }
        for (i in 0..1) (0.9f + i * 3.1f).let { a -> bloom(cos(a) * 0.2f, 0.035f, sin(a) * 0.2f, 0f, 1f, 0f, 0.095f, a, 7, rgb(0xf6d465), if (i == 0) CREAM else ROSE, 0.2f, 0.1f, 0.95f, 0.5f) }
    }
}
