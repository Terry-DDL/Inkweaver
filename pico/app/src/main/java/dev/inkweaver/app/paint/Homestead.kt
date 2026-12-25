package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.StandingBrush.STONE_BASE
import dev.inkweaver.app.paint.StandingBrush.STONE_TOP
import dev.inkweaver.app.paint.StandingBrush.WOOD_CEDAR
import dev.inkweaver.app.paint.StandingBrush.WOOD_OCHRE
import dev.inkweaver.app.paint.StandingBrush.WOOD_WALNUT
import dev.inkweaver.app.paint.StandingBrush.eaveShadedBox
import dev.inkweaver.app.paint.StandingBrush.shadedBox
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** What fishers and woodcutters leave about: thatched hut, woodpile, nets, driftwood, landing stage and stilts. */
internal object Homestead {
    private const val TURN = 2 * PI.toFloat()
    private const val PLANK = 0x9a7650
    private const val STRAW = 0xd2ac60

    /** A small house of clay and aged timber under a gently curved thick straw roof. The door is on the side of +z. */
    fun hut(b: ItemBuilder) = with(b) {
        solid {
            // Grounded stone skirt (clean on stilts; extends onto slopes in Placer).
            shadedBox(0f, 0.03f, 0f, 1.12f, 0.11f, 0.92f, STONE_BASE, STONE_TOP)
            // Clay walls cleanly lit below and dropping into crisp shadow right under the overhanging thatch eaves.
            eaveShadedBox(0f, 0.12f, 1.44f, 0f, 0.98f, 0.78f, 0xebdcc0, 0x625544, shadowStart = 0.58f, footHex = 0xcbbca0)
        }
        solid(line = if (level < 2) 0.7f else 0f) {
            for (x in floatArrayOf(-0.98f, 0.98f)) for (z in floatArrayOf(-0.78f, 0.78f)) {
                shadedBox(x, 0.8f, z, 0.055f, 0.7f, 0.055f, WOOD_CEDAR, 0x352016)
            }
            shadedBox(0f, 1.42f, 0.79f, 1.02f, 0.05f, 0.05f, WOOD_WALNUT, 0x2e1c13)
            shadedBox(-0.3f, 0.68f, 0.79f, 0.27f, 0.54f, 0.025f, WOOD_CEDAR, WOOD_WALNUT)
            shadedBox(0.46f, 0.88f, 0.79f, 0.25f, 0.22f, 0.02f, 0xf6d388, 0xa87e42)
            if (level < 2) {
                color(WOOD_WALNUT)
                for (k in -1..1) { box(0.46f + k * 0.13f, 0.88f, 0.81f, 0.012f, 0.22f, 0.012f); box(0.46f, 0.88f + k * 0.12f, 0.81f, 0.25f, 0.012f, 0.012f) }
                color(WOOD_OCHRE); box(0.46f, 0.65f, 0.81f, 0.27f, 0.016f, 0.022f)
            }
        }
        // Two thick concave-curved slopes of straw in brush-varied courses, with dark eave shadow beneath.
        val courses = pick(5, 4, 3, 2); val across = pick(12, 9, 6, 3)
        solid(dark = 0.05f) {
            for (side in floatArrayOf(1f, -1f)) {
                for (n in 0 until courses) {
                    val u0 = n.toFloat() / courses; val u1 = (n + 1f) / courses
                    fun row(u: Float, lift: Float, tint: Int, gain: Float): Int {
                        val first = vertexCount
                        for (i in 0..across) {
                            val x = -1.38f + 2.76f * i / across
                            val brush = 0.78f + 0.38f * Noise.value(i * 2.1f, u * 12f, side)
                            val eaveTurn = 0.11f * (x / 1.38f).pow(2) * u.pow(2.4f)
                            color(tint, gain * brush)
                            vertex(x * side, 2.34f - 1.02f * u.pow(0.76f) + lift + eaveTurn, side * (1.24f * u))
                        }
                        return first
                    }
                    val top = row(u0, 0.03f, 0x876a36, 0.78f); val low = row(u1, 0.075f, STRAW, 1.14f); val edge = row(u1, -0.045f, 0x543e1f, 0.84f)
                    for (i in 0 until across) {
                        triangle(top + i, low + i, low + i + 1); triangle(top + i, low + i + 1, top + i + 1)
                        triangle(low + i, edge + i, edge + i + 1); triangle(low + i, edge + i + 1, low + i + 1)
                    }
                }
                // Deep shaded underside beneath the overhanging thatch eaves.
                color(0x281b11)
                val a = vertex(-1.38f * side, 2.31f, 0f); val c = vertex(1.38f * side, 2.31f, 0f); val e = vertex(-1.38f * side, 1.34f, side * 1.24f); val f = vertex(1.38f * side, 1.34f, side * 1.24f)
                triangle(a, f, e); triangle(a, c, f)
            }
            // The clay triangles under the ridge, shaded under the overhanging thatch.
            color(0x7c6e58)
            for (side in floatArrayOf(1f, -1f)) { val a = vertex(side * 0.97f, 1.4f, side * 0.78f); val c = vertex(side * 0.97f, 1.4f, -side * 0.78f); val t = vertex(side * 0.97f, 2.22f, 0f); triangle(a, c, t) }
        }
        solid(dark = 0.1f, line = 0.7f) { color(0x8a6732); tube(floatArrayOf(-1.42f, 2.46f, 0f, 0f, 2.36f, 0f, 1.42f, 2.46f, 0f), pick(6, 4, 3, 2), pick(6, 5, 4, 4)) { 0.1f } }
    }

