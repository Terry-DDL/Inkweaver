package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin

/**
 * A painted shore. Dry streams of stones run from the hills to the subject, flowers and blue-green grass gather on
 * their banks, and ripples of open sand lie around the subject like the rings of a raked garden.
 */
internal class SandGarden(private val light: GroundLight, private val sow: Sowing) {
    /** Turns the streams a little, so that two pictures differ but one stream always starts beside the viewer. */
    private val turn = (sow.shift % 1f - 0.5f) * 0.3f

    fun plant() = with(sow) {
        stones()
        flowers()
        grass()
        ripples()
    }

    /** The direction in which a stream runs at distance [r] from the middle. */
    private fun course(n: Int, r: Float) = STREAMS[n] + turn + 0.07f * (r - 5) + 0.9f / r * sin(r * 0.8f + n * 2)

    /** Metres to the nearest stream, measured around the subject. */
    private fun bank(x: Float, z: Float): Float {
        val r = hypot(x, z).coerceAtLeast(1f); val a = atan2(z, x)
        return STREAMS.indices.minOf { n -> ((a - course(n, r)) / TAU).let { abs(it - round(it)) } * TAU * r }
    }

    private inline fun alongStreams(from: Float, to: Float, step: Float, at: (x: Float, z: Float, r: Float) -> Unit) {
        for (n in STREAMS.indices) {
            sow.cancel.check()
            var r = from
            while (r < to) {
                val a = course(n, r)
                at(cos(a) * r, sin(a) * r, r)
                r += step * (0.6f + r * 0.05f)
            }
        }
    }

    private fun Sowing.stones() {
        val pebbles = bed("pebbles", Stones.pebbles()); val slabs = bed("flat stones", Stones.slab()); val shells = bed("shells", Stones.shells())
        alongStreams(2.6f, 16f, 0.42f) { x, z, r ->
            val wide = 0.16f + r * 0.025f
            put(pebbles, x + dice.range(-wide, wide), z + dice.range(-wide, wide), dice.range(0.8f, 1.35f) * (0.85f + r * 0.035f))
        }
        alongStreams(3f, 15f, 0.8f) { x, z, r -> put(slabs, x + dice.range(-0.2f, 0.2f), z + dice.range(-0.2f, 0.2f), dice.range(0.8f, 1.4f) * (0.8f + r * 0.04f)) }
        pave(slabs)
        alongStreams(4f, 11f, 1.3f) { x, z, _ -> put(shells, x + dice.range(-0.7f, 0.7f), z + dice.range(-0.7f, 0.7f), dice.range(0.9f, 1.4f)) }
    }

    private fun Sowing.flowers() {
        val iris = bed("iris", ShorePlants.iris()); val gold = bed("chrysanthemum", ShorePlants.chrysanthemum()); val vine = bed("bindweed", ShorePlants.bindweed())
        var n = 0
        alongStreams(3.6f, 16f, 2.1f) { x, z, r ->
            // On one bank and then on the other. Tall iris only where nobody walks or looks past them.
            val off = (if (n % 2 == 0) 1f else -1f) * (0.75f + r * 0.03f)
            val bx = x - z / r * off; val bz = z + x / r * off
            val kind = if (r > WorldLayout.RING_INNER - 0.6f && r < WorldLayout.RING_OUTER + 0.3f) vine else if (r < WorldLayout.RING_INNER) (if (n % 2 == 0) gold else vine) else if (n % 3 == 1) gold else iris
            drift(bx, bz, 0.45f + r * 0.05f, if (kind === vine) 9 else 11) { px, pz -> put(kind, px, pz, dice.range(0.85f, 1.35f)) }
            n++
        }
        val far = bed("distant flowers", Flowers.distant(ShorePlants.DABS), 0.12f)
        for (k in 0 until 14) (shift + k * 2.4f).let { a -> val r = 17f + k * 1.2f; drift(cos(a) * r, sin(a) * r, 2.6f, 8) { x, z -> put(far, x, z, dice.range(0.9f, 1.5f)) } }
    }

    private fun Sowing.grass() {
        val low = pair("lyme grass", Grasses::tuft); val tall = pair("tall lyme grass", Grasses::tall)
        val sward = bed("shore sward", Grasses.sward(ShorePlants.SUNNY), thinFirst = true); val straw = bed("dry stems", Grasses.dryStems(), thinFirst = true)
        val distant = bed("distant grass", Grasses.distant(ShorePlants.DISTANT), 0.1f, thinFirst = true)
        // Low fans where the viewer walks.
        scatter(900, { dice.range(4.8f, 9.4f) }) { x, z -> if (bank(x, z) > 0.5f && patch(x, z) > 0.6f) put(sward, x, z, dice.range(0.9f, 1.4f)) }
        scatter(1500, { near(17f) }) { x, z ->
            val b = bank(x, z)
            if (b > 0.45f && patch(x, z) > 0.42f + b * 0.1f) put(light.pick(low, x, z, dice), x, z, dice.range(0.75f, 1.35f))
        }
        scatter(1300, { near(16f) }) { x, z ->
            val b = bank(x, z)
            if (b > 0.6f && patch(x, z) > 0.52f + b * 0.06f) put(light.pick(tall, x, z, dice), x, z, dice.range(0.7f, 1.15f))
        }
        scatter(260, { near(18f) }) { x, z -> if (patch(x, z, 40f) > 0.6f) put(straw, x, z, dice.range(0.7f, 1.2f)) }
        scatter(620, { between(14f, 46f) }) { x, z -> if (patch(x, z) > 0.48f) put(distant, x, z, dice.range(0.8f, 1.2f) * (1 + hypot(x, z) * 0.012f)) }
    }

    /** Rings of low waves on the sand that plants and stones leave open. */
    private fun Sowing.ripples() {
        val waves = bed("ripples, sun", Stones.ripple(Stones.SUNNY)) to bed("ripples, shade", Stones.ripple(Stones.SHADED))
        var r = 2.8f
        while (r < 13f) {
            cancel.check()
            val start = dice.range(0f, TAU)
            // Each wave starts before the last one has thinned out, so a ring reads as one line.
            for (n in 0 until RING) {
                val a = start + n * TAU / RING + dice.range(-0.03f, 0.03f)
                val x = cos(a) * r; val z = sin(a) * r
                if (bank(x, z) > 0.7f && patch(x, z) < 0.6f) put(light.pick(waves, x, z, dice), x, z, r / Stones.BEND, atan2(x, z))
            }
            r *= 1.075f
        }
    }

    private fun Sowing.pair(name: String, plant: (Grasses.Greens) -> Foliage) =
        bed("$name, sun", plant(ShorePlants.SUNNY), thinFirst = true) to bed("$name, shade", plant(ShorePlants.SHADED), thinFirst = true)

    private companion object {
        const val TAU = 2 * PI.toFloat()

        /** Radians from the right-hand side toward the viewer: beside the first viewpoint, then around the subject. */
        val STREAMS = floatArrayOf(1.05f, 2.7f, 4.25f, 5.7f)

        /** Waves in a full ring. */
        const val RING = 22
    }
}
