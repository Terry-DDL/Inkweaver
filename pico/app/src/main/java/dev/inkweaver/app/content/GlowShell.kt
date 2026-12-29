package dev.inkweaver.app.content

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The light round a thing, made from the thing's own shape: positions, how strong each is and the triangles. */
internal class GlowMesh(val positions: FloatArray, val alphas: FloatArray, val indices: IntArray)

/** Reach as a share of the width, strength, and whether the layer is turned inside out. */
private val LAYERS = listOf(
    // The thin bright line, then the narrow warm halo.
    Triple(0.16f, 0.95f, true), Triple(0.32f, 0.3f, true), Triple(0.5f, 0.18f, true), Triple(0.72f, 0.11f, true), Triple(1f, 0.07f, true),
    Triple(0.05f, 0.08f, false),
)

/** As strong as this, a layer is the bright line; fainter ones are the warm halo. */
internal const val GLOW_LINE_ALPHA = 0.9f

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

private val WARM_INK = floatArrayOf(1f, 0.42f, 0.05f)

/**
 * [colors] (four to a vertex) with the ink contour, the vertices that [extrude] (three to a vertex) pushes out, warmed
 * by [share]. All else stays.
 */
internal fun warmedContour(colors: FloatArray, extrude: FloatArray, share: Float): FloatArray {
    val out = colors.copyOf()
    for (v in 0 until minOf(colors.size / 4, extrude.size / 3)) {
        if (extrude[v * 3] == 0f && extrude[v * 3 + 1] == 0f && extrude[v * 3 + 2] == 0f) continue
        for (c in 0..2) out[v * 4 + c] += (WARM_INK[c] - out[v * 4 + c]) * share
    }
    return out
}

/** A thin frame of [halfW] by [halfH] about the origin, four closed bars [thick] each way, faces outward. */
internal fun frameShape(halfW: Float, halfH: Float, thick: Float): Pair<FloatArray, IntArray> {
    val positions = ArrayList<Float>()
    val faces = ArrayList<Int>()
    val h = thick * 0.5f
    // Corner i has x, y, z low or high by its bits 1, 2, 4.
    val box = intArrayOf(0, 2, 3, 0, 3, 1, 4, 5, 7, 4, 7, 6, 0, 1, 5, 0, 5, 4, 2, 6, 7, 2, 7, 3, 0, 4, 6, 0, 6, 2, 1, 3, 7, 1, 7, 5)
    fun bar(x0: Float, x1: Float, y0: Float, y1: Float) {
        val first = positions.size / 3
        for (i in 0 until 8) {
            positions += if (i and 1 == 0) x0 else x1
            positions += if (i and 2 == 0) y0 else y1
            positions += if (i and 4 == 0) -h else h
        }
        box.forEach { faces += first + it }
    }
    bar(-halfW - h, halfW + h, halfH - h, halfH + h)
    bar(-halfW - h, halfW + h, -halfH - h, -halfH + h)
    bar(-halfW - h, -halfW + h, -halfH + h, halfH - h)
    bar(halfW - h, halfW + h, -halfH + h, halfH - h)
    return positions.toFloatArray() to faces.toIntArray()
}
