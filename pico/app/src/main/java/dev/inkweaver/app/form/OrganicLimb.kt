package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Sculpted multi-segment limb or trunk chain (IW-65 / IW-86 / IW-99a):
 * - Standing legs grow out of the trunk via a shoulder or haunch, flow through upper part, joint
 *   (straight front line under shoulder; hind haunch and hock), slim lower leg, and a flat-soled
 *   forward-pointing foot wider on the ground than above and split into 2, 3, or 5 toes by width.
 * - Backwards-pointing standing legs/hooks are redirected along the body front.
 * - Horizontal trunks between standing legs are sculpted deeper at the chest, drawn in before the
 *   haunch, with a slight dorsal back-line wave.
 * - Multi-legged / shelled limbs and explicit drawn feet/toes are respected without adding duplicates.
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
    private val trunkProfile: TrunkProfile?
    private val trunkLegged: Boolean
    private val trunkHasHindRow: Boolean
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
        val wRoot = 1f - smoothStep(rootR * 0.85f, rootR * 2.65f, dRoot)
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

    // Optional shoulder or haunch mass growing smoothly out of the trunk into the upper leg (IW-99a).
    private val hasGirdle: Boolean
    private val gAx: Float; private val gAy: Float; private val gAz: Float
    private val gBx: Float; private val gBy: Float; private val gBz: Float
    private val gAr: Float; private val gBr: Float
    private val gFwdX: Float; private val gFwdZ: Float
    private val gLatScale: Float
    private val gBlend: Float

    // Optional crisp rear hock point (calcaneus) on slender/medium hind legs (IW-99a).
    private val hasHock: Boolean
    private val hockX: Float; private val hockY: Float; private val hockZ: Float
    private val hockR: Float

    // Optional planted flat-soled foot with width-driven 2, 3, or 5 toes (IW-99a).
    private val hasPaw: Boolean
    private val pawCx: Float; private val pawCy: Float; private val pawCz: Float
    private val ankleX: Float; private val ankleY: Float; private val ankleZ: Float; private val ankleR: Float
    private val pawFx: Float; private val pawFz: Float
    private val pawSx: Float; private val pawSz: Float
    private val pawR: Float
    private val pawSlender: Float
    private val toeCount: Int
    private val soleY: Float
    private val trimSoleOnly: Boolean

    // Optional mitten hand + thumb for paired free-ended upper limbs of upright beings (IW-72).
    private val hasHand: Boolean
    private val handX: Float; private val handY: Float; private val handZ: Float
    private val handDx: Float; private val handDy: Float; private val handDz: Float
    private val handTx: Float; private val handTy: Float; private val handTz: Float
    private val handNx: Float; private val handNy: Float; private val handNz: Float
    private val handR: Float

    init {
        val raw0 = p.nodes.copyOf()
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        var hiR = minRadius
        for (i in 0 until rawCount) {
            val r = max(raw0[i * 4 + 3], minRadius)
            raw0[i * 4 + 3] = r
            if (r > hiR) hiR = r
            minX = min(minX, raw0[i * 4]); maxX = max(maxX, raw0[i * 4])
            minY = min(minY, raw0[i * 4 + 1]); maxY = max(maxY, raw0[i * 4 + 1])
            minZ = min(minZ, raw0[i * 4 + 2]); maxZ = max(maxZ, raw0[i * 4 + 2])
        }
        maxR = hiR
        val horizSpan = sqrt((maxX - minX) * (maxX - minX) + (maxZ - minZ) * (maxZ - minZ))
        val vertSpan = maxY - minY
        val hasStandingLegs = ctx.standingLegs.isNotEmpty()
        isTrunk = (rawCount >= 3 || (rawCount == 2 && hasStandingLegs)) && maxR >= 0.28f && !p.mirror && horizSpan > vertSpan * 0.75f
        trunkProfile = if (isTrunk) ctx.trunkProfile else null
        trunkLegged = isTrunk && hasStandingLegs
        trunkHasHindRow = isTrunk && ctx.hasFrontAndHindRows

        val rawLastIdx = (rawCount - 1) * 4
        val firstX = raw0[0]; val firstY = raw0[1]; val firstZ = raw0[2]; val hipR = raw0[3]
        val lastX0 = raw0[rawLastIdx]; val lastY0 = raw0[rawLastIdx + 1]; val lastZ0 = raw0[rawLastIdx + 2]
        val tipR = raw0[rawLastIdx + 3]
        val isStandingLeg = !isTrunk && ctx.isStandingLeg(p)
        val isMultiOrShellLeg = isStandingLeg && (ctx.effectiveLegCount >= 6 || (ctx.material == SubjectMaterial.SHELL && tipR < 0.11f))

        val leg = StandingLeg.of(p, raw0, ctx, minRadius)
        val legFwdX = leg.fwdX; val legFwdZ = leg.fwdZ
        val legH = leg.height; val slender = leg.slender
        val hasExplicitFoot = leg.hasExplicitFoot
        val isFrontLeg = !isTrunk && leg.kind == StandingLeg.Kind.FRONT
        val isHindLeg = !isTrunk && leg.kind == StandingLeg.Kind.HIND

        // Build refined node chain: anatomical standing legs, clean multi/shell legs, or wave-subdivided trunks.
        var workingNodes = raw0
        var footBaseX = lastX0; var footBaseY = lastY0; var footBaseZ = lastZ0
        var ankPosX = lastX0; var ankPosY = lastY0 + tipR * 0.45f; var ankPosZ = lastZ0; var ankRad = tipR * 0.80f
        var builtGirdle = false
        var tgAx = 0f; var tgAy = 0f; var tgAz = 0f
        var tgBx = 0f; var tgBy = 0f; var tgBz = 0f
        var tgAr = 0f; var tgBr = 0f; var tgLat = 0.8f; var tgBlend = 0.08f
        var builtHock = false
        var thX = 0f; var thY = 0f; var thZ = 0f; var thR = 0f
        var shapedStandingChain = false

        val chain = if (isTrunk) null else leg.chain
        if (chain != null) {
            if (isFrontLeg) {
                // Shoulder blade mass growing smoothly out of the chest/ribcage.
                builtGirdle = true
                val sideShift = if (p.mirror) -firstZ * 0.22f else 0f
                tgAx = firstX - legFwdX * hipR * 0.28f; tgAy = firstY + hipR * 0.54f; tgAz = firstZ + sideShift - legFwdZ * hipR * 0.28f
                tgBx = firstX + legFwdX * hipR * 0.14f; tgBy = firstY - hipR * 0.14f; tgBz = firstZ + legFwdZ * hipR * 0.14f
                tgAr = hipR * (0.98f + 0.08f * (1f - slender))
                tgBr = hipR * (0.86f + 0.08f * (1f - slender))
                tgLat = 0.74f + 0.10f * (1f - slender)
                tgBlend = hipR * 0.42f
            } else if (isHindLeg) {
                // Generous muscular haunch growing out of the pelvis/flank down toward the stifle.
                builtGirdle = true
                val sideShift = if (p.mirror) -firstZ * 0.18f else 0f
                tgAx = firstX - legFwdX * hipR * 0.22f; tgAy = firstY + hipR * 0.46f; tgAz = firstZ + sideShift - legFwdZ * hipR * 0.22f
                tgBx = chain[4] - legFwdX * hipR * 0.08f; tgBy = chain[5] + legH * 0.06f; tgBz = chain[6] - legFwdZ * hipR * 0.08f
                tgAr = hipR * (1.16f + 0.06f * (1f - slender))
                tgBr = hipR * (0.84f + 0.08f * (1f - slender))
                tgLat = 0.78f + 0.08f * (1f - slender)
                tgBlend = hipR * 0.44f

                // Subtle, warm rear hock point (calcaneus) on slender/medium hind legs so profile reads cleanly.
                if (leg.anat >= 0.28f) {
                    builtHock = true
                    thX = chain[8] - legFwdX * leg.hockR * 0.38f
                    thY = chain[9] + leg.hockR * 0.14f
                    thZ = chain[10] - legFwdZ * leg.hockR * 0.38f
                    thR = max(leg.hockR * 0.54f, minRadius * 1.15f)
                }
            }
            workingNodes = chain
            shapedStandingChain = true
            footBaseX = chain[16]; footBaseY = lastY0; footBaseZ = chain[18]
            ankPosX = chain[12]; ankPosY = chain[13]; ankPosZ = chain[14]; ankRad = chain[15]
        } else if (isMultiOrShellLeg) {
            // Keep multi-legged / shelled splayed posture crisp; gently refine distal taper toward ground tip.
            if (rawCount >= 3) {
                val ankleIdx = (rawCount - 2) * 4 + 3
                if (workingNodes[ankleIdx] > workingNodes[3] * 0.72f) {
                    workingNodes[ankleIdx] = max(minRadius, workingNodes[ankleIdx] * 0.86f)
                }
            }
        } else if (isTrunk && rawCount in 2..4 && trunkLegged) {
            // Subdivide short horizontal trunks into 7 smooth stations so chest depth, flank tuck, and back wave curve cleanly.
            val subN = 7
            val cum = FloatArray(rawCount)
            for (i in 1 until rawCount) {
                val ddx = raw0[i * 4] - raw0[(i - 1) * 4]
                val ddy = raw0[i * 4 + 1] - raw0[(i - 1) * 4 + 1]
                val ddz = raw0[i * 4 + 2] - raw0[(i - 1) * 4 + 2]
                cum[i] = cum[i - 1] + sqrt(ddx * ddx + ddy * ddy + ddz * ddz)
            }
            val tot = cum[rawCount - 1].coerceAtLeast(1e-4f)
            val sub = FloatArray(subN * 4)
            var seg = 0
            for (k in 0 until subN) {
                val target = tot * k / (subN - 1).toFloat()
                while (seg < rawCount - 2 && cum[seg + 1] < target) seg++
                val span = (cum[seg + 1] - cum[seg]).coerceAtLeast(1e-5f)
                val u = ((target - cum[seg]) / span).coerceIn(0f, 1f)
                val a = seg * 4; val b = (seg + 1) * 4
                sub[k * 4] = raw0[a] + (raw0[b] - raw0[a]) * u
                sub[k * 4 + 1] = raw0[a + 1] + (raw0[b + 1] - raw0[a + 1]) * u
                sub[k * 4 + 2] = raw0[a + 2] + (raw0[b + 2] - raw0[a + 2]) * u
                sub[k * 4 + 3] = raw0[a + 3] + (raw0[b + 3] - raw0[a + 3]) * u
            }
            workingNodes = sub
        }

        hasGirdle = builtGirdle
        gAx = tgAx; gAy = tgAy; gAz = tgAz
        gBx = tgBx; gBy = tgBy; gBz = tgBz
        gAr = tgAr; gBr = tgBr
        gFwdX = legFwdX; gFwdZ = legFwdZ
        gLatScale = tgLat; gBlend = tgBlend

        hasHock = builtHock
        hockX = thX; hockY = thY; hockZ = thZ; hockR = thR

        // Resample curved limbs (skip on our already-articulated 5-station standing legs so joints stay crisp!).
        val n = if (shapedStandingChain) {
            workingNodes
        } else {
            Curve.resampleLimb(workingNodes, p.move, isLeg = isStandingLeg || LegGuard.isLeg(p), organic = true)
        }
        count = n.size / 4
        segCount = max(1, count - 1)
        smoothedCurve = !shapedStandingChain && (count > workingNodes.size / 4)

        val lastIdx = (count - 1) * 4
        val startDot = (n[0] - n[lastIdx]) * ctx.bodyFwdX + (n[2] - n[lastIdx + 2]) * ctx.bodyFwdZ
        headAtStart = startDot >= 0f

        // Apply subtle dorsal centerline wave directly onto horizontal legged trunks so the spine flows organically.
        if (isTrunk && trunkLegged && count >= 3) {
            val prof = trunkProfile
            var lenSum = 0f
            val nodeS = FloatArray(count)
            for (i in 1 until count) {
                val ddx = n[i * 4] - n[(i - 1) * 4]
                val ddy = n[i * 4 + 1] - n[(i - 1) * 4 + 1]
                val ddz = n[i * 4 + 2] - n[(i - 1) * 4 + 2]
                lenSum += sqrt(ddx * ddx + ddy * ddy + ddz * ddz)
                nodeS[i] = lenSum
            }
            val invTot = 1f / lenSum.coerceAtLeast(1e-4f)
            for (i in 0 until count) {
                val sRaw = nodeS[i] * invTot
                val sHead = if (headAtStart) sRaw else (1f - sRaw)
                val wave = prof?.dorsalWave(sHead) ?: defaultDorsalWave(sHead, trunkHasHindRow)
                n[i * 4 + 1] += wave * n[i * 4 + 3] * (if (trunkHasHindRow) 0.52f else 0.28f)
            }
        }

        ax = FloatArray(segCount); ay = FloatArray(segCount); az = FloatArray(segCount)
        ar = FloatArray(segCount); br = FloatArray(segCount)
        dx = FloatArray(segCount); dy = FloatArray(segCount); dz = FloatArray(segCount)
        segLen = FloatArray(segCount); invLen2 = FloatArray(segCount)
        cumLen = FloatArray(segCount)
        tx = FloatArray(segCount); ty = FloatArray(segCount); tz = FloatArray(segCount)
        ux = FloatArray(segCount); uy = FloatArray(segCount); uz = FloatArray(segCount)
        vx = FloatArray(segCount); vy = FloatArray(segCount); vz = FloatArray(segCount)
        jointK = FloatArray(segCount)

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

            // Build mirror-symmetric local cross-section basis (u = dorsal/flexion, v = lateral).
            var iux: Float; var iuy: Float; var iuz: Float
            if (trunkLegged) {
                // On horizontal legged trunks, project world +Y perpendicular to tangent so dorsal/ventral works at ANY yaw.
                iux = -ity * itx; iuy = 1f - ity * ity; iuz = -ity * itz
                val ul0 = sqrt(iux * iux + iuy * iuy + iuz * iuz)
                if (ul0 > 1e-4f) {
                    iux /= ul0; iuy /= ul0; iuz /= ul0
                } else {
                    iux = 1f; iuy = 0f; iuz = 0f
                }
            } else if (shapedStandingChain) {
                // On standing legs, align flexion axis u with body forward (works at ANY yaw, and mirror-symmetric on z=0!).
                val dotF = legFwdX * itx + legFwdZ * itz
                iux = legFwdX - dotF * itx
                iuy = -dotF * ity
                iuz = legFwdZ - dotF * itz
                val ul0 = sqrt(iux * iux + iuy * iuy + iuz * iuz)
                if (ul0 > 1e-4f) {
                    iux /= ul0; iuy /= ul0; iuz /= ul0
                } else {
                    iux = ity; iuy = -itx; iuz = 0f
                    val ul1 = sqrt(iux * iux + iuy * iuy + iuz * iuz).coerceAtLeast(1e-5f)
                    iux /= ul1; iuy /= ul1; iuz /= ul1
                }
            } else {
                if (abs(itz) < 0.85f) {
                    iux = ity; iuy = -itx; iuz = 0f
                } else {
                    iux = 0f; iuy = itz; iuz = -ity
                }
                val ul = sqrt(iux * iux + iuy * iuy + iuz * iuz).coerceAtLeast(1e-5f)
                iux /= ul; iuy /= ul; iuz /= ul
                if (abs(ity) < 0.65f && iuy < 0f) { iux = -iux; iuy = -iuy; iuz = -iuz }
            }
            ux[s] = iux; uy[s] = iuy; uz[s] = iuz
            vx[s] = ity * iuz - itz * iuy
            vy[s] = itz * iux - itx * iuz
            vz[s] = itx * iuy - ity * iux

            val minSegR = min(ar[s], br[s])
            jointK[s] = when {
                smoothedCurve -> 0f
                shapedStandingChain -> min(max(p.blend * 0.26f, minSegR * 0.24f), minSegR * 0.34f).coerceAtLeast(0.014f)
                else -> min(p.blend * 0.22f, minSegR * 0.26f).coerceAtLeast(0.012f)
            }

            val padR = max(ar[s], br[s]) * (if (trunkLegged) 1.32f else 1.20f)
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
        val rootCap = when {
            isSlenderNeck -> 0.06f
            hasOwnPigment -> if (isStandingLeg) 0.16f else 0.13f
            isFrontLeg || isHindLeg -> 0.28f
            else -> 0.24f
        }
        val rootFactor = when {
            isSlenderNeck -> 0.42f
            hasOwnPigment -> 0.54f
            isFrontLeg || isHindLeg -> 0.84f
            else -> 0.72f
        }
        rootBlend = if (rootR >= 0.085f) {
            max(blend, max(p.blend, min(rootR * rootFactor, rootCap))).coerceAtMost(0.28f)
        } else blend
        endBlend = if (endAttached && endR >= 0.085f && !isSlenderNeck && !isStandingLeg) {
            max(blend, max(p.blend, min(endR * rootFactor, rootCap))).coerceAtMost(0.24f)
        } else blend

        if (hasGirdle) {
            val gp = max(gAr, gBr) * 1.25f + gBlend
            loX = min(loX, min(gAx, gBx) - gp); hiX = max(hiX, max(gAx, gBx) + gp)
            loY = min(loY, min(gAy, gBy) - gp); hiY = max(hiY, max(gAy, gBy) + gp)
            loZ = min(loZ, min(gAz, gBz) - gp); hiZ = max(hiZ, max(gAz, gBz) + gp)
        }
        if (hasHock) {
            val hp = hockR * 1.6f
            loX = min(loX, hockX - hp); hiX = max(hiX, hockX + hp)
            loY = min(loY, hockY - hp); hiY = max(hiY, hockY + hp)
            loZ = min(loZ, hockZ - hp); hiZ = max(hiZ, hockZ + hp)
        }

        // Sculpted flat-soled foot (wider on ground than above, split into 2, 3, or 5 toes by width) when none is drawn.
        val addPaw = isStandingLeg && !isMultiOrShellLeg && !hasExplicitFoot && tipR >= 0.055f
        hasPaw = addPaw
        trimSoleOnly = !addPaw && isStandingLeg && (isMultiOrShellLeg || lastY0 - tipR < 0.02f)
        pawR = tipR
        pawSlender = slender
        pawCx = footBaseX; pawCy = footBaseY; pawCz = footBaseZ
        ankleX = ankPosX; ankleY = ankPosY; ankleZ = ankPosZ; ankleR = ankRad
        soleY = if (addPaw) max(0.02f, footBaseY - tipR * 0.50f) else 0.02f
        if (addPaw) {
            pawFx = legFwdX; pawFz = legFwdZ
            pawSx = -legFwdZ; pawSz = legFwdX
            val baseHalfW = tipR * (1.08f + 0.10f * (1f - slender))
            val footWidth = baseHalfW * 2f
            // Toe count derived strictly from foot width and grid resolution: 2, 3, or 5 as width allows.
            toeCount = when {
                footWidth >= max(0.35f, minRadius * 14f) -> 5
                footWidth >= max(0.20f, minRadius * 8.5f) -> 3
                else -> 2
            }
            val pawReach = tipR * 2.35f
            loX = min(loX, pawCx - pawReach); hiX = max(hiX, pawCx + pawReach)
            loY = min(loY, soleY - tipR * 0.35f); hiY = max(hiY, pawCy + tipR * 1.15f)
            loZ = min(loZ, pawCz - pawReach); hiZ = max(hiZ, pawCz + pawReach)
        } else {
            pawFx = 1f; pawFz = 0f; pawSx = 0f; pawSz = 1f
            toeCount = 0
        }

        // General mitten hand + thumb for paired free-ended upper limbs on upright beings (IW-72).
        val addHand = !isTrunk && !isStandingLeg && !addPaw && rawCount in 2..4 &&
            p.move != PartMove.WAVE && p.move != PartMove.WAG && p.move != PartMove.FLAP &&
            lastY0 > 0.35f && tipR >= raw0[3] * 0.45f && tipR in 0.055f..0.16f && raw0[3] <= 0.22f &&
            ctx.isUpright &&
            ctx.isFreeTip(p, n[lastIdx], lastY0, n[lastIdx + 2], tipR) &&
            ctx.hasPairedUpperLimb(p, raw0[0], raw0[1], raw0[2]) &&
            !ctx.hasExplicitToesNear(p, n[lastIdx], lastY0, n[lastIdx + 2], tipR)
        hasHand = addHand
        handX = n[lastIdx]; handY = lastY0; handZ = n[lastIdx + 2]; handR = tipR
        if (addHand) {
            val ls = segCount - 1
            val hdx = tx[ls]; val hdy = ty[ls]; val hdz = tz[ls]
            var hnx = ctx.frontX - (ctx.frontX * hdx + ctx.frontZ * hdz) * hdx
            var hny = -(ctx.frontX * hdx + ctx.frontZ * hdz) * hdy
            var hnz = ctx.frontZ - (ctx.frontX * hdx + ctx.frontZ * hdz) * hdz
            var hnl = sqrt(hnx * hnx + hny * hny + hnz * hnz)
            if (hnl < 1e-3f) {
                hnx = ux[ls]; hny = uy[ls]; hnz = uz[ls]
                hnl = sqrt(hnx * hnx + hny * hny + hnz * hnz).coerceAtLeast(1e-5f)
            }
            hnx /= hnl; hny /= hnl; hnz /= hnl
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
                if (trunkLegged) {
                    val prof = trunkProfile
                    val ventral = prof?.ventralFactor(sHead) ?: defaultVentralFactor(sHead, trunkHasHindRow)
                    val wave = prof?.dorsalWave(sHead) ?: defaultDorsalWave(sHead, trunkHasHindRow)
                    val lat = prof?.lateralFactor(sHead) ?: defaultLateralFactor(sHead, trunkHasHindRow)
                    val spineTrim = if (qu > r * 0.24f) 0.92f else 1f
                    scaleU = if (qu < 0f) ventral else (1f + wave)
                    scaleV = lat * spineTrim
                } else {
                    val waist = smoothBump(sHead, 0.38f, 0.62f, 0.86f)
                    val rib = smoothBump(sHead, 0.06f, 0.26f, 0.50f)
                    val spineTrim = if (qu > r * 0.22f) 0.93f else 1f
                    scaleU = if (qu < 0f) (1f - 0.14f * waist + 0.04f * rib) else (1f + 0.03f * rib)
                    scaleV = (0.91f - 0.10f * waist + 0.02f * rib) * spineTrim
                }
            } else {
                val l = segLen[s]
                if (!smoothedCurve && l > max(ar[s], br[s]) * 1.15f) {
                    val muscle = 0.075f * sin(h * PI.toFloat()) * (1f - h) * 1.55f
                    val tendon = 0.105f * smoothStep(0.52f, 0.82f, h) * (1f - smoothStep(0.84f, 1.0f, h))
                    r *= (1f + muscle - tendon)
                }
                if (!smoothedCurve && abs(ty[s]) > 0.45f) {
                    scaleU = 1.05f
                    scaleV = 0.86f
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

        if (hasGirdle) {
            val gdx = gBx - gAx; val gdy = gBy - gAy; val gdz = gBz - gAz
            val gpx = x - gAx; val gpy = y - gAy; val gpz = z - gAz
            val gh = ((gpx * gdx + gpy * gdy + gpz * gdz) / max(gdx * gdx + gdy * gdy + gdz * gdz, 1e-6f)).coerceIn(0f, 1f)
            val gqx = gpx - gdx * gh; val gqy = gpy - gdy * gh; val gqz = gpz - gdz * gh
            // Flatten laterally perpendicular to body forward so shoulder/haunch hugs the flank cleanly.
            val sideX = -gFwdZ; val sideZ = gFwdX
            val qLat = gqx * sideX + gqz * sideZ
            val qFwd = gqx * gFwdX + gqz * gFwdZ
            val qLatS = qLat / gLatScale
            val gR = gAr + (gBr - gAr) * gh
            val girdleD = (sqrt(qFwd * qFwd + gqy * gqy + qLatS * qLatS) - gR) * gLatScale
            d = smoothMin(d, girdleD, gBlend)
        }

        if (hasHock) {
            val hx = x - hockX; val hy = y - hockY; val hz = z - hockZ
            val hockD = sqrt(hx * hx + hy * hy + hz * hz) - hockR
            d = smoothMin(d, hockD, hockR * 0.72f)
        }

        if (hasPaw) {
            val r = pawR
            val padH = r * (0.58f + 0.10f * (1f - pawSlender))
            val padFwdCenter = r * (0.40f - 0.10f * (1f - pawSlender))
            val pcx = pawCx + pawFx * padFwdCenter
            val pcy = soleY + padH * 0.52f
            val pcz = pawCz + pawFz * padFwdCenter

            // Instep bridge connecting the slim lower ankle smoothly down into the forward foot pad.
            val bdx = pcx - ankleX; val bdy = pcy - ankleY; val bdz = pcz - ankleZ
            val bpx = x - ankleX; val bpy = y - ankleY; val bpz = z - ankleZ
            val bh = ((bpx * bdx + bpy * bdy + bpz * bdz) / max(bdx * bdx + bdy * bdy + bdz * bdz, 1e-6f)).coerceIn(0f, 1f)
            val bqx = bpx - bdx * bh; val bqy = bpy - bdy * bh; val bqz = bpz - bdz * bh
            val bridgeR = ankleR + (r * 0.72f - ankleR) * bh
            val bridgeD = sqrt(bqx * bqx + bqy * bqy + bqz * bqz) - bridgeR
            d = smoothMin(d, bridgeD, r * 0.22f)

            // Foot pad: wider on the ground than above (trapezoidal flare toward soleY), compact in front so toes read clearly.
            val rx = x - pcx; val ry = y - pcy; val rz = z - pcz
            val pf = rx * pawFx + rz * pawFz
            val ps = rx * pawSx + rz * pawSz
            val hAboveSole = ((y - soleY) / max(padH, 1e-4f)).coerceIn(0f, 1f)
            val groundFlare = 1.16f - 0.38f * hAboveSole
            val padRx = r * (0.86f - 0.08f * (1f - pawSlender)) * (0.94f + 0.12f * (1f - hAboveSole))
            val padRy = padH * 0.85f
            val padRz = r * (0.98f + 0.10f * (1f - pawSlender)) * groundFlare
            val pfN = pf / padRx; val pyN = ry / padRy; val psN = ps / padRz
            val k = sqrt(pfN * pfN + pyN * pyN + psN * psN)
            val gx = pfN / padRx; val gy = pyN / padRy; val gz = psN / padRz
            val g = sqrt(gx * gx + gy * gy + gz * gz)
            val padD = if (g < 1e-6f) -padRy else k * (k - 1f) / g
            d = smoothMin(d, padD, r * 0.20f)

            // Front split into 2, 3, or 5 cleanly separated rounded toes as width allows (never overlapping into one blob).
            val maxAng = when (toeCount) {
                2 -> 0.36f
                3 -> 0.54f
                else -> 0.86f
            }
            val toeR0 = when (toeCount) {
                2 -> r * 0.35f
                3 -> r * 0.30f
                else -> r * 0.23f
            }
            val toeR1 = when (toeCount) {
                2 -> r * 0.27f
                3 -> r * 0.22f
                else -> r * 0.18f
            }
            val reachScale = when (toeCount) {
                2 -> 1.32f
                3 -> 1.38f
                else -> 1.24f
            }
            val toeBlend = r * (if (toeCount == 5) 0.036f else 0.044f)
            val toeBaseY = soleY + toeR0 * 0.78f
            val toeTipY = soleY + toeR1 * 0.72f
            val halfSpan = max(1f, (toeCount - 1) * 0.5f)
            for (ti in 0 until toeCount) {
                val u = (ti - (toeCount - 1) * 0.5f) / halfSpan
                val ang = u * maxAng
                val ca = cos(ang); val sa = sin(ang)
                val dfx = pawFx * ca + pawSx * sa
                val dfz = pawFz * ca + pawSz * sa
                val archFwd = 1f - 0.12f * u * u
                val bDist = r * (if (toeCount == 5) 0.50f else 0.42f)
                val eDist = r * reachScale * archFwd
                val bX = pcx + dfx * bDist; val bZ = pcz + dfz * bDist
                val eX = pcx + dfx * eDist; val eZ = pcz + dfz * eDist
                val tdx = eX - bX; val tdy = toeTipY - toeBaseY; val tdz = eZ - bZ
                val tpx = x - bX; val tpy = y - toeBaseY; val tpz = z - bZ
                val th = ((tpx * tdx + tpy * tdy + tpz * tdz) / max(tdx * tdx + tdy * tdy + tdz * tdz, 1e-6f)).coerceIn(0f, 1f)
                val tqx = tpx - tdx * th; val tqy = tpy - tdy * th; val tqz = tpz - tdz * th
                val toeD = sqrt(tqx * tqx + tqy * tqy + tqz * tqz) - (toeR0 + (toeR1 - toeR0) * th)
                d = smoothMin(d, toeD, toeBlend)
            }
            // Ground the sole cleanly flat on the earth plane.
            d = smoothMax(d, soleY - y, 0.012f)
        } else if (trimSoleOnly) {
            d = smoothMax(d, soleY - y, 0.010f)
        }

        if (hasHand) {
            val r = handR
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

    private fun defaultDorsalWave(sHead: Float, hasHind: Boolean): Float {
        val withers = 0.090f * smoothBump(sHead, 0.05f, 0.23f, 0.44f)
        val saddle = -0.068f * smoothBump(sHead, 0.28f, 0.50f, 0.72f)
        val croup = 0.058f * smoothBump(sHead, 0.60f, 0.80f, 0.98f)
        return if (hasHind) (withers + saddle + croup) else (withers * 0.65f + saddle * 0.45f)
    }

    private fun defaultVentralFactor(sHead: Float, hasHind: Boolean): Float {
        val chest = smoothBump(sHead, 0.03f, 0.24f, 0.54f)
        val flank = smoothBump(sHead, 0.46f, 0.70f, 0.93f)
        return if (hasHind) (1f + 0.20f * chest - 0.28f * flank) else (1f + 0.14f * chest - 0.08f * flank)
    }

    private fun defaultLateralFactor(sHead: Float, hasHind: Boolean): Float {
        val chest = smoothBump(sHead, 0.04f, 0.24f, 0.52f)
        val flank = smoothBump(sHead, 0.46f, 0.70f, 0.92f)
        return if (hasHind) (0.85f + 0.03f * chest - 0.15f * flank) else (0.89f + 0.03f * chest - 0.06f * flank)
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
