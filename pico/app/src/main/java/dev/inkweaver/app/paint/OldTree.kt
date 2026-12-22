package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Curve
import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.paint.Blossoms.cushion
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * The old blossom tree beside the ring. It leans toward local +x, which the layout turns toward the sculpture, so the
 * trunk stands off the item's axis and the crown fills its reach.
 */
internal object OldTree {
    private const val BASE_X = -1.7f
    private const val WOOD = 0x5e4138
    private val LINE = Painter.rgb(0x241a1c)
    private val MOSS = Painter.rgb(0x5f9a78)

    private val TRUNK = floatArrayOf(BASE_X, -0.2f, 0f, -2.0f, 0.6f, 0.14f, -1.5f, 1.35f, -0.16f, -0.95f, 1.95f, 0.1f, -1.15f, 2.7f, 0.3f, -0.5f, 3.4f, 0.05f, 0.1f, 3.9f, -0.2f)

    /** Start on the trunk as a fraction of its length, thickness, then the bends out to the tip. */
    private class Bough(val from: Float, val thick: Float, vararg val bends: Float)

    private val BOUGHS = listOf(
        Bough(0.5f, 0.19f, 0.1f, 2.45f, 0.55f, 1.3f, 2.95f, 0.3f, 2.4f, 2.75f, 0.75f, 3.55f, 3.1f, 0.5f),
        Bough(0.97f, 0.15f, 1.0f, 4.45f, -0.25f, 2.0f, 4.35f, 0.25f, 3.1f, 4.75f, -0.2f),
        Bough(0.98f, 0.13f, 0.35f, 4.8f, -0.45f, -0.3f, 5.4f, -0.05f, 0.45f, 6.1f, 0.2f),
        Bough(0.62f, 0.15f, -1.9f, 3.05f, -0.35f, -2.8f, 3.45f, 0.15f, -3.65f, 3.75f, -0.15f),
        Bough(0.8f, 0.14f, -0.6f, 3.9f, -1.15f, -0.1f, 4.1f, -2.2f, 0.7f, 4.6f, -3.1f),
        Bough(0.72f, 0.14f, -0.75f, 3.55f, 1.15f, -0.2f, 3.65f, 2.1f, 0.5f, 4.0f, 3.1f),
        Bough(0.9f, 0.12f, -1.15f, 4.45f, 0.25f, -1.95f, 4.8f, 0.6f, -2.7f, 5.4f, 0.2f),
    )

    /** World x and z of the trunk's foot, or of the axis for every other kind. */
    fun foot(item: WorldItem): Pair<Float, Float> = if (item.kind != WorldKind.OLD_TREE) item.x to item.z else
        item.x + cos(item.yaw) * BASE_X * item.scale to item.z - sin(item.yaw) * BASE_X * item.scale

    /** Vertices of a tube, ring by ring, for the bark lines. */
    private class Rings(val path: FloatArray, val first: Int, val sides: Int) { val count = path.size / 3 }

    /** A tube with lobes that twist around it, like wood that has grown in the wind. */
    private fun MeshBuffer.gnarled(control: FloatArray, steps: Int, sides: Int, lobes: Float, twist: Float, radius: (Float) -> Float): Rings {
        val path = checkNotNull(Curve.sample(control, steps))
        val first = vertexCount + 1
        Curve.tube(this, path, sides, radius)
        val p = positions.data
        for (i in 0..steps) for (s in 0 until sides) {
            val v = (first + i * sides + s) * 3
            val a = 6.2832f * s / sides + twist * i / steps
            val swell = 1 + lobes * (0.6f * sin(a * 3) + 0.4f * sin(a * 5 + i * 0.7f)) + lobes * 0.8f * (Noise.value(p[v] * 5, p[v + 1] * 3, p[v + 2] * 5) - 0.5f)
            for (k in 0..2) p[v + k] = path[i * 3 + k] + (p[v + k] - path[i * 3 + k]) * swell
        }
        return Rings(path, first, sides)
    }

