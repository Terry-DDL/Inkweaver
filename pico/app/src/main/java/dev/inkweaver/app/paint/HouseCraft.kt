package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.paint.StandingBrush.PLASTER_EAVE
import dev.inkweaver.app.paint.StandingBrush.PLASTER_FOOT
import dev.inkweaver.app.paint.StandingBrush.PLASTER_LIT
import dev.inkweaver.app.paint.StandingBrush.STONE_BASE
import dev.inkweaver.app.paint.StandingBrush.STONE_TOP
import dev.inkweaver.app.paint.StandingBrush.WOOD_CEDAR
import dev.inkweaver.app.paint.StandingBrush.WOOD_EAVE_SHADE
import dev.inkweaver.app.paint.StandingBrush.WOOD_ROSEWOOD
import dev.inkweaver.app.paint.StandingBrush.WOOD_WALNUT
import dev.inkweaver.app.paint.StandingBrush.eaveShadedBox
import dev.inkweaver.app.paint.StandingBrush.mixColor
import dev.inkweaver.app.paint.StandingBrush.shadedBox
import kotlin.math.PI
import kotlin.math.abs

/**
 * One family of three houses: a long low one with a side wing, a tall narrow one with an upper window and a small one
 * with a lean-to. Variants 3 to 5 are the same three, mirrored. The door side is +z.
 */
internal object HouseCraft {
    private const val TURN = 2 * PI.toFloat()
    const val SHAPES = 3
    const val VARIANTS = SHAPES * 2
    const val LONG = 0
    const val TALL = 1
    const val SMALL = 2
    private const val LONG_FRONT = 1.035f
    private const val LONG_Z = LONG_FRONT - 0.625f
    private const val WING_Z = LONG_Z + 0.95f
    /** The washing hangs in a plane of its own before the long wall, where no roof has a corner. */
    private const val WASHING_Z = LONG_Z + 1.55f

    private val windows: List<List<Buildings.Window>> = List(VARIANTS) { variant ->
        val m = mirror(variant)
        fun front(x: Float, y: Float, z: Float, w: Float, h: Float) = Buildings.Window(m * x, y, z, w, h, panes = 4)
        fun side(x: Float, y: Float, z: Float, w: Float, h: Float) =
            Buildings.Window(m * x, y, z, w, h, yaw = m * TURN / 4, lit = false, panes = 2)
        when (variant % SHAPES) {
            LONG -> listOf(front(-1.10f, 0.95f, LONG_FRONT, 0.27f, 0.27f), front(0f, 0.95f, LONG_FRONT, 0.27f, 0.27f), front(1.15f, 0.7f, WING_Z + 0.575f, 0.22f, 0.2f))
            TALL -> listOf(front(0f, 1.95f, 0.545f, 0.34f, 0.27f), front(0.5f, 0.8f, 0.675f, 0.24f, 0.26f), side(0.875f, 1.95f, 0f, 0.22f, 0.24f))
            else -> listOf(front(0.41f, 0.85f, 0.675f, 0.24f, 0.23f), side(0.875f, 0.9f, -0.1f, 0.2f, 0.2f))
        }
    }

    fun windows(variant: Int) = windows[variant]

    private fun mirror(variant: Int) = if (variant < SHAPES) 1f else -1f

    fun house(b: ItemBuilder, variant: Int) = with(b) {
        val m = mirror(variant)
        when (variant % SHAPES) {
            LONG -> long(m, washing = variant == LONG)
            TALL -> tall(m)
            else -> small(m)
        }
        with(Buildings) { windows(windows(variant)) }
    }

    /** Stone foot and plaster walls of one block, its sides [hx] and [hz] from the middle. */
    private fun MeshBuffer.block(x: Float, z: Float, hx: Float, hz: Float, top: Float) {
        shadedBox(x, 0.06f, z, hx + 0.14f, 0.14f, hz + 0.14f, STONE_BASE, STONE_TOP)
        eaveShadedBox(x, 0.18f, top, z, hx, hz, PLASTER_LIT, PLASTER_EAVE, shadowStart = 0.68f, footHex = PLASTER_FOOT)
    }

