package dev.inkweaver.app.paint

import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

/** A shell around a mesh with flipped winding. With back faces culled only its edge shows, as a brushed line. */
class Contour(val positions: FloatArray, val indices: IntArray)

object Contours {
    /** Line width per metre of viewing distance: about two pixels at any distance. */
    const val WIDTH = 0.0024f

    /**
     * Vertices at the same place are joined first and share one normal, so hard edges leave no gap in the line.
     *
     * @param width scales the line. Fine pieces use less than 1, so that ink does not swallow them.
     */
    fun of(positions: FloatArray, normals: FloatArray, indices: IntArray, viewer: FloatArray, width: Float = 1f): Contour {
        val weld = weld(positions)
        val count = weld.count
        val place = FloatArray(count * 3)
        val sum = FloatArray(count * 3)
        val spare = FloatArray(count * 3)
        for (i in weld.of.indices) for (k in 0..2) {
            place[weld.of[i] * 3 + k] = positions[i * 3 + k]
            spare[weld.of[i] * 3 + k] = normals[i * 3 + k]
        }
        // Unit triangle normals weighted by corner angle, so that dense tessellation on one side does not tilt the sum.
        for (t in indices.indices step 3) for (c in 0..2) {
            val a = weld.of[indices[t + c]] * 3
            val b = weld.of[indices[t + (c + 1) % 3]] * 3
            val d = weld.of[indices[t + (c + 2) % 3]] * 3
            val ux = place[b] - place[a]; val uy = place[b + 1] - place[a + 1]; val uz = place[b + 2] - place[a + 2]
            val vx = place[d] - place[a]; val vy = place[d + 1] - place[a + 1]; val vz = place[d + 2] - place[a + 2]
            val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
            val n = length(nx, ny, nz)
            if (n < 1e-12f) continue
            val angle = atan2(n, ux * vx + uy * vy + uz * vz)
            sum[a] += nx / n * angle; sum[a + 1] += ny / n * angle; sum[a + 2] += nz / n * angle
        }
        for (i in 0 until count) {
            val o = i * 3
            var n = if (length(sum[o], sum[o + 1], sum[o + 2]) > 0.05f) sum else spare
            var l = length(n[o], n[o + 1], n[o + 2])
            if (l < 1e-6f) { n = UP; l = 1f }
            val at = if (n === UP) 0 else o
            val x = place[o]; val y = place[o + 1]; val z = place[o + 2]
            val distance = length(viewer[0] - x, viewer[1] - y, viewer[2] - z)
            // The brush presses and lifts slowly along the line.
            val press = 0.55f + 0.9f * Noise.value(x * 1.7f + 9, y * 1.7f, z * 1.7f)
            val w = max(distance, 1f) * WIDTH * width * press
            place[o] = x + n[at] / l * w; place[o + 1] = y + n[at + 1] / l * w; place[o + 2] = z + n[at + 2] / l * w
        }
        val out = IntArray(indices.size)
        var m = 0
        for (t in indices.indices step 3) {
            val a = weld.of[indices[t]]; val b = weld.of[indices[t + 1]]; val c = weld.of[indices[t + 2]]
            if (a == b || b == c || a == c || area(place, a, b, c) < 1e-9f) continue
            out[m++] = a; out[m++] = c; out[m++] = b
        }
        return Contour(place, out.copyOf(m))
    }

    internal fun area(p: FloatArray, a: Int, b: Int, c: Int): Float {
        val ux = p[b * 3] - p[a * 3]; val uy = p[b * 3 + 1] - p[a * 3 + 1]; val uz = p[b * 3 + 2] - p[a * 3 + 2]
        val vx = p[c * 3] - p[a * 3]; val vy = p[c * 3 + 1] - p[a * 3 + 1]; val vz = p[c * 3 + 2] - p[a * 3 + 2]
        val x = uy * vz - uz * vy; val y = uz * vx - ux * vz; val z = ux * vy - uy * vx
        return sqrt(x * x + y * y + z * z) / 2
    }

    private class Weld(val of: IntArray, val count: Int)

    /** Gives vertices that share a position one number, with an open-addressing table. */
    private fun weld(p: FloatArray): Weld {
        val n = p.size / 3
        var size = 16
        while (size < n * 2) size *= 2
        val table = IntArray(size) { -1 }
        val of = IntArray(n)
        var count = 0
        for (i in 0 until n) {
            // Adding zero turns -0 into 0, which are equal but have different bits.
            var h = (p[i * 3] + 0f).toBits() * 73856093 xor (p[i * 3 + 1] + 0f).toBits() * 19349663 xor (p[i * 3 + 2] + 0f).toBits() * 83492791
            h = (h xor (h ushr 15)) and (size - 1)
            while (true) {
                val j = table[h]
                if (j < 0) { table[h] = i; of[i] = count++; break }
                if (p[j * 3] == p[i * 3] && p[j * 3 + 1] == p[i * 3 + 1] && p[j * 3 + 2] == p[i * 3 + 2]) { of[i] = of[j]; break }
                h = (h + 1) and (size - 1)
            }
        }
        return Weld(of, count)
    }

    private val UP = floatArrayOf(0f, 1f, 0f)
}
