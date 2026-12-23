package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.FoliageBuilder.Companion.blend
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Plants of middle height, 0.3 to 1.5 m, between the grass at the viewer's feet and the trees. Their light is painted
 * in, like that of all [Foliage]. Iris and weeds are larger groups of the plants that already grow in the fields.
 */
internal object Shrubs {
    private const val TURN = 2 * PI.toFloat()
    private fun rgb(c: Int) = Painter.rgb(c)

    private val LEAF_DARK = rgb(0x1f5148); private val LEAF = rgb(0x3f8a5c); private val LEAF_LIT = rgb(0xa9c971); private val LEAF_COLD = rgb(0x2f6f72)
    private val WOOD = rgb(0x4d382e); private val WOOD_LIT = rgb(0x8a6a4c)
    private val SNOW = rgb(0xf8fbfd); private val SNOW_DIM = rgb(0xc3d3e6)

    private inline fun ItemBuilder.leaves(seed: Long, fill: FoliageBuilder.(Dice) -> Unit) = foliage(FoliageBuilder().apply { fill(Dice(seed)) })

    /** How much light falls on something that faces this way, 0 to 1. */
    private fun lit(x: Float, y: Float, z: Float) = (0.5f + 0.5f * (x * Painter.LIGHT[0] + y * Painter.LIGHT[1] + z * Painter.LIGHT[2])).coerceIn(0f, 1f)

    /** A broad leaf folded along its rib: one half in light, one in shade. */
    private fun FoliageBuilder.leaf(x: Float, y: Float, z: Float, a: Float, long: Float, rise: Float, wide: Float, dark: FloatArray, pale: FloatArray, ink: Float) {
        val dx = cos(a) * long; val dz = sin(a) * long
        val sx = -sin(a) * wide / 2; val sz = cos(a) * wide / 2
        val root = vertex(x, y, z, dark, ink); val tip = vertex(x + dx, y + rise, z + dz, pale, ink * 0.5f)
        val my = y + rise * 0.62f + wide * 0.16f
        val l = vertex(x + dx * 0.48f + sx, my, z + dz * 0.48f + sz, blend(dark, pale, 0.75f), ink * 0.55f)
        val r = vertex(x + dx * 0.48f - sx, my, z + dz * 0.48f - sz, blend(dark, pale, 0.3f), ink * 0.95f)
        triangle(root, tip, l); triangle(root, r, tip)
    }

    /** Leaves over a dome of radius [r] and height [h], with dark ones inside, so that nobody looks through it. */
    private fun FoliageBuilder.dome(d: Dice, count: Int, r: Float, h: Float, long: Float, wide: Float, dark: FloatArray, body: FloatArray, pale: FloatArray, inside: Int) {
        for (i in 0 until inside * 2) {
            val a = i * 2.4f; val q = r * 0.42f * sqrt(i / (inside * 2f))
            blade(cos(a) * q, -0.02f, sin(a) * q, a, h * d.range(0.5f, 0.86f), r * d.range(0.15f, 0.4f), r * d.range(0.34f, 0.5f), dark, blend(dark, body, d.range(0.3f, 0.9f)), d.range(0.7f, 0.95f), false, a + d.range(0.6f, 2.4f))
        }
        for (i in 0 until count) {
            val a = i * 2.4f + d.range(-0.3f, 0.3f); val up = 1 - 0.98f * (i + 0.5f) / count
            val flat = sqrt(max(0f, 1 - up * up)); val q = d.range(0.74f, 0.94f)
            val light = (lit(cos(a) * flat, up, sin(a) * flat) + d.range(-0.22f, 0.22f)).coerceIn(0f, 1f)
            leaf(cos(a) * flat * r * q, up * h * q, sin(a) * flat * r * q, a + d.range(-0.5f, 0.5f), long * d.range(0.8f, 1.25f), long * (up - 0.25f) * 0.9f, wide * d.range(0.85f, 1.2f), blend(dark, body, light * 0.6f), blend(body, pale, light), 0.9f - 0.45f * light)
        }
    }

