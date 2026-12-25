package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.FoliageBuilder.Companion.make
import dev.inkweaver.app.paint.StandingBrush.bud
import dev.inkweaver.app.paint.StandingBrush.curvedBloom
import dev.inkweaver.app.paint.StandingBrush.curvedLeaf
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Flowers of the fields at scale 1, standing on y = 0. Copies of these make the drifts. */
internal object Flowers {
    private fun rgb(c: Int) = Painter.rgb(c)
    private val WHITE = rgb(0xfdf7eb); private val CREAM = rgb(0xf2d9b6); private val YOLK = rgb(0xeca82c); private val OCHRE = rgb(0x8e5614)
    private val CINNABAR = rgb(0xd8432b); private val FLAME = rgb(0xf48b5c); private val CORAL_TIP = rgb(0xfcc090); private val WINE = rgb(0x4f111c)
    private val AZURE = rgb(0x285ba4); private val INDIGO = rgb(0x183164); private val SKY = rgb(0x8cb8e8); private val VIOLET = rgb(0x5a489c)
    private val PINK = rgb(0xf2a4ac); private val ROSE = rgb(0xd4546e); private val LOTUS_THROAT = rgb(0x7c1d34); private val PEARL = rgb(0xfff1ea)
    private val LEAF_DARK = rgb(0x23523a); private val STEM = FoliageBuilder.STEM; private val STEM_TIP = FoliageBuilder.STEM_TIP

    /** Curved white daisies in three sizes around deep warm-ochre throats, with closed buds between them. */
    fun daisy() = make(53) { d ->
        val sizes = floatArrayOf(0.068f, 0.052f, 0.039f)
        val heights = floatArrayOf(0.32f, 0.25f, 0.19f)
        for (i in 0 until 3) {
            val a = i * 2.2f + 0.4f; val r = 0.09f + i * 0.052f
            val x = cos(a) * r; val z = sin(a) * r; val h = heights[i] + d.range(-0.02f, 0.02f)
            stem(x, z, h, a, 0.048f)
            val nx = cos(a) * 0.32f; val nz = sin(a) * 0.32f + 0.1f; val q = sizes[i]
            curvedBloom(
                x, h, z, nx, 1f, nz, q, d.range(0f, 1f), 8,
                OCHRE, CREAM, WHITE, 0.78f, 0.06f, wide = 0.86f, cup = 0.24f, curl = 0.18f, detailed = false,
            )
            curvedBloom(
                x + nx * 0.006f, h + 0.008f, z + nz * 0.006f, nx, 1f, nz, q * 0.34f, 0.2f, 4,
                OCHRE, YOLK, YOLK, 0.90f, 0.42f, wide = 1.0f, cup = 0.32f, curl = 0.14f, detailed = false,
            )
        }
        // Two plump closed buds nestled between the open blooms.
        for (i in 0..1) {
            val a = 1.45f + i * 3.0f; val x = cos(a) * 0.12f; val z = sin(a) * 0.12f; val h = 0.15f + i * 0.05f
            stem(x, z, h, a, 0.035f, 0.007f)
            bud(x, h, z, cos(a) * 0.25f, 1f, sin(a) * 0.25f, 0.015f, 0.032f, a, LEAF_DARK, CREAM, WHITE)
        }
        for (i in 0 until 4) {
            val a = i * 1.58f + 0.3f
            curvedLeaf(0f, -0.01f, 0f, a, 0.13f, 0.08f, 0.04f, 0.032f, LEAF_DARK, STEM, STEM_TIP, 0.62f)
        }
    }

    /** Tall azurite spires in varied heights with curved dark-throated florets and budding tips. */
    fun spike() = make(67) { d ->
        val heights = floatArrayOf(0.58f, 0.45f, 0.31f)
        for (i in 0 until 3) {
            val a = i * 2.1f + 0.2f; val r = 0.04f + i * 0.055f; val lean = 0.06f
            val x = cos(a) * r; val z = sin(a) * r; val h = heights[i]
            stem(x, z, h, a, lean, 0.011f)
            val count = if (i == 2) 5 else 8
            for (n in 0 until count) {
                val u = 0.36f + 0.60f * n / (count - 1)
                val b = n * 2.399f + i; val q = 0.038f * (1.18f - 0.70f * u) + 0.008f
                val px = x - cos(a) * lean * (1f - u); val pz = z - sin(a) * lean * (1f - u)
                val mid = if (n % 3 == 2) VIOLET else AZURE
                curvedLeaf(px, h * u, pz, b, q * 1.65f, q * 0.85f, q * 0.55f, q * 1.05f, INDIGO, mid, SKY, 0.58f)
            }
            // Closed bud crowning the spire tip.
            bud(x, h, z, cos(a) * 0.15f, 1f, sin(a) * 0.15f, 0.013f, 0.036f, a, INDIGO, AZURE, SKY)
        }
        for (i in 0 until 4) {
            val a = i * 1.57f + 0.4f
            curvedLeaf(0f, -0.01f, 0f, a, 0.17f, 0.12f, 0.05f, 0.032f, LEAF_DARK, STEM, STEM_TIP, 0.62f)
        }
    }

