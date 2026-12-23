package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** What a scholar sets up in a garden: the guqin on its table, tea, incense, stone lantern, strange rock, gate and fence. */
internal object Garden {
    private const val TURN = 2 * PI.toFloat()
    private const val LACQUER = 0x6e2a1e
    private const val BRONZE = 0x5f7f68
    private const val GLOW = 0xffd98a
    private const val BAMBOO = 0xb89a56

    /** Seven strings over a long black and red lacquer body, the thirteen gold marks on its far edge. The right end is the head. */
    fun guqin(b: ItemBuilder) = with(b) {
        //                 head              neck             waist                              tail
        val x = floatArrayOf(0.625f, 0.62f, 0.5f, 0.46f, 0.4f, 0.34f, 0.0f, -0.24f, -0.29f, -0.34f, -0.58f, -0.6f)
        val w = floatArrayOf(0f, 0.095f, 0.098f, 0.078f, 0.078f, 0.108f, 0.1f, 0.092f, 0.076f, 0.086f, 0.078f, 0f)
        solid(dark = 0.25f, line = 0.7f) {
            lathe(x.size, pick(12, 10, 8, 6), { _, s -> color(if (s > pick(6, 5, 4, 3)) 0x33231f else LACQUER) }) { n, a ->
                // Flat below, arched above.
                val up = -sin(a)
                floatArrayOf(x[n], 0.052f + if (up > 0) up * 0.034f * (w[n] / 0.1f) else up * 0.018f, cos(a) * w[n])
            }
        }
        solid(line = 0f) {
            color(LACQUER); for (z in floatArrayOf(-0.05f, 0.05f)) for (px in floatArrayOf(-0.32f, 0.42f)) box(px, 0.018f, z, 0.02f, 0.02f, 0.016f)
            color(0x8a4a2a); box(0.505f, 0.094f, 0f, 0.008f, 0.01f, 0.084f)
        }
        if (level < 3) solid(shade = 0.35f, line = 0f) {
            color(0xe6d6b0)
            for (i in 0 until pick(7, 5, 4)) { val t = i / (pick(7, 5, 4) - 1f) - 0.5f; box(-0.04f, 0.103f, t * 0.125f, 0.545f, 0.001f, 0.0009f + 0.0002f * i) }
            if (level < 2) { color(GOLD); for (i in 0 until 13) { val u = i / 12f; dot(0.43f - 0.92f * u + 0.03f * sin(u * TURN), 0.09f, -0.078f, 0.0065f) } }
        }
        // A silk tassel hangs from the head.
        if (level < 2) solid(line = 0f) { color(0xc8372a); tube(floatArrayOf(0.6f, 0.06f, 0.1f, 0.61f, 0.0f, 0.125f, 0.6f, -0.1f, 0.12f, 0.605f, -0.2f, 0.125f), 5, 4) { 0.006f + 0.009f * it } }
    }

    /** Low table with inward curved legs. Its top is at [TABLE]. */
    fun table(b: ItemBuilder) = with(b) {
        solid(dark = 0.1f) {
            color(0x8a3b27); box(0f, TABLE - 0.02f, 0f, 0.78f, 0.02f, 0.25f)
            color(0x6e2c20); box(0f, TABLE - 0.065f, 0f, 0.7f, 0.028f, 0.215f)
        }
        if (level < 3) solid(dark = 0.1f, line = if (level < 2) 0.7f else 0f) {
            color(0x7a3323)
            for (sx in floatArrayOf(-1f, 1f)) for (sz in floatArrayOf(-1f, 1f))
                tube(floatArrayOf(sx * 0.67f, TABLE - 0.05f, sz * 0.19f, sx * 0.71f, 0.2f, sz * 0.22f, sx * 0.64f, 0.05f, sz * 0.19f, sx * 0.69f, 0f, sz * 0.21f), pick(6, 4, 2), pick(6, 5, 4)) { 0.036f - 0.012f * it }
        }
        if (level < 2) solid(line = 0f) { color(GOLD); for (z in floatArrayOf(-0.248f, 0.248f)) box(0f, TABLE - 0.02f, z, 0.76f, 0.005f, 0.005f) }
    }

    const val TABLE = 0.44f

    fun cushion(b: ItemBuilder) = with(b) {
        val sides = pick(16, 12, 9, 6)
        solid(line = 0.7f) {
            turned(0f, 0f, sides, floatArrayOf(0f, 0.13f, 0.12f, 0.145f, 0.25f, 0.135f, 0.32f, 0.08f, 0.3f, 0.02f, 0f, 0f)) { n, s -> color(if (n < 2) 0xe0b45a else if (n == 3) 0xe8c987 else if (s % 2 == 0) 0x2d5f96 else 0x3f7ab0) }
        }
    }

