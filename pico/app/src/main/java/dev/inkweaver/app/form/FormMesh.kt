package dev.inkweaver.app.form

import java.util.concurrent.CancellationException
import kotlin.math.sqrt

/** Polled between slices of work. From a coroutine pass `{ !isActive }`. */
fun interface CancelCheck {
    fun isCancelled(): Boolean

    /** @throws CancellationException which coroutines treat as normal cancellation. */
    fun check() {
        if (isCancelled()) throw CancellationException("Form build cancelled")
    }

    companion object {
        val NEVER = CancelCheck { false }
    }
}

class Bounds(
    val minX: Float, val minY: Float, val minZ: Float,
    val maxX: Float, val maxY: Float, val maxZ: Float,
)

/**
 * Indexed triangles in metres: x right, y up, z toward the viewer. Triangles wind counter-clockwise
 * seen from outside. [positions], [normals] and [colors] hold three floats per vertex; colours are
 * sRGB in 0..1.
 */
class FormMesh internal constructor(
    val positions: FloatArray,
    val normals: FloatArray,
    val colors: FloatArray,
    val indices: IntArray,
    val bounds: Bounds,
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3
}

internal class FloatList(capacity: Int = 1024) {
    var data = FloatArray(capacity)
    var size = 0

    fun add(v: Float) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = v
    }
}

internal class IntList(capacity: Int = 1024) {
    var data = IntArray(capacity)
    var size = 0

    fun add(v: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = v
    }
}

/** Growable triangle soup with a current colour. */
internal class MeshBuffer {
    val positions = FloatList()
    private val colors = FloatList()
    private val thins = FloatList()
    val indices = IntList()
    val vertexCount get() = positions.size / 3
    private var r = 1f
    private var g = 1f
    private var b = 1f
    private var thinVal = 0f
    private var hasThin = false

    fun color(rgb: Int, gain: Float = 1f) = color(
        (rgb shr 16 and 255) / 255f * gain, (rgb shr 8 and 255) / 255f * gain, (rgb and 255) / 255f * gain,
    )

    fun color(red: Float, green: Float, blue: Float) {
        r = red.coerceIn(0f, 1f); g = green.coerceIn(0f, 1f); b = blue.coerceIn(0f, 1f)
    }

    /** Sets thinness/translucency hint (`0` = opaque core/arm/shaft, `1` = gossamer backlit edge) for subsequent vertices (IW-99c). */
    fun thin(t: Float) {
        thinVal = t.coerceIn(0f, 1f)
        if (thinVal > 1e-4f) hasThin = true
    }

    fun vertex(x: Float, y: Float, z: Float): Int {
        positions.add(x); positions.add(y); positions.add(z)
        colors.add(r); colors.add(g); colors.add(b)
        thins.add(thinVal)
        return vertexCount - 1
    }

    fun triangle(a: Int, b: Int, c: Int) {
        indices.add(a); indices.add(b); indices.add(c)
    }

    /** Reflects everything added since the given marks across z = 0 and restores outward winding. */
    fun reflectZ(fromVertex: Int, fromIndex: Int) {
        for (i in fromVertex until vertexCount) positions.data[i * 3 + 2] = -positions.data[i * 3 + 2]
        val ix = indices.data
        for (i in fromIndex until indices.size step 3) {
            val t = ix[i + 1]; ix[i + 1] = ix[i + 2]; ix[i + 2] = t
        }
    }

    /**
     * Computes area-weighted normals, or scales the given [normals] to unit length. With [dropDegenerate], zero-area triangles are removed; leave it
     * off for closed surfaces, where removal would open a hole. Unused vertices are always removed.
     */
    fun build(dropDegenerate: Boolean, normals: FloatArray? = null): FormMesh? =
        buildWithThin(dropDegenerate, normals)?.first

    /** Builds the mesh alongside optional per-vertex thinness (`0..1`) remapped identically to vertices (IW-99c). */
    fun buildWithThin(dropDegenerate: Boolean, normals: FloatArray? = null): Pair<FormMesh, FloatArray?>? {
        val p = positions.data
        val count = vertexCount
        val sums = DoubleArray(count * 3)
        val used = BooleanArray(count)
        val kept = IntArray(indices.size)
        var n = 0
        for (t in 0 until indices.size step 3) {
            val a = indices.data[t]; val b = indices.data[t + 1]; val c = indices.data[t + 2]
            val ux = p[b * 3].toDouble() - p[a * 3]
            val uy = p[b * 3 + 1].toDouble() - p[a * 3 + 1]
            val uz = p[b * 3 + 2].toDouble() - p[a * 3 + 2]
            val vx = p[c * 3].toDouble() - p[a * 3]
            val vy = p[c * 3 + 1].toDouble() - p[a * 3 + 1]
            val vz = p[c * 3 + 2].toDouble() - p[a * 3 + 2]
            val nx = uy * vz - uz * vy
            val ny = uz * vx - ux * vz
            val nz = ux * vy - uy * vx
            if (dropDegenerate && (a == b || b == c || a == c || nx * nx + ny * ny + nz * nz < 1e-20)) continue
            kept[n++] = a; kept[n++] = b; kept[n++] = c
            for (v in intArrayOf(a, b, c)) {
                used[v] = true
                sums[v * 3] += nx; sums[v * 3 + 1] += ny; sums[v * 3 + 2] += nz
            }
        }
        if (n == 0) return null

        if (normals != null) {
            for (i in 0 until count) {
                val x = normals[i * 3]; val y = normals[i * 3 + 1]; val z = normals[i * 3 + 2]
                if (x * x + y * y + z * z > 1e-12f) for (k in 0..2) sums[i * 3 + k] = normals[i * 3 + k].toDouble()
            }
        }

        val remap = IntArray(count)
        var m = 0
        for (i in 0 until count) if (used[i]) remap[i] = m++
        val pos = FloatArray(m * 3)
        val nor = FloatArray(m * 3)
        val col = FloatArray(m * 3)
        val thinOut = if (hasThin) FloatArray(m) else null
        val lo = FloatArray(3) { Float.MAX_VALUE }
        val hi = FloatArray(3) { -Float.MAX_VALUE }
        for (i in 0 until count) {
            if (!used[i]) continue
            val ri = remap[i]
            val o = ri * 3
            if (thinOut != null) thinOut[ri] = thins.data[i]
            val x = sums[i * 3]; val y = sums[i * 3 + 1]; val z = sums[i * 3 + 2]
            val len = sqrt(x * x + y * y + z * z)
            for (k in 0..2) {
                val v = p[i * 3 + k]
                pos[o + k] = v
                col[o + k] = colors.data[i * 3 + k]
                if (v < lo[k]) lo[k] = v
                if (v > hi[k]) hi[k] = v
                nor[o + k] = if (len > 1e-30) (sums[i * 3 + k] / len).toFloat() else if (k == 1) 1f else 0f
            }
        }
        val idx = IntArray(n) { remap[kept[it]] }
        return FormMesh(pos, nor, col, idx, Bounds(lo[0], lo[1], lo[2], hi[0], hi[1], hi[2])) to thinOut
    }
}

/** The same mesh, shifted along the ground. */
fun FormMesh.moved(x: Float, z: Float): FormMesh = if (x == 0f && z == 0f) this else FormMesh(
    FloatArray(positions.size) { positions[it] + when (it % 3) { 0 -> x; 2 -> z; else -> 0f } }, normals, colors, indices,
    Bounds(bounds.minX + x, bounds.minY, bounds.minZ + z, bounds.maxX + x, bounds.maxY, bounds.maxZ + z),
)
