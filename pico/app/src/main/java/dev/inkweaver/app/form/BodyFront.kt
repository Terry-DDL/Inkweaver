package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Horizontal frame mapping a drawing's true front angle (`atan2(z, x)`) onto canonical `+x`,
 * and back again. Lets rigging, bending, and posture math stay in one canonical frame for any facing angle (IW-56).
 */
class BodyFrame(val frontAngle: Float) {
    private val c = cos(frontAngle)
    private val s = sin(frontAngle)

    /** Rotates a horizontal design-space vector into canonical `+x`-front space. */
    fun toCanonX(x: Float, z: Float): Float = x * c + z * s
    fun toCanonZ(x: Float, z: Float): Float = -x * s + z * c

    /** Rotates a horizontal canonical `+x`-front vector back into design space. */
    fun toDesignX(cx: Float, cz: Float): Float = cx * c - cz * s
    fun toDesignZ(cx: Float, cz: Float): Float = cx * s + cz * c

    /** Converts packed `(x, y, z, ...)` positions in place from design space to canonical space. */
    fun toCanonInPlace(pos: FloatArray) {
        if (s == 0f && c == 1f) return
        var i = 0
        while (i + 2 < pos.size) {
            val x = pos[i]; val z = pos[i + 2]
            pos[i] = x * c + z * s
            pos[i + 2] = -x * s + z * c
            i += 3
        }
    }

    /** Converts packed `(x, y, z, ...)` positions in place from canonical space back to design space. */
    fun toDesignInPlace(pos: FloatArray) {
        if (s == 0f && c == 1f) return
        var i = 0
        while (i + 2 < pos.size) {
            val cx = pos[i]; val cz = pos[i + 2]
            pos[i] = cx * c - cz * s
            pos[i + 2] = cx * s + cz * c
            i += 3
        }
    }

    companion object {
        val IDENTITY = BodyFrame(0f)
    }
}

/** Finds which horizontal angle `atan2(z, x)` a drawing faces (IW-56). */
object BodyFront {
    /** True when the design carries eye details. */
    fun hasEyes(design: FormDesign?): Boolean = design?.details?.any { it is Eye } == true

    /**
     * Returns the **body**'s front angle in radians (`atan2(z, x)`), separate from [faceAngle]:
     * - If the body has a clear horizontal long axis (`aspect >= 1.25`) AND the eyes (if any) sit clearly toward one
     *   end of that axis rather than centered perpendicular to it, the body walks along its long axis head-end first
     *   (e.g. a side-drawn cat whose face turns toward the viewer still has body front `-x` = `180°`).
     * - Otherwise (no long axis, or eyes sit in the middle facing across the wide axis, like a crab), [faceAngle] decides.
     */
    fun angle(design: FormDesign): Float {
        if (drawnFront(design)) return VIEWER
        val (cx, cz, axX, axZ, aspect, halfLong) = bodyAxis(design)
        val face = faceAngle(design, cx, cz)
        val eyes = design.details.filterIsInstance<Eye>()
        if (aspect >= 1.25f && halfLong > 0.15f) {
            if (eyes.isNotEmpty()) {
                val (ex, ez) = eyeCentre(eyes, cx, cz)
                val along = ex * axX + ez * axZ
                // Eyes clearly toward one end of the long axis -> long axis wins over resting face turn.
                if (kotlin.math.abs(along) > halfLong * 0.28f) {
                    val dir = if (along >= 0f) 1f else -1f
                    return snapCardinal(atan2(axZ * dir, axX * dir))
                }
            } else {
                // No eyes: pick the farthest end of the longest non-leg, non-flap limb chain.
                var bestLen = 0f
                var bx = axX; var bz = axZ
                for (p in design.parts) {
                    if (p !is Limb || p.mirror || p.move == PartMove.STEP || p.move == PartMove.FLAP) continue
                    val count = p.nodes.size / 4
                    if (count < 2) continue
                    val x0 = p.nodes[0]; val z0 = p.nodes[2]
                    val x1 = p.nodes[(count - 1) * 4]; val z1 = p.nodes[(count - 1) * 4 + 2]
                    val span = hypot(x1 - x0, z1 - z0)
                    if (span > bestLen) {
                        bestLen = span
                        val d0 = hypot(x0 - cx, z0 - cz)
                        val d1 = hypot(x1 - cx, z1 - cz)
                        if (d0 >= d1) { bx = x0 - cx; bz = z0 - cz } else { bx = x1 - cx; bz = z1 - cz }
                    }
                }
                val along = bx * axX + bz * axZ
                val dir = if (along >= 0f) 1f else -1f
                return snapCardinal(atan2(axZ * dir, axX * dir))
            }
        }
        return face ?: snapCardinal(atan2(axZ, axX))
    }

