package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Decides where the small plants grow on grass, on snow and in the lake. Shapes come from [Grasses], [Flowers] and [Snow]. */
internal class Meadow(private val light: GroundLight, private val sow: Sowing) {
    fun plant(ground: Ground) = with(sow) {
        when (ground) {
            Ground.GRASS -> { pave(bed("flat stones", Stones.slab())); grass(); flowers() }
            Ground.SNOW -> { pave(bed("flat stones", Stones.slab())); snow() }
            Ground.WATER -> shore()
            // Sand has its own garden, and nothing grows on clouds.
            Ground.SAND, Ground.CLOUD -> Unit
        }
    }

    private fun Sowing.grass() {
        val sward = pair("sward", Grasses::sward)
        val tuft = pair("tuft", Grasses::tuft)
        val tall = pair("tall", Grasses::tall)
        val distant = bed("distant grass", Grasses.distant(Grasses.DISTANT), 0.1f, thinFirst = true)
        scatter(1280, { if (dice.next() < 0.6f) dice.range(4.8f, 9.2f) else near(12f) }) { x, z -> if (bare(x, z) > 0.27f) put(lit(sward, x, z), x, z, dice.range(0.85f, 1.35f)) }
        scatter(700, { near(17f) }) { x, z -> if (bare(x, z) > 0.36f) put(lit(tuft, x, z), x, z, dice.range(0.75f, 1.35f)) }
        scatter(1020, { near(16f) }) { x, z -> if (patch(x, z) > 0.6f) put(lit(tall, x, z), x, z, dice.range(0.7f, 1.2f)) }
        // Fewer and larger toward the hills; beyond ~24 m the painted ground and mist carry the distance (IW-38).
        scatter(80, { between(13f, 24f) }) { x, z -> if (bare(x, z) > 0.3f) put(distant, x, z, dice.range(0.85f, 1.25f) * (1 + hypot(x, z) * 0.012f)) }
        // IW-38 dense near belt: 2.5..5.0 m around the person (0, 7.0) on both sides & behind, plus fuller low lawn ahead.
        scatter(720, { dice.range(2.2f, 5.2f) }) { x, z ->
            val px = x; val pz = 7.0f + (z - 7.0f)
            val vx = x; val vz = z
            val ang = kotlin.math.abs(kotlin.math.atan2(vx, 7.0f - vz))
            if (hypot(px, pz - 7.0f) in 2.2f..5.4f && ang > 0.45f) put(lit(sward, vx, vz), vx, vz, dice.range(0.95f, 1.45f))
        }
        repeat(420) {
            val r = dice.range(1.8f, 5.2f)
            val a = dice.range(0f, 2f * kotlin.math.PI.toFloat())
            val vx = cos(a) * r; val vz = 7.0f + sin(a) * r
            // Keep the viewer's own spot (r<1.8) clear; fuller low sward on both sides, behind, and foreground lawn.
            put(lit(sward, vx, vz), vx, vz, dice.range(0.85f, 1.35f))
        }
        repeat(280) {
            val r = dice.range(2.5f, 5.1f)
            val a = dice.range(0f, 2f * kotlin.math.PI.toFloat())
            val vx = cos(a) * r; val vz = 7.0f + sin(a) * r
            // Keep forward sight cone toward the subject clear for taller tufts.
            if (kotlin.math.abs(kotlin.math.atan2(vx, 7.0f - vz)) > 0.60f) {
                put(lit(tuft, vx, vz), vx, vz, dice.range(0.85f, 1.45f))
            }
        }
    }

    private fun Sowing.flowers() {
        val kinds = listOf(bed("daisy", Flowers.daisy()), bed("spike", Flowers.spike()), bed("cup", Flowers.cup()), bed("star", Flowers.star()), bed("ear", Flowers.ear()))
        val centres = listOf(4.6f, 10.3f, 12.5f, 10f, 3.8f, 14.5f)
        var inner = 0
        for (n in 0 until 22) {
            // One species rules a drift and a second one is mixed in.
            val a = shift + n * 2.4f; val r = centres[n % centres.size] + dice.range(-0.5f, 0.9f)
            val wide = 0.6f + r * 0.09f
            // Between the viewer and the subject only small kinds, never the tall spikes.
            val main = if (r < WorldLayout.RING_INNER) LOW[inner++ % LOW.size] else n % kinds.size
            drift(cos(a) * r, sin(a) * r, wide, 26) { x, z -> put(kinds[if (dice.next() < 0.15f) SECOND else main], x, z, dice.range(0.9f, 1.5f)) }
        }
        // Blue stars are low enough for the viewer's ring.
        for (n in 0 until 7) (shift + 1 + n * 0.9f).let { a -> drift(cos(a) * 7f, sin(a) * 7f, 0.9f, 8) { x, z -> put(kinds[3], x, z, 0.9f) } }
        // Second dense low-flower belt at 2.5..5.0 m on both sides and behind the person (IW-38).
        for (n in 0 until 14) {
            val a = 0.72f + (n.toFloat() / 13f) * (2f * kotlin.math.PI.toFloat() - 1.44f)
            val r = 2.6f + (n % 3) * 0.95f
            val cx = sin(a) * r; val cz = 7.0f - cos(a) * r
            drift(cx, cz, 0.95f, 14) { x, z -> put(kinds[LOW[n % LOW.size]], x, z, dice.range(0.95f, 1.45f)) }
        }
        val far = bed("distant flowers", Flowers.distant(), 0.12f)
        for (n in 0 until 5) (shift + n * 2.4f).let { a -> val r = 15f + n * 1.6f; drift(cos(a) * r, sin(a) * r, 2.2f, 7) { x, z -> put(far, x, z, dice.range(0.9f, 1.4f)) } }
        val seeds = bed("seed head", Flowers.seedHead())
        scatter(70, { near(14f) }) { x, z -> put(seeds, x, z, dice.range(0.8f, 1.2f)) }
        petals(110)
    }

