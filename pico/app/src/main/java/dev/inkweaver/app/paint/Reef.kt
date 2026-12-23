package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.Underwater.mixed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Larger things of the seabed: stone arch, giant clam, tube sponges, and columns of a sunken hall. */
internal object Reef {
    private const val TURN = 2 * PI.toFloat()

    /** A gate of worn stone, with a second smaller foot, grown over with warm corals. */
    fun arch(b: ItemBuilder) = with(b) {
        solid(Pigment.Gradient(0x4c7480, 0xd0a184, 2.3f), dark = 0.05f) {
            val first = vertexCount
            tube(floatArrayOf(-1.55f, -0.3f, 0f, -1.42f, 0.8f, 0.1f, -0.85f, 1.85f, 0f, 0.1f, 2.15f, -0.08f, 1.0f, 1.7f, 0f, 1.35f, 0.7f, 0.08f, 1.5f, -0.3f, 0f), pick(26, 17, 10, 7), pick(12, 9, 7, 5)) { t -> 0.44f + 0.12f * sin(t * 15) - 0.13f * sin(t * PI.toFloat()) }
            tube(floatArrayOf(-1f, -0.3f, 0.35f, -0.8f, 0.5f, 0.4f, -1f, 1.1f, 0.25f, -1.1f, 1.6f, 0.05f), pick(10, 7, 4, 3), pick(9, 7, 5, 4)) { 0.27f - 0.08f * it }
            roughen(first, 2.6f, 0.26f)
        }
        solid(dark = -0.1f, line = 0f) {
            val d = Dice(8101)
            // Cushions of coral along the crown.
            for (i in 0 until pick(18, 13, 8, 4)) {
                val a = PI.toFloat() * (0.12f + 0.76f * i / pick(17, 12, 7, 3)); val r = d.range(0.09f, 0.19f) * pick(1f, 1.1f, 1.3f, 1.6f)
                val tint = intArrayOf(0xd8604a, 0xe9a24c, 0xe58aa0, 0x8f6cb4)[i % 4]
                ball(-cos(a) * 1.76f, 0.35f + sin(a) * 2.2f, d.range(-0.25f, 0.28f), r, r * 0.8f, r, pick(4, 3, 3, 2), pick(7, 6, 5, 4)) { up -> mixed(tint, 0xfff0dc, 0.1f + 0.4f * up.coerceAtLeast(0f)) }
            }
        }
    }

    /** Two waved lips with an azure mantle between them. */
    fun clam(b: ItemBuilder) = with(b) {
        val waves = 5; val sides = pick(40, 30, 20, 10)
        //            heart         mantle                lip    outside
        val ring = floatArrayOf(0f, 0.35f, 0.72f, 0.93f, 1f, 0.86f, 0.55f, 0f)
        val high = floatArrayOf(0.2f, 0.26f, 0.4f, 0.4f, 0.47f, 0.3f, 0.05f, -0.06f)
        solid(line = 0.9f) {
            lathe(ring.size, sides, { n, s ->
                when (n) {
                    0 -> color(0x163a78); 1 -> color(0x2560b0); 2 -> mixed(0x2f86cc, 0x7fe0d8, if (s % 2 == 0) 0.9f else 0.1f)
                    3 -> color(0x2a4f8c); 4 -> color(0xfdf3e0); else -> mixed(0xc9ab8c, 0x8c6a5c, if (s % 4 < 2) 0f else 0.6f)
                }
            }) { n, a ->
                val fold = cos(a * waves * 2) * ring[n].pow(2)
                // Both lips stand high in the middle and meet at the hinge.
                val lip = 0.55f + 0.45f * abs(sin(a))
                val r = ring[n] * (1 + 0.07f * fold)
                floatArrayOf(cos(a) * 0.72f * r, high[n] * (if (n < 6) lip else 1f) + (if (n in 2..5) 0.055f * fold else 0f), -sin(a) * (0.42f + 0.06f * fold) * r)
            }
        }
    }

