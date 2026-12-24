package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * All details of one colour merged into one mesh. Eyes are kept apart from other pieces of the same
 * colour because they need a glossy material; their iris and pupil are in the vertex colours.
 */
class DetailGroup(val color: Int, val eyes: Boolean, val mesh: FormMesh, val skinned: Boolean = false)

/** Builds the crisp separate pieces of a design. */
object DetailBuilder {
    /** Mesh density. Later entries are used when a design exceeds its triangle budget. */
    private class Quality(
        val bladeSteps: Int, val tubeSides: Int, val tubeStepsPerPoint: Int, val curlSteps: Int,
        val ballRings: Int, val ballSides: Int, val coneSides: Int, val eyeAngles: FloatArray, val eyeSides: Int,
        val webRings: Int, val webCols: Int,
    )

    private val QUALITIES = listOf(
        Quality(12, 7, 10, 44, 16, 22, 10, floatArrayOf(10f, 17f, 21.5f, 28f, 39f, 50f, 60f, 75f, 90f, 108f, 126f, 144f, 162f), 20, 6, 6),
        Quality(8, 6, 7, 32, 10, 14, 8, floatArrayOf(17f, 21.5f, 28f, 44f, 60f, 90f, 120f, 150f), 14, 4, 5),
        Quality(5, 5, 4, 22, 7, 10, 6, floatArrayOf(17f, 21.5f, 28f, 60f, 100f, 140f), 10, 3, 4),
    )

