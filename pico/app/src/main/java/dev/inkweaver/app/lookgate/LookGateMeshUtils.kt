package dev.inkweaver.app.lookgate

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin triangle mesh container ready for unit testing and conversion to PICO [MeshModel].
 * - `positions`: 3 floats per vertex
 * - `normals`: 3 floats per vertex
 * - `uvs`: 2 floats per vertex
 * - `colors`: optional 4 floats per vertex (r, g, b, a)
 * - `indices`: 3 ints per triangle
 */
class PaintedMesh(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val colors: FloatArray? = null,
    val indices: IntArray,
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3

    fun withColors(newColors: FloatArray?): PaintedMesh =
        PaintedMesh(positions, normals, uvs, newColors, indices)

    fun transformed(
        offset: V3 = V3.ZERO,
        yawRad: Float = 0f,
        scale: V3 = V3(1f, 1f, 1f),
    ): PaintedMesh {
        val c = cos(yawRad)
        val s = sin(yawRad)
        val vc = vertexCount
        val outPos = FloatArray(vc * 3)
        val outNrm = FloatArray(vc * 3)
        val invSx = if (kotlin.math.abs(scale.x) > 1e-6f) 1f / scale.x else 1f
        val invSy = if (kotlin.math.abs(scale.y) > 1e-6f) 1f / scale.y else 1f
        val invSz = if (kotlin.math.abs(scale.z) > 1e-6f) 1f / scale.z else 1f
        for (i in 0 until vc) {
            val px = positions[i * 3] * scale.x
            val py = positions[i * 3 + 1] * scale.y
            val pz = positions[i * 3 + 2] * scale.z
            outPos[i * 3] = px * c + pz * s + offset.x
            outPos[i * 3 + 1] = py + offset.y
            outPos[i * 3 + 2] = -px * s + pz * c + offset.z

            val nx = normals[i * 3] * invSx
            val ny = normals[i * 3 + 1] * invSy
            val nz = normals[i * 3 + 2] * invSz
            val rx = nx * c + nz * s
            val ry = ny
            val rz = -nx * s + nz * c
            val len = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-6f)
            outNrm[i * 3] = rx / len
            outNrm[i * 3 + 1] = ry / len
            outNrm[i * 3 + 2] = rz / len
        }
        return PaintedMesh(outPos, outNrm, uvs.copyOf(), colors?.copyOf(), indices.copyOf())
    }

    fun computeBounds(): Pair<V3, V3> {
        if (vertexCount == 0) return V3.ZERO to V3.ZERO
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (i in 0 until vertexCount) {
            val x = positions[i * 3]
            val y = positions[i * 3 + 1]
            val z = positions[i * 3 + 2]
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        return V3(minX, minY, minZ) to V3(maxX, maxY, maxZ)
    }
}

object LookGateMeshUtils {
    fun mergeMeshes(meshes: List<PaintedMesh>): PaintedMesh {
        if (meshes.isEmpty()) return PaintedMesh(FloatArray(0), FloatArray(0), FloatArray(0), null, IntArray(0))
        if (meshes.size == 1) return meshes[0]
        var totalV = 0
        var totalI = 0
        var anyColors = false
        for (m in meshes) {
            totalV += m.vertexCount
            totalI += m.indices.size
            if (m.colors != null) anyColors = true
        }
        val pos = FloatArray(totalV * 3)
        val nrm = FloatArray(totalV * 3)
        val uvs = FloatArray(totalV * 2)
        val col = if (anyColors) FloatArray(totalV * 4) { 1f } else null
        val idx = IntArray(totalI)

        var vOff = 0
        var iOff = 0
        for (m in meshes) {
            val vc = m.vertexCount
            m.positions.copyInto(pos, vOff * 3)
            m.normals.copyInto(nrm, vOff * 3)
            m.uvs.copyInto(uvs, vOff * 2)
            if (col != null && m.colors != null) {
                m.colors.copyInto(col, vOff * 4)
            }
            for (k in m.indices.indices) {
                idx[iOff + k] = m.indices[k] + vOff
            }
            vOff += vc
            iOff += m.indices.size
        }
        return PaintedMesh(pos, nrm, uvs, col, idx)
    }

