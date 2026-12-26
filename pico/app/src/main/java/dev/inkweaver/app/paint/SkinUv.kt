package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.Curve
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LegGuard
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.SkinPattern
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Part-axis metric UV projection for `PaintTexture.SKIN` meshes (IW-60).
 *
 * Replaces per-triangle dominant-axis switching (`Surface.addMetric`) with one consistent cylindrical/spherical
 * projection per body part (`Limb`, `Ball`, `Box`), keeping pattern scale in metres and placing wrap seams only
 * along the belly (horizontal limbs) or back (upright limbs, balls, boxes). Triangles crossing `+-pi` unwrap
 * smoothly by `+tiles`, and integer tile counts keep wrap edges continuous for every skin pattern.
 */
internal object SkinUv {
    private const val TAU = (2.0 * PI).toFloat()

    /** One concrete mirrored shape owned by a single projection function. */
    sealed class Shape {
        abstract val tiles: Int
        abstract val centerX: Float
        abstract val centerY: Float
        abstract val centerZ: Float
        abstract val partRadius: Float
        abstract val isAppendage: Boolean
        open val color: Int? get() = null
        open val pattern: SkinPattern? get() = null
        open val blend: Float get() = 0.12f
        /** True only for crisp geometric boxes; organic balls and limbs blend softly along the coat (IW-107b). */
        open val crispBoundary: Boolean get() = false
        abstract val minY: Float
        abstract val maxY: Float
        abstract fun distance(px: Float, py: Float, pz: Float): Float
        abstract fun project(px: Float, py: Float, pz: Float, out: FloatArray)
        /** Sign (+1 or -1) so `pv * sign` flows proximal-to-distal on appendages and head-to-tail on spines. */
        open fun flowAxisSign(frontX: Float, frontZ: Float, coreX: Float, coreY: Float, coreZ: Float): Float = 1f
        /** 0 at proximal root, 1 at distal tip for appendages; 0 for body/torso shapes. */
        open fun distalFraction(px: Float, py: Float, pz: Float, coreX: Float, coreY: Float, coreZ: Float): Float = 0f
        /** True when [u] wraps periodically over [tiles] (all cylindrical/spherical shapes). */
        open val wrapsU: Boolean get() = true
        /** True when [v] runs along a limb/shaft/spine axis (used for directional brush strokes, IW-81). */
        open val isLimbAxis: Boolean get() = false
        /** True near a spherical pole or thin limb axis where triangle edges naturally wrap wide angles. */
        open fun nearSingularity(px: Float, py: Float, pz: Float): Boolean = false
    }

