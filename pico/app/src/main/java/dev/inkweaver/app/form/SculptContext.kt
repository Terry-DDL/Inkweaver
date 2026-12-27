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

/** Purely geometric horizontal trunk sculpting profile between front and hind standing legs (IW-99a). */
internal class TrunkProfile(
    val frontX: Float, val frontZ: Float,
    val fwdX: Float, val fwdZ: Float,
    val span: Float,
    val trunkY: Float,
    val trunkR: Float,
    val hasHindRow: Boolean,
) {
    /** Normalized chest-to-haunch coordinate: 0 at front chest, 1 at rear haunch. */
    fun sHeadAt(x: Float, z: Float): Float =
        (((frontX - x) * fwdX + (frontZ - z) * fwdZ) / span).coerceIn(0f, 1f)

    /** Smooth dorsal back-line wave: subtle withers rise, gentle mid-back dip, soft croup rise. */
    fun dorsalWave(sHead: Float): Float {
        val withers = 0.090f * smoothBump(sHead, 0.05f, 0.23f, 0.44f)
        val saddle = -0.068f * smoothBump(sHead, 0.28f, 0.50f, 0.72f)
        val croup = 0.058f * smoothBump(sHead, 0.60f, 0.80f, 0.98f)
        return if (hasHindRow) (withers + saddle + croup) else (withers * 0.65f + saddle * 0.45f)
    }

    /** Ventral chest depth drop (>0 deeper) and pre-haunch flank tuck (<0 drawn in). */
    fun ventralFactor(sHead: Float): Float {
        val chest = smoothBump(sHead, 0.03f, 0.24f, 0.54f)
        val flank = smoothBump(sHead, 0.46f, 0.70f, 0.93f)
        return if (hasHindRow) {
            1f + 0.20f * chest - 0.28f * flank
        } else {
            1f + 0.14f * chest - 0.08f * flank
        }
    }

    /** Lateral flank narrowing before the haunch with fuller chest ribcage (sleeker side-to-side, deep top-to-bottom). */
    fun lateralFactor(sHead: Float): Float {
        val chest = smoothBump(sHead, 0.04f, 0.24f, 0.52f)
        val flank = smoothBump(sHead, 0.46f, 0.70f, 0.92f)
        return if (hasHindRow) {
            0.85f + 0.03f * chest - 0.15f * flank
        } else {
            0.89f + 0.03f * chest - 0.06f * flank
        }
    }

    companion object {
        private fun smoothStep(e0: Float, e1: Float, x: Float): Float {
            val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        private fun smoothBump(x: Float, a: Float, peak: Float, b: Float): Float =
            if (x <= peak) smoothStep(a, peak, x) else 1f - smoothStep(peak, b, x)
    }
}

/** Purely geometric limb-end role derived from design signals (`move`, thickness, ground, material, pairs, IW-99b). */
internal enum class LimbEndKind { NONE, GRASP_HAND, GRASP_CLAW, HANG_THIN }

/** The box round all parts that add to the body, mirrored copies included; null when there are none. */
internal fun partBounds(parts: List<Part>): Bounds? {
    var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
    var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
    var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
    fun add(x: Float, y: Float, z: Float, rx: Float, ry: Float, rz: Float, mirror: Boolean) {
        minX = min(minX, x - rx); maxX = max(maxX, x + rx)
        minY = min(minY, y - ry); maxY = max(maxY, y + ry)
        minZ = min(minZ, z - rz); maxZ = max(maxZ, z + rz)
        if (mirror) { minZ = min(minZ, -z - rz); maxZ = max(maxZ, -z + rz) }
    }
    for (p in parts) when (p) {
        is Ball -> if (!p.cut) add(p.center.x, p.center.y, p.center.z, p.radii.x, p.radii.y, p.radii.z, p.mirror)
        is Limb -> for (i in 0 until p.nodes.size step 4) {
            val r = p.nodes[i + 3]
            add(p.nodes[i], p.nodes[i + 1], p.nodes[i + 2], r, r, r, p.mirror)
        }
        // A mirrored box counts on its own side only, as both users of this box always have.
        is Box -> add(p.center.x, p.center.y, p.center.z, p.half.x, p.half.y, p.half.z, false)
    }
    return if (minX > maxX) null else Bounds(minX, minY, minZ, maxX, maxY, maxZ)
}

/** Purely geometric body-wide context derived from part coordinates (no species logic). */
internal class OrganicContext(
    val frontX: Float, val frontZ: Float,
    val bodyFwdX: Float, val bodyFwdZ: Float,
    val coreX: Float, val coreY: Float, val coreZ: Float,
    val bodyHeight: Float,
    val isUpright: Boolean,
    val parts: List<Part>,
    val faceTarget: Ball?,
    val faceRelief: FaceRelief?,
    val mouthCurveCut: Pair<Ball, Line>? = null,
    val beakTipCuts: Set<Ball> = emptySet(),
    /** Optional dorsal spine polyline (`x, y, z, r` tuples) unifying body/neck/back silhouette within existing bounds (IW-86). */
    val backSpine: FloatArray? = null,
    val material: SubjectMaterial = SubjectMaterial.SOFT,
    val groundFloorY: Float = 0f,
    val effectiveLegCount: Int = 0,
    val legRowCount: Int = 0,
    val legMidAlong: Float = 0f,
    val hasFrontAndHindRows: Boolean = false,
    val standingLegs: Set<Limb> = emptySet(),
    val trunkProfile: TrunkProfile? = null,
    val details: List<Detail> = emptyList(),
    val flatEyes: List<FloatArray> = emptyList(),
    val cranialBalls: Set<Ball> = emptySet(),
    private val frontFaceLimb: Limb? = null,
) {
    private val sideX: Float = -bodyFwdZ
    private val sideZ: Float = bodyFwdX

    /** Hard materials grow claws or nails on grasping hands, pincers, and standing toes (IW-99b). */
    val isHardMaterial: Boolean
        get() = material == SubjectMaterial.SHELL ||
            material == SubjectMaterial.STONE ||
            material == SubjectMaterial.METAL ||
            material == SubjectMaterial.WOOD

    fun isStandingLeg(p: Limb): Boolean = p in standingLegs

    /** A fan attached to a face-bearing body can flare from its side without turning the body into a wing spar. */
    fun isWingArmLimb(p: Limb): Boolean = p !== frontFaceLimb && WingFin.isWingArmLimb(p, details)

    /** True when [p] is an off-ground aquatic hydrofoil flipper or fluke (IW-99c). */
    fun isHydrofoilFlipper(p: Limb): Boolean = WingFin.isHydrofoilFlipper(
        p, material, effectiveLegCount, groundFloorY, coreX, coreZ, bodyFwdX, bodyFwdZ, details,
    )

    /** Returns [trunkProfile] only for midline horizontal torso balls between the front and hind legs (IW-99a). */
    fun trunkProfileForBall(b: Ball): TrunkProfile? {
        val prof = trunkProfile ?: return null
        if (!prof.hasHindRow) return null
        // Skip small head/snout/ornament balls and off-axis lateral balls.
        val avgR = (b.radii.x + b.radii.y + b.radii.z) / 3f
        if (avgR < prof.trunkR * 0.55f) return null
        val lat = abs((b.center.x - coreX) * (-prof.fwdZ) + (b.center.z - coreZ) * prof.fwdX)
        if (lat > prof.trunkR * 0.55f) return null
        if (abs(b.center.y - prof.trunkY) > prof.trunkR * 0.70f) return null
        val along = (prof.frontX - b.center.x) * prof.fwdX + (prof.frontZ - b.center.z) * prof.fwdZ
        if (along < -b.radii.x * 0.85f || along > prof.span + b.radii.x * 0.85f) return null
        return prof
    }

    /** True when another solid part already draws toes, a paw, or a shoe near the bottom of a leg (IW-99a). */
    fun hasExplicitToesNear(owner: Part, x: Float, y: Float, z: Float, tipR: Float): Boolean {
        val reach = max(tipR * 2.5f, 0.22f)
        val reach2 = reach * reach
        for (p in parts) {
            if (p === owner) continue
            when (p) {
                is Limb -> if (p.nodes.size >= 4) {
                    val r0 = p.nodes[3]
                    if (r0 <= tipR * 1.25f) {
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
                is Ball -> if (!p.cut) {
                    val maxR = max(p.radii.x, max(p.radii.y, p.radii.z))
                    val horizR = max(p.radii.x, p.radii.z)
                    val isSmallToeBall = maxR <= tipR * 1.15f
                    val isGroundedFootBall = p.center.y <= max(y + tipR * 1.35f, 0.34f) &&
                        p.radii.y <= max(tipR * 1.65f, 0.22f) &&
                        horizR <= max(tipR * 3.0f, 0.36f)
                    if (isSmallToeBall || isGroundedFootBall) {
                        val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
                        val footReach = if (isGroundedFootBall) max(reach, horizR + tipR * 1.4f) else reach
                        for (s in sides) {
                            val dx = p.center.x - x; val dy = p.center.y - y; val dz = p.center.z * s - z
                            if (dx * dx + dy * dy + dz * dz <= footReach * footReach) return true
                        }
                    }
                }
                is Box -> {
                    val horizH = max(p.half.x, p.half.z)
                    if (p.center.y <= max(y + tipR * 1.35f, 0.34f) &&
                        p.half.y <= max(tipR * 1.65f, 0.22f) &&
                        horizH <= max(tipR * 3.0f, 0.36f)
                    ) {
                        val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
                        val footReach = max(reach, horizH + tipR * 1.4f)
                        for (s in sides) {
                            val dx = p.center.x - x; val dy = p.center.y - y; val dz = p.center.z * s - z
                            if (dx * dx + dy * dy + dz * dz <= footReach * footReach) return true
                        }
                    }
                }
            }
        }
        return false
    }

    /** True when the design already split this leg into a separate upper limb segment ending at its root (IW-99a). */
    fun hasSeparateUpperLegAbove(owner: Limb, hipX: Float, hipY: Float, hipZ: Float, hipR: Float): Boolean {
        val tol = max(hipR * 2.2f, 0.16f)
        for (p in parts) {
            if (p === owner || p !is Limb || p.nodes.size < 8) continue
            val lo = p.nodes.size - 4
            val startY = p.nodes[1]; val endY = p.nodes[lo + 1]
            if (startY - endY < 0.20f) continue
            val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
            for (s in sides) {
                val dx = p.nodes[lo] - hipX; val dy = endY - hipY; val dz = p.nodes[lo + 2] * s - hipZ
                if (sqrt(dx * dx + dy * dy + dz * dz) <= tol) return true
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

    /** True when the tip is physically embedded/attached into another solid part (e.g. a handle or neck-to-head). */
    private fun isTipAttachedToSolid(owner: Limb, x: Float, y: Float, z: Float, tipR: Float): Boolean {
        val touchClear = tipR * 0.45f + 0.02f
        val ownerWaves = owner.move == PartMove.WAVE || owner.move == PartMove.WAG
        for (p in parts) {
            if (p === owner) continue
            if (ownerWaves && p is Limb && (p.move == PartMove.WAVE || p.move == PartMove.WAG)) continue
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
                if (d < touchClear) return true
            }
        }
        return false
    }

    /** True when another solid part or spike detail already draws a hand, palm, fingers, pincer, or claws near the tip (IW-99b). */
    fun hasExplicitEndNear(owner: Part, x: Float, y: Float, z: Float, tipR: Float): Boolean {
        val limbReach = max(tipR * 2.4f, 0.22f)
        val limbReach2 = limbReach * limbReach
        val surfClear = max(tipR * 1.45f, 0.14f)
        for (p in parts) {
            if (p === owner) continue
            when (p) {
                is Limb -> if (p.nodes.size >= 4 && p.nodes[3] <= max(tipR * 1.35f, 0.08f)) {
                    // Explicit fingers, thumbs, toes, or pincer jaws ROOT near the limb tip (unlike sibling tentacles).
                    val rx = p.nodes[0] - x; val ry = p.nodes[1] - y
                    val rz1 = p.nodes[2] - z
                    if (rx * rx + ry * ry + rz1 * rz1 <= limbReach2) return true
                    if (p.mirror) {
                        val rz2 = -p.nodes[2] - z
                        if (rx * rx + ry * ry + rz2 * rz2 <= limbReach2) return true
                    }
                }
                is Ball -> if (!p.cut) {
                    val maxR = max(p.radii.x, max(p.radii.y, p.radii.z))
                    if (maxR <= max(tipR * 2.25f, 0.19f)) {
                        val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
                        for (s in sides) {
                            val dx = p.center.x - x; val dy = p.center.y - y; val dz = p.center.z * s - z
                            if (sqrt(dx * dx + dy * dy + dz * dz) - maxR <= surfClear) return true
                        }
                    }
                }
                is Box -> {
                    val maxH = max(p.half.x, max(p.half.y, p.half.z))
                    if (maxH <= max(tipR * 2.25f, 0.19f)) {
                        val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
                        for (s in sides) {
                            val dx = p.center.x - x; val dy = p.center.y - y; val dz = p.center.z * s - z
                            if (sqrt(dx * dx + dy * dy + dz * dz) - maxH <= surfClear) return true
                        }
                    }
                }
            }
        }
        val spikeReach = max(tipR * 1.8f, 0.16f)
        val spikeReach2 = spikeReach * spikeReach
        for (dt in details) {
            if (dt !is Spike) continue
            val sides = if (dt.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
            for (s in sides) {
                val dx = dt.base.x - x; val dy = dt.base.y - y; val dz = dt.base.z * s - z
                if (dx * dx + dy * dy + dz * dz <= spikeReach2) return true
            }
        }
        return false
    }

    /** True when a Fan detail (feather vane, wing membrane, fin) attaches along [owner] (IW-99b). */
    fun hasAttachedFan(owner: Limb): Boolean {
        if (details.isEmpty() || owner.nodes.size < 4) return false
        for (dt in details) {
            if (dt !is Fan) continue
            val fSides = if (dt.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
            val lSides = if (owner.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
            for (fs in fSides) {
                val rx = dt.root.x; val ry = dt.root.y; val rz = dt.root.z * fs
                var i = 0
                while (i + 3 < owner.nodes.size) {
                    val tol = max(owner.nodes[i + 3] * 2.2f, 0.28f)
                    val tol2 = tol * tol
                    for (ls in lSides) {
                        val dx = owner.nodes[i] - rx; val dy = owner.nodes[i + 1] - ry; val dz = owner.nodes[i + 2] * ls - rz
                        if (dx * dx + dy * dy + dz * dz <= tol2) return true
                    }
                    i += 4
                }
            }
        }
        return false
    }

    /** True when [owner] is attached on a cranial head ball or directly at/carrying an eye (ears, horns, beaks, eyestalks, IW-99b). */
    fun isCranialAppendage(owner: Limb): Boolean {
        if (owner.nodes.size < 8) return false
        val lo = owner.nodes.size - 4
        val sx0 = owner.nodes[0]; val sy0 = owner.nodes[1]; val sz0 = owner.nodes[2]
        val ex0 = owner.nodes[lo]; val ey0 = owner.nodes[lo + 1]; val ez0 = owner.nodes[lo + 2]
        val sides = if (owner.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
        for (b in cranialBalls) {
            val rx = b.radii.x.coerceAtLeast(1e-3f)
            val ry = b.radii.y.coerceAtLeast(1e-3f)
            val rz = b.radii.z.coerceAtLeast(1e-3f)
            if (sy0 < b.center.y - ry * 0.55f) continue
            for (ms in sides) {
                val nx = (sx0 - b.center.x) / rx
                val ny = (sy0 - b.center.y) / ry
                val nz = (sz0 * ms - b.center.z) / rz
                if (sqrt(nx * nx + ny * ny + nz * nz) <= 1.38f) return true
            }
        }
        var chainLen = 0f
        var i = 4
        while (i + 3 < owner.nodes.size) {
            val ddx = owner.nodes[i] - owner.nodes[i - 4]
            val ddy = owner.nodes[i + 1] - owner.nodes[i - 3]
            val ddz = owner.nodes[i + 2] - owner.nodes[i - 2]
            chainLen += sqrt(ddx * ddx + ddy * ddy + ddz * ddz)
            i += 4
        }
        for (e in flatEyes) {
            val tipTol = max(e[6] * 3.2f, 0.22f)
            val rootTol = max(e[6] * 2.8f, 0.22f)
            for (ms in sides) {
                val tdx = ex0 - e[0]; val tdy = ey0 - e[1]; val tdz = ez0 * ms - e[2]
                if (sqrt(tdx * tdx + tdy * tdy + tdz * tdz) <= tipTol) return true
                if (chainLen <= max(e[6] * 9.0f, 0.65f)) {
                    val rdx = sx0 - e[0]; val rdy = sy0 - e[1]; val rdz = sz0 * ms - e[2]
                    if (sqrt(rdx * rdx + rdy * rdy + rdz * rdz) <= rootTol) return true
                }
            }
        }
        return false
    }

    /** True when [owner] is mirrored or has a symmetric limb partner on the opposite side of the body (any yaw, IW-99b). */
    fun hasPairedUpperLimb(owner: Limb, startX: Float, startY: Float, startZ: Float): Boolean {
        if (owner.mirror && abs(startZ) >= 0.10f) return true
        val lat1 = (startX - coreX) * sideX + (startZ - coreZ) * sideZ
        if (abs(lat1) < 0.14f) return false
        val along1 = (startX - coreX) * bodyFwdX + (startZ - coreZ) * bodyFwdZ
        for (p in parts) {
            if (p === owner || p !is Limb || p.nodes.size < 8) continue
            val dy = abs(p.nodes[1] - startY)
            if (dy > max(bodyHeight * 0.26f, 0.35f)) continue
            val lat2 = (p.nodes[0] - coreX) * sideX + (p.nodes[2] - coreZ) * sideZ
            val along2 = (p.nodes[0] - coreX) * bodyFwdX + (p.nodes[2] - coreZ) * bodyFwdZ
            if (lat1 * lat2 < -0.015f && abs(along1 - along2) <= max(bodyHeight * 0.32f, 0.45f)) return true
        }
        return false
    }

    /**
     * Authoritative limb-end classifier derived purely from design signals (`move`, thickness, ground contact,
     * material, pairs, explicit drawn ends, IW-99b).
     */
    fun limbEndKind(p: Limb, minRadius: Float): LimbEndKind {
        if (p === frontFaceLimb) return LimbEndKind.NONE
        val nCount = p.nodes.size / 4
        if (nCount < 2) return LimbEndKind.NONE
        val lo = (nCount - 1) * 4
        val firstX = p.nodes[0]; val firstY = p.nodes[1]; val firstZ = p.nodes[2]; val hipR = max(p.nodes[3], minRadius)
        val lastX = p.nodes[lo]; val lastY = p.nodes[lo + 1]; val lastZ = p.nodes[lo + 2]; val tipR = max(p.nodes[lo + 3], minRadius)

        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        var hiR = minRadius
        var chainLen = 0f
        for (i in 0 until nCount) {
            val o = i * 4
            val x = p.nodes[o]; val y = p.nodes[o + 1]; val z = p.nodes[o + 2]; val r = max(p.nodes[o + 3], minRadius)
            if (r > hiR) hiR = r
            minX = min(minX, x); maxX = max(maxX, x)
            minY = min(minY, y); maxY = max(maxY, y)
            minZ = min(minZ, z); maxZ = max(maxZ, z)
            if (i > 0) {
                val ddx = x - p.nodes[o - 4]; val ddy = y - p.nodes[o - 3]; val ddz = z - p.nodes[o - 2]
                chainLen += sqrt(ddx * ddx + ddy * ddy + ddz * ddz)
            }
        }
        val hSpan = sqrt((maxX - minX) * (maxX - minX) + (maxZ - minZ) * (maxZ - minZ))
        val vSpan = maxY - minY
        val isTrunk = (nCount >= 3 || (nCount == 2 && standingLegs.isNotEmpty())) && hiR >= 0.28f && !p.mirror && hSpan > vSpan * 0.75f
        if (isTrunk || isStandingLeg(p)) return LimbEndKind.NONE
        if (p.move == PartMove.FLAP || p.move == PartMove.STEP) return LimbEndKind.NONE
        if (hasAttachedFan(p) || isHydrofoilFlipper(p)) return LimbEndKind.NONE

        // Respect anything the design already drew at the tip, and leave re-attaching limbs (handles, necks) alone.
        if (hasExplicitEndNear(p, lastX, lastY, lastZ, tipR)) return LimbEndKind.NONE
        val tipFreeForGrasp = isFreeTip(p, lastX, lastY, lastZ, tipR)
        val tipAttached = isTipAttachedToSolid(p, lastX, lastY, lastZ, tipR)
        if (tipAttached) return LimbEndKind.NONE

        if (isCranialAppendage(p)) {
            return if (p.move == PartMove.WAVE || p.move == PartMove.WAG) LimbEndKind.HANG_THIN else LimbEndKind.NONE
        }

        val paired = hasPairedUpperLimb(p, firstX, firstY, firstZ)
        val offGround = lastY > groundFloorY + max(tipR * 1.85f, 0.24f)
        val horizReach = sqrt((lastX - firstX) * (lastX - firstX) + (lastZ - firstZ) * (lastZ - firstZ))
        val drop = firstY - lastY
        val hasReach = chainLen >= max(hipR * 2.1f, 0.28f)

        // Hard-material paired stout/swelling grasping forelimbs become opposing curved pincer claws.
        val stoutHardClaw = tipFreeForGrasp && isHardMaterial && paired && offGround && hasReach &&
            nCount in 2..4 &&
            p.move != PartMove.WAG &&
            tipR >= hipR * 0.90f && tipR in 0.055f..0.24f && hipR <= 0.26f
        if (stoutHardClaw) return LimbEndKind.GRASP_CLAW

        // Paired grasping upper/fore limbs get a wrist, palm, thumb, and gently bent fingers (+ hard claws/nails if hard).
        val isFloatingDownDrop = effectiveLegCount == 0 && drop > horizReach * 1.35f && firstY < coreY + bodyHeight * 0.10f
        val canGraspHand = tipFreeForGrasp && paired && offGround && hasReach &&
            nCount in 2..4 &&
            p.move != PartMove.WAVE && p.move != PartMove.WAG &&
            material != SubjectMaterial.WATER &&
            !isFloatingDownDrop &&
            tipR >= hipR * 0.42f && tipR in max(minRadius * 1.35f, 0.048f)..0.20f && hipR <= 0.26f &&
            (isUpright || firstY >= coreY - bodyHeight * 0.14f || horizReach >= drop * 0.65f)
        if (canGraspHand) return LimbEndKind.GRASP_HAND

        // What only hangs (waving/wagging tendrils, tails, unpaired or non-grasping dangling limbs) grows thin.
        val hangs = when (p.move) {
            PartMove.WAVE, PartMove.WAG -> chainLen >= max(hipR * 1.4f, 0.20f)
            PartMove.SWAY -> chainLen >= max(hipR * 1.6f, 0.24f) && (!paired || drop > 0.12f)
            null -> chainLen >= max(hipR * 1.6f, 0.24f) && (
                (!paired && (drop >= -0.05f || nCount >= 4)) ||
                    (drop > 0.12f) ||
                    (material == SubjectMaterial.WATER && drop >= -0.05f)
                )
            else -> false
        }
        return if (hangs) LimbEndKind.HANG_THIN else LimbEndKind.NONE
    }

    companion object {
        fun of(
            parts: List<Part>,
            frontX: Float,
            frontZ: Float,
            eyes: List<Eye>,
            lifeTemper: LifeTemper? = null,
            details: List<Detail> = emptyList(),
            material: SubjectMaterial = SubjectMaterial.SOFT,
            declaredLegs: Int? = null,
        ): OrganicContext {
            var cx = 0f; var cy = 0f; var cz = 0f; var wSum = 0f
            var headX = 0f; var headY = -Float.MAX_VALUE; var headZ = 0f
            for (p in parts) when (p) {
                is Ball -> if (!p.cut) {
                    val r = (p.radii.x + p.radii.y + p.radii.z) / 3f
                    val w = r * r * r
                    cx += p.center.x * w; cy += p.center.y * w; cz += p.center.z * w; wSum += w
                    if (p.center.y > headY) { headY = p.center.y; headX = p.center.x; headZ = p.center.z }
                }
                is Limb -> {
                    var i = 0
                    while (i < p.nodes.size) {
                        val r = p.nodes[i + 3]; val w = r * r * r
                        cx += p.nodes[i] * w; cy += p.nodes[i + 1] * w; cz += p.nodes[i + 2] * w; wSum += w
                        i += 4
                    }
                }
                is Box -> {}
            }
            if (wSum > 1e-6f) { cx /= wSum; cy /= wSum; cz /= wSum }
            val box = partBounds(parts) ?: Bounds(-0.5f, 0f, -0.5f, 0.5f, 1f, 0.5f)
            val minX = box.minX; val minY = box.minY; val minZ = box.minZ
            val maxX = box.maxX; val maxY = box.maxY; val maxZ = box.maxZ
            val bodyHeight = (maxY - minY).coerceAtLeast(0.2f)
            val rawFl = sqrt(frontX * frontX + frontZ * frontZ)
            val fx: Float; val fz: Float
            if (rawFl > 1e-4f) {
                fx = frontX / rawFl; fz = frontZ / rawFl
            } else {
                val dx = if (headY > -1e8f) headX - cx else -1f
                val dz = if (headY > -1e8f) headZ - cz else 0f
                val dLen = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-5f)
                fx = dx / dLen; fz = dz / dLen
            }
            // Authoritative body forward comes from BodyFront (handles 0/1/2 heads, angled bodies, and front-facing drawings, IW-99a).
            val bfx = fx
            val bfz = fz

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
                                if (p === bestBall || Face.isSoftMuzzle(p) || Face.isOrnament(p)) continue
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
            // Classify standing legs purely from design signals: move, thickness, ground contact, vertical drop (IW-99a).
            val standingLegs = HashSet<Limb>()
            val legAlongs = ArrayList<Float>()
            var standingLegCount = 0
            for (p in parts) {
                if (p !is Limb) continue
                val nCount = p.nodes.size / 4
                if (nCount < 2) continue
                if (p.move == PartMove.FLAP || p.move == PartMove.WAG || p.move == PartMove.SWAY || p.move == PartMove.WAVE) continue
                var lx0 = Float.MAX_VALUE; var lx1 = -Float.MAX_VALUE
                var ly0 = Float.MAX_VALUE; var ly1 = -Float.MAX_VALUE
                var lz0 = Float.MAX_VALUE; var lz1 = -Float.MAX_VALUE
                var hiR = 0f
                var horizPath = 0f
                for (i in 0 until nCount) {
                    val o = i * 4
                    val x = p.nodes[o]; val y = p.nodes[o + 1]; val z = p.nodes[o + 2]; val r = p.nodes[o + 3]
                    if (r > hiR) hiR = r
                    lx0 = min(lx0, x); lx1 = max(lx1, x)
                    ly0 = min(ly0, y); ly1 = max(ly1, y)
                    lz0 = min(lz0, z); lz1 = max(lz1, z)
                    if (i > 0) {
                        val ddx = x - p.nodes[o - 4]; val ddz = z - p.nodes[o - 2]
                        horizPath += sqrt(ddx * ddx + ddz * ddz)
                    }
                }
                val hSpan = sqrt((lx1 - lx0) * (lx1 - lx0) + (lz1 - lz0) * (lz1 - lz0))
                val vSpan = ly1 - ly0
                val isTrunkLimb = nCount >= 2 && hiR >= 0.28f && !p.mirror && hSpan > vSpan * 0.75f
                if (isTrunkLimb) continue
                val lo = (nCount - 1) * 4
                val firstY = p.nodes[1]; val lastY = p.nodes[lo + 1]; val tipR = p.nodes[lo + 3]
                val dy = firstY - lastY
                val hDisp = sqrt((p.nodes[lo] - p.nodes[0]) * (p.nodes[lo] - p.nodes[0]) + (p.nodes[lo + 2] - p.nodes[2]) * (p.nodes[lo + 2] - p.nodes[2]))
                val touchesGround = lastY <= minY + max(tipR * 1.75f, 0.24f) && lastY <= 0.34f
                val verticalDrop = if (p.move == PartMove.STEP) {
                    dy >= 0.28f && dy >= hDisp * 0.50f && dy >= horizPath * 0.45f
                } else {
                    dy >= 0.30f && dy >= hDisp * 0.62f && dy >= horizPath * 0.52f
                }
                if (touchesGround && verticalDrop) {
                    standingLegs += p
                    val mult = if (p.mirror) 2 else 1
                    standingLegCount += mult
                    val along = (p.nodes[0] - cx) * bfx + ((if (p.mirror) 0f else p.nodes[2]) - cz) * bfz
                    legAlongs += along
                }
            }
            val effectiveLegCount = max(declaredLegs ?: 0, standingLegCount)
            legAlongs.sort()
            var legRowCount = 0
            var lastRow = Float.NaN
            for (a in legAlongs) {
                if (lastRow.isNaN() || abs(a - lastRow) > 0.22f) {
                    legRowCount++; lastRow = a
                }
            }
            val minLegAlong = legAlongs.firstOrNull() ?: 0f
            val maxLegAlong = legAlongs.lastOrNull() ?: 0f
            val legSpanAlong = maxLegAlong - minLegAlong
            val legMidAlong = (minLegAlong + maxLegAlong) * 0.5f
            val hasFrontAndHindRows = !isUpright && legRowCount >= 2 && legSpanAlong >= 0.35f

            // Horizontal trunk profile between standing leg rows (shared by Limb-built and Ball-built trunks, IW-99a).
            val trunkProfile = if (!isUpright && standingLegCount >= 2) {
                var tMinA = Float.MAX_VALUE; var tMaxA = -Float.MAX_VALUE
                var tYSum = 0f; var tRSum = 0f; var tW = 0f
                val sx = -bfz; val sz = bfx
                for (p in parts) {
                    if (p.mirror || p === faceTarget) continue
                    when (p) {
                        is Ball -> if (!p.cut) {
                            val avgR = (p.radii.x + p.radii.y + p.radii.z) / 3f
                            val lat = abs((p.center.x - cx) * sx + (p.center.z - cz) * sz)
                            if (avgR >= 0.24f && lat <= avgR * 0.7f) {
                                val a = (p.center.x - cx) * bfx + (p.center.z - cz) * bfz
                                val alongR = abs(bfx) * p.radii.x + abs(bfz) * p.radii.z
                                tMinA = min(tMinA, a - alongR * 0.65f); tMaxA = max(tMaxA, a + alongR * 0.65f)
                                val w = avgR * avgR
                                tYSum += p.center.y * w; tRSum += avgR * w; tW += w
                            }
                        }
                        is Limb -> if (p !in standingLegs && p.move == null && p.nodes.size >= 8) {
                            var hiR = 0f
                            for (i in 3 until p.nodes.size step 4) hiR = max(hiR, p.nodes[i])
                            if (hiR >= 0.26f) {
                                for (i in 0 until p.nodes.size step 4) {
                                    val r = p.nodes[i + 3]
                                    if (r < 0.20f) continue
                                    val a = (p.nodes[i] - cx) * bfx + (p.nodes[i + 2] - cz) * bfz
                                    tMinA = min(tMinA, a); tMaxA = max(tMaxA, a)
                                    val w = r * r
                                    tYSum += p.nodes[i + 1] * w; tRSum += r * w; tW += w
                                }
                            }
                        }
                        is Box -> Unit
                    }
                }
                if (tW > 1e-4f && tMaxA - tMinA >= 0.45f) {
                    TrunkProfile(
                        frontX = cx + bfx * tMaxA,
                        frontZ = cz + bfz * tMaxA,
                        fwdX = bfx, fwdZ = bfz,
                        span = (tMaxA - tMinA).coerceAtLeast(0.45f),
                        trunkY = tYSum / tW,
                        trunkR = (tRSum / tW).coerceAtLeast(0.22f),
                        hasHindRow = hasFrontAndHindRows,
                    )
                } else null
            } else null

            // Collect cranial head balls (including secondary heads on multi-headed creatures) without flagging single-ball carapaces.
            val cranialBalls = HashSet<Ball>()
            if (faceTarget != null) cranialBalls += faceTarget
            val solidBodyCount = parts.count {
                (it is Ball && !it.cut) || (it is Limb && it.nodes.size >= 8 && !it.mirror && it !in standingLegs)
            }
            if (solidBodyCount >= 2 && flatEyes.isNotEmpty()) {
                for (p in parts) {
                    if (p !is Ball || p.cut || p.mirror || p in cranialBalls) continue
                    val maxR = max(p.radii.x, max(p.radii.y, p.radii.z))
                    if (p.radii.y < maxR * 0.50f || maxR > bodyHeight * 0.42f) continue
                    val nearEye = flatEyes.any { e ->
                        val ex = (e[0] - p.center.x) / p.radii.x.coerceAtLeast(1e-3f)
                        val ey = (e[1] - p.center.y) / p.radii.y.coerceAtLeast(1e-3f)
                        val ez = (e[2] - p.center.z) / p.radii.z.coerceAtLeast(1e-3f)
                        sqrt(ex * ex + ey * ey + ez * ez) <= 1.40f
                    }
                    if (nearEye) cranialBalls += p
                }
            }

            // Build a lightweight continuous dorsal "line of the back" spline across aligned trunk/waist/neck parts (IW-86).
            val backSpine = buildBackSpine(parts, cx, cy, cz, fx, fz, bfx, bfz, isUpright, faceTarget, trunkProfile)
            return OrganicContext(
                fx, fz, bfx, bfz, cx, cy, cz, bodyHeight, isUpright, parts, faceTarget, faceRelief,
                mouthCurveCut, beakTipCuts, backSpine,
                material = material,
                groundFloorY = minY,
                effectiveLegCount = effectiveLegCount,
                legRowCount = legRowCount,
                legMidAlong = legMidAlong,
                hasFrontAndHindRows = hasFrontAndHindRows,
                standingLegs = standingLegs,
                trunkProfile = trunkProfile,
                details = details,
                flatEyes = flatEyes,
                cranialBalls = cranialBalls,
                frontFaceLimb = BodyFront.frontFaceLimb(parts, eyes),
            )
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
            trunkProfile: TrunkProfile?,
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
                val waveY = if (!isUpright && trunkProfile != null && trunkProfile.hasHindRow) {
                    val sHead = trunkProfile.sHeadAt(kept[i].x, kept[i].z)
                    trunkProfile.dorsalWave(sHead) * trunkProfile.trunkR * 0.55f
                } else 0f
                raw[i * 4] = kept[i].x
                raw[i * 4 + 1] = kept[i].y + waveY
                raw[i * 4 + 2] = kept[i].z
                raw[i * 4 + 3] = kept[i].r.coerceIn(0.08f, 0.42f)
            }
            return if (kept.size >= 3) Curve.resampleLimb(raw, null, isLeg = false, organic = true) else raw
        }
    }
}
