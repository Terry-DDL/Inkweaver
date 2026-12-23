package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.FoliageBuilder.Companion.blend
import dev.inkweaver.app.paint.FoliageBuilder.Companion.make
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** What grows in the painted desert: golden poplars, tamarisk with pink plumes and camel thorn. */
internal object DesertPlants {
    private fun rgb(c: Int) = Painter.rgb(c)

    private const val WOOD = 0x9a7a5c
    private val AMBER = rgb(0xb8691e); private val GOLDEN = rgb(0xe9a92c); private val SUNLIT = rgb(0xfde48a); private val OLIVE = rgb(0x8f8a3a)

    /** How the trunk bends, then where each cloud of leaves sits: x, y, z and its radius. */
    private class Poplar(val trunk: FloatArray, val crown: List<FloatArray>)

    private val POPLARS = listOf(
        Poplar(
            floatArrayOf(-0.25f, -0.2f, 0f, 0.12f, 0.55f, 0.08f, -0.22f, 1.15f, -0.08f, 0.2f, 1.8f, 0.05f, 0.05f, 2.5f, -0.05f, 0.25f, 3.1f, 0f),
            listOf(floatArrayOf(-1.15f, 2.15f, 0.3f, 0.62f), floatArrayOf(1.2f, 2.35f, -0.2f, 0.7f), floatArrayOf(-0.6f, 3.0f, -0.35f, 0.7f), floatArrayOf(0.55f, 3.25f, 0.35f, 0.74f), floatArrayOf(0.05f, 3.85f, 0f, 0.62f), floatArrayOf(0.35f, 2.5f, 0.95f, 0.55f), floatArrayOf(-0.2f, 2.45f, -1.05f, 0.58f)),
        ),
        Poplar(
            floatArrayOf(0.35f, -0.2f, 0f, -0.05f, 0.5f, -0.1f, 0.18f, 1.05f, 0.1f, -0.35f, 1.6f, 0f, -0.45f, 2.2f, 0.08f, -0.8f, 2.65f, 0f),
            listOf(floatArrayOf(-1.6f, 2.45f, 0.1f, 0.68f), floatArrayOf(-0.85f, 3.1f, -0.2f, 0.72f), floatArrayOf(-0.35f, 2.55f, 0.85f, 0.58f), floatArrayOf(0.75f, 2.0f, -0.15f, 0.64f), floatArrayOf(-0.1f, 3.05f, -0.75f, 0.55f), floatArrayOf(0.2f, 2.65f, 0.2f, 0.5f)),
        ),
        // Half dead, with one bare arm.
        Poplar(
            floatArrayOf(0.1f, -0.2f, 0f, -0.25f, 0.5f, 0.05f, 0.15f, 1f, -0.12f, 0.1f, 1.55f, 0.1f, 0.55f, 2.1f, 0f, 0.6f, 2.8f, -0.05f),
            listOf(floatArrayOf(1.35f, 2.45f, 0.15f, 0.66f), floatArrayOf(0.55f, 3.25f, 0f, 0.7f), floatArrayOf(0.35f, 2.55f, -0.85f, 0.55f), floatArrayOf(0.75f, 2.6f, 0.85f, 0.55f)),
        ),
    )

