package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Sculpted multi-segment limb or trunk chain (IW-65): fuses its own segments with a tight joint fillet instead of
 * ballooning elbows/knees/waists, applies anatomical muscle-to-tendon taper and oval cross-sections, refines
 * trunks with lateral flank compression and lumbar waist tuck, and grounds blunt feet into planted paws with toes.
 */
internal class OrganicLimb(
    p: Limb,
    minRadius: Float,
    ctx: OrganicContext,
) : Shape(cappedLimbBlend(p, minRadius), p.mirror) {
    private val rawCount = p.nodes.size / 4
    private val count: Int
    private val segCount: Int
    private val smoothedCurve: Boolean
    private val ax: FloatArray; private val ay: FloatArray; private val az: FloatArray
    private val ar: FloatArray; private val br: FloatArray
    private val dx: FloatArray; private val dy: FloatArray; private val dz: FloatArray
    private val segLen: FloatArray; private val invLen2: FloatArray
    private val cumLen: FloatArray
    // Orthonormal cross-section axes perpendicular to each segment's tangent: u (dorsal/flexion), v (lateral).
    private val tx: FloatArray; private val ty: FloatArray; private val tz: FloatArray
    private val ux: FloatArray; private val uy: FloatArray; private val uz: FloatArray
    private val vx: FloatArray; private val vy: FloatArray; private val vz: FloatArray
    private val jointK: FloatArray
    private val isTrunk: Boolean
    private val headAtStart: Boolean
    private val totalLen: Float
    private val maxR: Float
    private val rootR: Float
    private val endR: Float
    private val rootBlend: Float
    private val endBlend: Float
    private val endAttached: Boolean
    private val endX: Float; private val endY: Float; private val endZ: Float

    override val maxBlend: Float get() = max(blend, max(rootBlend, endBlend))

    /** Soft root fillet where limb meets body, tapering back to crisp [blend] along distal tips (IW-86). */
    override fun blendAt(x: Float, y: Float, z: Float): Float {
        if (rootBlend <= blend + 1e-4f && endBlend <= blend + 1e-4f) return blend
        val dx0 = x - ax[0]; val dy0 = y - ay[0]; val dz0 = z - az[0]
        val dRoot = sqrt(dx0 * dx0 + dy0 * dy0 + dz0 * dz0)
        val wRoot = 1f - smoothStep(rootR * 0.85f, rootR * 2.55f, dRoot)
        var out = blend + (rootBlend - blend) * wRoot
        if (endAttached && endBlend > blend + 1e-4f) {
            val dx1 = x - endX; val dy1 = y - endY; val dz1 = z - endZ
            val dEnd = sqrt(dx1 * dx1 + dy1 * dy1 + dz1 * dz1)
            val wEnd = 1f - smoothStep(endR * 0.85f, endR * 2.40f, dEnd)
            val endVal = blend + (endBlend - blend) * wEnd
            if (endVal > out) out = endVal
        }
        return out
    }

    // Optional planted paw + 3 sculpted toe capsules for blunt ground-resting limbs without explicit toes.
    private val hasPaw: Boolean
    private val pawCx: Float; private val pawCy: Float; private val pawCz: Float
    private val pawFx: Float; private val pawFz: Float
    private val pawSx: Float; private val pawSz: Float
    private val pawR: Float
    private val soleY: Float

    // Optional mitten hand + thumb for paired free-ended upper limbs of upright beings (IW-72).
    private val hasHand: Boolean
    private val handX: Float; private val handY: Float; private val handZ: Float
    private val handDx: Float; private val handDy: Float; private val handDz: Float
    private val handTx: Float; private val handTy: Float; private val handTz: Float
    private val handNx: Float; private val handNy: Float; private val handNz: Float
    private val handR: Float

    init {
        val raw = p.nodes.copyOf()
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        var hiR = minRadius
        for (i in 0 until rawCount) {
            val r = max(raw[i * 4 + 3], minRadius)
            raw[i * 4 + 3] = r
            if (r > hiR) hiR = r
            minX = min(minX, raw[i * 4]); maxX = max(maxX, raw[i * 4])
            minY = min(minY, raw[i * 4 + 1]); maxY = max(maxY, raw[i * 4 + 1])
            minZ = min(minZ, raw[i * 4 + 2]); maxZ = max(maxZ, raw[i * 4 + 2])
        }
        maxR = hiR
        val horizSpan = sqrt((maxX - minX) * (maxX - minX) + (maxZ - minZ) * (maxZ - minZ))
        val vertSpan = maxY - minY
        isTrunk = rawCount >= 3 && maxR >= 0.28f && !p.mirror && horizSpan > vertSpan * 0.75f

        val rawLastIdx = (rawCount - 1) * 4
        val firstY = raw[1]; val lastY = raw[rawLastIdx + 1]; val tipR = raw[rawLastIdx + 3]
        val isGroundedLeg = rawCount >= 2 && !isTrunk && lastY <= 0.18f && firstY - lastY > 0.28f

        // Refine uniform sausage legs with a cleaner wrist/ankle taper above the foot.
        if (isGroundedLeg && rawCount >= 3) {
            val ankleIdx = (rawCount - 2) * 4 + 3
            if (raw[ankleIdx] > raw[3] * 0.52f) {
                raw[ankleIdx] = max(minRadius, raw[ankleIdx] * 0.76f)
            }
        }

        val n = Curve.resampleLimb(raw, p.move, isLeg = isGroundedLeg || LegGuard.isLeg(p), organic = true)
        count = n.size / 4
        segCount = max(1, count - 1)
        smoothedCurve = count > rawCount
        ax = FloatArray(segCount); ay = FloatArray(segCount); az = FloatArray(segCount)
        ar = FloatArray(segCount); br = FloatArray(segCount)
        dx = FloatArray(segCount); dy = FloatArray(segCount); dz = FloatArray(segCount)
        segLen = FloatArray(segCount); invLen2 = FloatArray(segCount)
        cumLen = FloatArray(segCount)
        tx = FloatArray(segCount); ty = FloatArray(segCount); tz = FloatArray(segCount)
        ux = FloatArray(segCount); uy = FloatArray(segCount); uz = FloatArray(segCount)
        vx = FloatArray(segCount); vy = FloatArray(segCount); vz = FloatArray(segCount)
        jointK = FloatArray(segCount)

        val lastIdx = (count - 1) * 4
        // Determine whether node 0 is closer to the head end of a trunk.
        val startDot = (n[0] - n[lastIdx]) * ctx.bodyFwdX + (n[2] - n[lastIdx + 2]) * ctx.bodyFwdZ
        headAtStart = startDot >= 0f

        var acc = 0f
        var loX = Float.MAX_VALUE; var hiX = -Float.MAX_VALUE
        var loY = Float.MAX_VALUE; var hiY = -Float.MAX_VALUE
        var loZ = Float.MAX_VALUE; var hiZ = -Float.MAX_VALUE

        for (s in 0 until segCount) {
            val ia = s * 4
            val ib = if (count == 1) 0 else (s + 1) * 4
            ax[s] = n[ia]; ay[s] = n[ia + 1]; az[s] = n[ia + 2]; ar[s] = max(n[ia + 3], minRadius)
            br[s] = max(n[ib + 3], minRadius)
            dx[s] = n[ib] - ax[s]; dy[s] = n[ib + 1] - ay[s]; dz[s] = n[ib + 2] - az[s]
            val l2 = dx[s] * dx[s] + dy[s] * dy[s] + dz[s] * dz[s]
            val l = sqrt(l2)
            segLen[s] = l
            invLen2[s] = 1f / max(l2, 1e-6f)
            cumLen[s] = acc
            acc += l

            val itx: Float; val ity: Float; val itz: Float
            if (l > 1e-5f) {
                itx = dx[s] / l; ity = dy[s] / l; itz = dz[s] / l
            } else {
                itx = 1f; ity = 0f; itz = 0f
            }
            tx[s] = itx; ty[s] = ity; tz[s] = itz

            // Build mirror-symmetric local cross-section basis (u = vertical/flexion, v = lateral).
            var iux: Float; var iuy: Float; var iuz: Float
            if (abs(itz) < 0.85f) {
                // cross(t, Z) = (ty, -tx, 0) -> for horizontal X trunk, u points along Y; for vertical Y leg, u points along X.
                iux = ity; iuy = -itx; iuz = 0f
            } else {
                iux = 0f; iuy = itz; iuz = -ity
            }
            val ul = sqrt(iux * iux + iuy * iuy + iuz * iuz).coerceAtLeast(1e-5f)
            iux /= ul; iuy /= ul; iuz /= ul
            // Keep u pointing upward (+Y) on horizontal segments so dorsal/ventral signs are consistent.
            if (abs(ity) < 0.65f && iuy < 0f) { iux = -iux; iuy = -iuy; iuz = -iuz }
            ux[s] = iux; uy[s] = iuy; uz[s] = iuz
            vx[s] = ity * iuz - itz * iuy
            vy[s] = itz * iux - itx * iuz
            vz[s] = itx * iuy - ity * iux

            val minSegR = min(ar[s], br[s])
            jointK[s] = if (smoothedCurve) 0f else min(p.blend * 0.22f, minSegR * 0.26f).coerceAtLeast(0.012f)

            val padR = max(ar[s], br[s]) * 1.18f
            loX = min(loX, min(n[ia], n[ib]) - padR); hiX = max(hiX, max(n[ia], n[ib]) + padR)
            loY = min(loY, min(n[ia + 1], n[ib + 1]) - padR); hiY = max(hiY, max(n[ia + 1], n[ib + 1]) + padR)
            loZ = min(loZ, min(n[ia + 2], n[ib + 2]) - padR); hiZ = max(hiZ, max(n[ia + 2], n[ib + 2]) + padR)
        }
        totalLen = acc.coerceAtLeast(1e-4f)
        rootR = ar[0]
        endR = br[segCount - 1]
        endX = n[lastIdx]; endY = n[lastIdx + 1]; endZ = n[lastIdx + 2]
        endAttached = !ctx.isFreeTip(p, endX, endY, endZ, endR)
        val hasOwnPigment = p.color != null
        val isSlenderNeck = rootR <= 0.13f && hasOwnPigment
        val rootCap = if (isSlenderNeck) 0.06f else if (hasOwnPigment) 0.13f else 0.24f
        val rootFactor = if (isSlenderNeck) 0.42f else if (hasOwnPigment) 0.50f else 0.72f
        rootBlend = if (rootR >= 0.085f) {
            max(blend, max(p.blend, min(rootR * rootFactor, rootCap))).coerceAtMost(0.26f)
        } else blend
        endBlend = if (endAttached && endR >= 0.085f && !isSlenderNeck) {
            max(blend, max(p.blend, min(endR * rootFactor, rootCap))).coerceAtMost(0.24f)
        } else blend

        val addPaw = isGroundedLeg && tipR >= 0.085f && !ctx.hasExplicitToesNear(p, n[lastIdx], lastY, n[lastIdx + 2], tipR)
        hasPaw = addPaw
        pawR = tipR
        pawCx = n[lastIdx]; pawCy = lastY; pawCz = n[lastIdx + 2]
        soleY = max(0.02f, lastY - tipR * 0.56f)
        if (addPaw) {
            // Orient mirrored paws along the body's mirror-plane forward X so left and right feet never splay apart.
            var fx: Float; var fz: Float
            if (p.mirror) {
                fx = if (abs(ctx.bodyFwdX) > 0.15f) (if (ctx.bodyFwdX >= 0f) 1f else -1f) else (if (ctx.frontX >= 0f) 1f else -1f)
                fz = 0f
            } else {
                fx = ctx.bodyFwdX; fz = ctx.bodyFwdZ
                val fl = sqrt(fx * fx + fz * fz).coerceAtLeast(1e-5f)
                fx /= fl; fz /= fl
            }
            pawFx = fx; pawFz = fz
            pawSx = -fz; pawSz = fx
            val pawReach = tipR * 1.65f
            loX = min(loX, pawCx - pawReach); hiX = max(hiX, pawCx + pawReach)
            loY = min(loY, soleY - tipR * 0.4f); hiY = max(hiY, pawCy + tipR)
            loZ = min(loZ, pawCz - pawReach); hiZ = max(hiZ, pawCz + pawReach)
        } else {
            pawFx = 1f; pawFz = 0f; pawSx = 0f; pawSz = 1f
        }

        // General mitten hand + thumb for paired free-ended upper limbs on upright beings (IW-72).
        val addHand = !isTrunk && !isGroundedLeg && !addPaw && rawCount in 2..4 &&
            p.move != PartMove.WAVE && p.move != PartMove.WAG && p.move != PartMove.FLAP &&
            lastY > 0.35f && tipR >= raw[3] * 0.45f && tipR in 0.055f..0.16f && raw[3] <= 0.22f &&
            ctx.isUpright &&
            ctx.isFreeTip(p, n[lastIdx], lastY, n[lastIdx + 2], tipR) &&
            ctx.hasPairedUpperLimb(p, raw[0], raw[1], raw[2]) &&
            !ctx.hasExplicitToesNear(p, n[lastIdx], lastY, n[lastIdx + 2], tipR)
        hasHand = addHand
        handX = n[lastIdx]; handY = lastY; handZ = n[lastIdx + 2]; handR = tipR
        if (addHand) {
            val ls = segCount - 1
            val hdx = tx[ls]; val hdy = ty[ls]; val hdz = tz[ls]
            // Palm normal points toward body front, orthogonalized to the wrist-to-tip axis.
            var hnx = ctx.frontX - (ctx.frontX * hdx + ctx.frontZ * hdz) * hdx
            var hny = -(ctx.frontX * hdx + ctx.frontZ * hdz) * hdy
            var hnz = ctx.frontZ - (ctx.frontX * hdx + ctx.frontZ * hdz) * hdz
            var hnl = sqrt(hnx * hnx + hny * hny + hnz * hnz)
            if (hnl < 1e-3f) {
                hnx = ux[ls]; hny = uy[ls]; hnz = uz[ls]
                hnl = sqrt(hnx * hnx + hny * hny + hnz * hnz).coerceAtLeast(1e-5f)
            }
            hnx /= hnl; hny /= hnl; hnz /= hnl
            // Thumb side points across the palm toward the body midline / upward.
            var htx = hny * hdz - hnz * hdy
            var hty = hnz * hdx - hnx * hdz
            var htz = hnx * hdy - hny * hdx
            val toMidDot = htx * (ctx.coreX - handX) + hty * 0.35f + htz * (ctx.coreZ - handZ)
            if (toMidDot < 0f) { htx = -htx; hty = -hty; htz = -htz }
            handDx = hdx; handDy = hdy; handDz = hdz
            handTx = htx; handTy = hty; handTz = htz
            handNx = hnx; handNy = hny; handNz = hnz
            val handReach = tipR * 2.1f
            loX = min(loX, handX - handReach); hiX = max(hiX, handX + handReach)
            loY = min(loY, handY - handReach); hiY = max(hiY, handY + handReach)
            loZ = min(loZ, handZ - handReach); hiZ = max(hiZ, handZ + handReach)
        } else {
            handDx = 0f; handDy = 1f; handDz = 0f
            handTx = 1f; handTy = 0f; handTz = 0f
            handNx = 0f; handNy = 0f; handNz = 1f
        }

        span(0, loX, hiX); span(1, loY, hiY); span(2, loZ, hiZ)
    }

    override fun distance(x: Float, y: Float, z: Float): Float {
        var d = Float.MAX_VALUE
        for (s in 0 until segCount) {
            val px = x - ax[s]; val py = y - ay[s]; val pz = z - az[s]
            val h = ((px * dx[s] + py * dy[s] + pz * dz[s]) * invLen2[s]).coerceIn(0f, 1f)
            val qx = px - dx[s] * h; val qy = py - dy[s] * h; val qz = pz - dz[s] * h
            var r = ar[s] + (br[s] - ar[s]) * h

            val qu = qx * ux[s] + qy * uy[s] + qz * uz[s]
            val qv = qx * vx[s] + qy * vy[s] + qz * vz[s]
            val qt = qx * tx[s] + qy * ty[s] + qz * tz[s]

            val scaleU: Float
            val scaleV: Float
            if (isTrunk) {
                val sRaw = (cumLen[s] + h * segLen[s]) / totalLen
                val sHead = if (headAtStart) sRaw else (1f - sRaw)
                // Subtle ribcage fullness near front (sHead ~ 0.25) and lumbar waist tuck (sHead ~ 0.62).
                val waist = smoothBump(sHead, 0.38f, 0.62f, 0.86f)
                val rib = smoothBump(sHead, 0.06f, 0.26f, 0.50f)
                // Ventral tuck lifts belly at waist; dorsal ridge subtly slims upper spine while ribcage stays full.
                val bellyFactor = if (qu < 0f) (1f - 0.14f * waist + 0.04f * rib) else (1f + 0.03f * rib)
                val spineTrim = if (qu > r * 0.22f) 0.93f else 1f
                scaleU = bellyFactor
                scaleV = (0.91f - 0.10f * waist + 0.02f * rib) * spineTrim
            } else {
                // Elongated articulated limb segment: proximal muscle belly tapering to a slimmer distal tendon.
                // Skip on Catmull-Rom subdivided smooth curves (snakes, tentacles, tails) so they never bead.
                val l = segLen[s]
                if (!smoothedCurve && l > max(ar[s], br[s]) * 1.15f) {
                    val muscle = 0.075f * sin(h * PI.toFloat()) * (1f - h) * 1.55f
                    val tendon = 0.105f * smoothStep(0.52f, 0.82f, h) * (1f - smoothStep(0.84f, 1.0f, h))
                    r *= (1f + muscle - tendon)
                }
                if (!smoothedCurve && abs(ty[s]) > 0.45f) {
                    scaleU = 1.04f
                    scaleV = 0.88f
                } else if (!smoothedCurve) {
                    scaleU = 1.0f
                    scaleV = 0.94f
                } else {
                    scaleU = 1.0f
                    scaleV = 1.0f
                }
            }
            val eu = qu / scaleU
            val ev = qv / scaleV
            val segD = (sqrt(eu * eu + ev * ev + qt * qt) - r) * min(scaleU, scaleV)
            d = if (s == 0) segD else if (jointK[s] > 0f) smoothMin(d, segD, jointK[s]) else min(d, segD)
        }

        if (hasPaw) {
            val r = pawR
            // Flattened paw pad projecting slightly forward.
            val pcx = pawCx + pawFx * r * 0.34f
            val pcy = pawCy - r * 0.16f
            val pcz = pawCz + pawFz * r * 0.34f
            val rx = x - pcx; val ry = y - pcy; val rz = z - pcz
            val pf = rx * pawFx + rz * pawFz
            val ps = rx * pawSx + rz * pawSz
            val padRx = r * 1.12f; val padRy = r * 0.62f; val padRz = r * 0.96f
            val pfN = pf / padRx; val pyN = ry / padRy; val psN = ps / padRz
            val k = sqrt(pfN * pfN + pyN * pyN + psN * psN)
            val gx = pfN / padRx; val gy = pyN / padRy; val gz = psN / padRz
            val g = sqrt(gx * gx + gy * gy + gz * gz)
            val padD = if (g < 1e-6f) -padRy else k * (k - 1f) / g
            d = smoothMin(d, padD, r * 0.24f)

            // Three sculpted toe ridges with distinct tapered claw/nail tips fanning along the front rim of the paw.
            val toeBaseY = pawCy - r * 0.24f
            val toeTipY = pawCy - r * 0.31f
            val toeR0 = r * 0.33f; val toeR1 = r * 0.19f
            val toeBlend = r * 0.095f
            for (ti in -1..1) {
                val ang = ti * 0.44f
                val ca = cos(ang); val sa = sin(ang)
                val dfx = pawFx * ca + pawSx * sa
                val dfz = pawFz * ca + pawSz * sa
                val bX = pawCx + dfx * (r * 0.48f)
                val bZ = pawCz + dfz * (r * 0.48f)
                val eX = pawCx + dfx * (r * 1.32f)
                val eZ = pawCz + dfz * (r * 1.32f)
                val tdx = eX - bX; val tdy = toeTipY - toeBaseY; val tdz = eZ - bZ
                val tpx = x - bX; val tpy = y - toeBaseY; val tpz = z - bZ
                val th = ((tpx * tdx + tpy * tdy + tpz * tdz) / max(tdx * tdx + tdy * tdy + tdz * tdz, 1e-6f)).coerceIn(0f, 1f)
                val tqx = tpx - tdx * th; val tqy = tpy - tdy * th; val tqz = tpz - tdz * th
                val toeD = sqrt(tqx * tqx + tqy * tqy + tqz * tqz) - (toeR0 + (toeR1 - toeR0) * th)
                d = smoothMin(d, toeD, toeBlend)
            }
            // Ground the sole cleanly flat on the earth plane.
            d = smoothMax(d, soleY - y, 0.016f)
        }

        if (hasHand) {
            val r = handR
            // Flattened rounded mitten palm extending past the wrist.
            val pcx = handX + handDx * r * 0.62f
            val pcy = handY + handDy * r * 0.62f
            val pcz = handZ + handDz * r * 0.62f
            val rx = x - pcx; val ry = y - pcy; val rz = z - pcz
            val pd = (rx * handDx + ry * handDy + rz * handDz) / (r * 1.18f)
            val pt = (rx * handTx + ry * handTy + rz * handTz) / (r * 0.94f)
            val pn = (rx * handNx + ry * handNy + rz * handNz) / (r * 0.54f)
            val k = sqrt(pd * pd + pt * pt + pn * pn)
            val gd = pd / (r * 1.18f); val gt = pt / (r * 0.94f); val gn = pn / (r * 0.54f)
            val g = sqrt(gd * gd + gt * gt + gn * gn)
            val palmD = if (g < 1e-6f) -r * 0.54f else k * (k - 1f) / g
            d = smoothMin(d, palmD, r * 0.22f)

            // Distinct thumb branching inward/upward from the base of the palm.
            val bx = handX + handDx * r * 0.10f + handTx * r * 0.46f
            val by = handY + handDy * r * 0.10f + handTy * r * 0.46f
            val bz = handZ + handDz * r * 0.10f + handTz * r * 0.46f
            val ex = handX + handDx * r * 1.02f + handTx * r * 1.24f + handNx * r * 0.14f
            val ey = handY + handDy * r * 1.02f + handTy * r * 1.24f + handNy * r * 0.14f
            val ez = handZ + handDz * r * 1.02f + handTz * r * 1.24f + handNz * r * 0.14f
            val tdx = ex - bx; val tdy = ey - by; val tdz = ez - bz
            val tpx = x - bx; val tpy = y - by; val tpz = z - bz
            val th = ((tpx * tdx + tpy * tdy + tpz * tdz) / max(tdx * tdx + tdy * tdy + tdz * tdz, 1e-6f)).coerceIn(0f, 1f)
            val tqx = tpx - tdx * th; val tqy = tpy - tdy * th; val tqz = tpz - tdz * th
            val thumbD = sqrt(tqx * tqx + tqy * tqy + tqz * tqz) - (r * 0.40f + (r * 0.27f - r * 0.40f) * th)
            d = smoothMin(d, thumbD, r * 0.16f)
        }
        return d
    }

    private fun smoothStep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun smoothBump(x: Float, a: Float, peak: Float, b: Float): Float =
        if (x <= peak) smoothStep(a, peak, x) else 1f - smoothStep(peak, b, x)

    companion object {
        private fun cappedLimbBlend(p: Limb, minRadius: Float): Float {
            var lo = Float.MAX_VALUE
            var i = 3
            while (i < p.nodes.size) { lo = min(lo, max(p.nodes[i], minRadius)); i += 4 }
            if (lo == Float.MAX_VALUE) lo = minRadius
            return min(p.blend, max(lo * 0.52f, 0.03f))
        }
    }
}
