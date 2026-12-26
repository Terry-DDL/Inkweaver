package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.FoliageBuilder.Companion.blend
import dev.inkweaver.app.paint.FoliageBuilder.Companion.make
import dev.inkweaver.app.paint.StandingBrush.curvedBloom
import dev.inkweaver.app.paint.StandingBrush.curvedLeaf
import dev.inkweaver.app.paint.StandingBrush.livingTube
import dev.inkweaver.app.paint.StandingBrush.strokeCloud
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** What grows in the painted desert: golden poplars, tamarisk with pink plumes and camel thorn. */
internal object DesertPlants {
    private fun rgb(c: Int) = Painter.rgb(c)

    private const val WOOD_DARK = 0x5c4230
    private const val WOOD_WARM = 0xb5916b
    private val AMBER = rgb(0xa35318); private val GOLDEN = rgb(0xe9a92c); private val SUNLIT = rgb(0xfee994); private val OLIVE = rgb(0x7c7b34)

    /** How the trunk bends, then where each cloud of leaves sits: x, y, z and its radius. */
    private class Poplar(val trunk: FloatArray, val crown: List<FloatArray>)

    private val POPLARS = listOf(
        Poplar(
            floatArrayOf(-0.25f, -0.2f, 0f, 0.12f, 0.55f, 0.08f, -0.22f, 1.15f, -0.08f, 0.2f, 1.8f, 0.05f, 0.05f, 2.5f, -0.05f, 0.25f, 3.1f, 0f),
            listOf(floatArrayOf(-1.15f, 2.15f, 0.3f, 0.66f), floatArrayOf(1.2f, 2.35f, -0.2f, 0.74f), floatArrayOf(-0.6f, 3.0f, -0.35f, 0.72f), floatArrayOf(0.55f, 3.25f, 0.35f, 0.76f), floatArrayOf(0.05f, 3.85f, 0f, 0.64f), floatArrayOf(0.35f, 2.5f, 0.95f, 0.58f), floatArrayOf(-0.2f, 2.45f, -1.05f, 0.60f)),
        ),
        Poplar(
            floatArrayOf(0.35f, -0.2f, 0f, -0.05f, 0.5f, -0.1f, 0.18f, 1.05f, 0.1f, -0.35f, 1.6f, 0f, -0.45f, 2.2f, 0.08f, -0.8f, 2.65f, 0f),
            listOf(floatArrayOf(-1.6f, 2.45f, 0.1f, 0.70f), floatArrayOf(-0.85f, 3.1f, -0.2f, 0.74f), floatArrayOf(-0.35f, 2.55f, 0.85f, 0.60f), floatArrayOf(0.75f, 2.0f, -0.15f, 0.66f), floatArrayOf(-0.1f, 3.05f, -0.75f, 0.58f), floatArrayOf(0.2f, 2.65f, 0.2f, 0.52f)),
        ),
        // Half dead, with one bare arm.
        Poplar(
            floatArrayOf(0.1f, -0.2f, 0f, -0.25f, 0.5f, 0.05f, 0.15f, 1f, -0.12f, 0.1f, 1.55f, 0.1f, 0.55f, 2.1f, 0f, 0.6f, 2.8f, -0.05f),
            listOf(floatArrayOf(1.35f, 2.45f, 0.15f, 0.68f), floatArrayOf(0.55f, 3.25f, 0f, 0.72f), floatArrayOf(0.35f, 2.55f, -0.85f, 0.58f), floatArrayOf(0.75f, 2.6f, 0.85f, 0.58f)),
        ),
    )

