package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Vertex ranges and local orthonormal frame of one built eye inside a [DetailGroup] mesh (IW-65). */
class EyePart(
    val center: P3,
    val look: P3,
    val right: P3,
    val up: P3,
    val radius: Float,
    /** First and last (inclusive) vertices of eyeball rings + catchlight (excluding poles). */
    val frontPoleVertex: Int,
    val backPoleVertex: Int,
    val ballRange: IntRange,
    val upperLidRange: IntRange,
    val lowerLidRange: IntRange,
)

/**
 * All details of one colour merged into one mesh. Eyes are kept apart from other pieces of the same
 * colour because they need a glossy material; their iris, pupil, highlight and lids are in the vertex colours.
 */
class DetailGroup(
    val color: Int,
    val eyes: Boolean,
    val mesh: FormMesh,
    val skinned: Boolean = false,
    val eyeParts: List<EyePart> = emptyList(),
)

/** Builds the crisp separate pieces of a design. */
object DetailBuilder {
    /** Mesh density. Later entries are used when a design exceeds its triangle budget. */
    private class Quality(
        val bladeSteps: Int, val tubeSides: Int, val tubeStepsPerPoint: Int, val curlSteps: Int,
        val ballRings: Int, val ballSides: Int, val coneSides: Int, val eyeAngles: FloatArray, val eyeSides: Int,
        val webRings: Int, val webCols: Int,
    )

    private val QUALITIES = listOf(
        Quality(12, 7, 10, 44, 16, 22, 10, floatArrayOf(6f, 12f, 18f, 24f, 30f, 36f, 43f, 51f, 60f, 74f, 98f, 128f, 156f), 22, 6, 6),
        Quality(8, 6, 7, 32, 10, 14, 8, floatArrayOf(10f, 18f, 27f, 36f, 48f, 64f, 95f, 135f), 14, 4, 5),
        Quality(5, 5, 4, 22, 7, 10, 6, floatArrayOf(14f, 24f, 36f, 56f, 96f, 140f), 10, 3, 4),
    )

    fun build(
        details: List<Detail>,
        sculpture: Sculpture?,
        limits: FormLimits = FormLimits(),
        cancel: CancelCheck = CancelCheck.NEVER,
        skinTint: Int = 0x7a4a30,
        temper: Temper = Temper.CALM,
        frontX: Float = 0f,
        frontZ: Float = 0f,
        isCreature: Boolean = true,
    ): List<DetailGroup> {
        val filtered = if (sculpture != null) filterOrnament(details, sculpture) else details
        val quality = QUALITIES.firstOrNull { q -> filtered.sumOf { cost(it, q) } <= limits.detailTriangles } ?: QUALITIES.last()
        val kept = fit(filtered, quality, limits.detailTriangles)
        val webbedFans = kept.filterIsInstance<Fan>().filter { it.web > 0.001f && it.tips.size >= 2 }
        val closedLoops = kept.filterIsInstance<Line>().filter { line ->
            line.points.size >= 4 && distP3(line.points.first(), line.points.last()) < 0.04f
        }
        val groups = LinkedHashMap<Pair<Int, Boolean>, MeshBuffer>()
        val eyePartsByKey = HashMap<Pair<Int, Boolean>, ArrayList<EyePart>>()
        var webBuffer: MeshBuffer? = null
        for (d in kept) {
            cancel.check()
            val key = d.color to (d is Eye)
            val out = groups.getOrPut(key) { MeshBuffer() }
            out.color(d.color)
            for (side in if (d.mirror) MIRRORED else SINGLE) {
                // The second copy is an exact reflection, so mirrored pieces always match.
                val v = out.vertexCount
                val t = out.indices.size
                val part = emit(out, d, quality, sculpture, side, skinTint, temper, frontX, frontZ, isCreature, webbedFans, closedLoops)
                if (side < 0) out.reflectZ(v, t)
                if (part != null) {
                    val recorded = if (side < 0) reflectEyePartZ(part) else part
                    eyePartsByKey.getOrPut(key) { ArrayList() }.add(recorded)
                }
            }
            if (d is Fan && d.web > 0.001f && d.tips.size >= 2) {
                val wb = webBuffer ?: MeshBuffer().also { webBuffer = it }
                wb.color(d.color)
                for (side in if (d.mirror) MIRRORED else SINGLE) {
                    val v = wb.vertexCount
                    val t = wb.indices.size
                    Web.emit(wb, d, isRadialFan(d.root, d.tips), quality.webRings, quality.webCols)
                    if (side < 0) wb.reflectZ(v, t)
                }
            }
        }
        val result = groups.mapNotNull { (key, buffer) ->
            buffer.build(dropDegenerate = true)?.let {
                DetailGroup(key.first, key.second, it, eyeParts = eyePartsByKey[key].orEmpty())
            }
        }
        val webGroup = webBuffer?.build(dropDegenerate = true)?.let { DetailGroup(0xFFFFFF, eyes = false, it, skinned = true) }
        return if (webGroup != null) result + webGroup else result
    }

    private fun reflectEyePartZ(p: EyePart): EyePart {
        val look = unit(P3(p.look.x, p.look.y, -p.look.z))
        val up = unit(P3(p.up.x, p.up.y, -p.up.z))
        val right = unit(cross(up, look))
        return EyePart(
            center = P3(p.center.x, p.center.y, -p.center.z),
            look = look,
            right = right,
            up = unit(cross(look, right)),
            radius = p.radius,
            frontPoleVertex = p.frontPoleVertex,
            backPoleVertex = p.backPoleVertex,
            ballRange = p.ballRange,
            upperLidRange = p.upperLidRange,
            lowerLidRange = p.lowerLidRange,
        )
    }

    /** Drops the smallest pieces until the rest fit. Eyes go last, because a face needs them most. */
    private fun fit(details: List<Detail>, q: Quality, budget: Int): List<Detail> {
        var total = details.sumOf { cost(it, q) }
        if (total <= budget) return details
        val drop = HashSet<Int>()
        for (i in details.indices.sortedWith(compareBy({ details[it] is Eye }, { size(details[it]) }))) {
            if (total <= budget) break
            total -= cost(details[i], q)
            drop.add(i)
        }
        return details.filterIndexed { i, _ -> i !in drop }
    }

    /** Upper bound on triangles, including the mirrored copy. */
    private fun cost(d: Detail, q: Quality): Int = (if (d.mirror) 2 else 1) * when (d) {
        is Eye -> {
            val lidU = max(6, q.eyeSides / 2)
            val upperTris = 2 * (2 * lidU * 3 + 2 * lidU + 6)
            val lowerTris = 2 * (2 * lidU * 2 + 2 * lidU + 4)
            2 * q.eyeSides * q.eyeAngles.size + 104 + upperTris + lowerTris
        }
        is Spike -> 2 * q.coneSides
        is Line -> Curve.tubeTriangles(lineSteps(d, q), q.tubeSides)
        is Fan -> {
            val bladeTris = d.tips.size * (8 * q.bladeSteps - 4)
            if (d.web > 0.001f && d.tips.size >= 2) {
                val sectors = if (isRadialFan(d.root, d.tips)) d.tips.size else d.tips.size - 1
                bladeTris + sectors * (2 * q.webCols * (2 * q.webRings + 1))
            } else bladeTris
        }
        is Curl -> Curve.tubeTriangles(q.curlSteps, q.tubeSides)
        is Orb -> 2 * q.ballSides * (q.ballRings - 1)
    }

