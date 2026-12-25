package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Signed distance samples on a grid, in metres, negative inside. Kept so eyes can settle on the surface. */
class SculptField internal constructor(
    val nx: Int, val ny: Int, val nz: Int,
    val originX: Float, val originY: Float, val step: Float,
    /** Grid layer that lies exactly on z = 0, which keeps mirrored designs symmetrical. */
    private val zeroLayer: Int,
    internal val values: FloatArray,
) {
    internal fun index(i: Int, j: Int, k: Int) = i + nx * (j + ny * k)
    internal fun z(k: Int) = (k - zeroLayer) * step

    /** Trilinear sample. Outside the grid the value is 1, which means far away. */
    fun sample(x: Float, y: Float, z: Float): Float {
        val fx = (x - originX) / step
        val fy = (y - originY) / step
        val fz = z / step + zeroLayer
        if (!(fx >= 0f && fy >= 0f && fz >= 0f && fx < nx - 1 && fy < ny - 1 && fz < nz - 1)) return 1f
        val i = fx.toInt(); val j = fy.toInt(); val k = fz.toInt()
        val u = fx - i; val v = fy - j; val w = fz - k
        val n = index(i, j, k)
        val up = nx * ny
        val f = values
        fun row(m: Int) = f[m] + (f[m + 1] - f[m]) * u
        val a = row(n) + (row(n + nx) - row(n)) * v
        val b = row(n + up) + (row(n + up + nx) - row(n + up)) * v
        return a + (b - a) * w
    }
}

class Sculpture(val mesh: FormMesh, val field: SculptField)

/** Fuses parts with a smooth-union distance field and extracts the surface with surface nets. */
object Sculptor {
    /** @return null when there is no solid part, or the cuts removed everything. */
    fun build(
        parts: List<Part>,
        color: Int,
        limits: FormLimits = FormLimits(),
        cancel: CancelCheck = CancelCheck.NEVER,
    ): Sculpture? {
        if (parts.none { it !is Ball || !it.cut }) return null
        val sharp = parts.any { it is Box && it.hasTaper }
        val joined = if (parts.any { it is Box && it.hasTaper }) closeSmallGaps(parts) else parts
        var step = startStep(joined, limits)

        // A small grid predicts the step that meets the triangle budget, so the full grid is rarely redone.
        val coarse = step * cbrt(Grid(shapes(joined, step), step).cells / COARSE_CELLS).toFloat()
        if (coarse > step * 1.2f) {
            val rough = fill(joined, coarse, cancel)
            step = max(step, coarse * sqrt(triangles(rough) / (limits.sculptureTriangles * 0.92f)))
        }
        var tries = 0
        while (true) {
            val field = fill(joined, step, cancel)
            closeDiagonals(field, cancel)
            val count = triangles(field)
            if (count <= limits.sculptureTriangles) {
                return surface(field, color, cancel, sharp)?.let { Sculpture(it, field) }
            }
            tries++
            step *= max(sqrt(count.toFloat() / limits.sculptureTriangles), 1f) * if (tries < 4) 1.02f else 1.25f
        }
    }