    private fun ItemBuilder.posts(x: Float, z: Float, hx: Float, hz: Float, top: Float, foot: Float = 0.2f) = solid(line = 0.7f) {
        for (sx in floatArrayOf(-1f, 1f)) for (sz in floatArrayOf(-1f, 1f)) {
            eaveShadedBox(x + sx * hx, foot, top, z + sz * hz, 0.055f, 0.055f, WOOD_CEDAR, WOOD_EAVE_SHADE, shadowStart = 0.78f)
        }
        for (sz in floatArrayOf(-1f, 1f)) shadedBox(x, top - 0.08f, z + sz * (hz + 0.015f), hx + 0.04f, 0.06f, 0.04f, WOOD_WALNUT, WOOD_EAVE_SHADE)
    }

    private fun ItemBuilder.door(x: Float, z: Float, high: Float) = solid(line = if (level < 2) 0.5f else 0f) {
        shadedBox(x - 0.14f, 0.2f + high / 2, z, 0.13f, high / 2, 0.025f, WOOD_CEDAR, WOOD_WALNUT)
        shadedBox(x + 0.14f, 0.2f + high / 2, z, 0.13f, high / 2, 0.025f, WOOD_ROSEWOOD, WOOD_WALNUT)
    }

    /** A tiled gable roof with its ridge along x, in courses of dark and light tile, and the plaster gables under it. */
    private fun ItemBuilder.gable(x: Float, z: Float, hx: Float, hz: Float, eave: Float, ridge: Float) {
        val wide = hx + 0.26f
        val deep = hz + 0.34f
        val low = eave - (ridge - eave) * 0.22f
        val strips = pick(14, 10, 6, 4)
        solid(dark = 0.05f) {
            for (side in floatArrayOf(1f, -1f)) for (i in 0 until strips) {
                val a = x - wide + 2 * wide * i / strips
                val c = x - wide + 2 * wide * (i + 1) / strips
                // One calm tone, the courses only just told apart.
                val dark = TILE
                fun at(px: Float, u: Float): Int {
                    mixColor(TILE_INK, dark, 1f - u * 0.45f - (i % 2) * 0.08f)
                    // A slight sag in the middle of the slope and a lift at the gable ends.
                    val end = (px - x) / wide
                    return vertex(px, ridge + (low - ridge) * u - 0.07f * u * (1 - u) * 4 + 0.1f * end * end * end * end, z + side * deep * u)
                }
                val p = at(a, 0f); val q = at(c, 0f); val r = at(c, 0.55f); val s = at(a, 0.55f)
                val t = at(c, 1f); val v = at(a, 1f)
                if (side > 0) {
                    triangle(p, s, r); triangle(p, r, q); triangle(s, v, t); triangle(s, t, r)
                } else {
                    triangle(p, r, s); triangle(p, q, r); triangle(s, t, v); triangle(s, r, t)
                }
            }
            // Far enough under the tiles that their sag does not let it show through.
            color(SOFFIT)
            for (side in floatArrayOf(1f, -1f)) {
                val a = vertex(x - wide, ridge - 0.16f, z); val c = vertex(x + wide, ridge - 0.16f, z)
                val d = vertex(x - wide, low - 0.06f, z + side * deep); val e = vertex(x + wide, low - 0.06f, z + side * deep)
                if (side > 0) { triangle(a, e, d); triangle(a, c, e) } else { triangle(a, d, e); triangle(a, e, c) }
            }
        }
        solid {
            color(PLASTER_FOOT)
            for (side in floatArrayOf(1f, -1f)) {
                val a = vertex(x + side * hx, eave - 0.04f, z + side * hz); val c = vertex(x + side * hx, eave - 0.04f, z - side * hz)
                val t = vertex(x + side * hx, ridge - 0.08f, z)
                triangle(a, c, t)
            }
        }
        solid(line = 0.8f) {
            color(TILE_INK)
            box(x, ridge + 0.03f, z, wide, 0.05f, 0.07f)
            if (level < 2) for (side in floatArrayOf(-1f, 1f)) box(x + side * wide, ridge + 0.13f, z, 0.05f, 0.11f, 0.07f)
        }
    }