    private fun Sowing.snow() {
        val heap = bed("snow heap", Snow.hummock())
        scatter(150, { near(22f) }) { x, z -> put(heap, x, z, dice.range(0.7f, 1.8f)) }
        val stems = bed("dry stems", Grasses.dryStems())
        scatter(420, { near(20f) }) { x, z -> if (patch(x, z) > 0.52f) put(stems, x, z, dice.range(0.6f, 1.2f)) }
        // Blades that pierce the snow where the viewer walks.
        val blades = bed("snow grass", Grasses.sward(Grasses.DRY))
        scatter(420, { near(11f) }) { x, z -> if (bare(x, z) > 0.5f) put(blades, x, z, dice.range(0.7f, 1.2f)) }
        petals(70)
    }

    /** Beds at the foot of whatever stands in the water, and a few on their own. The subject keeps open water around it. */
    private fun Sowing.shore() {
        val reeds = bed("reeds", Grasses.reedBed()); val open = bed("lotus", Flowers.lotusGroup(true)); val bud = bed("lotus bud", Flowers.lotusGroup(false))
        val banks = items.filter { !it.kind.airborne && it.kind != WorldKind.LOTUS && it.kind != WorldKind.REED && it.kind != WorldKind.BOAT && hypot(it.x, it.z) < 26f }
            .take(12).map { floatArrayOf(it.x, it.z, it.core + 0.7f) } +
            List(5) { n -> val a = shift + n * 1.26f; floatArrayOf(cos(a) * 12f, sin(a) * 12f, 1.2f) }
        for ((n, b) in banks.withIndex()) {
            drift(b[0], b[1], b[2], 9) { x, z -> put(reeds, x, z, dice.range(0.7f, 1.15f)) }
            drift(b[0] * 0.92f, b[1] * 0.92f, b[2] * 1.3f, 5) { x, z -> put(if (n % 2 == 0) open else bud, x, z, dice.range(0.8f, 1.3f)) }
        }
        // Sheets of lotus between them, and lilies that drift across the viewer's ring.
        for (n in 0 until 16) (shift + n * 2.4f).let { a -> val r = 9.8f + n % 4 * 1.7f; drift(cos(a) * r, sin(a) * r, 1.5f, 8) { x, z -> put(if (n % 3 == 0) bud else open, x, z, dice.range(0.8f, 1.35f)) } }
        val lilies = bed("water lilies", Flowers.waterLilies())
        for (n in 0 until 20) (shift + 1 + n * 2.4f).let { a -> val r = floatArrayOf(4.4f, 6.3f, 9.4f, 7.8f, 5.2f)[n % 5]; drift(cos(a) * r, sin(a) * r, 0.9f, 9) { x, z -> put(lilies, x, z, dice.range(0.8f, 1.2f)) } }
    }

    /** A carpet under the old tree. */
    private fun Sowing.petals(count: Int) {
        val tree = items.find { it.kind == WorldKind.OLD_TREE } ?: return
        val fallen = bed("fallen petals", Flowers.fallen())
        drift(tree.x, tree.z, 2.6f, count) { x, z -> put(fallen, x, z, dice.range(0.8f, 1.3f)) }
    }

    private fun Sowing.pair(name: String, plant: (Grasses.Greens) -> Foliage) =
        bed("$name, sun", plant(Grasses.SUNNY), thinFirst = true) to bed("$name, shade", plant(Grasses.SHADED), thinFirst = true)

    private fun Sowing.lit(beds: Pair<Sowing.Bed, Sowing.Bed>, x: Float, z: Float) = light.pick(beds, x, z, dice)

    private fun Sowing.bare(x: Float, z: Float) = Noise.value(x * 0.55f + shift, 1.3f, z * 0.62f) * 0.7f + Noise.value(x * 1.7f, 5.1f, z * 1.7f + shift) * 0.3f

    companion object {
        /** Highest plant in the viewer's ring, in metres. */
        const val ANKLE = 0.12f
        /** Height allowed per metre of distance from the feet. Eyes at 1.6 m see over it from anywhere on the ring. */
        const val SIGHT = 0.25f
        /** Daisy, star and cup in the list of flowers. */
        private val LOW = intArrayOf(0, 3, 2)
        /** The star, which grows among all the others. */
        private const val SECOND = 3
    }
}