    fun woodpile(b: ItemBuilder) = with(b) {
        val d = Dice(6203); val sides = pick(8, 7, 6, 5)
        solid(line = if (level < 2) 0.7f else 0f) {
            for ((row, count) in listOf(5, 4, 3).withIndex()) for (i in 0 until count) {
                if (level == 3 && (i + row) % 2 == 1) continue
                val r = d.range(0.105f, 0.125f); val x = (i - (count - 1) / 2f) * 0.245f; val y = 0.1f + row * 0.205f; val half = d.range(0.36f, 0.42f)
                // Logs lie along z with pale cut ends.
                lathe(4, sides, { n, _ -> color(if (n == 0 || n == 3) 0xe6c48a else if (n == 1) 0x9a7048 else 0x7a5236) }) { n, a ->
                    val q = if (n == 0 || n == 3) 0f else r
                    floatArrayOf(x + cos(a) * q, y + sin(a) * q, if (n < 2) half else -half)
                }
            }
        }
    }

    /** Nets that dry on three poles. */
    fun net(b: ItemBuilder) = with(b) {
        val poles = floatArrayOf(-1.15f, 0.02f, 1.12f); val deep = floatArrayOf(0.1f, -0.12f, 0.08f)
        solid(line = if (level < 2) 0.7f else 0f) {
            color(0x7d5a3c)
            for (i in 0..2) tube(floatArrayOf(poles[i], -0.15f, deep[i], poles[i] + 0.03f, 0.8f, deep[i], poles[i] - 0.02f, 1.6f + 0.1f * i, deep[i]), pick(4, 3, 2, 1), pick(6, 5, 4, 3)) { 0.034f - 0.01f * it }
        }
        val cord = Painter.rgb(0x5a4a3c); val pale = Painter.rgb(0xcdb68c); val mesh = FoliageBuilder()
        fun at(u: Float, v: Float): FloatArray {
            val s = u * 2; val i = if (s < 1) 0 else 1; val f = s - i
            val sag = 0.26f * 4 * f * (1 - f)
            return floatArrayOf(poles[i] + (poles[i + 1] - poles[i]) * f, (1.52f + 0.08f * s - sag) * (1 - v) + (0.34f + 0.2f * sin(u * 9)) * v, deep[i] + (deep[i + 1] - deep[i]) * f + 0.16f * sin(v * 3 + u * 4) * v)
        }
        fun string(p: FloatArray, q: FloatArray, w: Float) {
            val l = mesh.vertex(p[0], p[1] - w, p[2], cord, 0.8f); val m = mesh.vertex(p[0], p[1] + w, p[2], pale, 0.5f); val n = mesh.vertex(q[0], q[1], q[2], cord, 0.75f)
            mesh.triangle(l, m, n)
        }
        val wide = pick(16, 11, 7, 4); val high = pick(6, 4, 3, 2)
        // Knotted diamonds: every string runs down to the left or to the right.
        for (i in 0 until wide) for (j in 0 until high) for (s in 0..1) string(at((i + s) / wide.toFloat(), j / high.toFloat()), at((i + 1 - s) / wide.toFloat(), (j + 1f) / high), 0.006f)
        for (i in 0 until wide) string(at(i / wide.toFloat(), 0f), at((i + 1f) / wide, 0f), 0.012f)
        foliage(mesh)
        if (level < 3) solid(line = 0f) { for (i in 0 until pick(8, 6, 4)) at((i + 0.5f) / pick(8, 6, 4), 1f).let { p -> color(if (i % 2 == 0) 0xd0492f else 0xe8c070); dot(p[0], p[1], p[2], 0.045f) } }
    }

