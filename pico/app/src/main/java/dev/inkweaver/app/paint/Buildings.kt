package dev.inkweaver.app.paint

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Pavilion, house, pagoda, bridge, boat and lantern: cinnabar timber, pale plaster and azurite tiles. */
internal object Buildings {
    private const val TURN = 2 * PI.toFloat()

    fun pavilion(b: ItemBuilder) = with(b) {
        solid {
            color(STONE); column(0f, -0.1f, 0.16f, 0f, 1.95f, 1.95f, pick(6, 6, 6, 6))
            color(PLASTER); column(0f, 0.16f, 0.32f, 0f, 1.72f, 1.72f, 6)
        }
        solid(line = 0.8f) {
            color(TIMBER)
            for (i in 0 until 6) {
                val a = i * TURN / 6
                column(cos(a) * 1.38f, 0.3f, 2.5f, -sin(a) * 1.38f, 0.085f, 0.075f, pick(8, 6, 4, 3))
            }
        }
        if (level < 3) solid(line = if (level < 2) 0.6f else 0f) {
            for (i in 0 until 6) {
                val a = (i + 0.5f) * TURN / 6
                val r = 1.38f * cos(TURN / 12)
                val x = cos(a) * r; val z = -sin(a) * r
                val yaw = a + TURN / 4
                color(TIMBER, 0.85f); box(x, 2.32f, z, 0.69f, 0.09f, 0.045f, yaw)
                if (level < 2) { color(GOLD); box(x, 2.17f, z, 0.62f, 0.02f, 0.025f, yaw) }
                // The side toward the viewer stays open.
                if (i != 4) {
                    color(TIMBER); box(x, 0.78f, z, 0.66f, 0.035f, 0.04f, yaw)
                    if (level < 2) {
                        color(TIMBER, 0.9f); box(x, 0.52f, z, 0.66f, 0.025f, 0.03f, yaw)
                        for (k in -2..2) box(x + cos(yaw) * k * 0.26f, 0.55f, z - sin(yaw) * k * 0.26f, 0.018f, 0.23f, 0.018f, yaw)
                    }
                }
            }
        }
        solid(dark = 0.05f) { roof(2.42f, 2.24f, 1.3f, 6, pick(6, 4, 2, 2), pick(6, 4, 3, 2)) }
        ribs(2.42f, 2.24f, 1.3f, 6)
        finial(3.72f, 0.15f)
    }

    /** Round ridge tiles on the corners of a roof. */
    private fun ItemBuilder.ribs(y: Float, r: Float, h: Float, corners: Int, lift: Float = 0.45f) {
        if (level > 1) return
        solid(dark = 0.05f, line = 0.7f) {
            color(0x5b8ba0)
            for (i in 0 until corners) {
                val a = i * TURN / corners
                val path = FloatArray(5 * 3) {
                    val u = 0.06f + (it / 3) * 0.24f
                    val q = r * u.pow(1.2f)
                    when (it % 3) {
                        0 -> cos(a) * q
                        1 -> y + h * (1 - u.pow(0.62f)) + u.pow(3) * h * lift + 0.02f
                        else -> -sin(a) * q
                    }
                }
                tube(path, pick(8, 5), 4) { 0.045f + 0.012f * it }
            }
        }
    }

    private fun ItemBuilder.finial(y: Float, r: Float) = solid(line = 0.8f) {
        color(GOLD); column(0f, y - 0.12f, y + 0.04f, 0f, r * 1.1f, r * 0.6f, pick(8, 6, 4, 3))
        color(0xd2492f); ball(0f, y + r, 0f, r, r * 1.05f, r, pick(7, 5, 3, 2), pick(10, 7, 5, 4))
    }