    fun poplar(b: ItemBuilder, variant: Int) = with(b) {
        val p = POPLARS[variant]; val d = Dice(8501L + variant * 31)
        val steps = pick(14, 10, 6, 4); val sides = pick(9, 7, 5, 4)
        fun on(u: Float): FloatArray { val n = p.trunk.size / 3 - 1; val f = (u * n).coerceIn(0f, n - 0.001f); val i = f.toInt(); return FloatArray(3) { Painter.mix(p.trunk[i * 3 + it], p.trunk[i * 3 + 3 + it], f - i) } }
        solid(dark = 0.08f, line = pick(0.60f, 0.50f, 0.40f, 0f)) {
            livingTube(p.trunk, steps, sides, 0.22f, 2.8f, WOOD_DARK, WOOD_WARM) {
                0.24f * (1f - 0.72f * it) * (1f + 0.14f * sin(it * 24f)) + 0.20f * exp(-it * 9f)
            }
            if (level < 3) for (k in 0 until pick(5, 4, 3)) {
                val a = k * 1.35f + variant
                livingTube(
                    floatArrayOf(p.trunk[0] + cos(a) * 0.12f, 0.3f, sin(a) * 0.12f, p.trunk[0] + cos(a) * 0.42f, 0.09f, sin(a) * 0.42f, p.trunk[0] + cos(a + 0.3f) * 0.72f, -0.08f, sin(a + 0.3f) * 0.72f),
                    pick(4, 3, 2), pick(5, 4, 3), 0.14f, 0.8f, WOOD_DARK, WOOD_WARM,
                ) { 0.11f * (1f - 0.75f * it) }
            }
        }
        solid(dark = 0.08f, line = if (level < 2) 0.45f else 0f) {
            if (level < 3) for ((n, c) in p.crown.withIndex()) {
                val o = on(0.45f + 0.5f * n / p.crown.size)
                livingTube(
                    floatArrayOf(o[0], o[1], o[2], Painter.mix(o[0], c[0], 0.6f) + 0.1f, Painter.mix(o[1], c[1], 0.35f), Painter.mix(o[2], c[2], 0.6f), c[0], c[1], c[2]),
                    pick(5, 4, 2), pick(5, 4, 3), 0.12f, 1.0f, WOOD_DARK, WOOD_WARM,
                ) { 0.075f * (1f - 0.78f * it) }
            }
            if (variant == 2) livingTube(
                floatArrayOf(0.1f, 1.45f, 0f, -0.55f, 1.95f, 0.1f, -0.8f, 2.5f, 0f, -1.25f, 2.75f, 0.12f),
                pick(8, 5, 4, 2), pick(5, 4, 4, 3), 0.14f, 1.2f, WOOD_DARK, WOOD_WARM,
            ) { 0.095f * (1f - 0.82f * it) }
        }
        // Golden brush-stroke leaf clouds lit dynamically by Placer from PlacePlan.lightDir.
        foliage(FoliageBuilder().apply {
            for ((idx, c) in p.crown.withIndex()) {
                val deep = if (idx % 3 == 0) OLIVE else AMBER
                // Inner amber wash dabs give each crown cloud cohesive painted volume before outer strokes.
                for (m in 0 until pick(5, 4, 3, 2)) {
                    val a = m * 2.399f + d.range(-0.3f, 0.3f)
                    val q = c[3] * d.range(0.18f, 0.44f)
                    val s = c[3] * d.range(0.56f, 0.74f)
                    blade(c[0] + cos(a) * q, c[1] - c[3] * 0.22f, c[2] + sin(a) * q, a, s * 0.62f, s * 0.48f, s * 1.15f, deep, GOLDEN, 0.52f, false, a + 1.1f)
                }
                strokeCloud(
                    d, c[0], c[1], c[2], c[3] * 0.92f, c[3] * 0.64f,
                    strokes = pick(34, 22, 12, 5),
                    deep = deep, mid = GOLDEN, lit = SUNLIT,
                    strokeLen = pick(0.42f, 0.48f, 0.58f, 0.70f),
                    strokeWide = pick(0.34f, 0.38f, 0.44f, 0.52f),
                )
            }
        })
    }

    private val PLUME = listOf(Triple(rgb(0x9a365c), rgb(0xdc6e92), rgb(0xfde0e4)), Triple(rgb(0x8c3064), rgb(0xcf669a), rgb(0xf8d4ea)))
    private val STEM = rgb(0x6c3d30); private val SAGE_DARK = rgb(0x3f6858); private val SAGE = rgb(0x739f88); private val SAGE_LIT = rgb(0xc2d8b4)

