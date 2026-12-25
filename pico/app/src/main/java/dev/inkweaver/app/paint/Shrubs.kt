package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.FoliageBuilder.Companion.blend
import dev.inkweaver.app.paint.StandingBrush.bud
import dev.inkweaver.app.paint.StandingBrush.curvedBloom
import dev.inkweaver.app.paint.StandingBrush.curvedLeaf
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Plants of middle height, 0.3 to 1.5 m, between the grass at the viewer's feet and the trees.
 * Directional sun/shade comes from [PlacePlan.lightDir] via [Placer].
 */
internal object Shrubs {
    private const val TURN = 2 * PI.toFloat()
    private fun rgb(c: Int) = Painter.rgb(c)

    private val LEAF_DARK = rgb(0x1a4640); private val LEAF = rgb(0x3a8458); private val LEAF_LIT = rgb(0xa4c86e); private val LEAF_COLD = rgb(0x2c6c70)
    private val WOOD = rgb(0x4d382e); private val WOOD_LIT = rgb(0x8a6a4c)
    private val SNOW = rgb(0xf8fbfd); private val SNOW_DIM = rgb(0xc3d3e6)

    private inline fun ItemBuilder.leaves(seed: Long, fill: FoliageBuilder.(Dice) -> Unit) = foliage(FoliageBuilder().apply { fill(Dice(seed)) })

    /** Curved folded leaves over a dome of radius [r] and height [h], with dark wash blades inside for depth. */
    private fun FoliageBuilder.dome(d: Dice, count: Int, r: Float, h: Float, long: Float, wide: Float, dark: FloatArray, body: FloatArray, pale: FloatArray, inside: Int) {
        for (i in 0 until inside * 2) {
            val a = i * 2.4f; val q = r * 0.42f * sqrt(i / (inside * 2f))
            blade(cos(a) * q, -0.02f, sin(a) * q, a, h * d.range(0.5f, 0.86f), r * d.range(0.15f, 0.4f), r * d.range(0.34f, 0.5f), dark, blend(dark, body, d.range(0.3f, 0.9f)), d.range(0.72f, 0.95f), false, a + d.range(0.6f, 2.4f))
        }
        for (i in 0 until count) {
            val a = i * 2.399f + d.range(-0.3f, 0.3f); val up = 1f - 0.96f * (i + 0.5f) / max(count, 1)
            val flat = sqrt(max(0f, 1f - up * up)); val q = d.range(0.72f, 0.94f)
            val topT = Painter.step(0.08f, 0.88f, up + d.range(-0.15f, 0.15f))
            val l = long * d.range(0.82f, 1.22f)
            val w = wide * d.range(0.85f, 1.18f)
            val rise = l * (0.18f + up * 0.48f)
            val droop = l * (0.14f + (1f - up) * 0.22f)
            curvedLeaf(
                cos(a) * flat * r * q, up * h * q, sin(a) * flat * r * q,
                a + d.range(-0.48f, 0.48f), l, rise, droop, w,
                blend(dark, body, topT * 0.45f), blend(dark, body, 0.55f + topT * 0.35f), blend(body, pale, topT),
                0.86f - 0.44f * topT,
            )
        }
    }

    /** Rose, white and crimson peony palettes: deep throat, rich mid, pearl rim. */
    private val PEONY = listOf(
        listOf(rgb(0x6c142e), rgb(0xdc587c), rgb(0xfde0e2)),
        listOf(rgb(0x9a4858), rgb(0xf2d0cc), rgb(0xfffaf0)),
        listOf(rgb(0x4a0818), rgb(0xb81f3c), rgb(0xf47a7e)),
    )