    /**
     * Computes position-welded smooth vertex normals by quantizing positions onto a 0.1 mm grid
     * and summing face-area-weighted normals across coincident vertices so UV seams never split.
     */
    fun computeWeldedSmoothNormals(positions: FloatArray, indices: IntArray): FloatArray {
        val vc = positions.size / 3
        val acc = HashMap<Long, FloatArray>(vc)

        fun keyOf(x: Float, y: Float, z: Float): Long {
            val qx = (x * 5000f).roundToLong() and 0x1FFFFFL
            val qy = (y * 5000f).roundToLong() and 0x1FFFFFL
            val qz = (z * 5000f).roundToLong() and 0x1FFFFFL
            return (qx shl 42) or (qy shl 21) or qz
        }

        val vKeys = LongArray(vc)
        for (i in 0 until vc) {
            vKeys[i] = keyOf(positions[i * 3], positions[i * 3 + 1], positions[i * 3 + 2])
        }

        var t = 0
        while (t + 2 < indices.size) {
            val i0 = indices[t]
            val i1 = indices[t + 1]
            val i2 = indices[t + 2]
            val ax = positions[i0 * 3]; val ay = positions[i0 * 3 + 1]; val az = positions[i0 * 3 + 2]
            val bx = positions[i1 * 3]; val by = positions[i1 * 3 + 1]; val bz = positions[i1 * 3 + 2]
            val cx = positions[i2 * 3]; val cy = positions[i2 * 3 + 1]; val cz = positions[i2 * 3 + 2]
            val e1x = bx - ax; val e1y = by - ay; val e1z = bz - az
            val e2x = cx - ax; val e2y = cy - ay; val e2z = cz - az
            val fnx = e1y * e2z - e1z * e2y
            val fny = e1z * e2x - e1x * e2z
            val fnz = e1x * e2y - e1y * e2x
            for (vi in intArrayOf(i0, i1, i2)) {
                val sum = acc.getOrPut(vKeys[vi]) { FloatArray(3) }
                sum[0] += fnx; sum[1] += fny; sum[2] += fnz
            }
            t += 3
        }

        val out = FloatArray(vc * 3)
        for (i in 0 until vc) {
            val sum = acc[vKeys[i]]
            if (sum != null) {
                val len = sqrt(sum[0] * sum[0] + sum[1] * sum[1] + sum[2] * sum[2])
                if (len > 1e-6f) {
                    out[i * 3] = sum[0] / len
                    out[i * 3 + 1] = sum[1] / len
                    out[i * 3 + 2] = sum[2] / len
                } else {
                    out[i * 3 + 1] = 1f
                }
            } else {
                out[i * 3 + 1] = 1f
            }
        }
        return out
    }

    /**
     * Recomputes smooth per-vertex normals respecting existing topology (area-weighted).
     */
    fun computeVertexNormals(positions: FloatArray, indices: IntArray): FloatArray {
        val vc = positions.size / 3
        val out = FloatArray(vc * 3)
        var t = 0
        while (t + 2 < indices.size) {
            val i0 = indices[t]
            val i1 = indices[t + 1]
            val i2 = indices[t + 2]
            val ax = positions[i0 * 3]; val ay = positions[i0 * 3 + 1]; val az = positions[i0 * 3 + 2]
            val e1x = positions[i1 * 3] - ax; val e1y = positions[i1 * 3 + 1] - ay; val e1z = positions[i1 * 3 + 2] - az
            val e2x = positions[i2 * 3] - ax; val e2y = positions[i2 * 3 + 1] - ay; val e2z = positions[i2 * 3 + 2] - az
            val fnx = e1y * e2z - e1z * e2y
            val fny = e1z * e2x - e1x * e2z
            val fnz = e1x * e2y - e1y * e2x
            out[i0 * 3] += fnx; out[i0 * 3 + 1] += fny; out[i0 * 3 + 2] += fnz
            out[i1 * 3] += fnx; out[i1 * 3 + 1] += fny; out[i1 * 3 + 2] += fnz
            out[i2 * 3] += fnx; out[i2 * 3 + 1] += fny; out[i2 * 3 + 2] += fnz
            t += 3
        }
        for (i in 0 until vc) {
            val len = sqrt(out[i * 3] * out[i * 3] + out[i * 3 + 1] * out[i * 3 + 1] + out[i * 3 + 2] * out[i * 3 + 2])
            if (len > 1e-6f) {
                out[i * 3] /= len; out[i * 3 + 1] /= len; out[i * 3 + 2] /= len
            } else {
                out[i * 3 + 1] = 1f
            }
        }
        return out
    }

