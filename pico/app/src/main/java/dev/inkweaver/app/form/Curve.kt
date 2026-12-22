package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Centripetal Catmull-Rom curves and tapered tubes, the shapes the prototype took from three.js. */
internal object Curve {
    /**
     * Samples the curve through [control] (x, y, z triples) at [segments] + 1 points spaced evenly by length.
     * @return null when fewer than two distinct points remain.
     */
    fun sample(control: FloatArray, segments: Int): FloatArray? {
        val p = FloatArray(control.size)
        var n = 0
        for (i in 0 until control.size / 3) {
            if (n > 0 && distance(control, i, p, n - 1) < 1e-4f) continue
            for (k in 0..2) p[n * 3 + k] = control[i * 3 + k]
            n++
        }
        if (n < 2) return null

        val spans = n - 1
        val fine = maxOf(200, spans * 8)
        val dense = FloatArray((fine + 1) * 3)
        val length = FloatArray(fine + 1)
        for (i in 0..fine) {
            val u = i.toFloat() / fine * spans
            val s = minOf(u.toInt(), spans - 1)
            point(p, n, s, u - s, dense, i * 3)
            if (i > 0) length[i] = length[i - 1] + distance(dense, i, dense, i - 1)
        }
        val out = FloatArray((segments + 1) * 3)
        var at = 0
        for (i in 0..segments) {
            val want = length[fine] * i / segments
            while (at < fine - 1 && length[at + 1] < want) at++
            val gap = length[at + 1] - length[at]
            val t = if (gap > 0f) ((want - length[at]) / gap).coerceIn(0f, 1f) else 0f
            for (k in 0..2) out[i * 3 + k] = dense[at * 3 + k] + (dense[at * 3 + 3 + k] - dense[at * 3 + k]) * t
        }
        return out
    }

    private fun distance(a: FloatArray, i: Int, b: FloatArray, j: Int): Float {
        val x = a[i * 3] - b[j * 3]; val y = a[i * 3 + 1] - b[j * 3 + 1]; val z = a[i * 3 + 2] - b[j * 3 + 2]
        return sqrt(x * x + y * y + z * z)
    }

    private fun point(p: FloatArray, n: Int, s: Int, t: Float, out: FloatArray, o: Int) {
        val d1 = sqrt(distance(p, s, p, s + 1))
        val d0 = if (s > 0) sqrt(distance(p, s - 1, p, s)) else d1
        val d2 = if (s + 2 < n) sqrt(distance(p, s + 1, p, s + 2)) else d1
        for (k in 0..2) {
            val x1 = p[s * 3 + k]
            val x2 = p[s * 3 + 3 + k]
            val x0 = if (s > 0) p[s * 3 - 3 + k] else 2 * x1 - x2
            val x3 = if (s + 2 < n) p[s * 3 + 6 + k] else 2 * x2 - x1
            val m1 = ((x1 - x0) / d0 - (x2 - x0) / (d0 + d1) + (x2 - x1) / d1) * d1
            val m2 = ((x2 - x1) / d1 - (x3 - x1) / (d1 + d2) + (x3 - x2) / d2) * d1
            val a = 2 * x1 - 2 * x2 + m1 + m2
            val b = -3 * x1 + 3 * x2 - 2 * m1 - m2
            out[o + k] = ((a * t + b) * t + m1) * t + x1
        }
    }

    fun tubeTriangles(segments: Int, sides: Int) = 2 * sides * (segments + 1)

    /** Closed tube along [path] with the radius given at each fraction of its length. */
    fun tube(out: MeshBuffer, path: FloatArray, sides: Int, radius: (Float) -> Float) {
        val last = path.size / 3 - 1
        // The ring direction is carried along the path so the tube does not twist.
        var ux = 0f; var uy = 0f; var uz = 0f
        var previous = -1
        for (i in 0..last) {
            val a = maxOf(i - 1, 0) * 3
            val b = minOf(i + 1, last) * 3
            var tx = path[b] - path[a]; var ty = path[b + 1] - path[a + 1]; var tz = path[b + 2] - path[a + 2]
            val tl = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-9f)
            tx /= tl; ty /= tl; tz /= tl
            var along = ux * tx + uy * ty + uz * tz
            var nx = ux - tx * along; var ny = uy - ty * along; var nz = uz - tz * along
            var nl = sqrt(nx * nx + ny * ny + nz * nz)
            if (nl < 1e-3f) {
                val ax = abs(tx); val ay = abs(ty); val az = abs(tz)
                ux = if (ax <= ay && ax <= az) 1f else 0f
                uy = if (ux == 0f && ay <= az) 1f else 0f
                uz = if (ux == 0f && uy == 0f) 1f else 0f
                along = ux * tx + uy * ty + uz * tz
                nx = ux - tx * along; ny = uy - ty * along; nz = uz - tz * along
                nl = sqrt(nx * nx + ny * ny + nz * nz)
            }
            ux = nx / nl; uy = ny / nl; uz = nz / nl
            val vx = ty * uz - tz * uy; val vy = tz * ux - tx * uz; val vz = tx * uy - ty * ux
            val x = path[i * 3]; val y = path[i * 3 + 1]; val z = path[i * 3 + 2]
            val r = radius(i.toFloat() / last)

            val cap = r * 0.6f
            val start = if (i == 0) out.vertex(x - tx * cap, y - ty * cap, z - tz * cap) else -1
            val ring = out.vertexCount
            for (s in 0 until sides) {
                val angle = 2 * PI * s / sides
                val c = cos(angle).toFloat() * r; val d = sin(angle).toFloat() * r
                out.vertex(x + ux * c + vx * d, y + uy * c + vy * d, z + uz * c + vz * d)
            }
            for (s in 0 until sides) {
                val t = (s + 1) % sides
                if (i == 0) {
                    out.triangle(start, ring + t, ring + s)
                } else {
                    out.triangle(previous + s, previous + t, ring + t)
                    out.triangle(previous + s, ring + t, ring + s)
                }
            }
            if (i == last) {
                val end = out.vertex(x + tx * cap, y + ty * cap, z + tz * cap)
                for (s in 0 until sides) out.triangle(end, ring + s, ring + (s + 1) % sides)
            }
            previous = ring
        }
    }
}