    /** Three-legged burner with a thread of smoke. */
    fun incense(b: ItemBuilder) = with(b) {
        val sides = pick(12, 9, 7, 5)
        solid(line = 0.6f) {
            turned(0f, 0f, sides, floatArrayOf(0f, 0.235f, 0.02f, 0.225f, 0.03f, 0.2f, 0.075f, 0.175f, 0.09f, 0.15f, 0.078f, 0.135f, 0.098f, 0.09f, 0.075f, 0.045f, 0f, 0.035f)) { n, _ -> if (n < 2) color(GOLD) else if (n == 4) color(0xb8a25a) else color(BRONZE) }
        }
        if (level < 3) solid(line = 0f) {
            color(BRONZE, 0.8f)
            for (i in 0..2) { val a = i * TURN / 3; tube(floatArrayOf(cos(a) * 0.06f, 0.06f, sin(a) * 0.06f, cos(a) * 0.085f, 0.03f, sin(a) * 0.085f, cos(a) * 0.08f, 0f, sin(a) * 0.08f), 2, 4) { 0.014f } }
        }
        if (level < 2) {
            val smoke = FoliageBuilder()
            val pale = Painter.rgb(0xf4efe4); var l = -1; var r = -1
            for (i in 0..12) {
                val t = i / 12f; val x = sin(t * 7f) * 0.07f * t; val z = cos(t * 5f) * 0.05f * t; val w = 0.006f + 0.012f * sin(t * 3.1f)
                val nl = smoke.vertex(x - w, 0.24f + t * 0.75f, z, pale, 0.25f); val nr = smoke.vertex(x + w, 0.24f + t * 0.75f, z, pale, 0.25f)
                if (i > 0) { smoke.triangle(l, r, nr); smoke.triangle(l, nr, nl) }
                l = nl; r = nr
            }
            foliage(smoke)
        }
    }

    /** Tray, pot and cups in blue and white. */
    fun tea(b: ItemBuilder) = with(b) {
        solid(line = 0.6f) { color(0x5a2f22); box(0f, 0.012f, 0f, 0.3f, 0.012f, 0.18f) }
        fun MeshBuffer.glaze(n: Int, s: Int) = color(if (n == 3) 0x2f5fa0 else if (n == 4 && s % 2 == 0) 0x7fa4d0 else 0xf4efe2)
        solid(line = 0.5f) {
            turned(-0.08f, 0f, pick(12, 9, 7, 5), floatArrayOf(0f, 0.19f, 0.016f, 0.18f, 0.02f, 0.165f, 0.055f, 0.155f, 0.09f, 0.105f, 0.06f, 0.035f, 0f, 0.024f)) { n, s -> glaze(n, s) }
            if (level < 3) {
                color(0xf4efe2)
                tube(floatArrayOf(0f, 0.08f, 0f, 0.05f, 0.1f, 0f, 0.075f, 0.155f, 0f), 3, 4) { 0.017f - 0.007f * it }
                tube(floatArrayOf(-0.16f, 0.14f, 0f, -0.215f, 0.15f, 0f, -0.215f, 0.08f, 0f, -0.16f, 0.07f, 0f), pick(6, 4, 3), 4) { 0.009f }
            }
        }
        solid(line = 0f) { for (i in 0 until pick(3, 3, 2, 2)) turned(0.15f + 0.07f * (i % 2), -0.1f + i * 0.1f, pick(8, 6, 5, 4), floatArrayOf(0f, 0.05f, 0.032f, 0.066f, 0.036f, 0.06f, 0.02f, 0.026f, 0f, 0.024f)) { n, _ -> color(if (n == 0) 0x9a7a3a else if (n == 2) 0x2f5fa0 else 0xf4efe2) } }
    }