    /** A front drawn across the picture plane faces +z, while a profile keeps its body heading. */
    internal fun drawnFront(design: FormDesign): Boolean {
        if (design.life?.front == true || frontEyePair(design)) return true
        if (design.kind != DesignKind.OBJECT || hasEyes(design)) return false
        return planarSolid(design) || incisedFace(design)
    }

    private val VIEWER = (PI / 2).toFloat()

    private fun viewerEyes(eyes: List<Eye>): List<Eye>? {
        if (eyes.size != 2 || eyes.any { it.mirror || it.look.z <= abs(it.look.x) }) return null
        val (a, b) = eyes.map { it.center }
        val wide = abs(a.x - b.x)
        return eyes.takeIf { wide > 2f * maxOf(abs(a.z - b.z), abs(a.y - b.y)) }
    }

    private fun frontEyePair(design: FormDesign): Boolean {
        val eyes = viewerEyes(design.details.filterIsInstance<Eye>()) ?: return false
        val (a, b) = eyes.map { it.center }
        // Both eyes must belong to the same broad surface, even if that surface sits at one end of a long body.
        return design.parts.any { part ->
            if (part.mirror) return@any false
            val (centre, half) = when (part) {
                is Ball -> if (part.cut) return@any false else part.center to part.radii
                is Box -> part.center to boxHalf(part)
                is Limb -> return@any supportsFrontEyes(part, eyes)
            }
            half.x >= 1.5f * half.z && listOf(a, b).all {
                abs(it.x - centre.x) <= half.x && abs(it.y - centre.y) <= half.y &&
                    it.z >= centre.z && it.z <= centre.z + 1.5f * half.z
            }
        }
    }

    internal fun frontFaceLimb(parts: List<Part>, eyes: List<Eye>): Limb? {
        val pair = viewerEyes(eyes) ?: return null
        return parts.filterIsInstance<Limb>().firstOrNull { !it.mirror && supportsFrontEyes(it, pair) }
    }

    /** Keep an authored socket opening and leave clay behind the drawn eye to seat it. */
    internal fun keepFrontSockets(design: FormDesign): FormDesign {
        val eyes = design.details.filterIsInstance<Eye>()
        if (frontFaceLimb(design.parts, eyes) == null) return design
        val parts = design.parts.map { p ->
            if (p !is Ball || !p.cut || p.mirror) return@map p
            val eye = eyes.singleOrNull {
                hypot(p.center.x - it.center.x, p.center.y - it.center.y) <= it.radius * 0.5f &&
                    Anatomy.distance(p, it.center) < 0f
            } ?: return@map p
            val back = eye.center.z - eye.radius * 0.25f
            val front = p.center.z + p.radii.z
            if (back <= p.center.z - p.radii.z) return@map p
            Ball(P3(p.center.x, p.center.y, (front + back) * 0.5f), P3(p.radii.x, p.radii.y, (front - back) * 0.5f),
                true, p.blend, p.mirror).also { it.tag = p.tag }
        }
        if (parts.indices.all { parts[it] === design.parts[it] }) return design
        return with(design) {
            FormDesign(name, story, kind, viewDistance, skin, parts, details, world, nature, life, declaredLegs,
                others, atX, atZ, drawnLines)
        }
    }

