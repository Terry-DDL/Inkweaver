package dev.inkweaver.app.paint

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Pine, plum, willow, bamboo, reed and lotus. Variants are fixed shapes, so each one can be checked by eye. */
internal object Trees {
    private val NEEDLE_LOW = floatArrayOf(0.06f, 0.25f, 0.24f)
    private val NEEDLE_HIGH = floatArrayOf(0.17f, 0.49f, 0.37f)
    private val WILLOW_LOW = floatArrayOf(0.30f, 0.55f, 0.24f)
    private val WILLOW_HIGH = floatArrayOf(0.55f, 0.74f, 0.33f)
    private val LEAF_LOW = floatArrayOf(0.10f, 0.33f, 0.20f)
    private val LEAF_HIGH = floatArrayOf(0.30f, 0.56f, 0.31f)

    /** A trunk that wanders between fixed bends. Also returns points along it for the branches. */
    private class Trunk(val control: FloatArray, val radius: Float, val height: Float) {
        fun at(u: Float): FloatArray {
            val n = control.size / 3 - 1
            val f = (u * n).coerceIn(0f, n - 0.001f)
            val i = f.toInt()
            return FloatArray(3) { Painter.mix(control[i * 3 + it], control[i * 3 + 3 + it], f - i) }
        }

        fun thickness(u: Float) = radius * (1 - 0.8f * u) + radius * 0.75f * exp(-u * 16)
    }

    private fun trunk(d: Dice, height: Float, radius: Float, lean: Float, bend: Float): Trunk {
        val turn = d.range(0f, 6.28f)
        val control = FloatArray(7 * 3)
        val phase = d.range(0f, 6.28f)
        for (i in 0..6) {
            val u = i / 6f
            val out = lean * u + sin(u * 5.2f + phase) * bend * u
            val side = cos(u * 4.1f + phase) * bend * 0.6f * u
            control[i * 3] = cos(turn) * out - sin(turn) * side
            control[i * 3 + 1] = height * u - if (i == 0) 0.15f else 0f
            control[i * 3 + 2] = sin(turn) * out + cos(turn) * side
        }
        return Trunk(control, radius, height)
    }

    private fun ItemBuilder.wood(t: Trunk, branches: List<Pair<FloatArray, Float>>) {
        solid(dark = 0.12f) {
            color(BARK)
            tube(t.control, pick(14, 9, 6, 4), pick(8, 6, 5, 3)) { t.thickness(it) }
        }
        val kept = if (level == 3) emptyList() else branches
        solid(dark = 0.12f, line = if (level < 2) 0.6f else 0f) {
            color(BARK, 0.92f)
            for ((path, r) in kept) tube(path, pick(5, 3, 2), pick(5, 4, 3)) { r * (1 - 0.65f * it) }
        }
    }

    fun pine(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(701L + variant * 37)
        val t = trunk(d, 5.4f, 0.17f, floatArrayOf(0.5f, 1.1f, 0.2f)[variant], floatArrayOf(0.25f, 0.35f, 0.45f)[variant])
        val branches = ArrayList<Pair<FloatArray, Float>>()
        val count = 9
        var turn = d.range(0f, 6.28f)
        for (i in 0 until count) {
            // Branches stand in layers and shorten toward the top, which gives the flat pads of a painted pine.
            val u = 0.36f + 0.64f * i / (count - 1)
            turn += 2.4f + d.range(-0.5f, 0.5f)
            val long = (2.05f - 1.35f * u) * d.range(0.85f, 1.2f) + 0.45f
            val o = t.at(u)
            val e = floatArrayOf(o[0] + cos(turn) * long, o[1] + d.range(-0.05f, 0.22f), o[2] + sin(turn) * long)
            branches.add(floatArrayOf(o[0], o[1], o[2], (o[0] + e[0]) / 2, (o[1] + e[1]) / 2 - 0.16f, (o[2] + e[2]) / 2, e[0], e[1], e[2]) to 0.05f)
            for (l in 0 until 3) {
                val f = 0.42f + l * 0.27f
                val size = d.range(1.15f, 1.6f) * (1 - 0.18f * u)
                val yaw = d.range(0f, 3.14f)
                if (level == 3 && l == 0) continue
                for (cross in 0 until pick(3, 2, 2, 1)) {
                    val a = yaw + cross * PI.toFloat() / pick(3, 2, 2, 1)
                    val x = Painter.mix(o[0], e[0], f); val y = Painter.mix(o[1], e[1], f); val z = Painter.mix(o[2], e[2], f)
                    val h = size * 0.62f
                    sheet(PaintTexture.NEEDLES, floatArrayOf(x, y - h * 0.18f, z, x, y + h * 0.82f, z), cos(a), sin(a), size, NEEDLE_LOW, NEEDLE_HIGH)
                }
            }
        }
        wood(t, branches)
    }