    fun poplar(b: ItemBuilder, variant: Int) = with(b) {
        val p = POPLARS[variant]; val d = Dice(8501L + variant * 31)
        val steps = pick(16, 11, 7, 4); val sides = pick(10, 8, 6, 4)
        fun on(u: Float): FloatArray { val n = p.trunk.size / 3 - 1; val f = (u * n).coerceIn(0f, n - 0.001f); val i = f.toInt(); return FloatArray(3) { Painter.mix(p.trunk[i * 3 + it], p.trunk[i * 3 + 3 + it], f - i) } }
        solid(dark = 0.1f) {
            val first = vertexCount
            color(WOOD)
            // Old trunks are thick and lumpy and widen at the foot.
            tube(p.trunk, steps, sides) { 0.25f * (1 - 0.7f * it) * (1 + 0.16f * sin(it * 26)) + 0.2f * exp(-it * 9) }
            if (level < 3) for (k in 0 until pick(5, 4, 3)) { val a = k * 1.35f + variant; tube(floatArrayOf(p.trunk[0] + cos(a) * 0.12f, 0.3f, sin(a) * 0.12f, p.trunk[0] + cos(a) * 0.42f, 0.09f, sin(a) * 0.42f, p.trunk[0] + cos(a + 0.3f) * 0.72f, -0.08f, sin(a + 0.3f) * 0.72f), pick(5, 4, 2), pick(6, 5, 4)) { 0.11f * (1 - 0.7f * it) } }
            roughen(first, 3.4f, pick(0.13f, 0.12f, 0.1f, 0f))
        }
        solid(dark = 0.1f, line = if (level < 2) 0.6f else 0f) {
            color(WOOD, 0.92f)
            if (level < 3) for ((n, c) in p.crown.withIndex()) {
                val o = on(0.45f + 0.5f * n / p.crown.size)
                tube(floatArrayOf(o[0], o[1], o[2], Painter.mix(o[0], c[0], 0.6f) + 0.1f, Painter.mix(o[1], c[1], 0.35f), Painter.mix(o[2], c[2], 0.6f), c[0], c[1], c[2]), pick(6, 4, 2), pick(6, 5, 3)) { 0.08f * (1 - 0.7f * it) }
            }
            if (variant == 2) tube(floatArrayOf(0.1f, 1.45f, 0f, -0.55f, 1.95f, 0.1f, -0.8f, 2.5f, 0f, -1.25f, 2.75f, 0.12f), pick(9, 6, 4, 2), pick(6, 5, 4, 3)) { 0.1f * (1 - 0.8f * it) }
        }
        foliage(FoliageBuilder().apply { for (c in p.crown) cloud(d, c[0], c[1], c[2], c[3], pick(92, 58, 26, 7), pick(8, 6, 5, 3), pick(1f, 1.25f, 1.7f, 2.4f)) })
    }

    /** A cloud of small round leaves: amber and olive below, golden above, with broad dabs inside to give it a body. */
    private fun FoliageBuilder.cloud(d: Dice, x: Float, y: Float, z: Float, r: Float, leaves: Int, dabs: Int, size: Float) {
        for (i in 0 until dabs) {
            // Round patches of shade that overlap, seen between the leaves.
            val a = i * 2.4f + d.range(0f, 1f); val up = d.range(-0.35f, 0.4f); val q = r * 0.42f; val dark = up < 0
            bloom(
                x + cos(a) * q, y + up * r * 0.6f, z + sin(a) * q, cos(a), 0.45f, sin(a), r * d.range(0.3f, 0.42f), a, 6,
                if (dark) AMBER else blend(AMBER, GOLDEN, 0.55f), if (dark) blend(AMBER, GOLDEN, 0.3f) else GOLDEN, if (dark) 0.62f else 0.45f, 0.4f, 1.1f, -0.25f,
            )
        }
        for (i in 0 until leaves) {
            val a = i * 2.4f + d.range(-0.4f, 0.4f); val up = 1 - 1.75f * (i + 0.5f) / leaves + d.range(-0.1f, 0.1f); val flat = sqrt(max(0f, 1 - up * up)); val q = r * d.range(0.5f, 1.05f)
            val light = (0.5f + 0.5f * (cos(a) * flat * Painter.LIGHT[0] + up * Painter.LIGHT[1] + sin(a) * flat * Painter.LIGHT[2]) + d.range(-0.2f, 0.2f)).coerceIn(0f, 1f)
            val tip = if (light < 0.45f) blend(if (i % 5 == 0) OLIVE else AMBER, GOLDEN, light / 0.45f) else blend(GOLDEN, SUNLIT, (light - 0.45f) / 0.55f)
            val s = size * d.range(0.13f, 0.21f)
            // Two triangles with rounded shoulders, so that a leaf reads as one dab of the brush.
            petal(x + cos(a) * flat * q, y + up * q * 0.66f, z + sin(a) * flat * q, a + d.range(-0.9f, 0.9f), s * 0.62f, s * d.range(-0.5f, 0.5f), blend(tip, AMBER, 0.35f), tip)
        }
    }