    /** Rose, white and crimson. */
    private val PEONY = listOf(
        listOf(rgb(0xb52a52), rgb(0xe77a98), rgb(0xfbd3d6)), listOf(rgb(0xd98a96), rgb(0xf8e2d8), rgb(0xfffaf0)), listOf(rgb(0x6d1024), rgb(0xc02440), rgb(0xee6a6e)),
    )

    /** The king of flowers: heavy heads of ruffled petals above deep-cut leaves. */
    fun peony(b: ItemBuilder, variant: Int) = b.leaves(5003L + variant * 31) { d ->
        dome(d, b.pick(40, 28, 16, 7), 0.42f, 0.46f, 0.25f, 0.17f, LEAF_DARK, LEAF, LEAF_LIT, b.pick(8, 6, 4, 3))
        val (deep, body, pale) = PEONY[variant]
        for (i in 0 until b.pick(6, 5, 3, 2)) {
            val a = i * 2.4f + 0.5f; val r = if (i == 0) 0.04f else d.range(0.2f, 0.36f)
            val x = cos(a) * r; val z = sin(a) * r; val h = 0.62f - r * 0.5f + d.range(-0.04f, 0.06f); val q = d.range(0.115f, 0.15f) * b.pick(1f, 1f, 1.15f, 1.3f)
            val nx = cos(a) * r * 1.6f; val nz = sin(a) * r * 1.6f
            stem(x, z, h, a, 0.05f, 0.012f)
            bloom(x, h, z, nx, 1f, nz, q, a, b.pick(8, 7, 7, 6), deep, pale, 0.5f, 0.05f, 1.25f, 0.18f, full = b.level < 3)
            if (b.level < 3) bloom(x, h + 0.008f, z, nx, 1f, nz, q * 0.72f, a + 0.4f, b.pick(7, 5, 5), deep, blend(body, pale, 0.45f), 0.6f, 0.12f, 1.2f, 0.62f, full = b.level < 2)
            if (b.level < 2) bloom(x, h + 0.02f, z, nx, 1f, nz, q * 0.42f, a + 0.9f, 5, deep, body, 0.7f, 0.28f, 1.15f, 1.15f, full = b.level == 0)
        }
    }

    private val AZALEA = listOf(rgb(0xd8486a) to rgb(0xffc4c4), rgb(0xe8703a) to rgb(0xffd9a0), rgb(0xe9ddf2) to rgb(0xffffff))

    /** A round shrub sprinkled with small flowers. */
    fun azalea(b: ItemBuilder, variant: Int) = b.leaves(5101L + variant * 37) { d ->
        val h = floatArrayOf(0.72f, 0.62f, 0.85f)[variant]
        dome(d, b.pick(76, 46, 24, 10), 0.52f, h, 0.2f, 0.135f, LEAF_DARK, if (variant == 1) LEAF else LEAF_COLD, LEAF_LIT, b.pick(12, 9, 6, 4))
        val (heart, rim) = AZALEA[variant]
        val count = b.pick(26, 17, 9, 4)
        for (i in 0 until count) {
            val a = i * 2.4f + 1.2f; val up = 1 - 0.9f * (i + 0.4f) / count; val flat = sqrt(max(0f, 1 - up * up))
            bloom(cos(a) * flat * 0.56f, up * h * 1.03f + 0.03f, sin(a) * flat * 0.56f, cos(a) * flat, up + 0.35f, sin(a) * flat, d.range(0.05f, 0.066f) * b.pick(1f, 1.1f, 1.4f, 1.9f), a, 5, heart, rim, 0.45f, 0.06f, 0.9f, 0.3f)
        }
    }