    fun plum(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(911L + variant * 53)
        val t = trunk(d, 3.4f, 0.17f, floatArrayOf(0.9f, 0.3f, 1.2f)[variant], 0.42f)
        val branches = ArrayList<Pair<FloatArray, Float>>()
        val flowers = ArrayList<FloatArray>()
        for (i in 0 until 11) {
            val u = 0.32f + 0.68f * i / 10
            val o = t.at(u)
            val a = i * 2.4f + d.range(-0.5f, 0.5f)
            val long = d.range(0.8f, 1.5f) * (1.15f - 0.45f * u)
            val rise = d.range(0.35f, 1.05f)
            val e = floatArrayOf(o[0] + cos(a) * long, o[1] + rise, o[2] + sin(a) * long)
            // Angular twigs: out first, then sharply up.
            branches.add(floatArrayOf(o[0], o[1], o[2], o[0] + (e[0] - o[0]) * 0.55f, o[1] + rise * 0.18f, o[2] + (e[2] - o[2]) * 0.55f, e[0], e[1], e[2]) to 0.045f)
            for (l in 0 until 11) {
                val f = d.range(0.3f, 1.08f)
                val up = if (f < 0.55f) f / 0.55f * 0.18f else 0.18f + (f - 0.55f) / 0.45f * 0.82f
                flowers.add(
                    floatArrayOf(
                        o[0] + (e[0] - o[0]) * f + d.range(-0.16f, 0.16f), o[1] + rise * up + d.range(-0.14f, 0.18f),
                        o[2] + (e[2] - o[2]) * f + d.range(-0.16f, 0.16f), d.range(0.055f, 0.115f), d.next(),
                    ),
                )
            }
        }
        wood(t, branches)
        // Fewer but larger flowers far away keep the same amount of pink.
        val every = pick(1, 2, 3, 6)
        val grow = pick(1f, 1.3f, 1.55f, 2f)
        solid(dark = -0.2f, shade = 0.6f, line = 0f) {
            flowers.forEachIndexed { i, f ->
                if (i % every != 0) return@forEachIndexed
                color(if (f[4] < 0.28f) 0xf6c3bd else if (f[4] < 0.72f) 0xea7f86 else 0xc9405a)
                dot(f[0], f[1], f[2], f[3] * grow, level < 2)
            }
        }
    }

    fun willow(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(407L + variant * 71)
        val t = trunk(d, 4.1f, 0.21f, floatArrayOf(0.45f, 0.8f, 0.15f)[variant], 0.3f)
        val branches = ArrayList<Pair<FloatArray, Float>>()
        for (i in 0 until 8) {
            val o = t.at(0.66f + 0.34f * i / 7)
            val a = i * 2.4f + d.range(-0.3f, 0.3f)
            val long = d.range(1.0f, 1.65f)
            val top = d.range(0.35f, 0.75f)
            // Boughs arch up and over, and the leaves hang from them like curtains.
            val e = floatArrayOf(o[0] + cos(a) * long, o[1] + top * 0.45f, o[2] + sin(a) * long)
            branches.add(floatArrayOf(o[0], o[1], o[2], o[0] + cos(a) * long * 0.5f, o[1] + top, o[2] + sin(a) * long * 0.5f, e[0], e[1], e[2]) to 0.034f)
            for (l in 0 until pick(4, 3, 2, 2)) {
                val f = 0.34f + l * 0.24f
                val x = o[0] + cos(a) * long * f; val z = o[2] + sin(a) * long * f
                val y = o[1] + top * (1 - (f - 0.5f) * (f - 0.5f) * 2) + 0.12f
                val drop = d.range(1.9f, 2.9f).coerceAtMost(y - 0.35f)
                val face = a + PI.toFloat() / 2 + d.range(-0.8f, 0.8f)
                val out = 0.22f
                sheet(
                    PaintTexture.WILLOW,
                    floatArrayOf(
                        x + cos(a) * out, y - drop, z + sin(a) * out, x + cos(a) * out * 1.1f, y - drop * 0.45f, z + sin(a) * out * 1.1f,
                        x, y, z,
                    ),
                    cos(face), sin(face), d.range(1.0f, 1.5f), WILLOW_LOW, WILLOW_HIGH,
                )
            }
        }
        wood(t, branches)
    }

