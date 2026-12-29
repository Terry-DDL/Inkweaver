package dev.inkweaver.app.paint

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Standing grass (IW-204, IW-220). Near the person a carpet goes with them: the ground is cut into square cells, each
 * always carries the same tile at the same turn, and a fixed number of copies per sector moves from the cells left behind
 * to the cells ahead. Farther off, where one looks along the ground, low ribbons of [Ribbons] stand one behind the other.
 */

/** One ring of the carpet: [tile] metres a side, from [inner] to [outer] metres, growing and sinking over [rim] metres. */
internal class CarpetRing(
    val tile: Float, val inner: Float, val outer: Float, val rim: Float,
    val sectors: Int, val capacity: Int, val mesh: Foliage,
) {
    /** Height of the grass at [d] metres from the person, 0 to 1, in tenths so that standing still writes nothing. */
    fun grown(d: Float): Float {
        val out = ((outer - d) / rim).coerceIn(0f, 1f)
        val into = if (inner <= 0f) 1f else ((d - inner) / rim + 1f).coerceIn(0f, 1f)
        return ceil(out * into * 10f) / 10f
    }
}

/** Where one copy stands. [height] stretches it upward only, so that a small one does not leave floor around it. */
internal data class CarpetCopy(val x: Float, val y: Float, val z: Float, val yaw: Float, val height: Float, val mirrored: Boolean)

/** Which copy of each sector stands in which cell, as the person moves. */
internal class CarpetLayout(
    private val ring: CarpetRing, private val open: (Float, Float) -> Boolean, private val ground: (Float, Float) -> Float,
    /** Metres from a place to the foot of what was drawn. */
    private val clear: (Float, Float) -> Float = { _, _ -> Float.MAX_VALUE },
) {
    private val slots = Array(ring.sectors) { LongArray(ring.capacity) { NONE } }
    val copies = Array(ring.sectors) { arrayOfNulls<CarpetCopy>(ring.capacity) }
    private val free = HashMap<Long, Boolean>()
    private var cachedMinX = 0
    private var cachedMaxX = -1
    private var cachedMinZ = 0
    private var cachedMaxZ = -1

    /** Sets the carpet around a person at ([px], [pz]) and reports each copy that changed; null parks it. */
    fun follow(px: Float, pz: Float, changed: (sector: Int, slot: Int, CarpetCopy?) -> Unit) {
        val t = ring.tile
        val minX = floor((px - ring.outer) / t).toInt()
        val maxX = floor((px + ring.outer) / t).toInt()
        val minZ = floor((pz - ring.outer) / t).toInt()
        val maxZ = floor((pz + ring.outer) / t).toInt()
        if (minX != cachedMinX || maxX != cachedMaxX || minZ != cachedMinZ || maxZ != cachedMaxZ) {
            free.keys.removeAll { key -> (key shr 32).toInt() !in minX..maxX || key.toInt() !in minZ..maxZ }
            cachedMinX = minX; cachedMaxX = maxX
            cachedMinZ = minZ; cachedMaxZ = maxZ
        }
        val wanted = Array(ring.sectors) { ArrayList<Pair<Float, Long>>() }
        for (i in minX..maxX) {
            for (j in minZ..maxZ) {
                val x = (i + 0.5f) * t; val z = (j + 0.5f) * t
                val d = hypot(x - px, z - pz)
                if (ring.grown(d) <= 0f) continue
                val key = (i.toLong() shl 32) or (j.toLong() and 0xffffffffL)
                if (!free.getOrPut(key) { open(x, z) }) continue
                wanted[sectorOf(x - px, z - pz, ring.sectors)].add(d to key)
            }
        }
        for (s in 0 until ring.sectors) {
            // The nearest first, should a sector ever hold more cells than it has copies.
            val cells = wanted[s].sortedBy { it.first }.take(ring.capacity).associate { it.second to it.first }
            val held = HashSet<Long>()
            for (n in 0 until ring.capacity) if (slots[s][n] in cells) held.add(slots[s][n]) else slots[s][n] = NONE
            val fresh = cells.keys.filter { it !in held }.iterator()
            for (n in 0 until ring.capacity) {
                if (slots[s][n] == NONE && fresh.hasNext()) slots[s][n] = fresh.next()
                val key = slots[s][n]
                val copy = if (key == NONE) null else copy(key, cells.getValue(key))
                if (copy != copies[s][n]) { copies[s][n] = copy; changed(s, n, copy) }
            }
        }
    }

    private fun copy(key: Long, d: Float): CarpetCopy {
        val i = (key shr 32).toInt(); val j = key.toInt()
        val x = (i + 0.5f) * ring.tile; val z = (j + 0.5f) * ring.tile
        val h = (i * 73856093) xor (j * 19349663)
        // The wind is one for the whole meadow, so a tile is never turned about; it is mirrored across the wind instead.
        val mirrored = (h ushr 3) and 1 == 1
        val yaw = (((h ushr 4) and 7) / 7f - 0.5f) * 0.24f
        // Tall in a drift and low beside it, and low round what was drawn, so that a small being is seen whole.
        val drift = 0.72f + 0.36f * Sward.drift(x, z) + ((h ushr 7) and 15) / 15f * 0.06f
        val free = LOW + (1f - LOW) * Painter.step(0.1f, 1f, clear(x, z) - ring.tile / 2)
        return CarpetCopy(x, ground(x, z), z, yaw, drift * free * ring.grown(d), mirrored)
    }

    /** Whether any of sector [s] can be seen by a head turned toward ([ax], [az]). */
    fun seen(s: Int, ax: Float, az: Float): Boolean {
        // Looking nearly straight down shows the grass all round the feet, and nothing farther off.
        if (hypot(ax, az) < STEEP) return ring.inner <= 0f
        val middle = (s + 0.5f) / ring.sectors * 2 * PI.toFloat() - PI.toFloat()
        var off = abs(middle - atan2(ax, az))
        if (off > PI.toFloat()) off = 2 * PI.toFloat() - off
        return off - PI.toFloat() / ring.sectors <= HALF_VIEW
    }

    companion object {
        private const val NONE = Long.MIN_VALUE
        fun sectorOf(dx: Float, dz: Float, sectors: Int) = (((atan2(dx, dz) + PI.toFloat()) / (2 * PI.toFloat()) * sectors).toInt()).mod(sectors)
        /** 83 degrees to either side: well beyond what the eyes see, so that a quick turn shows no hole. */
        const val HALF_VIEW = 1.45f
        /** Below this length of the level part of the view the person looks down at their feet (75 degrees or more). */
        const val STEEP = 0.25f
        /** How much of its height the carpet keeps at the foot of what was drawn. */
        const val LOW = 0.4f
    }
}

