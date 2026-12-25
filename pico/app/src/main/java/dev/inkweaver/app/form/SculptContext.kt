package dev.inkweaver.app.form

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Purely geometric facial relief parameters for a cranial ball (IW-72 / IW-81 / IW-86). */
internal class FaceRelief(
    val e1x: Float, val e1y: Float, val e1z: Float,
    val e2x: Float, val e2y: Float, val e2z: Float,
    val e1lx: Float, val e1ly: Float, val e1lz: Float,
    val e2lx: Float, val e2ly: Float, val e2lz: Float,
    val eyeR: Float,
    val fx: Float, val fy: Float, val fz: Float,
    val rx: Float, val ry: Float, val rz: Float,
    val ux: Float, val uy: Float, val uz: Float,
    val eyeSpread: Float,
    val sideEyed: Boolean = false,
    val hasSnout: Boolean = false,
    val browTilt: Float = 0f,     // >0 proud/stern inner drop, <0 shy inner lift
    val cheekLift: Float = 0f,    // >0 merry cheek fullness
    val mouthPts: List<P3> = emptyList(),
    val mouthR: Float = 0f,
)

/** Purely geometric body-wide context derived from part coordinates (no species logic). */
internal class OrganicContext(
    val frontX: Float, val frontZ: Float,
    val bodyFwdX: Float, val bodyFwdZ: Float,
    val coreX: Float, val coreY: Float, val coreZ: Float,
    val bodyMaxY: Float, val bodyHeight: Float,
    val isUpright: Boolean,
    val parts: List<Part>,
    val faceTarget: Ball?,
    val faceRelief: FaceRelief?,
    val mouthCurveCut: Pair<Ball, Line>? = null,
    val beakTipCuts: Set<Ball> = emptySet(),
    /** Optional dorsal spine polyline (`x, y, z, r` tuples) unifying body/neck/back silhouette within existing bounds (IW-86). */
    val backSpine: FloatArray? = null,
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
            if (flatEyes.size >= 2) {
                val e1 = flatEyes[0]; val e2 = flatEyes[1]
                val lookDot = e1[3] * e2[3] + e1[4] * e2[4] + e1[5] * e2[5]
                val spread = sqrt((e1[0] - e2[0]) * (e1[0] - e2[0]) + (e1[1] - e2[1]) * (e1[1] - e2[1]) + (e1[2] - e2[2]) * (e1[2] - e2[2]))
                val eyeR = max(e1[6], e2[6]).coerceIn(0.035f, 0.13f)
                val sideEyed = lookDot <= 0.45f
                if (spread >= eyeR * 1.8f) {
                    val emx = (e1[0] + e2[0]) * 0.5f; val emy = (e1[1] + e2[1]) * 0.5f; val emz = (e1[2] + e2[2]) * 0.5f
                    var bestBall: Ball? = null
                    var bestDist = Float.MAX_VALUE
                    var bestEllip = Float.MAX_VALUE
                    fun ballEllip(b: Ball, px: Float, py: Float, pz: Float): Float {
                        val ex = (px - b.center.x) / b.radii.x.coerceAtLeast(1e-3f)
                        val ey = (py - b.center.y) / b.radii.y.coerceAtLeast(1e-3f)
                        val ez = (pz - b.center.z) / b.radii.z.coerceAtLeast(1e-3f)
                        return sqrt(ex * ex + ey * ey + ez * ez)
                    }
                    for (p in parts) {
                        if (p !is Ball || p.cut || p.mirror) continue
                        val d = sqrt((p.center.x - emx) * (p.center.x - emx) + (p.center.y - emy) * (p.center.y - emy) + (p.center.z - emz) * (p.center.z - emz))
                        val el = max(ballEllip(p, e1[0], e1[1], e1[2]), ballEllip(p, e2[0], e2[1], e2[2]))
                        if (el < bestEllip - 0.05f || (abs(el - bestEllip) <= 0.05f && d < bestDist)) {
                            bestEllip = el; bestDist = d; bestBall = p
                        }
                    }
                    if (bestBall != null) {
                        val avgR = (bestBall.radii.x + bestBall.radii.y + bestBall.radii.z) / 3f
                        val minR = min(bestBall.radii.x, min(bestBall.radii.y, bestBall.radii.z))
                        val maxR = max(bestBall.radii.x, max(bestBall.radii.y, bestBall.radii.z))
                        // Any cranial head ball holding a pair of eyes (front-eyed or side-eyed, with or without snout, IW-86).
                        val maxBodyRatio = if (sideEyed) 0.42f else 0.30f
                        if (bestDist < maxR * 1.65f && avgR < bodyHeight * maxBodyRatio && minR >= maxR * 0.48f) {
                            var fwx = e1[3] + e2[3]; var fwy = e1[4] + e2[4]; var fwz = e1[5] + e2[5]
                            if (sideEyed) {
                                // Side-set eyes have opposing lateral look components; anchor face forward cleanly along body front.
                                fwx = fwx * 0.5f + fx * 1.2f
                                fwy *= 0.25f
                                fwz = fwz * 0.5f + fz * 1.2f
                            }
                            val fwl = sqrt(fwx * fwx + fwy * fwy + fwz * fwz)
                            if (fwl > 1e-4f) { fwx /= fwl; fwy /= fwl; fwz /= fwl } else { fwx = fx; fwy = 0f; fwz = fz }
                            var rx = e2[0] - e1[0]; var ry = e2[1] - e1[1]; var rz = e2[2] - e1[2]
                            val rProj = rx * fwx + ry * fwy + rz * fwz
                            rx -= rProj * fwx; ry -= rProj * fwy; rz -= rProj * fwz
                            val rl = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-5f)
                            rx /= rl; ry /= rl; rz /= rl
                            var ux = ry * fwz - rz * fwy
                            var uy = rz * fwx - rx * fwz
                            var uz = rx * fwy - ry * fwx
                            if (uy < 0f) { ux = -ux; uy = -uy; uz = -uz }

                            // Relief only where there is a genuine plump rounded head — skip kite-flat, box-like, or wide slab bodies (IW-90).
                            val headFwdR = abs(fwx) * bestBall.radii.x + abs(fwy) * bestBall.radii.y + abs(fwz) * bestBall.radii.z
                            val headLatR = abs(rx) * bestBall.radii.x + abs(ry) * bestBall.radii.y + abs(rz) * bestBall.radii.z
                            val notFlatHead = headFwdR >= max(headLatR, bestBall.radii.y) * 0.48f
                            fun ellipDist(px: Float, py: Float, pz: Float): Float {
                                val ex = (px - bestBall.center.x) / bestBall.radii.x.coerceAtLeast(1e-3f)
                                val ey = (py - bestBall.center.y) / bestBall.radii.y.coerceAtLeast(1e-3f)
                                val ez = (pz - bestBall.center.z) / bestBall.radii.z.coerceAtLeast(1e-3f)
                                return sqrt(ex * ex + ey * ey + ez * ez)
                            }
                            val eyesOnHead = ellipDist(e1[0], e1[1], e1[2]) <= 1.38f && ellipDist(e2[0], e2[1], e2[2]) <= 1.38f
                            var nearBox = false
                            var coplanarNeighbors = 0
                            var slabMinL = -headLatR
                            var slabMaxL = headLatR
                            for (p in parts) {
                                if (p === bestBall) continue
                                when (p) {
                                    is Box -> {
                                        if (abs(p.center.x - emx) <= p.half.x + maxR * 0.55f &&
                                            abs(p.center.y - emy) <= p.half.y + maxR * 0.55f &&
                                            abs(p.center.z - emz) <= p.half.z + maxR * 0.55f
                                        ) nearBox = true
                                    }
                                    is Ball -> if (!p.cut && !p.mirror) {
                                        val pAvgR = (p.radii.x + p.radii.y + p.radii.z) / 3f
                                        val pMaxR = max(p.radii.x, max(p.radii.y, p.radii.z))
                                        val ddx = p.center.x - bestBall.center.x
                                        val ddy = p.center.y - bestBall.center.y
                                        val ddz = p.center.z - bestBall.center.z
                                        val dFwd = abs(ddx * fwx + ddy * fwy + ddz * fwz)
                                        val dLat = ddx * rx + ddy * ry + ddz * rz
                                        val dUp = abs(ddx * ux + ddy * uy + ddz * uz)
                                        if (pAvgR >= avgR * 0.52f && dFwd < minR * 0.35f && abs(dLat) >= avgR * 0.30f && dUp < maxR * 0.75f &&
                                            sqrt(ddx * ddx + ddy * ddy + ddz * ddz) < maxR + pMaxR
                                        ) {
                                            coplanarNeighbors++
                                            val pLatR = abs(rx) * p.radii.x + abs(ry) * p.radii.y + abs(rz) * p.radii.z
                                            slabMinL = min(slabMinL, dLat - pLatR)
                                            slabMaxL = max(slabMaxL, dLat + pLatR)
                                        }
                                    }
                                    is Limb -> Unit
                                }
                            }
                            val wideSlab = coplanarNeighbors >= 2 || (slabMaxL - slabMinL) > headFwdR * 2.75f
                            if (notFlatHead && eyesOnHead && !nearBox && !wideSlab) {
                            var hasSnout = false
                            for (p in parts) {
                                if (p === bestBall) continue
                                when (p) {
                                    is Ball -> if (!p.cut) {
                                        val along = (p.center.x - bestBall.center.x) * fwx + (p.center.y - bestBall.center.y) * fwy + (p.center.z - bestBall.center.z) * fwz
                                        if (along > avgR * 0.55f && abs(p.center.y - emy) < avgR * 1.0f) {
                                            val off = sqrt((p.center.x - emx) * (p.center.x - emx) + (p.center.y - emy) * (p.center.y - emy) + (p.center.z - emz) * (p.center.z - emz))
                                            if (off < avgR * 2.4f) { hasSnout = true; break }
                                        }
                                    }
                                    is Limb -> {
                                        // Check all nodes so long drooping snouts/trunks (e.g. elephant trunk) count at their root too (IW-86).
                                        var ni = 0
                                        while (ni + 3 < p.nodes.size) {
                                            val px = p.nodes[ni]; val py = p.nodes[ni + 1]; val pz = p.nodes[ni + 2]
                                            val along = (px - bestBall.center.x) * fwx + (py - bestBall.center.y) * fwy + (pz - bestBall.center.z) * fwz
                                            if (along > avgR * 0.45f && abs(py - emy) < avgR * 1.05f) {
                                                val off = sqrt((px - emx) * (px - emx) + (py - emy) * (py - emy) + (pz - emz) * (pz - emz))
                                                if (off < avgR * 2.2f) { hasSnout = true; break }
                                            }
                                            ni += 4
                                        }
                                        if (hasSnout) break
                                    }
                                    is Box -> continue
                                }
                            }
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
                                e1[0], e1[1], e1[2], e2[0], e2[1], e2[2],
                                e1[3], e1[4], e1[5], e2[3], e2[4], e2[5],
                                eyeR,
                                fwx, fwy, fwz, rx, ry, rz, ux, uy, uz, spread,
                                sideEyed = sideEyed,
                                hasSnout = hasSnout,
                                browTilt = browTilt, cheekLift = cheekLift,
                                mouthPts = mouthLine?.points.orEmpty(),
                                mouthR = mouthLine?.radius ?: 0f,
                            )
                            }
                        }
                    }
                }
            }
            // Detect thin horizontal beak/snout parting cuts that would slice a slender beak tip into a detached nub (IW-86).
            val beakTipCuts = HashSet<Ball>()
            for (p in parts) {
                if (p !is Ball || !p.cut || p.mirror) continue
                if (p.radii.y > 0.04f || p.radii.y >= max(p.radii.x, p.radii.z) * 0.25f) continue
                val hitsThinLimbTip = parts.any { other ->
                    if (other !is Limb || other.mirror || other.nodes.size < 8) return@any false
                    val lo = other.nodes.size - 4
                    val tipR = other.nodes[lo + 3]
                    if (tipR > 0.06f) return@any false
                    val tx = other.nodes[lo]; val ty = other.nodes[lo + 1]; val tz = other.nodes[lo + 2]
                    abs(tx - p.center.x) <= p.radii.x * 1.35f &&
                        abs(ty - p.center.y) <= max(p.radii.y * 2.5f, tipR * 1.5f) &&
                        abs(tz - p.center.z) <= p.radii.z * 1.35f
                }
                if (hitsThinLimbTip) beakTipCuts += p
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
            // Build a lightweight continuous dorsal "line of the back" spline across aligned trunk/waist/neck parts (IW-86).
            val backSpine = buildBackSpine(parts, cx, cy, cz, fx, fz, bfx, bfz, isUpright, faceTarget)
            return OrganicContext(fx, fz, bfx, bfz, cx, cy, cz, maxY, bodyHeight, isUpright, parts, faceTarget, faceRelief, mouthCurveCut, beakTipCuts, backSpine)
        }

        /**
         * Connects the dorsal crowns of consecutive midline torso/waist/neck parts with one smooth tapered spline
         * tucked strictly inside their existing envelope, removing snowman dips between balls and sticks at ~0 extra cost.
         */
        private fun buildBackSpine(
            parts: List<Part>,
            cx: Float, cy: Float, cz: Float,
            fx: Float, fz: Float,
            bfx: Float, bfz: Float,
            isUpright: Boolean,
            faceTarget: Ball?,
        ): FloatArray? {
            val sx = -bfz; val sz = bfx
            class Station(val order: Float, val x: Float, val y: Float, val z: Float, val r: Float)
            val stations = ArrayList<Station>()
            for (p in parts) {
                if (p.mirror) continue
                when (p) {
                    is Ball -> {
                        if (p.cut || p === faceTarget) continue
                        val minR = min(p.radii.x, min(p.radii.y, p.radii.z))
                        val maxR = max(p.radii.x, max(p.radii.y, p.radii.z))
                        // Skip tiny ornaments, flat lids/rims, or lateral off-axis parts (like shoulders).
                        if (minR < 0.16f || minR < maxR * 0.42f) continue
                        val lat = abs((p.center.x - cx) * sx + (p.center.z - cz) * sz)
                        if (lat > maxR * 0.70f + 0.12f) continue
                        // Upright torsos span waist-to-chest vertically along midline; horizontal bodies run back-to-front.
                        val order = if (isUpright) p.center.y else ((p.center.x - cx) * bfx + (p.center.z - cz) * bfz)
                        val dyOff = if (isUpright) 0f else p.radii.y * 0.28f
                        val dzOffX = if (isUpright) -fx * p.radii.x * 0.14f else 0f
                        val dzOffZ = if (isUpright) -fz * p.radii.z * 0.14f else 0f
                        stations += Station(order, p.center.x + dzOffX, p.center.y + dyOff, p.center.z + dzOffZ, minR * 0.64f)
                    }
                    is Limb -> {
                        if (p.nodes.size < 8 || p.move == PartMove.STEP || p.move == PartMove.FLAP || p.move == PartMove.WAG || p.move == PartMove.WAVE) continue
                        val r0 = p.nodes[3]; val lo = p.nodes.size - 4; val r1 = p.nodes[lo + 3]
                        if (max(r0, r1) < 0.18f) continue
                        val lat0 = abs((p.nodes[0] - cx) * sx + (p.nodes[2] - cz) * sz)
                        val lat1 = abs((p.nodes[lo] - cx) * sx + (p.nodes[lo + 2] - cz) * sz)
                        if (max(lat0, lat1) > 0.35f) continue
                        for (idx in listOf(0, lo)) {
                            val px = p.nodes[idx]; val py = p.nodes[idx + 1]; val pz = p.nodes[idx + 2]; val pr = p.nodes[idx + 3]
                            if (pr < 0.14f) continue
                            // Keep neck anchor clear of faceTarget front face so we never distort facial relief.
                            if (faceTarget != null) {
                                val df = sqrt((px - faceTarget.center.x) * (px - faceTarget.center.x) + (py - faceTarget.center.y) * (py - faceTarget.center.y) + (pz - faceTarget.center.z) * (pz - faceTarget.center.z))
                                if (df < faceTarget.radii.y * 0.72f) continue
                            }
                            val order = if (isUpright) py else ((px - cx) * bfx + (pz - cz) * bfz)
                            val dyOff = if (isUpright) 0f else pr * 0.24f
                            stations += Station(order, px, py + dyOff, pz, pr * 0.60f)
                        }
                    }
                    is Box -> Unit
                }
            }
            if (stations.size < 2) return null
            stations.sortBy { it.order }
            // Merge stations closer than 0.22m so the spline stays smooth without redundant clumps.
            val kept = ArrayList<Station>()
            for (st in stations) {
                val prev = kept.lastOrNull()
                if (prev == null) {
                    kept += st
                } else {
                    val d = sqrt((st.x - prev.x) * (st.x - prev.x) + (st.y - prev.y) * (st.y - prev.y) + (st.z - prev.z) * (st.z - prev.z))
                    if (d >= 0.22f && d <= 1.45f) kept += st
                }
            }
            if (kept.size < 2) return null
            val totalSpan = kept.last().order - kept.first().order
            if (totalSpan < 0.30f) return null
            val raw = FloatArray(kept.size * 4)
            for (i in kept.indices) {
                raw[i * 4] = kept[i].x
                raw[i * 4 + 1] = kept[i].y
                raw[i * 4 + 2] = kept[i].z
                raw[i * 4 + 3] = kept[i].r.coerceIn(0.08f, 0.42f)
            }
            return if (kept.size >= 3) Curve.resampleLimb(raw, null, isLeg = false, organic = true) else raw
        }
    }
}