    /** A single tiled slope of half width [wide] from [back] at [high] down to [front] at [low], closed at its sides. */
    private fun MeshBuffer.slope(x: Float, back: Float, wide: Float, high: Float, front: Float, low: Float) {
        val half = wide + 0.14f
        color(TILE_INK)
        val a = vertex(x - half, high, back); val b = vertex(x + half, high, back)
        color(TILE)
        val c = vertex(x + half, low, front); val d = vertex(x - half, low, front)
        triangle(a, d, c); triangle(a, c, b)
        color(SOFFIT)
        val e = vertex(x - half, high - 0.05f, back); val f = vertex(x + half, high - 0.05f, back)
        val g = vertex(x + half, low - 0.05f, front); val h = vertex(x - half, low - 0.05f, front)
        triangle(e, g, h); triangle(e, f, g); triangle(d, h, g); triangle(d, g, c)
        color(PLASTER_FOOT)
        for (side in floatArrayOf(-1f, 1f)) {
            val p = vertex(x + side * wide, 1.1f, back); val q = vertex(x + side * wide, 1.1f, front - 0.15f)
            val r = vertex(x + side * wide, high - 0.07f, back)
            if (side > 0) triangle(p, r, q) else triangle(p, q, r)
        }
    }

    private fun ItemBuilder.long(m: Float, washing: Boolean) {
        solid {
            block(0f, LONG_Z, 1.55f, 0.6f, 1.55f)
            // The wing that comes forward on one side.
            block(m * 1.15f, WING_Z, 0.45f, 0.55f, 1.12f)
        }
        posts(0f, LONG_Z, 1.55f, 0.6f, 1.55f)
        posts(m * 1.15f, WING_Z, 0.45f, 0.55f, 1.12f)
        door(-m * 0.55f, LONG_FRONT - 0.005f, 0.98f)
        gable(0f, LONG_Z, 1.55f, 0.6f, 1.55f, 2.25f)
        // The wing's roof is one plain slope that runs out from under the main eave.
        solid(dark = 0.05f) { slope(m * 1.15f, WING_Z - 0.18f, 0.45f, 1.40f, WING_Z + 0.7f, 1.14f) }
        // The long roof stays low. Its chimney makes up the height of the house envelope.
        val chimneyBase = 2f
        val chimneyHalf = (WorldKind.HOUSE.height - chimneyBase) / 2
        solid(line = 0.6f) {
            shadedBox(-m * 0.95f, chimneyBase + chimneyHalf, LONG_Z - 0.2f, 0.13f, chimneyHalf, 0.13f, STONE_BASE, STONE_TOP)
        }
        if (washing) washing(-m)
    }

    /** The one sign of life: washing on a line between two poles, in front of the long wall. */
    private fun ItemBuilder.washing(side: Float) {
        if (level > 2) return
        solid(line = 0.4f) {
            for (x in floatArrayOf(0.65f, 1.85f)) shadedBox(side * x, 0.72f, WASHING_Z, 0.03f, 0.72f, 0.03f, WOOD_WALNUT, WOOD_CEDAR)
            color(WOOD_WALNUT)
            box(side * 1.25f, 1.42f, WASHING_Z, 0.62f, 0.01f, 0.01f)
            shadedBox(side * 0.9f, 1.15f, WASHING_Z, 0.15f, 0.26f, 0.012f, 0xd8d0bc, 0xf0e9d8)
            shadedBox(side * 1.25f, 1.23f, WASHING_Z, 0.12f, 0.18f, 0.012f, 0x33506a, 0x52728c)
            shadedBox(side * 1.6f, 1.12f, WASHING_Z, 0.16f, 0.29f, 0.012f, 0xa8594a, 0xc2766a)
        }
    }

    private fun ItemBuilder.tall(m: Float) {
        solid { block(0f, 0f, 1f, 0.65f, 1.45f) }
        posts(0f, 0f, 1f, 0.65f, 1.45f)
        door(-m * 0.4f, 0.67f, 0.98f)
        // The lower roof: a small eave from which the upper floor stands back.
        solid(dark = 0.05f) { eave(1.38f, 1.64f, 1.24f, 0.9f, 0.82f, 0.48f) }
        solid { eaveShadedBox(0f, 1.58f, 2.4f, 0f, 0.85f, 0.52f, PLASTER_LIT, PLASTER_EAVE, shadowStart = 0.68f, footHex = PLASTER_FOOT) }
        posts(0f, 0f, 0.85f, 0.52f, 2.4f, 1.6f)
        solid(dark = 0.05f) { roof(2.34f, 1.62f, 0.9f, 4, pick(6, 4, 3, 2), pick(4, 3, 2, 2), TURN / 8, 1.02f, 0.74f, 0.3f, 0.3f) }
    }