/** The inputs that affect placement and visibility. Head height does not affect the horizontal culling. */
internal class CarpetFrame {
    private var laidX = Float.NaN
    private var laidZ = Float.NaN
    private var viewX = Float.NaN
    private var viewZ = Float.NaN
    private var lookX = Float.NaN
    private var lookZ = Float.NaN
    private var rise = Float.NaN

    fun needsLay(x: Float, z: Float): Boolean {
        if (x == laidX && z == laidZ) return false
        return laidX.isNaN() || hypot(x - laidX, z - laidZ) >= STEP
    }

    fun laid(x: Float, z: Float) {
        laidX = x; laidZ = z
    }

    fun needsVisibility(x: Float, z: Float, ax: Float, az: Float, height: Float): Boolean {
        if (x == viewX && z == viewZ && ax == lookX && az == lookZ && height == rise) return false
        viewX = x; viewZ = z; lookX = ax; lookZ = az; rise = height
        return true
    }

    private companion object {
        /** Metres the person moves before the carpet is set again. */
        const val STEP = 0.2f
    }
}

/** The rings and ribbons of one world, and what they may not grow on. */
class Carpet internal constructor(
    internal val rings: List<CarpetRing>, internal val open: List<(Float, Float) -> Boolean>, internal val ground: (Float, Float) -> Float,
    internal val clear: (Float, Float) -> Float = { _, _ -> Float.MAX_VALUE },
    internal val ribbonMeshes: List<RibbonMesh> = emptyList(),
) {
    // Batch preparation uses this same order to pair the uploaded meshes with their culling bounds.
    internal val ribbons: List<Foliage> = ribbonMeshes.map { it.mesh }

    internal companion object {
        /**
         * Thick to 3.5 m and thinner to 6 m; the ribbons go on from there. At most [LIMIT] triangles in view over the
         * rings and ribbons, and sixteen draw calls.
         */
        fun rings(): List<CarpetRing> = listOf(
            CarpetRing(NEAR_TILE, 0f, 3.8f, 0.4f, 6, 8, Grasses.carpet(NEAR_TILE, 2120, 0.0076f, 0.06f, 0.18f, 1).asMeadow()),
            CarpetRing(MID_TILE, 3.4f, 6.2f, 1.2f, 4, 10, Grasses.carpet(MID_TILE, 672, 0.0075f, 0.06f, 0.16f, 0).asMeadow()),
        )

        const val LIMIT = 125_000
        private const val NEAR_TILE = 1.2f
        private const val MID_TILE = 2f
    }
}