    fun house(b: ItemBuilder) = with(b) {
        solid {
            color(STONE); box(0f, 0.05f, 0f, 1.78f, 0.15f, 1.28f)
            color(PLASTER); box(0f, 1.15f, 0f, 1.5f, 0.97f, 1f)
        }
        solid(line = 0.7f) {
            color(TIMBER)
            for (x in floatArrayOf(-1.5f, -0.5f, 0.5f, 1.5f)) for (z in floatArrayOf(-1f, 1f)) box(x, 1.15f, z, 0.06f, 0.98f, 0.06f)
            color(TIMBER, 0.85f)
            for (z in floatArrayOf(-1.02f, 1.02f)) box(0f, 2f, z, 1.56f, 0.08f, 0.06f)
        }
        solid(line = if (level < 2) 0.5f else 0f) {
            // Door leaves and lattice windows, on both long sides.
            for (z in floatArrayOf(-1f, 1f)) {
                color(0x9c3524); box(-0.2f, 0.95f, z * 1.02f, 0.18f, 0.74f, 0.03f); box(0.2f, 0.95f, z * 1.02f, 0.18f, 0.74f, 0.03f)
                for (x in floatArrayOf(-1f, 1f)) {
                    color(0xf6cf83); box(x, 1.2f, z * 1.005f, 0.34f, 0.36f, 0.02f)
                    if (level < 2) {
                        color(0x9c3524)
                        for (k in -1..1) {
                            box(x + k * 0.17f, 1.2f, z * 1.03f, 0.014f, 0.36f, 0.014f)
                            box(x, 1.2f + k * 0.18f, z * 1.03f, 0.34f, 0.014f, 0.014f)
                        }
                    }
                }
            }
        }
        // A square roof turned by 45 degrees and stretched along a ridge.
        val stretch = 1.02f; val deep = 0.94f; val ridge = 0.95f; val r = 2.2f
        solid(dark = 0.05f) {
            roof(2.05f, r, 1.2f, 4, pick(8, 6, 4, 2), pick(6, 4, 3, 2), TURN / 8, stretch, deep, ridge, 0.36f)
        }
        if (level < 3) solid(dark = 0.05f, line = 0.8f) {
            color(0x5b8ba0)
            tube(floatArrayOf(-1.2f, 3.48f, 0f, -0.9f, 3.28f, 0f, 0f, 3.23f, 0f, 0.9f, 3.28f, 0f, 1.2f, 3.48f, 0f), pick(12, 8, 5), pick(6, 5, 4)) { 0.075f }
        }
    }

    fun pagoda(b: ItemBuilder) = with(b) {
        solid { color(STONE); column(0f, -0.1f, 0.2f, 0f, 1.45f, 1.4f, 6) }
        var y = 0.2f
        for (i in 0 until 5) {
            val s = 1 - 0.135f * i
            solid {
                color(PLASTER); column(0f, y, y + 1.0f, 0f, 0.95f * s, 0.92f * s, 6)
            }
            solid(line = if (level < 2) 0.6f else 0f) {
                for (k in 0 until 6) {
                    val a = k * TURN / 6
                    color(TIMBER); column(cos(a) * 0.96f * s, y, y + 1.02f, -sin(a) * 0.96f * s, 0.055f, 0.055f, pick(5, 4, 3, 3))
                    if (level < 2) {
                        val f = a + TURN / 12
                        val r = 0.95f * s * cos(TURN / 12)
                        color(if (k % 2 == 0) 0x9c3524 else 0xf0c070)
                        box(cos(f) * r, y + 0.45f, -sin(f) * r, 0.15f * s, 0.3f * s, 0.025f, f + TURN / 4)
                        color(TIMBER); box(cos(f) * r * 1.09f, y + 0.17f, -sin(f) * r * 1.09f, 0.5f * s, 0.022f, 0.022f, f + TURN / 4)
                    }
                }
            }
            solid(dark = 0.05f) { roof(y + 0.95f, 1.7f * s, 0.6f * s, 6, pick(4, 2, 2, 1), pick(4, 3, 2, 1), lift = 0.6f) }
            y += 1.36f - 0.06f * i
        }
        solid(line = 0.8f) {
            color(GOLD)
            column(0f, y - 0.35f, y + 0.95f, 0f, 0.06f, 0.025f, pick(6, 5, 4, 3))
            if (level < 3) for (k in 0 until 3) ball(0f, y + 0.12f + k * 0.24f, 0f, 0.17f - k * 0.035f, 0.05f, 0.17f - k * 0.035f, 4, pick(8, 6, 5))
        }
    }