    /** A tiled skirt all round, from the wall ([hx], [hz] at [high]) down and out to its edge ([wide], [deep] at [low]). */
    private fun MeshBuffer.eave(low: Float, high: Float, wide: Float, deep: Float, hx: Float, hz: Float) {
        fun ring(x: Float, y: Float, z: Float, hex: Int): IntArray {
            color(hex)
            return intArrayOf(vertex(-x, y, z), vertex(x, y, z), vertex(x, y, -z), vertex(-x, y, -z))
        }
        val outer = ring(wide, low, deep, TILE)
        val inner = ring(hx, high, hz, TILE_INK)
        val under = ring(wide, low - 0.05f, deep, SOFFIT)
        val foot = ring(hx, low - 0.05f, hz, SOFFIT)
        for (i in 0..3) {
            val j = (i + 1) % 4
            triangle(outer[i], outer[j], inner[j]); triangle(outer[i], inner[j], inner[i])
            triangle(under[i], foot[j], under[j]); triangle(under[i], foot[i], foot[j])
            triangle(under[i], under[j], outer[j]); triangle(under[i], outer[j], outer[i])
        }
    }

    private fun ItemBuilder.small(m: Float) {
        val eave = 1.8f
        solid { block(m * 0.2f, 0f, 0.66f, 0.65f, eave) }
        posts(m * 0.2f, 0f, 0.66f, 0.65f, eave)
        door(-m * 0.12f, 0.67f, 0.92f)
        gable(m * 0.2f, 0f, 0.66f, 0.65f, eave, WorldKind.HOUSE.height - 0.1f)
        // The lean-to against one gable: open posts, a single slope and the firewood under it.
        solid(line = 0.6f) {
            shadedBox(-m * 1.0f, 0.04f, 0f, 0.5f, 0.1f, 0.68f, STONE_BASE, STONE_TOP)
            for (z in floatArrayOf(-0.55f, 0.55f)) shadedBox(-m * 1.38f, 0.55f, z, 0.05f, 0.45f, 0.05f, WOOD_CEDAR, WOOD_WALNUT)
            for (row in 0 until 3) shadedBox(-m * 0.95f, 0.24f + row * 0.17f, -0.1f, 0.34f - row * 0.06f, 0.075f, 0.42f, WOOD_WALNUT, WOOD_CEDAR)
        }
        solid(dark = 0.05f) {
            color(TILE)
            shadedBox(-m * 1.02f, 1.13f, 0f, 0.52f, 0.045f, 0.72f, TILE_INK, TILE_LIGHT, 0f, m * 0.38f)
        }
    }

    /**
     * The roofs of one family, from weathered ink green to grey blue: each shape has its own share of the range, and
     * [seed] moves it. Recolours the tiles, which are the only clearly blue things on a house, and keeps their shading.
     */
    fun weather(mesh: ItemMesh, variant: Int, seed: Long) {
        val step = (variant + Math.floorMod(seed / 1009L, SHAPES.toLong()).toInt()) % SHAPES
        val drift = Math.floorMod(seed / 1009L * 37L, 100L) / 100f
        val t = (step + drift * 0.5f) / (SHAPES - 0.5f)
        val tone = FloatArray(3) { Painter.mix(INK_GREEN[it], GREY_BLUE[it], t) }
        val mean = (tone[0] + tone[1] + tone[2]) / 3f
        for (piece in mesh.pieces) {
            if (piece.litPaper) continue
            val colors = piece.mesh.colors
            for (i in colors.indices step 3) {
                // A blue garment on the line is no roof tile.
                if (abs(piece.mesh.positions[i + 2] - WASHING_Z) <= 0.02f) continue
                if (colors[i + 2] <= colors[i] * 1.3f) continue
                val light = (colors[i] + colors[i + 1] + colors[i + 2]) / 3f
                for (k in 0..2) colors[i + k] = (light * tone[k] / mean).coerceIn(0f, 1f)
            }
        }
    }

    private val INK_GREEN = floatArrayOf(0.27f, 0.40f, 0.31f)
    private val GREY_BLUE = floatArrayOf(0.38f, 0.46f, 0.58f)
}