    fun bamboo(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(233L + variant * 29)
        val sides = pick(6, 5, 4, 3)
        class Culm(val x: Float, val z: Float, val h: Float, val lx: Float, val lz: Float, val r: Float, val tone: Float)
        val culms = List(7) { i ->
            val a = i * 2.4f + d.range(-0.4f, 0.4f)
            val r = 0.95f * sqrt((i + 0.5f) / 7)
            Culm(cos(a) * r, sin(a) * r, d.range(3.9f, 6.6f), d.range(-0.35f, 0.35f), d.range(-0.35f, 0.35f), d.range(0.045f, 0.065f), d.range(0.85f, 1.15f))
        }
        solid(line = if (level < 2) 0.7f else 0f) {
            for (c in culms) {
                val joints = pick(6, 5, 4, 1)
                for (s in 0 until joints) {
                    // Each length starts a little darker and leaves a thin gap, so the joints read as rings.
                    val u0 = s.toFloat() / joints; val u1 = (s + 0.965f) / joints
                    val low = vertexCount
                    for ((n, u) in floatArrayOf(u0, u1).withIndex()) {
                        color(0x5f8f4a, c.tone * if (n == 0) 0.72f else 1.08f)
                        for (k in 0 until sides) {
                            val a = 2 * PI.toFloat() * k / sides
                            val r = c.r * (1 - 0.35f * u)
                            vertex(c.x + c.lx * u * u + cos(a) * r, c.h * u - if (s == 0 && n == 0) 0.1f else 0f, c.z + c.lz * u * u - sin(a) * r)
                        }
                    }
                    for (k in 0 until sides) {
                        val n = (k + 1) % sides
                        triangle(low + k, low + n, low + sides + n); triangle(low + k, low + sides + n, low + sides + k)
                    }
                }
            }
        }
        for (c in culms) for (l in 0 until 5) {
            val u = 0.5f + 0.12f * l
            val a = d.range(0f, 6.28f)
            val size = d.range(0.75f, 1.1f)
            val tilt = d.range(0.2f, 0.5f)
            if (level == 3 && l % 2 == 1) continue
            for (cross in 0 until pick(2, 2, 1, 1)) {
                val f = a + cross * 1.4f
                val x = c.x + c.lx * u * u; val y = c.h * u; val z = c.z + c.lz * u * u
                // The leaf fans point down and outward.
                val ox = -sin(f) * tilt * size * 0.6f; val oz = cos(f) * tilt * size * 0.6f
                sheet(
                    PaintTexture.NEEDLES, floatArrayOf(x - ox * 0.2f, y + size * 0.1f, z - oz * 0.2f, x + ox, y - size * 0.5f, z + oz),
                    cos(f), sin(f), size, LEAF_LOW, LEAF_HIGH,
                )
            }
        }
    }