    /** A bleached trunk with the stumps of its branches. */
    fun driftwood(b: ItemBuilder) = with(b) {
        solid(dark = 0.05f) {
            color(0xb9a78c)
            tube(floatArrayOf(-1.15f, 0.06f, 0.1f, -0.5f, 0.2f, -0.05f, 0.2f, 0.16f, 0.1f, 0.8f, 0.3f, 0f, 1.12f, 0.52f, -0.1f), pick(14, 9, 6, 3), pick(9, 7, 5, 4)) { (0.15f - 0.09f * it) * (1 + 0.18f * sin(it * 21)) }
            color(0x9c8768)
            if (level < 3) for (k in floatArrayOf(-0.35f, 0.3f)) tube(floatArrayOf(k, 0.2f, 0f, k + 0.12f, 0.46f, 0.22f * -k * 2, k + 0.34f, 0.7f, 0.5f * -k), pick(5, 4, 2), pick(6, 5, 4)) { 0.055f * (1 - 0.7f * it) }
        }
    }

    /** Planks on posts that lead out along z. */
    fun jetty(b: ItemBuilder) = with(b) {
        val planks = pick(15, 11, 8, 5)
        solid(line = if (level < 2) 0.8f else 0.6f) {
            for (i in 0 until planks) { color(PLANK, if (i % 2 == 0) 0.88f else 1.08f); box(0.02f * sin(i * 2.3f), 0.44f, -1.75f + 3.5f * (i + 0.5f) / planks, 0.62f, 0.03f, 1.75f / planks * 0.94f) }
        }
        solid(line = 0.8f) {
            color(0x6f4d35)
            for (x in floatArrayOf(-0.6f, 0.6f)) for (k in 0 until pick(4, 4, 3, 2)) { val z = -1.65f + 3.3f * k / (pick(4, 4, 3, 2) - 1); column(x, -0.4f, if (k == 0) 0.98f else 0.66f, z, 0.065f, 0.055f, pick(8, 6, 5, 4)) }
        }
        if (level < 2) solid(line = 0f) { color(0xd8b878); for (x in floatArrayOf(-0.6f, 0.6f)) for (y in 0..2) column(x, 0.8f + y * 0.035f, 0.83f + y * 0.035f, -1.65f, 0.078f, 0.078f, 7) }
    }

    /** What carries a pavilion above the water. Its deck is at [DECK]. */
    fun stilts(b: ItemBuilder) = with(b) {
        solid { color(PLANK); column(0f, DECK - 0.1f, DECK, 0f, 1.98f, 1.98f, 6) }
        solid(line = 0.8f) {
            color(0x7a4f33)
            for (i in 0 until 6) { val a = i * TURN / 6; column(cos(a) * 1.7f, -0.4f, DECK - 0.08f, -sin(a) * 1.7f, 0.1f, 0.09f, pick(8, 6, 5, 4)) }
        }
    }

    const val DECK = 0.6f
}