    /** Six-sided stone lantern whose windows glow. */
    fun stoneLantern(b: ItemBuilder) = with(b) {
        val a0 = TURN / 12
        solid(Pigment.Gradient(0x7f9a86, 0xd9d0b8, 0.9f)) {
            column(0f, -0.05f, 0.14f, 0f, 0.34f, 0.3f, 6, a0); column(0f, 0.14f, 0.24f, 0f, 0.22f, 0.15f, 6, a0)
            column(0f, 0.24f, 0.82f, 0f, 0.115f, 0.1f, pick(10, 8, 6, 5)); column(0f, 0.8f, 0.94f, 0f, 0.12f, 0.29f, 6, a0); column(0f, 0.94f, 1.0f, 0f, 0.3f, 0.3f, 6, a0)
        }
        solid(line = 0.6f) { color(0xcfc6ae); column(0f, 1f, 1.32f, 0f, 0.19f, 0.2f, 6, a0) }
        solid(dark = -0.2f, shade = 0f, line = 0f) {
            color(GLOW)
            for (i in 0 until 6) { val a = i * TURN / 6; box(cos(a) * 0.168f, 1.16f, -sin(a) * 0.168f, 0.055f, 0.095f, 0.008f, a + TURN / 4) }
        }
        solid(Pigment.Gradient(0x8fa392, 0xb9b8a4, 0.5f)) {
            // Roof with lifted corners, and the jewel on top.
            lathe(6, pick(12, 12, 6, 6), { _, _ -> }) { n, a ->
                val corner = if (abs(cos(a * 3)) > 0.9f) 1f else 0.86f
                val r = floatArrayOf(0f, 0.06f, 0.2f, 0.42f * corner, 0.4f * corner, 0f)[n]
                floatArrayOf(cos(a) * r, floatArrayOf(1.56f, 1.55f, 1.46f, 1.35f + if (corner == 1f) 0.05f else 0f, 1.31f, 1.31f)[n], -sin(a) * r)
            }
            turned(0f, 0f, pick(9, 7, 5, 4), floatArrayOf(0f, 1.78f, 0.05f, 1.7f, 0.075f, 1.63f, 0.045f, 1.57f, 0f, 1.53f))
        }
    }

    /** The bent strands of a rock from Lake Tai. Where they part and meet again, holes stay open. */
    private val STRANDS = listOf(
        arrayOf(
            floatArrayOf(-0.1f, -0.15f, 0f, -0.32f, 0.5f, 0.06f, -0.22f, 1.0f, -0.05f, -0.42f, 1.5f, 0.02f, -0.05f, 1.95f, 0.05f, 0.12f, 2.35f, 0f),
            floatArrayOf(0.2f, -0.15f, 0.05f, 0.4f, 0.45f, -0.05f, 0.12f, 0.85f, 0.04f, 0.42f, 1.3f, 0f, 0.3f, 1.75f, -0.05f, -0.02f, 2.05f, 0.03f),
            floatArrayOf(-0.3f, 0.95f, 0f, 0f, 1.05f, 0.12f, 0.36f, 1.2f, 0f),
        ),
        arrayOf(
            floatArrayOf(0f, -0.15f, 0f, 0.3f, 0.4f, 0.1f, 0.5f, 0.95f, 0f, 0.1f, 1.35f, -0.08f, 0.36f, 1.7f, 0f, 0.1f, 2.1f, 0.05f),
            floatArrayOf(-0.25f, -0.15f, 0f, -0.45f, 0.4f, -0.08f, -0.3f, 0.95f, 0.05f, -0.42f, 1.45f, 0f, -0.1f, 1.85f, 0.02f, 0.12f, 2.3f, 0f),
            floatArrayOf(-0.4f, 0.3f, 0.05f, 0f, 0.5f, 0.15f, 0.4f, 0.6f, 0.05f),
        ),
        arrayOf(
            floatArrayOf(0.1f, -0.15f, 0f, -0.15f, 0.5f, 0.05f, 0.15f, 1.1f, 0f, -0.12f, 1.65f, 0.05f, 0.1f, 2.2f, 0f, -0.05f, 2.7f, 0f),
            floatArrayOf(0.3f, -0.15f, 0f, 0.45f, 0.35f, 0f, 0.2f, 0.9f, 0.05f, 0.42f, 1.45f, 0f, 0.1f, 1.8f, 0f),
            floatArrayOf(-0.3f, -0.15f, 0.05f, -0.42f, 0.4f, 0f, -0.1f, 0.75f, 0.06f, -0.4f, 1.2f, 0f, -0.05f, 1.55f, 0f),
        ),
    )

    fun scholarRock(b: ItemBuilder, variant: Int) = with(b) {
        solid(Pigment.Gradient(0xb8a988, 0x4c8c9c, 1.7f), dark = 0.05f) {
            for ((i, strand) in STRANDS[variant].withIndex()) {
                val first = vertexCount
                val steps = pick(20, 13, 8, 5); val sides = pick(11, 8, 6, 5)
                tube(strand, steps, sides) { t -> (if (i == 2 && variant < 2) 0.15f else 0.27f) * (0.72f + 0.5f * abs(sin(t * 9f + i * 1.7f + variant))) * (1 - 0.35f * t) }
                roughen(first, 4.2f, 0.18f)
            }
        }
    }