    /** Cinnabar poppy cups: curved cupped petals with deep wine throats in three sizes, buds between them. */
    fun cup() = make(71) { d ->
        val sizes = floatArrayOf(0.076f, 0.058f, 0.043f)
        val heights = floatArrayOf(0.41f, 0.33f, 0.25f)
        for (i in 0 until 3) {
            val a = i * 2.25f + 0.8f; val r = 0.055f + i * 0.052f
            val x = cos(a) * r; val z = sin(a) * r; val h = heights[i] + d.range(-0.018f, 0.018f)
            stem(x, z, h, a, 0.052f)
            val nx = cos(a) * 0.32f; val nz = sin(a) * 0.32f; val q = sizes[i]
            val mid = if (i == 1) FLAME else CINNABAR
            val tip = if (i == 1) CORAL_TIP else FLAME
            curvedBloom(
                x, h, z, nx, 1f, nz, q, a, 5,
                WINE, mid, tip, 0.96f, 0.18f, wide = 1.02f, cup = 0.68f, curl = 0.18f, detailed = i == 0,
            )
        }
        // Plump nodding crimson buds nestled between the open cups.
        for (i in 0..1) {
            val a = 1.9f + i * 2.9f; val x = cos(a) * 0.11f; val z = sin(a) * 0.11f; val h = 0.20f + i * 0.06f
            stem(x, z, h, a, 0.04f, 0.008f)
            bud(x, h, z, cos(a) * 0.38f, 1f, sin(a) * 0.38f, 0.020f, 0.045f, a, LEAF_DARK, CINNABAR, CORAL_TIP)
        }
        for (i in 0 until 4) {
            val a = i * 1.57f + 0.5f
            curvedLeaf(0f, -0.01f, 0f, a, 0.15f, 0.09f, 0.045f, 0.036f, LEAF_DARK, STEM, STEM_TIP, 0.60f)
        }
    }