    /**
     * Closes small gaps (`0.005..0.25 m`) between overlapping solid neighbours by moving the upper or smaller part until
     * it meets its neighbour cleanly (IW-48). Grounded parts stay on the ground. Runs only for designs with tapered boxes
     * so older answers remain unchanged.
     */
    internal fun closeSmallGaps(parts: List<Part>): List<Part> {
        val out = ArrayList<Part>(parts)
        class Bounds(val minX: Float, val minY: Float, val minZ: Float, val maxX: Float, val maxY: Float, val maxZ: Float) {
            val volume: Float get() = max(0f, maxX - minX) * max(0f, maxY - minY) * max(0f, maxZ - minZ)
        }
        fun boundsOf(p: Part): Bounds? = when (p) {
            is Limb -> {
                val n = p.nodes
                if (n.isEmpty()) null else {
                    var ax = Float.MAX_VALUE; var ay = Float.MAX_VALUE; var az = Float.MAX_VALUE
                    var bx = -Float.MAX_VALUE; var by = -Float.MAX_VALUE; var bz = -Float.MAX_VALUE
                    var i = 0
                    while (i < n.size) {
                        val r = n[i + 3]
                        ax = min(ax, n[i] - r); bx = max(bx, n[i] + r)
                        ay = min(ay, n[i + 1] - r); by = max(by, n[i + 1] + r)
                        az = min(az, n[i + 2] - r); bz = max(bz, n[i + 2] + r)
                        i += 4
                    }
                    Bounds(ax, ay, az, bx, by, bz)
                }
            }
            is Ball -> if (p.cut) null else Bounds(
                p.center.x - p.radii.x, p.center.y - p.radii.y, p.center.z - p.radii.z,
                p.center.x + p.radii.x, p.center.y + p.radii.y, p.center.z + p.radii.z,
            )
            is Box -> {
                val rb = RoundBox(p, 0f)
                Bounds(rb.lo[0], rb.lo[1], rb.lo[2], rb.hi[0], rb.hi[1], rb.hi[2])
            }
        }
        fun shift(p: Part, dx: Float, dy: Float, dz: Float): Part = when (p) {
            is Limb -> Limb(FloatArray(p.nodes.size) { k ->
                when (k % 4) { 0 -> p.nodes[k] + dx; 1 -> p.nodes[k] + dy; 2 -> p.nodes[k] + dz; else -> p.nodes[k] }
            }, p.blend, p.mirror, p.move).also { it.tag = p.tag }
            is Ball -> Ball(P3(p.center.x + dx, p.center.y + dy, p.center.z + dz), p.radii, p.cut, p.blend, p.mirror).also { it.tag = p.tag }
            is Box -> Box(
                P3(p.center.x + dx, p.center.y + dy, p.center.z + dz), p.half, p.round, p.yaw, p.blend, p.mirror,
                p.taperX, p.taperZ, p.shiftX, p.shiftZ,
            ).also { it.tag = p.tag }
        }
        repeat(2) {
            val boxes = Array(out.size) { boundsOf(out[it]) }
            for (i in out.indices) {
                val a = boxes[i] ?: continue
                if (a.minY <= 0.15f) continue // Keep ground-resting parts anchored.
                var bestGap = MAX_JOIN_GAP + 1e-4f
                var moveX = 0f; var moveY = 0f; var moveZ = 0f
                for (j in out.indices) {
                    if (i == j) continue
                    val b = boxes[j] ?: continue
                    if (out[i].mirror != out[j].mirror) continue
                    val ox = min(a.maxX, b.maxX) - max(a.minX, b.minX)
                    val oy = min(a.maxY, b.maxY) - max(a.minY, b.minY)
                    val oz = min(a.maxZ, b.maxZ) - max(a.minZ, b.minZ)
                    // Vertical seating: upper part drops onto lower overlapping support.
                    if (ox > 0.04f && oz > 0.04f) {
                        val gap = a.minY - b.maxY
                        if (gap in MIN_JOIN_GAP..MAX_JOIN_GAP && gap < bestGap) {
                            bestGap = gap; moveX = 0f; moveY = -(gap + JOIN_OVERLAP); moveZ = 0f
                        }
                    }
                    // Horizontal seating: smaller ungrounded neighbour pulls into larger neighbour.
                    if (a.volume < b.volume && oy > 0.04f && oz > 0.04f) {
                        val gapR = b.minX - a.maxX
                        val gapL = a.minX - b.maxX
                        if (gapR in MIN_JOIN_GAP..MAX_JOIN_GAP && gapR < bestGap) {
                            bestGap = gapR; moveX = gapR + JOIN_OVERLAP; moveY = 0f; moveZ = 0f
                        } else if (gapL in MIN_JOIN_GAP..MAX_JOIN_GAP && gapL < bestGap) {
                            bestGap = gapL; moveX = -(gapL + JOIN_OVERLAP); moveY = 0f; moveZ = 0f
                        }
                    }
                    if (a.volume < b.volume && ox > 0.04f && oy > 0.04f) {
                        val gapF = b.minZ - a.maxZ
                        val gapB = a.minZ - b.maxZ
                        if (gapF in MIN_JOIN_GAP..MAX_JOIN_GAP && gapF < bestGap) {
                            bestGap = gapF; moveX = 0f; moveY = 0f; moveZ = gapF + JOIN_OVERLAP
                        } else if (gapB in MIN_JOIN_GAP..MAX_JOIN_GAP && gapB < bestGap) {
                            bestGap = gapB; moveX = 0f; moveY = 0f; moveZ = -(gapB + JOIN_OVERLAP)
                        }
                    }
                }
                if (bestGap <= MAX_JOIN_GAP) {
                    out[i] = shift(out[i], moveX, moveY, moveZ)
                    boxes[i] = boundsOf(out[i])
                }
            }
        }
        return out
    }