    /** Arching fronds from one crown. */
    fun fern(b: ItemBuilder, variant: Int) = b.leaves(5201L + variant * 41) { d ->
        val fronds = b.pick(8, 7, 6, 4); val pairs = b.pick(7, 5, 3, 2)
        for (i in 0 until fronds) {
            val a = TURN * i / fronds + d.range(-0.25f, 0.25f); val long = d.range(0.5f, 0.68f); val high = d.range(0.36f, 0.56f)
            val tint = d.range(0f, 1f)
            fun at(t: Float) = floatArrayOf(cos(a) * long * t, high * sin(t * 2.3f) / 0.98f * (1 - 0.18f * t) + 0.01f, sin(a) * long * t)
            var last = at(0f)
            for (n in 1..pairs) {
                val t = n.toFloat() / pairs; val p = at(t)
                val body = blend(LEAF, LEAF_LIT, tint * 0.6f + t * 0.35f)
                val w = 0.2f * sin(t * 2.6f + 0.35f).coerceAtLeast(0.12f)
                // The rib and the two leaflets of this step share their colours, so a frond reads as one stroke.
                for (side in floatArrayOf(-1f, 1f)) {
                    val sx = -sin(a) * side; val sz = cos(a) * side
                    val v0 = vertex(last[0], last[1], last[2], LEAF_DARK, 0.85f); val v1 = vertex(p[0], p[1], p[2], blend(LEAF_DARK, body, 0.6f), 0.7f)
                    val v2 = vertex(p[0] + sx * w + cos(a) * 0.03f, p[1] - 0.045f, p[2] + sz * w + sin(a) * 0.03f, body, if (side > 0) 0.3f else 0.55f, if (side > 0) 1.08f else 0.85f)
                    if (side > 0) triangle(v0, v1, v2) else triangle(v0, v2, v1)
                }
                last = p
            }
        }
    }

    fun iris(b: ItemBuilder) = b.group(ShorePlants.iris(), b.pick(5, 4, 3, 2), 0.24f, 1.5f, 1.8f, 5303)

    /** Three weeds of the scroll, waist-high: malachite and olive ribbons, and cinnabar forks. */
    fun seaweed(b: ItemBuilder, variant: Int) = when (variant) {
        0 -> b.group(SeaPlants.ribbons(SeaPlants.MALACHITE), b.pick(4, 3, 2, 1), 0.2f, 1.3f, 1.7f, 5309, sway = true)
        1 -> b.group(SeaPlants.ribbons(SeaPlants.OLIVE), b.pick(4, 3, 2, 1), 0.2f, 1.1f, 1.5f, 5317, sway = true)
        else -> b.group(SeaPlants.forked(), b.pick(4, 3, 2, 1), 0.22f, 2.2f, 2.9f, 5323, sway = true)
    }

    /** [count] copies of a small plant as one larger one. With [sway] they all keep the direction of the current. */
    private fun ItemBuilder.group(plant: Foliage, count: Int, spread: Float, small: Float, large: Float, seed: Long, sway: Boolean = false) = leaves(seed) { d ->
        for (i in 0 until count) {
            val a = i * 2.4f; val r = spread * sqrt(i / 4f); val s = d.range(small, large); val turn = if (sway) d.range(-0.3f, 0.3f) else a
            val c = cos(turn) * s; val q = sin(turn) * s; val p = plant.positions
            val first = IntArray(p.size / 3) { v ->
                vertex(cos(a) * r + p[v * 3] * c + p[v * 3 + 2] * q, p[v * 3 + 1] * s, sin(a) * r + p[v * 3 + 2] * c - p[v * 3] * q, plant.colors.copyOfRange(v * 3, v * 3 + 3), plant.inks[v])
            }
            for (t in plant.indices.indices step 3) triangle(first[plant.indices[t]], first[plant.indices[t + 1]], first[plant.indices[t + 2]])
        }
    }

    /** Thin young culms with leaves in groups of three, like the character for bamboo. */
    fun youngBamboo(b: ItemBuilder, variant: Int) = b.leaves(5407L + variant * 43) { d ->
        for (i in 0 until b.pick(7, 6, 5, 3)) {
            val a = i * 2.4f + d.range(-0.3f, 0.3f); val r = 0.26f * sqrt((i + 0.4f) / 7); val h = d.range(0.95f, 1.5f); val lean = d.range(0.05f, 0.2f)
            val x = cos(a) * r; val z = sin(a) * r
            blade(x, -0.02f, z, a, h, lean, 0.026f, rgb(0x3f7a48), rgb(0xa8c468), 0.75f, true, a + 1.3f)
            for (n in 0 until b.pick(5, 4, 3, 2)) {
                val u = 0.4f + 0.6f * n / b.pick(4, 3, 2, 1); val aim = a + n * 2.2f; val o = lean * u * u
                for (k in 0 until b.pick(3, 3, 2, 2)) {
                    val c = aim + (k - 1) * 0.62f; val long = d.range(0.17f, 0.27f)
                    blade(x + cos(a) * o, h * u, z + sin(a) * o, c, -long * d.range(0.25f, 0.6f), long, 0.04f, LEAF_DARK, if (k == 1) LEAF_LIT else LEAF, if (k == 1) 0.45f else 0.85f, false, c + 1.57f)
                }
            }
        }
    }

