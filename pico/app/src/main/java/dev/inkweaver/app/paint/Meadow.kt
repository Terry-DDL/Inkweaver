package dev.inkweaver.app.paint

import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FloatList
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Decides where the small plants grow. Shapes come from [Grasses], [Flowers] and [Snow]. */
internal class Meadow(
    private val light: GroundLight, private val foot: Footprint, private val items: List<WorldItem>,
    private val painter: Painter, seed: Long, private val cancel: CancelCheck,
) {
    private val dice = Dice(seed * 17 + 11)
    private val shift = dice.range(0f, 300f)
    private val beds = ArrayList<Bed>()

    /** One mesh and the copies planted so far. */
    private class Bed(val name: String, val plant: Foliage, val haze: Float, val thinFirst: Boolean) {
        val copies = FloatList(1024)
        val triangles get() = plant.triangles * (copies.size / PaintedField.STRIDE)
    }

    private fun bed(name: String, plant: Foliage, haze: Float = 0f, thinFirst: Boolean = false) = Bed(name, plant, haze, thinFirst).also { beds.add(it) }

    /** At most [triangles] over all fields. When there is less room, grass is thinned before flowers. */
    fun plant(ground: Ground, triangles: Int): List<PaintedField> {
        if (triangles <= 0) return emptyList()
        when (ground) {
            Ground.GRASS -> { grass(); flowers() }
            Ground.SNOW -> snow()
            Ground.SAND -> sand()
            Ground.WATER -> shore()
            Ground.CLOUD -> Unit
        }
        val (grass, rest) = beds.partition { it.thinFirst }
        fun share(room: Int, of: List<Bed>) = (room.toFloat() / of.sumOf { it.triangles }.coerceAtLeast(1)).coerceIn(0f, 1f)
        val keepRest = share(triangles, rest)
        val keepGrass = share(triangles - (rest.sumOf { it.triangles } * keepRest).toInt(), grass)
        return beds.mapNotNull { b ->
            cancel.check()
            val copies = thinned(b.copies, if (b.thinFirst) keepGrass else keepRest)
            if (copies.isEmpty()) null else PaintedField(b.name, b.plant.batch(painter, b.haze), copies)
        }
    }

    /** Leaves out copies evenly, so that no drift disappears as a whole. */
    private fun thinned(copies: FloatList, keep: Float): FloatArray {
        val out = FloatList(copies.size + 1)
        for (n in 0 until copies.size / PaintedField.STRIDE) if (((n + 1) * keep).toInt() > (n * keep).toInt()) {
            for (k in 0 until PaintedField.STRIDE) out.add(copies.data[n * PaintedField.STRIDE + k])
        }
        return out.data.copyOf(out.size)
    }

    // --- grounds ---

    private fun grass() {
        val sward = pair("sward", Grasses::sward)
        val tuft = pair("tuft", Grasses::tuft)
        val tall = pair("tall", Grasses::tall)
        val distant = bed("distant grass", Grasses.distant(Grasses.DISTANT), 0.1f, thinFirst = true)
        scatter(1500, { if (dice.next() < 0.6f) dice.range(4.8f, 9.2f) else near(12f) }) { x, z -> if (bare(x, z) > 0.27f) put(lit(sward, x, z), x, z, dice.range(0.85f, 1.35f)) }
        scatter(760, { near(17f) }) { x, z -> if (bare(x, z) > 0.36f) put(lit(tuft, x, z), x, z, dice.range(0.75f, 1.35f)) }
        scatter(1100, { near(16f) }) { x, z -> if (drift(x, z, 0f) > 0.6f) put(lit(tall, x, z), x, z, dice.range(0.7f, 1.2f)) }
        // Fewer and larger toward the hills, where the painted ground takes over.
        scatter(560, { between(13f, 46f) }) { x, z -> if (bare(x, z) > 0.3f) put(distant, x, z, dice.range(0.8f, 1.2f) * (1 + hypot(x, z) * 0.012f)) }
    }

    private fun flowers() {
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
        val far = bed("distant flowers", Flowers.distant(), 0.12f)
        for (n in 0 until 14) (shift + n * 2.4f).let { a -> val r = 17f + n * 1.3f; drift(cos(a) * r, sin(a) * r, 2.6f, 9) { x, z -> put(far, x, z, dice.range(0.9f, 1.5f)) } }
        val seeds = bed("seed head", Flowers.seedHead())
        scatter(70, { near(14f) }) { x, z -> put(seeds, x, z, dice.range(0.8f, 1.2f)) }
        petals(110)
    }

    private fun snow() {
        val heap = bed("snow heap", Snow.hummock())
        scatter(150, { near(22f) }) { x, z -> put(heap, x, z, dice.range(0.7f, 1.8f)) }
        val stems = bed("dry stems", Grasses.dryStems())
        scatter(420, { near(20f) }) { x, z -> if (drift(x, z, 0f) > 0.52f) put(stems, x, z, dice.range(0.6f, 1.2f)) }
        // Blades that pierce the snow where the viewer walks.
        val blades = bed("snow grass", Grasses.sward(Grasses.DRY))
        scatter(420, { near(11f) }) { x, z -> if (bare(x, z) > 0.5f) put(blades, x, z, dice.range(0.7f, 1.2f)) }
        petals(70)
    }

    private fun sand() {
        val tuft = bed("tuft", Grasses.tuft(Grasses.STRAW)); val tall = bed("tall", Grasses.tall(Grasses.STRAW)); val dry = bed("dry stems", Grasses.dryStems())
        for (n in 0 until 9) {
            val a = shift + n * 2.4f; val r = if (n % 3 == 0) 4.2f else 9.5f + n
            drift(cos(a) * r, sin(a) * r, 0.9f, 9) { x, z -> put(if (dice.next() < 0.3f) dry else if (dice.next() < 0.4f) tall else tuft, x, z, dice.range(0.7f, 1.2f)) }
        }
    }

    /** Beds at the foot of whatever stands in the water, and a few on their own. The subject keeps open water around it. */
    private fun shore() {
        val reeds = bed("reeds", Grasses.reedBed()); val open = bed("lotus", Flowers.lotusGroup(true)); val bud = bed("lotus bud", Flowers.lotusGroup(false))
        val banks = items.filter { !it.kind.airborne && it.kind != WorldKind.LOTUS && it.kind != WorldKind.REED && it.kind != WorldKind.BOAT && hypot(it.x, it.z) < 26f }
            .take(12).map { floatArrayOf(it.x, it.z, it.core + 0.7f) } +
            List(5) { n -> val a = shift + n * 1.26f; floatArrayOf(cos(a) * 12f, sin(a) * 12f, 1.2f) }
        for ((n, b) in banks.withIndex()) {
            drift(b[0], b[1], b[2], 9) { x, z -> put(reeds, x, z, dice.range(0.7f, 1.15f)) }
            drift(b[0] * 0.92f, b[1] * 0.92f, b[2] * 1.3f, 5) { x, z -> put(if (n % 2 == 0) open else bud, x, z, dice.range(0.8f, 1.3f)) }
        }
    }

    /** A carpet under the old tree. */
    private fun petals(count: Int) {
        val tree = items.find { it.kind == WorldKind.OLD_TREE } ?: return
        val fallen = bed("fallen petals", Flowers.fallen())
        drift(tree.x, tree.z, 2.6f, count) { x, z -> put(fallen, x, z, dice.range(0.8f, 1.3f)) }
    }

    // --- sowing ---

    private fun pair(name: String, plant: (Grasses.Greens) -> Foliage) =
        bed("$name, sun", plant(Grasses.SUNNY), thinFirst = true) to bed("$name, shade", plant(Grasses.SHADED), thinFirst = true)

    /** A ragged edge between light and shade. */
    private fun lit(beds: Pair<Bed, Bed>, x: Float, z: Float) = if (light.sun(x, z) + dice.range(-0.18f, 0.18f) > 0.5f) beds.first else beds.second

    private fun bare(x: Float, z: Float) = Noise.value(x * 0.55f + shift, 1.3f, z * 0.62f) * 0.7f + Noise.value(x * 1.7f, 5.1f, z * 1.7f + shift) * 0.3f
    private fun drift(x: Float, z: Float, k: Float) = Noise.value(x * 0.31f + shift + k, 9.2f, z * 0.38f + k)

    /** Even cover out to [r]. */
    private fun near(r: Float) = r * sqrt(dice.next())
    private fun between(a: Float, b: Float) = a + (b - a) * dice.next().pow(1.5f)

    private inline fun scatter(tries: Int, radius: () -> Float, sow: (Float, Float) -> Unit) {
        for (n in 0 until tries) {
            if (n % 64 == 0) cancel.check()
            val a = dice.range(0f, 2 * PI.toFloat()); val r = radius()
            sow(cos(a) * r, sin(a) * r)
        }
    }

    /** A cloud of copies, dense in the middle and longer around the subject than toward it. */
    private inline fun drift(x: Float, z: Float, wide: Float, count: Int, sow: (Float, Float) -> Unit) {
        cancel.check()
        val r = hypot(x, z).coerceAtLeast(0.1f)
        repeat(count) {
            val a = dice.range(0f, 2 * PI.toFloat()); val q = wide * dice.next().pow(0.75f)
            val along = cos(a) * q * 1.5f; val out = sin(a) * q
            sow(x + (x * out - z * along) / r, z + (z * out + x * along) / r)
        }
    }

    /** Plants a copy unless something stands there, made small enough for its place. */
    private fun put(bed: Bed, x: Float, z: Float, scale: Float) {
        val plant = bed.plant
        val s = min(scale, room(x, z, plant.reach * scale) / plant.height)
        if (s < scale * SMALLEST || items.any { blocks(it, x, z) }) return
        for (v in floatArrayOf(x, 0f, z, dice.range(0f, 2 * PI.toFloat()), s)) bed.copies.add(v)
    }

    /** How high a plant may grow here. */
    private fun room(x: Float, z: Float, reach: Float): Float {
        val r = hypot(x, z)
        if (r + reach > WorldLayout.RING_INNER && r - reach < WorldLayout.RING_OUTER) return ANKLE
        // Toward the feet plants stay below the line of sight from the ring.
        return if (r < WorldLayout.RING_INNER) (foot.distance(x, z) - reach) * SIGHT else Float.MAX_VALUE
    }

    private fun blocks(item: WorldItem, x: Float, z: Float): Boolean {
        if (item.kind.airborne) return false
        val (ix, iz) = OldTree.foot(item)
        val solid = when (item.kind) {
            WorldKind.OLD_TREE -> 0.5f
            WorldKind.PINE, WorldKind.PLUM, WorldKind.WILLOW -> 0.25f
            WorldKind.REED, WorldKind.LOTUS -> 0f
            WorldKind.ROCK, WorldKind.BAMBOO -> item.kind.core * 0.8f
            else -> item.kind.core
        }
        return hypot(x - ix, z - iz) < solid * item.scale
    }

    companion object {
        /** Highest plant in the viewer's ring, in metres. */
        const val ANKLE = 0.12f
        /** Height allowed per metre of distance from the feet. Eyes at 1.6 m see over it from anywhere on the ring. */
        const val SIGHT = 0.25f
        /** Daisy, star and cup in the list of flowers. */
        private val LOW = intArrayOf(0, 3, 2)
        /** The star, which grows among all the others. */
        private const val SECOND = 3
        private const val SMALLEST = 0.5f
    }
}