    // --- primitives ---

    private abstract class Shape(val blend: Float, val mirror: Boolean) {
        val lo = FloatArray(3)
        val hi = FloatArray(3)
        abstract fun distance(x: Float, y: Float, z: Float): Float

        /** How far outside its box this solid can change the field. */
        fun pad(step: Float) = blend + step * 3

        fun span(axis: Int, a: Float, b: Float) {
            lo[axis] = min(a, b); hi[axis] = max(a, b)
        }
    }

    private class Segment(n: FloatArray, a: Int, b: Int, minRadius: Float, blend: Float, mirror: Boolean) :
        Shape(blend, mirror) {
        private val ax = n[a]; private val ay = n[a + 1]; private val az = n[a + 2]
        private val ar = max(n[a + 3], minRadius)
        private val br = max(n[b + 3], minRadius)
        private val dx = n[b] - ax; private val dy = n[b + 1] - ay; private val dz = n[b + 2] - az
        private val inv = 1f / max(dx * dx + dy * dy + dz * dz, 1e-6f)

        init {
            val r = max(ar, br)
            for (k in 0..2) span(k, min(n[a + k], n[b + k]) - r, max(n[a + k], n[b + k]) + r)
        }

        override fun distance(x: Float, y: Float, z: Float): Float {
            val px = x - ax; val py = y - ay; val pz = z - az
            val h = ((px * dx + py * dy + pz * dz) * inv).coerceIn(0f, 1f)
            val qx = px - dx * h; val qy = py - dy * h; val qz = pz - dz * h
            return sqrt(qx * qx + qy * qy + qz * qz) - (ar + (br - ar) * h)
        }
    }

    private class Ellipsoid(val c: P3, r: P3, minRadius: Float, blend: Float, mirror: Boolean) : Shape(blend, mirror) {
        private val rx = max(r.x, minRadius); private val ry = max(r.y, minRadius); private val rz = max(r.z, minRadius)

        init {
            span(0, c.x - rx, c.x + rx); span(1, c.y - ry, c.y + ry); span(2, c.z - rz, c.z + rz)
        }

        override fun distance(x: Float, y: Float, z: Float): Float {
            val u = (x - c.x) / rx; val v = (y - c.y) / ry; val w = (z - c.z) / rz
            val k = sqrt(u * u + v * v + w * w)
            val gx = u / rx; val gy = v / ry; val gz = w / rz
            val g = sqrt(gx * gx + gy * gy + gz * gz)
            return if (g < 1e-6f) -min(rx, min(ry, rz)) else k * (k - 1f) / g
        }
    }

    private class RoundBox(b: Box, minRadius: Float) : Shape(b.blend, b.mirror) {
        private val c = b.center
        private val hx = max(b.half.x, minRadius); private val hy = max(b.half.y, minRadius); private val hz = max(b.half.z, minRadius)
        private val r = min(b.round, min(hx, min(hy, hz)))
        private val co = cos(b.yaw * PI / 180).toFloat()
        private val si = sin(b.yaw * PI / 180).toFloat()
        private val tapered = b.hasTaper
        private val tx = b.taperX
        private val tz = b.taperZ
        private val sx = b.shiftX
        private val sz = b.shiftZ
        // Inverse normal lengths for exact Euclidean side planes of the tapered/shifted prism.
        private val slopeX = (tx * hx) / (2f * hy)
        private val slopeCX = sx / (2f * hy)
        private val slopeZ = (tz * hz) / (2f * hy)
        private val slopeCZ = sz / (2f * hy)
        private val invR = 1f / sqrt(1f + (slopeX - slopeCX) * (slopeX - slopeCX))
        private val invL = 1f / sqrt(1f + (slopeX + slopeCX) * (slopeX + slopeCX))
        private val invF = 1f / sqrt(1f + (slopeZ - slopeCZ) * (slopeZ - slopeCZ))
        private val invB = 1f / sqrt(1f + (slopeZ + slopeCZ) * (slopeZ + slopeCZ))

