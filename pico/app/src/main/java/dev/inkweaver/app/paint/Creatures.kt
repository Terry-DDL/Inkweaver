package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer

/** Crane and butterfly, flying toward +z around their own origin. Wings are single sheets, seen from both sides. */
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
}
