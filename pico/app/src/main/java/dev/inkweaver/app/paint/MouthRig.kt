package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BodyFrame
import dev.inkweaver.app.form.MouthPart
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Associates one [MouthPart]'s vertex ranges with its owning [PaintedBatch] and vertex offset (IW-99d). */
class MouthBatchBinding(
    val batch: PaintedBatch,
    val vertexOffset: Int,
    val part: MouthPart,
)

/**
 * Pure-Kotlin per-frame mouth opener synced to calls from `Mind` and sound (IW-99d).
 *
 * Operates in canonical rig space (`SkinBinding.basePos`) BEFORE `PartRig` dual-quaternion skinning,
 * so the opening lips, recessed dark cavity, tongue, and lower jaw ride rigidly on the existing head
 * bone with zero new bones and zero per-frame allocations.
 */
internal class MouthRig private constructor(
    private val mouths: List<MouthEntry>,
) {
    private class SkinInfluence(
        val batchIndex: Int,
        val verts: IntArray,
        val restPos: FloatArray,
        val wPocket: FloatArray,
        val wJaw: FloatArray,
        val lySign: FloatArray,
    )

    private class MouthEntry(
        val batchIndex: Int,
        val cx: Float, val cy: Float, val cz: Float,
        val hx: Float, val hy: Float, val hz: Float,
        val fx: Float, val fy: Float, val fz: Float,
        val rx: Float, val ry: Float, val rz: Float,
        val ux: Float, val uy: Float, val uz: Float,
        val maxOpenHeight: Float,
        val pocketDepth: Float,
        val retractDist: Float,
        val maxJawAngleRad: Float,
        val isSnout: Boolean,
        val upperLipVerts: IntArray,
        val restUpperLip: FloatArray,
        val upperLipArch: FloatArray,
        val lowerLipVerts: IntArray,
        val restLowerLip: FloatArray,
        val lowerLipArch: FloatArray,
        val cavityUpperVerts: IntArray,
        val restCavityUpper: FloatArray,
        val cavityLowerVerts: IntArray,
        val restCavityLower: FloatArray,
        val tongueVerts: IntArray,
        val restTongue: FloatArray,
        val skinInfluences: List<SkinInfluence>,
    )

    private var curOpen = 0f

    /** Current mouth opening in `0..1` (0 closed, 1 fully open), exposed for JVM testing. */
    val openAmount: Float get() = curOpen

    fun reset(bindings: Map<Int, PartRig.SkinBinding>) {
        curOpen = 0f
        for (m in mouths) restoreEntry(m, bindings)
    }

    /**
     * Applies [open] (`0..1`) to mouth and head-skin vertices in canonical rig space.
     * Returns true when any mouth vertex is open or just returned to closed.
     */
    fun update(open: Float, bindings: Map<Int, PartRig.SkinBinding>): Boolean {
        if (mouths.isEmpty()) return false
        val target = open.coerceIn(0f, 1f)
        val wasOpen = curOpen > 1e-4f
        val nowOpen = target > 1e-4f
        if (!wasOpen && !nowOpen) return false
        if (abs(target - curOpen) < 1e-4f && !nowOpen) return false
        curOpen = if (nowOpen) target else 0f

        for (m in mouths) {
            if (!nowOpen) {
                restoreEntry(m, bindings)
                continue
            }
            val bind = bindings[m.batchIndex] ?: continue
            val reveal = smoothstep(0f, 0.28f, curOpen)
            val upperShift = reveal * (m.retractDist * 0.78f)
            val lowerShift = reveal * (m.retractDist * 0.86f)
            val jawAngle = curOpen * m.maxJawAngleRad

            // 1. Drawn upper lip: lifts softly along +up, pinned at corners.
            if (m.upperLipVerts.isNotEmpty()) {
                val liftMax = curOpen * m.maxOpenHeight * 0.34f
                val pushMax = curOpen * m.maxOpenHeight * 0.08f
                val dst = bind.basePos
                for (k in m.upperLipVerts.indices) {
                    val w = m.upperLipArch[k]
                    val r = k * 3
                    val o = m.upperLipVerts[k] * 3
                    val lift = liftMax * w
                    val push = pushMax * w
                    dst[o] = m.restUpperLip[r] + m.ux * lift + m.fx * push
                    dst[o + 1] = m.restUpperLip[r + 1] + m.uy * lift + m.fy * push
                    dst[o + 2] = m.restUpperLip[r + 2] + m.uz * lift + m.fz * push
                }
            }

            // 2. Drawn lower lip: drops and hinges downward around jaw hinge, pinned at corners.
            if (m.lowerLipVerts.isNotEmpty()) {
                val dropMax = curOpen * m.maxOpenHeight * 0.78f
                val dst = bind.basePos
                for (k in m.lowerLipVerts.indices) {
                    val w = m.lowerLipArch[k]
                    val r = k * 3
                    val o = m.lowerLipVerts[k] * 3
                    val rx0 = m.restLowerLip[r]
                    val ry0 = m.restLowerLip[r + 1]
                    val rz0 = m.restLowerLip[r + 2]
                    val ang = jawAngle * 0.42f * w
                    rotatePoint(rx0, ry0, rz0, m.hx, m.hy, m.hz, m.rx, m.ry, m.rz, ang, scratch)
                    val drop = dropMax * w
                    dst[o] = scratch[0] - m.ux * drop
                    dst[o + 1] = scratch[1] - m.uy * drop
                    dst[o + 2] = scratch[2] - m.uz * drop
                }
            }

            // 3. Dark upper palate + throat back: rigid forward slide capped strictly inside closed head margin (zero forehead poke-through).
            if (m.cavityUpperVerts.isNotEmpty()) {
                val upTilt = if (m.isSnout) -jawAngle * 0.04f else 0f
                transformRigid(
                    bind.basePos, m.cavityUpperVerts, m.restCavityUpper,
                    m.hx, m.hy, m.hz, m.rx, m.ry, m.rz, upTilt,
                    m.fx * upperShift, m.fy * upperShift, m.fz * upperShift,
                )
            }

            // 4. Dark lower jaw floor: rigid forward slide + downward jaw hinge (zero edge stretch).
            if (m.cavityLowerVerts.isNotEmpty()) {
                val floorDrop = if (m.isSnout) 0f else curOpen * m.maxOpenHeight * 0.24f
                transformRigid(
                    bind.basePos, m.cavityLowerVerts, m.restCavityLower,
                    m.hx, m.hy, m.hz, m.rx, m.ry, m.rz, jawAngle * 0.85f,
                    m.fx * lowerShift - m.ux * floorDrop,
                    m.fy * lowerShift - m.uy * floorDrop,
                    m.fz * lowerShift - m.uz * floorDrop,
                )
            }

            // 5. Sculpted tongue: rigid forward slide + lower jaw hinge (lifts gently above dark floor).
            if (m.tongueVerts.isNotEmpty()) {
                val tongueShift = reveal * (m.retractDist * 0.94f)
                val tongueDrop = if (m.isSnout) 0f else curOpen * m.maxOpenHeight * 0.14f
                transformRigid(
                    bind.basePos, m.tongueVerts, m.restTongue,
                    m.hx, m.hy, m.hz, m.rx, m.ry, m.rz, jawAngle * 0.62f,
                    m.fx * tongueShift - m.ux * tongueDrop,
                    m.fy * tongueShift - m.uy * tongueDrop,
                    m.fz * tongueShift - m.uz * tongueDrop,
                )
            }

            // 6. Head SKIN (and SOLID contour): smooth aperture recess + lower/upper jaw hinge.
            // Cap recess depth proportionally to aperture height so skin edges stay safely below the 1.6x stretch limit.
            val recessMax = curOpen * minOf(m.pocketDepth * 0.68f, m.maxOpenHeight * 0.62f)
            val partMax = curOpen * m.maxOpenHeight * 0.16f
            for (inf in m.skinInfluences) {
                val sBind = bindings[inf.batchIndex] ?: continue
                val dst = sBind.basePos
                val verts = inf.verts
                val rest = inf.restPos
                val wpArr = inf.wPocket
                val wjArr = inf.wJaw
                val sgnArr = inf.lySign
                for (k in verts.indices) {
                    val r = k * 3
                    var px = rest[r]; var py = rest[r + 1]; var pz = rest[r + 2]
                    val wj = wjArr[k]
                    if (abs(wj) > 1e-4f) {
                        rotatePoint(px, py, pz, m.hx, m.hy, m.hz, m.rx, m.ry, m.rz, jawAngle * wj, scratch)
                        px = scratch[0]; py = scratch[1]; pz = scratch[2]
                    }
                    val wp = wpArr[k]
                    if (wp > 1e-4f) {
                        val rec = recessMax * wp
                        val part = partMax * wp * sgnArr[k]
                        px += -m.fx * rec + m.ux * part
                        py += -m.fy * rec + m.uy * part
                        pz += -m.fz * rec + m.uz * part
                    }
                    val o = verts[k] * 3
                    dst[o] = px; dst[o + 1] = py; dst[o + 2] = pz
                }
            }
        }
        return true
    }

    private val scratch = FloatArray(3)

    private fun restoreEntry(m: MouthEntry, bindings: Map<Int, PartRig.SkinBinding>) {
        bindings[m.batchIndex]?.let { bind ->
            restoreVerts(bind.basePos, m.upperLipVerts, m.restUpperLip)
            restoreVerts(bind.basePos, m.lowerLipVerts, m.restLowerLip)
            restoreVerts(bind.basePos, m.cavityUpperVerts, m.restCavityUpper)
            restoreVerts(bind.basePos, m.cavityLowerVerts, m.restCavityLower)
            restoreVerts(bind.basePos, m.tongueVerts, m.restTongue)
        }
        for (inf in m.skinInfluences) {
            bindings[inf.batchIndex]?.let { sb -> restoreVerts(sb.basePos, inf.verts, inf.restPos) }
        }
    }

    private fun restoreVerts(dst: FloatArray, verts: IntArray, rest: FloatArray) {
        for (k in verts.indices) {
            val o = verts[k] * 3; val r = k * 3
            dst[o] = rest[r]; dst[o + 1] = rest[r + 1]; dst[o + 2] = rest[r + 2]
        }
    }

    private fun transformRigid(
        dst: FloatArray,
        verts: IntArray,
        rest: FloatArray,
        hx: Float, hy: Float, hz: Float,
        ax: Float, ay: Float, az: Float,
        angle: Float,
        tx: Float, ty: Float, tz: Float,
    ) {
        val c = cos(angle); val s = sin(angle); val omc = 1f - c
        for (k in verts.indices) {
            val r = k * 3
            val vx = rest[r] - hx; val vy = rest[r + 1] - hy; val vz = rest[r + 2] - hz
            val dot = vx * ax + vy * ay + vz * az
            val crx = ay * vz - az * vy; val cry = az * vx - ax * vz; val crz = ax * vy - ay * vx
            val o = verts[k] * 3
            dst[o] = hx + vx * c + crx * s + ax * dot * omc + tx
            dst[o + 1] = hy + vy * c + cry * s + ay * dot * omc + ty
            dst[o + 2] = hz + vz * c + crz * s + az * dot * omc + tz
        }
    }

    private fun rotatePoint(
        px: Float, py: Float, pz: Float,
        hx: Float, hy: Float, hz: Float,
        ax: Float, ay: Float, az: Float,
        angle: Float,
        out: FloatArray,
    ) {
        if (abs(angle) < 1e-5f) { out[0] = px; out[1] = py; out[2] = pz; return }
        val c = cos(angle); val s = sin(angle); val omc = 1f - c
        val vx = px - hx; val vy = py - hy; val vz = pz - hz
        val dot = vx * ax + vy * ay + vz * az
        val crx = ay * vz - az * vy; val cry = az * vx - ax * vz; val crz = ax * vy - ay * vx
        out[0] = hx + vx * c + crx * s + ax * dot * omc
        out[1] = hy + vy * c + cry * s + ay * dot * omc
        out[2] = hz + vz * c + crz * s + az * dot * omc
    }

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    companion object {
        fun create(
            mouthBindings: List<MouthBatchBinding>,
            batchIndexByBatch: Map<PaintedBatch, Int>,
            rigBindings: Map<Int, PartRig.SkinBinding>,
            frame: BodyFrame,
        ): MouthRig? {
            if (mouthBindings.isEmpty()) return null
            val skinBatches = batchIndexByBatch.entries
                .filter { (b, idx) -> (b.texture == PaintTexture.SKIN || b.texture == PaintTexture.SOLID) && rigBindings.containsKey(idx) }
                .map { it.value to (it.key.texture == PaintTexture.SOLID) }

            val entries = ArrayList<MouthEntry>(mouthBindings.size)
            for (mb in mouthBindings) {
                val bIdx = batchIndexByBatch[mb.batch] ?: continue
                val sb = rigBindings[bIdx] ?: continue
                val p = mb.part
                val off = mb.vertexOffset
                val vc = sb.vertexCount

                fun collect(range: IntRange): IntArray {
                    if (range.isEmpty()) return IntArray(0)
                    val list = ArrayList<Int>(range.last - range.first + 1)
                    for (v in range) {
                        val vi = off + v
                        if (vi in 0 until vc) list += vi
                    }
                    return list.toIntArray()
                }
                fun copyCanon(verts: IntArray): FloatArray {
                    val out = FloatArray(verts.size * 3)
                    for (k in verts.indices) {
                        val o = verts[k] * 3
                        out[k * 3] = sb.basePos[o]; out[k * 3 + 1] = sb.basePos[o + 1]; out[k * 3 + 2] = sb.basePos[o + 2]
                    }
                    return out
                }

                val cArr = floatArrayOf(p.center.x, p.center.y, p.center.z).also { frame.toCanonInPlace(it) }
                val hArr = floatArrayOf(p.hinge.x, p.hinge.y, p.hinge.z).also { frame.toCanonInPlace(it) }
                val fArr = floatArrayOf(p.center.x + p.fwd.x, p.center.y + p.fwd.y, p.center.z + p.fwd.z).also { frame.toCanonInPlace(it) }
                val rArr = floatArrayOf(p.center.x + p.right.x, p.center.y + p.right.y, p.center.z + p.right.z).also { frame.toCanonInPlace(it) }
                val uArr = floatArrayOf(p.center.x + p.up.x, p.center.y + p.up.y, p.center.z + p.up.z).also { frame.toCanonInPlace(it) }
                fun normDelta(a: FloatArray): FloatArray {
                    val dx = a[0] - cArr[0]; val dy = a[1] - cArr[1]; val dz = a[2] - cArr[2]
                    val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-5f)
                    return floatArrayOf(dx / len, dy / len, dz / len)
                }
                val f = normDelta(fArr); val r = normDelta(rArr); val u = normDelta(uArr)
                // Ensure right-handed rotation sign: rotating +fwd by +angle around `right` swings DOWNWARD (-up).
                // Since cross(right, fwd) = -up in right-handed coordinates when up = cross(fwd, right), +angle around `right` moves +fwd toward -up!
                val crossY = (r[1] * f[2] - r[2] * f[1]) * u[0] + (r[2] * f[0] - r[0] * f[2]) * u[1] + (r[0] * f[1] - r[1] * f[0]) * u[2]
                val rx = if (crossY < 0f) r[0] else -r[0]
                val ry = if (crossY < 0f) r[1] else -r[1]
                val rz = if (crossY < 0f) r[2] else -r[2]

                val upperLip = collect(p.upperLipRange)
                val lowerLip = collect(p.lowerLipRange)
                val cavityUpper = collect(p.cavityUpperRange)
                val cavityLower = collect(p.cavityLowerRange)
                val tongue = collect(p.tongueRange)
                if (cavityUpper.isEmpty() && upperLip.isEmpty()) continue

                val restUpperLip = copyCanon(upperLip)
                val restLowerLip = copyCanon(lowerLip)
                fun computeArch(rest: FloatArray): FloatArray {
                    val n = rest.size / 3
                    val hw = p.halfWidth.coerceAtLeast(0.03f)
                    return FloatArray(n) { k ->
                        val dx = rest[k * 3] - cArr[0]; val dy = rest[k * 3 + 1] - cArr[1]; val dz = rest[k * 3 + 2] - cArr[2]
                        val lat = abs(dx * rx + dy * ry + dz * rz) / hw
                        val clamped = lat.coerceIn(0f, 1f)
                        0.5f * (1f + cos(clamped * kotlin.math.PI.toFloat()))
                    }
                }

                // Precompute affected head SKIN / SOLID vertices around the mouth aperture and lower/upper jaw.
                val skinInfluences = ArrayList<SkinInfluence>()
                val pocketW = p.halfWidth * 1.28f
                val pocketH = p.maxOpenHeight * 1.32f
                val jawLatMax = p.halfWidth * (if (p.isSnout) 1.95f else 1.45f)
                val jawDepthMax = max(p.maxOpenHeight * 2.2f, p.halfWidth * 1.25f)
                val hingeDist = max(
                    0.06f,
                    (cArr[0] - hArr[0]) * f[0] + (cArr[1] - hArr[1]) * f[1] + (cArr[2] - hArr[2]) * f[2],
                )

                for ((sIdx, isSolidContour) in skinBatches) {
                    val sBind = rigBindings[sIdx] ?: continue
                    val sp = sBind.basePos
                    val vList = ArrayList<Int>()
                    val wpList = ArrayList<Float>()
                    val wjList = ArrayList<Float>()
                    val sgList = ArrayList<Float>()
                    for (v in 0 until sBind.vertexCount) {
                        val px = sp[v * 3]; val py = sp[v * 3 + 1]; val pz = sp[v * 3 + 2]
                        val dx = px - cArr[0]; val dy = py - cArr[1]; val dz = pz - cArr[2]
                        val lx = dx * rx + dy * ry + dz * rz
                        val ly = dx * u[0] + dy * u[1] + dz * u[2]
                        val lz = dx * f[0] + dy * f[1] + dz * f[2]

                        var wp = 0f
                        if (!isSolidContour && lz in (-p.pocketDepth * 0.65f)..(p.halfWidth * 0.75f)) {
                            val nx = lx / pocketW
                            val ny = ly / pocketH
                            val r2 = nx * nx + ny * ny
                            if (r2 < 1f) {
                                val t = 1f - sqrt(r2)
                                wp = t * t * (3f - 2f * t)
                            }
                        }

                        var wj = 0f
                        val hxD = px - hArr[0]; val hyD = py - hArr[1]; val hzD = pz - hArr[2]
                        val along = hxD * f[0] + hyD * f[1] + hzD * f[2]
                        if (along > 0f && abs(lx) < jawLatMax) {
                            val tAlong = (along / (hingeDist * 0.75f)).coerceIn(0f, 1f)
                            val sAlong = tAlong * tAlong * (3f - 2f * tAlong)
                            val tLat = 1f - (abs(lx) / jawLatMax).coerceIn(0f, 1f)
                            val sLat = tLat * tLat * (3f - 2f * tLat)
                            val jawGain = if (p.isSnout) 0.92f else 0.42f
                            val topBand = max(p.maxOpenHeight * 0.95f, hingeDist * p.maxJawAngleRad * jawGain * 3.2f)
                            if (ly < p.maxOpenHeight * 0.30f && ly > -jawDepthMax) {
                                val tTop = ((p.maxOpenHeight * 0.30f - ly) / topBand).coerceIn(0f, 1f)
                                val tBot = ((ly + jawDepthMax) / (jawDepthMax * 0.55f)).coerceIn(0f, 1f)
                                val sTop = tTop * tTop * (3f - 2f * tTop)
                                val sBot = tBot * tBot * (3f - 2f * tBot)
                                wj = sAlong * sLat * sTop * sBot * jawGain
                            } else if (p.isSnout && ly >= p.maxOpenHeight * 0.30f && ly < p.maxOpenHeight * 1.65f) {
                                // Gentle upward upper-beak / upper-snout tilt when calling (negative angle lifts upward).
                                val tLow = ((ly - p.maxOpenHeight * 0.30f) / (p.maxOpenHeight * 0.65f)).coerceIn(0f, 1f)
                                val tHigh = ((p.maxOpenHeight * 1.65f - ly) / (p.maxOpenHeight * 0.70f)).coerceIn(0f, 1f)
                                val sLow = tLow * tLow * (3f - 2f * tLow)
                                val sHigh = tHigh * tHigh * (3f - 2f * tHigh)
                                wj = -sAlong * sLat * sLow * sHigh * 0.24f
                            }
                        }

                        if (wp > 1e-3f || abs(wj) > 1e-3f) {
                            vList += v
                            wpList += wp
                            wjList += wj
                            sgList += (ly / pocketH).coerceIn(-1f, 1f)
                        }
                    }
                    if (vList.isNotEmpty()) {
                        val verts = vList.toIntArray()
                        val rest = FloatArray(verts.size * 3)
                        for (k in verts.indices) {
                            val o = verts[k] * 3
                            rest[k * 3] = sp[o]; rest[k * 3 + 1] = sp[o + 1]; rest[k * 3 + 2] = sp[o + 2]
                        }
                        skinInfluences += SkinInfluence(
                            batchIndex = sIdx,
                            verts = verts,
                            restPos = rest,
                            wPocket = wpList.toFloatArray(),
                            wJaw = wjList.toFloatArray(),
                            lySign = sgList.toFloatArray(),
                        )
                    }
                }

                entries += MouthEntry(
                    batchIndex = bIdx,
                    cx = cArr[0], cy = cArr[1], cz = cArr[2],
                    hx = hArr[0], hy = hArr[1], hz = hArr[2],
                    fx = f[0], fy = f[1], fz = f[2],
                    rx = rx, ry = ry, rz = rz,
                    ux = u[0], uy = u[1], uz = u[2],
                    maxOpenHeight = p.maxOpenHeight,
                    pocketDepth = p.pocketDepth,
                    retractDist = p.retractDist,
                    maxJawAngleRad = p.maxJawAngleRad,
                    isSnout = p.isSnout,
                    upperLipVerts = upperLip, restUpperLip = restUpperLip, upperLipArch = computeArch(restUpperLip),
                    lowerLipVerts = lowerLip, restLowerLip = restLowerLip, lowerLipArch = computeArch(restLowerLip),
                    cavityUpperVerts = cavityUpper, restCavityUpper = copyCanon(cavityUpper),
                    cavityLowerVerts = cavityLower, restCavityLower = copyCanon(cavityLower),
                    tongueVerts = tongue, restTongue = copyCanon(tongue),
                    skinInfluences = skinInfluences,
                )
            }
            return if (entries.isEmpty()) null else MouthRig(entries)
        }
    }
}