        init {
            if (!tapered) {
                val ex = abs(co) * hx + abs(si) * hz
                val ez = abs(si) * hx + abs(co) * hz
                span(0, c.x - ex, c.x + ex); span(1, c.y - hy, c.y + hy); span(2, c.z - ez, c.z + ez)
            } else {
                val thx = hx * (1f - tx); val thz = hz * (1f - tz)
                var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
                var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
                for (top in 0..1) {
                    val ox = if (top == 1) sx else 0f
                    val oz = if (top == 1) sz else 0f
                    val wx = if (top == 1) thx else hx
                    val wz = if (top == 1) thz else hz
                    for (ix in -1..1 step 2) for (iz in -1..1 step 2) {
                        val lx = ox + ix * wx
                        val lz = oz + iz * wz
                        val wxp = c.x + lx * co + lz * si
                        val wzp = c.z - lx * si + lz * co
                        if (wxp < minX) minX = wxp; if (wxp > maxX) maxX = wxp
                        if (wzp < minZ) minZ = wzp; if (wzp > maxZ) maxZ = wzp
                    }
                }
                span(0, minX, maxX); span(1, c.y - hy, c.y + hy); span(2, minZ, maxZ)
            }
        }

        override fun distance(x: Float, y: Float, z: Float): Float {
            val px = x - c.x; val pz = z - c.z
            val lx = px * co - pz * si
            val ly = y - c.y
            val lz = px * si + pz * co
            if (!tapered) {
                val qx = abs(lx) - hx + r
                val qy = abs(ly) - hy + r
                val qz = abs(lz) - hz + r
                val ox = max(qx, 0f); val oy = max(qy, 0f); val oz = max(qz, 0f)
                return sqrt(ox * ox + oy * oy + oz * oz) + min(max(qx, max(qy, qz)), 0f) - r
            }
            val u = (ly + hy) / (2f * hy)
            val ox = sx * u
            val oz = sz * u
            val hxAt = hx * (1f - tx * u)
            val hzAt = hz * (1f - tz * u)
            val dRight = (lx - ox - hxAt) * invR
            val dLeft = (-lx + ox - hxAt) * invL
            val dFront = (lz - oz - hzAt) * invF
            val dBack = (-lz + oz - hzAt) * invB
            val qx = max(dLeft, dRight) + r
            val qy = abs(ly) - hy + r
            val qz = max(dFront, dBack) + r
            val cx = max(qx, 0f); val cy = max(qy, 0f); val cz = max(qz, 0f)
            return sqrt(cx * cx + cy * cy + cz * cz) + min(max(qx, max(qy, qz)), 0f) - r
        }
    }

    private class Shapes(val solids: List<Shape>, val cuts: List<Shape>)

    /**
     * Encloses everything the solids can change, however much their blends add up, so the outermost
     * layers always stay outside and the surface is never cut open. Cuts only remove, so they do not count.
     */
    private class Grid(s: Shapes, step: Float) {
        val ox = s.solids.minOf { it.lo[0] - it.pad(step) } - step * 2
        val oy = s.solids.minOf { it.lo[1] - it.pad(step) } - step * 2
        val zero = ceil(-s.solids.minOf { (if (it.mirror) min(it.lo[2], -it.hi[2]) else it.lo[2]) - it.pad(step) } / step).toInt() + 2
        val nx = floor((s.solids.maxOf { it.hi[0] + it.pad(step) } - ox) / step).toInt() + 2
        val ny = floor((s.solids.maxOf { it.hi[1] + it.pad(step) } - oy) / step).toInt() + 2
        val nz = zero + floor(s.solids.maxOf { (if (it.mirror) max(it.hi[2], -it.lo[2]) else it.hi[2]) + it.pad(step) } / step).toInt() + 2
        val cells = nx.toDouble() * ny * nz
    }