    /** The king of flowers: heavy curved ruffled peonies in three sizes + plump buds above arching leaves. */
    fun peony(b: ItemBuilder, variant: Int) = b.leaves(5003L + variant * 31) { d ->
        dome(d, b.pick(26, 18, 11, 5), 0.42f, 0.46f, 0.26f, 0.18f, LEAF_DARK, LEAF, LEAF_LIT, b.pick(8, 6, 4, 3))
        val (deep, body, pale) = PEONY[variant]
        val sizeLadder = floatArrayOf(1.18f, 0.96f, 0.78f)
        for (i in 0 until b.pick(6, 5, 3, 2)) {
            val a = i * 2.4f + 0.5f; val r = if (i == 0) 0.04f else d.range(0.19f, 0.35f)
            val x = cos(a) * r; val z = sin(a) * r; val h = 0.62f - r * 0.48f + d.range(-0.04f, 0.05f)
            val q = 0.128f * sizeLadder[i % 3] * b.pick(1f, 1.05f, 1.18f, 1.32f)
            val nx = cos(a) * r * 1.5f; val nz = sin(a) * r * 1.5f
            stem(x, z, h, a, 0.05f, 0.012f)
            curvedBloom(x, h, z, nx, 1f, nz, q, a, b.pick(7, 6, 6, 5), deep, body, pale, 0.85f, 0.08f, wide = 1.16f, cup = 0.36f, curl = 0.18f, detailed = false)
            if (b.level < 3) curvedBloom(x, h + 0.010f, z, nx, 1f, nz, q * 0.68f, a + 0.45f, b.pick(6, 5, 4), deep, body, blend(body, pale, 0.5f), 0.90f, 0.16f, wide = 1.14f, cup = 0.76f, curl = 0.14f, detailed = false)
            if (b.level < 2) curvedBloom(x, h + 0.022f, z, nx, 1f, nz, q * 0.38f, a + 0.9f, 5, deep, deep, body, 0.92f, 0.32f, wide = 1.10f, cup = 1.15f, curl = 0.10f, detailed = false)
        }
        // Plump peony buds tucked between the heavy blooms.
        for (i in 0 until b.pick(4, 3, 2, 0)) {
            val a = i * 1.65f + 1.1f; val r = d.range(0.20f, 0.36f)
            val x = cos(a) * r; val z = sin(a) * r; val h = 0.46f - r * 0.32f
            stem(x, z, h, a, 0.04f, 0.009f)
            bud(x, h, z, cos(a) * 0.35f, 1f, sin(a) * 0.35f, 0.028f, 0.062f, a, LEAF_DARK, body, pale)
        }
    }

    private val AZALEA = listOf(
        Triple(rgb(0x781834), rgb(0xdc4c70), rgb(0xffd2d4)),
        Triple(rgb(0x882c12), rgb(0xe8723a), rgb(0xffe0a8)),
        Triple(rgb(0x6e5488), rgb(0xd8c4ea), rgb(0xffffff)),
    )

    /** A round shrub sprinkled with curved three-size flowers and closed buds. */
    fun azalea(b: ItemBuilder, variant: Int) = b.leaves(5101L + variant * 37) { d ->
        val h = floatArrayOf(0.72f, 0.62f, 0.85f)[variant]
        dome(d, b.pick(44, 28, 16, 7), 0.52f, h, 0.21f, 0.145f, LEAF_DARK, if (variant == 1) LEAF else LEAF_COLD, LEAF_LIT, b.pick(12, 9, 6, 4))
        val (throat, mid, rim) = AZALEA[variant]
        val sizeLadder = floatArrayOf(1.20f, 0.95f, 0.72f)
        val count = b.pick(22, 14, 8, 4)
        for (i in 0 until count) {
            val a = i * 2.399f + 1.2f; val up = 1f - 0.88f * (i + 0.4f) / count; val flat = sqrt(max(0f, 1f - up * up))
            val q = 0.056f * sizeLadder[i % 3] * b.pick(1f, 1.12f, 1.38f, 1.80f)
            curvedBloom(
                cos(a) * flat * 0.55f, up * h * 1.02f + 0.03f, sin(a) * flat * 0.55f,
                cos(a) * flat, up + 0.35f, sin(a) * flat, q, a, 5,
                throat, mid, rim, 0.84f, 0.08f, wide = 0.94f, cup = 0.44f, curl = 0.14f, detailed = false,
            )
        }
        for (i in 0 until b.pick(9, 6, 3, 0)) {
            val a = i * 2.399f + 0.4f; val up = 0.92f - 0.78f * (i + 0.5f) / 9f; val flat = sqrt(max(0f, 1f - up * up))
            bud(
                cos(a) * flat * 0.54f, up * h + 0.02f, sin(a) * flat * 0.54f,
                cos(a) * flat, up + 0.3f, sin(a) * flat, 0.017f, 0.040f, a, LEAF_DARK, mid, rim,
            )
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
