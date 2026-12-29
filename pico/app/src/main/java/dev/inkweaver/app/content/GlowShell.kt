package dev.inkweaver.app.content

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The light round a thing, made from the thing's own shape: positions, how strong each is and the triangles. */
internal class GlowMesh(val positions: FloatArray, val alphas: FloatArray, val indices: IntArray)

/** Reach as a share of the width, strength, and whether the layer is turned inside out. */
private val LAYERS = listOf(
    Triple(0.12f, 0.2f, true), Triple(0.28f, 0.16f, true), Triple(0.48f, 0.12f, true), Triple(0.72f, 0.09f, true), Triple(1f, 0.06f, true),
    Triple(0.05f, 0.08f, false),
)

/**
 * A narrow soft light of [width] round the outline of the mesh, and a faint warmth on the thing itself. The layers that
 * are turned inside out show only past the thing's edge, from wherever it is seen: no ring and no disc.
 */
internal fun glowShell(positions: FloatArray, indices: IntArray, width: Float): GlowMesh {
    val count = positions.size / 3
    // Corners that share a place are pushed the same way, so that the light does not open along a hard edge.
    val places = HashMap<List<Int>, Int>()
    val place = IntArray(count) { v -> places.getOrPut(List(3) { (positions[v * 3 + it] * 10_000f).roundToInt() }) { places.size } }
    val normals = FloatArray(places.size * 3)
    for (i in indices.indices step 3) {
        val a = indices[i] * 3
        val b = indices[i + 1] * 3
        val c = indices[i + 2] * 3
        val ux = positions[b] - positions[a]
        val uy = positions[b + 1] - positions[a + 1]
        val uz = positions[b + 2] - positions[a + 2]
        val vx = positions[c] - positions[a]
        val vy = positions[c + 1] - positions[a + 1]
        val vz = positions[c + 2] - positions[a + 2]
        val n = floatArrayOf(uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx)
        for (j in 0..2) for (axis in 0..2) normals[place[indices[i + j]] * 3 + axis] += n[axis]
    }
    for (n in normals.indices step 3) {
        val long = sqrt(normals[n] * normals[n] + normals[n + 1] * normals[n + 1] + normals[n + 2] * normals[n + 2])
        if (long > 0f) for (axis in 0..2) normals[n + axis] /= long
    }
    val out = FloatArray(count * 3 * LAYERS.size)
    val alphas = FloatArray(count * LAYERS.size)
    val faces = IntArray(indices.size * LAYERS.size)
    LAYERS.forEachIndexed { layer, (reach, strength, turned) ->
        for (v in 0 until count) {
            for (axis in 0..2) {
                out[(layer * count + v) * 3 + axis] = positions[v * 3 + axis] + normals[place[v] * 3 + axis] * width * reach
            }
            alphas[layer * count + v] = strength
        }
        for (i in indices.indices) {
            val corner = i % 3
            val from = if (!turned || corner == 0) i else i + if (corner == 1) 1 else -1
            faces[layer * indices.size + i] = indices[from] + layer * count
        }
    }
    return GlowMesh(out, alphas, faces)
}