    /**
     * Solids the grid cannot hold are thickened. No point is farther than sqrt(3)/2 = 0.866 steps from a
     * grid point, so a limb of this radius always covers an unbroken row of them, at any place and angle.
     */
    private fun shapes(parts: List<Part>, step: Float): Shapes {
        val thin = step * 0.87f
        val solids = ArrayList<Shape>()
        val cuts = ArrayList<Shape>()
        for (p in parts) when (p) {
            is Limb -> {
                val last = p.nodes.size / 4 - 1
                if (last == 0) solids.add(Segment(p.nodes, 0, 0, thin, p.blend, p.mirror))
                for (i in 0 until last) solids.add(Segment(p.nodes, i * 4, i * 4 + 4, thin, p.blend, p.mirror))
            }
            is Ball ->
                if (p.cut) cuts.add(Ellipsoid(p.center, p.radii, 0f, 0f, p.mirror))
                else solids.add(Ellipsoid(p.center, p.radii, thin, p.blend, p.mirror))
            is Box -> solids.add(RoundBox(p, thin))
        }
        return Shapes(solids, cuts)
    }

    // --- field ---

    /** Finest step allowed by the cell limit and by the total work of filling around every part. */
    private fun startStep(parts: List<Part>, limits: FormLimits): Float {
        var step = limits.sculptureStep
        var tries = 0
        while (true) {
            val s = shapes(parts, step)
            var work = 0.0
            for (q in s.solids + s.cuts) {
                val pad = q.pad(step)
                val cells = (0..2).fold(1.0) { v, k -> v * ((q.hi[k] - q.lo[k] + 2 * pad) / step + 1) }
                work += if (q.mirror) cells * 2 else cells
            }
            // The cell limit always holds. The work of very many parts stops shrinking with the step.
            val over = max(Grid(s, step).cells / limits.fieldCells, if (tries++ < 8) work / limits.fieldSamples else 0.0)
            if (over <= 1) return step
            step *= cbrt(over).toFloat() * 1.02f
        }
    }

    private fun fill(parts: List<Part>, step: Float, cancel: CancelCheck): SculptField {
        val s = shapes(parts, step)
        val grid = Grid(s, step)
        val ox = grid.ox; val oy = grid.oy; val zero = grid.zero
        val nx = grid.nx; val ny = grid.ny; val nz = grid.nz
        val f = FloatArray(nx * ny * nz) { 1f }
        val field = SculptField(nx, ny, nz, ox, oy, step, zero, f)

        for (q in s.solids + s.cuts) {
            val cut = q in s.cuts
            val pad = if (cut) step * 2 else q.pad(step)
            val zLo = q.lo[2]
            val zHi = q.hi[2]
            // A part and its mirror image are fused in one pass, so blending order cannot break symmetry.
            val together = q.mirror && zLo <= pad && zHi >= -pad
            val ranges = when {
                !q.mirror -> listOf(zLo to zHi)
                together -> listOf(min(zLo, -zHi) to max(zHi, -zLo))
                else -> listOf(zLo to zHi, -zHi to -zLo)
            }
            val i0 = max(0, ceil((q.lo[0] - pad - ox) / step).toInt())
            val i1 = min(nx - 1, floor((q.hi[0] + pad - ox) / step).toInt())
            val j0 = max(0, ceil((q.lo[1] - pad - oy) / step).toInt())
            val j1 = min(ny - 1, floor((q.hi[1] + pad - oy) / step).toInt())
            val blend = max(q.blend, 1e-4f)
            for ((n, range) in ranges.withIndex()) {
                val k0 = max(0, ceil((range.first - pad) / step).toInt() + zero)
                val k1 = min(nz - 1, floor((range.second + pad) / step).toInt() + zero)
                val flip = if (n == 1) -1f else 1f
                for (k in k0..k1) {
                    cancel.check()
                    val z = field.z(k) * flip
                    for (j in j0..j1) {
                        val y = oy + j * step
                        var at = field.index(i0, j, k)
                        for (i in i0..i1) {
                            val x = ox + i * step
                            var d = q.distance(x, y, z)
                            if (cut) {
                                if (together) d = min(d, q.distance(x, y, -z))
                                if (-d > f[at]) f[at] = -d
                            } else {
                                if (together) d = smoothMin(d, q.distance(x, y, -z), blend)
                                f[at] = smoothMin(f[at], d, blend)
                            }
                            at++
                        }
                    }
                }
            }
        }
        return field
    }