    /**
     * Generates a slightly enlarged back-face ink contour shell using welded smooth normals
     * and noise-varied brushed thickness.
     */
    fun buildInkContourShell(
        source: PaintedMesh,
        baseThickness: Float,
        noiseFreq: Float = 2.6f,
        baseInkRgb: Rgb = InkPaintMath.COLOR_INK,
        baseColorRgb: Rgb = InkPaintMath.QILIN_MALACHITE,
        papRgb: Rgb = InkPaintMath.COLOR_PAPER,
        viewerPos: V3 = V3(0f, 1.62f, 0f),
        worldOffset: V3 = V3.ZERO,
        flipWinding: Boolean = true,
        mistNear: Float = 16f,
        mistFar: Float = 95f,
    ): PaintedMesh {
        val vc = source.vertexCount
        val smoothN = computeWeldedSmoothNormals(source.positions, source.indices)
        val outPos = FloatArray(vc * 3)
        val outNrm = FloatArray(vc * 3)
        val outUv = FloatArray(vc * 2)
        val outCol = FloatArray(vc * 4)
        val inkTint = InkPaintMath.mix(baseInkRgb, baseColorRgb * 0.22f, 0.35f)

        for (i in 0 until vc) {
            val px = source.positions[i * 3]
            val py = source.positions[i * 3 + 1]
            val pz = source.positions[i * 3 + 2]
            val nx = smoothN[i * 3]
            val ny = smoothN[i * 3 + 1]
            val nz = smoothN[i * 3 + 2]
            val brushVar = 0.62f + 0.72f * InkPaintMath.fb(
                px * noiseFreq + 1.7f,
                py * noiseFreq + 1.7f,
                pz * noiseFreq + 1.7f,
                3,
            )
            val d = baseThickness * brushVar
            val ox = px + nx * d
            val oy = py + ny * d
            val oz = pz + nz * d
            outPos[i * 3] = ox
            outPos[i * 3 + 1] = oy
            outPos[i * 3 + 2] = oz
            outNrm[i * 3] = nx
            outNrm[i * 3 + 1] = ny
            outNrm[i * 3 + 2] = nz
            outUv[i * 2] = source.uvs[i * 2]
            outUv[i * 2 + 1] = source.uvs[i * 2 + 1]

            val dist = (viewerPos - (V3(ox, oy, oz) + worldOffset)).length()
            val c = InkPaintMath.mix(inkTint, papRgb, InkPaintMath.smoothstep(mistNear, mistFar, dist) * 0.85f)
            outCol[i * 4] = c.r
            outCol[i * 4 + 1] = c.g
            outCol[i * 4 + 2] = c.b
            outCol[i * 4 + 3] = 1f
        }

        val outIdx = source.indices.copyOf()
        if (flipWinding) {
            var t = 0
            while (t + 2 < outIdx.size) {
                val tmp = outIdx[t + 1]
                outIdx[t + 1] = outIdx[t + 2]
                outIdx[t + 2] = tmp
                t += 3
            }
        }
        return PaintedMesh(outPos, outNrm, outUv, outCol, outIdx)
    }

