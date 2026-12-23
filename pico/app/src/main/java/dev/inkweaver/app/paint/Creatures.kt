package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer

/** Crane, butterfly, dragonfly and songbird, facing +z around their own origin. Wings are single sheets, seen from both sides. */
internal object Creatures {
    private const val WHITE = 0xf6f1e4
    private const val BLACK = 0x23262b

    fun crane(b: ItemBuilder) = with(b) {
        val sides = pick(6, 5, 4, 3)
        solid(dark = -0.1f, line = 0f) {
            color(WHITE)
            tube(floatArrayOf(0f, 0f, -0.3f, 0f, 0.01f, -0.05f, 0f, 0.03f, 0.2f), pick(5, 4, 3, 2), sides) { 0.03f + 0.055f * kotlin.math.sin(it * 3.1f) }
            color(BLACK)
            tube(floatArrayOf(0f, 0.03f, 0.2f, 0f, 0.075f, 0.42f, 0f, 0.08f, 0.62f), pick(5, 4, 3, 2), pick(5, 4, 3, 3)) { 0.024f - 0.008f * it }
            color(WHITE); ball(0f, 0.085f, 0.64f, 0.026f, 0.024f, 0.036f, 3, 4)
            color(0xcf3a26); ball(0f, 0.107f, 0.645f, 0.017f, 0.012f, 0.024f, 2, 4)
            color(0x7a6a3a); tube(floatArrayOf(0f, 0.083f, 0.66f, 0f, 0.075f, 0.79f), 1, 3) { 0.009f * (1.1f - it) }
            color(BLACK)
            for (x in floatArrayOf(-0.022f, 0.022f)) tube(floatArrayOf(x, 0f, -0.26f, x, -0.03f, -0.72f), 1, 3) { 0.008f }
            wings { side -> feathers(side) }
        }
    }

    private fun MeshBuffer.wings(one: (Float) -> Unit) { one(1f); one(-1f) }

    /** Three spans from shoulder to tip: white in front, black flight feathers behind. */
    private fun MeshBuffer.feathers(side: Float) {
        val x = floatArrayOf(0.03f, 0.34f, 0.64f, 0.86f)
        val y = floatArrayOf(0.05f, 0.19f, 0.24f, 0.17f)
        val front = floatArrayOf(0.17f, 0.23f, 0.14f, -0.06f)
        val middle = floatArrayOf(-0.02f, 0.02f, -0.02f, -0.10f)
        val back = floatArrayOf(-0.14f, -0.15f, -0.22f, -0.20f)
        fun row(z: FloatArray, tint: Int): Int {
            color(tint)
            val first = vertexCount
            for (i in 0..3) vertex(x[i] * side, y[i], z[i])
            return first
        }
        fun strip(a: Int, b: Int) {
            for (i in 0 until 3) {
                if (side > 0) { triangle(a + i, a + i + 1, b + i + 1); triangle(a + i, b + i + 1, b + i) }
                else { triangle(a + i, b + i + 1, a + i + 1); triangle(a + i, b + i, b + i + 1) }
            }
        }
        strip(row(front, WHITE), row(middle, 0xe4dfd2))
        strip(row(middle, BLACK), row(back, BLACK))
    }

    fun butterfly(b: ItemBuilder) = with(b) {
        solid(dark = 0.1f, line = 0f) {
            color(BLACK); tube(floatArrayOf(0f, 0f, 0.035f, 0f, 0f, -0.04f), 1, 3) { 0.005f }
            for (side in floatArrayOf(1f, -1f)) {
                wing(side, 0.012f, floatArrayOf(0.055f, 0.05f, 0.095f, 0.045f, 0.105f, 0.005f, 0.045f, -0.008f), 0xd9502c, 0xf0b24a)
                wing(side, -0.01f, floatArrayOf(0.05f, 0f, 0.08f, -0.03f, 0.055f, -0.075f, 0.02f, -0.05f), 0xe07a34, 0xf4c96a)
            }
        }
    }

    /** Wing with a pale heart and a coloured edge. [edge] holds x, z pairs around the rim. */
    private fun MeshBuffer.wing(side: Float, root: Float, edge: FloatArray, rim: Int, heart: Int) {
        color(BLACK)
        val hinge = vertex(0f, 0.002f, root)
        val n = edge.size / 2
        for (i in 0 until n) {
            color(if (i % 2 == 0) rim else heart)
            vertex(edge[i * 2] * side, edge[i * 2] * 0.45f, edge[i * 2 + 1])
        }
        for (i in 1 until n) if (side > 0) triangle(hinge, hinge + i, hinge + i + 1) else triangle(hinge, hinge + i + 1, hinge + i)
    }

    /** Azurite body and four clear, pale wings. */
    fun dragonfly(b: ItemBuilder) = with(b) {
        solid(dark = 0.05f, line = 0f) {
            color(0x1f7f8c); ball(0f, 0f, 0.035f, 0.013f, 0.013f, 0.026f, 3, pick(6, 5, 4, 4))
            color(0x8c2b1c); ball(0f, 0.004f, 0.066f, 0.014f, 0.012f, 0.011f, 3, pick(6, 5, 4, 4))
            tube(floatArrayOf(0f, 0f, 0.02f, 0f, 0.006f, -0.05f, 0f, 0f, -0.125f), pick(6, 4, 3, 2), 4) { t -> if ((t * 6).toInt() % 2 == 0) color(0x2a5fb0) else color(0x17324f); 0.0065f }
            for (side in floatArrayOf(1f, -1f)) {
                wing(side, 0.044f, floatArrayOf(0.05f, 0.07f, 0.115f, 0.068f, 0.12f, 0.048f, 0.05f, 0.036f), 0xbfe0dc, 0xf4f8ec)
                wing(side, 0.026f, floatArrayOf(0.05f, 0.026f, 0.105f, 0.008f, 0.102f, -0.014f, 0.045f, 0.002f), 0xbfe0dc, 0xf4f8ec)
            }
        }
    }

    /** A small bird that sits on y = 0: azurite back, ochre breast and a pale cheek. */
    fun songbird(b: ItemBuilder) = with(b) {
        val sides = pick(9, 7, 6, 5); val rings = pick(6, 5, 4, 3)
        solid(dark = 0f, line = 0.5f) {
            ball(0f, 0.085f, 0f, 0.05f, 0.052f, 0.078f, rings, sides) { up -> if (up > 0.25f) color(0x2f62a4) else if (up > -0.4f) color(0xe08a48) else color(0xf6e6cc) }
            ball(0f, 0.145f, 0.055f, 0.036f, 0.036f, 0.038f, rings, sides) { up -> if (up > 0.2f) color(0x244f8c) else if (up > -0.45f) color(0xfaf2e2) else color(0xe08a48) }
        }
        solid(line = 0f) {
            color(0x2b2522); tube(floatArrayOf(0f, 0.142f, 0.088f, 0f, 0.136f, 0.116f), 1, 4) { 0.009f * (1.15f - it) }
            if (level < 2) for (s in floatArrayOf(-1f, 1f)) { dot(s * 0.031f, 0.152f, 0.075f, 0.0065f); tube(floatArrayOf(s * 0.02f, 0.045f, 0.01f, s * 0.022f, 0f, 0.02f), 1, 3) { 0.0045f } }
            color(0x1f4478); box(0f, 0.093f, -0.105f, 0.018f, 0.006f, 0.055f)
            for (s in floatArrayOf(-1f, 1f)) { color(0x1c3c6c); ball(s * 0.043f, 0.092f, -0.022f, 0.014f, 0.032f, 0.066f, 3, pick(6, 5, 4, 4)) }
        }
    }
}