    /** An upright clay chain can carry a frontal face across its cross-section as well. */
    private fun supportsFrontEyes(part: Limb, eyes: List<Eye>): Boolean {
        if (part.move == PartMove.STEP || part.move == PartMove.FLAP) return false
        val n = part.nodes
        val level = (eyes[0].center.y + eyes[1].center.y) * 0.5f
        return (4 until n.size step 4).any { i ->
            val j = i - 4
            val dy = n[i + 1] - n[j + 1]
            val dx = n[i] - n[j]
            val dz = n[i + 2] - n[j + 2]
            if (abs(dy) <= hypot(dx, dz)) return@any false
            val t = (level - n[j + 1]) / dy
            if (t !in 0f..1f) return@any false
            val x = n[j] + t * dx
            val z = n[j + 2] + t * dz
            val r = n[j + 3] + t * (n[i + 3] - n[j + 3])
            (eyes[0].center.x - x) * (eyes[1].center.x - x) < 0f && eyes.all {
                val depth = it.center.z - z
                depth >= 0.5f * r && hypot(it.center.x - x, depth) <= r + it.radius
            }
        }
    }

    private fun boxHalf(part: Box): P3 {
        val yaw = part.yaw * PI.toFloat() / 180f
        val c = abs(cos(yaw))
        val s = abs(sin(yaw))
        return P3(c * part.half.x + s * part.half.z + abs(part.shiftX), part.half.y,
            s * part.half.x + c * part.half.z + abs(part.shiftZ))
    }

    private fun planarSolid(design: FormDesign): Boolean {
        val lo = FloatArray(3) { Float.POSITIVE_INFINITY }
        val hi = FloatArray(3) { Float.NEGATIVE_INFINITY }
        fun take(axis: Int, centre: Float, radius: Float) {
            lo[axis] = minOf(lo[axis], centre - radius)
            hi[axis] = maxOf(hi[axis], centre + radius)
        }
        for (part in design.parts) {
            if (part.mirror) return false
            when (part) {
                is Limb -> for (i in part.nodes.indices step 4) for (axis in 0..2) {
                    take(axis, part.nodes[i + axis], part.nodes[i + 3])
                }
                is Ball -> if (!part.cut) {
                    take(0, part.center.x, part.radii.x)
                    take(1, part.center.y, part.radii.y)
                    take(2, part.center.z, part.radii.z)
                }
                is Box -> {
                    val half = boxHalf(part)
                    take(0, part.center.x, half.x)
                    take(1, part.center.y, half.y)
                    take(2, part.center.z, half.z)
                }
            }
        }
        val width = hi[0] - lo[0]
        val height = hi[1] - lo[1]
        return width > 0f && height > 0f && hi[2] - lo[2] <= 0.15f * minOf(width, height)
    }

    private fun incisedFace(design: FormDesign): Boolean {
        val marks = design.details.filterIsInstance<Line>().filter { !it.mirror && it.points.size >= 3 }
        // A recessed mouth below two marks at eye level can describe a face without Eye details.
        return design.parts.filterIsInstance<Ball>().any { mouth ->
            if (!mouth.cut || mouth.mirror || mouth.center.z <= 0f || mouth.radii.x <= mouth.radii.y) return@any false
            val c = mouth.center
            val above = marks.map { it.points[it.points.size / 2] }.filter {
                it.y > c.y + mouth.radii.y && it.y - c.y <= 2f * mouth.radii.x &&
                    abs(it.z - c.z) <= mouth.radii.z
            }
            above.any { left ->
                left.x < c.x && above.any { right ->
                    right.x > c.x && abs(left.y - right.y) <= mouth.radii.y &&
                        right.x - left.x in mouth.radii.x..(3f * mouth.radii.x)
                }
            }
        }
    }

