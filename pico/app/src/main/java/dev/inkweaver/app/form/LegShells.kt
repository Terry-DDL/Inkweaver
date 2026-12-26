package dev.inkweaver.app.form

import kotlin.math.floor
import kotlin.math.sqrt

/** Position in the design's part list and original (+1) or reflected (-1) side. */
data class LegIdentity(val partIndex: Int, val side: Float)

class WalkingLeg internal constructor(val identity: LegIdentity, val limb: Limb)

/**
 * The contract of a walker's skin (IW-114): one closed shell for the trunk and one for every walking leg, all in one
 * mesh. A leg shell begins in a round head at its hip that lies inside the trunk's haunch, so the leg can turn about
 * the head's centre and never open a gap. The sculptor makes it; the bones ask it which shell a vertex is of.
 */
class LegShell(
    val identity: LegIdentity,
    /** Centre of the head and the leg's point of turning, in design space. */
    val hipX: Float, val hipY: Float, val hipZ: Float,
    val headRadius: Float,
    val field: SculptField,
)

class LegShells internal constructor(
    val trunk: SculptField,
    val legs: List<LegShell>,
    private val positions: FloatArray,
    /** Per vertex of the sculpted mesh: [TRUNK] or the index of a leg. */
    private val shell: IntArray,
    private val reach: Float,
) {
    private val cells = HashMap<Long, IntArray>().also { out ->
        val made = HashMap<Long, ArrayList<Int>>()
        for (v in shell.indices) made.getOrPut(key(at(positions[v * 3]), at(positions[v * 3 + 1]), at(positions[v * 3 + 2]))) { ArrayList() }.add(v)
        for ((k, list) in made) out[k] = list.toIntArray()
    }

    private fun at(c: Float) = floor(c / reach).toInt()
    private fun key(i: Int, j: Int, k: Int) = ((i + 4096L) shl 26) or ((j + 4096L) shl 13) or (k + 4096L)

    /** The shell of each vertex of another mesh of the same skin; [ANY] where it is no vertex of the sculpture. */
    fun of(places: FloatArray): IntArray {
        if (places.contentEquals(positions)) return shell.copyOf()
        return IntArray(places.size / 3) { v ->
            val x = places[v * 3]; val y = places[v * 3 + 1]; val z = places[v * 3 + 2]
            var best = ANY
            var near = reach * reach
            for (i in at(x) - 1..at(x) + 1) for (j in at(y) - 1..at(y) + 1) for (k in at(z) - 1..at(z) + 1) {
                for (u in cells[key(i, j, k)] ?: continue) {
                    val dx = positions[u * 3] - x; val dy = positions[u * 3 + 1] - y; val dz = positions[u * 3 + 2] - z
                    val d = dx * dx + dy * dy + dz * dz
                    if (d < near) { near = d; best = shell[u] }
                }
            }
            best
        }
    }

    /** The shell of vertex [v] of the sculpted mesh. */
    fun ofVertex(v: Int) = shell[v]

    companion object {
        const val TRUNK = -1
        const val ANY = -2
    }
}