    /**
     * Generates planar UVs purely from triangle positions and normals (completely ignoring any
     * existing `mesh.uvs`), matching a UV-less shape engine.
     *
     * Each triangle picks its dominant projection axis with seam-hiding bias (favouring `±Z`
     * flanks, keeping `±X` chest/rump continuous in `v`, and pushing `±Y` seams onto spine/belly).
     * Vertices are split ONLY where adjacent triangles choose different axes.
     */
    fun projectDominantAxisUvs(mesh: PaintedMesh, scalePerMeter: Float): PaintedMesh {
        val pos = mesh.positions
        val nrm = mesh.normals
        val col = mesh.colors
        val idx = mesh.indices

        val outPos = ArrayList<Float>(mesh.vertexCount * 3)
        val outNrm = ArrayList<Float>(mesh.vertexCount * 3)
        val outUv = ArrayList<Float>(mesh.vertexCount * 2)
        val outCol = if (col != null) ArrayList<Float>(mesh.vertexCount * 4) else null
        val outIdx = IntArray(idx.size)
        val remap = HashMap<Long, Int>(mesh.vertexCount + 128)

        fun getOrSplit(origIdx: Int, axis: Int): Int {
            val key = (origIdx.toLong() shl 2) or axis.toLong()
            val existing = remap[key]
            if (existing != null) return existing
            val newIdx = outPos.size / 3
            val px = pos[origIdx * 3]
            val py = pos[origIdx * 3 + 1]
            val pz = pos[origIdx * 3 + 2]
            outPos.add(px); outPos.add(py); outPos.add(pz)
            outNrm.add(nrm[origIdx * 3]); outNrm.add(nrm[origIdx * 3 + 1]); outNrm.add(nrm[origIdx * 3 + 2])
            if (axis == 0) {
                // ±Z flanks: XY chart
                outUv.add(px * scalePerMeter)
                outUv.add(py * scalePerMeter)
            } else if (axis == 1) {
                // ±X chest / snout / rump: ZY chart (continuous vertical v with ±Z flanks!)
                outUv.add(pz * scalePerMeter)
                outUv.add(py * scalePerMeter)
            } else {
                // ±Y spine / belly: XZ chart (continuous horizontal u with ±Z flanks!)
                outUv.add(px * scalePerMeter)
                outUv.add(pz * scalePerMeter)
            }
            if (outCol != null && col != null) {
                outCol.add(col[origIdx * 4])
                outCol.add(col[origIdx * 4 + 1])
                outCol.add(col[origIdx * 4 + 2])
                outCol.add(col[origIdx * 4 + 3])
            }
            remap[key] = newIdx
            return newIdx
        }

        var t = 0
        while (t + 2 < idx.size) {
            val i0 = idx[t]
            val i1 = idx[t + 1]
            val i2 = idx[t + 2]
            val ax0 = pos[i0 * 3]; val ay0 = pos[i0 * 3 + 1]; val az0 = pos[i0 * 3 + 2]
            val e1x = pos[i1 * 3] - ax0; val e1y = pos[i1 * 3 + 1] - ay0; val e1z = pos[i1 * 3 + 2] - az0
            val e2x = pos[i2 * 3] - ax0; val e2y = pos[i2 * 3 + 1] - ay0; val e2z = pos[i2 * 3 + 2] - az0
            val fnx = e1y * e2z - e1z * e2y
            val fny = e1z * e2x - e1x * e2z
            val fnz = e1x * e2y - e1y * e2x
            // Seam-hiding axis weights: bias strongly to ±Z flanks, keep ±X next, push ±Y seams to spine/belly
            val wz = kotlin.math.abs(fnz) * 1.18f
            val wx = kotlin.math.abs(fnx) * 1.04f
            val wy = kotlin.math.abs(fny) * 0.80f
            val axis = if (wz >= wx && wz >= wy) 0 else if (wx >= wy) 1 else 2

            outIdx[t] = getOrSplit(i0, axis)
            outIdx[t + 1] = getOrSplit(i1, axis)
            outIdx[t + 2] = getOrSplit(i2, axis)
            t += 3
        }
        return PaintedMesh(
            positions = outPos.toFloatArray(),
            normals = outNrm.toFloatArray(),
            uvs = outUv.toFloatArray(),
            colors = outCol?.toFloatArray(),
            indices = outIdx,
        )
    }

    /**
     * Builds a vertically mirrored faint water reflection mesh fading cleanly downward from y = 0.
     * Caller renders with `MaterialCullingMode.FRONT` because negative-Y flips triangle handedness.
     */
    fun buildQilinReflectionMesh(source: PaintedMesh, mono: Boolean): PaintedMesh {
        val vc = source.vertexCount
        val outPos = FloatArray(vc * 3)
        val outNrm = FloatArray(vc * 3)
        val outCol = FloatArray(vc * 4)
        val tintR = if (mono) 0.56f else 0.24f
        val tintG = if (mono) 0.55f else 0.48f
        val tintB = if (mono) 0.52f else 0.48f
        for (i in 0 until vc) {
            val px = source.positions[i * 3]
            val py = source.positions[i * 3 + 1]
            val pz = source.positions[i * 3 + 2]
            val ry = -py * 0.90f - 0.035f
            outPos[i * 3] = px
            outPos[i * 3 + 1] = ry
            outPos[i * 3 + 2] = pz
            outNrm[i * 3] = source.normals[i * 3]
            outNrm[i * 3 + 1] = -source.normals[i * 3 + 1]
            outNrm[i * 3 + 2] = source.normals[i * 3 + 2]
            val fade = InkPaintMath.smoothstep(-2.4f, -0.04f, ry)
            outCol[i * 4] = Rgb.srgbToLinear(tintR)
            outCol[i * 4 + 1] = Rgb.srgbToLinear(tintG)
            outCol[i * 4 + 2] = Rgb.srgbToLinear(tintB)
            outCol[i * 4 + 3] = (0.30f * fade).coerceIn(0f, 1f)
        }
        return PaintedMesh(outPos, outNrm, source.uvs.copyOf(), outCol, source.indices.copyOf())
    }

    /**
     * Offsets a mesh slightly outward along welded smooth normals without flipping winding,
     * used for zero-Z-fighting front-face transparent overlays during bloom crossfade.
     */
    fun buildOffsetShell(source: PaintedMesh, offsetMeters: Float): PaintedMesh {
        val vc = source.vertexCount
        val smoothN = computeWeldedSmoothNormals(source.positions, source.indices)
        val outPos = FloatArray(vc * 3)
        for (i in 0 until vc) {
            outPos[i * 3] = source.positions[i * 3] + smoothN[i * 3] * offsetMeters
            outPos[i * 3 + 1] = source.positions[i * 3 + 1] + smoothN[i * 3 + 1] * offsetMeters
            outPos[i * 3 + 2] = source.positions[i * 3 + 2] + smoothN[i * 3 + 2] * offsetMeters
        }
        return PaintedMesh(outPos, source.normals.copyOf(), source.uvs.copyOf(), source.colors?.copyOf(), source.indices.copyOf())
    }