    private class LimbShape(
        val ax: FloatArray, val ay: FloatArray, val az: FloatArray,
        val ar: FloatArray, val cumS: FloatArray,
        val tx: FloatArray, val ty: FloatArray, val tz: FloatArray,
        val nx: FloatArray, val ny: FloatArray, val nz: FloatArray,
        val bx: FloatArray, val by: FloatArray, val bz: FloatArray,
        override val tiles: Int,
        override val isAppendage: Boolean = true,
        override val color: Int? = null,
        override val pattern: SkinPattern? = null,
        override val blend: Float = 0.12f,
    ) : Shape() {
        override val crispBoundary: Boolean get() = false
        override val centerX: Float = ax.average().toFloat()
        override val centerY: Float = ay.average().toFloat()
        override val centerZ: Float = az.average().toFloat()
        override val partRadius: Float = ar.average().toFloat()
        override val minY: Float = (0 until ay.size).minOf { ay[it] - ar[it] }
        override val maxY: Float = (0 until ay.size).maxOf { ay[it] + ar[it] }
        override val isLimbAxis: Boolean get() = true

        override fun flowAxisSign(frontX: Float, frontZ: Float, coreX: Float, coreY: Float, coreZ: Float): Float {
            val last = ax.size - 1
            if (isAppendage) {
                val dStart = (ax[0] - coreX) * (ax[0] - coreX) + (ay[0] - coreY) * (ay[0] - coreY) + (az[0] - coreZ) * (az[0] - coreZ)
                val dEnd = (ax[last] - coreX) * (ax[last] - coreX) + (ay[last] - coreY) * (ay[last] - coreY) + (az[last] - coreZ) * (az[last] - coreZ)
                return if (dEnd >= dStart) 1f else -1f
            }
            val dx = ax[last] - ax[0]
            val dz = az[last] - az[0]
            // Spine flow runs head-to-tail (opposite the front vector).
            return if (dx * (-frontX) + dz * (-frontZ) >= 0f) 1f else -1f
        }

        override fun distalFraction(px: Float, py: Float, pz: Float, coreX: Float, coreY: Float, coreZ: Float): Float {
            if (!isAppendage) return 0f
            val totalLen = cumS.last()
            if (totalLen < 1e-4f) return 0f
            var bestSeg = 0; var bestT = 0f; var bestD2 = Float.MAX_VALUE
            for (i in 0 until ax.size - 1) {
                val dx = ax[i + 1] - ax[i]; val dy = ay[i + 1] - ay[i]; val dz = az[i + 1] - az[i]
                val l2 = dx * dx + dy * dy + dz * dz
                val t = if (l2 < 1e-8f) 0f else (((px - ax[i]) * dx + (py - ay[i]) * dy + (pz - az[i]) * dz) / l2).coerceIn(0f, 1f)
                val qx = px - (ax[i] + dx * t); val qy = py - (ay[i] + dy * t); val qz = pz - (az[i] + dz * t)
                val d2 = qx * qx + qy * qy + qz * qz
                if (d2 < bestD2) { bestD2 = d2; bestSeg = i; bestT = t }
            }
            val s = (cumS[bestSeg] + (cumS[bestSeg + 1] - cumS[bestSeg]) * bestT) / totalLen
            val dStart = (ax[0] - coreX) * (ax[0] - coreX) + (ay[0] - coreY) * (ay[0] - coreY) + (az[0] - coreZ) * (az[0] - coreZ)
            val last = ax.size - 1
            val dEnd = (ax[last] - coreX) * (ax[last] - coreX) + (ay[last] - coreY) * (ay[last] - coreY) + (az[last] - coreZ) * (az[last] - coreZ)
            return if (dEnd >= dStart) s else (1f - s)
        }
        override fun distance(px: Float, py: Float, pz: Float): Float {
            var best = Float.MAX_VALUE
            for (i in 0 until ax.size - 1) {
                val dx = ax[i + 1] - ax[i]; val dy = ay[i + 1] - ay[i]; val dz = az[i + 1] - az[i]
                val l2 = dx * dx + dy * dy + dz * dz
                val t = if (l2 < 1e-8f) 0f else (((px - ax[i]) * dx + (py - ay[i]) * dy + (pz - az[i]) * dz) / l2).coerceIn(0f, 1f)
                val qx = px - (ax[i] + dx * t); val qy = py - (ay[i] + dy * t); val qz = pz - (az[i] + dz * t)
                val r = ar[i] + (ar[i + 1] - ar[i]) * t
                val d = sqrt(qx * qx + qy * qy + qz * qz) - r
                if (d < best) best = d
            }
            return best
        }

        override fun project(px: Float, py: Float, pz: Float, out: FloatArray) {
            var bestSeg = 0
            var bestT = 0f
            var bestD2 = Float.MAX_VALUE
            for (i in 0 until ax.size - 1) {
                val dx = ax[i + 1] - ax[i]; val dy = ay[i + 1] - ay[i]; val dz = az[i + 1] - az[i]
                val l2 = dx * dx + dy * dy + dz * dz
                val t = if (l2 < 1e-8f) 0f else (((px - ax[i]) * dx + (py - ay[i]) * dy + (pz - az[i]) * dz) / l2).coerceIn(0f, 1f)
                val qx = px - (ax[i] + dx * t); val qy = py - (ay[i] + dy * t); val qz = pz - (az[i] + dz * t)
                val d2 = qx * qx + qy * qy + qz * qz
                if (d2 < bestD2) { bestD2 = d2; bestSeg = i; bestT = t }
            }
            val i = bestSeg
            val qx = px - (ax[i] + (ax[i + 1] - ax[i]) * bestT)
            val qy = py - (ay[i] + (ay[i + 1] - ay[i]) * bestT)
            val qz = pz - (az[i] + (az[i + 1] - az[i]) * bestT)
            val cn = qx * nx[i] + qy * ny[i] + qz * nz[i]
            val cb = qx * bx[i] + qy * by[i] + qz * bz[i]
            val theta = atan2(cb, cn)
            // Extend axial coordinate smoothly onto rounded start/end caps so cap triangles keep non-zero UV area (IW-90).
            var s = cumS[i] + (cumS[i + 1] - cumS[i]) * bestT
            if (i == 0 && bestT <= 0f) {
                val ex = px - ax[0]; val ey = py - ay[0]; val ez = pz - az[0]
                s += ex * tx[0] + ey * ty[0] + ez * tz[0]
            } else if (i == ax.size - 2 && bestT >= 1f) {
                val last = ax.size - 1
                val ex = px - ax[last]; val ey = py - ay[last]; val ez = pz - az[last]
                s += ex * tx[i] + ey * ty[i] + ez * tz[i]
            }
            out[0] = (theta / TAU) * tiles
            out[1] = s
        }
    }

