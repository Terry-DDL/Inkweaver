package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FloatList
import dev.inkweaver.app.form.IntList
import kotlin.math.abs
import kotlin.math.sqrt

/** Growing vertices and triangles of one batch. */
internal class BatchBuffer(
    val texture: PaintTexture, val layer: PaintLayer,
    val transparent: Boolean = false, val twoSided: Boolean = false, val sways: Boolean = false,
) {
    private val positions = FloatList(4096)
    private val uvs = FloatList(4096)
    private val colors = FloatList(4096)
    private val inks = FloatList(4096)
    private val indices = IntList(4096)
    private var contourBase: FloatList? = null
    private var contourExtrude: FloatList? = null
    private var contourRefDist = 0f
    private var contourTrueSize = 0f
    val vertexCount get() = positions.size / 3
    val triangleCount get() = indices.size / 3

    /** Copies vertex [v] of the given arrays, whose colours hold four floats. */
    fun vertex(p: FloatArray, v: Int, s: Float, t: Float, paint: Paint): Int {
        for (k in 0..2) positions.add(p[v * 3 + k])
        uvs.add(s); uvs.add(t)
        for (k in 0..3) { colors.add(paint.color[v * 4 + k]); inks.add(paint.ink[v * 4 + k]) }
        return vertexCount - 1
    }

    fun triangle(a: Int, b: Int, c: Int) {
        indices.add(a); indices.add(b); indices.add(c)
    }

    fun build(): PaintedBatch? = if (indices.size == 0) null else PaintedBatch(
        texture, layer,
        positions.data.copyOf(positions.size), uvs.data.copyOf(uvs.size),
        colors.data.copyOf(colors.size), inks.data.copyOf(inks.size), indices.data.copyOf(indices.size),
        transparent, twoSided, sways,
        contourRefDist = contourRefDist,
        contourTrueSize = contourTrueSize,
        contourBase = contourBase?.let { it.data.copyOf(it.size) },
        contourExtrude = contourExtrude?.let { it.data.copyOf(it.size) },
    )

    /**
     * Adds a mesh with UVs in metres. Each triangle is projected along its strongest axis, taken from the smooth
     * normals so that neighbours agree, and vertices are split only where that axis changes. [tile] is how many metres one
     * repeat of the picture covers.
     */
    fun addMetric(positions: FloatArray, normals: FloatArray, indices: IntArray, paint: Paint, tile: Float = 1f) {
        val slot = IntArray(positions.size) { -1 }
        for (t in indices.indices step 3) {
            var best = 0
            var most = -1f
            for (k in 0..2) {
                val n = abs(normals[indices[t] * 3 + k] + normals[indices[t + 1] * 3 + k] + normals[indices[t + 2] * 3 + k])
                if (n > most + 1e-6f) { most = n; best = k }
            }
            val u = if (best == 0) 2 else 0
            val v = if (best == 1) 2 else 1
            val corner = IntArray(3) { c ->
                val i = indices[t + c]
                val at = i * 3 + best
                if (slot[at] < 0) slot[at] = vertex(positions, i, positions[i * 3 + u] / tile, positions[i * 3 + v] / tile, paint)
                slot[at]
            }
            triangle(corner[0], corner[1], corner[2])
        }
    }

    /** Adds a mesh that brings its own UVs, or none. */
    fun addPlain(positions: FloatArray, uvs: FloatArray?, indices: IntArray, paint: Paint) {
        val base = vertexCount
        for (i in 0 until positions.size / 3) vertex(positions, i, uvs?.get(i * 2) ?: 0f, uvs?.get(i * 2 + 1) ?: 0f, paint)
        for (t in indices.indices step 3) triangle(base + indices[t], base + indices[t + 1], base + indices[t + 2])
    }

    /** Adds a distance-adaptive subject contour while preserving its un-extruded base & extrusion vectors (IW-77). */
    fun addContour(c: Contour, paint: Paint) {
        val bp = c.basePositions
        val ex = c.extrudeVectors
        if (bp != null && ex != null && c.refDistance > 0.05f) {
            val cb = contourBase ?: FloatList(positions.size + bp.size).also {
                // Backfill any prior vertices in this buffer with zero extrusion so indices stay aligned.
                for (i in 0 until positions.size) it.add(positions.data[i])
                contourBase = it
            }
            val ce = contourExtrude ?: FloatList(positions.size + ex.size).also {
                for (i in 0 until positions.size) it.add(0f)
                contourExtrude = it
            }
            contourRefDist = c.refDistance
            contourTrueSize = c.trueSize
            for (i in bp.indices) cb.add(bp[i])
            for (i in ex.indices) ce.add(ex[i])
        } else if (contourBase != null && contourExtrude != null) {
            for (i in c.positions.indices) {
                contourBase!!.add(c.positions[i])
                contourExtrude!!.add(0f)
            }
        }
        addPlain(c.positions, null, c.indices, paint)
    }
}

internal fun length(x: Float, y: Float, z: Float) = sqrt(x * x + y * y + z * z)