    fun build(
        details: List<Detail>,
        sculpture: Sculpture?,
        limits: FormLimits = FormLimits(),
        cancel: CancelCheck = CancelCheck.NEVER,
    ): List<DetailGroup> {
        val quality = QUALITIES.firstOrNull { q -> details.sumOf { cost(it, q) } <= limits.detailTriangles } ?: QUALITIES.last()
        val kept = fit(details, quality, limits.detailTriangles)
        val groups = LinkedHashMap<Pair<Int, Boolean>, MeshBuffer>()
        var webBuffer: MeshBuffer? = null
        for (d in kept) {
            cancel.check()
            val out = groups.getOrPut(d.color to (d is Eye)) { MeshBuffer() }
            out.color(d.color)
            for (side in if (d.mirror) MIRRORED else SINGLE) {
                // The second copy is an exact reflection, so mirrored pieces always match.
                val v = out.vertexCount
                val t = out.indices.size
                emit(out, d, quality, sculpture, side)
                if (side < 0) out.reflectZ(v, t)
            }
            if (d is Fan && d.web > 0.001f && d.tips.size >= 2) {
                val wb = webBuffer ?: MeshBuffer().also { webBuffer = it }
                wb.color(d.color)
                for (side in if (d.mirror) MIRRORED else SINGLE) {
                    val v = wb.vertexCount
                    val t = wb.indices.size
                    emitFanWeb(wb, d, quality)
                    if (side < 0) wb.reflectZ(v, t)
                }
            }
        }
        val result = groups.mapNotNull { (key, buffer) ->
            buffer.build(dropDegenerate = true)?.let { DetailGroup(key.first, key.second, it) }
        }
        val webGroup = webBuffer?.build(dropDegenerate = true)?.let { DetailGroup(0xFFFFFF, eyes = false, it, skinned = true) }
        return if (webGroup != null) result + webGroup else result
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
        is Eye -> 2 * q.eyeSides * q.eyeAngles.size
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

    private fun emit(out: MeshBuffer, d: Detail, q: Quality, sculpture: Sculpture?, side: Float) {
        when (d) {
            is Eye -> {
                val c = if (sculpture == null) d.center else settle(d, sculpture, side)
                eye(out, d, c, q)
            }
            is Orb -> {
                val angles = FloatArray(q.ballRings - 1) { 180f * (it + 1) / q.ballRings }
                ball(out, d.center, d.radius, Y, angles, q.ballSides) {}
            }
            is Spike -> spike(out, d, q.coneSides)
            is Line -> {
                val control = FloatArray(d.points.size * 3) { d.points[it / 3].axis(it % 3) }
                Curve.sample(control, lineSteps(d, q))?.let { path ->
                    Curve.tube(out, path, q.tubeSides) { u -> d.radius * (1 - 0.72f * u) }
                }
            }
            is Curl -> curl(out, d, q)
            is Fan -> {
                val radial = isRadialFan(d.root, d.tips)
                val webbed = d.web > 0.001f && d.tips.size >= 2
                val ribW = if (webbed) max(0.032f, d.width * 0.24f) else d.width
                val domeAxis = if (radial && webbed) radialArchAxis(d.root, d.tips) else null
                val ordered = if (radial && webbed) sortRadialTips(d.root, d.tips) else d.tips
                ordered.forEachIndexed { i, tip ->
                    blade(out, d.root, tip, ribW, i % 2 == 1, q.bladeSteps, radial, domeAxis)
                }
            }
        }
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

    /** Pupil, bright iris edge and darker rim are rings of vertex colour around the look direction. */
    private fun eye(out: MeshBuffer, d: Eye, center: P3, q: Quality) {
        ball(out, center, d.radius, unit(d.look), q.eyeAngles, q.eyeSides) { angle ->
            val facing = cos(angle * PI / 180).toFloat()
            val gain = 0.25f + 0.9f * smoothStep(0.5f, 0.88f, facing)
            val pupil = smoothStep(0.93f, 0.955f, facing)
            fun mix(channel: Int, dark: Float) =
                (d.color shr channel and 255) / 255f * gain * (1 - pupil) + dark * pupil
            out.color(mix(16, 0.04f), mix(8, 0.02f), mix(0, 0.02f))
        }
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

    private fun curl(out: MeshBuffer, d: Curl, q: Quality) {
        val yaw = d.yaw * PI / 180
        val roll = d.roll * PI / 180
        val cy = cos(yaw).toFloat(); val sy = sin(yaw).toFloat()
        val cr = cos(roll).toFloat(); val sr = sin(roll).toFloat()
        val control = FloatArray(25 * 3)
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

    private fun sortRadialTips(root: P3, tips: List<P3>): List<P3> =
        tips.sortedBy { kotlin.math.atan2(it.z - root.z, it.x - root.x) }

    /** Computes the outward dome axis for a radial fan (from tip centroid toward root). */
    private fun radialArchAxis(root: P3, tips: List<P3>): P3 {
        var cx = 0f; var cy = 0f; var cz = 0f
        for (t in tips) { cx += t.x; cy += t.y; cz += t.z }
        cx /= tips.size; cy /= tips.size; cz /= tips.size
        val dx = root.x - cx; val dy = root.y - cy; val dz = root.z - cz
        val l = sqrt(dx * dx + dy * dy + dz * dz)
        return if (l > 1e-4f) P3(dx / l, dy / l, dz / l) else Y
    }

    /** Returns the arch direction vector used by both ribs and web so they stay glued along every rib. */
    private fun ribArchVector(d: P3, length: Float, radial: Boolean, domeAxis: P3?): P3 {
        if (radial && domeAxis != null) {
            val tan = cross(Y, d)
            val tLen = sqrt(tan.x * tan.x + tan.y * tan.y + tan.z * tan.z)
            val bow = if (tLen > 1e-4f) unit(tan) else X
            val n = unit(cross(bow, d))
            return if (n.x * domeAxis.x + n.y * domeAxis.y + n.z * domeAxis.z >= 0f) n else P3(-n.x, -n.y, -n.z)
        }
        if (radial) {
            val tan = cross(Y, d)
            val tLen = sqrt(tan.x * tan.x + tan.y * tan.y + tan.z * tan.z)
            return if (tLen > 1e-4f) unit(tan) else X
        }
        val up = if (abs(d.y) / length > 0.93f) X else Y
        val along = (up.x * d.x + up.y * d.y + up.z * d.z) / (length * length)
        return unit(P3(up.x - d.x * along, up.y - d.y * along, up.z - d.z * along))
    }

    /**
     * Emits a taut double-sided thin membrane spanning neighbouring tips of a webbed [Fan] (IW-42).
     * Both sides are emitted with a slight normal separation and closed outer rim so back-face culling
     * and inverted-hull ink outlines work cleanly from every angle. Matches the rib arch curve exactly.
     */
    private fun emitFanWeb(out: MeshBuffer, fan: Fan, q: Quality) {
        val radial = isRadialFan(fan.root, fan.tips)
        val tips = if (radial) sortRadialTips(fan.root, fan.tips) else fan.tips
        val domeAxis = if (radial) radialArchAxis(fan.root, tips) else null
        val n = tips.size
        val sectors = if (radial) n else n - 1
        val web = fan.web.coerceIn(0f, 1f)
        val sagFactor = 0.08f + (1f - web) * 0.42f
        val rings = max(2, q.webRings)
        val cols = max(2, q.webCols)
        val halfThick = 0.008f

        fun pointOnRib(tip: P3, u: Float): P3 {
            val d = P3(tip.x - fan.root.x, tip.y - fan.root.y, tip.z - fan.root.z)
            val len = max(sqrt(d.x * d.x + d.y * d.y + d.z * d.z), 1e-4f)
            val archDir = ribArchVector(d, len, radial, domeAxis)
            val arch = sin(u * PI).toFloat() * len * 0.13f
            return P3(
                fan.root.x + d.x * u + archDir.x * arch,
                fan.root.y + d.y * u + archDir.y * arch,
                fan.root.z + d.z * u + archDir.z * arch,
            )
        }

        for (sec in 0 until sectors) {
            val tipA = tips[sec]
            val tipB = tips[(sec + 1) % n]
            val dA = P3(tipA.x - fan.root.x, tipA.y - fan.root.y, tipA.z - fan.root.z)
            val dB = P3(tipB.x - fan.root.x, tipB.y - fan.root.y, tipB.z - fan.root.z)
            val lenA = max(sqrt(dA.x * dA.x + dA.y * dA.y + dA.z * dA.z), 1e-4f)
            val lenB = max(sqrt(dB.x * dB.x + dB.y * dB.y + dB.z * dB.z), 1e-4f)
            val avgLen = (lenA + lenB) * 0.5f
            val crossN = cross(dA, dB)
            val cLen = sqrt(crossN.x * crossN.x + crossN.y * crossN.y + crossN.z * crossN.z)
            var sheetN = if (cLen > 1e-4f) unit(crossN) else Y
            if (domeAxis != null && (sheetN.x * domeAxis.x + sheetN.y * domeAxis.y + sheetN.z * domeAxis.z) < 0f) {
                sheetN = P3(-sheetN.x, -sheetN.y, -sheetN.z)
            }
            val droopDir = domeAxis?.let { P3(-it.x, -it.y, -it.z) } ?: P3(0f, -1f, 0f)

            val stride = cols + 1
            val pts = Array((rings + 1) * stride) { P3(0f, 0f, 0f) }
            val nrms = Array((rings + 1) * stride) { sheetN }
            for (r in 0..rings) {
                val u = r.toFloat() / rings
                val pA = pointOnRib(tipA, u)
                val pB = pointOnRib(tipB, u)
                for (c in 0..cols) {
                    val s = c.toFloat() / cols
                    val scallop = sin(s * PI).toFloat()
                    // Pull midway between ribs slightly inward toward the root and slightly downward so edges sag softly.
                    val pull = 1f - sagFactor * scallop * u
                    val bx = pA.x * (1f - s) + pB.x * s
                    val by = pA.y * (1f - s) + pB.y * s
                    val bz = pA.z * (1f - s) + pB.z * s
                    val droop = (0.035f + (1f - web) * 0.04f) * scallop * u * avgLen
                    pts[r * stride + c] = P3(
                        fan.root.x + (bx - fan.root.x) * pull + droopDir.x * droop,
                        fan.root.y + (by - fan.root.y) * pull + droopDir.y * droop,
                        fan.root.z + (bz - fan.root.z) * pull + droopDir.z * droop,
                    )
                }
            }
            // Local smooth sheet normals from adjacent grid points.
            for (r in 0..rings) for (c in 0..cols) {
                val r0 = max(0, r - 1); val r1 = min(rings, r + 1)
                val c0 = max(0, c - 1); val c1 = min(cols, c + 1)
                val pr0 = pts[r0 * stride + c]; val pr1 = pts[r1 * stride + c]
                val pc0 = pts[r * stride + c0]; val pc1 = pts[r * stride + c1]
                val dr = P3(pr1.x - pr0.x, pr1.y - pr0.y, pr1.z - pr0.z)
                val dc = P3(pc1.x - pc0.x, pc1.y - pc0.y, pc1.z - pc0.z)
                val cn = cross(dr, dc)
                val nl = sqrt(cn.x * cn.x + cn.y * cn.y + cn.z * cn.z)
                if (nl > 1e-5f) {
                    val u = P3(cn.x / nl, cn.y / nl, cn.z / nl)
                    nrms[r * stride + c] = if (u.x * sheetN.x + u.y * sheetN.y + u.z * sheetN.z >= 0f) u else P3(-u.x, -u.y, -u.z)
                }
            }

            val topStart = out.vertexCount
            for (i in pts.indices) {
                val p = pts[i]; val nm = nrms[i]
                out.vertex(p.x + nm.x * halfThick, p.y + nm.y * halfThick, p.z + nm.z * halfThick)
            }
            val botStart = out.vertexCount
            for (i in pts.indices) {
                val p = pts[i]; val nm = nrms[i]
                out.vertex(p.x - nm.x * halfThick, p.y - nm.y * halfThick, p.z - nm.z * halfThick)
            }
            for (r in 0 until rings) for (c in 0 until cols) {
                val a = r * stride + c
                val b = a + 1
                val d = a + stride
                val e = d + 1
                val pa = pts[a]; val pd = pts[d]; val pb = pts[b]; val nm = nrms[a]
                val drx = pd.x - pa.x; val dry = pd.y - pa.y; val drz = pd.z - pa.z
                val dcx = pb.x - pa.x; val dcy = pb.y - pa.y; val dcz = pb.z - pa.z
                val cx = dry * dcz - drz * dcy
                val cy = drz * dcx - drx * dcz
                val cz = drx * dcy - dry * dcx
                val flip = (cx * nm.x + cy * nm.y + cz * nm.z) < 0f
                if (!flip) {
                    // Top sheet (+nm), bottom sheet (-nm)
                    out.triangle(topStart + a, topStart + d, topStart + b)
                    out.triangle(topStart + b, topStart + d, topStart + e)
                    out.triangle(botStart + a, botStart + b, botStart + d)
                    out.triangle(botStart + b, botStart + e, botStart + d)
                } else {
                    out.triangle(topStart + a, topStart + b, topStart + d)
                    out.triangle(topStart + b, topStart + e, topStart + d)
                    out.triangle(botStart + a, botStart + d, botStart + b)
                    out.triangle(botStart + b, botStart + d, botStart + e)
                }
            }
            // Close the scalloped outer rim so the inverted-hull ink outline wraps cleanly.
            val rimBase = rings * stride
            for (c in 0 until cols) {
                val t0 = topStart + rimBase + c
                val t1 = t0 + 1
                val b0 = botStart + rimBase + c
                val b1 = b0 + 1
                val pa = pts[rimBase + c]; val pb = pts[rimBase + c + 1]; val pIn = pts[(rings - 1) * stride + c]; val nm = nrms[rimBase + c]
                val ox = pa.x - pIn.x; val oy = pa.y - pIn.y; val oz = pa.z - pIn.z
                val cx = (pb.y - pa.y) * (-nm.z) - (pb.z - pa.z) * (-nm.y)
                val cy = (pb.z - pa.z) * (-nm.x) - (pb.x - pa.x) * (-nm.z)
                val cz = (pb.x - pa.x) * (-nm.y) - (pb.y - pa.y) * (-nm.x)
                if (cx * ox + cy * oy + cz * oz >= 0f) {
                    out.triangle(t0, t1, b0)
                    out.triangle(t1, b1, b0)
                } else {
                    out.triangle(t0, b0, t1)
                    out.triangle(t1, b0, b1)
                }
            }
        }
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
        val archDir = ribArchVector(d, length, radial, domeAxis)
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

    private val X = P3(1f, 0f, 0f)
    private val Y = P3(0f, 1f, 0f)
    private val SINGLE = floatArrayOf(1f)
    private val MIRRORED = floatArrayOf(1f, -1f)

    private fun P3.axis(i: Int) = if (i == 0) x else if (i == 1) y else z

    private fun cross(a: P3, b: P3) = P3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)

    private fun unit(v: P3): P3 {
        val l = max(sqrt(v.x * v.x + v.y * v.y + v.z * v.z), 1e-9f)
        return P3(v.x / l, v.y / l, v.z / l)
    }
}