    private fun lineSteps(d: Line, q: Quality) = min(70, d.points.size * q.tubeStepsPerPoint)

    private fun size(d: Detail): Float = when (d) {
        is Eye -> d.radius * 2
        is Orb -> d.radius * 2
        is Curl -> d.radius * 2
        is Spike -> extent(listOf(d.base, d.tip)) + d.radius
        is Line -> extent(d.points) + d.radius
        is Fan -> extent(d.tips + d.root) + d.width
    }

    private fun extent(p: List<P3>): Float {
        val x = p.maxOf { it.x } - p.minOf { it.x }
        val y = p.maxOf { it.y } - p.minOf { it.y }
        val z = p.maxOf { it.z } - p.minOf { it.z }
        return sqrt(x * x + y * y + z * z)
    }

    private fun emit(
        out: MeshBuffer, d: Detail, q: Quality, sculpture: Sculpture?, side: Float,
        skinTint: Int, temper: Temper, frontX: Float, frontZ: Float,
        isCreature: Boolean, webbedFans: List<Fan>, closedLoops: List<Line>,
    ): EyePart? {
        when (d) {
            is Eye -> {
                val c = if (sculpture == null) d.center else settle(d, sculpture, side)
                return eye(out, d, c, q, skinTint, temper, frontX, frontZ * side)
            }
            is Orb -> {
                val angles = FloatArray(q.ballRings - 1) { 180f * (it + 1) / q.ballRings }
                ball(out, d.center, d.radius, Y, angles, q.ballSides) {}
            }
            is Spike -> spike(out, d, q.coneSides)
            is Line -> emitLine(out, d, q, sculpture, side, isCreature, webbedFans, closedLoops)
            is Curl -> curl(out, d, q, sculpture, side)
            is Fan -> {
                val radial = isRadialFan(d.root, d.tips)
                val webbed = d.web > 0.001f && d.tips.size >= 2
                val ribW = if (webbed) max(0.032f, d.width * 0.24f) else d.width
                val domeAxis = if (radial && webbed) Web.radialArchAxis(d.root, d.tips) else null
                val ordered = if (radial && webbed) Web.sortRadialTips(d.root, d.tips) else d.tips
                ordered.forEachIndexed { i, tip ->
                    blade(out, d.root, tip, ribW, i % 2 == 1, q.bladeSteps, radial, domeAxis)
                }
            }
        }
        return null
    }