    /** Graceful spreading tamarisk fountain: arching mahogany wands clothed in sage needles and drooping pink plumes. */
    fun tamarisk(b: ItemBuilder, variant: Int) = b.foliage(
        FoliageBuilder().apply {
            val d = Dice(8609L + variant * 41)
            val wands = b.pick(15, 11, 7, 4)
            val (deep, mid, pale) = PLUME[variant]
            for (i in 0 until wands) {
                val a = i * 2.399f + d.range(-0.28f, 0.28f)
                val outer = i >= wands / 3
                val h = d.range(if (outer) 0.76f else 1.02f, if (outer) 1.18f else 1.38f)
                // Wide arching spread so it forms a graceful weeping desert shrub rather than a tight V-whisk.
                val lean = h * d.range(if (outer) 0.62f else 0.26f, if (outer) 0.96f else 0.52f)
                blade(cos(a) * 0.06f, -0.02f, sin(a) * 0.06f, a, h, lean, 0.020f, STEM, blend(STEM, deep, 0.45f), 0.82f, b.level < 2, a + 1.3f)
                val tufts = b.pick(9, 6, 4, 2)
                for (n in 0 until tufts) {
                    val u = 0.28f + 0.74f * n / tufts
                    val o = 0.06f + lean * (if (u < 0.6f) u * 0.52f else 0.312f + (u - 0.6f) * 1.72f)
                    val px = cos(a) * o; val py = h * u; val pz = sin(a) * o
                    val c = a + (n % 3 - 1) * 0.85f + d.range(-0.3f, 0.3f)
                    val flower = u > 0.44f
                    val sz = d.range(0.18f, 0.29f) * (if (flower) 1.22f - (u - 0.44f) * 0.55f else 1.08f) * b.pick(1f, 1.18f, 1.48f, 1.85f)
                    if (flower) {
                        curvedLeaf(px, py, pz, c, sz, sz * 0.36f, sz * 0.42f, sz * 0.62f, deep, mid, pale, 0.36f)
                    } else {
                        curvedLeaf(px, py, pz, c, sz * 0.92f, sz * 0.28f, sz * 0.22f, sz * 0.52f, SAGE_DARK, SAGE, SAGE_LIT, 0.60f)
                    }
                }
            }
        },
    )

    fun thorn(b: ItemBuilder) = b.foliage(FoliageBuilder().apply { thorns(Dice(8707), b.level) })

    /** The same plant for a field. */
    fun thorn() = make(8707) { thorns(it, 2) }

    /** A low cushion of grey-green thorns with a few small curved red flowers. */
    private fun FoliageBuilder.thorns(d: Dice, level: Int) {
        val twigs = intArrayOf(26, 18, 11, 6)[level]; val dark = rgb(0x5f6f50); val pale = rgb(0xc3c795)
        for (i in 0 until twigs) {
            val a = i * 2.4f + d.range(-0.4f, 0.4f); val up = d.range(0.35f, 1f); val long = d.range(0.22f, 0.36f)
            blade(cos(a) * 0.04f, -0.02f, sin(a) * 0.04f, a, long * up, long * (1.15f - up * 0.7f), 0.02f, dark, blend(dark, pale, d.range(0.4f, 1f)), 0.7f, false, a + 1.4f)
        }
        for (i in 0 until intArrayOf(7, 5, 3, 2)[level]) {
            val a = i * 2.1f
            curvedBloom(cos(a) * 0.15f, d.range(0.14f, 0.27f), sin(a) * 0.15f, cos(a), 1f, sin(a), 0.028f, a, 5, rgb(0x7c1c1e), rgb(0xd2503e), rgb(0xf6d47a), 0.65f, 0.25f, detailed = false)
        }
    }

    /** Pale straw in small tufts, and grass that has dried in the sun. */
    val STRAW = Grasses.Greens(rgb(0x9a8758), rgb(0xc4b27a), rgb(0xf2e4b2), rgb(0x7f8f68))
}
