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
    ): Sculpture? {
        if (parts.none { it !is Ball || !it.cut }) return null
        val sharp = parts.any { it is Box && it.hasTaper }
        val joined = when {
            sharp -> closeSmallGaps(parts, MAX_JOIN_GAP)
            !organic && parts.any { it is Box } -> closeSmallGaps(parts, 0.08f)
            else -> parts
        }
        val ctx = if (organic) OrganicContext.of(joined, frontX, frontZ, eyes, lifeTemper, details) else null
        var step = startStep(joined, limits, ctx)

        // A small grid predicts the step that meets the triangle budget, so the full grid is rarely redone.
        val coarse = step * cbrt(Grid(shapes(joined, step, ctx), step).cells / COARSE_CELLS).toFloat()
        if (coarse > step * 1.2f) {
            val rough = fill(joined, coarse, cancel, ctx)
            step = max(step, coarse * sqrt(triangles(rough) / (limits.sculptureTriangles * 0.92f)))
        }
        var tries = 0
        while (true) {
            val field = fill(joined, step, cancel, ctx)
            closeDiagonals(field, cancel)
            val count = triangles(field)
            if (count <= limits.sculptureTriangles) {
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

    // --- primitives ---

    /** Purely geometric facial relief parameters for a forward-facing cranial ball (IW-72 / IW-81). */
    private class FaceRelief(
        val e1x: Float, val e1y: Float, val e1z: Float,
        val e2x: Float, val e2y: Float, val e2z: Float,
        val eyeR: Float,
        val fx: Float, val fy: Float, val fz: Float,
        val rx: Float, val ry: Float, val rz: Float,
        val ux: Float, val uy: Float, val uz: Float,
        val eyeSpread: Float,
        val browTilt: Float = 0f,     // >0 proud/stern inner drop, <0 shy inner lift
        val cheekLift: Float = 0f,    // >0 merry cheek fullness
        val mouthPts: List<P3> = emptyList(),
        val mouthR: Float = 0f,
    )

    /** Purely geometric body-wide context derived from part coordinates (no species logic). */
    private class OrganicContext(
        val frontX: Float, val frontZ: Float,
        val bodyFwdX: Float, val bodyFwdZ: Float,
        val coreX: Float, val coreY: Float, val coreZ: Float,
        val bodyMinY: Float, val bodyMaxY: Float, val bodyHeight: Float,
        val isUpright: Boolean,
        val parts: List<Part>,
        val faceTarget: Ball?,
        val faceRelief: FaceRelief?,
        val mouthCurveCut: Pair<Ball, Line>? = null,
    ) {
        private val sideX: Float = -frontZ
        private val sideZ: Float = frontX

        /** True when another small solid part already sits close to a foot/hand tip (e.g. explicit toes/fingers). */
        fun hasExplicitToesNear(owner: Part, x: Float, y: Float, z: Float, tipR: Float): Boolean {
            val reach = max(tipR * 2.5f, 0.22f)
            val reach2 = reach * reach
            for (p in parts) {
                if (p === owner) continue
                when (p) {
                    is Limb -> if (p.nodes.size >= 4) {
                        val r0 = p.nodes[3]
                        if (r0 <= tipR * 1.15f) {
                            for (i in 0 until p.nodes.size step 4) {
                                val dx = p.nodes[i] - x; val dy = p.nodes[i + 1] - y
                                val dz1 = p.nodes[i + 2] - z
                                if (dx * dx + dy * dy + dz1 * dz1 <= reach2) return true
                                if (p.mirror) {
                                    val dz2 = -p.nodes[i + 2] - z
                                    if (dx * dx + dy * dy + dz2 * dz2 <= reach2) return true
                                }
                            }
                        }
                    }
                    is Ball -> if (!p.cut && max(p.radii.x, max(p.radii.y, p.radii.z)) <= tipR * 1.1f) {
                        val dx = p.center.x - x; val dy = p.center.y - y; val dz = p.center.z - z
                        if (dx * dx + dy * dy + dz * dz <= reach2) return true
                    }
                    is Box -> {}
                }
            }
            return false
        }

        /** True when the tip is free in air rather than re-attaching into another solid body part (e.g. a handle). */
        fun isFreeTip(owner: Part, x: Float, y: Float, z: Float, tipR: Float): Boolean {
            val clearance = tipR * 1.15f + 0.08f
            for (p in parts) {
                if (p === owner) continue
                val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
                for (s in sides) {
                    val d = when (p) {
                        is Ball -> if (p.cut) Float.MAX_VALUE else {
                            val dx = x - p.center.x; val dy = y - p.center.y; val dz = z - p.center.z * s
                            sqrt(dx * dx + dy * dy + dz * dz) - max(p.radii.x, max(p.radii.y, p.radii.z))
                        }
                        is Box -> {
                            val dx = x - p.center.x; val dy = y - p.center.y; val dz = z - p.center.z * s
                            sqrt(dx * dx + dy * dy + dz * dz) - max(p.half.x, max(p.half.y, p.half.z))
                        }
                        is Limb -> {
                            var m = Float.MAX_VALUE
                            var i = 0
                            while (i < p.nodes.size) {
                                val dx = x - p.nodes[i]; val dy = y - p.nodes[i + 1]; val dz = z - p.nodes[i + 2] * s
                                val dd = sqrt(dx * dx + dy * dy + dz * dz) - p.nodes[i + 3]
                                if (dd < m) m = dd
                                i += 4
                            }
                            m
                        }
                    }
                    if (d < clearance) return false
                }
            }
            return true
        }

        /** True when [owner] is mirrored or has a symmetric upper-limb partner on the opposite side of the body. */
        fun hasPairedUpperLimb(owner: Limb, startX: Float, startY: Float, startZ: Float): Boolean {
            val lat1 = (startX - coreX) * sideX + (startZ - coreZ) * sideZ
            if (abs(lat1) < 0.16f) return false
            if (owner.mirror) return true
            for (p in parts) {
                if (p === owner || p !is Limb || p.nodes.size < 8) continue
                val dy = abs(p.nodes[1] - startY)
                if (dy > bodyHeight * 0.25f) continue
                val lat2 = (p.nodes[0] - coreX) * sideX + (p.nodes[2] - coreZ) * sideZ
                if (lat1 * lat2 < -0.02f) return true
            }
            return false
        }

        companion object {
            fun of(
                parts: List<Part>,
                frontX: Float,
                frontZ: Float,
                eyes: List<Eye>,
                lifeTemper: LifeTemper? = null,
                details: List<Detail> = emptyList(),
            ): OrganicContext {
                // Determine the body's main forward axis (weighted highest/frontmost mass vs overall centroid)
                // so mirrored limbs always orient paws along the body's forward travel direction cleanly.
                var cx = 0f; var cy = 0f; var cz = 0f; var wSum = 0f
                var headX = 0f; var headY = -Float.MAX_VALUE; var headZ = 0f
                var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
                var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
                var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
                for (p in parts) when (p) {
                    is Ball -> if (!p.cut) {
                        val r = (p.radii.x + p.radii.y + p.radii.z) / 3f
                        val w = r * r * r
                        cx += p.center.x * w; cy += p.center.y * w; cz += p.center.z * w; wSum += w
                        if (p.center.y > headY) { headY = p.center.y; headX = p.center.x; headZ = p.center.z }
                        minX = min(minX, p.center.x - p.radii.x); maxX = max(maxX, p.center.x + p.radii.x)
                        minY = min(minY, p.center.y - p.radii.y); maxY = max(maxY, p.center.y + p.radii.y)
                        val zLo = if (p.mirror) min(p.center.z - p.radii.z, -p.center.z - p.radii.z) else p.center.z - p.radii.z
                        val zHi = if (p.mirror) max(p.center.z + p.radii.z, -p.center.z + p.radii.z) else p.center.z + p.radii.z
                        minZ = min(minZ, zLo); maxZ = max(maxZ, zHi)
                    }
                    is Limb -> {
                        var i = 0
                        while (i < p.nodes.size) {
                            val r = p.nodes[i + 3]; val w = r * r * r
                            cx += p.nodes[i] * w; cy += p.nodes[i + 1] * w; cz += p.nodes[i + 2] * w; wSum += w
                            minX = min(minX, p.nodes[i] - r); maxX = max(maxX, p.nodes[i] + r)
                            minY = min(minY, p.nodes[i + 1] - r); maxY = max(maxY, p.nodes[i + 1] + r)
                            val z = p.nodes[i + 2]
                            minZ = min(minZ, if (p.mirror) min(z - r, -z - r) else z - r)
                            maxZ = max(maxZ, if (p.mirror) max(z + r, -z + r) else z + r)
                            i += 4
                        }
                    }
                    is Box -> {
                        minX = min(minX, p.center.x - p.half.x); maxX = max(maxX, p.center.x + p.half.x)
                        minY = min(minY, p.center.y - p.half.y); maxY = max(maxY, p.center.y + p.half.y)
                        minZ = min(minZ, p.center.z - p.half.z); maxZ = max(maxZ, p.center.z + p.half.z)
                    }
                }
                if (wSum > 1e-6f) { cx /= wSum; cy /= wSum; cz /= wSum }
                if (minY > maxY) { minY = 0f; maxY = 1f; minX = -0.5f; maxX = 0.5f; minZ = -0.5f; maxZ = 0.5f }
                val bodyHeight = (maxY - minY).coerceAtLeast(0.2f)
                val fl = sqrt(frontX * frontX + frontZ * frontZ).coerceAtLeast(1e-5f)
                val fx = frontX / fl; val fz = frontZ / fl
                val dx = if (headY > -1e8f) headX - cx else fx
                val dz = if (headY > -1e8f) headZ - cz else fz
                val dLen = sqrt(dx * dx + dz * dz)
                val bfx: Float; val bfz: Float
                if (dLen > 0.15f) {
                    bfx = dx / dLen; bfz = dz / dLen
                } else {
                    bfx = fx; bfz = fz
                }

                // Expand eyes (including mirrored pairs) to detect a forward-facing upright cranial ball.
                val flatEyes = ArrayList<FloatArray>()
                var maxEyeY = -Float.MAX_VALUE
                for (e in eyes) {
                    val ll = sqrt(e.look.x * e.look.x + e.look.y * e.look.y + e.look.z * e.look.z).coerceAtLeast(1e-5f)
                    flatEyes += floatArrayOf(e.center.x, e.center.y, e.center.z, e.look.x / ll, e.look.y / ll, e.look.z / ll, e.radius)
                    maxEyeY = max(maxEyeY, e.center.y)
                    if (e.mirror) {
                        flatEyes += floatArrayOf(e.center.x, e.center.y, -e.center.z, e.look.x / ll, e.look.y / ll, -e.look.z / ll, e.radius)
                    }
                }
                val depthSpan = abs(fx) * (maxX - minX) + abs(fz) * (maxZ - minZ)
                val isUpright = bodyHeight >= 1.4f && (bodyHeight > depthSpan * 1.45f) &&
                    (flatEyes.isEmpty() || maxEyeY > minY + bodyHeight * 0.62f)

                var faceTarget: Ball? = null
                var faceRelief: FaceRelief? = null
                if (flatEyes.size == 2) {
                    val e1 = flatEyes[0]; val e2 = flatEyes[1]
                    val lookDot = e1[3] * e2[3] + e1[4] * e2[4] + e1[5] * e2[5]
                    val spread = sqrt((e1[0] - e2[0]) * (e1[0] - e2[0]) + (e1[1] - e2[1]) * (e1[1] - e2[1]) + (e1[2] - e2[2]) * (e1[2] - e2[2]))
                    val eyeR = max(e1[6], e2[6]).coerceIn(0.035f, 0.12f)
                    if (lookDot > 0.45f && spread >= eyeR * 2.0f) {
                        val emx = (e1[0] + e2[0]) * 0.5f; val emy = (e1[1] + e2[1]) * 0.5f; val emz = (e1[2] + e2[2]) * 0.5f
                        var bestBall: Ball? = null
                        var bestDist = Float.MAX_VALUE
                        for (p in parts) {
                            if (p !is Ball || p.cut || p.mirror) continue
                            val d = sqrt((p.center.x - emx) * (p.center.x - emx) + (p.center.y - emy) * (p.center.y - emy) + (p.center.z - emz) * (p.center.z - emz))
                            if (d < bestDist) { bestDist = d; bestBall = p }
                        }
                        if (bestBall != null) {
                            val avgR = (bestBall.radii.x + bestBall.radii.y + bestBall.radii.z) / 3f
                            val maxR = max(bestBall.radii.x, max(bestBall.radii.y, bestBall.radii.z))
                            // Cranial head (not a giant pot/body) facing forward without an explicit protruding snout/beak.
                            if (bestDist < maxR * 1.55f && avgR < bodyHeight * 0.25f) {
                                var fwx = e1[3] + e2[3]; var fwy = e1[4] + e2[4]; var fwz = e1[5] + e2[5]
                                val fwl = sqrt(fwx * fwx + fwy * fwy + fwz * fwz).coerceAtLeast(1e-5f)
                                fwx /= fwl; fwy /= fwl; fwz /= fwl
                                var hasSnout = false
                                for (p in parts) {
                                    if (p === bestBall) continue
                                    val px: Float; val py: Float; val pz: Float
                                    when (p) {
                                        is Ball -> if (p.cut) continue else { px = p.center.x; py = p.center.y; pz = p.center.z }
                                        is Limb -> if (p.nodes.size >= 8) {
                                            val lo = p.nodes.size - 4
                                            px = p.nodes[lo]; py = p.nodes[lo + 1]; pz = p.nodes[lo + 2]
                                        } else continue
                                        is Box -> continue
                                    }
                                    val along = (px - bestBall.center.x) * fwx + (py - bestBall.center.y) * fwy + (pz - bestBall.center.z) * fwz
                                    if (along > avgR * 0.60f && abs(py - emy) < avgR * 0.9f) {
                                        val off = sqrt((px - emx) * (px - emx) + (py - emy) * (py - emy) + (pz - emz) * (pz - emz))
                                        if (off < avgR * 2.2f) { hasSnout = true; break }
                                    }
                                }
                                if (!hasSnout) {
                                    var rx = e2[0] - e1[0]; var ry = e2[1] - e1[1]; var rz = e2[2] - e1[2]
                                    val rProj = rx * fwx + ry * fwy + rz * fwz
                                    rx -= rProj * fwx; ry -= rProj * fwy; rz -= rProj * fwz
                                    val rl = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-5f)
                                    rx /= rl; ry /= rl; rz /= rl
                                    var ux = ry * fwz - rz * fwy
                                    var uy = rz * fwx - rx * fwz
                                    var uz = rx * fwy - ry * fwx
                                    if (uy < 0f) { ux = -ux; uy = -uy; uz = -uz }
                                    val tAng = lifeTemper?.anger ?: 0.2f
                                    val tFear = lifeTemper?.fear ?: 0.3f
                                    val tPlay = lifeTemper?.play ?: 0.3f
                                    val browTilt = (tAng - tFear * 0.85f).coerceIn(-0.8f, 0.9f)
                                    val cheekLift = (tPlay - tAng * 0.5f).coerceIn(0f, 1f)
                                    // Detect an explicit facial mouth line on this cranial ball so the skull forms a gentle lip/crease around it.
                                    val mouthLine = details.filterIsInstance<Line>().firstOrNull { ln ->
                                        if (ln.mirror || ln.points.size !in 2..7) return@firstOrNull false
                                        val pFirst = ln.points.first(); val pLast = ln.points.last()
                                        val isClosed = sqrt((pFirst.x - pLast.x) * (pFirst.x - pLast.x) + (pFirst.y - pLast.y) * (pFirst.y - pLast.y) + (pFirst.z - pLast.z) * (pFirst.z - pLast.z)) < 0.04f
                                        if (isClosed) return@firstOrNull false
                                        val mid = ln.points[ln.points.size / 2]
                                        val dy = mid.y - emy
                                        val lat = abs((mid.x - emx) * rx + (mid.y - emy) * ry + (mid.z - emz) * rz)
                                        val distH = sqrt((mid.x - bestBall.center.x) * (mid.x - bestBall.center.x) + (mid.y - bestBall.center.y) * (mid.y - bestBall.center.y) + (mid.z - bestBall.center.z) * (mid.z - bestBall.center.z))
                                        dy < -eyeR * 0.6f && dy > -maxR * 1.4f && lat < spread * 0.45f && distH < maxR * 1.65f
                                    }
                                    faceTarget = bestBall
                                    faceRelief = FaceRelief(
                                        e1[0], e1[1], e1[2], e2[0], e2[1], e2[2], eyeR,
                                        fwx, fwy, fwz, rx, ry, rz, ux, uy, uz, spread,
                                        browTilt = browTilt, cheekLift = cheekLift,
                                        mouthPts = mouthLine?.points.orEmpty(),
                                        mouthR = mouthLine?.radius ?: 0f,
                                    )
                                }
                            }
                        }
                    }
                }
                // Detect when a straight mouth `cut` sits directly beside an explicit curved facial mouth `Line`
                // (e.g. a wide smiling creature) so the skull furrow follows the mouth curve cleanly without a double mouth (IW-81).
                var mouthCurveCut: Pair<Ball, Line>? = null
                if (flatEyes.size >= 2) {
                    val emx = flatEyes.map { it[0] }.average().toFloat()
                    val emy = flatEyes.map { it[1] }.average().toFloat()
                    val emz = flatEyes.map { it[2] }.average().toFloat()
                    val mouthLines = details.filterIsInstance<Line>().filter { ln ->
                        !ln.mirror && ln.points.size in 3..7 && (ln.tag == "mouth" || run {
                            val mid = ln.points[ln.points.size / 2]
                            val dy = mid.y - emy
                            dy < -0.10f && dy > -1.2f && sqrt((mid.x - emx) * (mid.x - emx) + (mid.z - emz) * (mid.z - emz)) < 1.0f
                        })
                    }
                    for (p in parts) {
                        if (p !is Ball || !p.cut || p.mirror) continue
                        val flatMouthCut = p.radii.y < max(p.radii.x, p.radii.z) * 0.35f && p.center.y < emy
                        if (!flatMouthCut) continue
                        val match = mouthLines.firstOrNull { ln ->
                            val mid = ln.points[ln.points.size / 2]
                            val dx = mid.x - p.center.x; val dy = mid.y - p.center.y; val dz = mid.z - p.center.z
                            sqrt(dx * dx + dy * dy + dz * dz) < max(p.radii.x, p.radii.z) * 0.95f
                        }
                        if (match != null) { mouthCurveCut = p to match; break }
                    }
                }
                return OrganicContext(fx, fz, bfx, bfz, cx, cy, cz, minY, maxY, bodyHeight, isUpright, parts, faceTarget, faceRelief, mouthCurveCut)
            }
        }
    }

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

    /**
     * Sculpted multi-segment limb or trunk chain (IW-65): fuses its own segments with a tight joint fillet instead of
     * ballooning elbows/knees/waists, applies anatomical muscle-to-tendon taper and oval cross-sections, refines
     * trunks with lateral flank compression and lumbar waist tuck, and grounds blunt feet into planted paws with toes.
     */
    private class OrganicLimb(
        p: Limb,
        minRadius: Float,
        ctx: OrganicContext,
    ) : Shape(cappedLimbBlend(p, minRadius), p.mirror) {
        private val rawCount = p.nodes.size / 4
        private val count: Int
        private val segCount: Int
        private val smoothedCurve: Boolean
        private val ax: FloatArray; private val ay: FloatArray; private val az: FloatArray
        private val ar: FloatArray; private val br: FloatArray
        private val dx: FloatArray; private val dy: FloatArray; private val dz: FloatArray
        private val segLen: FloatArray; private val invLen2: FloatArray
        private val cumLen: FloatArray
        // Orthonormal cross-section axes perpendicular to each segment's tangent: u (dorsal/flexion), v (lateral).
        private val tx: FloatArray; private val ty: FloatArray; private val tz: FloatArray
        private val ux: FloatArray; private val uy: FloatArray; private val uz: FloatArray
        private val vx: FloatArray; private val vy: FloatArray; private val vz: FloatArray
        private val jointK: FloatArray
        private val isTrunk: Boolean
        private val headAtStart: Boolean
        private val totalLen: Float
        private val maxR: Float

        // Optional planted paw + 3 sculpted toe capsules for blunt ground-resting limbs without explicit toes.
        private val hasPaw: Boolean
        private val pawCx: Float; private val pawCy: Float; private val pawCz: Float
        private val pawFx: Float; private val pawFz: Float
        private val pawSx: Float; private val pawSz: Float
        private val pawR: Float
        private val soleY: Float

        // Optional mitten hand + thumb for paired free-ended upper limbs of upright beings (IW-72).
        private val hasHand: Boolean
        private val handX: Float; private val handY: Float; private val handZ: Float
        private val handDx: Float; private val handDy: Float; private val handDz: Float
        private val handTx: Float; private val handTy: Float; private val handTz: Float
        private val handNx: Float; private val handNy: Float; private val handNz: Float
        private val handR: Float

        init {
            val raw = p.nodes.copyOf()
            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
            var hiR = minRadius
            for (i in 0 until rawCount) {
                val r = max(raw[i * 4 + 3], minRadius)
                raw[i * 4 + 3] = r
                if (r > hiR) hiR = r
                minX = min(minX, raw[i * 4]); maxX = max(maxX, raw[i * 4])
                minY = min(minY, raw[i * 4 + 1]); maxY = max(maxY, raw[i * 4 + 1])
                minZ = min(minZ, raw[i * 4 + 2]); maxZ = max(maxZ, raw[i * 4 + 2])
            }
            maxR = hiR
            val horizSpan = sqrt((maxX - minX) * (maxX - minX) + (maxZ - minZ) * (maxZ - minZ))
            val vertSpan = maxY - minY
            isTrunk = rawCount >= 3 && maxR >= 0.28f && !p.mirror && horizSpan > vertSpan * 0.75f

            val rawLastIdx = (rawCount - 1) * 4
            val firstY = raw[1]; val lastY = raw[rawLastIdx + 1]; val tipR = raw[rawLastIdx + 3]
            val isGroundedLeg = rawCount >= 2 && !isTrunk && lastY <= 0.18f && firstY - lastY > 0.28f

            // Refine uniform sausage legs with a cleaner wrist/ankle taper above the foot.
            if (isGroundedLeg && rawCount >= 3) {
                val ankleIdx = (rawCount - 2) * 4 + 3
                if (raw[ankleIdx] > raw[3] * 0.52f) {
                    raw[ankleIdx] = max(minRadius, raw[ankleIdx] * 0.76f)
                }
            }

            val n = Curve.resampleLimb(raw, p.move, isLeg = isGroundedLeg || LegGuard.isLeg(p), organic = true)
            count = n.size / 4
            segCount = max(1, count - 1)
            smoothedCurve = count > rawCount
            ax = FloatArray(segCount); ay = FloatArray(segCount); az = FloatArray(segCount)
            ar = FloatArray(segCount); br = FloatArray(segCount)
            dx = FloatArray(segCount); dy = FloatArray(segCount); dz = FloatArray(segCount)
            segLen = FloatArray(segCount); invLen2 = FloatArray(segCount)
            cumLen = FloatArray(segCount)
            tx = FloatArray(segCount); ty = FloatArray(segCount); tz = FloatArray(segCount)
            ux = FloatArray(segCount); uy = FloatArray(segCount); uz = FloatArray(segCount)
            vx = FloatArray(segCount); vy = FloatArray(segCount); vz = FloatArray(segCount)
            jointK = FloatArray(segCount)

            val lastIdx = (count - 1) * 4
            // Determine whether node 0 is closer to the head end of a trunk.
            val startDot = (n[0] - n[lastIdx]) * ctx.bodyFwdX + (n[2] - n[lastIdx + 2]) * ctx.bodyFwdZ
            headAtStart = startDot >= 0f

            var acc = 0f
            var loX = Float.MAX_VALUE; var hiX = -Float.MAX_VALUE
            var loY = Float.MAX_VALUE; var hiY = -Float.MAX_VALUE
            var loZ = Float.MAX_VALUE; var hiZ = -Float.MAX_VALUE

            for (s in 0 until segCount) {
                val ia = s * 4
                val ib = if (count == 1) 0 else (s + 1) * 4
                ax[s] = n[ia]; ay[s] = n[ia + 1]; az[s] = n[ia + 2]; ar[s] = max(n[ia + 3], minRadius)
                br[s] = max(n[ib + 3], minRadius)
                dx[s] = n[ib] - ax[s]; dy[s] = n[ib + 1] - ay[s]; dz[s] = n[ib + 2] - az[s]
                val l2 = dx[s] * dx[s] + dy[s] * dy[s] + dz[s] * dz[s]
                val l = sqrt(l2)
                segLen[s] = l
                invLen2[s] = 1f / max(l2, 1e-6f)
                cumLen[s] = acc
                acc += l

                val itx: Float; val ity: Float; val itz: Float
                if (l > 1e-5f) {
                    itx = dx[s] / l; ity = dy[s] / l; itz = dz[s] / l
                } else {
                    itx = 1f; ity = 0f; itz = 0f
                }
                tx[s] = itx; ty[s] = ity; tz[s] = itz

                // Build mirror-symmetric local cross-section basis (u = vertical/flexion, v = lateral).
                var iux: Float; var iuy: Float; var iuz: Float
                if (abs(itz) < 0.85f) {
                    // cross(t, Z) = (ty, -tx, 0) -> for horizontal X trunk, u points along Y; for vertical Y leg, u points along X.
                    iux = ity; iuy = -itx; iuz = 0f
                } else {
                    iux = 0f; iuy = itz; iuz = -ity
                }
                val ul = sqrt(iux * iux + iuy * iuy + iuz * iuz).coerceAtLeast(1e-5f)
                iux /= ul; iuy /= ul; iuz /= ul
                // Keep u pointing upward (+Y) on horizontal segments so dorsal/ventral signs are consistent.
                if (abs(ity) < 0.65f && iuy < 0f) { iux = -iux; iuy = -iuy; iuz = -iuz }
                ux[s] = iux; uy[s] = iuy; uz[s] = iuz
                vx[s] = ity * iuz - itz * iuy
                vy[s] = itz * iux - itx * iuz
                vz[s] = itx * iuy - ity * iux

                val minSegR = min(ar[s], br[s])
                jointK[s] = if (smoothedCurve) 0f else min(p.blend * 0.22f, minSegR * 0.26f).coerceAtLeast(0.012f)

                val padR = max(ar[s], br[s]) * 1.18f
                loX = min(loX, min(n[ia], n[ib]) - padR); hiX = max(hiX, max(n[ia], n[ib]) + padR)
                loY = min(loY, min(n[ia + 1], n[ib + 1]) - padR); hiY = max(hiY, max(n[ia + 1], n[ib + 1]) + padR)
                loZ = min(loZ, min(n[ia + 2], n[ib + 2]) - padR); hiZ = max(hiZ, max(n[ia + 2], n[ib + 2]) + padR)
            }
            totalLen = acc.coerceAtLeast(1e-4f)

            val addPaw = isGroundedLeg && tipR >= 0.085f && !ctx.hasExplicitToesNear(p, n[lastIdx], lastY, n[lastIdx + 2], tipR)
            hasPaw = addPaw
            pawR = tipR
            pawCx = n[lastIdx]; pawCy = lastY; pawCz = n[lastIdx + 2]
            soleY = max(0.02f, lastY - tipR * 0.56f)
            if (addPaw) {
                // Orient mirrored paws along the body's mirror-plane forward X so left and right feet never splay apart.
                var fx: Float; var fz: Float
                if (p.mirror) {
                    fx = if (abs(ctx.bodyFwdX) > 0.15f) (if (ctx.bodyFwdX >= 0f) 1f else -1f) else (if (ctx.frontX >= 0f) 1f else -1f)
                    fz = 0f
                } else {
                    fx = ctx.bodyFwdX; fz = ctx.bodyFwdZ
                    val fl = sqrt(fx * fx + fz * fz).coerceAtLeast(1e-5f)
                    fx /= fl; fz /= fl
                }
                pawFx = fx; pawFz = fz
                pawSx = -fz; pawSz = fx
                val pawReach = tipR * 1.65f
                loX = min(loX, pawCx - pawReach); hiX = max(hiX, pawCx + pawReach)
                loY = min(loY, soleY - tipR * 0.4f); hiY = max(hiY, pawCy + tipR)
                loZ = min(loZ, pawCz - pawReach); hiZ = max(hiZ, pawCz + pawReach)
            } else {
                pawFx = 1f; pawFz = 0f; pawSx = 0f; pawSz = 1f
            }

            // General mitten hand + thumb for paired free-ended upper limbs on upright beings (IW-72).
            val addHand = !isTrunk && !isGroundedLeg && !addPaw && rawCount in 2..4 &&
                p.move != PartMove.WAVE && p.move != PartMove.WAG && p.move != PartMove.FLAP &&
                lastY > 0.35f && tipR >= raw[3] * 0.45f && tipR in 0.055f..0.16f && raw[3] <= 0.22f &&
                ctx.isUpright &&
                ctx.isFreeTip(p, n[lastIdx], lastY, n[lastIdx + 2], tipR) &&
                ctx.hasPairedUpperLimb(p, raw[0], raw[1], raw[2]) &&
                !ctx.hasExplicitToesNear(p, n[lastIdx], lastY, n[lastIdx + 2], tipR)
            hasHand = addHand
            handX = n[lastIdx]; handY = lastY; handZ = n[lastIdx + 2]; handR = tipR
            if (addHand) {
                val ls = segCount - 1
                val hdx = tx[ls]; val hdy = ty[ls]; val hdz = tz[ls]
                // Palm normal points toward body front, orthogonalized to the wrist-to-tip axis.
                var hnx = ctx.frontX - (ctx.frontX * hdx + ctx.frontZ * hdz) * hdx
                var hny = -(ctx.frontX * hdx + ctx.frontZ * hdz) * hdy
                var hnz = ctx.frontZ - (ctx.frontX * hdx + ctx.frontZ * hdz) * hdz
                var hnl = sqrt(hnx * hnx + hny * hny + hnz * hnz)
                if (hnl < 1e-3f) {
                    hnx = ux[ls]; hny = uy[ls]; hnz = uz[ls]
                    hnl = sqrt(hnx * hnx + hny * hny + hnz * hnz).coerceAtLeast(1e-5f)
                }
                hnx /= hnl; hny /= hnl; hnz /= hnl
                // Thumb side points across the palm toward the body midline / upward.
                var htx = hny * hdz - hnz * hdy
                var hty = hnz * hdx - hnx * hdz
                var htz = hnx * hdy - hny * hdx
                val toMidDot = htx * (ctx.coreX - handX) + hty * 0.35f + htz * (ctx.coreZ - handZ)
                if (toMidDot < 0f) { htx = -htx; hty = -hty; htz = -htz }
                handDx = hdx; handDy = hdy; handDz = hdz
                handTx = htx; handTy = hty; handTz = htz
                handNx = hnx; handNy = hny; handNz = hnz
                val handReach = tipR * 2.1f
                loX = min(loX, handX - handReach); hiX = max(hiX, handX + handReach)
                loY = min(loY, handY - handReach); hiY = max(hiY, handY + handReach)
                loZ = min(loZ, handZ - handReach); hiZ = max(hiZ, handZ + handReach)
            } else {
                handDx = 0f; handDy = 1f; handDz = 0f
                handTx = 1f; handTy = 0f; handTz = 0f
                handNx = 0f; handNy = 0f; handNz = 1f
            }

            span(0, loX, hiX); span(1, loY, hiY); span(2, loZ, hiZ)
        }

        override fun distance(x: Float, y: Float, z: Float): Float {
            var d = Float.MAX_VALUE
            for (s in 0 until segCount) {
                val px = x - ax[s]; val py = y - ay[s]; val pz = z - az[s]
                val h = ((px * dx[s] + py * dy[s] + pz * dz[s]) * invLen2[s]).coerceIn(0f, 1f)
                val qx = px - dx[s] * h; val qy = py - dy[s] * h; val qz = pz - dz[s] * h
                var r = ar[s] + (br[s] - ar[s]) * h

                val qu = qx * ux[s] + qy * uy[s] + qz * uz[s]
                val qv = qx * vx[s] + qy * vy[s] + qz * vz[s]
                val qt = qx * tx[s] + qy * ty[s] + qz * tz[s]

                val scaleU: Float
                val scaleV: Float
                if (isTrunk) {
                    val sRaw = (cumLen[s] + h * segLen[s]) / totalLen
                    val sHead = if (headAtStart) sRaw else (1f - sRaw)
                    // Subtle ribcage fullness near front (sHead ~ 0.25) and lumbar waist tuck (sHead ~ 0.62).
                    val waist = smoothBump(sHead, 0.38f, 0.62f, 0.86f)
                    val rib = smoothBump(sHead, 0.06f, 0.26f, 0.50f)
                    // Ventral tuck lifts belly at waist; dorsal ridge subtly slims upper spine while ribcage stays full.
                    val bellyFactor = if (qu < 0f) (1f - 0.14f * waist + 0.04f * rib) else (1f + 0.03f * rib)
                    val spineTrim = if (qu > r * 0.22f) 0.93f else 1f
                    scaleU = bellyFactor
                    scaleV = (0.91f - 0.10f * waist + 0.02f * rib) * spineTrim
                } else {
                    // Elongated articulated limb segment: proximal muscle belly tapering to a slimmer distal tendon.
                    // Skip on Catmull-Rom subdivided smooth curves (snakes, tentacles, tails) so they never bead.
                    val l = segLen[s]
                    if (!smoothedCurve && l > max(ar[s], br[s]) * 1.15f) {
                        val muscle = 0.075f * sin(h * PI.toFloat()) * (1f - h) * 1.55f
                        val tendon = 0.105f * smoothStep(0.52f, 0.82f, h) * (1f - smoothStep(0.84f, 1.0f, h))
                        r *= (1f + muscle - tendon)
                    }
                    if (!smoothedCurve && abs(ty[s]) > 0.45f) {
                        scaleU = 1.04f
                        scaleV = 0.88f
                    } else if (!smoothedCurve) {
                        scaleU = 1.0f
                        scaleV = 0.94f
                    } else {
                        scaleU = 1.0f
                        scaleV = 1.0f
                    }
                }
                val eu = qu / scaleU
                val ev = qv / scaleV
                val segD = (sqrt(eu * eu + ev * ev + qt * qt) - r) * min(scaleU, scaleV)
                d = if (s == 0) segD else if (jointK[s] > 0f) smoothMin(d, segD, jointK[s]) else min(d, segD)
            }

            if (hasPaw) {
                val r = pawR
                // Flattened paw pad projecting slightly forward.
                val pcx = pawCx + pawFx * r * 0.34f
                val pcy = pawCy - r * 0.16f
                val pcz = pawCz + pawFz * r * 0.34f
                val rx = x - pcx; val ry = y - pcy; val rz = z - pcz
                val pf = rx * pawFx + rz * pawFz
                val ps = rx * pawSx + rz * pawSz
                val padRx = r * 1.12f; val padRy = r * 0.62f; val padRz = r * 0.96f
                val pfN = pf / padRx; val pyN = ry / padRy; val psN = ps / padRz
                val k = sqrt(pfN * pfN + pyN * pyN + psN * psN)
                val gx = pfN / padRx; val gy = pyN / padRy; val gz = psN / padRz
                val g = sqrt(gx * gx + gy * gy + gz * gz)
                val padD = if (g < 1e-6f) -padRy else k * (k - 1f) / g
                d = smoothMin(d, padD, r * 0.24f)

                // Three sculpted toe ridges with distinct tapered claw/nail tips fanning along the front rim of the paw.
                val toeBaseY = pawCy - r * 0.24f
                val toeTipY = pawCy - r * 0.31f
                val toeR0 = r * 0.33f; val toeR1 = r * 0.19f
                val toeBlend = r * 0.095f
                for (ti in -1..1) {
                    val ang = ti * 0.44f
                    val ca = cos(ang); val sa = sin(ang)
                    val dfx = pawFx * ca + pawSx * sa
                    val dfz = pawFz * ca + pawSz * sa
                    val bX = pawCx + dfx * (r * 0.48f)
                    val bZ = pawCz + dfz * (r * 0.48f)
                    val eX = pawCx + dfx * (r * 1.32f)
                    val eZ = pawCz + dfz * (r * 1.32f)
                    val tdx = eX - bX; val tdy = toeTipY - toeBaseY; val tdz = eZ - bZ
                    val tpx = x - bX; val tpy = y - toeBaseY; val tpz = z - bZ
                    val th = ((tpx * tdx + tpy * tdy + tpz * tdz) / max(tdx * tdx + tdy * tdy + tdz * tdz, 1e-6f)).coerceIn(0f, 1f)
                    val tqx = tpx - tdx * th; val tqy = tpy - tdy * th; val tqz = tpz - tdz * th
                    val toeD = sqrt(tqx * tqx + tqy * tqy + tqz * tqz) - (toeR0 + (toeR1 - toeR0) * th)
                    d = smoothMin(d, toeD, toeBlend)
                }
                // Ground the sole cleanly flat on the earth plane.
                d = smoothMax(d, soleY - y, 0.016f)
            }

            if (hasHand) {
                val r = handR
                // Flattened rounded mitten palm extending past the wrist.
                val pcx = handX + handDx * r * 0.62f
                val pcy = handY + handDy * r * 0.62f
                val pcz = handZ + handDz * r * 0.62f
                val rx = x - pcx; val ry = y - pcy; val rz = z - pcz
                val pd = (rx * handDx + ry * handDy + rz * handDz) / (r * 1.18f)
                val pt = (rx * handTx + ry * handTy + rz * handTz) / (r * 0.94f)
                val pn = (rx * handNx + ry * handNy + rz * handNz) / (r * 0.54f)
                val k = sqrt(pd * pd + pt * pt + pn * pn)
                val gd = pd / (r * 1.18f); val gt = pt / (r * 0.94f); val gn = pn / (r * 0.54f)
                val g = sqrt(gd * gd + gt * gt + gn * gn)
                val palmD = if (g < 1e-6f) -r * 0.54f else k * (k - 1f) / g
                d = smoothMin(d, palmD, r * 0.22f)

                // Distinct thumb branching inward/upward from the base of the palm.
                val bx = handX + handDx * r * 0.10f + handTx * r * 0.46f
                val by = handY + handDy * r * 0.10f + handTy * r * 0.46f
                val bz = handZ + handDz * r * 0.10f + handTz * r * 0.46f
                val ex = handX + handDx * r * 1.02f + handTx * r * 1.24f + handNx * r * 0.14f
                val ey = handY + handDy * r * 1.02f + handTy * r * 1.24f + handNy * r * 0.14f
                val ez = handZ + handDz * r * 1.02f + handTz * r * 1.24f + handNz * r * 0.14f
                val tdx = ex - bx; val tdy = ey - by; val tdz = ez - bz
                val tpx = x - bx; val tpy = y - by; val tpz = z - bz
                val th = ((tpx * tdx + tpy * tdy + tpz * tdz) / max(tdx * tdx + tdy * tdy + tdz * tdz, 1e-6f)).coerceIn(0f, 1f)
                val tqx = tpx - tdx * th; val tqy = tpy - tdy * th; val tqz = tpz - tdz * th
                val thumbD = sqrt(tqx * tqx + tqy * tqy + tqz * tqz) - (r * 0.40f + (r * 0.27f - r * 0.40f) * th)
                d = smoothMin(d, thumbD, r * 0.16f)
            }
            return d
        }

        private fun smoothStep(e0: Float, e1: Float, x: Float): Float {
            val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        private fun smoothBump(x: Float, a: Float, peak: Float, b: Float): Float =
            if (x <= peak) smoothStep(a, peak, x) else 1f - smoothStep(peak, b, x)

        companion object {
            private fun cappedLimbBlend(p: Limb, minRadius: Float): Float {
                var lo = Float.MAX_VALUE
                var i = 3
                while (i < p.nodes.size) { lo = min(lo, max(p.nodes[i], minRadius)); i += 4 }
                if (lo == Float.MAX_VALUE) lo = minRadius
                return min(p.blend, max(lo * 0.52f, 0.03f))
            }
        }
    }

    /** Smooth Catmull-Rom capsule chain for non-organic curved limbs (e.g. hooks, ribbons, abstract coils, IW-72). */
    private class CurvedLimb(n: FloatArray, minRadius: Float, blend: Float, mirror: Boolean) : Shape(blend, mirror) {
        private val segCount = max(1, n.size / 4 - 1)
        private val ax = FloatArray(segCount); private val ay = FloatArray(segCount); private val az = FloatArray(segCount)
        private val ar = FloatArray(segCount); private val br = FloatArray(segCount)
        private val dx = FloatArray(segCount); private val dy = FloatArray(segCount); private val dz = FloatArray(segCount)
        private val inv = FloatArray(segCount)

        init {
            var loX = Float.MAX_VALUE; var hiX = -Float.MAX_VALUE
            var loY = Float.MAX_VALUE; var hiY = -Float.MAX_VALUE
            var loZ = Float.MAX_VALUE; var hiZ = -Float.MAX_VALUE
            for (s in 0 until segCount) {
                val a = s * 4; val b = (s + 1) * 4
                ax[s] = n[a]; ay[s] = n[a + 1]; az[s] = n[a + 2]
                ar[s] = max(n[a + 3], minRadius); br[s] = max(n[b + 3], minRadius)
                dx[s] = n[b] - ax[s]; dy[s] = n[b + 1] - ay[s]; dz[s] = n[b + 2] - az[s]
                inv[s] = 1f / max(dx[s] * dx[s] + dy[s] * dy[s] + dz[s] * dz[s], 1e-6f)
                val r = max(ar[s], br[s])
                loX = min(loX, min(n[a], n[b]) - r); hiX = max(hiX, max(n[a], n[b]) + r)
                loY = min(loY, min(n[a + 1], n[b + 1]) - r); hiY = max(hiY, max(n[a + 1], n[b + 1]) + r)
                loZ = min(loZ, min(n[a + 2], n[b + 2]) - r); hiZ = max(hiZ, max(n[a + 2], n[b + 2]) + r)
            }
            span(0, loX, hiX); span(1, loY, hiY); span(2, loZ, hiZ)
        }

        override fun distance(x: Float, y: Float, z: Float): Float {
            var best = Float.MAX_VALUE
            for (s in 0 until segCount) {
                val px = x - ax[s]; val py = y - ay[s]; val pz = z - az[s]
                val h = ((px * dx[s] + py * dy[s] + pz * dz[s]) * inv[s]).coerceIn(0f, 1f)
                val qx = px - dx[s] * h; val qy = py - dy[s] * h; val qz = pz - dz[s] * h
                val d = sqrt(qx * qx + qy * qy + qz * qz) - (ar[s] + (br[s] - ar[s]) * h)
                if (d < best) best = d
            }
            return best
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

    private class Ellipsoid(
        val c: P3, r: P3, minRadius: Float, blend: Float, mirror: Boolean,
        private val sculpted: Boolean = false,
        private val face: FaceRelief? = null,
    ) : Shape(blend, mirror) {
        private val rx = max(r.x, minRadius); private val ry = max(r.y, minRadius); private val rz = max(r.z, minRadius)

        init {
            val pad = if (face != null) face.eyeR * 0.9f else 0f
            span(0, c.x - rx - pad, c.x + rx + pad)
            span(1, c.y - ry - pad, c.y + ry + pad)
            span(2, c.z - rz - pad, c.z + rz + pad)
        }

        override fun distance(x: Float, y: Float, z: Float): Float {
            val dy = y - c.y
            val taper = if (sculpted && dy < 0f) {
                val dn = (-dy / ry).coerceIn(0f, 1f)
                1f - 0.11f * dn * dn
            } else 1f
            val rxe = rx * taper
            val rze = rz * taper
            val u = (x - c.x) / rxe; val v = dy / ry; val w = (z - c.z) / rze
            val k = sqrt(u * u + v * v + w * w)
            val gx = u / rxe; val gy = v / ry; val gz = w / rze
            val g = sqrt(gx * gx + gy * gy + gz * gz)
            var d = if (g < 1e-6f) -min(rxe, min(ry, rze)) else k * (k - 1f) / g

            val f = face
            if (f != null) {
                val er = f.eyeR
                // 1. Subtle eye-socket recesses behind each eye so eyes sit snugly under the brow (smoothly blended so contours never speck).
                for (side in 0..1) {
                    val ex = if (side == 0) f.e1x else f.e2x
                    val ey = if (side == 0) f.e1y else f.e2y
                    val ez = if (side == 0) f.e1z else f.e2z
                    val sx = x - (ex - f.fx * er * 0.20f)
                    val sy = y - (ey - f.fy * er * 0.20f)
                    val sz = z - (ez - f.fz * er * 0.20f)
                    val sockD = sqrt(sx * sx + sy * sy + sz * sz) - er * 0.82f
                    d = smoothMax(d, -sockD, er * 0.55f)
                }
                // 2. Arched brow ridges just above each eye, subtly tilted by temper (proud inner drop vs shy inner lift).
                val browR = er * 0.30f
                val innerLift = -f.browTilt * er * 0.16f
                val outerLift = f.browTilt * er * 0.10f
                for (side in 0..1) {
                    val ex = if (side == 0) f.e1x else f.e2x
                    val ey = if (side == 0) f.e1y else f.e2y
                    val ez = if (side == 0) f.e1z else f.e2z
                    val sgn = if (side == 0) -1f else 1f
                    val ax = ex - f.rx * sgn * er * 0.85f + f.ux * (er * 1.15f + innerLift) + f.fx * er * 0.06f
                    val ay = ey - f.ry * sgn * er * 0.85f + f.uy * (er * 1.15f + innerLift) + f.fy * er * 0.06f
                    val az = ez - f.rz * sgn * er * 0.85f + f.uz * (er * 1.15f + innerLift) + f.fz * er * 0.06f
                    val bx = ex + f.rx * sgn * er * 1.05f + f.ux * (er * 1.06f + outerLift) - f.fx * er * 0.04f
                    val by = ey + f.ry * sgn * er * 1.05f + f.uy * (er * 1.06f + outerLift) - f.fy * er * 0.04f
                    val bz = ez + f.rz * sgn * er * 1.05f + f.uz * (er * 1.06f + outerLift) - f.fz * er * 0.04f
                    val bd = capsule(x, y, z, ax, ay, az, bx, by, bz, browR, browR * 0.85f)
                    d = smoothMin(d, bd, er * 0.42f)
                }
                // 3. Soft cheekbone fullness below and slightly outer to each eye, lifted gently for merry tempers.
                val ckR = er * (0.90f + 0.14f * f.cheekLift)
                val ckUp = -er * (1.14f - 0.18f * f.cheekLift)
                for (side in 0..1) {
                    val ex = if (side == 0) f.e1x else f.e2x
                    val ey = if (side == 0) f.e1y else f.e2y
                    val ez = if (side == 0) f.e1z else f.e2z
                    val sgn = if (side == 0) -1f else 1f
                    val chx = x - (ex + f.rx * sgn * er * 0.55f + f.ux * ckUp - f.fx * er * 0.22f)
                    val chy = y - (ey + f.ry * sgn * er * 0.55f + f.uy * ckUp - f.fy * er * 0.22f)
                    val chz = z - (ez + f.rz * sgn * er * 0.55f + f.uz * ckUp - f.fz * er * 0.22f)
                    val cheekD = sqrt(chx * chx + chy * chy + chz * chz) - ckR
                    d = smoothMin(d, cheekD, er * 0.52f)
                }
                // 4. Sculpted nose bridge and tip along the midline between and below the eyes.
                val mx = (f.e1x + f.e2x) * 0.5f; val my = (f.e1y + f.e2y) * 0.5f; val mz = (f.e1z + f.e2z) * 0.5f
                val nAx = mx + f.ux * er * 0.22f - f.fx * er * 0.15f
                val nAy = my + f.uy * er * 0.22f - f.fy * er * 0.15f
                val nAz = mz + f.uz * er * 0.22f - f.fz * er * 0.15f
                val nLen = f.eyeSpread * 0.44f
                val nBx = mx - f.ux * nLen + f.fx * er * 0.56f
                val nBy = my - f.uy * nLen + f.fy * er * 0.56f
                val nBz = mz - f.uz * nLen + f.fz * er * 0.56f
                val noseD = capsule(x, y, z, nAx, nAy, nAz, nBx, nBy, nBz, er * 0.26f, er * 0.34f)
                d = smoothMin(d, noseD, er * 0.28f)
                // 5. Subtle sculpted lips & soft chin contour so the mouth belongs to the skull without harsh ledges (IW-81).
                if (f.mouthPts.size >= 2) {
                    val mFirst = f.mouthPts.first(); val mLast = f.mouthPts.last()
                    val mMid = f.mouthPts[f.mouthPts.size / 2]
                    val lipR = max(er * 0.28f, f.mouthR * 0.85f)
                    val cushion = capsule(
                        x, y, z,
                        mFirst.x * 0.65f + mMid.x * 0.35f - f.fx * lipR * 0.75f,
                        mFirst.y * 0.65f + mMid.y * 0.35f - f.fy * lipR * 0.75f,
                        mFirst.z * 0.65f + mMid.z * 0.35f - f.fz * lipR * 0.75f,
                        mLast.x * 0.65f + mMid.x * 0.35f - f.fx * lipR * 0.75f,
                        mLast.y * 0.65f + mMid.y * 0.35f - f.fy * lipR * 0.75f,
                        mLast.z * 0.65f + mMid.z * 0.35f - f.fz * lipR * 0.75f,
                        lipR * 0.72f, lipR * 0.72f,
                    )
                    d = smoothMin(d, cushion, er * 0.65f)
                }
            }
            return d
        }

        private fun capsule(
            x: Float, y: Float, z: Float,
            ax: Float, ay: Float, az: Float,
            bx: Float, by: Float, bz: Float,
            ar: Float, br: Float,
        ): Float {
            val dx = bx - ax; val dy = by - ay; val dz = bz - az
            val px = x - ax; val py = y - ay; val pz = z - az
            val h = ((px * dx + py * dy + pz * dz) / max(dx * dx + dy * dy + dz * dz, 1e-6f)).coerceIn(0f, 1f)
            val qx = px - dx * h; val qy = py - dy * h; val qz = pz - dz * h
            return sqrt(qx * qx + qy * qy + qz * qz) - (ar + (br - ar) * h)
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

    private class Shapes(val solids: List<Shape>, val cuts: List<Shape>, val ordered: List<Pair<Shape, Boolean>>)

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
    private fun shapes(parts: List<Part>, step: Float, ctx: OrganicContext?): Shapes {
        val thin = step * 0.87f
        val strandThin = step * 1.15f
        val solids = ArrayList<Shape>()
        val cuts = ArrayList<Shape>()
        val ordered = ArrayList<Pair<Shape, Boolean>>()
        for (p in parts) when (p) {
            is Limb -> {
                if (ctx != null && p.nodes.size >= 4) {
                    val minR = if (p.move == PartMove.WAVE) strandThin else thin
                    val sh = OrganicLimb(p, minR, ctx)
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
                    } else {
                        val sh = Ellipsoid(p.center, p.radii, 0f, 0f, p.mirror)
                        cuts.add(sh); ordered.add(sh to true)
                    }
                } else if (ctx != null) {
                    val minR = max(min(p.radii.x, min(p.radii.y, p.radii.z)), thin)
                    val capped = min(p.blend, max(minR * 0.46f, 0.03f))
                    val relief = if (p === ctx.faceTarget) ctx.faceRelief else null
                    val sh = Ellipsoid(p.center, p.radii, thin, capped, p.mirror, sculpted = true, face = relief)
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

    private fun fill(parts: List<Part>, step: Float, cancel: CancelCheck, ctx: OrganicContext?): SculptField {
        val s = shapes(parts, step, ctx)
        val grid = Grid(s, step)
        val ox = grid.ox; val oy = grid.oy; val zero = grid.zero
        val nx = grid.nx; val ny = grid.ny; val nz = grid.nz
        val f = FloatArray(nx * ny * nz) { 1f }
        val field = SculptField(nx, ny, nz, ox, oy, step, zero, f)

        for ((q, cut) in s.ordered) {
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

    private fun smoothMax(a: Float, b: Float, k: Float): Float = -smoothMin(-a, -b, k)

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

    private fun surface(field: SculptField, color: Int, cancel: CancelCheck, sharp: Boolean, organic: Boolean = false): FormMesh? {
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