    private class BallShape(
        val cx: Float, val cy: Float, val cz: Float,
        val rx: Float, val ry: Float, val rz: Float,
        val fx: Float, val fz: Float,
        val sx: Float, val sz: Float,
        val arcR: Float,
        override val tiles: Int,
        val isBox: Boolean = false,
        override val color: Int? = null,
        override val pattern: SkinPattern? = null,
        override val blend: Float = 0.12f,
    ) : Shape() {
        override val crispBoundary: Boolean get() = isBox
        override val centerX: Float get() = cx
        override val centerY: Float get() = cy
        override val centerZ: Float get() = cz
        override val partRadius: Float get() = (rx + ry + rz) / 3f
        override val minY: Float get() = cy - ry
        override val maxY: Float get() = cy + ry
        override val isAppendage: Boolean get() = false
        override fun distance(px: Float, py: Float, pz: Float): Float {
            val dx = px - cx; val dy = py - cy; val dz = pz - cz
            if (isBox) {
                val qx = abs(dx) - rx; val qy = abs(dy) - ry; val qz = abs(dz) - rz
                val ox = max(qx, 0f); val oy = max(qy, 0f); val oz = max(qz, 0f)
                return sqrt(ox * ox + oy * oy + oz * oz) + min(max(qx, max(qy, qz)), 0f)
            }
            val d = sqrt(dx * dx + dy * dy + dz * dz)
            val k = sqrt(dx * dx / (rx * rx) + dy * dy / (ry * ry) + dz * dz / (rz * rz))
            return if (k < 1e-4f) -min(rx, min(ry, rz)) else d * (1f - 1f / k)
        }

        override fun project(px: Float, py: Float, pz: Float, out: FloatArray) {
            val dx = px - cx; val dy = py - cy; val dz = pz - cz
            val df = dx * fx + dz * fz
            val ds = dx * sx + dz * sz
            val theta = atan2(ds, df)
            val phi = atan2(dy, hypot(df, ds))
            out[0] = (theta / TAU) * tiles
            out[1] = phi * arcR
        }

        override fun nearSingularity(px: Float, py: Float, pz: Float): Boolean {
            val dx = px - cx; val dy = py - cy; val dz = pz - cz
            val h = hypot(dx * fx + dz * fz, dx * sx + dz * sz)
            return abs(atan2(dy, h)) > 1.15f
        }
    }

    private class PlaneShape(
        val ox: Float, val oy: Float, val oz: Float,
        val ux: Float, val uy: Float, val uz: Float,
        val vx: Float, val vy: Float, val vz: Float,
    ) : Shape() {
        override val tiles: Int = 1
        override val centerX: Float get() = ox
        override val centerY: Float get() = oy
        override val centerZ: Float get() = oz
        override val partRadius: Float get() = 0.25f
        override val minY: Float get() = oy - 0.25f
        override val maxY: Float get() = oy + 0.25f
        override val isAppendage: Boolean get() = false
        override val wrapsU: Boolean = false
        override fun distance(px: Float, py: Float, pz: Float): Float = 0f
        override fun project(px: Float, py: Float, pz: Float, out: FloatArray) {
            val dx = px - ox; val dy = py - oy; val dz = pz - oz
            out[0] = dx * ux + dy * uy + dz * uz
            out[1] = dx * vx + dy * vy + dz * vz
        }
    }