internal class RibbonMesh(val sector: Int, val mesh: Foliage) {
    // One box across an entire sector includes a lot of empty ground. Bound smaller patches
    // of the same uploaded mesh and include every vertex of each assigned triangle.
    private val bounds = run {
        val patches = HashMap<Long, PatchBounds>()
        val positions = mesh.positions
        for (i in mesh.indices.indices step 3) {
            val first = mesh.indices[i] * 3
            val x = floor(positions[first] / UNDERFOOT).toInt()
            val z = floor(positions[first + 2] / UNDERFOOT).toInt()
            val key = (x.toLong() shl 32) or (z.toLong() and 0xffffffffL)
            val patch = patches.getOrPut(key) { PatchBounds() }
            for (j in i until i + 3) {
                val vertex = mesh.indices[j] * 3
                patch.include(positions[vertex], positions[vertex + 2])
            }
        }
        patches.values.toTypedArray()
    }

    fun seen(px: Float, pz: Float, ax: Float, az: Float): Boolean {
        val steep = ax * ax + az * az < CarpetLayout.STEEP * CarpetLayout.STEEP
        val frontX = ax * SIN_VIEW
        val frontZ = az * SIN_VIEW
        val sideX = az * COS_VIEW
        val sideZ = -ax * COS_VIEW
        for (box in bounds) {
            if (box.underfoot(px, pz)) return true
            // Skip a patch only when its whole box is outside a side of the view wedge.
            if (!steep &&
                box.support(px, pz, ax, az) >= 0f &&
                box.support(px, pz, frontX - sideX, frontZ - sideZ) >= 0f &&
                box.support(px, pz, frontX + sideX, frontZ + sideZ) >= 0f
            ) return true
        }
        return false
    }

    private class PatchBounds {
        private var minX = Float.POSITIVE_INFINITY
        private var maxX = Float.NEGATIVE_INFINITY
        private var minZ = Float.POSITIVE_INFINITY
        private var maxZ = Float.NEGATIVE_INFINITY

        fun include(x: Float, z: Float) {
            minX = minOf(minX, x); maxX = maxOf(maxX, x)
            minZ = minOf(minZ, z); maxZ = maxOf(maxZ, z)
        }

        fun underfoot(px: Float, pz: Float): Boolean {
            val dx = px.coerceIn(minX, maxX) - px
            val dz = pz.coerceIn(minZ, maxZ) - pz
            return dx * dx + dz * dz <= UNDERFOOT * UNDERFOOT
        }

        fun support(px: Float, pz: Float, nx: Float, nz: Float): Float =
            ((if (nx >= 0f) maxX else minX) - px) * nx + ((if (nz >= 0f) maxZ else minZ) - pz) * nz
    }

    private companion object {
        const val UNDERFOOT = 2.5f
        /** 66 degrees on each side includes head-turn margin beyond the view. */
        const val HALF_VIEW = 1.15f
        val SIN_VIEW = sin(HALF_VIEW)
        val COS_VIEW = cos(HALF_VIEW)
    }
}

/**
 * Loose tufts of narrow bent grass from about 4 m round where the person starts, gathered in drifts with gaps between
 * them, thinner, lower and nearer to the ground's colour with distance, until only the painted ground is left. One mesh
 * for each sector, so that they fill the view in few draw calls.
 */