    private fun smoothMin(a: Float, b: Float, k: Float): Float {
        val h = max(k - abs(a - b), 0f) / k
        return min(a, b) - h * h * k * 0.25f
    }

    /**
     * Fills one corner of every grid face whose inside corners touch only diagonally. Without this, two
     * sheets of the surface can share an edge and the mesh is not closed. Filling stays within the box
     * around the solid, so it ends.
     */
    private fun closeDiagonals(field: SculptField, cancel: CancelCheck) {
        val f = field.values
        val nx = field.nx
        val up = nx * field.ny
        val inside = -field.step * 1e-3f
        fun fix(a: Int, b: Int, c: Int, d: Int): Boolean {
            val sa = f[a] < 0f
            if (sa != (f[d] < 0f) || (f[b] < 0f) != (f[c] < 0f) || sa == (f[b] < 0f)) return false
            if (sa) f[if (f[b] <= f[c]) b else c] = inside else f[if (f[a] <= f[d]) a else d] = inside
            return true
        }
        do {
            var changed = false
            for (k in 0 until field.nz - 1) {
                cancel.check()
                for (j in 0 until field.ny - 1) {
                    var n = field.index(0, j, k)
                    for (i in 0 until nx - 1) {
                        if (fix(n, n + 1, n + nx, n + nx + 1)) changed = true
                        if (fix(n, n + 1, n + up, n + up + 1)) changed = true
                        if (fix(n, n + nx, n + up, n + up + nx)) changed = true
                        n++
                    }
                }
            }
        } while (changed)
    }

    // --- surface nets ---

    /** Every grid edge that crosses the surface becomes one quad. */
    private fun triangles(field: SculptField): Int {
        val f = field.values
        val nx = field.nx
        val up = nx * field.ny
        var quads = 0
        for (k in 1 until field.nz - 1) for (j in 1 until field.ny - 1) {
            var n = field.index(1, j, k)
            for (i in 1 until nx - 1) {
                val s = f[n] < 0f
                if (s != (f[n + 1] < 0f)) quads++
                if (s != (f[n + nx] < 0f)) quads++
                if (s != (f[n + up] < 0f)) quads++
                n++
            }
        }
        return quads * 2
    }