    fun reed(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(131L + variant * 19)
        solid(dark = 0.25f, line = 0f) {
            for (i in 0 until pick(5, 4, 3, 2)) {
                val a = i * 2.4f + d.range(-0.4f, 0.4f)
                val r = d.range(0.03f, 0.26f)
                val h = d.range(0.75f, 1.75f)
                val bend = d.range(0.05f, 0.42f)
                val x = cos(a) * r; val z = sin(a) * r
                color(if (i % 2 == 0) 0x6b5a34 else 0x5d6f3c)
                tube(
                    floatArrayOf(x, -0.12f, z, x + cos(a) * bend * 0.2f, h * 0.6f, z + sin(a) * bend * 0.2f, x + cos(a) * bend, h, z + sin(a) * bend),
                    pick(4, 3, 2, 1), 3,
                ) { 0.016f * (1 - 0.6f * it) }
                if (variant < 2 && level < 2 && i % 2 == variant) {
                    color(0x8a5230)
                    ball(x + cos(a) * bend, h + 0.05f, z + sin(a) * bend, 0.032f, 0.13f, 0.032f, 3, 4)
                }
            }
        }
    }

    fun lotus(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(577L + variant * 23)
        val sides = pick(14, 10, 8, 6)
        solid(line = 0f) {
            for (i in 0 until pick(4, 3, 3, 2)) {
                val a = i * 2.2f + d.range(-0.3f, 0.3f)
                val r = d.range(0.26f, 0.44f)
                val at = if (i == 0) 0.12f else d.range(0.42f, 0.66f)
                val y = 0.035f + i * 0.012f
                val cx = cos(a) * at; val cz = sin(a) * at
                val notch = d.range(0f, 6.28f)
                color(0x8fb86a)
                val middle = vertex(cx, y - 0.012f, cz)
                val rings = if (level < 2) floatArrayOf(0.62f, 1f) else floatArrayOf(1f)
                for ((n, ring) in rings.withIndex()) for (s in 0..sides) {
                    // A dark rim draws the edge, and veins alternate toward the middle.
                    color(if (n == rings.size - 1) 0x2c5f48 else if (s % 2 == 0) 0x5f9a63 else 0x4f8a5c)
                    val f = notch + 0.22f + (2 * PI.toFloat() - 0.44f) * s / sides
                    vertex(cx + cos(f) * r * ring, y + if (n == rings.size - 1) 0.02f else 0f, cz - sin(f) * r * ring)
                }
                for (s in 0 until sides) {
                    triangle(middle, middle + 1 + s, middle + 2 + s)
                    if (rings.size > 1) {
                        val o = middle + 1 + s; val e = o + sides + 1
                        triangle(o, e, e + 1); triangle(o, e + 1, o + 1)
                    }
                }
            }
        }
        if (variant == 2) return@with
        val h = if (variant == 0) 0.62f else 0.42f
        solid(line = 0f) {
            color(0x5c8a4a)
            tube(floatArrayOf(0f, -0.1f, 0f, 0.03f, h * 0.5f, 0.02f, 0f, h, 0f), pick(3, 2, 1, 1), 3) { 0.014f }
        }
        solid(dark = -0.15f, shade = 0.55f, line = 0f) {
            for (layer in 0 until pick(2, 2, 1, 1)) {
                val count = pick(8, 6, 6, 4)
                for (i in 0 until count) {
                    val a = 2 * PI.toFloat() * (i + layer * 0.5f) / count
                    petal(a, h, if (layer == 0) 0.21f else 0.13f, if (layer == 0) 0.13f else 0.22f)
                }
            }
            if (level < 2) { color(GOLD); dot(0f, h + 0.06f, 0f, 0.035f) }
        }
    }

    /** Cupped petal with an inner and an outer face: pale at the root and deep pink at the tip. */
    private fun dev.inkweaver.app.form.MeshBuffer.petal(a: Float, y: Float, out: Float, up: Float) {
        val sx = -sin(a) * 0.062f; val sz = cos(a) * 0.062f
        val cx = cos(a); val cz = sin(a)
        for (face in 0..1) {
            color(0xf7d9d2)
            val root = vertex(0f, y, 0f)
            color(0xf0a3a4)
            val m = max(out * 0.72f, 0.02f)
            val left = vertex(cx * m + sx, y + up * 0.5f, cz * m + sz)
            val right = vertex(cx * m - sx, y + up * 0.5f, cz * m - sz)
            color(0xd9526a)
            val tip = vertex(cx * out, y + up, cz * out)
            if (face == 0) { triangle(root, left, right); triangle(left, tip, right) }
            else { triangle(root, right, left); triangle(left, right, tip) }
        }
    }
}