    /** Open tubes in a bunch: violet, ochre and rose. */
    fun sponge(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(8201L + variant * 29)
        val deep = intArrayOf(0x5a3f94, 0xb8742c, 0xb04a66)[variant]; val pale = intArrayOf(0xc9b0ea, 0xffdf94, 0xffc8cc)[variant]
        solid(dark = -0.1f, line = 0.6f) {
            for (i in 0 until pick(6, 5, 4, 3)) {
                val a = i * 2.4f; val r = if (i == 0) 0f else d.range(0.16f, 0.27f); val h = (if (i == 0) 0.88f else d.range(0.4f, 0.74f)); val w = d.range(0.075f, 0.105f); val lean = 0.16f * h
                val ring = floatArrayOf(0f, 0.6f, 0.78f, 1.08f, 0.9f, 0.75f, 0f); val at = floatArrayOf(0.72f, 0.75f, 0.99f, 1f, 0.86f, 0.0f, -0.05f)
                lathe(ring.size, pick(10, 8, 6, 5), { n, _ -> mixed(deep, pale, floatArrayOf(-0.4f, 0f, 0.7f, 1f, 0.55f, 0f, 0f)[n].coerceAtLeast(0f)) }) { n, q ->
                    floatArrayOf(cos(a) * (r + lean * at[n]) + cos(q) * w * ring[n], at[n] * h, sin(a) * (r + lean * at[n]) - sin(q) * w * ring[n])
                }
            }
        }
    }

    /** Fluted columns: one still stands, one is broken off, one has fallen. */
    fun column(b: ItemBuilder, variant: Int) = with(b) {
        val sides = pick(24, 16, 12, 8)
        val high = floatArrayOf(2.1f, 0.95f, 1.7f)[variant]
        fun flute(s: Int) = if (level < 2 && s % 2 == 1) 0.91f else 1f
        solid(Pigment.Gradient(0x6f9a94, 0xe6dcc0, if (variant == 2) 0.7f else high)) {
            // Break, shaft with its flutes, moulding and foot.
            val r = floatArrayOf(0f, 0.2f, 0.24f, 0.27f, 0.36f, 0.38f, 0f); val y = floatArrayOf(1f, 1f, 0.93f, 0.16f / high, 0.13f / high, 0f, -0.05f)
            lathe(r.size, sides, { _, _ -> }) { n, a ->
                val s = (a / TURN * sides + 0.5f).toInt()
                val q = r[n] * if (n in 1..3) flute(s) else 1f
                val along = y[n] * high + if (n in 0..1) 0.1f * sin(a * 2 + variant) * (r[n] / 0.2f) else 0f
                if (variant < 2) floatArrayOf(cos(a) * q, along, -sin(a) * q)
                else floatArrayOf(along - high / 2, 0.24f - sin(a) * q, cos(a) * q)
            }
        }
        // Weed and small corals have settled on it.
        solid(dark = -0.1f, line = 0f) {
            for (i in 0 until pick(7, 5, 3, 2)) {
                val a = i * 2.4f; val u = 0.15f + 0.11f * i; val r = 0.07f + 0.02f * (i % 3)
                val tint = intArrayOf(0x5fa66a, 0xe07a5a, 0xe9b45c)[i % 3]
                if (variant < 2) ball(cos(a) * 0.25f, u * high, sin(a) * 0.25f, r, r, r, pick(3, 3, 2, 2), 5) { up -> mixed(tint, 0xffffff, 0.25f * up.coerceAtLeast(0f)) }
                else ball((u - 0.5f) * high, 0.45f, sin(a) * 0.1f, r, r * 0.8f, r, pick(3, 3, 2, 2), 5) { up -> mixed(tint, 0xffffff, 0.25f * up.coerceAtLeast(0f)) }
            }
        }
    }
}
