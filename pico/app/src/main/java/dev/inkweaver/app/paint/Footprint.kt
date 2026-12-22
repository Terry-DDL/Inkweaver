package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormMesh
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Where a sculpture touches or nearly touches the ground, on a coarse grid. Plants and its shadow both use it. */
internal class Footprint(meshes: List<FormMesh>) {
    class Cell(val column: Int, val row: Int, /** 1 on the ground, falling with height. */ val closeness: Float)

    val cells: List<Cell>
    private val feet: FloatArray

    init {
        val found = HashMap<Pair<Int, Int>, Float>()
        for (m in meshes) for (i in m.positions.indices step 3) {
            val y = max(m.positions[i + 1], 0f)
            if (y > HIGHEST) continue
            found.merge(floor(m.positions[i] / SIZE).toInt() to floor(m.positions[i + 2] / SIZE).toInt(), exp(-y * 1.7f), ::max)
        }
        cells = found.map { (at, w) -> Cell(at.first, at.second, w) }.sortedWith(compareBy({ it.column }, { it.row }))
        feet = cells.filter { it.closeness > LOW }.flatMap { listOf((it.column + 0.5f) * SIZE, (it.row + 0.5f) * SIZE) }.toFloatArray()
    }

    /** Horizontal distance to the nearest part of the sculpture within half a metre of the ground. */
    fun distance(x: Float, z: Float): Float {
        var best = Float.MAX_VALUE
        for (i in feet.indices step 2) best = min(best, hypot(x - feet[i], z - feet[i + 1]))
        return max(0f, best - SIZE * 0.71f)
    }

    companion object {
        const val SIZE = 0.22f
        private const val HIGHEST = 2.5f
        private const val LOW = 0.42f
    }
}