    /** Tall grass with silver plumes that catch the light. */
    fun silverGrass(b: ItemBuilder, variant: Int) = b.leaves(5503L + variant * 47) { d ->
        val g = if (variant == 0) Grasses.SUNNY else ShorePlants.SUNNY
        for (i in 0 until b.pick(20, 14, 9, 5)) {
            val a = i * 2.4f + d.range(-0.3f, 0.3f); val h = d.range(0.55f, 1.05f)
            blade(cos(a) * 0.07f, -0.02f, sin(a) * 0.07f, a, h, h * d.range(0.3f, 0.62f), 0.03f, g.foot, blend(g.body, g.tip, d.range(0f, 0.8f)), if (i % 2 == 0) 0.85f else 0.45f, i < b.pick(14, 8, 4, 0), a + d.range(0.8f, 2.2f))
        }
        for (i in 0 until b.pick(6, 5, 3, 2)) {
            val a = i * 2.2f + 0.4f; val h = d.range(1.05f, 1.42f); val lean = d.range(0.12f, 0.3f)
            blade(cos(a) * 0.05f, -0.02f, sin(a) * 0.05f, a, h, lean, 0.014f, g.foot, g.tip, 0.7f, true, a + 1.4f)
            for (n in 0 until b.pick(7, 5, 3, 2)) {
                val u = 0.8f + 0.2f * n / 6; val o = 0.05f + lean * u * u; val c = a + (n % 3 - 1) * 0.7f
                blade(cos(a) * o, h * u, sin(a) * o, c, 0.13f - 0.02f * n, 0.1f, 0.045f, rgb(0xc9a27c), rgb(0xfff3e2), if (n % 2 == 0) 0.4f else 0.12f, false, c + 1.4f)
            }
        }
    }

    /** Bare twigs with red berries under snow. */
    fun berries(b: ItemBuilder, variant: Int) = b.leaves(5603L + variant * 53) { d ->
        for (i in 0 until b.pick(12, 9, 7, 5)) {
            val a = i * 2.4f + d.range(-0.3f, 0.3f); val h = d.range(0.5f, 0.95f); val lean = h * d.range(0.25f, 0.55f)
            blade(cos(a) * 0.04f, -0.02f, sin(a) * 0.04f, a, h, lean, 0.03f, WOOD, WOOD_LIT, 0.95f, true, a + 1.4f)
            for (n in 0 until b.pick(4, 3, 2, 1)) {
                val u = 0.5f + 0.5f * n / 3; val o = 0.04f + lean * (if (u < 0.6f) u * 0.5f else 0.3f + (u - 0.6f) * 1.75f)
                val x = cos(a) * o + d.range(-0.05f, 0.05f); val y = h * u; val z = sin(a) * o + d.range(-0.05f, 0.05f)
                bloom(x, y - 0.02f, z, cos(a) * 0.4f, 1f, sin(a) * 0.4f, 0.05f, a + n, 5, rgb(0x7d1420), rgb(if (n % 2 == 0) 0xd8322c else 0xf0584a), 0.8f, 0.5f, 0.95f, -0.3f)
                if (n % 2 == 0) bloom(x, y + 0.025f, z, 0f, 1f, 0f, 0.075f, a, 5, SNOW, SNOW_DIM, 0f, 0.12f, 1.2f, -0.25f)
            }
        }
        // Snow gathers between the twigs.
        for (i in 0 until b.pick(4, 3, 2, 1)) (i * 2.4f + 1).let { a -> bloom(cos(a) * 0.16f, 0.13f, sin(a) * 0.16f, 0f, 1f, 0f, 0.27f, a, 7, SNOW, SNOW_DIM, 0f, 0.15f, 1.1f, -0.5f) }
    }
}
