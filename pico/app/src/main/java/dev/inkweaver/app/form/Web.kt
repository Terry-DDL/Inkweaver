package dev.inkweaver.app.form

import dev.inkweaver.app.form.DetailBuilder.X
import dev.inkweaver.app.form.DetailBuilder.Y
import dev.inkweaver.app.form.DetailBuilder.cross
import dev.inkweaver.app.form.DetailBuilder.unit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** The surface between the ribs of a webbed [Fan], and the rib curve that both follow (IW-42). */
internal object Web {
    fun sortRadialTips(root: P3, tips: List<P3>): List<P3> =
        tips.sortedBy { kotlin.math.atan2(it.z - root.z, it.x - root.x) }

    /** Computes the outward dome axis for a radial fan (from tip centroid toward root). */
    fun radialArchAxis(root: P3, tips: List<P3>): P3 {
        var cx = 0f; var cy = 0f; var cz = 0f
        for (t in tips) { cx += t.x; cy += t.y; cz += t.z }
        cx /= tips.size; cy /= tips.size; cz /= tips.size
        val dx = root.x - cx; val dy = root.y - cy; val dz = root.z - cz
        val l = sqrt(dx * dx + dy * dy + dz * dz)
        return if (l > 1e-4f) P3(dx / l, dy / l, dz / l) else Y
    }

    /** Returns the arch direction vector used by both ribs and web so they stay glued along every rib. */
    fun ribArchVector(d: P3, length: Float, radial: Boolean, domeAxis: P3?): P3 {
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
    fun emit(out: MeshBuffer, fan: Fan, radial: Boolean, webRings: Int, webCols: Int) {
        val tips = if (radial) sortRadialTips(fan.root, fan.tips) else fan.tips
        val domeAxis = if (radial) radialArchAxis(fan.root, tips) else null
        val n = tips.size
        val sectors = if (radial) n else n - 1
        val web = fan.web.coerceIn(0f, 1f)
        val sagFactor = 0.08f + (1f - web) * 0.42f
        val rings = max(2, webRings)
        val cols = max(2, webCols)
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
}