internal object Ribbons {
    const val SECTORS = 6
    /** Where the person starts; the tufts lie round this place, not round the middle of the world. */
    const val HOME_X = 0f
    const val HOME_Z = 7f
    /** Closer to it there is carpet alone; from [NEAR_END] the tufts stand farther apart, and at [END] they stop. */
    const val START = 3.2f
    const val NEAR_END = 12f
    const val END = 27f

    /**
     * [open] says whether grass may stand at a place, [room] how high; [ground] is the height of the land and [colour] the
     * sRGB colour the ground has there. [light] points to the sun, or to the moon at [night].
     */
    fun meshes(
        seed: Long, open: (Float, Float) -> Boolean, room: (Float, Float) -> Float, ground: (Float, Float) -> Float,
        light: FloatArray? = null, night: Boolean = false, colour: (Float, Float) -> FloatArray,
    ): List<RibbonMesh> {
        val out = List(SECTORS) { FoliageBuilder() }
        val d = Dice(seed * 31 + 7)
        // A low sun shines through the tips; a high one only brightens them.
        val low = if (light == null) 0f else 1f - Painter.step(0.2f, 0.8f, light[1])
        val n = ceil(END / CELL).toInt()
        for (i in -n until n) for (j in -n until n) {
            // Anywhere in its cell, so that no row shows along a hill.
            val rx = (i + d.range(0f, 1f)) * CELL; val rz = (j + d.range(0f, 1f)) * CELL
            val chance = d.next()
            val r = hypot(rx, rz)
            if (r < START || r >= END) continue
            val x = HOME_X + rx; val z = HOME_Z + rz
            val drift = Sward.drift(x, z)
            // Drifts and gaps of a few metres, over the wider drifts of tall and low grass.
            val gap = Painter.step(0.3f, 0.6f, Noise.value(x * 0.45f + 11f, 4.2f, z * 0.6f + 5f))
            val thin = 1f - 0.7f * Painter.step(NEAR_END, END - 3f, r)
            if (chance >= FULL * thin * (0.25f + 0.75f * gap) * (0.55f + 0.7f * drift)) continue
            val into = out[CarpetLayout.sectorOf(rx, rz, SECTORS)]
            val far = Painter.step(10f, END - 3f, r)
            val tall = Painter.mix(LOW, TALL, drift * d.range(0.4f, 1f)) * d.range(0.55f, 1.35f) * (1f - 0.55f * far)
            // A cloud's shade or the light between two clouds, many metres wide.
            val cloud = 0.78f + 0.44f * Painter.step(0.3f, 0.7f, Noise.value(x * 0.07f + 3f, 9.1f, z * 0.09f + 17f))
            // Most tufts bend with the one wind, toward +x, each by its own measure.
            val bend = d.range(-0.9f, 0.9f)
            val blades = 4 + (d.next() * 5).toInt().coerceAtMost(4)
            for (b in 0 until blades) {
                val q = d.range(0f, 2 * PI.toFloat()); val out0 = SPREAD * sqrt(d.next())
                val px = x + cos(q) * out0; val pz = z + sin(q) * out0
                val a = bend + d.range(-1.1f, 1.1f)
                val face = d.range(0f, PI.toFloat())
                val share = d.range(0.45f, 1f); val reach = d.range(0.2f, 0.75f); val half = d.range(0.8f, 1.25f) * WIDTH / 2
                val pr = hypot(px - HOME_X, pz - HOME_Z)
                val edge = Painter.step(START, START + 1f, pr) * (1f - Painter.step(END - 6f, END, pr))
                val h = minOf(tall * share * edge, room(px, pz))
                if (h < 0.04f || pr < START || !open(px, pz)) continue
                val dx = cos(a); val dz = sin(a)
                // 0 turned from the light, 1 toward it.
                val facing = if (light == null) 0.5f else Painter.step(-0.5f, 0.8f, dx * light[0] + dz * light[2])
                val under = colour(px, pz)
                val tip = tipColour(under, drift, facing, low, night, cloud, 1f - 0.7f * far)
                val root = FloatArray(3) { under[it] * Painter.mix(ROOT[it], 1f, far) }
                val mid = FoliageBuilder.blend(root, tip, 0.5f)
                val sx = -sin(face) * half; val sz = cos(face) * half
                val y = ground(px, pz)
                val lean = h * reach
                val l = into.vertex(px - sx, ground(px - sx, pz - sz) - 0.01f, pz - sz, root, 0.4f)
                val rr = into.vertex(px + sx, ground(px + sx, pz + sz) - 0.01f, pz + sz, root, 0.4f)
                // Rises first and then bows over, so that no blade is a straight tooth.
                val m = into.vertex(px + dx * lean * 0.3f + sx * 0.7f, y + h * 0.78f, pz + dz * lean * 0.3f + sz * 0.7f, mid, 0.35f)
                val t = into.vertex(px + dx * lean, y + h, pz + dz * lean, tip, 0.25f)
                into.triangle(l, rr, m); into.triangle(l, m, t)
            }
        }
        return out.mapIndexedNotNull { sector, builder -> builder.build()?.let { RibbonMesh(sector, it.asMeadow()) } }
    }