    fun bridge(b: ItemBuilder) = with(b) {
        fun arch(u: Float) = 1.05f * (1 - u * u)
        val planks = pick(19, 13, 9, 6)
        solid {
            for (i in 0 until planks) {
                val u = i * 2f / (planks - 1) - 1
                color(TIMBER, if (i % 2 == 0) 0.92f else 1.04f)
                val slope = kotlin.math.atan(-2.1f * u / 2.3f)
                box(u * 2.18f, arch(u) + 0.02f, 0f, 2.18f / (planks - 1) * 1.02f / cos(slope), 0.055f, 0.6f, 0f, slope)
            }
        }
        solid(line = 0.8f) {
            for (z in floatArrayOf(-0.6f, 0.6f)) {
                val posts = pick(9, 7, 5, 3)
                for (i in 0 until posts) {
                    val u = i * 2f / (posts - 1) - 1
                    color(TIMBER, 0.95f); box(u * 2.18f, arch(u) + 0.36f, z, 0.032f, 0.4f, 0.032f)
                    if (level < 2) { color(GOLD); dot(u * 2.18f, arch(u) + 0.8f, z, 0.05f) }
                }
                color(TIMBER)
                fun rail(h: Float, r: Float) = tube(FloatArray(21) { val u = (it / 3) / 3f - 1; when (it % 3) { 0 -> u * 2.18f; 1 -> arch(u) + h; else -> z } }, pick(16, 10, 6, 4), pick(5, 4, 3, 3)) { r }
                rail(0.68f, 0.042f)
                if (level < 3) rail(0.36f, 0.026f)
            }
        }
    }

    fun boat(b: ItemBuilder) = with(b) {
        val n = pick(18, 12, 8, 5)
        val m = pick(7, 6, 5, 4)
        fun hull(u: Float, a: Float, inset: Float): FloatArray {
            val w = (0.44f - inset) * sqrt((1 - kotlin.math.abs(u).pow(2.4f)).coerceAtLeast(0.02f))
            val rim = 0.16f + 0.42f * u * u
            return floatArrayOf(u * (1.62f - inset), rim - sin(a) * (0.27f - inset * 0.7f), cos(a) * w)
        }
        solid(dark = 0.1f) {
            // Outer skin, inner skin and the rim between them make a closed shell.
            val base = vertexCount
            for (side in 0..1) for (i in 0..n) for (j in 0..m) {
                color(if (side == 0) 0x7a4c33 else 0xa87b52)
                hull(i * 2f / n - 1, PI.toFloat() * j / m, side * 0.06f).let { vertex(it[0], it[1], it[2]) }
            }
            val row = m + 1
            val inner = (n + 1) * row
            for (j in 0 until m) {
                val bow = base + j; val stern = base + n * row + j
                triangle(bow, bow + inner, bow + inner + 1); triangle(bow, bow + inner + 1, bow + 1)
                triangle(stern, stern + inner + 1, stern + inner); triangle(stern, stern + 1, stern + inner + 1)
            }
            for (i in 0 until n) {
                for (j in 0 until m) {
                    val a = base + i * row + j; val c = a + row
                    triangle(a, a + 1, c + 1); triangle(a, c + 1, c)
                    triangle(a + inner, c + inner + 1, a + inner + 1); triangle(a + inner, c + inner, c + inner + 1)
                }
                val a = base + i * row; val c = a + row
                triangle(a, c, c + inner); triangle(a, c + inner, a + inner)
                val e = a + m; val f = c + m
                triangle(e, f + inner, f); triangle(e, e + inner, f + inner)
            }
        }
        // Woven canopy: an arch with an inside, striped along its length.
        solid(line = 0.8f) {
            val arcs = pick(10, 7, 5, 4)
            val hoops = pick(6, 4, 3, 2)
            for (i in 0 until hoops) {
                val x0 = -0.55f + 1.1f * i / hoops; val x1 = -0.55f + 1.1f * (i + 1) / hoops
                for (s in 0..1) {
                    val r = 0.4f - s * 0.03f
                    val first = vertexCount
                    color(if (s == 1) 0x7d5b3a else if (i % 2 == 0) 0x3f6f86 else 0x5589a0)
                    for (k in 0..arcs) {
                        val a = PI.toFloat() * k / arcs
                        vertex(x0, 0.18f + sin(a) * r * 1.15f, cos(a) * r); vertex(x1, 0.18f + sin(a) * r * 1.15f, cos(a) * r)
                    }
                    for (k in 0 until arcs) {
                        val a = first + k * 2
                        if (s == 0) { triangle(a, a + 1, a + 3); triangle(a, a + 3, a + 2) } else { triangle(a, a + 3, a + 1); triangle(a, a + 2, a + 3) }
                    }
                }
            }
        }
        if (level < 3) solid(dark = 0.1f, line = 0.5f) {
            color(0x8a5a3a)
            tube(floatArrayOf(-0.95f, 1.0f, 0.12f, -1.2f, 0.42f, 0.32f, -1.42f, -0.1f, 0.5f), pick(6, 4, 3), pick(5, 4, 3)) { 0.02f + 0.02f * it }
        }
    }