    /** Evaluates a Catmull-Rom spline at `t in [0, 1]`. */
    fun sampleCatmullRom(points: List<V3>, t: Float): V3 {
        if (points.isEmpty()) return V3.ZERO
        if (points.size == 1) return points[0]
        val clamped = t.coerceIn(0f, 1f)
        val scaled = clamped * (points.size - 1)
        val seg = scaled.toInt().coerceIn(0, points.size - 2)
        val u = scaled - seg
        val p0 = points[(seg - 1).coerceAtLeast(0)]
        val p1 = points[seg]
        val p2 = points[seg + 1]
        val p3 = points[(seg + 2).coerceAtMost(points.lastIndex)]
        val u2 = u * u
        val u3 = u2 * u
        val x = 0.5f * ((2f * p1.x) + (-p0.x + p2.x) * u + (2f * p0.x - 5f * p1.x + 4f * p2.x - p3.x) * u2 + (-p0.x + 3f * p1.x - 3f * p2.x + p3.x) * u3)
        val y = 0.5f * ((2f * p1.y) + (-p0.y + p2.y) * u + (2f * p0.y - 5f * p1.y + 4f * p2.y - p3.y) * u2 + (-p0.y + 3f * p1.y - 3f * p2.y + p3.y) * u3)
        val z = 0.5f * ((2f * p1.z) + (-p0.z + p2.z) * u + (2f * p0.z - 5f * p1.z + 4f * p2.z - p3.z) * u2 + (-p0.z + 3f * p1.z - 3f * p2.z + p3.z) * u3)
        return V3(x, y, z)
    }

    /**
     * Builds a smooth lofted tube along a Catmull-Rom spline with elliptical radius profile
     * `(u) -> Pair(rSide, rUp)` and optional rounded hemispherical end caps.
     */
    fun buildLoftedTube(
        controlPoints: List<V3>,
        lengthSegs: Int,
        radialSegs: Int,
        radiusProfile: (Float) -> Pair<Float, Float>,
        uvRect: FloatArray = floatArrayOf(0f, 0f, 1f, 1f),
        uvRepeatU: Float = 1f,
        uvRepeatV: Float = 1f,
        capStart: Boolean = true,
        capEnd: Boolean = true,
        bulgeNoise: Float = 0f,
    ): PaintedMesh {
        val centers = Array(lengthSegs + 1) { i -> sampleCatmullRom(controlPoints, i.toFloat() / lengthSegs) }
        val tangents = Array(lengthSegs + 1) { i ->
            val prev = centers[(i - 1).coerceAtLeast(0)]
            val next = centers[(i + 1).coerceAtMost(lengthSegs)]
            (next - prev).normalized()
        }

        // Parallel transport frames for twist-free limbs and necks
        val t0 = tangents[0]
        val initRef = if (kotlin.math.abs(t0.y) > 0.9f) V3(1f, 0f, 0f) else V3(0f, 1f, 0f)
        var up = (initRef - t0 * initRef.dot(t0)).normalized()
        var side = t0.cross(up).normalized()

        val uMin = uvRect[0]; val vMin = uvRect[1]; val uMax = uvRect[2]; val vMax = uvRect[3]
        val uSpan = uMax - uMin; val vSpan = vMax - vMin

        val ringStride = radialSegs + 1
        val posList = ArrayList<Float>((lengthSegs + 3) * ringStride * 3)
        val uvList = ArrayList<Float>((lengthSegs + 3) * ringStride * 2)
        val idxList = ArrayList<Int>(lengthSegs * radialSegs * 6)

        fun emitVertex(p: V3, u: Float, v: Float) {
            posList.add(p.x); posList.add(p.y); posList.add(p.z)
            uvList.add(uMin + u * uSpan)
            uvList.add(vMin + v * vSpan)
        }

        for (i in 0..lengthSegs) {
            val ti = tangents[i]
            if (i > 0) {
                up = (up - ti * up.dot(ti))
                if (up.lengthSq() < 1e-6f) {
                    val ref = if (kotlin.math.abs(ti.y) > 0.9f) V3(1f, 0f, 0f) else V3(0f, 1f, 0f)
                    up = (ref - ti * ref.dot(ti))
                }
                up = up.normalized()
                side = ti.cross(up).normalized()
            }
            val u = i.toFloat() / lengthSegs
            val (rx, ry) = radiusProfile(u)
            val c = centers[i]
            for (j in 0..radialSegs) {
                val v = j.toFloat() / radialSegs
                val a = v * (PI.toFloat() * 2f)
                val ca = cos(a); val sa = sin(a)
                var disp = 1f
                if (bulgeNoise > 0f) {
                    val pTmp = c + side * (ca * rx) + up * (sa * ry)
                    disp = 1f + (InkPaintMath.fb(pTmp.x * 2.1f, pTmp.y * 2.1f, pTmp.z * 2.1f, 2) - 0.5f) * bulgeNoise
                }
                val p = c + side * (ca * rx * disp) + up * (sa * ry * disp)
                emitVertex(p, u * uvRepeatU, v * uvRepeatV)
            }
        }

        for (i in 0 until lengthSegs) {
            for (j in 0 until radialSegs) {
                val a = i * ringStride + j
                val b = a + ringStride
                val c = b + 1
                val d = a + 1
                // Outward CCW winding matching buildEllipsoid():
                idxList.add(a); idxList.add(b); idxList.add(d)
                idxList.add(d); idxList.add(b); idxList.add(c)
            }
        }

        if (capStart) {
            val baseCenter = posList.size / 3
            val (rx0, ry0) = radiusProfile(0f)
            val capTip = centers[0] - tangents[0] * (min(rx0, ry0) * 0.45f)
            emitVertex(capTip, 0f, 0.5f)
            for (j in 0 until radialSegs) {
                idxList.add(baseCenter); idxList.add(j + 1); idxList.add(j)
            }
        }
        if (capEnd) {
            val baseCenter = posList.size / 3
            val (rx1, ry1) = radiusProfile(1f)
            val capTip = centers[lengthSegs] + tangents[lengthSegs] * (min(rx1, ry1) * 0.45f)
            emitVertex(capTip, 1f, 0.5f)
            val lastRing = lengthSegs * ringStride
            for (j in 0 until radialSegs) {
                idxList.add(baseCenter); idxList.add(lastRing + j); idxList.add(lastRing + j + 1)
            }
        }

        val posArr = posList.toFloatArray()
        val uvArr = uvList.toFloatArray()
        val idxArr = idxList.toIntArray()
        val nrmArr = computeVertexNormals(posArr, idxArr)
        return PaintedMesh(posArr, nrmArr, uvArr, null, idxArr)
    }