    /** Small blue curved stars in three sizes with buds that stay below the ankle. */
    fun star() = make(83) { d ->
        val ladder = floatArrayOf(0.038f, 0.030f, 0.023f)
        for (i in 0 until 5) {
            val a = i * 2.4f; val r = 0.23f * sqrt((i + 0.6f) / 5f)
            val x = cos(a) * r; val z = sin(a) * r; val h = d.range(0.045f, 0.075f)
            val q = ladder[i % 3]
            curvedBloom(
                x, h, z, cos(a) * 0.28f, 1f, sin(a) * 0.28f, q, a, 5,
                INDIGO, if (i % 2 == 0) AZURE else VIOLET, SKY, 0.78f, 0.16f, wide = 0.76f, cup = 0.36f, curl = 0.14f, detailed = false,
            )
            blade(x, -0.02f, z, a + 1f, h + 0.01f, 0.02f, 0.014f, LEAF_DARK, STEM_TIP, 0.45f, false)
        }
        for (i in 0..1) {
            val a = 1.2f + i * 3.1f; val x = cos(a) * 0.14f; val z = sin(a) * 0.14f
            bud(x, 0.042f, z, cos(a) * 0.25f, 1f, sin(a) * 0.25f, 0.012f, 0.028f, a, LEAF_DARK, AZURE, SKY)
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

    /** Round notched pads with curved multi-tier lotus blossoms in three sizes and closed pink buds. */
    fun lotusGroup(open: Boolean) = make(if (open) 137 else 139) { d ->
        for (i in 0 until 6) {
            val a = i * 2.4f; val r = 0.92f * sqrt((i + 0.4f) / 6f); val x = cos(a) * r; val z = sin(a) * r
            val q = d.range(0.20f, 0.35f); val y = 0.02f + 0.011f * i
            val c = vertex(x, y - 0.008f, z, rgb(0xa5c476), 0.16f)
            val start = d.range(0f, 6.28f)
            val rim = IntArray(15) { s ->
                val b = start + 0.22f + 5.84f * s / 14f
                vertex(x + cos(b) * q, y + 0.018f, z + sin(b) * q, if (s % 2 == 0) rgb(0x4f8c62) else rgb(0x2d6856), if (s % 2 == 0) 0.32f else 0.68f)
            }
            for (s in 0 until 14) triangle(c, rim[s + 1], rim[s])
        }
        // Three sizes: hero open bloom, medium tilted bloom, and emerging half-open bloom + 2 closed lotus buds.
        val angles = floatArrayOf(1.1f, 3.7f, 5.4f)
        val radii = floatArrayOf(0.42f, 0.46f, 0.30f)
        val heights = floatArrayOf(0.48f, 0.37f, 0.28f)
        val sizes = floatArrayOf(0.155f, 0.118f, 0.082f)
        for (i in 0 until 3) {
            val a = angles[i]; val x = cos(a) * radii[i]; val z = sin(a) * radii[i]; val h = heights[i]
            stem(x, z, h, a, 0.03f, 0.014f)
            if (!open && i == 0) {
                bud(x, h, z, 0.1f, 1f, 0.1f, 0.052f, 0.125f, a, LEAF_DARK, ROSE, PEARL)
            } else {
                val nx = cos(a) * 0.14f; val nz = sin(a) * 0.14f
                curvedBloom(
                    x, h, z, nx, 1f, nz, sizes[i], a, if (i == 0) 7 else 6,
                    LOTUS_THROAT, PINK, PEARL, 0.85f, 0.10f, wide = 1.05f, cup = 0.56f, curl = 0.18f, detailed = false,
                )
                if (i < 2) {
                    curvedBloom(
                        x, h + 0.012f, z, nx, 1f, nz, sizes[i] * 0.62f, a + 0.45f, 5,
                        LOTUS_THROAT, ROSE, PINK, 0.90f, 0.22f, wide = 1.05f, cup = 1.08f, curl = 0.14f, detailed = false,
                    )
                }
            }
        }
        for (i in 0..1) {
            val a = 2.3f + i * 2.8f; val x = cos(a) * 0.36f; val z = sin(a) * 0.36f; val h = 0.22f + i * 0.07f
            stem(x, z, h, a, 0.025f, 0.011f)
            bud(x, h, z, cos(a) * 0.18f, 1f, sin(a) * 0.18f, 0.034f, 0.088f, a, LEAF_DARK, ROSE, PEARL)
        }
    }

    /**
     * Floating water lilies low enough for the viewer's ring (all vertices <= 0.095 m):
     * notched round pads, curved dark-throated lilies in three sizes, and closed buds between them.
     */
    fun waterLilies() = make(149) { d ->
        for (i in 0 until 5) {
            val a = i * 2.4f; val r = 0.40f * sqrt((i + 0.35f) / 5f); val q = d.range(0.11f, 0.17f)
            val x = cos(a) * r; val z = sin(a) * r; val y = 0.010f + 0.004f * i
            val c = vertex(x, y - 0.004f, z, rgb(0x8fbd74), 0.18f)
            val start = d.range(0f, 6.28f)
            val rim = IntArray(13) { s ->
                val b = start + 0.26f + 5.76f * s / 12f
                vertex(x + cos(b) * q, y + 0.008f, z + sin(b) * q, if ((i + s) % 2 == 0) rgb(0x3f8468) else rgb(0x5c9a68), if (s % 2 == 0) 0.36f else 0.65f)
            }
            for (s in 0 until 12) triangle(c, rim[s + 1], rim[s])
        }
        // Three sizes of cupped curved water lilies (never flat 6-cornered fans) + 2 plump buds, all strictly below ankle.
        val bloomSpecs = listOf(
            Triple(0.85f, 0.20f, 0.088f),
            Triple(3.65f, 0.22f, 0.064f),
            Triple(5.45f, 0.17f, 0.044f),
        )
        for ((idx, spec) in bloomSpecs.withIndex()) {
            val (a, dist, rad) = spec
            val x = cos(a) * dist; val z = sin(a) * dist
            val warm = idx == 0
            val mid = if (warm) CREAM else PINK
            val tip = if (warm) WHITE else PEARL
            val throat = if (warm) OCHRE else LOTUS_THROAT
            curvedBloom(
                x, 0.026f, z, 0f, 1f, 0f, rad, a, if (idx == 0) 7 else 6,
                throat, mid, tip, 0.84f, 0.10f, wide = 0.98f, cup = 0.56f, curl = 0.16f, detailed = false,
            )
            if (idx < 2) {
                curvedBloom(
                    x, 0.032f, z, 0f, 1f, 0f, rad * 0.58f, a + 0.45f, 5,
                    throat, if (warm) YOLK else ROSE, mid, 0.88f, 0.22f, wide = 0.98f, cup = 0.84f, curl = 0.12f, detailed = false,
                )
            }
        }
        for (i in 0..1) {
            val a = 2.2f + i * 2.5f; val x = cos(a) * 0.19f; val z = sin(a) * 0.19f
            bud(x, 0.024f, z, cos(a) * 0.18f, 1f, sin(a) * 0.18f, 0.022f, 0.056f, a, LEAF_DARK, if (i == 0) ROSE else CREAM, PEARL)
        }
    }
}