    fun build(b: ItemBuilder) = with(b) {
        val d = Dice(1201)
        val along = checkNotNull(Curve.sample(TRUNK, 40))
        fun trunkAt(u: Float) = (u * 40).toInt().coerceIn(0, 40).let { floatArrayOf(along[it * 3], along[it * 3 + 1], along[it * 3 + 2]) }
        val tips = ArrayList<FloatArray>()
        val lines = FoliageBuilder()

        solid(dark = 0.16f) {
            color(WOOD)
            val rings = gnarled(TRUNK, pick(22, 14, 9, 5), pick(14, 10, 7, 4), 0.2f, 3.4f) { 0.4f * (1 - 0.66f * it) + 0.26f * exp(-it * 15) }
            if (level < 2) bark(this, lines, rings, d, pick(46, 20))
            for (r in 0 until pick(8, 6, 4, 0)) {
                // Roots crawl outward and dive.
                val a = r * 0.785f + d.range(-0.25f, 0.25f); val long = d.range(0.75f, 1.25f); val side = d.range(-0.3f, 0.3f)
                fun at(f: Float, y: Float, s: Float) = floatArrayOf(BASE_X + cos(a + s) * long * f, y, sin(a + s) * long * f)
                val root = gnarled(at(0.12f, 0.42f, 0f) + at(0.42f, 0.14f, side * 0.4f) + at(0.72f, 0.09f, side) + at(1f, -0.1f, side * 0.6f), pick(6, 4, 3), pick(7, 5, 4), 0.14f, 1f) { 0.15f * (1 - 0.72f * it) }
                if (level == 0) bark(this, lines, root, d, 3)
            }
        }
        solid(dark = 0.16f, line = if (level < 2) 0.7f else 0f) {
            color(WOOD, 0.9f)
            for (bough in BOUGHS) {
                val o = trunkAt(bough.from)
                val control = o + bough.bends
                val rings = gnarled(control, pick(12, 8, 5, 2), pick(7, 5, 4, 3), 0.16f, 2f) { bough.thick * (1 - 0.78f * it) }
                if (level == 0) bark(this, lines, rings, d, 8)
                val path = checkNotNull(Curve.sample(control, 20))
                for (n in 0 until 7) {
                    val i = 8 + n * 2
                    val a = kotlin.math.atan2(path[i * 3 + 2] - o[2], path[i * 3] - o[0]) + (if (n % 2 == 0) 1 else -1) * d.range(0.5f, 1.2f)
                    val long = d.range(0.45f, 0.85f) * (1.2f - 0.05f * n); val rise = d.range(0.05f, 0.4f)
                    val x = path[i * 3]; val y = path[i * 3 + 1]; val z = path[i * 3 + 2]
                    // Twigs bend sharply: out first, then up.
                    val elbow = floatArrayOf(x + cos(a) * long * 0.6f, y + rise * 0.1f, z + sin(a) * long * 0.6f)
                    val end = floatArrayOf(x + cos(a + 0.4f) * long, y + rise, z + sin(a + 0.4f) * long)
                    if (level < 2) tube(floatArrayOf(x, y, z) + elbow + end, pick(4, 2), pick(4, 3)) { 0.034f * (1 - 0.7f * it) }
                    tips.add(end); tips.add(elbow)
                }
                tips.add(path.copyOfRange(60, 63))
            }
        }
        foliage(lines)
        val bloom = FoliageBuilder()
        for ((i, t) in tips.withIndex()) {
            if (level == 3 && i % 2 == 1) continue
            with(bloom) { cushion(d, t[0], t[1] + 0.06f, t[2], d.range(0.26f, 0.42f) * if (level == 3) 1.5f else 1f, pick(20, 12, 6, 0), pick(4, 4, 4, 3), pick(0.064f, 0.076f, 0.095f), if (level == 0) 0.5f else 0f) }
        }
        foliage(bloom)
    }

    /** Broken strokes that follow the grain, with a few touches of moss. */
    private fun bark(wood: MeshBuffer, out: FoliageBuilder, rings: Rings, d: Dice, count: Int) {
        val p = wood.positions.data
        repeat(count) { n ->
            val long = (rings.count * d.range(0.14f, 0.36f)).toInt().coerceIn(2, rings.count - 1)
            val from = (d.next() * (rings.count - long)).toInt()
            val s = (d.next() * rings.sides).toInt()
            val moss = n % 7 == 6
            val wide = if (moss) 0.6f else d.range(0.13f, 0.3f)
            var left = -1; var right = -1
            for (i in 0..long) {
                val taper = sin(3.1416f * (i + 0.15f) / (long + 0.3f))
                fun edge(side: Float): Int {
                    val u = (rings.first + (from + i) * rings.sides + s) * 3
                    val v = (rings.first + (from + i) * rings.sides + (s + 1) % rings.sides) * 3
                    val c = (from + i) * 3
                    val q = FloatArray(3) { k -> rings.path[c + k] + (Painter.mix(p[u + k], p[v + k], 0.5f + side * wide * taper) - rings.path[c + k]) * 1.05f }
                    return out.vertex(q[0], q[1], q[2], if (moss) MOSS else LINE, if (moss) 0.35f else 0.95f)
                }
                val l = edge(-0.5f); val r = edge(0.5f)
                if (i > 0) { out.triangle(left, right, r); out.triangle(left, r, l) }
                left = l; right = r
            }
        }
    }
}
