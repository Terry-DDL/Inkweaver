package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Centripetal Catmull-Rom curves and tapered tubes, the shapes the prototype took from three.js. */
internal object Curve {
    private const val MAX_LIMB_SUBSEGS = 32

    /**
     * Resamples a [Limb] node chain (`[x, y, z, r, ...]`) along a smooth centripetal Catmull-Rom spline with
     * monotone cubic Hermite radius interpolation (IW-72). Short articulated legs/arms (`<= 4` nodes, non-wave/wag)
     * keep sharp bends firm (knees, elbows) so joints and 2-bone IK stay crisp.
     */
    fun resampleLimb(nodes: FloatArray, move: PartMove?, isLeg: Boolean, organic: Boolean): FloatArray {
        val rawCount = nodes.size / 4
        if (rawCount < 3) return nodes
        val px = FloatArray(rawCount); val py = FloatArray(rawCount); val pz = FloatArray(rawCount); val pr = FloatArray(rawCount)
        var n = 0
        for (i in 0 until rawCount) {
            val x = nodes[i * 4]; val y = nodes[i * 4 + 1]; val z = nodes[i * 4 + 2]; val r = nodes[i * 4 + 3]
            if (n > 0) {
                val dx = x - px[n - 1]; val dy = y - py[n - 1]; val dz = z - pz[n - 1]
                if (dx * dx + dy * dy + dz * dz < 1e-8f) {
                    if (r > pr[n - 1]) pr[n - 1] = r
                    continue
                }
            }
            px[n] = x; py[n] = y; pz[n] = z; pr[n] = r
            n++
        }
        if (n < 3) return nodes

        val spans = n - 1
        val segLen = FloatArray(spans)
        val dx = FloatArray(spans); val dy = FloatArray(spans); val dz = FloatArray(spans)
        for (s in 0 until spans) {
            val ux = px[s + 1] - px[s]; val uy = py[s + 1] - py[s]; val uz = pz[s + 1] - pz[s]
            val l = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-5f)
            segLen[s] = l; dx[s] = ux / l; dy[s] = uy / l; dz[s] = uz / l
        }
        val cosTurn = FloatArray(n) { 1f }
        for (i in 1 until n - 1) {
            cosTurn[i] = (dx[i - 1] * dx[i] + dy[i - 1] * dy[i] + dz[i - 1] * dz[i]).coerceIn(-1f, 1f)
        }
        val firm = BooleanArray(n)
        val canBeFirm = organic && n <= 4 && move != PartMove.WAVE && move != PartMove.WAG
        if (canBeFirm) {
            for (i in 1 until n - 1) {
                if ((isLeg && cosTurn[i] < 0.88f) || cosTurn[i] < 0.72f) firm[i] = true
            }
        }
        val sub = IntArray(spans)
        var totalSegs = 0
        for (s in 0 until spans) {
            val aFirm = (s > 0 && firm[s])
            val bFirm = (s + 1 < n - 1 && firm[s + 1])
            val straightToFirm = (aFirm && bFirm) || (s == 0 && bFirm) || (s == spans - 1 && aFirm)
            if (straightToFirm) {
                sub[s] = 1
            } else {
                val turn = max(if (s > 0 && !firm[s]) 1f - cosTurn[s] else 0f, if (s + 1 < n - 1 && !firm[s + 1]) 1f - cosTurn[s + 1] else 0f)
                sub[s] = when {
                    turn < 0.015f -> 1
                    turn < 0.14f -> 3
                    turn < 0.50f -> 4
                    else -> 5
                }
            }
            totalSegs += sub[s]
        }
        if (totalSegs == spans) return nodes
        if (totalSegs > MAX_LIMB_SUBSEGS) {
            val scale = MAX_LIMB_SUBSEGS.toFloat() / totalSegs
            totalSegs = 0
            for (s in 0 until spans) {
                if (sub[s] > 1) sub[s] = max(2, (sub[s] * scale).toInt())
                totalSegs += sub[s]
            }
        }