    /**
     * Smooth sculpted ellipsoid / superellipsoid for skull, snout, joints, eyes, etc.
     */
    fun buildEllipsoid(
        center: V3,
        radii: V3,
        segU: Int,
        segV: Int,
        uvRect: FloatArray = floatArrayOf(0f, 0f, 1f, 1f),
        displaceFn: ((V3, V3) -> V3)? = null,
    ): PaintedMesh {
        val vc = (segU + 1) * (segV + 1)
        val pos = FloatArray(vc * 3)
        val uv = FloatArray(vc * 2)
        val idx = ArrayList<Int>(segU * segV * 6)
        val uMin = uvRect[0]; val vMin = uvRect[1]; val uSpan = uvRect[2] - uMin; val vSpan = uvRect[3] - vMin

        var pIdx = 0
        var uIdx = 0
        for (v in 0..segV) {
            val tv = v.toFloat() / segV
            val phi = tv * PI.toFloat()
            val ny = cos(phi)
            val sp = sin(phi)
            for (u in 0..segU) {
                val tu = u.toFloat() / segU
                val theta = tu * (PI.toFloat() * 2f)
                val nx = sp * cos(theta)
                val nz = sp * sin(theta)
                val raw = V3(center.x + nx * radii.x, center.y + ny * radii.y, center.z + nz * radii.z)
                val p = if (displaceFn != null) displaceFn(raw, V3(nx, ny, nz)) else raw
                pos[pIdx++] = p.x; pos[pIdx++] = p.y; pos[pIdx++] = p.z
                uv[uIdx++] = uMin + tu * uSpan
                uv[uIdx++] = vMin + tv * vSpan
            }
        }
        val stride = segU + 1
        for (v in 0 until segV) {
            for (u in 0 until segU) {
                val i0 = v * stride + u
                val i1 = i0 + 1
                val i2 = i0 + stride
                val i3 = i2 + 1
                idx.add(i0); idx.add(i1); idx.add(i2)
                idx.add(i1); idx.add(i3); idx.add(i2)
            }
        }
        val idxArr = idx.toIntArray()
        val nrm = computeVertexNormals(pos, idxArr)
        return PaintedMesh(pos, nrm, uv, null, idxArr)
    }