    private fun surface(field: SculptField, color: Int, cancel: CancelCheck, sharp: Boolean): FormMesh? {
        val f = field.values
        val nx = field.nx; val ny = field.ny; val nz = field.nz
        val up = nx * ny
        val step = field.step
        val out = MeshBuffer()
        out.color(color)
        val cell = IntArray(f.size) { -1 }
        val g = FloatArray(8)
        val cross = FloatArray(12 * 3)
        for (k in 0 until nz - 1) {
            cancel.check()
            for (j in 0 until ny - 1) for (i in 0 until nx - 1) {
                val n = field.index(i, j, k)
                var mask = 0
                for (c in 0..7) {
                    val v = f[n + (c and 1) + (c shr 1 and 1) * nx + (c shr 2) * up]
                    g[c] = v
                    if (v < 0f) mask = mask or (1 shl c)
                }
                if (mask == 0 || mask == 255) continue
                var x = 0f; var y = 0f; var z = 0f; var count = 0
                for (e in 0 until 12) {
                    val a = EDGE_A[e]; val b = EDGE_B[e]
                    if ((mask shr a and 1) == (mask shr b and 1)) continue
                    // Keep off the grid points, where neighbouring vertices would collapse together.
                    val t = (g[a] / (g[a] - g[b])).coerceIn(0.02f, 0.98f)
                    val axis = b - a
                    val lx = (a and 1) + if (axis == 1) t else 0f
                    val ly = (a shr 1 and 1) + if (axis == 2) t else 0f
                    val lz = (a shr 2) + if (axis == 4) t else 0f
                    if (sharp) {
                        cross[count * 3] = lx
                        cross[count * 3 + 1] = ly
                        cross[count * 3 + 2] = lz
                    }
                    x += lx; y += ly; z += lz
                    count++
                }
                var vx = x / count
                var vy = y / count
                var vz = z / count
                if (sharp && count >= 3) {
                    val wx0 = field.originX + i * step
                    val wy0 = field.originY + j * step
                    val wz0 = field.z(k)
                    val eps = step * 0.2f
                    // Damped 3x3 QEF (Dual Contouring) pulls vertices onto sharp ridges and corners inside the cell.
                    var a00 = QEF_LAMBDA; var a01 = 0f; var a02 = 0f
                    var a11 = QEF_LAMBDA; var a12 = 0f; var a22 = QEF_LAMBDA
                    var b0 = 0f; var b1 = 0f; var b2 = 0f
                    for (m in 0 until count) {
                        val px = wx0 + cross[m * 3] * step
                        val py = wy0 + cross[m * 3 + 1] * step
                        val pz = wz0 + cross[m * 3 + 2] * step
                        var nxv = field.sample(px + eps, py, pz) - field.sample(px - eps, py, pz)
                        var nyv = field.sample(px, py + eps, pz) - field.sample(px, py - eps, pz)
                        var nzv = field.sample(px, py, pz + eps) - field.sample(px, py, pz - eps)
                        val nl = sqrt(nxv * nxv + nyv * nyv + nzv * nzv)
                        if (nl < 1e-6f) continue
                        nxv /= nl; nyv /= nl; nzv /= nl
                        val rx = cross[m * 3] - vx
                        val ry = cross[m * 3 + 1] - vy
                        val rz = cross[m * 3 + 2] - vz
                        val d = nxv * rx + nyv * ry + nzv * rz
                        a00 += nxv * nxv; a01 += nxv * nyv; a02 += nxv * nzv
                        a11 += nyv * nyv; a12 += nyv * nzv; a22 += nzv * nzv
                        b0 += nxv * d; b1 += nyv * d; b2 += nzv * d
                    }
                    val c00 = a11 * a22 - a12 * a12
                    val c01 = a02 * a12 - a01 * a22
                    val c02 = a01 * a12 - a02 * a11
                    val det = a00 * c00 + a01 * c01 + a02 * c02
                    if (abs(det) > 1e-7f) {
                        val c11 = a00 * a22 - a02 * a02
                        val c12 = a01 * a02 - a00 * a12
                        val c22 = a00 * a11 - a01 * a01
                        val inv = 1f / det
                        val dx = (c00 * b0 + c01 * b1 + c02 * b2) * inv
                        val dy = (c01 * b0 + c11 * b1 + c12 * b2) * inv
                        val dz = (c02 * b0 + c12 * b1 + c22 * b2) * inv
                        vx = (vx + dx).coerceIn(0.02f, 0.98f)
                        vy = (vy + dy).coerceIn(0.02f, 0.98f)
                        vz = (vz + dz).coerceIn(0.02f, 0.98f)
                    }
                }
                cell[n] = out.vertex(
                    field.originX + (i + vx) * step,
                    field.originY + (j + vy) * step,
                    field.z(k) + vz * step,
                )
            }
        }
        fun quad(a: Int, b: Int, c: Int, d: Int, inside: Boolean) {
            if (inside) {
                out.triangle(cell[a], cell[b], cell[c]); out.triangle(cell[a], cell[c], cell[d])
            } else {
                out.triangle(cell[a], cell[c], cell[b]); out.triangle(cell[a], cell[d], cell[c])
            }
        }
        for (k in 1 until nz - 1) {
            cancel.check()
            for (j in 1 until ny - 1) for (i in 1 until nx - 1) {
                val n = field.index(i, j, k)
                val s = f[n] < 0f
                if (s != (f[n + 1] < 0f)) quad(n - nx - up, n - up, n, n - nx, s)
                if (s != (f[n + nx] < 0f)) quad(n - 1 - up, n - 1, n, n - up, s)
                if (s != (f[n + up] < 0f)) quad(n - 1 - nx, n - nx, n, n - 1, s)
            }
        }
        return out.build(dropDegenerate = false)
    }

    private const val COARSE_CELLS = 60_000.0
    private const val QEF_LAMBDA = 0.02f
    private const val MIN_JOIN_GAP = 0.005f
    private const val MAX_JOIN_GAP = 0.25f
    private const val JOIN_OVERLAP = 0.02f
    private val EDGE_A = intArrayOf(0, 2, 4, 6, 0, 1, 4, 5, 0, 1, 2, 3)
    private val EDGE_B = intArrayOf(1, 3, 5, 7, 2, 3, 6, 7, 4, 5, 6, 7)
}