    /** True when the trunk is clearly longer along [front] than it is wide (IW-59). */
    fun long(design: FormDesign, front: Float, times: Float = LONG_ASPECT): Boolean {
        val c = cos(front); val s = sin(front)
        var a0 = Float.MAX_VALUE; var a1 = -Float.MAX_VALUE; var w0 = Float.MAX_VALUE; var w1 = -Float.MAX_VALUE
        fun take(x: Float, z: Float, rx: Float, rz: Float) {
            val along = x * c + z * s; val across = -x * s + z * c
            val ra = hypot(rx * c, rz * s); val rw = hypot(rx * s, rz * c)
            a0 = minOf(a0, along - ra); a1 = maxOf(a1, along + ra)
            w0 = minOf(w0, across - rw); w1 = maxOf(w1, across + rw)
        }
        for (p in design.parts) for (side in if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)) when (p) {
            is Limb -> if (p.move != PartMove.STEP && p.move != PartMove.FLAP) for (i in p.nodes.indices step 4) {
                take(p.nodes[i], p.nodes[i + 2] * side, p.nodes[i + 3], p.nodes[i + 3])
            }
            is Ball -> if (!p.cut) take(p.center.x, p.center.z * side, p.radii.x, p.radii.z)
            is Box -> take(p.center.x, p.center.z * side, p.half.x, p.half.z)
        }
        return a1 > a0 && a1 - a0 >= times * (w1 - w0)
    }

    private const val LONG_ASPECT = 1.4f

    /** Returns where the face/eyes point horizontally (`atan2(z, x)`), or null when the design has no eyes. */
    /** Where the eyes are on the ground plan, as seen from [cx], [cz]. A mirrored pair lies on the midline. */
    private fun eyeCentre(eyes: List<Eye>, cx: Float, cz: Float): Pair<Float, Float> {
        var x = 0f; var z = 0f
        for (e in eyes) {
            x += e.center.x - cx
            z += if (e.mirror) 0f else (e.center.z - cz)
        }
        return x / eyes.size to z / eyes.size
    }

    fun faceAngle(design: FormDesign): Float? {
        if (frontEyePair(design)) return VIEWER
        val (cx, cz) = bodyAxis(design)
        return faceAngle(design, cx, cz)
    }

    private fun faceAngle(design: FormDesign, cx: Float, cz: Float): Float? {
        val eyes = design.details.filterIsInstance<Eye>()
        if (eyes.isEmpty()) return null
        val (posX, posZ) = eyeCentre(eyes, cx, cz)
        var dirX = 0f; var dirZ = 0f
        var n = 0
        for (e in eyes) {
            dirX += e.look.x
            dirZ += if (e.mirror) 0f else e.look.z
            n++
        }
        dirX /= n; dirZ /= n
        val posLen = hypot(posX, posZ)
        val dirLen = hypot(dirX, dirZ)
        if (posLen > 0.08f && dirLen > 0.08f) {
            val px = posX / posLen; val pz = posZ / posLen
            val dx = dirX / dirLen; val dz = dirZ / dirLen
            val bx = if (px * dx + pz * dz > -0.2f) px * 0.65f + dx * 0.35f else px
            val bz = if (px * dx + pz * dz > -0.2f) pz * 0.65f + dz * 0.35f else pz
            return snapCardinal(atan2(bz, bx))
        }
        if (posLen > 0.08f) return snapCardinal(atan2(posZ, posX))
        if (dirLen > 0.08f) return snapCardinal(atan2(dirZ, dirX))
        return null
    }

    private data class AxisInfo(val cx: Float, val cz: Float, val axX: Float, val axZ: Float, val aspect: Float, val halfLong: Float)

    /** Horizontal body centre and principal axis from trunk parts (excluding STEP/FLAP limbs and cuts). */
    private fun bodyAxis(design: FormDesign): AxisInfo {
        var sumX = 0f; var sumZ = 0f; var volSum = 0f
        val pts = ArrayList<Float>() // x, z, weight
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        fun addPt(x: Float, z: Float, w: Float) {
            sumX += x * w; sumZ += z * w; volSum += w
            pts += x; pts += z; pts += w
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        for (p in design.parts) {
            val mSides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
            when (p) {
                is Limb -> {
                    if (p.move == PartMove.STEP || p.move == PartMove.FLAP) continue
                    for (ms in mSides) for (i in p.nodes.indices step 4) {
                        val r = p.nodes[i + 3]
                        addPt(p.nodes[i], p.nodes[i + 2] * ms, (r * r).coerceAtLeast(1e-4f))
                    }
                }
                is Ball -> if (!p.cut) for (ms in mSides) {
                    val w = (p.radii.x * p.radii.y * p.radii.z).coerceAtLeast(1e-4f)
                    addPt(p.center.x, p.center.z * ms, w)
                    addPt(p.center.x + p.radii.x, p.center.z * ms, w * 0.25f)
                    addPt(p.center.x - p.radii.x, p.center.z * ms, w * 0.25f)
                    addPt(p.center.x, (p.center.z + p.radii.z) * ms, w * 0.25f)
                    addPt(p.center.x, (p.center.z - p.radii.z) * ms, w * 0.25f)
                }
                is Box -> for (ms in mSides) {
                    val w = (p.half.x * p.half.y * p.half.z).coerceAtLeast(1e-4f)
                    addPt(p.center.x, p.center.z * ms, w)
                }
            }
        }
        if (volSum <= 1e-5f) return AxisInfo(0f, 0f, 1f, 0f, 1f, 0f)
        val cx = sumX / volSum; val cz = sumZ / volSum
        var cxx = 0f; var cxz = 0f; var czz = 0f
        var i = 0
        while (i + 2 < pts.size) {
            val dx = pts[i] - cx; val dz = pts[i + 1] - cz; val w = pts[i + 2]
            cxx += dx * dx * w; cxz += dx * dz * w; czz += dz * dz * w
            i += 3
        }
        // 2x2 symmetric covariance principal axis & eigenvalues.
        val tr = cxx + czz
        val diff = cxx - czz
        val disc = kotlin.math.sqrt(diff * diff + 4f * cxz * cxz)
        val l1 = 0.5f * (tr + disc)
        val l2 = (0.5f * (tr - disc)).coerceAtLeast(1e-6f)
        val aspect = kotlin.math.sqrt((l1 / l2).coerceAtLeast(1f))
        var axX = if (kotlin.math.abs(cxz) > 1e-6f) l1 - czz else if (cxx >= czz) 1f else 0f
        var axZ = if (kotlin.math.abs(cxz) > 1e-6f) cxz else if (cxx >= czz) 0f else 1f
        val al = hypot(axX, axZ).coerceAtLeast(1e-6f)
        axX /= al; axZ /= al
        var halfLong = 0f
        i = 0
        while (i + 2 < pts.size) {
            val proj = kotlin.math.abs((pts[i] - cx) * axX + (pts[i + 1] - cz) * axZ)
            if (proj > halfLong) halfLong = proj
            i += 3
        }
        return AxisInfo(cx, cz, axX, axZ, aspect, halfLong)
    }

    /** Snaps angles within ~12 degrees of +x, -x, +z, -z so side-view drawings stay exact. */
    private fun snapCardinal(a: Float): Float {
        val tol = 0.21f
        val halfPi = (Math.PI * 0.5).toFloat()
        val pi = Math.PI.toFloat()
        return when {
            kotlin.math.abs(a) < tol -> 0f
            kotlin.math.abs(a - halfPi) < tol -> halfPi
            kotlin.math.abs(a + halfPi) < tol -> -halfPi
            kotlin.math.abs(a - pi) < tol || kotlin.math.abs(a + pi) < tol -> pi
            else -> a
        }
    }
}
