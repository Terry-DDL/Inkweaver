package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// The solids that [Sculptor] blends, the sample grid and how two distances are joined.

internal abstract class Shape(val blend: Float, val mirror: Boolean) {
    val lo = FloatArray(3)
    val hi = FloatArray(3)
    abstract fun distance(x: Float, y: Float, z: Float): Float

    /** Spatially varying smooth-union radius at ([x], [y], [z]); defaults to constant [blend] (IW-86). */
    open fun blendAt(x: Float, y: Float, z: Float): Float = blend

    /** Maximum possible blend radius for grid padding. */
    open val maxBlend: Float get() = blend

    /** How far outside its box this solid can change the field. */
    fun pad(step: Float) = maxBlend + step * 3

    fun span(axis: Int, a: Float, b: Float) {
        lo[axis] = min(a, b); hi[axis] = max(a, b)
    }
}

/** Smooth Catmull-Rom capsule chain for non-organic curved limbs (e.g. hooks, ribbons, abstract coils, IW-72). */
internal class CurvedLimb(n: FloatArray, minRadius: Float, blend: Float, mirror: Boolean) : Shape(blend, mirror) {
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

internal class Segment(n: FloatArray, a: Int, b: Int, minRadius: Float, blend: Float, mirror: Boolean) :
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

internal class Ellipsoid(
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
            val mx = (f.e1x + f.e2x) * 0.5f; val my = (f.e1y + f.e2y) * 0.5f; val mz = (f.e1z + f.e2z) * 0.5f
            // 1. Subtle eye-socket recesses behind each eye along its actual look axis so eyes nestle under the brow.
            val sockBack = if (f.sideEyed) er * 0.18f else er * 0.20f
            val sockRad = if (f.sideEyed) er * 0.80f else er * 0.82f
            for (side in 0..1) {
                val ex = if (side == 0) f.e1x else f.e2x
                val ey = if (side == 0) f.e1y else f.e2y
                val ez = if (side == 0) f.e1z else f.e2z
                val lx = if (side == 0) f.e1lx else f.e2lx
                val ly = if (side == 0) f.e1ly else f.e2ly
                val lz = if (side == 0) f.e1lz else f.e2lz
                val sx = x - (ex - lx * sockBack)
                val sy = y - (ey - ly * sockBack)
                val sz = z - (ez - lz * sockBack)
                val sockD = sqrt(sx * sx + sy * sy + sz * sz) - sockRad
                d = smoothMax(d, -sockD, er * 0.55f)
            }
            // 2. Arched brow ridges above each eye; on side-eyed heads they sweep forward to meet at the midline glabella (IW-86).
            val browR = er * (if (f.sideEyed) 0.30f else 0.30f)
            val innerLift = -f.browTilt * er * 0.16f
            val outerLift = f.browTilt * er * 0.10f
            val glabellaFwd = if (f.sideEyed) min(f.eyeSpread * 0.34f, min(rx, rz) * 0.52f) else er * 0.06f
            for (side in 0..1) {
                val ex = if (side == 0) f.e1x else f.e2x
                val ey = if (side == 0) f.e1y else f.e2y
                val ez = if (side == 0) f.e1z else f.e2z
                val sgn = if (side == 0) -1f else 1f
                val ax: Float; val ay: Float; val az: Float
                if (f.sideEyed) {
                    ax = mx + f.fx * glabellaFwd + f.ux * (er * 0.85f + innerLift) + f.rx * sgn * er * 0.22f
                    ay = my + f.fy * glabellaFwd + f.uy * (er * 0.85f + innerLift) + f.ry * sgn * er * 0.22f
                    az = mz + f.fz * glabellaFwd + f.uz * (er * 0.85f + innerLift) + f.rz * sgn * er * 0.22f
                } else {
                    ax = ex - f.rx * sgn * er * 0.85f + f.ux * (er * 1.15f + innerLift) + f.fx * er * 0.06f
                    ay = ey - f.ry * sgn * er * 0.85f + f.uy * (er * 1.15f + innerLift) + f.fy * er * 0.06f
                    az = ez - f.rz * sgn * er * 0.85f + f.uz * (er * 1.15f + innerLift) + f.fz * er * 0.06f
                }
                val bx = ex + f.rx * sgn * er * (if (f.sideEyed) 0.25f else 1.05f) + f.ux * (er * 1.02f + outerLift) - f.fx * er * 0.04f
                val by = ey + f.ry * sgn * er * (if (f.sideEyed) 0.25f else 1.05f) + f.uy * (er * 1.02f + outerLift) - f.fy * er * 0.04f
                val bz = ez + f.rz * sgn * er * (if (f.sideEyed) 0.25f else 1.05f) + f.uz * (er * 1.02f + outerLift) - f.fz * er * 0.04f
                val bd = capsule(x, y, z, ax, ay, az, bx, by, bz, browR, browR * 0.85f)
                d = smoothMin(d, bd, er * 0.44f)
            }
            if (f.sideEyed) {
                // 3b. Brow-to-muzzle architectural planes for side-eyed heads (bird, fish, elephant, stag, etc., IW-86):
                // gentle lateral lore bevels ahead of each eye + flush central dorsal bridge leading smoothly to muzzle/beak.
                val loreR = max(er * 0.68f, f.eyeSpread * 0.18f)
                for (side in 0..1) {
                    val sgn = if (side == 0) -1f else 1f
                    val lcx = mx + f.rx * sgn * (f.eyeSpread * 0.34f) + f.fx * (glabellaFwd * 0.95f + loreR * 0.65f) - f.ux * (er * 0.25f)
                    val lcy = my + f.ry * sgn * (f.eyeSpread * 0.34f) + f.fy * (glabellaFwd * 0.95f + loreR * 0.65f) - f.uy * (er * 0.25f)
                    val lcz = mz + f.rz * sgn * (f.eyeSpread * 0.34f) + f.fz * (glabellaFwd * 0.95f + loreR * 0.65f) - f.uz * (er * 0.25f)
                    val ld = sqrt((x - lcx) * (x - lcx) + (y - lcy) * (y - lcy) + (z - lcz) * (z - lcz)) - loreR
                    d = smoothMax(d, -ld, er * 0.68f)
                }
                val bridgeDrop = min(f.eyeSpread * 0.52f, ry * 0.62f)
                val bridgeFwdA = glabellaFwd * 0.82f
                val bridgeFwdB = min(f.eyeSpread * 0.42f, min(rx, rz) * 0.68f)
                val bAx = mx + f.fx * bridgeFwdA + f.ux * (er * 0.45f)
                val bAy = my + f.fy * bridgeFwdA + f.uy * (er * 0.45f)
                val bAz = mz + f.fz * bridgeFwdA + f.uz * (er * 0.45f)
                val bBx = mx + f.fx * bridgeFwdB - f.ux * bridgeDrop
                val bBy = my + f.fy * bridgeFwdB - f.uy * bridgeDrop
                val bBz = mz + f.fz * bridgeFwdB - f.uz * bridgeDrop
                val brR = max(er * 0.34f, f.eyeSpread * 0.12f)
                val bridgeD = capsule(x, y, z, bAx, bAy, bAz, bBx, bBy, bBz, brR * 0.85f, brR * 1.05f)
                d = smoothMin(d, bridgeD, er * 0.55f)
                // On snoutless side-eyed heads (e.g. fish), form a subtle midline upper-lip contour flush with the front.
                if (!f.hasSnout) {
                    val lipHalf = f.eyeSpread * 0.20f
                    val lipY = -bridgeDrop * 0.96f
                    val lipFwd = bridgeFwdB + brR * 0.22f
                    val lipD = capsule(
                        x, y, z,
                        mx + f.fx * lipFwd - f.rx * lipHalf + f.ux * lipY,
                        my + f.fy * lipFwd - f.ry * lipHalf + f.uy * lipY,
                        mz + f.fz * lipFwd - f.rz * lipHalf + f.uz * lipY,
                        mx + f.fx * lipFwd + f.rx * lipHalf + f.ux * lipY,
                        my + f.fy * lipFwd + f.ry * lipHalf + f.uy * lipY,
                        mz + f.fz * lipFwd + f.rz * lipHalf + f.uz * lipY,
                        brR * 0.52f, brR * 0.52f,
                    )
                    d = smoothMin(d, lipD, er * 0.48f)
                }
            } else if (!f.hasSnout) {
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
                val nAx = mx + f.ux * er * 0.22f - f.fx * er * 0.15f
                val nAy = my + f.uy * er * 0.22f - f.fy * er * 0.15f
                val nAz = mz + f.uz * er * 0.22f - f.fz * er * 0.15f
                val nLen = f.eyeSpread * 0.44f
                val nBx = mx - f.ux * nLen + f.fx * er * 0.56f
                val nBy = my - f.uy * nLen + f.fy * er * 0.56f
                val nBz = mz - f.uz * nLen + f.fz * er * 0.56f
                val noseD = capsule(x, y, z, nAx, nAy, nAz, nBx, nBy, nBz, er * 0.26f, er * 0.34f)
                d = smoothMin(d, noseD, er * 0.28f)
            }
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

internal class RoundBox(b: Box, minRadius: Float) : Shape(b.blend, b.mirror) {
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

internal class Shapes(val solids: List<Shape>, val cuts: List<Shape>, val ordered: List<Pair<Shape, Boolean>>)

/**
 * Encloses everything the solids can change, however much their blends add up, so the outermost
 * layers always stay outside and the surface is never cut open. Cuts only remove, so they do not count.
 */
internal class Grid(s: Shapes, step: Float) {
    val ox = s.solids.minOf { it.lo[0] - it.pad(step) } - step * 2
    val oy = s.solids.minOf { it.lo[1] - it.pad(step) } - step * 2
    val zero = ceil(-s.solids.minOf { (if (it.mirror) min(it.lo[2], -it.hi[2]) else it.lo[2]) - it.pad(step) } / step).toInt() + 2
    val nx = floor((s.solids.maxOf { it.hi[0] + it.pad(step) } - ox) / step).toInt() + 2
    val ny = floor((s.solids.maxOf { it.hi[1] + it.pad(step) } - oy) / step).toInt() + 2
    val nz = zero + floor(s.solids.maxOf { (if (it.mirror) max(it.hi[2], -it.lo[2]) else it.hi[2]) + it.pad(step) } / step).toInt() + 2
    val cells = nx.toDouble() * ny * nz
}

internal fun smoothMin(a: Float, b: Float, k: Float): Float {
    val h = max(k - abs(a - b), 0f) / k
    return min(a, b) - h * h * k * 0.25f
}
internal fun smoothMax(a: Float, b: Float, k: Float): Float = -smoothMin(-a, -b, k)