    /**
     * Port of `blade()` from `web-reference.html` line 145: curved tapered flame/mane/tail blade.
     * Built as a slightly thick double-sided ribbon so it reads solidly from all angles.
     */
    fun buildFlameBlade(
        origin: V3,
        tip: V3,
        width: Float,
        bladeIndex: Int,
        uvRect: FloatArray = floatArrayOf(0f, 0f, 1f, 1f),
        segs: Int = 10,
    ): PaintedMesh {
        val d = tip - origin
        val len = d.length().coerceAtLeast(0.01f)
        val upRef = if (kotlin.math.abs(d.y) / len > 0.93f) V3(1f, 0f, 0f) else V3(0f, 1f, 0f)
        val bow = (upRef - d * (upRef.dot(d) / (len * len))).normalized()
        val sd = d.cross(bow).normalized()
        val sideSign = if (bladeIndex % 2 == 1) 1f else -1f

        val uMin = uvRect[0]; val vMin = uvRect[1]; val uSpan = uvRect[2] - uMin; val vSpan = uvRect[3] - vMin
        val pos = ArrayList<Float>()
        val uv = ArrayList<Float>()
        val idx = ArrayList<Int>()

        // Front and back faces of slightly cambered blade (3 verts across per row)
        for (sidePass in 0..1) {
            val baseV = pos.size / 3
            val zOff = if (sidePass == 0) 0.008f else -0.008f
            for (k in 0..segs) {
                val u = k.toFloat() / segs
                val h = width * 0.5f * sin(min(1f, u * 0.93f + 0.07f) * PI.toFloat()).coerceAtLeast(0f).toDouble().pow(0.7).toFloat()
                val c = origin + d * u + bow * (sin(u * PI.toFloat()) * len * 0.13f)
                val lift = h * 0.30f
                val sVals = floatArrayOf(-1f, 0f, 1f)
                for (si in 0..2) {
                    val sv = sVals[si]
                    val q = c + bow * (sv * h) + sd * ((if (sv == 0f) lift * sideSign else 0f) + zOff)
                    pos.add(q.x); pos.add(q.y); pos.add(q.z)
                    uv.add(uMin + u * uSpan)
                    uv.add(vMin + (si * 0.5f) * vSpan)
                }
                if (k < segs) {
                    val a = baseV + k * 3
                    if (sidePass == 0) {
                        idx.add(a); idx.add(a + 3); idx.add(a + 1)
                        idx.add(a + 1); idx.add(a + 3); idx.add(a + 4)
                        idx.add(a + 1); idx.add(a + 4); idx.add(a + 2)
                        idx.add(a + 2); idx.add(a + 4); idx.add(a + 5)
                    } else {
                        idx.add(a); idx.add(a + 1); idx.add(a + 3)
                        idx.add(a + 1); idx.add(a + 4); idx.add(a + 3)
                        idx.add(a + 1); idx.add(a + 2); idx.add(a + 4)
                        idx.add(a + 2); idx.add(a + 5); idx.add(a + 4)
                    }
                }
            }
        }

        val posArr = pos.toFloatArray()
        val idxArr = idx.toIntArray()
        return PaintedMesh(posArr, computeVertexNormals(posArr, idxArr), uv.toFloatArray(), null, idxArr)
    }

    /** Port of `curlG()` from `web-reference.html` line 144: cloud-scroll spiral ornament. */
    fun buildCurl(
        radius: Float,
        center: V3,
        zSign: Float,
        uvRect: FloatArray,
    ): PaintedMesh {
        val pts = ArrayList<V3>(25)
        for (i in 0..24) {
            val u = i / 24f
            val a = u * 11f
            val q = radius * (1f - 0.82f * u)
            pts.add(V3(center.x + cos(a) * q, center.y + sin(a) * q, center.z + u * radius * 0.25f * zSign))
        }
        return buildLoftedTube(
            controlPoints = pts,
            lengthSegs = 28,
            radialSegs = 6,
            radiusProfile = { u ->
                val r = radius * 0.24f * (0.35f + 0.9f * sin(min(1f, u + 0.12f) * 2.7f))
                r to r
            },
            uvRect = uvRect,
            capStart = true,
            capEnd = true,
        )
    }