    /** Glows, so it keeps its own colours and takes no shadow. Ribbed silk body with a gently swaying tassel. */
    fun lantern(b: ItemBuilder) = with(b) {
        val rings = pick(7, 5, 4, 3); val sides = pick(12, 10, 8, 6)
        solid(dark = -0.1f, shade = 0f, line = 0f) {
            // Subtle melon-ribbed silk lantern shell with warm candle heart fading to deep lacquer-red poles.
            lathe(
                rings + 1,
                sides,
                { n, s ->
                    val up = cos(PI.toFloat() * n / rings)
                    val warm = (1f - up * up).let { it * it }
                    val rib = if (s % 2 == 0) 0.94f else 1.0f
                    color(
                        Painter.mix(0.76f, 1.0f, warm) * rib,
                        Painter.mix(0.20f, 0.76f, warm) * rib,
                        Painter.mix(0.08f, 0.36f, warm) * rib,
                    )
                },
            ) { n, a ->
                val phi = PI.toFloat() * n / rings
                val sinP = sin(phi); val cosP = cos(phi)
                val flute = 1f + 0.045f * kotlin.math.abs(sin(a * (sides / 2)))
                val r = 0.21f * sinP * flute
                floatArrayOf(cos(a) * r, cosP * 0.255f, -sin(a) * r)
            }
            // Flared lacquer wooden crown and base collar.
            val capSides = pick(8, 6, 5, 4)
            color(0x7c2418)
            column(0f, 0.232f, 0.282f, 0f, 0.095f, 0.072f, capSides)
            column(0f, -0.282f, -0.232f, 0f, 0.076f, 0.095f, capSides)
            // Gently S-curved flowing silk tassel (replaces straight cone).
            tube(
                floatArrayOf(0f, -0.278f, 0f, 0.018f, -0.355f, 0.010f, -0.014f, -0.435f, -0.008f, 0.006f, -0.515f, 0.004f),
                pick(3, 2, 2, 1),
                pick(4, 4, 3, 3),
            ) { t ->
                color(if (t < 0.28f) 0xc43a24 else 0xdfa948)
                0.014f + 0.016f * sin(t * PI.toFloat() * 0.85f)
            }
        }
    }
}
