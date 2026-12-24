package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldKind
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The ground of a "fish and waterweeds" scroll: weeds in drifts around the larger groups of the reef, warm corals and
 * anemones among them, and open sand between the drifts. Dense beside the viewer and thinner with distance.
 */
internal class Seabed(private val sow: Sowing) {
    /** The same weed at three distances, because water hides the far ones and a copy has no colour of its own. */
    private class Depths(val near: Sowing.Bed, val middle: Sowing.Bed) {
        fun at(x: Float, z: Float) = if (hypot(x, z) < MIDDLE) near else middle
    }

    private fun Sowing.depths(name: String, near: Foliage, middle: Foliage = near) = Depths(bed(name, near, NEAR_HAZE), bed("$name, farther", middle, MIDDLE_HAZE))

    fun plant() = with(sow) {
        val green = depths("ribbon weed", SeaPlants.ribbons(SeaPlants.MALACHITE), Grasses.distant(SeaPlants.MALACHITE))
        val olive = bed("olive weed", SeaPlants.ribbons(SeaPlants.OLIVE), NEAR_HAZE)
        val lawn = bed("sea lawn", SeaPlants.lawn(SeaPlants.MALACHITE), NEAR_HAZE, thinFirst = true); val pale = bed("olive lawn", SeaPlants.lawn(SeaPlants.OLIVE), NEAR_HAZE, thinFirst = true)
        val azure = bed("azure feather", SeaPlants.feather(), NEAR_HAZE); val red = depths("cinnabar weed", SeaPlants.forked())
        val rose = bed("rose coral", SeaPlants.twigs(0x8a3a44, 0xdb8480, 0xffe9dc), NEAR_HAZE); val gold = bed("gold coral", SeaPlants.twigs(0x84502c, 0xd39c50, 0xfbedc2), NEAR_HAZE)
        val anemones = bed("anemones", SeaPlants.anemones(), NEAR_HAZE)
        val pebbles = bed("pebbles", Stones.pebbles(), NEAR_HAZE); val shells = bed("shells", Stones.shells(), NEAR_HAZE)

        // Around the foot of the larger things, so that each group grows out of the ground.
        val groups = items.filter { !it.kind.airborne && it.kind != WorldKind.SEA_GRASS && it.kind != WorldKind.STARFISH && hypot(it.x, it.z) < REACH }.sortedBy { hypot(it.x, it.z) }.take(20)
        for ((n, g) in groups.withIndex()) {
            val wide = g.core + 0.7f
            drift(g.x, g.z, wide, 8) { x, z -> weed(if (n % 3 == 1 && hypot(x, z) < MIDDLE) olive else green.at(x, z), x, z, 0.8f, 1.5f) }
            drift(g.x, g.z, wide, 4) { x, z -> weed(red.at(x, z), x, z, 0.8f, 1.4f) }
            if (hypot(g.x, g.z) < MIDDLE) drift(g.x, g.z, wide * 1.1f, 3) { x, z -> put(if (n % 2 == 0) rose else gold, x, z, dice.range(0.8f, 1.5f)) }
            drift(g.x, g.z, wide * 1.2f, 2) { x, z -> put(pebbles, x, z, dice.range(0.9f, 1.7f)) }
        }
        // Drifts of their own, each ruled by one kind.
        for (n in 0 until 30) {
            val a = shift + n * 2.4f; val r = RINGS[n % RINGS.size] + dice.range(-0.5f, 0.8f); val x = cos(a) * r; val z = sin(a) * r; val wide = 0.55f + r * 0.05f
            when (n % 5) {
                0 -> drift(x, z, wide, 13) { px, pz -> weed(azure, px, pz, 0.8f, 1.35f) }
                1 -> drift(x, z, wide, 9) { px, pz -> put(anemones, px, pz, dice.range(0.9f, 1.4f)) }
                2 -> drift(x, z, wide, 14) { px, pz -> weed(red.at(px, pz), px, pz, 0.8f, 1.4f) }
                3 -> drift(x, z, wide, 7) { px, pz -> put(if (dice.next() < 0.7f) gold else rose, px, pz, dice.range(0.7f, 1.4f)) }
                else -> drift(x, z, wide, 14) { px, pz -> weed(if (n % 2 == 0) olive else green.near, px, pz, 0.8f, 1.4f) }
            }
        }
        for (n in 0 until 12) (shift + 1 + n * 0.55f).let { a -> val r = dice.range(4.2f, 9.5f); drift(cos(a) * r, sin(a) * r, 0.6f, 3) { x, z -> put(if (n % 2 == 0) shells else pebbles, x, z, dice.range(0.9f, 1.5f)) } }
        // Low grass where the viewer walks, in patches with a clear edge.
        scatter(1900, { if (dice.next() < 0.6f) dice.range(4f, 9.5f) else near(13f) }) { x, z -> if (patch(x, z) > OPEN + 0.02f) weed(if (patch(x, z, 60f) > 0.5f) lawn else pale, x, z, 0.9f, 1.5f) }
        scatter(680, { between(8.6f, 20f) }) { x, z -> if (patch(x, z) > OPEN + 0.05f) weed(green.at(x, z), x, z, 0.8f, 1.5f) }
        // Trim far plants beyond ~24 m; painted seabed and water haze carry the distance (IW-38).
        val distant = bed("distant weed", Grasses.distant(SeaPlants.DISTANT), FAR_HAZE, thinFirst = true)
        scatter(40, { between(18f, 24f) }) { x, z -> if (patch(x, z) > OPEN) weed(distant, x, z, 1.2f, 2.0f) }
        val dabs = bed("distant coral", Flowers.distant(SeaPlants.DABS), MIDDLE_HAZE)
        for (n in 0 until 4) (shift + n * 2.4f).let { a -> val r = 15f + n * 1.5f; drift(cos(a) * r, sin(a) * r, 1.8f, 6) { x, z -> put(dabs, x, z, dice.range(0.8f, 1.3f)) } }
        // IW-38 dense near reef belt: 2.5..5.0 m around the person (0, 7.0) on both sides & behind (forward corridor kept clear).
        repeat(420) {
            val r = dice.range(2.0f, 5.2f)
            val a = dice.range(0f, 2f * kotlin.math.PI.toFloat())
            val vx = cos(a) * r; val vz = 7.0f + sin(a) * r
            weed(if (patch(vx, vz, 60f) > 0.5f) lawn else pale, vx, vz, 0.95f, 1.55f)
        }
        for (n in 0 until 14) {
            val a = 0.72f + (n.toFloat() / 13f) * (2f * kotlin.math.PI.toFloat() - 1.44f)
            val r = 2.6f + (n % 3) * 0.9f
            val cx = sin(a) * r; val cz = 7.0f - cos(a) * r
            when (n % 4) {
                0 -> drift(cx, cz, 0.9f, 9) { x, z -> weed(azure, x, z, 0.85f, 1.4f) }
                1 -> drift(cx, cz, 0.9f, 7) { x, z -> put(anemones, x, z, dice.range(0.95f, 1.45f)) }
                2 -> drift(cx, cz, 0.9f, 7) { x, z -> put(if (n % 2 == 0) rose else gold, x, z, dice.range(0.85f, 1.45f)) }
                else -> drift(cx, cz, 0.85f, 6) { x, z -> put(if (n % 2 == 0) pebbles else shells, x, z, dice.range(0.95f, 1.55f)) }
            }
        }
    }

    /** Weeds keep their yaw small, so that one current bends them all. */
    private fun Sowing.weed(bed: Sowing.Bed, x: Float, z: Float, small: Float, large: Float) = put(bed, x, z, dice.range(small, large), dice.range(-SWAY, SWAY))

    companion object {
        /** Highest plant between the ring and the subject, which floats at least 0.6 m above the seabed. */
        const val CEILING = 0.35f
        /** Largest turn of a weed away from the current, as in the layout. */
        const val SWAY = 0.55f

        /** Metres from the middle where the water starts to dim colours, and how much of it lies before each distance. */
        private const val MIDDLE = 13.5f
        private const val NEAR_HAZE = 0.05f
        private const val MIDDLE_HAZE = 0.24f
        private const val FAR_HAZE = 0.55f

        /** Groups farther than this stand on bare sand. */
        private const val REACH = 24f
        /** Above this [Sowing.patch] weeds grow, below it the sand stays open. */
        private const val OPEN = 0.5f
        private val RINGS = floatArrayOf(4.3f, 9.6f, 11.5f, 7f, 10.4f, 13f, 4.7f)
    }
}