    /** Builds concrete projection shapes for [parts], oriented so seams sit on the belly or back relative to [frontAngle]. */
    fun shapes(parts: List<Part>, frontAngle: Float, organic: Boolean = true): List<Shape> {
        val fx = cos(frontAngle); val fz = sin(frontAngle)
        val sx = -fz; val sz = fx
        var bodyMaxR = 0f
        for (p in parts) {
            if (p.mirror) continue
            val r = when (p) {
                is Limb -> if (p.move == null) {
                    var m = 0f; var i = 3; while (i < p.nodes.size) { if (p.nodes[i] > m) m = p.nodes[i]; i += 4 }; m
                } else 0f
                is Ball -> if (!p.cut) (p.radii.x + p.radii.y + p.radii.z) / 3f else 0f
                is Box -> (p.half.x + p.half.y + p.half.z) / 3f
            }
            if (r > bodyMaxR) bodyMaxR = r
        }
        val out = ArrayList<Shape>()
        for (p in parts) {
            val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
            when (p) {
                is Limb -> {
                    val nodes = Curve.resampleLimb(p.nodes, p.move, isLeg = LegGuard.isLeg(p), organic = organic)
                    val count = nodes.size / 4
                    if (count < 2) continue
                    for (side in sides) {
                        val ax = FloatArray(count) { nodes[it * 4] }
                        val ay = FloatArray(count) { nodes[it * 4 + 1] }
                        val az = FloatArray(count) { nodes[it * 4 + 2] * side }
                        val ar = FloatArray(count) { nodes[it * 4 + 3].coerceAtLeast(0.02f) }
                        val segs = count - 1
                        val cumS = FloatArray(count)
                        val tx = FloatArray(segs); val ty = FloatArray(segs); val tz = FloatArray(segs)
                        for (i in 0 until segs) {
                            val dx = ax[i + 1] - ax[i]; val dy = ay[i + 1] - ay[i]; val dz = az[i + 1] - az[i]
                            val l = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-5f)
                            tx[i] = dx / l; ty[i] = dy / l; tz[i] = dz / l
                            cumS[i + 1] = cumS[i] + l
                        }
                        // Parallel-transport frame along the limb so the wrap seam never twists.
                        val nx = FloatArray(segs); val ny = FloatArray(segs); val nz = FloatArray(segs)
                        val bx = FloatArray(segs); val by = FloatArray(segs); val bz = FloatArray(segs)
                        val refX: Float; val refY: Float; val refZ: Float
                        if (abs(ty[0]) < 0.7f) {
                            // Horizontal/sloped limb: seam (theta=+-pi) lies under the belly (-Y).
                            refX = 0f; refY = 1f; refZ = 0f
                        } else {
                            // Vertical limb (legs, neck): seam (theta=+-pi) lies on the back (-front).
                            refX = fx; refY = 0f; refZ = fz
                        }
                        val dot0 = refX * tx[0] + refY * ty[0] + refZ * tz[0]
                        var n0x = refX - dot0 * tx[0]; var n0y = refY - dot0 * ty[0]; var n0z = refZ - dot0 * tz[0]
                        var n0l = sqrt(n0x * n0x + n0y * n0y + n0z * n0z)
                        if (n0l < 1e-4f) {
                            n0x = -tz[0]; n0y = 0f; n0z = tx[0]
                            n0l = sqrt(n0x * n0x + n0z * n0z).coerceAtLeast(1e-4f)
                        }
                        nx[0] = n0x / n0l; ny[0] = n0y / n0l; nz[0] = n0z / n0l
                        bx[0] = ty[0] * nz[0] - tz[0] * ny[0]
                        by[0] = tz[0] * nx[0] - tx[0] * nz[0]
                        bz[0] = tx[0] * ny[0] - ty[0] * nx[0]
                        for (i in 1 until segs) {
                            // Shortest-arc rotation transporting N[i-1] from T[i-1] to T[i].
                            val px = tx[i - 1]; val py = ty[i - 1]; val pz = tz[i - 1]
                            val cx = tx[i]; val cy = ty[i]; val cz = tz[i]
                            val d = (px * cx + py * cy + pz * cz).coerceIn(-1f, 1f)
                            var vx = nx[i - 1]; var vy = ny[i - 1]; var vz = nz[i - 1]
                            if (d < 0.9999f && d > -0.9999f) {
                                val rx = py * cz - pz * cy; val ry = pz * cx - px * cz; val rz = px * cy - py * cx
                                val k = 1f / (1f + d)
                                val rdx = ry * vz - rz * vy; val rdy = rz * vx - rx * vz; val rdz = rx * vy - ry * vx
                                vx += rdx + (ry * rdz - rz * rdy) * k
                                vy += rdy + (rz * rdx - rx * rdz) * k
                                vz += rdz + (rx * rdy - ry * rdx) * k
                            }
                            val proj = vx * cx + vy * cy + vz * cz
                            vx -= proj * cx; vy -= proj * cy; vz -= proj * cz
                            val vl = sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(1e-5f)
                            nx[i] = vx / vl; ny[i] = vy / vl; nz[i] = vz / vl
                            bx[i] = cy * nz[i] - cz * ny[i]
                            by[i] = cz * nx[i] - cx * nz[i]
                            bz[i] = cx * ny[i] - cy * nx[i]
                        }
                        val meanR = ar.average().toFloat()
                        val maxR = ar.maxOrNull() ?: meanR
                        val length = cumS[segs]
                        // A short thick torso facing the viewer looks straight down a barrel if wrapped around its own axis;
                        // wrap it upright around +Y (seam on the back) so chest and face show clean square tiles with no pinwheel.
                        if (maxR >= 0.25f && length < maxR * 6f) {
                            var cx = 0f; var cy = 0f; var cz = 0f
                            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
                            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
                            var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
                            for (k in 0 until count) {
                                cx += ax[k]; cy += ay[k]; cz += az[k]
                                minX = min(minX, ax[k] - ar[k]); maxX = max(maxX, ax[k] + ar[k])
                                minY = min(minY, ay[k] - ar[k]); maxY = max(maxY, ay[k] + ar[k])
                                minZ = min(minZ, az[k] - ar[k]); maxZ = max(maxZ, az[k] + ar[k])
                            }
                            cx /= count; cy /= count; cz /= count
                            val rx = ((maxX - minX) * 0.5f).coerceAtLeast(0.02f)
                            val ry = ((maxY - minY) * 0.5f).coerceAtLeast(0.02f)
                            val rz = ((maxZ - minZ) * 0.5f).coerceAtLeast(0.02f)
                            val horizR = sqrt((rx * rx + rz * rz) * 0.5f)
                            val tiles = max(1, (TAU * horizR + 0.5f).toInt())
                            out += BallShape(cx, cy, cz, rx, ry, rz, fx, fz, sx, sz, max(ry, horizR), tiles, color = p.color, pattern = p.pattern, blend = p.blend)
                        } else {
                            val tiles = max(1, (TAU * meanR + 0.5f).toInt())
                            // A mirrored limb, moving limb, or thin branch is an appendage; the main central spine stays torso/body
                            // even on slender beings (IW-107b).
                            val appendage = p.mirror || p.move != null || (maxR < 0.28f && maxR < bodyMaxR * 0.65f)
                            out += LimbShape(ax, ay, az, ar, cumS, tx, ty, tz, nx, ny, nz, bx, by, bz, tiles, isAppendage = appendage, color = p.color, pattern = p.pattern, blend = p.blend)
                        }
                    }
                }
                is Ball -> if (!p.cut) for (side in sides) {
                    val rx = p.radii.x.coerceAtLeast(0.02f)
                    val ry = p.radii.y.coerceAtLeast(0.02f)
                    val rz = p.radii.z.coerceAtLeast(0.02f)
                    val horizR = sqrt((rx * rx + rz * rz) * 0.5f)
                    val tiles = max(1, (TAU * horizR + 0.5f).toInt())
                    out += BallShape(p.center.x, p.center.y, p.center.z * side, rx, ry, rz, fx, fz, sx, sz, max(ry, horizR), tiles, color = p.color, pattern = p.pattern, blend = p.blend)
                }
                is Box -> for (side in sides) {
                    val rx = p.half.x.coerceAtLeast(0.02f)
                    val ry = p.half.y.coerceAtLeast(0.02f)
                    val rz = p.half.z.coerceAtLeast(0.02f)
                    val horizR = sqrt((rx * rx + rz * rz) * 0.5f)
                    val tiles = max(1, (TAU * horizR + 0.5f).toInt())
                    out += BallShape(p.center.x, p.center.y, p.center.z * side, rx, ry, rz, fx, fz, sx, sz, max(ry, horizR), tiles, isBox = true, color = p.color, pattern = p.pattern, blend = p.blend)
                }
            }
        }
        return out
    }

    /** Assigns one [Shape] index to each triangle by majority vote of vertex ownership (centroid tie-break). */
    fun assignTriangleParts(positions: FloatArray, indices: IntArray, partShapes: List<Shape>): IntArray {
        val vc = positions.size / 3
        val vPart = IntArray(vc) { v ->
            val px = positions[v * 3]; val py = positions[v * 3 + 1]; val pz = positions[v * 3 + 2]
            var best = 0; var bestD = Float.MAX_VALUE
            for (i in partShapes.indices) {
                val d = partShapes[i].distance(px, py, pz)
                if (d < bestD) { bestD = d; best = i }
            }
            best
        }
        val tc = indices.size / 3
        return IntArray(tc) { t ->
            val a = vPart[indices[t * 3]]
            val b = vPart[indices[t * 3 + 1]]
            val c = vPart[indices[t * 3 + 2]]
            when {
                a == b || a == c -> a
                b == c -> b
                else -> {
                    val i0 = indices[t * 3] * 3; val i1 = indices[t * 3 + 1] * 3; val i2 = indices[t * 3 + 2] * 3
                    val mx = (positions[i0] + positions[i1] + positions[i2]) / 3f
                    val my = (positions[i0 + 1] + positions[i1 + 1] + positions[i2 + 1]) / 3f
                    val mz = (positions[i0 + 2] + positions[i1 + 2] + positions[i2 + 2]) / 3f
                    val da = partShapes[a].distance(mx, my, mz)
                    val db = partShapes[b].distance(mx, my, mz)
                    val dc = partShapes[c].distance(mx, my, mz)
                    if (da <= db && da <= dc) a else if (db <= dc) b else c
                }
            }
        }
    }

    /**
     * Emits a body sculpture mesh into [out] using one consistent projection per part from [partShapes].
     * Returns the assigned part index per triangle for testing.
     */
    fun addTo(out: BatchBuffer, positions: FloatArray, indices: IntArray, paint: Paint, partShapes: List<Shape>): IntArray {
        if (partShapes.isEmpty()) return IntArray(0)
        val triPart = assignTriangleParts(positions, indices, partShapes)
        val uvScratch = FloatArray(2)
        val uArr = FloatArray(3); val vArr = FloatArray(3)
        // Deduplicate vertices by (origVert, partId, seamShift) so split vertices never detach during skinning.
        val map = HashMap<Long, Int>(positions.size / 2)
        for (t in triPart.indices) {
            val pid = triPart[t]
            val shape = partShapes[pid]
            val tiles = shape.tiles
            val halfTiles = tiles * 0.5f
            val base = t * 3
            for (c in 0..2) {
                val vi = indices[base + c]
                shape.project(positions[vi * 3], positions[vi * 3 + 1], positions[vi * 3 + 2], uvScratch)
                uArr[c] = uvScratch[0]; vArr[c] = uvScratch[1]
            }
            val uMin = min(uArr[0], min(uArr[1], uArr[2]))
            val uMax = max(uArr[0], max(uArr[1], uArr[2]))
            val unwrap = shape.wrapsU && (uMax - uMin > halfTiles)
            val corner = IntArray(3) { c ->
                val vi = indices[base + c]
                var shift = 0
                if (unwrap && c > 0) {
                    val d = uArr[c] - uArr[0]
                    if (d > halfTiles) shift = -1 else if (d < -halfTiles) shift = 1
                }
                val uu = uArr[c] + shift * tiles
                val key = (vi.toLong() shl 20) or (pid.toLong() shl 2) or (shift + 1).toLong()
                map.getOrPut(key) { out.vertex(positions, vi, uu, vArr[c], paint) }
            }
            out.triangle(corner[0], corner[1], corner[2])
        }
        return triPart
    }

    /**
     * Emits a skinned detail mesh (such as a feathered wing fan) into [out] using one fixed planar basis per
     * connected component so no triangle inside a piece switches projection axis.
     */
    fun addDetailTo(out: BatchBuffer, positions: FloatArray, normals: FloatArray, indices: IntArray, paint: Paint) {
        val vc = positions.size / 3
        val parent = IntArray(vc) { it }
        fun find(x0: Int): Int {
            var x = x0
            while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
            return x
        }
        fun union(a: Int, b: Int) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }
        for (t in indices.indices step 3) {
            val a = indices[t]; val b = indices[t + 1]; val c = indices[t + 2]
            if (a < vc && b < vc && c < vc) { union(a, b); union(a, c) }
        }
        val compN = HashMap<Int, FloatArray>()
        val compO = HashMap<Int, FloatArray>()
        for (v in 0 until vc) {
            val r = find(v)
            val n = compN.getOrPut(r) { FloatArray(3) }
            val o = compO.getOrPut(r) { floatArrayOf(positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2]) }
            n[0] += normals[v * 3]; n[1] += normals[v * 3 + 1]; n[2] += normals[v * 3 + 2]
            if (positions[v * 3] < o[0]) o[0] = positions[v * 3]
            if (positions[v * 3 + 1] < o[1]) o[1] = positions[v * 3 + 1]
            if (positions[v * 3 + 2] < o[2]) o[2] = positions[v * 3 + 2]
        }
        val compPlane = HashMap<Int, PlaneShape>(compN.size)
        for ((r, n) in compN) {
            val l = sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2])
            val nx = if (l > 1e-4f) n[0] / l else 0f
            val ny = if (l > 1e-4f) n[1] / l else 0f
            val nz = if (l > 1e-4f) n[2] / l else 1f
            // Build orthonormal plane basis (U, V) perpendicular to component mean normal.
            val ax = if (abs(ny) < 0.8f) 0f else 1f
            val ay = if (abs(ny) < 0.8f) 1f else 0f
            val ux0 = ay * nz; val uy0 = -ax * nz; val uz0 = ax * ny - ay * nx
            val ul = sqrt(ux0 * ux0 + uy0 * uy0 + uz0 * uz0).coerceAtLeast(1e-5f)
            val ux = ux0 / ul; val uy = uy0 / ul; val uz = uz0 / ul
            val vx = ny * uz - nz * uy; val vy = nz * ux - nx * uz; val vz = nx * uy - ny * ux
            val o = compO[r]!!
            compPlane[r] = PlaneShape(o[0], o[1], o[2], ux, uy, uz, vx, vy, vz)
        }
        val uv = FloatArray(2)
        val base = out.vertexCount
        for (v in 0 until vc) {
            val plane = compPlane[find(v)]!!
            plane.project(positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2], uv)
            out.vertex(positions, v, uv[0], uv[1], paint)
        }
        for (t in indices.indices step 3) out.triangle(base + indices[t], base + indices[t + 1], base + indices[t + 2])
    }

    /** Convenience for [PaintedWorld] using a [FormDesign]'s parts and body-front angle. */
    fun shapesFor(design: FormDesign): List<Shape> = shapes(design.parts, BodyFront.angle(design), organic = design.kind == DesignKind.CREATURE)
}
