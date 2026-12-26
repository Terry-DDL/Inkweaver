package dev.inkweaver.app.form

import java.util.concurrent.atomic.AtomicInteger
import java.util.function.IntConsumer
import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Signed distance samples on a grid, in metres, negative inside. Kept so eyes can settle on the surface. */
class SculptField internal constructor(
    val nx: Int, val ny: Int, val nz: Int,
    val originX: Float, val originY: Float, val step: Float,
    /** Grid layer that lies exactly on z = 0, which keeps mirrored designs symmetrical. */
    internal val zeroLayer: Int,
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

class Sculpture(
    val mesh: FormMesh,
    val field: SculptField,
    /** The shells of a walker, whose [mesh] is the trunk and each leg by itself; null for one skin (IW-114). */
    val shells: LegShells? = null,
)

/** Fuses parts with a smooth-union distance field and extracts the surface with surface nets. */
object Sculptor {
    /** A shape over fewer grid points than this is not worth sharing out. */
    private const val SHARE_FROM = 4_000L
    private const val SHARED_AT_ONCE = 16

    /**
     * @param organic when true (living creatures), applies universal anatomical sculpting: tight intra-limb joints,
     *   proportion-capped blends, muscle-to-tendon limb profiles, laterally refined trunks, grounded paws/toes, and
     *   crisp crease QEF (IW-65).
     * @return null when there is no solid part, or the cuts removed everything.
     */
    fun build(
        parts: List<Part>,
        color: Int,
        limits: FormLimits = FormLimits(),
        cancel: CancelCheck = CancelCheck.NEVER,
        organic: Boolean = false,
        frontX: Float = -1f,
        frontZ: Float = 0f,
        eyes: List<Eye> = emptyList(),
        lifeTemper: LifeTemper? = null,
        details: List<Detail> = emptyList(),
        material: SubjectMaterial = SubjectMaterial.SOFT,
        declaredLegs: Int? = null,
        walkingLegs: List<WalkingLeg> = emptyList(),
        // Nothing is left below this height: the flat belly of what rests on the ground.
        floor: Float? = null,
    ): Sculpture? {
        if (parts.none { it !is Ball || !it.cut }) return null
        val sharp = parts.any { it is Box && it.hasTaper }
        val joined = when {
            sharp -> closeSmallGaps(parts, MAX_JOIN_GAP)
            !organic && parts.any { it is Box } -> closeSmallGaps(parts, 0.08f)
            else -> parts
        }
        val ctx = if (organic) {
            OrganicContext.of(joined, frontX, frontZ, eyes, lifeTemper, details, material, declaredLegs)
        } else null
        var step = startStep(joined, limits, ctx)

        // A small grid predicts the step that meets the triangle budget, so the full grid is rarely redone.
        val coarse = step * cbrt(Grid(shapes(joined, step, ctx), step).cells / COARSE_CELLS).toFloat()
        if (coarse > step * 1.2f) {
            val rough = fill(joined, coarse, cancel, ctx)
            flatten(rough, floor)
            step = max(step, coarse * sqrt(triangles(rough) / (limits.sculptureTriangles * 0.92f)))
        }
        // closeSmallGaps keeps the order of the parts, so a leg is found again by its place.
        val walking = walkingLegs.mapNotNull { leg ->
            val limb = joined.getOrNull(leg.identity.partIndex) as? Limb ?: return@mapNotNull null
            WalkingLeg(leg.identity, limb)
        }
        var tries = 0
        while (true) {
            val field = fill(joined, step, cancel, ctx)
            // The shells blend the whole body once more: kept as it was before the corners are filled.
            val poured = if (ctx != null && walking.isNotEmpty()) field.values.copyOf() else null
            flatten(field, floor)
            closeDiagonals(field, cancel)
            val count = triangles(field)
            if (count <= limits.sculptureTriangles) {
                if (ctx != null && walking.isNotEmpty()) {
                    shells(joined, walking, field, poured!!, count, limits.sculptureTriangles, color, cancel, sharp, ctx)?.let { return it }
                }
                return surface(field, color, cancel, sharp, organic)?.let { Sculpture(it, field) }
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
    internal fun closeSmallGaps(parts: List<Part>, maxGap: Float = MAX_JOIN_GAP): List<Part> {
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
        repeat(2) {
            val boxes = Array(out.size) { boundsOf(out[it]) }
            for (i in out.indices) {
                val a = boxes[i] ?: continue
                if (a.minY <= 0.15f) continue // Keep ground-resting parts anchored.
                // What a neck or a stalk already holds, and the stalk itself, hang where they were meant to.
                if (out.indices.any { j ->
                        val b = boxes[j]
                        j != i && b != null && (
                            stalk(out[j], a.minX, a.minY, a.minZ, a.maxX, a.maxY, a.maxZ) ||
                                stalk(out[i], b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ)
                            )
                    }
                ) continue
                var bestGap = maxGap + 1e-4f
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
                        if (gap in MIN_JOIN_GAP..maxGap && gap < bestGap) {
                            bestGap = gap; moveX = 0f; moveY = -(gap + JOIN_OVERLAP); moveZ = 0f
                        }
                    }
                    // Horizontal seating: smaller ungrounded neighbour pulls into larger neighbour.
                    if (a.volume < b.volume && oy > 0.04f && oz > 0.04f) {
                        val gapR = b.minX - a.maxX
                        val gapL = a.minX - b.maxX
                        if (gapR in MIN_JOIN_GAP..maxGap && gapR < bestGap) {
                            bestGap = gapR; moveX = gapR + JOIN_OVERLAP; moveY = 0f; moveZ = 0f
                        } else if (gapL in MIN_JOIN_GAP..maxGap && gapL < bestGap) {
                            bestGap = gapL; moveX = -(gapL + JOIN_OVERLAP); moveY = 0f; moveZ = 0f
                        }
                    }
                    if (a.volume < b.volume && ox > 0.04f && oy > 0.04f) {
                        val gapF = b.minZ - a.maxZ
                        val gapB = a.minZ - b.maxZ
                        if (gapF in MIN_JOIN_GAP..maxGap && gapF < bestGap) {
                            bestGap = gapF; moveX = 0f; moveY = 0f; moveZ = gapF + JOIN_OVERLAP
                        } else if (gapB in MIN_JOIN_GAP..maxGap && gapB < bestGap) {
                            bestGap = gapB; moveX = 0f; moveY = 0f; moveZ = -(gapB + JOIN_OVERLAP)
                        }
                    }
                }
                if (bestGap <= maxGap) {
                    out[i] = out[i].moved(moveX, moveY, moveZ)
                    boxes[i] = boundsOf(out[i])
                }
            }
        }
        return out
    }

    /** An end of the limb [p] lies within the given bounds. */
    private fun stalk(p: Part, x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float): Boolean =
        p is Limb && p.nodes.size >= 8 && intArrayOf(0, p.nodes.size - 4).any {
            p.nodes[it] in x0..x1 && p.nodes[it + 1] in y0..y1 && p.nodes[it + 2] in z0..z1
        }

    /**
     * Solids the grid cannot hold are thickened. No point is farther than sqrt(3)/2 = 0.866 steps from a
     * grid point, so a limb of this radius always covers an unbroken row of them, at any place and angle.
     */
    internal fun shapes(parts: List<Part>, step: Float, ctx: OrganicContext?, spined: Boolean = true): Shapes {
        val thin = step * 0.87f
        val strandThin = step * 1.15f
        val solids = ArrayList<Shape>()
        val cuts = ArrayList<Shape>()
        val ordered = ArrayList<Pair<Shape, Boolean>>()
        for (p in parts) when (p) {
            is Limb -> {
                if (ctx != null && p.nodes.size >= 4) {
                    val minR = if (p.move == PartMove.WAVE) strandThin else thin
                    val sh = OrganicLimb(p, minR, ctx, girdled = spined)
                    solids.add(sh); ordered.add(sh to false)
                } else if (p.nodes.size >= 12) {
                    val curved = Curve.resampleLimb(p.nodes, p.move, isLeg = false, organic = false)
                    val sh = CurvedLimb(curved, thin, p.blend, p.mirror)
                    solids.add(sh); ordered.add(sh to false)
                } else {
                    val last = p.nodes.size / 4 - 1
                    if (last == 0) {
                        val sh = Segment(p.nodes, 0, 0, thin, p.blend, p.mirror)
                        solids.add(sh); ordered.add(sh to false)
                    }
                    for (i in 0 until last) {
                        val sh = Segment(p.nodes, i * 4, i * 4 + 4, thin, p.blend, p.mirror)
                        solids.add(sh); ordered.add(sh to false)
                    }
                }
            }
            is Ball ->
                if (p.cut) {
                    val mCut = ctx?.mouthCurveCut
                    if (mCut != null && p === mCut.first) {
                        // Carve a subtle mouth crease directly along the curved mouth line so there is never a double mouth (IW-81).
                        val ln = mCut.second
                        val pts = ln.points
                        val creaseR = max(p.radii.y * 0.72f, ln.radius * 0.85f)
                        val nodes = FloatArray(pts.size * 4)
                        for (i in pts.indices) {
                            nodes[i * 4] = pts[i].x
                            nodes[i * 4 + 1] = pts[i].y
                            nodes[i * 4 + 2] = pts[i].z
                            nodes[i * 4 + 3] = creaseR
                        }
                        val sh = CurvedLimb(nodes, creaseR * 0.7f, 0f, p.mirror)
                        cuts.add(sh); ordered.add(sh to true)
                    } else if (ctx != null && p in ctx.beakTipCuts) {
                        // Trim horizontal beak-parting cut slightly back from the thin tip so the beak stays whole (IW-86).
                        val trimR = P3(p.radii.x * 0.66f, p.radii.y * 0.72f, p.radii.z * 0.66f)
                        val shift = max(p.radii.x, p.radii.z) * 0.24f
                        val cShifted = P3(p.center.x - ctx.frontX * shift, p.center.y, p.center.z - ctx.frontZ * shift)
                        val sh = Ellipsoid(cShifted, trimR, 0f, 0f, p.mirror)
                        cuts.add(sh); ordered.add(sh to true)
                    } else {
                        val sh = Ellipsoid(p.center, p.radii, 0f, 0f, p.mirror)
                        cuts.add(sh); ordered.add(sh to true)
                    }
                } else if (ctx != null) {
                    val minR = max(min(p.radii.x, min(p.radii.y, p.radii.z)), thin)
                    val maxR = max(p.radii.x, max(p.radii.y, p.radii.z))
                    // Soften structural torso/waist/shoulder/head ball joints while keeping dressed heads & crisp accents clean (IW-86).
                    val isStructural = minR >= 0.13f && minR >= maxR * 0.38f && !(p === ctx.faceTarget && p.color != null)
                    val organicBlend = if (isStructural) {
                        val floor = if (p === ctx.faceTarget) min(minR * 0.36f, 0.12f) else min(minR * 0.62f, 0.22f)
                        max(p.blend, floor).coerceAtMost(min(minR * 0.72f, 0.26f))
                    } else {
                        min(p.blend, max(minR * 0.46f, 0.03f))
                    }
                    val relief = if (p === ctx.faceTarget) ctx.faceRelief else null
                    val trunkProf = if (!p.mirror && p !== ctx.faceTarget && isStructural) ctx.trunkProfileForBall(p) else null
                    val sh = Ellipsoid(p.center, p.radii, thin, organicBlend, p.mirror, sculpted = true, face = relief, trunk = trunkProf)
                    solids.add(sh); ordered.add(sh to false)
                } else {
                    val sh = Ellipsoid(p.center, p.radii, thin, p.blend, p.mirror)
                    solids.add(sh); ordered.add(sh to false)
                }
            is Box -> {
                val sh = RoundBox(p, thin)
                solids.add(sh); ordered.add(sh to false)
            }
        }
        // Continuous dorsal line of the back unifying torso/waist/neck within existing bounding envelope (IW-86).
        val spine = if (spined) ctx?.backSpine else null
        if (spine != null) {
            val sh = CurvedLimb(spine, thin, blend = 0.22f, mirror = false)
            solids.add(sh); ordered.add(sh to false)
        }
        return Shapes(solids, cuts, ordered)
    }

    // --- field ---

    /** Finest step allowed by the cell limit and by the total work of filling around every part. */
    private fun startStep(parts: List<Part>, limits: FormLimits, ctx: OrganicContext?): Float {
        var step = limits.sculptureStep
        var tries = 0
        while (true) {
            val s = shapes(parts, step, ctx)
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

    private fun flatten(field: SculptField, floor: Float?) {
        if (floor == null) return
        for (k in 0 until field.nz) for (j in 0 until field.ny) {
            val under = floor - (field.originY + j * field.step)
            if (under <= -field.step) continue
            for (i in 0 until field.nx) {
                val at = field.index(i, j, k)
                if (under > field.values[at]) field.values[at] = under
            }
        }
    }

    private fun fill(parts: List<Part>, step: Float, cancel: CancelCheck, ctx: OrganicContext?): SculptField =
        fill(shapes(parts, step, ctx), step, cancel)

    internal fun fill(s: Shapes, step: Float, cancel: CancelCheck): SculptField {
        val grid = Grid(s, step)
        val f = FloatArray(grid.nx * grid.ny * grid.nz) { 1f }
        val field = SculptField(grid.nx, grid.ny, grid.nz, grid.ox, grid.oy, step, grid.zero, f)
        pour(field, s.ordered, cancel)
        return field
    }

    /**
     * Blends [shapes] into what [field] holds already, in their order. The layers of one shape do not touch each
     * other, so they are shared among the processors; the call ends when all of them are done.
     */
    internal fun pour(field: SculptField, shapes: List<Pair<Shape, Boolean>>, cancel: CancelCheck) {
        val f = field.values
        val step = field.step
        val ox = field.originX; val oy = field.originY; val zero = field.zeroLayer
        val nx = field.nx; val ny = field.ny; val nz = field.nz
        for ((q, cut) in shapes) {
            val pad = if (cut) step * 2 else q.pad(step)
            val most = max(q.maxBlend, 1e-4f)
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
            for ((n, range) in ranges.withIndex()) {
                val k0 = max(0, ceil((range.first - pad) / step).toInt() + zero)
                val k1 = min(nz - 1, floor((range.second + pad) / step).toInt() + zero)
                val flip = if (n == 1) -1f else 1f
                val layer = IntConsumer { k ->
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
                                val mirrored = if (together) q.distance(x, y, -z) else d
                                // Too far to change what is there, however soft the joint: its blend need not be asked.
                                if (min(d, mirrored) - (if (together) most * 0.25f else 0f) - f[at] >= most) {
                                    at++
                                    continue
                                }
                                val b0 = q.blendAt(x, y, z)
                                val blend = max(if (together) max(b0, q.blendAt(x, y, -z)) else b0, 1e-4f)
                                if (together) d = smoothMin(d, mirrored, blend)
                                f[at] = smoothMin(f[at], d, blend)
                            }
                            at++
                        }
                    }
                }
                val shared = (k1 - k0 + 1L) * (j1 - j0 + 1) * (i1 - i0 + 1) >= SHARE_FROM
                // Cancelling is asked on the calling thread only, for a few layers ahead of their work.
                for (from in k0..k1 step SHARED_AT_ONCE) {
                    val to = min(k1, from + SHARED_AT_ONCE - 1)
                    for (k in from..to) cancel.check()
                    if (shared) IntStream.rangeClosed(from, to).parallel().forEach(layer)
                    else for (k in from..to) layer.accept(k)
                }
            }
        }
    }

    /**
     * Fills one corner of every grid face whose inside corners touch only diagonally. Without this, two
     * sheets of the surface can share an edge and the mesh is not closed. Filling stays within the box
     * around the solid, so it ends.
     */
    internal fun closeDiagonals(field: SculptField, cancel: CancelCheck) {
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
        // Looks at every face of layer [k] that could be such a one, until [seen] says that it has what it needs.
        fun cells(k: Int, seen: (Int) -> Boolean) {
            for (j in 0 until field.ny - 1) {
                var n = field.index(0, j, k)
                var here = insideAt(field, n)
                for (i in 0 until nx - 1) {
                    var next = insideAt(field, n + 1)
                    // Only a cell with corners on both sides can have such a face.
                    if (here + next != 0 && here + next != 8) {
                        if (seen(n)) return
                        next = insideAt(field, n + 1)
                    }
                    here = next
                    n++
                }
            }
        }
        fun open(a: Int, b: Int, c: Int, d: Int): Boolean {
            val sa = f[a] < 0f
            return sa == (f[d] < 0f) && (f[b] < 0f) == (f[c] < 0f) && sa != (f[b] < 0f)
        }
        val layers = field.nz - 1
        val due = BooleanArray(layers)
        do {
            var changed = false
            // Most layers have no such face: they are found all at once, and only the others are gone through in turn.
            for (k in 0 until layers) cancel.check()
            eachLayer(layers, f.size) { k ->
                var any = false
                cells(k) { n ->
                    any = open(n, n + 1, n + nx, n + nx + 1) || open(n, n + 1, n + up, n + up + 1) || open(n, n + nx, n + up, n + up + nx)
                    any
                }
                due[k] = any
            }
            var below = false
            for (k in 0 until layers) {
                var fixed = false
                // A corner filled in the layer below may have made a face here.
                if (due[k] || below) cells(k) { n ->
                    if (fix(n, n + 1, n + nx, n + nx + 1)) fixed = true
                    if (fix(n, n + 1, n + up, n + up + 1)) fixed = true
                    if (fix(n, n + nx, n + up, n + up + nx)) fixed = true
                    false
                }
                below = fixed
                if (fixed) changed = true
            }
        } while (changed)
    }

    /** How many of the four corners at the low-x end of the cell at [n] are inside. */
    private fun insideAt(field: SculptField, n: Int): Int {
        val f = field.values
        val nx = field.nx
        val up = nx * field.ny
        return (if (f[n] < 0f) 1 else 0) + (if (f[n + nx] < 0f) 1 else 0) +
            (if (f[n + up] < 0f) 1 else 0) + (if (f[n + up + nx] < 0f) 1 else 0)
    }

    /** Runs [layer] for 0 until [count], shared among the processors where there is work of [size] points. */
    private fun eachLayer(count: Int, size: Int, layer: IntConsumer) {
        if (size < SHARE_FROM) for (k in 0 until count) layer.accept(k)
        else IntStream.range(0, count).parallel().forEach(layer)
    }

    // --- surface nets ---

    /** Every grid edge that crosses the surface becomes one quad. */
    internal fun triangles(field: SculptField): Int {
        val f = field.values
        val nx = field.nx
        val up = nx * field.ny
        val quads = AtomicInteger()
        eachLayer(field.nz - 2, f.size) { layer ->
            val k = layer + 1
            var here = 0
            for (j in 1 until field.ny - 1) {
            var n = field.index(1, j, k)
            for (i in 1 until nx - 1) {
                val s = f[n] < 0f
                if (s != (f[n + 1] < 0f)) here++
                if (s != (f[n + nx] < 0f)) here++
                if (s != (f[n + up] < 0f)) here++
                n++
            }
            }
            quads.addAndGet(here)
        }
        return quads.get() * 2
    }

    internal fun surface(field: SculptField, color: Int, cancel: CancelCheck, sharp: Boolean, organic: Boolean = false): FormMesh? {
        val f = field.values
        val nx = field.nx; val ny = field.ny; val nz = field.nz
        val up = nx * ny
        val step = field.step
        val out = MeshBuffer()
        out.color(color)
        val cell = IntArray(f.size) { -1 }
        val g = FloatArray(8)
        val cross = FloatArray(12 * 3)
        val useQef = sharp || organic
        val qefLambda = if (sharp) QEF_LAMBDA else ORGANIC_QEF_LAMBDA
        for (k in 0 until nz - 1) {
            cancel.check()
            for (j in 0 until ny - 1) {
              var here = insideAt(field, field.index(0, j, k))
              for (i in 0 until nx - 1) {
                val n = field.index(i, j, k)
                val next = insideAt(field, n + 1)
                val inside = here + next
                here = next
                if (inside == 0 || inside == 8) continue
                var mask = 0
                for (c in 0..7) {
                    val v = f[n + (c and 1) + (c shr 1 and 1) * nx + (c shr 2) * up]
                    g[c] = v
                    if (v < 0f) mask = mask or (1 shl c)
                }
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
                    if (useQef) {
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
                if (useQef && count >= 3) {
                    val wx0 = field.originX + i * step
                    val wy0 = field.originY + j * step
                    val wz0 = field.z(k)
                    val eps = step * 0.2f
                    // Damped 3x3 QEF (Dual Contouring) pulls vertices onto sharp ridges, cuts and joint creases.
                    var a00 = qefLambda; var a01 = 0f; var a02 = 0f
                    var a11 = qefLambda; var a12 = 0f; var a22 = qefLambda
                    var b0 = 0f; var b1 = 0f; var b2 = 0f
                    var sumNx = 0f; var sumNy = 0f; var sumNz = 0f
                    var nValid = 0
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
                        sumNx += nxv; sumNy += nyv; sumNz += nzv; nValid++
                        val rx = cross[m * 3] - vx
                        val ry = cross[m * 3 + 1] - vy
                        val rz = cross[m * 3 + 2] - vz
                        val d = nxv * rx + nyv * ry + nzv * rz
                        a00 += nxv * nxv; a01 += nxv * nyv; a02 += nxv * nzv
                        a11 += nyv * nyv; a12 += nyv * nzv; a22 += nzv * nzv
                        b0 += nxv * d; b1 += nyv * d; b2 += nzv * d
                    }
                    // Permutation-invariant normal coherence keeps mirror symmetry exact.
                    val avgNormLen = if (nValid > 0) sqrt(sumNx * sumNx + sumNy * sumNy + sumNz * sumNz) / nValid else 1f
                    if (sharp || avgNormLen < 0.965f) {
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
                }
                cell[n] = out.vertex(
                    field.originX + (i + vx) * step,
                    field.originY + (j + vy) * step,
                    field.z(k) + vz * step,
                )
            }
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
    private const val ORGANIC_QEF_LAMBDA = 0.10f
    private const val MIN_JOIN_GAP = 0.005f
    private const val MAX_JOIN_GAP = 0.25f
    private const val JOIN_OVERLAP = 0.02f
    private val EDGE_A = intArrayOf(0, 2, 4, 6, 0, 1, 4, 5, 0, 1, 2, 3)
    private val EDGE_B = intArrayOf(1, 3, 5, 7, 2, 3, 6, 7, 4, 5, 6, 7)
}
