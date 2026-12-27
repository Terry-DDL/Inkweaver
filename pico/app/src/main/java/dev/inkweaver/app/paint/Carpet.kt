package dev.inkweaver.app.paint

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/**
 * Short standing grass that goes with the person (IW-204). The ground is cut into square cells; each cell always carries
 * the same tile at the same turn, so nothing changes when the person comes back. A fixed number of copies per sector is
 * moved from the cells left behind to the cells ahead; no mesh is uploaded while walking.
 */
internal object CarpetSwitch {
    /** 0 leaves the world as it was (the default until the owner picks), 1 is the dense sample A, 2 the half-dense B. */
    @Volatile var sample = 0
}

/** One ring of the carpet: [tile] metres a side, from [inner] to [outer] metres, growing and sinking over [rim] metres. */
internal class CarpetRing(
    val tile: Float, val inner: Float, val outer: Float, val rim: Float,
    val sectors: Int, val capacity: Int, val mesh: Foliage,
    /** Calm mown-looking places lie between drifts of thick grass (sample B). */
    val drifts: Boolean = false,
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
internal class CarpetLayout(private val ring: CarpetRing, private val open: (Float, Float) -> Boolean, private val ground: (Float, Float) -> Float) {
    private val slots = Array(ring.sectors) { LongArray(ring.capacity) { NONE } }
    val copies = Array(ring.sectors) { arrayOfNulls<CarpetCopy>(ring.capacity) }
    private val free = HashMap<Long, Boolean>()

    /** Sets the carpet around a person at ([px], [pz]) and reports each copy that changed; null parks it. */
    fun follow(px: Float, pz: Float, changed: (sector: Int, slot: Int, CarpetCopy?) -> Unit) {
        val t = ring.tile
        val wanted = Array(ring.sectors) { ArrayList<Pair<Float, Long>>() }
        for (i in floor((px - ring.outer) / t).toInt()..floor((px + ring.outer) / t).toInt()) {
            for (j in floor((pz - ring.outer) / t).toInt()..floor((pz + ring.outer) / t).toInt()) {
                val x = (i + 0.5f) * t; val z = (j + 0.5f) * t
                val d = hypot(x - px, z - pz)
                if (ring.grown(d) <= 0f) continue
                val key = (i.toLong() shl 32) or (j.toLong() and 0xffffffffL)
                if (!free.getOrPut(key) { open(x, z) }) continue
                wanted[sectorOf(x - px, z - pz)].add(d to key)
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
        val tall = 0.9f + ((h ushr 7) and 15) / 15f * 0.1f
        val calm = if (ring.drifts) thickness(x, z) else 1f
        // In a calm place the tile stands lower in the ground: only the tips of the taller blades are left, as after mowing.
        // Pressing it flat instead would leave every blade lying there and look no different.
        return CarpetCopy(x, ground(x, z) - (1f - calm) * SINK, z, yaw, tall * ring.grown(d), mirrored)
    }

    private fun sectorOf(dx: Float, dz: Float) = (((atan2(dx, dz) + PI.toFloat()) / (2 * PI.toFloat()) * ring.sectors).toInt()).mod(ring.sectors)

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
        /** 83 degrees to either side: well beyond what the eyes see, so that a quick turn shows no hole. */
        const val HALF_VIEW = 1.45f
        /** Below this length of the level part of the view the person looks down at their feet (75 degrees or more). */
        const val STEEP = 0.25f
        /** What [thickness] is in a calm place. */
        const val CALM = 0.28f
        /** Metres a tile would be let into the ground if it were all calm. */
        const val SINK = 0.11f

        /** 1 in a drift of thick grass, [CALM] in a mown-looking place; about two thirds of the ground is thick. */
        fun thickness(x: Float, z: Float): Float =
            CALM + (1f - CALM) * Painter.step(DRIFT_FROM, DRIFT_FROM + 0.12f, Noise.value(x * 0.28f, 3.7f, z * 0.28f))

        private const val DRIFT_FROM = 0.34f
    }
}

/** The rings of one world, and what they may not grow on. */
class Carpet internal constructor(internal val rings: List<CarpetRing>, internal val open: List<(Float, Float) -> Boolean>, internal val ground: (Float, Float) -> Float) {
    internal companion object {
        /**
         * Thick to 3.5 m, thinner to 6 m, small clumps beyond. [sample] 1 is thick everywhere, 2 has drifts and calm
         * places. At most [LIMIT] triangles in view over all rings, and twelve draw calls.
         */
        fun rings(sample: Int): List<CarpetRing> {
            val drifts = sample == 2
            return listOf(
                CarpetRing(NEAR_TILE, 0f, 3.8f, 0.4f, 6, 9, Grasses.carpet(NEAR_TILE, 1990, 0.0076f, 0.06f, 0.18f, 1), drifts),
                CarpetRing(MID_TILE, 3.4f, 6.2f, 1.2f, 4, 10, Grasses.carpet(MID_TILE, 672, 0.0075f, 0.06f, 0.16f, 0), drifts),
                CarpetRing(FAR_TILE, 5.6f, 16f, 2.5f, 2, 52, Grasses.carpet(FAR_TILE, 72, 0.016f, 0.05f, 0.09f, 0), drifts),
            )
        }

        const val LIMIT = 115_000
        private const val NEAR_TILE = 1.2f
        private const val MID_TILE = 2f
        private const val FAR_TILE = 3f
    }
}