        // Fritsch-Carlson monotone cubic Hermite slopes for radius (C1 smooth, zero overshoot/undershoot).
        val sec = FloatArray(spans) { s -> (pr[s + 1] - pr[s]) / segLen[s] }
        val mr = FloatArray(n)
        mr[0] = sec[0]
        mr[n - 1] = sec[spans - 1]
        for (i in 1 until n - 1) {
            if (sec[i - 1] * sec[i] <= 0f || firm[i]) {
                mr[i] = 0f
            } else {
                val w1 = 2f * segLen[i] + segLen[i - 1]
                val w2 = segLen[i] + 2f * segLen[i - 1]
                val m = (w1 + w2) / (w1 / sec[i - 1] + w2 / sec[i])
                val cap = 3f * min(abs(sec[i - 1]), abs(sec[i]))
                mr[i] = m.coerceIn(-cap, cap)
            }
        }

        val out = FloatArray((totalSegs + 1) * 4)
        var wi = 0
        for (s in 0 until spans) {
            val steps = sub[s]
            val r1 = pr[s]; val r2 = pr[s + 1]
            val rLo = min(r1, r2); val rHi = max(r1, r2)
            val m1r = mr[s] * segLen[s]; val m2r = mr[s + 1] * segLen[s]
            val d1 = sqrt(segLen[s])
            val d0 = if (s > 0 && !firm[s]) sqrt(segLen[s - 1]) else d1
            val d2 = if (s + 1 < spans && !firm[s + 1]) sqrt(segLen[s + 1]) else d1
            val useStartChord = firm[s]
            val useEndChord = firm[s + 1]
            for (k in 0 until steps) {
                val t = k.toFloat() / steps
                val o = wi * 4
                if (k == 0) {
                    out[o] = px[s]; out[o + 1] = py[s]; out[o + 2] = pz[s]; out[o + 3] = r1
                } else {
                    val t2 = t * t; val t3 = t2 * t
                    for (axis in 0..2) {
                        val arr = when (axis) { 0 -> px; 1 -> py; else -> pz }
                        val x1 = arr[s]; val x2 = arr[s + 1]
                        val m1 = if (useStartChord) {
                            (x2 - x1) * 0.45f
                        } else {
                            val x0 = if (s > 0) arr[s - 1] else 2f * x1 - x2
                            ((x1 - x0) / d0 - (x2 - x0) / (d0 + d1) + (x2 - x1) / d1) * d1
                        }
                        val m2 = if (useEndChord) {
                            (x2 - x1) * 0.45f
                        } else {
                            val x3 = if (s + 2 < n) arr[s + 2] else 2f * x2 - x1
                            ((x2 - x1) / d1 - (x3 - x1) / (d1 + d2) + (x3 - x2) / d2) * d1
                        }
                        val a = 2f * x1 - 2f * x2 + m1 + m2
                        val b = -3f * x1 + 3f * x2 - 2f * m1 - m2
                        out[o + axis] = ((a * t + b) * t + m1) * t + x1
                    }
                    val ar = 2f * r1 - 2f * r2 + m1r + m2r
                    val br = -3f * r1 + 3f * r2 - 2f * m1r - m2r
                    out[o + 3] = (((ar * t3 + br * t2) + m1r * t) + r1).coerceIn(rLo, rHi)
                }
                wi++
            }
        }
        val lastO = wi * 4
        out[lastO] = px[n - 1]; out[lastO + 1] = py[n - 1]; out[lastO + 2] = pz[n - 1]; out[lastO + 3] = pr[n - 1]
        return out
    }
    /** True when [control] (x, y, z triples) has at least 4 points and its last point returns to its first. */
    fun isClosed(control: FloatArray): Boolean {
        val count = control.size / 3
        if (count < 4) return false
        return distance(control, 0, control, count - 1) < 0.04f
    }

    /**
     * Samples a closed periodic centripetal Catmull-Rom loop through [control] at [segments] + 1 points
     * (last point equal to first) with C1 tangent continuity across the seam (IW-72).
     */
    fun sampleClosed(control: FloatArray, segments: Int): FloatArray? {
        val raw = control.size / 3
        val p = FloatArray(control.size)
        var n = 0
        for (i in 0 until raw) {
            if (n > 0 && distance(control, i, p, n - 1) < 1e-4f) continue
            for (k in 0..2) p[n * 3 + k] = control[i * 3 + k]
            n++
        }
        if (n >= 2 && distance(p, 0, p, n - 1) < 0.04f) n--
        if (n < 3) return null

        val fine = maxOf(200, n * 10)
        val dense = FloatArray((fine + 1) * 3)
        val length = FloatArray(fine + 1)
        for (i in 0..fine) {
            val u = i.toFloat() / fine * n
            val s = minOf(u.toInt(), n - 1)
            pointClosed(p, n, s, u - s, dense, i * 3)
            if (i > 0) length[i] = length[i - 1] + distance(dense, i, dense, i - 1)
        }
        val out = FloatArray((segments + 1) * 3)
        var at = 0
        for (i in 0 until segments) {
            val want = length[fine] * i / segments
            while (at < fine - 1 && length[at + 1] < want) at++
            val gap = length[at + 1] - length[at]
            val t = if (gap > 0f) ((want - length[at]) / gap).coerceIn(0f, 1f) else 0f
            for (k in 0..2) out[i * 3 + k] = dense[at * 3 + k] + (dense[at * 3 + 3 + k] - dense[at * 3 + k]) * t
        }
        for (k in 0..2) out[segments * 3 + k] = out[k]
        return out
    }

    private fun pointClosed(p: FloatArray, n: Int, s: Int, t: Float, out: FloatArray, o: Int) {
        val i0 = (s - 1 + n) % n
        val i1 = s
        val i2 = (s + 1) % n
        val i3 = (s + 2) % n
        val d0 = sqrt(distance(p, i0, p, i1).coerceAtLeast(1e-6f))
        val d1 = sqrt(distance(p, i1, p, i2).coerceAtLeast(1e-6f))
        val d2 = sqrt(distance(p, i2, p, i3).coerceAtLeast(1e-6f))
        for (k in 0..2) {
            val x0 = p[i0 * 3 + k]; val x1 = p[i1 * 3 + k]
            val x2 = p[i2 * 3 + k]; val x3 = p[i3 * 3 + k]
            val m1 = ((x1 - x0) / d0 - (x2 - x0) / (d0 + d1) + (x2 - x1) / d1) * d1
            val m2 = ((x2 - x1) / d1 - (x3 - x1) / (d1 + d2) + (x3 - x2) / d2) * d1
            val a = 2 * x1 - 2 * x2 + m1 + m2
            val b = -3 * x1 + 3 * x2 - 2 * m1 - m2
            out[o + k] = ((a * t + b) * t + m1) * t + x1
        }
    }

    /**
     * Seamless closed tube along a periodic [path] (first and last point identical): removes holonomy twist
     * so ring `last` stitches directly to ring `0` with no kink and no internal end caps (IW-72).
     */
    fun tubeClosed(out: MeshBuffer, path: FloatArray, sides: Int, radius: (Float) -> Float) {
        val segs = path.size / 3 - 1
        if (segs < 3) return
        val tx = FloatArray(segs); val ty = FloatArray(segs); val tz = FloatArray(segs)
        val ux = FloatArray(segs); val uy = FloatArray(segs); val uz = FloatArray(segs)
        val vx = FloatArray(segs); val vy = FloatArray(segs); val vz = FloatArray(segs)
        for (i in 0 until segs) {
            val a = ((i - 1 + segs) % segs) * 3
            val b = ((i + 1) % segs) * 3
            var ddx = path[b] - path[a]; var ddy = path[b + 1] - path[a + 1]; var ddz = path[b + 2] - path[a + 2]
            val tl = sqrt(ddx * ddx + ddy * ddy + ddz * ddz).coerceAtLeast(1e-9f)
            tx[i] = ddx / tl; ty[i] = ddy / tl; tz[i] = ddz / tl
        }
        // Initial frame at i = 0.
        val ax = abs(tx[0]); val ay = abs(ty[0]); val az = abs(tz[0])
        var cx = if (ax <= ay && ax <= az) 1f else 0f
        var cy = if (cx == 0f && ay <= az) 1f else 0f
        var cz = if (cx == 0f && cy == 0f) 1f else 0f
        var along = cx * tx[0] + cy * ty[0] + cz * tz[0]
        cx -= tx[0] * along; cy -= ty[0] * along; cz -= tz[0] * along
        val cl0 = sqrt(cx * cx + cy * cy + cz * cz).coerceAtLeast(1e-6f)
        ux[0] = cx / cl0; uy[0] = cy / cl0; uz[0] = cz / cl0
        vx[0] = ty[0] * uz[0] - tz[0] * uy[0]; vy[0] = tz[0] * ux[0] - tx[0] * uz[0]; vz[0] = tx[0] * uy[0] - ty[0] * ux[0]
        // Parallel-transport around the loop.
        for (i in 1 until segs) {
            val dot = ux[i - 1] * tx[i] + uy[i - 1] * ty[i] + uz[i - 1] * tz[i]
            var nx = ux[i - 1] - tx[i] * dot; var ny = uy[i - 1] - ty[i] * dot; var nz = uz[i - 1] - tz[i] * dot
            val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
            ux[i] = nx / nl; uy[i] = ny / nl; uz[i] = nz / nl
            vx[i] = ty[i] * uz[i] - tz[i] * uy[i]; vy[i] = tz[i] * ux[i] - tx[i] * uz[i]; vz[i] = tx[i] * uy[i] - ty[i] * ux[i]
        }
        // Transport last frame once more onto tangent 0 to measure loop holonomy twist.
        val dotEnd = ux[segs - 1] * tx[0] + uy[segs - 1] * ty[0] + uz[segs - 1] * tz[0]
        var ex = ux[segs - 1] - tx[0] * dotEnd; var ey = uy[segs - 1] - ty[0] * dotEnd; var ez = uz[segs - 1] - tz[0] * dotEnd
        val el = sqrt(ex * ex + ey * ey + ez * ez).coerceAtLeast(1e-6f)
        ex /= el; ey /= el; ez /= el
        val twist = kotlin.math.atan2(ex * vx[0] + ey * vy[0] + ez * vz[0], ex * ux[0] + ey * uy[0] + ez * uz[0])

        val firstRing = out.vertexCount
        for (i in 0 until segs) {
            val corr = -twist * i / segs
            val cc = cos(corr); val ss = sin(corr)
            val rux = ux[i] * cc + vx[i] * ss; val ruy = uy[i] * cc + vy[i] * ss; val ruz = uz[i] * cc + vz[i] * ss
            val rvx = -ux[i] * ss + vx[i] * cc; val rvy = -uy[i] * ss + vy[i] * cc; val rvz = -uz[i] * ss + vz[i] * cc
            val x = path[i * 3]; val y = path[i * 3 + 1]; val z = path[i * 3 + 2]
            val r = radius(i.toFloat() / segs)
            for (s in 0 until sides) {
                val angle = 2 * PI * s / sides
                val c = cos(angle).toFloat() * r; val d = sin(angle).toFloat() * r
                out.vertex(x + rux * c + rvx * d, y + ruy * c + rvy * d, z + ruz * c + rvz * d)
            }
        }
        for (i in 0 until segs) {
            val prev = firstRing + i * sides
            val next = firstRing + ((i + 1) % segs) * sides
            for (s in 0 until sides) {
                val t = (s + 1) % sides
                out.triangle(prev + s, prev + t, next + t)
                out.triangle(prev + s, next + t, next + s)
            }
        }
    }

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
