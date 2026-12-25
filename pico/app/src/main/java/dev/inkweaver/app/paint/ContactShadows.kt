package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Soft stains just above the ground under the sculpture, trees, rocks and houses. They are one batch of their own and
 * nothing else depends on them, so they can be left out if the SDK's GroundShadowComponent proves to work.
 */
internal object ContactShadows {
    /** Above the painted ground, which lies at -0.02. */
    private const val LIFT = 0.012f
    private const val FARTHEST = 26f
    private const val SPREAD = 3
    private const val FAINT = 0.12f

    /** The world's contact shadows, split so a living subject's own shadow can follow it (IW-30C). */
    class Result(val items: PaintedBatch?, val subject: PaintedBatch?)

    /**
     * The item shadows and, separately, the subject's own foot shadow. The subject shadow is built around the sculpture's
     * origin, so a root transformed by the creature's offset and turn carries it along; at rest it sits where it did. When
     * [splitSubject] is false both go into one batch as before, so nothing changes for a still subject.
     */
    fun of(
        foot: Footprint, items: List<WorldItem>, ground: Ground, palette: MoodPalette, splitSubject: Boolean = false,
        /** Further subjects that never leave their place (IW-43). */
        still: Footprint? = null,
        land: Land = Land.FLAT,
    ): Result {
        val itemStains = Stains(ground, palette, land)
        for (i in items) if (hypot(i.x, i.z) < FARTHEST) spot(itemStains, i)
        still?.let { body(itemStains, it) }
        if (!splitSubject) {
            body(itemStains, foot)
            return Result(itemStains.buffer.build(), null)
        }
        val bodyStains = Stains(ground, palette, land)
        body(bodyStains, foot)
        return Result(itemStains.buffer.build(), bodyStains.buffer.build())
    }

    /** The batch and its one deep, cool colour. Only alpha varies. */
    private class Stains(ground: Ground, palette: MoodPalette, private val land: Land) {
        val buffer = BatchBuffer(PaintTexture.GRAIN, PaintLayer.NEAR, transparent = true)
        private val dark = when (ground) {
            Ground.SNOW -> 0x5778a3
            Ground.SAND -> 0x6b4d45
            else -> 0x123b3b
        }.let { c -> Painter.rgb(c).let { base -> Painter.rgb(palette.tone).let { tone -> FloatArray(3) { Painter.linear(base[it] * tone[it]) } } } }

        /** [at] holds x and z per vertex. */
        fun add(at: FloatArray, alpha: FloatArray, indices: IntArray) {
            val color = FloatArray(alpha.size * 4) { if (it % 4 == 3) alpha[it / 4] else dark[it % 4] }
            val ink = FloatArray(alpha.size * 4) { if (it % 4 == 3) alpha[it / 4] * 0.6f else Painter.linear(Painter.INK[it % 4]) }
            buffer.addPlain(FloatArray(alpha.size * 3) { if (it % 3 == 1) LIFT + land.height(at[it / 3 * 2], at[it / 3 * 2 + 1]) else at[it / 3 * 2 + it % 3 / 2] }, at, indices, Paint(color, ink))
        }
    }

    /** Darkest at the feet, thin under the belly. */
    private fun body(out: Stains, foot: Footprint) {
        if (foot.cells.isEmpty()) return
        val left = foot.cells.minOf { it.column } - SPREAD - 1; val near = foot.cells.minOf { it.row } - SPREAD - 1
        val wide = foot.cells.maxOf { it.column } + SPREAD + 3 - left; val deep = foot.cells.maxOf { it.row } + SPREAD + 3 - near
        val soft = FloatArray(wide * deep)
        for (c in foot.cells) for (i in -SPREAD..SPREAD) for (j in -SPREAD..SPREAD) {
            // One cell away from the light, which comes from the left and the front.
            soft[(c.row + j - 1 - near).coerceAtLeast(0) * wide + c.column + i + 1 - left] += exp(-(i * i + j * j) / 5f) * c.closeness
        }
        val slot = IntArray(soft.size) { -1 }
        val at = ArrayList<Float>(); val alpha = ArrayList<Float>(); val indices = ArrayList<Int>()
        fun corner(v: Int): Int {
            if (slot[v] < 0) {
                slot[v] = alpha.size
                at.add((v % wide + left + 0.5f) * Footprint.SIZE); at.add((v / wide + near + 0.5f) * Footprint.SIZE)
                alpha.add(0.62f * (1 - exp(-max(soft[v] - FAINT, 0f) * 0.42f)))
            }
            return slot[v]
        }
        for (r in 0 until deep - 1) for (c in 0 until wide - 1) {
            val a = r * wide + c; val b = a + 1; val e = a + wide; val f = e + 1
            if (max(max(soft[a], soft[b]), max(soft[e], soft[f])) < FAINT) continue
            for (v in intArrayOf(a, e, b, b, e, f)) indices.add(corner(v))
        }
        out.add(at.toFloatArray(), alpha.toFloatArray(), indices.toIntArray())
    }

    private const val SIDES = 12
    private val RINGS = floatArrayOf(0.38f, 0.7f, 1f)
    private val FADE = floatArrayOf(0.46f, 0.17f, 0f)

    /** How far the stain of a kind reaches at scale 1, or 0 for things that cast none. */
    private fun radius(kind: WorldKind) = when (kind) {
        WorldKind.ROCK -> 1.75f
        WorldKind.OLD_TREE -> 2.3f
        WorldKind.PINE, WorldKind.WILLOW, WorldKind.PLUM -> 1.15f
        WorldKind.POPLAR -> 1.5f
        WorldKind.BAMBOO -> 1.4f
        WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.PAGODA, WorldKind.BEACON, WorldKind.GROTTO, WorldKind.CAMEL, WorldKind.CART -> kind.core * 1.15f
        WorldKind.HUT, WorldKind.SCHOLAR_ROCK, WorldKind.STONE_LANTERN, WorldKind.WOODPILE, WorldKind.LOW_TABLE, WorldKind.JAR,
        WorldKind.CUSHION, WorldKind.PEONY, WorldKind.AZALEA, WorldKind.FERN, WorldKind.BERRY_SHRUB,
        WorldKind.TAMARISK, WorldKind.BUNDLE, WorldKind.CAMPFIRE -> kind.core * 1.5f
        else -> 0f
    }

    private fun spot(out: Stains, item: WorldItem) {
        val r = radius(item.kind) * item.scale
        if (r == 0f) return
        val (x, z) = OldTree.foot(item).let { (x, z) -> x + r * 0.16f to z - r * 0.16f }
        val at = FloatArray((1 + SIDES * RINGS.size) * 2)
        val alpha = FloatArray(at.size / 2) { if (it == 0) 0.55f else FADE[(it - 1) / SIDES] }
        val indices = ArrayList<Int>()
        at[0] = x; at[1] = z
        for (ring in RINGS.indices) for (s in 0 until SIDES) {
            val a = 2 * PI.toFloat() * s / SIDES
            val q = r * RINGS[ring] * (1 + 0.1f * sin(a * 3 + item.yaw))
            val v = 1 + ring * SIDES + s
            at[v * 2] = x + cos(a) * q; at[v * 2 + 1] = z - sin(a) * q
            val t = (s + 1) % SIDES
            if (ring == 0) indices.addAll(listOf(0, 1 + s, 1 + t))
            else (v - s).let { o -> val i = o - SIDES; indices.addAll(listOf(i + s, o + s, o + t, i + s, o + t, i + t)) }
        }
        out.add(at, alpha, indices.toIntArray())
    }
}