    /**
     * The colour of a tip over ground of colour [under]: always made from the ground's own, so that no mood turns the
     * grass into a lamp. [keep] is how much of its difference is left this far off.
     */
    private fun tipColour(under: FloatArray, drift: Float, facing: Float, low: Float, night: Boolean, cloud: Float, keep: Float): FloatArray {
        val lit = FloatArray(3) { under[it] * Painter.mix(if (night) NIGHT_DARK[it] else DARK[it], if (night) NIGHT_PALE[it] else PALE[it], drift) }
        if (night) {
            val silver = 0.45f * facing * facing * facing * Painter.step(0.9f, 1.15f, cloud)
            for (k in 0..2) lit[k] = Painter.mix(lit[k], SILVER[k], silver)
        } else {
            for (k in 0..2) lit[k] *= Painter.mix(1f, WARM[k], facing * (0.45f + 0.55f * low))
        }
        return FloatArray(3) { (under[it] + (lit[it] * cloud - under[it]) * keep).coerceIn(0f, 1f) }
    }

    /** Metres between places where a tuft may stand, the share of them taken where it is thickest, and its size. */
    private const val CELL = 0.53f
    private const val FULL = 0.86f
    private const val SPREAD = 0.11f
    private const val WIDTH = 0.026f
    /** How high the tufts stand beside a drift and in one. */
    private const val LOW = 0.2f
    private const val TALL = 0.56f
    private val ROOT = floatArrayOf(0.8f, 0.9f, 0.98f)
    private val PALE = floatArrayOf(1.5f, 1.42f, 1.14f)
    private val DARK = floatArrayOf(0.86f, 0.98f, 1.02f)
    private val WARM = floatArrayOf(1.2f, 1.08f, 0.82f)
    private val NIGHT_PALE = floatArrayOf(1.1f, 1.32f, 1.45f)
    private val NIGHT_DARK = floatArrayOf(0.82f, 0.94f, 1.06f)
    private val SILVER = Painter.rgb(0x8298a8)
}

/** What grows where, for the painted ground, the carpet, the ribbons and the flowers alike. The wind blows toward +x. */
internal object Sward {
    /** 1 in a drift of tall pale grass, 0 where it is low and dark. */
    fun drift(x: Float, z: Float): Float = Painter.step(0.38f, 0.64f, Noise.value(x * 0.13f + 31f, 2.6f, z * 0.2f + 7f))

    /** Factors on the colour of grass ground: strokes and patches along the wind, longer and wider with distance. */
    fun tint(x: Float, z: Float, out: FloatArray = FloatArray(3)): FloatArray {
        val r = hypot(x, z)
        fun stroke(long: Float, wide: Float) = Noise.value(x / long, 6.3f, z / wide) - 0.5f
        var k = Painter.mix(stroke(1.6f, 0.4f), stroke(4f, 1.1f), Painter.step(14f, 28f, r))
        k = Painter.mix(k, stroke(11f, 3f), Painter.step(40f, 70f, r))
        k *= Painter.step(2.5f, 7f, r)
        val d = (drift(x, z) - 0.5f) * Painter.step(2.5f, 7f, r)
        val bright = 1f + 0.46f * k + 0.08f * d
        out[0] = bright + 0.07f * d
        out[1] = bright
        out[2] = bright - 0.07f * d
        return out
    }
}