    private val PLUME = listOf(rgb(0xcf6286) to rgb(0xf9cdd2), rgb(0xbf5a8e) to rgb(0xf4c0da))
    private val STEM = rgb(0x7a4638); private val SAGE = rgb(0x6f9a86); private val SAGE_LIT = rgb(0xb9cfae)

    /** Thin wands that arch outward, feathery below and full of tiny pink flowers above. */
    fun tamarisk(b: ItemBuilder, variant: Int) = b.foliage(
        FoliageBuilder().apply {
            val d = Dice(8609L + variant * 41); val wands = b.pick(16, 12, 8, 5); val (deep, pale) = PLUME[variant]
            for (i in 0 until wands) {
                val a = i * 2.4f + d.range(-0.3f, 0.3f); val h = d.range(0.75f, 1.32f); val lean = h * d.range(0.22f, 0.5f)
                blade(cos(a) * 0.05f, -0.02f, sin(a) * 0.05f, a, h, lean, 0.018f, STEM, blend(STEM, deep, 0.5f), 0.8f, b.level < 2, a + 1.3f)
                val tufts = b.pick(12, 8, 5, 3)
                for (n in 0 until tufts) {
                    val u = 0.3f + 0.74f * n / tufts; val o = 0.05f + lean * (if (u < 0.6f) u * 0.5f else 0.3f + (u - 0.6f) * 1.75f); val c = a + (n % 3 - 1) * 1.1f + d.range(-0.4f, 0.4f)
                    val flower = u > 0.5f; val size = d.range(0.1f, 0.17f) * (if (flower) 1.15f - (u - 0.5f) * 0.9f else 1f) * b.pick(1f, 1.2f, 1.5f, 1.9f)
                    val light = d.range(0f, 1f)
                    blade(cos(a) * o, h * u, sin(a) * o, c, size * 0.75f, size * 0.8f, size * 0.55f, if (flower) blend(deep, pale, light * 0.5f) else SAGE, if (flower) blend(deep, pale, 0.45f + light * 0.55f) else SAGE_LIT, if (flower) 0.42f - 0.3f * light else 0.6f, false, c + 1.4f)
                }
            }
        },
    )

    fun thorn(b: ItemBuilder) = b.foliage(FoliageBuilder().apply { thorns(Dice(8707), b.level) })

    /** The same plant for a field. */
    fun thorn() = make(8707) { thorns(it, 2) }

    /** A low cushion of grey-green thorns with a few small red flowers. */
    private fun FoliageBuilder.thorns(d: Dice, level: Int) {
        val twigs = intArrayOf(26, 18, 11, 6)[level]; val dark = rgb(0x5f6f50); val pale = rgb(0xc3c795)
        for (i in 0 until twigs) {
            val a = i * 2.4f + d.range(-0.4f, 0.4f); val up = d.range(0.35f, 1f); val long = d.range(0.22f, 0.36f)
            blade(cos(a) * 0.04f, -0.02f, sin(a) * 0.04f, a, long * up, long * (1.15f - up * 0.7f), 0.02f, dark, blend(dark, pale, d.range(0.4f, 1f)), 0.7f, false, a + 1.4f)
        }
        for (i in 0 until intArrayOf(7, 5, 3, 2)[level]) { val a = i * 2.1f; bloom(cos(a) * 0.15f, d.range(0.14f, 0.27f), sin(a) * 0.15f, cos(a), 1f, sin(a), 0.026f, a, 5, rgb(0xf4d070), rgb(0xd2503e), 0.3f, 0.55f) }
    }

    /** Pale straw in small tufts, and grass that has dried in the sun. */
    val STRAW = Grasses.Greens(rgb(0x9a8758), rgb(0xc4b27a), rgb(0xf2e4b2), rgb(0x7f8f68))
}