    /**
     * Builds a smooth, even-thickness [Line] where appropriate (closed loops, 2-point spokes/ribs/struts,
     * object/abstract thin lines, and lines anchored at both ends), arches ribs that match a webbed [Fan],
     * and snaps near-miss structural ends onto their rim, sculpture or canopy so no thin end floats (IW-72).
     */
    private fun emitLine(
        out: MeshBuffer,
        d: Line,
        q: Quality,
        sculpture: Sculpture?,
        side: Float,
        isCreature: Boolean,
        webbedFans: List<Fan>,
        closedLoops: List<Line>,
    ) {
        val control = FloatArray(d.points.size * 3) { d.points[it / 3].axis(it % 3) }
        val steps = lineSteps(d, q)
        if (Curve.isClosed(control)) {
            Curve.sampleClosed(control, steps)?.let { path ->
                Curve.tubeClosed(out, path, q.tubeSides) { d.radius }
            }
            return
        }

        // Two-point structural lines (ribs, spokes, struts): match webbed fan arch or anchor near-miss ends.
        if (d.points.size == 2) {
            var a = d.points[0]
            var b = d.points[1]
            // 1. If endpoints match a webbed Fan's root and one of its tips, follow that fan's exact arched rib curve.
            for (fan in webbedFans) {
                val radial = isRadialFan(fan.root, fan.tips)
                val domeAxis = if (radial) Web.radialArchAxis(fan.root, fan.tips) else null
                val matchedTip: P3? = when {
                    distP3(a, fan.root) < 0.16f -> fan.tips.minByOrNull { distP3(b, it) }?.takeIf { distP3(b, it) < 0.16f }
                    distP3(b, fan.root) < 0.16f -> fan.tips.minByOrNull { distP3(a, it) }?.takeIf { distP3(a, it) < 0.16f }
                    else -> null
                }
                if (matchedTip != null) {
                    val vec = P3(matchedTip.x - fan.root.x, matchedTip.y - fan.root.y, matchedTip.z - fan.root.z)
                    val len = max(sqrt(vec.x * vec.x + vec.y * vec.y + vec.z * vec.z), 1e-4f)
                    val archDir = Web.ribArchVector(vec, len, radial, domeAxis)
                    val path = FloatArray((steps + 1) * 3)
                    for (i in 0..steps) {
                        val u = i.toFloat() / steps
                        val arch = sin(u * PI).toFloat() * len * 0.13f
                        path[i * 3] = fan.root.x + vec.x * u + archDir.x * arch
                        path[i * 3 + 1] = fan.root.y + vec.y * u + archDir.y * arch
                        path[i * 3 + 2] = fan.root.z + vec.z * u + archDir.z * arch
                    }
                    Curve.tube(out, path, q.tubeSides) { d.radius }
                    return
                }
            }
            // 2. For structural non-creature lines (spokes, struts, bars), anchor ends cleanly and keep even thickness;
            //    creature 2-point whiskers/hairs keep their natural taper without shifting roots across bend seams.
            val dir = unit(P3(b.x - a.x, b.y - a.y, b.z - a.z))
            if (!isCreature) {
                a = anchorLineEnd(a, P3(-dir.x, -dir.y, -dir.z), d, sculpture, side, closedLoops, webbedFans)
                b = anchorLineEnd(b, dir, d, sculpture, side, closedLoops, webbedFans)
                val adj = floatArrayOf(a.x, a.y, a.z, b.x, b.y, b.z)
                Curve.sample(adj, steps)?.let { path ->
                    Curve.tube(out, path, q.tubeSides) { d.radius }
                }
                return
            }
            val adj = floatArrayOf(a.x, a.y, a.z, b.x, b.y, b.z)
            Curve.sample(adj, steps)?.let { path ->
                Curve.tube(out, path, q.tubeSides) { u -> d.radius * (1 - 0.72f * u) }
            }
            return
        }

        // Multi-point open curve: keep even thickness for non-creatures (kite string, kite tail, pedals, cords)
        // and for creature lines anchored at both ends (brows, smiles, collars, straps).
        // Fasten hanging creature strands cleanly into the body/bell above when their root sits just inside a carved hollow.
        val field = sculpture?.field
        val pts = d.points.toMutableList()
        if (isCreature && field != null && pts.size >= 3) {
            val p0 = pts.first()
            val pLast = pts.last()
            val s0 = field.sample(p0.x, p0.y, p0.z * side)
            if (p0.y > pLast.y + 0.35f && s0 in 0.004f..0.28f) {
                val p1 = pts[1]
                val rx = p0.x - p1.x; val ry = max(0.35f, p0.y - p1.y); val rz = p0.z - p1.z
                val rl = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-5f)
                val dx = rx / rl; val dy = ry / rl; val dz = rz / rl
                for (st in 1..28) {
                    val t = st * 0.012f
                    val qx = p0.x + dx * t; val qy = p0.y + dy * t; val qz = p0.z + dz * t
                    if (field.sample(qx, qy, qz * side) <= -0.01f) {
                        pts[0] = P3(qx + dx * 0.015f, qy + dy * 0.015f, qz + dz * 0.015f)
                        break
                    }
                }
            }
        }
        val adjControl = FloatArray(pts.size * 3) { pts[it / 3].axis(it % 3) }
        val anchorTol = max(d.radius * 3.5f, 0.14f)
        val startSdf = field?.sample(pts.first().x, pts.first().y, pts.first().z * side) ?: 1f
        val endSdf = field?.sample(pts.last().x, pts.last().y, pts.last().z * side) ?: 1f
        val bothAnchored = startSdf < anchorTol && endSdf < anchorTol
        val evenThickness = !isCreature || bothAnchored
        val baseR = if (!isCreature) max(d.radius, 0.015f) else d.radius
        Curve.sample(adjControl, steps)?.let { path ->
            if (evenThickness) {
                Curve.tube(out, path, q.tubeSides) { baseR }
            } else if (endSdf + 0.04f < startSdf) {
                Curve.tube(out, path, q.tubeSides) { u -> baseR * (0.34f + 0.66f * u) }
            } else {
                Curve.tube(out, path, q.tubeSides) { u -> baseR * (1f - 0.66f * u) }
            }
        }
    }

    private fun anchorLineEnd(
        end: P3, dir: P3, self: Line, sculpture: Sculpture?, side: Float,
        closedLoops: List<Line>, webbedFans: List<Fan>,
    ): P3 {
        // 1. Snap near-miss endpoint onto a closed loop (e.g. bicycle spoke -> wheel rim).
        var bestLoopPt: P3? = null
        var bestLoopD = 0.14f
        for (loop in closedLoops) {
            if (loop === self) continue
            for (i in 0 until loop.points.size - 1) {
                val p0 = loop.points[i]; val p1 = loop.points[i + 1]
                val q = closestPointOnSeg(end, p0, p1)
                val dist = distP3(end, q)
                if (dist in 0.005f..bestLoopD) {
                    val dot = (q.x - end.x) * dir.x + (q.y - end.y) * dir.y + (q.z - end.z) * dir.z
                    if (dot > -0.02f) { bestLoopD = dist; bestLoopPt = q }
                }
            }
        }
        if (bestLoopPt != null) return bestLoopPt

        // 2. Extend slightly along ray into sculpture if just shy of contact.
        val field = sculpture?.field
        if (field != null && field.sample(end.x, end.y, end.z * side) > 0.005f) {
            for (step in 1..12) {
                val t = step * 0.01f
                val px = end.x + dir.x * t; val py = end.y + dir.y * t; val pz = end.z + dir.z * t
                if (field.sample(px, py, pz * side) <= 0f) {
                    return P3(px + dir.x * 0.01f, py + dir.y * 0.01f, pz + dir.z * 0.01f)
                }
            }
        }

        // 3. Extend upward-pointing strut ray until it meets a webbed radial canopy rib above it.
        if (dir.y > 0.08f) {
            for (fan in webbedFans) {
                if (!isRadialFan(fan.root, fan.tips)) continue
                val domeAxis = Web.radialArchAxis(fan.root, fan.tips)
                var bestHit: P3? = null
                var bestErr = 0.08f
                for (tip in fan.tips) {
                    val vx = tip.x - fan.root.x; val vy = tip.y - fan.root.y; val vz = tip.z - fan.root.z
                    val len = max(sqrt(vx * vx + vy * vy + vz * vz), 1e-4f)
                    val archDir = Web.ribArchVector(P3(vx, vy, vz), len, true, domeAxis)
                    for (k in 2..18) {
                        val u = k / 20f
                        val arch = sin(u * PI).toFloat() * len * 0.13f
                        val rx = fan.root.x + vx * u + archDir.x * arch
                        val ry = fan.root.y + vy * u + archDir.y * arch
                        val rz = fan.root.z + vz * u + archDir.z * arch
                        val tRay = (rx - end.x) * dir.x + (ry - end.y) * dir.y + (rz - end.z) * dir.z
                        if (tRay !in 0.02f..0.60f) continue
                        val px = end.x + dir.x * tRay; val py = end.y + dir.y * tRay; val pz = end.z + dir.z * tRay
                        val err = sqrt((rx - px) * (rx - px) + (ry - py) * (ry - py) + (rz - pz) * (rz - pz))
                        if (err < bestErr) { bestErr = err; bestHit = P3(rx, ry, rz) }
                    }
                }
                if (bestHit != null) return bestHit
            }
        }
        return end
    }

    private fun distP3(a: P3, b: P3): Float {
        val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun closestPointOnSeg(p: P3, a: P3, b: P3): P3 {
        val dx = b.x - a.x; val dy = b.y - a.y; val dz = b.z - a.z
        val l2 = dx * dx + dy * dy + dz * dz
        val t = if (l2 < 1e-8f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy + (p.z - a.z) * dz) / l2).coerceIn(0f, 1f)
        return P3(a.x + dx * t, a.y + dy * t, a.z + dz * t)
    }

    // --- eyes ---

    /**
     * Moves the eye along its look direction until a quarter of its radius is sunk in, as the prototype
     * does, then falls back to the nearest surface point when that line never meets the sculpture.
     * Works in the +z frame: [side] -1 reads the field at -z.
     */
    internal fun settle(eye: Eye, sculpture: Sculpture, side: Float): P3 {
        val depth = eye.radius * 0.25f
        val c = eye.center
        val w = unit(eye.look)
        fun at(t: Float) = sculpture.field.sample(c.x + w.x * t, c.y + w.y * t, (c.z + w.z * t) * side) + depth
        val start = at(0f)
        val way = if (start < 0f) 1f else -1f
        var near = 0f
        for (n in 1..70) {
            var far = near + 0.02f * way
            if ((at(far) < 0f) == (start < 0f)) { near = far; continue }
            repeat(12) {
                val mid = (near + far) / 2
                if ((at(mid) < 0f) == (start < 0f)) near = mid else far = mid
            }
            return P3(c.x + w.x * far, c.y + w.y * far, c.z + w.z * far)
        }
        val p = sculpture.mesh.positions
        val m = sculpture.mesh.normals
        var best = 0
        var bestD = Float.MAX_VALUE
        for (i in p.indices step 3) {
            val x = p[i] - c.x; val y = p[i + 1] - c.y; val z = p[i + 2] * side - c.z
            val dd = x * x + y * y + z * z
            if (dd < bestD) { bestD = dd; best = i }
        }
        return P3(p[best] - m[best] * depth, p[best + 1] - m[best + 1] * depth, (p[best + 2] - m[best + 2] * depth) * side)
    }

    /**
     * Expressive eye (~1.5x visual scale, vivid body-contrasting iris, crisp dark limbal rim, bright catchlight,
     * and open dark-lined eyelids readable from both front and three-quarters, IW-65).
     * Emits front pole first and back pole last so `(first + last) / 2 == center`.
     */
    private fun eye(
        out: MeshBuffer, d: Eye, center: P3, q: Quality, skinTint: Int, temper: Temper,
        frontX: Float = 0f, frontZ: Float = 0f,
    ): EyePart {
        var pole = unit(d.look)
        // Gently turn side-mounted eyes partly toward the creature's front so both eyes read cleanly from dead-front.
        val hasFront = frontX * frontX + frontZ * frontZ > 0.25f
        if (hasFront) {
            val fwdDot = pole.x * frontX + pole.z * frontZ
            if (fwdDot < 0.78f && fwdDot > -0.25f) {
                val turn = 0.34f * (1f - fwdDot.coerceIn(0f, 0.78f) / 0.78f)
                pole = unit(P3(pole.x + frontX * turn, pole.y * (1f - turn * 0.35f), pole.z + frontZ * turn))
            }
        }
        // Right-handed eye frame: a = right (horizontal across eye), b = up (vertical), pole = look.
        val a = unit(if (abs(pole.y) < 0.9f) cross(Y, pole) else cross(X, pole))
        val b = cross(pole, a)
        // Scale eye ~1.48x larger for small eyes (gently tempered on already-large stalk eyes) while avoiding z=0 clash.
        val eyeScale = if (d.radius <= 0.09f) 1.48f else (1.48f - (d.radius - 0.09f) * 3.5f).coerceAtLeast(1.24f)
        val scaled = d.radius * eyeScale
        val r = if (d.mirror && abs(center.z) > 0.02f) {
            min(scaled, max(d.radius * 1.18f, abs(center.z) * 0.76f))
        } else scaled
        val angles = q.eyeAngles
        val sides = q.eyeSides

        val irisRgb = contrastingIris(d.color, skinTint)
        val irBase = irisRgb[0]; val igBase = irisRgb[1]; val ibBase = irisRgb[2]
        val skinR = ((skinTint shr 16) and 255) / 255f
        val skinG = ((skinTint shr 8) and 255) / 255f
        val skinB = (skinTint and 255) / 255f

        val pupilRx = when (temper) {
            Temper.FIERCE -> 0.17f
            Temper.SHY -> 0.36f
            Temper.CALM, Temper.FRIENDLY -> 0.29f
        }
        val pupilRy = when (temper) {
            Temper.FIERCE -> 0.44f
            Temper.SHY -> 0.37f
            Temper.CALM, Temper.FRIENDLY -> 0.33f
        }

        fun paintEyeballVertex(angleDeg: Float, phi: Float) {
            val radAngle = (angleDeg * PI / 180.0).toFloat()
            val sinA = sin(radAngle)
            val cosA = cos(radAngle)
            val lx = sinA * cos(phi)
            val ly = sinA * sin(phi)
            val dist = if (cosA >= 0f) sinA else (2f - sinA)

            // Crisp warm-ivory sclera with clean dark outer rim where sclera meets lid and wet lower meniscus glint.
            val rimShade = 1f - smoothStep(0.74f, 1.08f, dist) * 0.30f
            val topLidShade = 1f - smoothStep(0.18f, 0.70f, ly) * 0.32f
            val tearGlint = (1f - smoothStep(0.06f, 0.20f, abs(ly + 0.64f))) * (1f - smoothStep(0.18f, 0.52f, abs(lx))) * 0.14f
            var cr = (0.96f * rimShade * topLidShade + tearGlint).coerceIn(0f, 1f)
            var cg = (0.94f * rimShade * topLidShade + tearGlint).coerceIn(0f, 1f)
            var cb = (0.90f * rimShade * topLidShade + tearGlint).coerceIn(0f, 1f)

            // Wide, jewel-saturated iris with moist upper-cornea depth and luminous lower crescent bounce (IW-77).
            val irisMask = 1f - smoothStep(0.75f, 0.83f, dist)
            if (irisMask > 0.001f) {
                val limbal = smoothStep(0.62f, 0.78f, dist)
                val innerGlow = 1f - smoothStep(0.28f, 0.62f, dist)
                val stria = 0.90f + 0.18f * sin(phi * 13f + cos(phi * 5f))
                val irisShade = (0.86f + 0.30f * innerGlow) * stria * (0.76f + 0.24f * topLidShade)
                var ir = (irBase * irisShade + innerGlow * 0.09f).coerceIn(0f, 1f)
                var ig = (igBase * irisShade + innerGlow * 0.07f).coerceIn(0f, 1f)
                var ib = (ibBase * irisShade + innerGlow * 0.04f).coerceIn(0f, 1f)
                // Luminous wet crescent bounce in lower-right iris for moist corneal depth.
                val bounceD = sqrt((lx - 0.16f) * (lx - 0.16f) + (ly + 0.26f) * (ly + 0.26f))
                val bounce = (1f - smoothStep(0.05f, 0.30f, bounceD)) * 0.44f
                ir = (ir + bounce).coerceIn(0f, 1f)
                ig = (ig + bounce * 0.96f).coerceIn(0f, 1f)
                ib = (ib + bounce * 0.88f).coerceIn(0f, 1f)
                // Clean dark ink limbal ring framing the iris sharply.
                ir += (0.040f - ir) * limbal * 0.92f
                ig += (0.036f - ig) * limbal * 0.92f
                ib += (0.048f - ib) * limbal * 0.92f
                cr += (ir - cr) * irisMask
                cg += (ig - cg) * irisMask
                cb += (ib - cb) * irisMask
            }

            // Shaped deep-ink pupil.
            if (cosA > 0f) {
                val pDist = sqrt((lx / pupilRx) * (lx / pupilRx) + (ly / pupilRy) * (ly / pupilRy))
                val pupil = 1f - smoothStep(0.84f, 1.04f, pDist)
                cr += (0.020f - cr) * pupil
                cg += (0.018f - cg) * pupil
                cb += (0.026f - cb) * pupil
            }
            out.color(cr.coerceIn(0f, 1f), cg.coerceIn(0f, 1f), cb.coerceIn(0f, 1f))
        }

        // 1. Eyeball front pole (vertex 0 of this eye).
        paintEyeballVertex(0f, 0f)
        val top = out.vertex(center.x + pole.x * r, center.y + pole.y * r, center.z + pole.z * r)
        val ringStart = out.vertexCount
        for (angle in angles) {
            val h = cos(angle * PI / 180.0).toFloat() * r
            val w = sin(angle * PI / 180.0).toFloat() * r
            for (s in 0 until sides) {
                val phi = (2.0 * PI * s / sides).toFloat()
                paintEyeballVertex(angle, phi)
                val u = cos(phi) * w
                val v = sin(phi) * w
                out.vertex(
                    center.x + pole.x * h + a.x * u + b.x * v,
                    center.y + pole.y * h + a.y * u + b.y * v,
                    center.z + pole.z * h + a.z * u + b.z * v,
                )
            }
        }
        // 2. Round crisp specular catchlight + secondary wet spark on cornea (readable at 0.7 m close up, IW-77).
        val pipSides = if (sides >= 18) 10 else 8
        val pipDir = unit(P3(
            pole.x * 0.95f - a.x * 0.15f + b.x * 0.22f,
            pole.y * 0.95f - a.y * 0.15f + b.y * 0.22f,
            pole.z * 0.95f - a.z * 0.15f + b.z * 0.22f,
        ))
        val pipCenter = P3(
            center.x + pipDir.x * (r * 0.99f),
            center.y + pipDir.y * (r * 0.99f),
            center.z + pipDir.z * (r * 0.99f),
        )
        ball(out, pipCenter, r * 0.18f, pipDir, floatArrayOf(50f, 100f, 145f), pipSides) {
            out.color(1.0f, 1.0f, 0.98f)
        }
        val sparkDir = unit(P3(
            pole.x * 0.92f + a.x * 0.24f - b.x * 0.24f,
            pole.y * 0.92f + a.y * 0.24f - b.y * 0.24f,
            pole.z * 0.92f + a.z * 0.24f - b.z * 0.24f,
        ))
        val sparkCenter = P3(
            center.x + sparkDir.x * (r * 0.985f),
            center.y + sparkDir.y * (r * 0.985f),
            center.z + sparkDir.z * (r * 0.985f),
        )
        ball(out, sparkCenter, r * 0.095f, sparkDir, floatArrayOf(60f, 120f), pipSides) {
            out.color(1.0f, 0.99f, 0.96f)
        }
        val ballEnd = out.vertexCount - 1

        // 3. Thickened watertight upper eyelid hood with crisp dark ink lash margin.
        val lidU = max(6, sides / 2)
        val upperArchCenter = when (temper) {
            Temper.FIERCE -> 46f
            Temper.SHY -> 62f
            Temper.CALM, Temper.FRIENDLY -> 55f
        }
        val upperStart = out.vertexCount
        lidShell(
            out = out, c = center, rIn = r * 1.018f, rOut = r * 1.115f,
            pole = pole, right = a, up = b,
            phiStartDeg = -10f, phiEndDeg = 190f,
            thetaFrontCenterDeg = upperArchCenter, thetaFrontCornerDeg = 76f, thetaBackDeg = 134f,
            uSegs = lidU, vSegs = 3,
            skinR = skinR, skinG = skinG, skinB = skinB, darkRimStrength = 0.94f,
        )
        val upperEnd = out.vertexCount - 1

        // 4. Thickened watertight lower eyelid cradle with clean dark ink rim.
        val lowerStart = out.vertexCount
        lidShell(
            out = out, c = center, rIn = r * 1.015f, rOut = r * 1.095f,
            pole = pole, right = a, up = b,
            phiStartDeg = 190f, phiEndDeg = 350f,
            thetaFrontCenterDeg = 74f, thetaFrontCornerDeg = 82f, thetaBackDeg = 132f,
            uSegs = lidU, vSegs = 2,
            skinR = skinR, skinG = skinG, skinB = skinB, darkRimStrength = 0.80f,
        )
        val lowerEnd = out.vertexCount - 1

        // 5. Eyeball back pole LAST so `(first + last) / 2 == center` for surface-settling invariants.
        paintEyeballVertex(180f, 0f)
        val bottom = out.vertex(center.x - pole.x * r, center.y - pole.y * r, center.z - pole.z * r)

        for (s in 0 until sides) {
            val t = (s + 1) % sides
            out.triangle(top, ringStart + s, ringStart + t)
            for (i in 1 until angles.size) {
                val upRow = ringStart + (i - 1) * sides
                val lowRow = upRow + sides
                out.triangle(upRow + s, lowRow + s, lowRow + t)
                out.triangle(upRow + s, lowRow + t, upRow + t)
            }
            val lastRow = ringStart + (angles.size - 1) * sides
            out.triangle(bottom, lastRow + t, lastRow + s)
        }

        return EyePart(
            center = center, look = pole, right = a, up = b, radius = r,
            frontPoleVertex = top, backPoleVertex = bottom,
            ballRange = ringStart..ballEnd,
            upperLidRange = upperStart..upperEnd,
            lowerLidRange = lowerStart..lowerEnd,
        )
    }

    /**
     * Emits one watertight closed crescent shell around an eye between [rIn] and [rOut], with a dark ink rim along
     * the front margin (`iv == 0`) and face-matching skin colour across the hood.
     */
    private fun lidShell(
        out: MeshBuffer, c: P3, rIn: Float, rOut: Float,
        pole: P3, right: P3, up: P3,
        phiStartDeg: Float, phiEndDeg: Float,
        thetaFrontCenterDeg: Float, thetaFrontCornerDeg: Float, thetaBackDeg: Float,
        uSegs: Int, vSegs: Int,
        skinR: Float, skinG: Float, skinB: Float, darkRimStrength: Float,
    ) {
        val cols = uSegs + 1
        val rows = vSegs + 1
        val outerBase = out.vertexCount
        val rimR = (skinR * 0.16f + 0.06f).coerceIn(0f, 1f)
        val rimG = (skinG * 0.15f + 0.055f).coerceIn(0f, 1f)
        val rimB = (skinB * 0.18f + 0.065f).coerceIn(0f, 1f)
        val hoodR = (skinR * 0.78f).coerceIn(0f, 1f)
        val hoodG = (skinG * 0.76f).coerceIn(0f, 1f)
        val hoodB = (skinB * 0.80f).coerceIn(0f, 1f)

        fun emitGrid(radius: Float, isInner: Boolean) {
            for (iv in 0 until rows) {
                val vf = iv.toFloat() / vSegs
                for (iu in 0 until cols) {
                    val uf = iu.toFloat() / uSegs
                    val arch = sin(uf * PI).toFloat()
                    val thetaFront = thetaFrontCornerDeg + (thetaFrontCenterDeg - thetaFrontCornerDeg) * arch
                    val thetaDeg = thetaFront + (thetaBackDeg - thetaFront) * vf
                    val phiDeg = phiStartDeg + (phiEndDeg - phiStartDeg) * uf
                    val th = (thetaDeg * PI / 180.0).toFloat()
                    val ph = (phiDeg * PI / 180.0).toFloat()
                    val sinT = sin(th); val cosT = cos(th)
                    // Taper shell slightly thinner at corners so the lid tucks cleanly into the face.
                    val localR = if (isInner) radius else (rIn + (radius - rIn) * (0.45f + 0.55f * arch))
                    val px = c.x + (pole.x * cosT + right.x * sinT * cos(ph) + up.x * sinT * sin(ph)) * localR
                    val py = c.y + (pole.y * cosT + right.y * sinT * cos(ph) + up.y * sinT * sin(ph)) * localR
                    val pz = c.z + (pole.z * cosT + right.z * sinT * cos(ph) + up.z * sinT * sin(ph)) * localR
                    val rimMix = if (iv == 0) darkRimStrength else if (isInner) 0.55f else (0.18f * (1f - vf))
                    val cr = hoodR + (rimR - hoodR) * rimMix
                    val cg = hoodG + (rimG - hoodG) * rimMix
                    val cb = hoodB + (rimB - hoodB) * rimMix
                    out.color(cr, cg, cb)
                    out.vertex(px, py, pz)
                }
            }
        }

        emitGrid(rOut, isInner = false)
        val innerBase = out.vertexCount
        emitGrid(rIn, isInner = true)

        fun o(iu: Int, iv: Int) = outerBase + iv * cols + iu
        fun n(iu: Int, iv: Int) = innerBase + iv * cols + iu

        // Outer surface (facing outward) and inner lining (facing inward).
        for (iv in 0 until vSegs) for (iu in 0 until uSegs) {
            out.triangle(o(iu, iv), o(iu, iv + 1), o(iu + 1, iv + 1))
            out.triangle(o(iu, iv), o(iu + 1, iv + 1), o(iu + 1, iv))
            out.triangle(n(iu, iv), n(iu + 1, iv + 1), n(iu, iv + 1))
            out.triangle(n(iu, iv), n(iu + 1, iv), n(iu + 1, iv + 1))
        }
        // Front lid margin (iv == 0) and back socket rim (iv == vSegs).
        for (iu in 0 until uSegs) {
            out.triangle(o(iu, 0), o(iu + 1, 0), n(iu + 1, 0))
            out.triangle(o(iu, 0), n(iu + 1, 0), n(iu, 0))
            out.triangle(o(iu + 1, vSegs), o(iu, vSegs), n(iu, vSegs))
            out.triangle(o(iu + 1, vSegs), n(iu, vSegs), n(iu + 1, vSegs))
        }
        // Left corner (iu == 0) and right corner (iu == uSegs).
        for (iv in 0 until vSegs) {
            out.triangle(o(0, iv + 1), o(0, iv), n(0, iv))
            out.triangle(o(0, iv + 1), n(0, iv), n(0, iv + 1))
            out.triangle(o(uSegs, iv), o(uSegs, iv + 1), n(uSegs, iv + 1))
            out.triangle(o(uSegs, iv), n(uSegs, iv + 1), n(uSegs, iv))
        }
    }

    /** Produces a saturated jewel-tone iris guaranteed to contrast cleanly with the body pigment (IW-65 review). */
    private fun contrastingIris(eyeColor: Int, skinTint: Int): FloatArray {
        fun toHsv(rgb: Int): FloatArray {
            val r = ((rgb shr 16) and 255) / 255f
            val g = ((rgb shr 8) and 255) / 255f
            val b = (rgb and 255) / 255f
            val hi = max(r, max(g, b)); val lo = min(r, min(g, b)); val d = hi - lo
            val h = when {
                d < 1e-5f -> 0f
                hi == r -> 60f * (((g - b) / d) % 6f)
                hi == g -> 60f * ((b - r) / d + 2f)
                else -> 60f * ((r - g) / d + 4f)
            }
            return floatArrayOf((h + 360f) % 360f, if (hi > 1e-5f) d / hi else 0f, hi)
        }
        val eHsv = toHsv(eyeColor)
        val sHsv = toHsv(skinTint)
        val hDiff = min(abs(eHsv[0] - sHsv[0]), 360f - abs(eHsv[0] - sHsv[0]))
        val clash = sHsv[1] > 0.16f && (hDiff < 58f || eHsv[1] < 0.25f)
        val h: Float
        val s: Float
        val v: Float
        if (clash) {
            val bodyIsWarm = sHsv[0] < 78f || sHsv[0] > 310f
            h = if (bodyIsWarm) 154f else 42f // Vivid jade-emerald on warm bodies, luminous amber-gold on cool bodies.
            s = 0.88f
            v = if (bodyIsWarm) 0.90f else 0.96f
        } else {
            h = eHsv[0]
            s = max(eHsv[1], 0.86f).coerceAtMost(0.96f)
            v = max(eHsv[2], 0.92f).coerceAtMost(0.98f)
        }
        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (rp, gp, bp) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return floatArrayOf((rp + m).coerceIn(0f, 1f), (gp + m).coerceIn(0f, 1f), (bp + m).coerceIn(0f, 1f))
    }

    private fun smoothStep(a: Float, b: Float, v: Float): Float {
        val t = ((v - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    /** Sphere with its pole along [pole] and rings at the given angles in degrees. [tint] runs before each ring. */
    private inline fun ball(
        out: MeshBuffer, c: P3, r: Float, pole: P3, angles: FloatArray, sides: Int, tint: (Float) -> Unit,
    ) {
        val a = unit(if (abs(pole.y) < 0.9f) cross(Y, pole) else cross(X, pole))
        val b = cross(pole, a)
        tint(0f)
        val top = out.vertex(c.x + pole.x * r, c.y + pole.y * r, c.z + pole.z * r)
        for (angle in angles) {
            tint(angle)
            val h = cos(angle * PI / 180).toFloat() * r
            val w = sin(angle * PI / 180).toFloat() * r
            for (s in 0 until sides) {
                val u = cos(2 * PI * s / sides).toFloat() * w
                val v = sin(2 * PI * s / sides).toFloat() * w
                out.vertex(
                    c.x + pole.x * h + a.x * u + b.x * v,
                    c.y + pole.y * h + a.y * u + b.y * v,
                    c.z + pole.z * h + a.z * u + b.z * v,
                )
            }
        }
        tint(180f)
        val bottom = out.vertex(c.x - pole.x * r, c.y - pole.y * r, c.z - pole.z * r)
        for (s in 0 until sides) {
            val t = (s + 1) % sides
            out.triangle(top, top + 1 + s, top + 1 + t)
            for (i in 1 until angles.size) {
                val up = top + 1 + (i - 1) * sides
                val low = up + sides
                out.triangle(up + s, low + s, low + t)
                out.triangle(up + s, low + t, up + t)
            }
            out.triangle(bottom, bottom - sides + t, bottom - sides + s)
        }
    }

    // --- other pieces ---

    private fun spike(out: MeshBuffer, d: Spike, sides: Int) {
        val dx = d.tip.x - d.base.x; val dy = d.tip.y - d.base.y; val dz = d.tip.z - d.base.z
        if (dx * dx + dy * dy + dz * dz < 1e-4f) return
        val w = unit(P3(dx, dy, dz))
        val a = unit(if (abs(w.y) < 0.9f) cross(Y, w) else cross(X, w))
        val b = cross(w, a)
        fun rim(s: Int): Int {
            val u = cos(2 * PI * s / sides).toFloat() * d.radius
            val v = sin(2 * PI * s / sides).toFloat() * d.radius
            return out.vertex(d.base.x + a.x * u + b.x * v, d.base.y + a.y * u + b.y * v, d.base.z + a.z * u + b.z * v)
        }
        // Separate points for the cap, and one tip per side, keep the shading crisp.
        val wall = out.vertexCount
        for (s in 0 until sides) rim(s)
        val cap = out.vertexCount
        for (s in 0 until sides) rim(s)
        val middle = out.vertex(d.base.x, d.base.y, d.base.z)
        for (s in 0 until sides) {
            val t = (s + 1) % sides
            out.triangle(wall + s, wall + t, out.vertex(d.tip.x, d.tip.y, d.tip.z))
            out.triangle(middle, cap + t, cap + s)
        }
    }

    /**
     * Drops ornamental curls and orbs that lie on bare skin or across the front face like stickers (IW-65),
     * while preserving structural tips, floating pearls, tiny midline noses, and curls on shoulders/flanks/tails.
     */
    private fun filterOrnament(details: List<Detail>, sculpture: Sculpture): List<Detail> {
        val eyes = ArrayList<Eye>()
        val eyeCenters = ArrayList<P3>()
        val anchors = ArrayList<P3>()
        var lookX = 0f; var lookY = 0f; var lookZ = 0f
        for (d in details) {
            when (d) {
                is Eye -> {
                    eyes += d
                    for (s in if (d.mirror) MIRRORED else SINGLE) {
                        val c = settle(d, sculpture, s)
                        eyeCenters += P3(c.x, c.y, c.z * s)
                        val l = unit(d.look)
                        lookX += l.x; lookY += l.y; lookZ += l.z * s
                    }
                }
                is Spike -> for (s in if (d.mirror) MIRRORED else SINGLE) anchors += P3(d.tip.x, d.tip.y, d.tip.z * s)
                is Line -> if (d.points.isNotEmpty()) for (s in if (d.mirror) MIRRORED else SINGLE) {
                    val f = d.points.first(); val e = d.points.last()
                    anchors += P3(f.x, f.y, f.z * s); anchors += P3(e.x, e.y, e.z * s)
                }
                is Fan -> for (s in if (d.mirror) MIRRORED else SINGLE) {
                    anchors += P3(d.root.x, d.root.y, d.root.z * s)
                    for (t in d.tips) anchors += P3(t.x, t.y, t.z * s)
                }
                else -> {}
            }
        }
        var eyeMidX = 0f; var eyeMidY = 0f; var eyeMidZ = 0f
        var eyeSpread = 0f
        if (eyeCenters.isNotEmpty()) {
            for (c in eyeCenters) { eyeMidX += c.x; eyeMidY += c.y; eyeMidZ += c.z }
            eyeMidX /= eyeCenters.size; eyeMidY /= eyeCenters.size; eyeMidZ /= eyeCenters.size
            for (c in eyeCenters) {
                val dd = sqrt((c.x - eyeMidX) * (c.x - eyeMidX) + (c.y - eyeMidY) * (c.y - eyeMidY) + (c.z - eyeMidZ) * (c.z - eyeMidZ))
                if (dd > eyeSpread) eyeSpread = dd
            }
            val ll = sqrt(lookX * lookX + lookY * lookY + lookZ * lookZ)
            if (ll > 1e-4f) { lookX /= ll; lookY /= ll; lookZ /= ll }
        }
        val field = sculpture.field
        return details.filter { d ->
            when (d) {
                is Orb -> keepOrb(d, field, eyes, eyeCenters, eyeMidX, eyeMidY, eyeMidZ, eyeSpread, anchors)
                is Curl -> keepCurl(d, field, eyeCenters, eyeMidX, eyeMidY, eyeMidZ, eyeSpread, lookX, lookY, lookZ)
                else -> true
            }
        }
    }

    private fun keepOrb(
        d: Orb, field: SculptField, eyes: List<Eye>, eyeCenters: List<P3>,
        eyeMidX: Float, eyeMidY: Float, eyeMidZ: Float, eyeSpread: Float, anchors: List<P3>,
    ): Boolean {
        // Drop stray highlight/bead orbs sitting right on an eye.
        for (e in eyes) for (s in if (e.mirror) MIRRORED else SINGLE) {
            val dx = d.center.x - e.center.x; val dy = d.center.y - e.center.y; val dz = d.center.z - e.center.z * s
            if (dx * dx + dy * dy + dz * dz < (e.radius * 1.85f) * (e.radius * 1.85f)) return false
        }
        val sdf = field.sample(d.center.x, d.center.y, d.center.z)
        // Floating pearls / held orbs / crest jewels stay.
        if (sdf > d.radius * 0.55f) return true
        // Orbs anchoring a finial, horn, ribbon or fan tip stay.
        val nearR2 = (d.radius * 2.6f) * (d.radius * 2.6f)
        for (a in anchors) {
            val dx = d.center.x - a.x; val dy = d.center.y - a.y; val dz = d.center.z - a.z
            if (dx * dx + dy * dy + dz * dz <= nearR2) return true
        }
        // Small nose tip sitting symmetrically right below the midpoint of a pair of eyes stays.
        if (eyeCenters.size >= 2 && d.radius <= 0.075f) {
            val dx = d.center.x - eyeMidX; val dy = d.center.y - eyeMidY; val dz = d.center.z - eyeMidZ
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            if (dy < 0.04f && dist < max(eyeSpread * 1.6f, 0.35f)) return true
        }
        // Otherwise it is an isolated decorative pimple glued onto bare skin: omit it.
        return false
    }

    private fun keepCurl(
        d: Curl, field: SculptField, eyeCenters: List<P3>,
        eyeMidX: Float, eyeMidY: Float, eyeMidZ: Float, eyeSpread: Float,
        lookX: Float, lookY: Float, lookZ: Float,
    ): Boolean {
        if (eyeCenters.isEmpty()) return true
        val sdf = field.sample(d.center.x, d.center.y, d.center.z)
        // Floating cloud scrolls (e.g. at a tail tip or crest) are kept.
        if (sdf > d.radius * 0.9f) return true
        // Check surface normal at the curl's position: if plastered onto the front face/front carapace
        // facing the same way as the eyes and close to the face, leave it out.
        val n = fieldNormal(field, d.center.x, d.center.y, d.center.z)
        val facesFront = n.x * lookX + n.y * lookY + n.z * lookZ > 0.45f
        val dx = d.center.x - eyeMidX; val dy = d.center.y - eyeMidY; val dz = d.center.z - eyeMidZ
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        val faceSpan = max(eyeSpread * 2.6f, 1.15f)
        if (facesFront && dist < faceSpan) return false
        return true
    }

    private fun fieldNormal(field: SculptField, x: Float, y: Float, z: Float): P3 {
        val e = max(field.step, 0.02f)
        val gx = field.sample(x + e, y, z) - field.sample(x - e, y, z)
        val gy = field.sample(x, y + e, z) - field.sample(x, y - e, z)
        val gz = field.sample(x, y, z + e) - field.sample(x, y, z - e)
        return unit(P3(gx, gy, gz))
    }

    private fun curl(out: MeshBuffer, d: Curl, q: Quality, sculpture: Sculpture?, side: Float) {
        val field = sculpture?.field
        val centerSdf = field?.sample(d.center.x, d.center.y, d.center.z * side) ?: 10f
        val control = FloatArray(25 * 3)
        if (field != null && centerSdf < d.radius * 1.1f) {
            // Conform the spiral onto the 3D sculpture surface as graceful low-relief carving (IW-65).
            var sx = d.center.x; var sy = d.center.y; var sz = d.center.z * side
            repeat(3) {
                val sd = field.sample(sx, sy, sz)
                val n = fieldNormal(field, sx, sy, sz)
                sx -= n.x * sd; sy -= n.y * sd; sz -= n.z * sd
            }
            val n0 = fieldNormal(field, sx, sy, sz)
            val t1 = unit(if (abs(n0.y) < 0.85f) cross(Y, n0) else cross(X, n0))
            val t2 = cross(n0, t1)
            val roll = d.roll * PI / 180.0
            val cr = cos(roll).toFloat(); val sr = sin(roll).toFloat()
            val u1 = P3(t1.x * cr + t2.x * sr, t1.y * cr + t2.y * sr, t1.z * cr + t2.z * sr)
            val u2 = P3(-t1.x * sr + t2.x * cr, -t1.y * sr + t2.y * cr, -t1.z * sr + t2.z * cr)
            for (i in 0..24) {
                val u = i / 24f
                val r = d.radius * (1f - 0.84f * u)
                val px = cos(u * 10.5f) * r
                val py = sin(u * 10.5f) * r
                var qx = sx + u1.x * px + u2.x * py
                var qy = sy + u1.y * px + u2.y * py
                var qz = sz + u1.z * px + u2.z * py
                val tubeR = d.radius * 0.16f * sin(min(1f, u * 0.92f + 0.08f) * PI.toFloat())
                // Pull onto the curved surface, proud by 35% of local tube radius so it reads as sculpted relief.
                repeat(2) {
                    val sd = field.sample(qx, qy, qz) - tubeR * 0.35f
                    val nn = fieldNormal(field, qx, qy, qz)
                    qx -= nn.x * sd; qy -= nn.y * sd; qz -= nn.z * sd
                }
                // Write back in +z space; build() applies reflectZ for side < 0.
                control[i * 3] = qx
                control[i * 3 + 1] = qy
                control[i * 3 + 2] = qz * side
            }
            val path = Curve.sample(control, q.curlSteps) ?: return
            Curve.tube(out, path, q.tubeSides) { u ->
                d.radius * 0.16f * (0.18f + 0.82f * sin(min(1f, u * 0.94f + 0.06f) * PI.toFloat()))
            }
            return
        }
        val yaw = d.yaw * PI / 180
        val roll = d.roll * PI / 180
        val cy = cos(yaw).toFloat(); val sy = sin(yaw).toFloat()
        val cr = cos(roll).toFloat(); val sr = sin(roll).toFloat()
        for (i in 0..24) {
            val u = i / 24f
            val r = d.radius * (1 - 0.82f * u)
            val px = cos(u * 11) * r; val py = sin(u * 11) * r; val pz = u * d.radius * 0.25f
            val x = px * cr - py * sr
            control[i * 3] = d.center.x + x * cy + pz * sy
            control[i * 3 + 1] = d.center.y + px * sr + py * cr
            control[i * 3 + 2] = d.center.z - x * sy + pz * cy
        }
        val path = Curve.sample(control, q.curlSteps) ?: return
        Curve.tube(out, path, q.tubeSides) { u -> d.radius * 0.24f * (0.35f + 0.9f * sin(min(1f, u + 0.12f) * 2.7f)) }
    }

    /** True when tips surround the root horizontally (no angular gap >= 165 degrees around Y). */
    private fun isRadialFan(root: P3, tips: List<P3>): Boolean {
        if (tips.size < 4) return false
        val angles = DoubleArray(tips.size)
        var n = 0
        for (t in tips) {
            val dx = (t.x - root.x).toDouble()
            val dz = (t.z - root.z).toDouble()
            if (dx * dx + dz * dz > 0.05 * 0.05) angles[n++] = kotlin.math.atan2(dz, dx)
        }
        if (n < 4) return false
        java.util.Arrays.sort(angles, 0, n)
        var maxGap = (angles[0] + 2.0 * PI) - angles[n - 1]
        for (i in 1 until n) {
            val gap = angles[i] - angles[i - 1]
            if (gap > maxGap) maxGap = gap
        }
        return maxGap < Math.toRadians(165.0)
    }

    /** Bowed leaf from root to tip. Radial fans orient width tangentially so canopies open flat and full. */
    private fun blade(
        out: MeshBuffer, root: P3, tip: P3, width: Float, odd: Boolean, steps: Int,
        radial: Boolean = false, domeAxis: P3? = null,
    ) {
        val d = P3(tip.x - root.x, tip.y - root.y, tip.z - root.z)
        val length = sqrt(d.x * d.x + d.y * d.y + d.z * d.z)
        if (length < 0.01f) return
        val bow: P3
        val face: P3
        val archDir = Web.ribArchVector(d, length, radial, domeAxis)
        if (radial) {
            // Tangential width around Y so adjacent blades fan outward into an open dome/ring rather than vertical slats.
            val tangent = cross(Y, d)
            val tLen = sqrt(tangent.x * tangent.x + tangent.y * tangent.y + tangent.z * tangent.z)
            bow = if (tLen > 1e-4f) unit(tangent) else X
            face = unit(cross(d, bow))
        } else {
            bow = archDir
            face = unit(cross(d, bow))
        }
        val lift = if (odd) 1f else -1f
        val first = out.vertexCount
        for (k in 0 until steps) {
            val u = k.toFloat() / steps
            val h = width * 0.5f * sin(min(1f, u * 0.93f + 0.07f) * PI).toFloat().pow(0.7f)
            val arch = sin(u * PI).toFloat() * length * 0.13f
            val x = root.x + d.x * u + archDir.x * arch
            val y = root.y + d.y * u + archDir.y * arch
            val z = root.z + d.z * u + archDir.z * arch
            for (sheet in 0..1) {
                val ridge = h * (if (sheet == 0) 0.3f else 0.1f) * lift
                out.vertex(x - bow.x * h, y - bow.y * h, z - bow.z * h)
                out.vertex(x + face.x * ridge, y + face.y * ridge, z + face.z * ridge)
                out.vertex(x + bow.x * h, y + bow.y * h, z + bow.z * h)
            }
        }
        for (sheet in 0..1) {
            val end = out.vertex(tip.x, tip.y, tip.z)
            // d x bow = face, so this order faces +face. The outer sheet lies on the lifted side.
            val outward = (sheet == 0) == (lift > 0)
            for (k in 0 until steps) {
                val a = first + k * 6 + sheet * 3
                val n = a + 6
                for (s in 0..1) {
                    if (k == steps - 1) {
                        oriented(out, a + s, end, a + s + 1, outward)
                    } else {
                        oriented(out, a + s, n + s, a + s + 1, outward)
                        oriented(out, a + s + 1, n + s, n + s + 1, outward)
                    }
                }
            }
        }
    }

    private fun oriented(out: MeshBuffer, a: Int, b: Int, c: Int, keep: Boolean) {
        if (keep) out.triangle(a, b, c) else out.triangle(a, c, b)
    }

    // --- vectors ---

    internal val X = P3(1f, 0f, 0f)
    internal val Y = P3(0f, 1f, 0f)
    private val SINGLE = floatArrayOf(1f)
    private val MIRRORED = floatArrayOf(1f, -1f)

    private fun P3.axis(i: Int) = if (i == 0) x else if (i == 1) y else z

    internal fun cross(a: P3, b: P3) = P3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)

    internal fun unit(v: P3): P3 {
        val l = max(sqrt(v.x * v.x + v.y * v.y + v.z * v.z), 1e-9f)
        return P3(v.x / l, v.y / l, v.z / l)
    }
}
