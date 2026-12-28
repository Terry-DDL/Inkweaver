package dev.inkweaver.app.paint

import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FloatList
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.sceneryPocket
import dev.inkweaver.app.form.WorldPath
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Puts small plants and stones on any ground: chance, drifts, what is in the way, how high something may grow, and
 * the triangle limit. [Meadow], [DesertSand] and [Seabed] decide what goes where.
 */
internal class Sowing(
    private val foot: Footprint, val items: List<WorldItem>, private val paths: List<WorldPath>, private val painter: Painter, seed: Long, val cancel: CancelCheck,
    /** Highest plant between the ring and the subject. Under water the subject floats, and has no feet to measure from. */
    private val ceiling: Float = Float.MAX_VALUE,
    /** Plants and stones stand on it, however they were sown. */
    private val land: Land = Land.FLAT,
) {
    val dice = Dice(seed * 17 + 11)
    /** Differs with the seed. Turns the arrangement and shifts the noise. */
    val shift = dice.range(0f, 300f)
    private val beds = ArrayList<Bed>()
    private val scenery = items.firstOrNull()?.drawnScenery == true
    private val rock = DrawnRock(items, seed, land, cancel)

    /** One mesh and the copies planted so far. */
    class Bed(val name: String, val plant: Foliage, val haze: Float, val thinFirst: Boolean) {
        val copies = FloatList(1024)
        val triangles get() = plant.triangles * (copies.size / PaintedField.STRIDE)
    }

    fun bed(name: String, plant: Foliage, haze: Float = 0f, thinFirst: Boolean = false) = Bed(name, plant, haze, thinFirst).also { beds.add(it) }

    /** At most [triangles] over all fields. When there is less room, grass is thinned before everything else. */
    fun fields(triangles: Int): List<PaintedField> {
        val (grass, rest) = beds.partition { it.thinFirst }
        fun share(room: Int, of: List<Bed>) = (room.toFloat() / of.sumOf { it.triangles }.coerceAtLeast(1)).coerceIn(0f, 1f)
        val keepRest = share(triangles, rest)
        val keepGrass = share(triangles - (rest.sumOf { it.triangles } * keepRest).toInt(), grass)
        return beds.mapNotNull { b ->
            cancel.check()
            val copies = thinned(b.copies, if (b.thinFirst) keepGrass else keepRest)
            if (!land.flat) for (i in copies.indices step PaintedField.STRIDE) copies[i + 1] += land.height(copies[i], copies[i + 2])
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

    /** Slow noise from 0 to 1 that says where a kind gathers. */
    fun patch(x: Float, z: Float, k: Float = 0f) = Noise.value(x * 0.31f + shift + k, 9.2f, z * 0.38f + k)

    /** Even cover out to [r]. */
    fun near(r: Float) = r * sqrt(dice.next())
    fun between(a: Float, b: Float) = a + (b - a) * dice.next().pow(1.5f)

    inline fun scatter(tries: Int, radius: () -> Float, sow: (Float, Float) -> Unit) {
        for (n in 0 until tries) {
            if (n % 64 == 0) cancel.check()
            val a = dice.range(0f, 2 * PI.toFloat()); val r = radius()
            sow(cos(a) * r, sin(a) * r)
        }
    }

    /** A cloud of copies, dense in the middle and longer around the subject than toward it. */
    inline fun drift(x: Float, z: Float, wide: Float, count: Int, sow: (Float, Float) -> Unit) {
        cancel.check()
        val r = hypot(x, z).coerceAtLeast(0.1f)
        repeat(count) {
            val a = dice.range(0f, 2 * PI.toFloat()); val q = wide * dice.next().pow(0.75f)
            val along = cos(a) * q * 1.5f; val out = sin(a) * q
            sow(x + (x * out - z * along) / r, z + (z * out + x * along) / r)
        }
    }

    /** Plants a copy unless something stands there, made small enough for its place. Without a [yaw] it turns by chance. */
    fun put(bed: Bed, x: Float, z: Float, scale: Float, yaw: Float? = null) {
        if (scenery && sceneryPocket(x, z, bed.plant.reach * scale)) return
        val plant = bed.plant
        val s = min(scale, room(x, z, plant.reach * scale) / plant.height)
        if (s < scale * SMALLEST || trodden(x, z) || rock.at(x, z) || items.any { blocks(it, x, z) }) return
        for (v in floatArrayOf(x, 0f, z, yaw ?: dice.range(0f, 2 * PI.toFloat()), s)) bed.copies.add(v)
    }

    /** Stepping stones along every path, side by side with [bed]'s own small ones. */
    fun pave(bed: Bed) {
        for (p in paths) for (i in p.points.indices step 2) {
            val x = p.points[i] + dice.range(-0.06f, 0.06f); val z = p.points[i + 1] + dice.range(-0.06f, 0.06f)
            val s = dice.range(1.05f, 1.45f)
            if (scenery && sceneryPocket(x, z, bed.plant.reach * s)) continue
            if (!rock.at(x, z) && items.none { blocks(it, x, z) }) for (v in floatArrayOf(x, 0f, z, dice.range(0f, 2 * PI.toFloat()), s)) bed.copies.add(v)
        }
    }

    /** Metres from a place to the foot of what was drawn. */
    fun clear(x: Float, z: Float) = foot.distance(x, z)

    /** Whether ground is free of paths and of everything that stands on it, [margin] metres around included. */
    fun open(x: Float, z: Float, margin: Float) =
        paths.none { p -> p.points.indices.any { it % 2 == 0 && hypot(p.points[it] - x, p.points[it + 1] - z) < p.width / 2 + margin } } &&
            !rock.at(x, z) && items.none { blocks(it, x, z, margin) }

    private fun trodden(x: Float, z: Float) = paths.any { p -> p.points.indices.any { it % 2 == 0 && hypot(p.points[it] - x, p.points[it + 1] - z) < p.width / 2 } }

    /** How high a plant may grow here. */
    private fun room(x: Float, z: Float, reach: Float): Float {
        val r = hypot(x, z)
        if (r + reach > WorldLayout.RING_INNER && r - reach < WorldLayout.RING_OUTER) return Meadow.ANKLE
        // Toward the feet plants stay below the line of sight from the ring.
        return if (r < WorldLayout.RING_INNER) min((foot.distance(x, z) - reach) * Meadow.SIGHT, ceiling) else Float.MAX_VALUE
    }

    private fun blocks(item: WorldItem, x: Float, z: Float, margin: Float = 0f): Boolean {
        // A drawn mountain is stretched to what was drawn: [rock] knows where it stands, no circle does.
        if (item.kind.airborne || item.drawnScenery && item.kind == WorldKind.MOUNTAIN) return false
        val (ix, iz) = OldTree.foot(item)
        val solid = when (item.kind) {
            WorldKind.OLD_TREE -> 0.5f
            WorldKind.PINE, WorldKind.PLUM, WorldKind.WILLOW -> 0.25f
            WorldKind.REED, WorldKind.LOTUS, WorldKind.GATE -> 0f
            WorldKind.ROCK, WorldKind.BAMBOO -> item.kind.core * 0.8f
            else -> item.kind.core
        }
        return hypot(x - ix, z - iz) < solid * item.scale + if (solid > 0f) margin else 0f
    }

    private companion object {
        const val SMALLEST = 0.5f
    }
}

/**
 * The ground that the drawn mountains take: where their own triangles stand more than an ankle above it. Grass runs
 * over the paper-thin foot and ends in the rock.
 */
internal class DrawnRock(items: List<WorldItem>, seed: Long, land: Land, cancel: CancelCheck) {
    private val cells = HashSet<Long>()

    init {
        if (items.any { it.drawnScenery && it.kind == WorldKind.MOUNTAIN }) for (p in placedItems(items, seed)) {
            val item = p.item
            if (!item.drawnScenery || item.kind != WorldKind.MOUNTAIN) continue
            cancel.check()
            val c = cos(item.yaw) * item.scale; val s = sin(item.yaw) * item.scale
            for (piece in WorldKit.build(item.kind, p.variant, 1, p.seed, drawn = true).pieces) {
                val v = piece.mesh.positions
                val at = FloatArray(v.size)
                for (i in v.indices step 3) {
                    at[i] = (v[i] * c + v[i + 2] * s) * item.widthScale + item.x
                    at[i + 1] = item.y + v[i + 1] * item.scale * item.heightScale
                    at[i + 2] = (v[i + 2] * c - v[i] * s) * item.depthScale + item.z
                }
                val t = piece.mesh.indices
                for (n in t.indices step 3) cover(at, t[n] * 3, t[n + 1] * 3, t[n + 2] * 3, land)
            }
        }
    }

    fun at(x: Float, z: Float) = cells.isNotEmpty() && key(floor(x / CELL).toInt(), floor(z / CELL).toInt()) in cells

    /** Marks the cells whose middle lies under the triangle where it is higher than an ankle. */
    private fun cover(v: FloatArray, a: Int, b: Int, c: Int, land: Land) {
        val den = (v[b + 2] - v[c + 2]) * (v[a] - v[c]) + (v[c] - v[b]) * (v[a + 2] - v[c + 2])
        if (abs(den) < 1e-9f) return
        for (i in floor(minOf(v[a], v[b], v[c]) / CELL).toInt()..floor(maxOf(v[a], v[b], v[c]) / CELL).toInt()) {
            for (k in floor(minOf(v[a + 2], v[b + 2], v[c + 2]) / CELL).toInt()..floor(maxOf(v[a + 2], v[b + 2], v[c + 2]) / CELL).toInt()) {
                val x = (i + 0.5f) * CELL; val z = (k + 0.5f) * CELL
                val p = ((v[b + 2] - v[c + 2]) * (x - v[c]) + (v[c] - v[b]) * (z - v[c + 2])) / den
                val q = ((v[c + 2] - v[a + 2]) * (x - v[c]) + (v[a] - v[c]) * (z - v[c + 2])) / den
                if (p < 0f || q < 0f || p + q > 1f) continue
                val high = p * v[a + 1] + q * v[b + 1] + (1f - p - q) * v[c + 1]
                if (high - land.height(x, z) > Meadow.ANKLE) cells.add(key(i, k))
            }
        }
    }

    private fun key(i: Int, k: Int) = i.toLong() shl 32 or (k.toLong() and 0xffffffffL)

    private companion object {
        const val CELL = 0.3f
    }
}