    /**
     * Builds a geometry-shaped inside-facing mountain ridge ring whose silhouette follows [heightFn].
     * Because UV `v` runs from `0` (foot) to `1` (crest) along each column's actual height,
     * foot mist and mineral gradients scale proportionally to both low and tall peaks with zero
     * alpha-cut silhouette pixelation.
     */
    fun buildRidgeRingMesh(
        radius: Float,
        maxHeight: Float,
        yBottom: Float,
        segU: Int,
        segV: Int,
        heightFn: (Float) -> Float,
    ): PaintedMesh {
        val uStride = segU + 1
        val vStride = segV + 1
        val vc = uStride * vStride
        val pos = FloatArray(vc * 3)
        val nrm = FloatArray(vc * 3)
        val uv = FloatArray(vc * 2)
        val idx = IntArray(segU * segV * 6)

        var pIdx = 0
        var uIdx = 0
        for (i in 0..segU) {
            val tu = i.toFloat() / segU
            val wrapU = if (i == segU) 0f else tu
            val a = tu * (PI.toFloat() * 2f)
            val x = cos(a) * radius
            val z = sin(a) * radius
            val nx = -cos(a)
            val nz = -sin(a)
            val colH = heightFn(wrapU) * maxHeight
            for (j in 0..segV) {
                val tv = j.toFloat() / segV
                pos[pIdx] = x
                pos[pIdx + 1] = yBottom + tv * colH
                pos[pIdx + 2] = z
                nrm[pIdx] = nx
                nrm[pIdx + 1] = 0f
                nrm[pIdx + 2] = nz
                pIdx += 3
                uv[uIdx++] = tu
                uv[uIdx++] = tv
            }
        }

        var o = 0
        for (i in 0 until segU) {
            for (j in 0 until segV) {
                val a = i * vStride + j
                val b = a + vStride
                val c = a + 1
                val d = b + 1
                // Inside-facing winding matching buildOpenCylinder()
                idx[o++] = a; idx[o++] = b; idx[o++] = c
                idx[o++] = b; idx[o++] = d; idx[o++] = c
            }
        }
        return PaintedMesh(pos, nrm, uv, null, idx)
    }

    fun buildOpenCylinder(
        radius: Float,
        height: Float,
        segU: Int,
        yBottom: Float,
        uvRepeatU: Float = 1f,
    ): PaintedMesh {
        val pos = FloatArray((segU + 1) * 2 * 3)
        val nrm = FloatArray((segU + 1) * 2 * 3)
        val uv = FloatArray((segU + 1) * 2 * 2)
        val idx = IntArray(segU * 6)
        for (i in 0..segU) {
            val tu = i.toFloat() / segU
            val a = tu * (PI.toFloat() * 2f)
            val x = cos(a) * radius
            val z = sin(a) * radius
            val nx = -cos(a)
            val nz = -sin(a)
            // Bottom vertex (v = 0 maps to bottom row of Android Bitmap)
            val bi = i * 2
            pos[bi * 3] = x; pos[bi * 3 + 1] = yBottom; pos[bi * 3 + 2] = z
            nrm[bi * 3] = nx; nrm[bi * 3 + 1] = 0f; nrm[bi * 3 + 2] = nz
            uv[bi * 2] = tu * uvRepeatU; uv[bi * 2 + 1] = 0f
            // Top vertex (v = 1 maps to top row of Android Bitmap)
            val ti = bi + 1
            pos[ti * 3] = x; pos[ti * 3 + 1] = yBottom + height; pos[ti * 3 + 2] = z
            nrm[ti * 3] = nx; nrm[ti * 3 + 1] = 0f; nrm[ti * 3 + 2] = nz
            uv[ti * 2] = tu * uvRepeatU; uv[ti * 2 + 1] = 1f
        }
        var o = 0
        for (i in 0 until segU) {
            val b0 = i * 2
            val t0 = b0 + 1
            val b1 = b0 + 2
            val t1 = b0 + 3
            // Inside-facing winding
            idx[o++] = b0; idx[o++] = b1; idx[o++] = t0
            idx[o++] = b1; idx[o++] = t1; idx[o++] = t0
        }
        return PaintedMesh(pos, nrm, uv, null, idx)
    }

    fun buildQuad(
        width: Float,
        height: Float,
        uvRect: FloatArray = floatArrayOf(0f, 0f, 1f, 1f),
    ): PaintedMesh {
        val hw = width * 0.5f
        val hh = height * 0.5f
        val pos = floatArrayOf(
            -hw, -hh, 0f,
            hw, -hh, 0f,
            -hw, hh, 0f,
            hw, hh, 0f,
        )
        val nrm = floatArrayOf(
            0f, 0f, 1f,
            0f, 0f, 1f,
            0f, 0f, 1f,
            0f, 0f, 1f,
        )
        val u0 = uvRect[0]; val v0 = uvRect[1]; val u1 = uvRect[2]; val v1 = uvRect[3]
        val uv = floatArrayOf(
            u0, v1,
            u1, v1,
            u0, v0,
            u1, v0,
        )
        val idx = intArrayOf(0, 1, 2, 2, 1, 3)
        return PaintedMesh(pos, nrm, uv, null, idx)
    }
}
