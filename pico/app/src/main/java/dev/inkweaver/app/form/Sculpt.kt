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
        var step = startStep(parts, limits)

        // A small grid predicts the step that meets the triangle budget, so the full grid is rarely redone.
        val coarse = step * cbrt(Grid(shapes(parts, step), step).cells / COARSE_CELLS).toFloat()
        if (coarse > step * 1.2f) {
            val rough = fill(parts, coarse, cancel)
            step = max(step, coarse * sqrt(triangles(rough) / (limits.sculptureTriangles * 0.92f)))
        }
        var tries = 0
        while (true) {
            val field = fill(parts, step, cancel)
            closeDiagonals(field, cancel)
            val count = triangles(field)
            if (count <= limits.sculptureTriangles) {
                return surface(field, color, cancel)?.let { Sculpture(it, field) }
            }
            tries++
            step *= max(sqrt(count.toFloat() / limits.sculptureTriangles), 1f) * if (tries < 4) 1.02f else 1.25f
        }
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

        init {
            val ex = abs(co) * hx + abs(si) * hz
            val ez = abs(si) * hx + abs(co) * hz
            span(0, c.x - ex, c.x + ex); span(1, c.y - hy, c.y + hy); span(2, c.z - ez, c.z + ez)
        }

        override fun distance(x: Float, y: Float, z: Float): Float {
            val px = x - c.x; val pz = z - c.z
            val qx = abs(px * co - pz * si) - hx + r
            val qy = abs(y - c.y) - hy + r
            val qz = abs(px * si + pz * co) - hz + r
            val ox = max(qx, 0f); val oy = max(qy, 0f); val oz = max(qz, 0f)
            return sqrt(ox * ox + oy * oy + oz * oz) + min(max(qx, max(qy, qz)), 0f) - r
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

    private fun surface(field: SculptField, color: Int, cancel: CancelCheck): FormMesh? {
        val f = field.values
        val nx = field.nx; val ny = field.ny; val nz = field.nz
        val up = nx * ny
        val step = field.step
        val out = MeshBuffer()
        out.color(color)
        val cell = IntArray(f.size) { -1 }
        val g = FloatArray(8)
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
                    x += (a and 1) + if (axis == 1) t else 0f
                    y += (a shr 1 and 1) + if (axis == 2) t else 0f
                    z += (a shr 2) + if (axis == 4) t else 0f
                    count++
                }
                cell[n] = out.vertex(
                    field.originX + (i + x / count) * step,
                    field.originY + (j + y / count) * step,
                    field.z(k) + z / count * step,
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
    private val EDGE_A = intArrayOf(0, 2, 4, 6, 0, 1, 4, 5, 0, 1, 2, 3)
    private val EDGE_B = intArrayOf(1, 3, 5, 7, 2, 3, 6, 7, 4, 5, 6, 7)
}
