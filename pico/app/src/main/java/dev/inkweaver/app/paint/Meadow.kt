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
            Ground.GRASS -> { pave(bed("flat stones", Stones.slab())); if (CarpetSwitch.sample != 0) underfoot(); grass(); flowers() }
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
        // IW-64 Step 3: nature grows in drifts anchored to trees/rocks/buildings; leave at least a third of the meadow quiet.
        val anchors = items.filter { !it.kind.airborne && !it.kind.schooling && it.kind != WorldKind.MOUNTAIN && hypot(it.x, it.z) < 26f }
        for (a in anchors.take(18)) {
            val wide = maxOf(1.2f, a.core * 1.45f)
            drift(a.x, a.z, wide, 22) { x, z -> put(lit(sward, x, z), x, z, dice.range(0.85f, 1.35f)) }
            drift(a.x, a.z, wide * 0.9f, 12) { x, z -> put(lit(tuft, x, z), x, z, dice.range(0.75f, 1.35f)) }
            drift(a.x, a.z, wide * 0.85f, 8) { x, z -> put(lit(tall, x, z), x, z, dice.range(0.7f, 1.25f)) }
        }
        // Lower-left generous drift leading the eye to the subject, plus quiet low foreground tufts/stones on the right for the first 5 m.
        val fgSpots = listOf(Triple(-2.3f, 4.0f, 0.95f), Triple(-1.85f, 3.15f, 0.9f), Triple(-1.55f, 2.4f, 0.8f))
        for ((fx, fz, fw) in fgSpots) {
            drift(fx, fz, fw, 26) { x, z -> if (hypot(x, z) < 5.15f) put(lit(sward, x, z), x, z, dice.range(0.95f, 1.45f)) }
            drift(fx, fz, fw * 0.95f, 18) { x, z -> if (hypot(x, z) < 5.15f) put(lit(tall, x, z), x, z, dice.range(0.85f, 1.35f)) }
            drift(fx, fz, fw * 0.9f, 12) { x, z -> if (hypot(x, z) < 5.15f) put(lit(tuft, x, z), x, z, dice.range(0.9f, 1.4f)) }
        }
        val pebbles = bed("gravel", Stones.gravel())
        for ((rx, rz, rw) in listOf(Triple(1.55f, 4.1f, 0.9f), Triple(2.35f, 3.4f, 0.85f), Triple(0.55f, 4.55f, 0.75f))) {
            drift(rx, rz, rw, 10) { x, z -> if (hypot(x, z) in 1.6f..5.35f) put(lit(tuft, x, z), x, z, dice.range(0.65f, 1.05f)) }
            drift(rx, rz, rw * 0.85f, 6) { x, z -> if (hypot(x, z) in 1.6f..5.35f) put(pebbles, x, z, dice.range(0.65f, 1.25f)) }
        }
        scatter(820, { if (dice.next() < 0.6f) dice.range(4.8f, 9.2f) else near(12f) }) { x, z -> if (bare(x, z) > 0.48f) put(lit(sward, x, z), x, z, dice.range(0.85f, 1.35f)) }
        scatter(420, { near(17f) }) { x, z -> if (bare(x, z) > 0.56f) put(lit(tuft, x, z), x, z, dice.range(0.75f, 1.35f)) }
        scatter(520, { near(16f) }) { x, z -> if (patch(x, z) > 0.68f) put(lit(tall, x, z), x, z, dice.range(0.7f, 1.2f)) }
        // Fewer and larger toward the hills, where the painted ground takes over.
        scatter(400, { between(13f, 46f) }) { x, z -> if (bare(x, z) > 0.44f) put(distant, x, z, dice.range(0.8f, 1.2f) * (1 + hypot(x, z) * 0.012f)) }
    }

    /** What the painted ground no longer draws as if it stood: a few real pebbles and flowers near the start (IW-204). */
    private fun Sowing.underfoot() {
        val pebble = bed("near gravel", Stones.gravel()); val bloom = bed("near flowers", Flowers.star())
        scatter(40, { between(0.8f, 7f) }) { x, z -> put(pebble, x, z, dice.range(0.5f, 1f)) }
        scatter(50, { between(1f, 8f) }) { x, z -> if (patch(x, z, 4f) > 0.45f) put(bloom, x, z, dice.range(0.6f, 0.9f)) }
    }

    private fun Sowing.flowers() {
        // IW-64 Step 3: at most two flower colours/species per world (cohesive shan shui pair), clustered near trees/stones rather than confetti.
        val pairPick = when ((shift.toInt() and 0x7fffffff) % 3) {
            0 -> listOf(bed("daisy", Flowers.daisy()), bed("star", Flowers.star()))
            1 -> listOf(bed("spike", Flowers.spike()), bed("star", Flowers.star()))
            else -> listOf(bed("daisy", Flowers.daisy()), bed("cup", Flowers.cup()))
        }
        val main = pairPick[0]
        val accent = pairPick[1]
        val anchors = items.filter { !it.kind.airborne && !it.kind.schooling && it.kind != WorldKind.MOUNTAIN && hypot(it.x, it.z) < 22f }
        for ((n, a) in anchors.take(8).withIndex()) {
            val wide = maxOf(1.0f, a.core * 1.1f)
            val chosen = if (n % 3 == 0) accent else main
            drift(a.x, a.z, wide, 20) { x, z -> put(chosen, x, z, dice.range(0.9f, 1.45f)) }
        }
        // Feathered foreground flower drift tapering naturally toward the rim instead of a hard patch edge.
        for ((idx, spot) in listOf(-2.25f to 3.9f, -1.75f to 3.05f, -1.5f to 2.35f).withIndex()) {
            val (fx, fz) = spot
            val bloom = if (idx == 1) accent else main
            drift(fx, fz, 1.35f, 34) { x, z ->
                val edge = hypot(x - fx, z - fz) / 1.35f
                if (hypot(x, z) < 5.35f && dice.next() < (1.08f - edge * 0.85f)) {
                    put(bloom, x, z, dice.range(0.75f, 1.45f) * (1f - edge * 0.25f))
                }
            }
        }
        // Only a few quiet ring-side drifts of the secondary species (low enough for the walking circle).
        for (n in 0 until 4) (shift + 0.9f + n * 1.55f).let { a -> drift(cos(a) * 7f, sin(a) * 7f, 0.85f, 7) { x, z -> put(accent, x, z, 0.9f) } }
        val far = bed("distant flowers", Flowers.distant(), 0.12f)
        for (n in 0 until 7) (shift + n * 2.4f).let { a -> val r = 18f + n * 1.5f; drift(cos(a) * r, sin(a) * r, 2.4f, 8) { x, z -> put(far, x, z, dice.range(0.9f, 1.4f)) } }
        val seeds = bed("seed head", Flowers.seedHead())
        scatter(40, { near(14f) }) { x, z -> if (patch(x, z) > 0.62f) put(seeds, x, z, dice.range(0.8f, 1.2f)) }
        petals(110)
    }

    private fun Sowing.snow() {
        val heap = bed("snow heap", Snow.hummock())
        // Keep low wind-blown snow drifts past the immediate viewer foreground so no disc sits in front of the camera.
        scatter(55, { near(22f) }) { x, z -> if (hypot(x, z) > 5.8f) put(heap, x, z, dice.range(0.7f, 1.3f)) }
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
    }
}