    /** Two pillars, a carved beam and a tiled roof, with a glowing lantern on each side. The way leads along z. */
    fun gate(b: ItemBuilder) = with(b) {
        solid { color(STONE); for (x in floatArrayOf(-1.2f, 1.2f)) column(x, -0.1f, 0.22f, 0f, 0.2f, 0.17f, pick(8, 8, 6, 4)) }
        solid(line = 0.9f) {
            color(TIMBER)
            for (x in floatArrayOf(-1.2f, 1.2f)) column(x, 0.2f, 2.5f, 0f, 0.105f, 0.095f, pick(10, 8, 6, 4))
            box(0f, 2.18f, 0f, 1.62f, 0.075f, 0.07f)
            color(0x2f6f8c); box(0f, 2.42f, 0f, 1.5f, 0.12f, 0.055f)
            color(TIMBER, 0.9f); box(0f, 2.59f, 0f, 1.45f, 0.05f, 0.12f)
        }
        if (level < 2) solid(line = 0f) { color(GOLD); for (i in -3..3) dot(i * 0.4f, 2.42f, 0.06f, 0.045f); for (x in floatArrayOf(-1.62f, 1.62f)) dot(x, 2.18f, 0f, 0.085f) }
        solid(dark = 0.05f) { roof(2.6f, 1.45f, 0.62f, 4, pick(6, 4, 3, 2), pick(4, 3, 2, 1), TURN / 8, 1.05f, 0.52f, 0.7f, 0.4f) }
        // The lanterns hang from the ends of the beam.
        for (x in floatArrayOf(-0.72f, 0.72f)) solid(dark = -0.1f, shade = 0f, line = 0f) {
            ball(x, 1.72f, 0f, 0.17f, 0.2f, 0.17f, pick(6, 5, 4, 3), pick(10, 8, 6, 4)) { up -> val warm = 1 - up * up; color(Painter.mix(0.8f, 1f, warm), Painter.mix(0.22f, 0.66f, warm), Painter.mix(0.1f, 0.28f, warm)) }
            color(0x6d2a1c); column(x, 1.9f, 2.12f, 0f, 0.012f, 0.012f, 3); color(0xd8a243); column(x, 1.34f, 1.54f, 0f, 0.028f, 0.012f, pick(5, 4, 3, 3))
        }
    }

    /** A bamboo fence that has lost some of its stakes. */
    fun fence(b: ItemBuilder) = with(b) {
        val d = Dice(6101)
        solid(line = if (level < 2) 0.7f else 0f) {
            for (i in 0 until pick(15, 15, 9, 5)) {
                val u = i / (pick(15, 15, 9, 5) - 1f); val h = d.range(0.78f, 1.02f); val gone = i % 7 == 4
                color(BAMBOO, d.range(0.75f, 1.12f))
                val tilt = if (gone) 0.5f else d.range(-0.07f, 0.07f)
                box(-1.15f + 2.3f * u, h * (if (gone) 0.22f else 0.47f), d.range(-0.02f, 0.02f), 0.026f, h * if (gone) 0.25f else 0.5f, 0.02f, 0f, tilt)
            }
            color(0x8d6f3a)
            box(-0.2f, 0.72f, 0.035f, 1.05f, 0.022f, 0.02f, 0f, 0.015f); box(0.05f, 0.3f, 0.035f, 1.22f, 0.022f, 0.02f, 0f, -0.03f)
        }
    }

    /** Glazed store jars: tall blue and white, round celadon, and one that has fallen over. */
    fun jar(b: ItemBuilder, variant: Int) = with(b) {
        val sides = pick(14, 11, 8, 6)
        solid {
            val body = when (variant) {
                0 -> floatArrayOf(0f, 0.72f, 0.1f, 0.78f, 0.13f, 0.76f, 0.1f, 0.68f, 0.24f, 0.56f, 0.27f, 0.4f, 0.19f, 0.14f, 0.16f, -0.04f, 0f, -0.05f)
                1 -> floatArrayOf(0f, 0.46f, 0.14f, 0.54f, 0.17f, 0.52f, 0.15f, 0.46f, 0.32f, 0.34f, 0.34f, 0.22f, 0.24f, 0.05f, 0.2f, -0.04f, 0f, -0.05f)
                else -> floatArrayOf(0f, 0.68f, 0.09f, 0.74f, 0.12f, 0.72f, 0.09f, 0.64f, 0.23f, 0.54f, 0.26f, 0.38f, 0.18f, 0.13f, 0.12f, 0f, 0f, -0.02f)
            }
            fun tint(n: Int, s: Int) = when {
                n == 0 -> color(0x2b2522)
                variant == 0 -> color(if (n == 3 || n == 6) 0x2a559a else if (n in 4..5 && (s + n) % 2 == 0) 0x5f8fcc else 0xf2ecdc)
                variant == 1 -> color(if (n < 4) 0x5f9a80 else 0x8fc0a0)
                else -> color(if (n == 4) 0xd9a14e else 0x9a5432)
            }
            if (variant < 2) turned(0f, 0f, sides, body, ::tint)
            // Lying on its side along x, a little sunk in.
            else lathe(body.size / 2, sides, ::tint) { n, a -> floatArrayOf(body[n * 2 + 1] - 0.36f, 0.25f - sin(a) * body[n * 2], cos(a) * body[n * 2]) }
        }
    }
}
