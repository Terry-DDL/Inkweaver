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
    /** Whether a shoulder or haunch mass grows over the root; a leg in a shell of its own has none (IW-116). */
    girdled: Boolean = true,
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
    private val isWingArm: Boolean
    private val isHydrofoil: Boolean
    private val trunkProfile: TrunkProfile?
    private val trunkLegged: Boolean
    private val trunkHasHindRow: Boolean
    private val headAtStart: Boolean
    private val totalLen: Float
    private val maxR: Float
    private val rootR: Float
    private val endR: Float
    private val rootBlend: Float
    private val digitReach: Float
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

    // Optional planted flat-soled foot with width-driven 2, 3, or 5 toes (IW-99a) + hard claws/nails (IW-99b).
    private val hasPaw: Boolean
    private val pawHardClaws: Boolean
    private val clawMinR: Float
    private val pawCx: Float; private val pawCy: Float; private val pawCz: Float
    private val ankleX: Float; private val ankleY: Float; private val ankleZ: Float; private val ankleR: Float
    private val pawFx: Float; private val pawFz: Float
    private val pawSx: Float; private val pawSz: Float
    private val pawR: Float
    private val pawSlender: Float
    private val toeCount: Int
    private val soleY: Float
    private val trimSoleOnly: Boolean

    // Optional grasping hand (palm + thumb + gently bent fingers, with claws on hard material) or hard pincer claw (IW-99b).
    private val hasHand: Boolean
    private val handX: Float; private val handY: Float; private val handZ: Float
    private val handDx: Float; private val handDy: Float; private val handDz: Float
    private val handTx: Float; private val handTy: Float; private val handTz: Float
    private val handNx: Float; private val handNy: Float; private val handNz: Float
    private val handR: Float
    private val palmCx: Float; private val palmCy: Float; private val palmCz: Float
    private val palmRd: Float; private val palmRt: Float; private val palmRn: Float
    private val palmBlend: Float
    private val digitPalmBlend: Float
    private val digitSegs: FloatArray
    private val digitChains: IntArray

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
        isWingArm = !isTrunk && !isStandingLeg && ctx.isWingArmLimb(p)
        isHydrofoil = !isTrunk && !isStandingLeg && !isWingArm && ctx.isHydrofoilFlipper(p)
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
            if (ctx.isHardMaterial && !hasExplicitFoot) {
                val tipROff = (rawCount - 1) * 4 + 3
                workingNodes[tipROff] = min(workingNodes[tipROff], max(minRadius * 0.90f, hipR * 0.48f))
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

        hasGirdle = builtGirdle && girdled
        gAx = tgAx; gAy = tgAy; gAz = tgAz
        gBx = tgBx; gBy = tgBy; gBz = tgBz
        gAr = tgAr; gBr = tgBr
        gFwdX = legFwdX; gFwdZ = legFwdZ
        gLatScale = tgLat; gBlend = tgBlend

        hasHock = builtHock
        hockX = thX; hockY = thY; hockZ = thZ; hockR = thR

        val endKind = if (!isTrunk && !isStandingLeg) ctx.limbEndKind(p, minRadius) else LimbEndKind.NONE

        // Subdivide short hanging limbs so they keep full root volume and grow smoothly thin toward the tip (IW-99b).
        if (endKind == LimbEndKind.HANG_THIN && workingNodes.size / 4 in 2..3) {
            val wCount = workingNodes.size / 4
            val subN = 5
            val cum = FloatArray(wCount)
            for (i in 1 until wCount) {
                val ddx = workingNodes[i * 4] - workingNodes[(i - 1) * 4]
                val ddy = workingNodes[i * 4 + 1] - workingNodes[(i - 1) * 4 + 1]
                val ddz = workingNodes[i * 4 + 2] - workingNodes[(i - 1) * 4 + 2]
                cum[i] = cum[i - 1] + sqrt(ddx * ddx + ddy * ddy + ddz * ddz)
            }
            val tot = cum[wCount - 1].coerceAtLeast(1e-4f)
            val sub = FloatArray(subN * 4)
            var seg = 0
            for (k in 0 until subN) {
                val target = tot * k / (subN - 1).toFloat()
                while (seg < wCount - 2 && cum[seg + 1] < target) seg++
                val span = (cum[seg + 1] - cum[seg]).coerceAtLeast(1e-5f)
                val u = ((target - cum[seg]) / span).coerceIn(0f, 1f)
                val a = seg * 4; val b = (seg + 1) * 4
                sub[k * 4] = workingNodes[a] + (workingNodes[b] - workingNodes[a]) * u
                sub[k * 4 + 1] = workingNodes[a + 1] + (workingNodes[b + 1] - workingNodes[a + 1]) * u
                sub[k * 4 + 2] = workingNodes[a + 2] + (workingNodes[b + 2] - workingNodes[a + 2]) * u
                sub[k * 4 + 3] = workingNodes[a + 3] + (workingNodes[b + 3] - workingNodes[a + 3]) * u
            }
            workingNodes = sub
        }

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

        // What only hangs grows thin toward its free tip while keeping grid-safe continuity (IW-99b).
        if (endKind == LimbEndKind.HANG_THIN && count >= 2) {
            val nodeS = FloatArray(count)
            var lenSum = 0f
            for (i in 1 until count) {
                val ddx = n[i * 4] - n[(i - 1) * 4]
                val ddy = n[i * 4 + 1] - n[(i - 1) * 4 + 1]
                val ddz = n[i * 4 + 2] - n[(i - 1) * 4 + 2]
                lenSum += sqrt(ddx * ddx + ddy * ddy + ddz * ddz)
                nodeS[i] = lenSum
            }
            val invTot = 1f / lenSum.coerceAtLeast(1e-4f)
            val floorR = if (p.move == PartMove.WAVE) minRadius * 0.80f else minRadius * 0.86f
            val baseR = max(n[3], floorR)
            val targetTipR = min(max(n[lastIdx + 3], floorR), max(floorR, min(baseR * 0.22f, 0.032f)))
            for (i in 1 until count) {
                val s = nodeS[i] * invTot
                if (s > 0.14f) {
                    val u = ((s - 0.14f) / 0.86f).coerceIn(0f, 1f)
                    val taper = u * (0.48f + 0.52f * u)
                    val envR = baseR * (1f - taper) + targetTipR * taper
                    n[i * 4 + 3] = max(floorR, min(n[i * 4 + 3], envR))
                }
            }
        } else if (endKind == LimbEndKind.GRASP_HAND && count >= 2) {
            // Subtle wrist cinch before the palm flares out so the hand reads cleanly.
            n[lastIdx + 3] = max(minRadius, n[lastIdx + 3] * 0.88f)
        }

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
            } else if (shapedStandingChain || isWingArm || isHydrofoil) {
                // On standing legs, wing arms, and hydrofoils, align chord/flexion axis u with body forward (any yaw, mirror-safe!).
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

            val padR = max(ar[s], br[s]) * when {
                isHydrofoil -> 1.62f
                trunkLegged -> 1.32f
                else -> 1.20f
            }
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
        pawHardClaws = addPaw && ctx.isHardMaterial
        clawMinR = minRadius * 0.78f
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
            val pawReach = tipR * (if (pawHardClaws) 2.70f else 2.35f)
            loX = min(loX, pawCx - pawReach); hiX = max(hiX, pawCx + pawReach)
            loY = min(loY, soleY - tipR * 0.35f); hiY = max(hiY, pawCy + tipR * 1.15f)
            loZ = min(loZ, pawCz - pawReach); hiZ = max(hiZ, pawCz + pawReach)
        } else {
            pawFx = 1f; pawFz = 0f; pawSx = 0f; pawSz = 1f
            toeCount = 0
        }

        // General grasping hand (palm + thumb + resting-bent fingers + claws on hard material) or hard pincer claw (IW-99b).
        val addGraspHand = endKind == LimbEndKind.GRASP_HAND
        val addGraspClaw = endKind == LimbEndKind.GRASP_CLAW
        hasHand = addGraspHand || addGraspClaw
        handX = n[lastIdx]; handY = n[lastIdx + 1]; handZ = n[lastIdx + 2]; handR = tipR
        if (hasHand) {
            val ls = segCount - 1
            val hdx = tx[ls]; val hdy = ty[ls]; val hdz = tz[ls]
            // Palm normal N: faces inward toward body midline and forward along body front (mirror-symmetric on z=0).
            val refCoreZ = if (p.mirror) 0f else ctx.coreZ
            val toCx0 = ctx.coreX - handX; val toCz0 = refCoreZ - handZ
            val toCLen = sqrt(toCx0 * toCx0 + toCz0 * toCz0)
            val toCx = if (toCLen > 1e-4f) toCx0 / toCLen else 0f
            val toCz = if (toCLen > 1e-4f) toCz0 / toCLen else 0f
            val fwdX = legFwdX; val fwdZ = legFwdZ
            var pnx = toCx * 0.65f + fwdX * 0.55f
            var pny = -0.18f * (1f - abs(hdy))
            var pnz = toCz * 0.65f + fwdZ * 0.55f
            val dotPN = pnx * hdx + pny * hdy + pnz * hdz
            pnx -= dotPN * hdx; pny -= dotPN * hdy; pnz -= dotPN * hdz
            var pnl = sqrt(pnx * pnx + pny * pny + pnz * pnz)
            if (pnl < 1e-3f) {
                pnx = ux[ls]; pny = uy[ls]; pnz = uz[ls]
                pnl = sqrt(pnx * pnx + pny * pny + pnz * pnz).coerceAtLeast(1e-5f)
            }
            pnx /= pnl; pny /= pnl; pnz /= pnl
            // Knuckle breadth / thumb axis T = cross(N, D), oriented toward top / front / medial thumb side.
            var ptx = pny * hdz - pnz * hdy
            var pty = pnz * hdx - pnx * hdz
            var ptz = pnx * hdy - pny * hdx
            val ptl = sqrt(ptx * ptx + pty * pty + ptz * ptz).coerceAtLeast(1e-5f)
            ptx /= ptl; pty /= ptl; ptz /= ptl
            val thumbPref = ptx * (fwdX * 0.50f + toCx * 0.35f) + pty * 0.78f + ptz * (fwdZ * 0.50f + toCz * 0.35f)
            if (thumbPref < 0f) { ptx = -ptx; pty = -pty; ptz = -ptz }

            handDx = hdx; handDy = hdy; handDz = hdz
            handTx = ptx; handTy = pty; handTz = ptz
            handNx = pnx; handNy = pny; handNz = pnz

            val r = handR
            val segList = ArrayList<Float>(128)
            val chainStarts = ArrayList<Int>(8)
            fun addSeg(
                x0: Float, y0: Float, z0: Float, r0: Float,
                x1: Float, y1: Float, z1: Float, r1: Float,
                jBlend: Float,
            ) {
                val sdx = x1 - x0; val sdy = y1 - y0; val sdz = z1 - z0
                val l2 = sdx * sdx + sdy * sdy + sdz * sdz
                segList.add(x0); segList.add(y0); segList.add(z0); segList.add(r0)
                segList.add(sdx); segList.add(sdy); segList.add(sdz); segList.add(1f / max(l2, 1e-6f))
                segList.add(r1); segList.add(jBlend)
                val pad = max(r0, r1) + jBlend + r * 0.16f
                loX = min(loX, min(x0, x1) - pad); hiX = max(hiX, max(x0, x1) + pad)
                loY = min(loY, min(y0, y1) - pad); hiY = max(hiY, max(y0, y1) + pad)
                loZ = min(loZ, min(z0, z1) - pad); hiZ = max(hiZ, max(z0, z1) + pad)
            }
            fun pt(dOff: Float, tOff: Float, nOff: Float): FloatArray = floatArrayOf(
                handX + hdx * dOff + ptx * tOff + pnx * nOff,
                handY + hdy * dOff + pty * tOff + pny * nOff,
                handZ + hdz * dOff + ptz * tOff + pnz * nOff,
            )

            if (addGraspClaw) {
                // Stout hard-material grasping palm/chela splitting into two opposing curved pincer jaws with an open gap.
                val pc = pt(r * 0.54f, 0f, r * 0.04f)
                palmCx = pc[0]; palmCy = pc[1]; palmCz = pc[2]
                palmRd = r * 0.88f; palmRt = r * 1.04f; palmRn = r * 0.60f
                palmBlend = r * 0.22f
                digitPalmBlend = r * 0.10f

                val tipMin = max(minRadius * 0.78f, r * 0.10f)
                // Outer fixed jaw (-T side, stronger, arcs outward then hooks inward leaving a clean open bite gap)
                chainStarts.add(segList.size / 10)
                val o0 = pt(r * 0.98f, -r * 0.54f, r * 0.04f)
                val o1 = pt(r * 1.88f, -r * 0.86f, r * 0.20f)
                val o2 = pt(r * 2.58f, -r * 0.38f, r * 0.42f)
                addSeg(o0[0], o0[1], o0[2], r * 0.42f, o1[0], o1[1], o1[2], r * 0.28f, r * 0.13f)
                addSeg(o1[0], o1[1], o1[2], r * 0.28f, o2[0], o2[1], o2[2], tipMin, r * 0.11f)

                // Inner movable jaw (+T side, slightly shorter, opposes outer jaw with crisp open V-cleft)
                chainStarts.add(segList.size / 10)
                val m0 = pt(r * 0.88f, r * 0.50f, r * 0.06f)
                val m1 = pt(r * 1.68f, r * 0.78f, r * 0.22f)
                val m2 = pt(r * 2.32f, r * 0.36f, r * 0.42f)
                addSeg(m0[0], m0[1], m0[2], r * 0.36f, m1[0], m1[1], m1[2], r * 0.24f, r * 0.11f)
                addSeg(m1[0], m1[1], m1[2], r * 0.24f, m2[0], m2[1], m2[2], tipMin, r * 0.09f)
                chainStarts.add(segList.size / 10)
            } else {
                // Palm + opposable thumb + width-driven fingers that bend gently toward the palm at rest (+ hard claws if hard).
                val pc = pt(r * 0.68f, 0f, r * 0.05f)
                palmCx = pc[0]; palmCy = pc[1]; palmCz = pc[2]
                palmRd = r * 0.84f; palmRt = r * 1.06f; palmRn = r * 0.46f
                palmBlend = r * 0.20f

                val knuckleSpan = r * 1.98f
                val fMinR = max(minRadius * 0.96f, r * 0.20f)
                val fingerCount = when {
                    knuckleSpan >= fMinR * 7.6f -> 4
                    knuckleSpan >= fMinR * 4.8f -> 3
                    else -> 2
                }
                val fR0 = max(
                    minRadius * 0.96f,
                    min(r * (if (fingerCount == 4) 0.215f else if (fingerCount == 3) 0.255f else 0.29f), knuckleSpan / (fingerCount * 2.30f)),
                )
                val fR1 = max(minRadius * 0.90f, fR0 * 0.87f)
                val fR2 = max(minRadius * 0.84f, fR0 * 0.75f)
                digitPalmBlend = min(fR0 * 0.18f, r * 0.042f)
                val hardClaws = ctx.isHardMaterial

                // Opposable thumb on +T side, gently bent inward toward palm.
                chainStarts.add(segList.size / 10)
                val tr0 = max(minRadius * 1.00f, r * 0.30f)
                val tr1 = max(minRadius * 0.92f, tr0 * 0.84f)
                val tr2 = max(minRadius * 0.84f, tr0 * 0.72f)
                val th0 = pt(r * 0.30f, palmRt * 0.66f, r * 0.14f)
                val th1 = pt(r * 0.86f, palmRt * 1.12f, r * 0.36f)
                val th2 = pt(r * 1.30f, palmRt * 1.14f, r * 0.66f)
                addSeg(th0[0], th0[1], th0[2], tr0, th1[0], th1[1], th1[2], tr1, tr1 * 0.26f)
                addSeg(th1[0], th1[1], th1[2], tr1, th2[0], th2[1], th2[2], tr2, tr1 * 0.22f)
                if (hardClaws) {
                    val tc0 = floatArrayOf(th2[0] - pnx * tr2 * 0.14f, th2[1] - pny * tr2 * 0.14f, th2[2] - pnz * tr2 * 0.14f)
                    val tc1 = pt(r * 1.60f, palmRt * 0.92f, r * 0.98f)
                    addSeg(tc0[0], tc0[1], tc0[2], tr2 * 0.84f, tc1[0], tc1[1], tc1[2], max(minRadius * 0.76f, tr2 * 0.25f), tr2 * 0.16f)
                }

                // Articulated fingers with gentle fan separation and natural resting curl cascade toward +N.
                for (fi in 0 until fingerCount) {
                    chainStarts.add(segList.size / 10)
                    val u = if (fingerCount == 1) 0f else 1f - 2f * fi / (fingerCount - 1f)
                    val splay = u * 0.14f
                    val lenArch = 1.04f - 0.18f * (u - 0.12f) * (u - 0.12f)
                    val fLen = r * (1.46f * lenArch)
                    val cascade = 0.84f + 0.32f * (1f - u) * 0.5f
                    val ang1 = 0.30f * cascade
                    val ang2 = 0.76f * cascade
                    val k0 = pt(r * 0.68f + palmRd * 0.76f - abs(u) * r * 0.10f, u * palmRt * 0.86f, r * 0.08f)

                    var d1x = hdx * cos(ang1) + pnx * sin(ang1) + ptx * sin(splay) * 0.65f
                    var d1y = hdy * cos(ang1) + pny * sin(ang1) + pty * sin(splay) * 0.65f
                    var d1z = hdz * cos(ang1) + pnz * sin(ang1) + ptz * sin(splay) * 0.65f
                    val l1 = sqrt(d1x * d1x + d1y * d1y + d1z * d1z).coerceAtLeast(1e-5f)
                    d1x /= l1; d1y /= l1; d1z /= l1
                    val k1x = k0[0] + d1x * fLen * 0.56f
                    val k1y = k0[1] + d1y * fLen * 0.56f
                    val k1z = k0[2] + d1z * fLen * 0.56f

                    var d2x = hdx * cos(ang2) + pnx * sin(ang2) + ptx * sin(splay) * 0.45f
                    var d2y = hdy * cos(ang2) + pny * sin(ang2) + pty * sin(splay) * 0.45f
                    var d2z = hdz * cos(ang2) + pnz * sin(ang2) + ptz * sin(splay) * 0.45f
                    val l2 = sqrt(d2x * d2x + d2y * d2y + d2z * d2z).coerceAtLeast(1e-5f)
                    d2x /= l2; d2y /= l2; d2z /= l2
                    val k2x = k1x + d2x * fLen * 0.44f
                    val k2y = k1y + d2y * fLen * 0.44f
                    val k2z = k1z + d2z * fLen * 0.44f

                    addSeg(k0[0], k0[1], k0[2], fR0, k1x, k1y, k1z, fR1, fR1 * 0.24f)
                    addSeg(k1x, k1y, k1z, fR1, k2x, k2y, k2z, fR2, fR1 * 0.22f)

                    if (hardClaws) {
                        val angC = ang2 + 0.48f
                        var dcx = hdx * cos(angC) + pnx * sin(angC) + ptx * sin(splay) * 0.25f
                        var dcy = hdy * cos(angC) + pny * sin(angC) + pty * sin(splay) * 0.25f
                        var dcz = hdz * cos(angC) + pnz * sin(angC) + ptz * sin(splay) * 0.25f
                        val lc = sqrt(dcx * dcx + dcy * dcy + dcz * dcz).coerceAtLeast(1e-5f)
                        dcx /= lc; dcy /= lc; dcz /= lc
                        val cLen = r * 0.54f
                        val c0x = k2x - pnx * fR2 * 0.14f
                        val c0y = k2y - pny * fR2 * 0.14f
                        val c0z = k2z - pnz * fR2 * 0.14f
                        addSeg(
                            c0x, c0y, c0z, fR2 * 0.84f,
                            c0x + dcx * cLen, c0y + dcy * cLen, c0z + dcz * cLen, max(minRadius * 0.76f, fR2 * 0.25f),
                            fR2 * 0.16f,
                        )
                    }
                }
                chainStarts.add(segList.size / 10)
            }

            val palmPad = max(palmRd, max(palmRt, palmRn)) + palmBlend
            loX = min(loX, palmCx - palmPad); hiX = max(hiX, palmCx + palmPad)
            loY = min(loY, palmCy - palmPad); hiY = max(hiY, palmCy + palmPad)
            loZ = min(loZ, palmCz - palmPad); hiZ = max(hiZ, palmCz + palmPad)

            digitSegs = FloatArray(segList.size) { segList[it] }
            digitChains = IntArray(chainStarts.size) { chainStarts[it] }
        } else {
            handDx = 0f; handDy = 1f; handDz = 0f
            handTx = 1f; handTy = 0f; handTz = 0f
            handNx = 0f; handNy = 0f; handNz = 1f
            palmCx = 0f; palmCy = 0f; palmCz = 0f
            palmRd = 0.05f; palmRt = 0.05f; palmRn = 0.05f
            palmBlend = 0.02f; digitPalmBlend = 0.02f
            digitSegs = FloatArray(0)
            digitChains = IntArray(1)
        }

        span(0, loX, hiX); span(1, loY, hiY); span(2, loZ, hiZ)

        // How far from the palm the fingers can be felt: their ends and thickness, and what their joints add.
        var reach = 0f
        var swelling = 0f
        for (o in digitSegs.indices step 10) {
            for ((end, radius) in listOf(0f to digitSegs[o + 3], 1f to digitSegs[o + 8])) {
                val x = digitSegs[o] + digitSegs[o + 4] * end - palmCx
                val y = digitSegs[o + 1] + digitSegs[o + 5] * end - palmCy
                val z = digitSegs[o + 2] + digitSegs[o + 6] * end - palmCz
                reach = max(reach, sqrt(x * x + y * y + z * z) + radius)
            }
            swelling += digitSegs[o + 9] * 0.25f
        }
        digitReach = reach + swelling
    }

    override fun distance(x: Float, y: Float, z: Float): Float {
        var d = Float.MAX_VALUE
        for (s in 0 until segCount) {
            val px = x - ax[s]; val py = y - ay[s]; val pz = z - az[s]
            val h = ((px * dx[s] + py * dy[s] + pz * dz[s]) * invLen2[s]).coerceIn(0f, 1f)
            val qx = px - dx[s] * h; val qy = py - dy[s] * h; val qz = pz - dz[s] * h
            var r = ar[s] + (br[s] - ar[s]) * h

            // A segment too far to change the blend is not shaped: no swelling or flattening below reaches further.
            if (s > 0) {
                val need = max(d + max(jointK[s], 0f), 0f)
                val far = if (isTrunk) (need / 0.6f + r) * 1.25f else (need / 0.85f + r * 1.15f) * 1.06f
                if (qx * qx + qy * qy + qz * qz > far * far) continue
            }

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
            } else if (isWingArm) {
                // Leading-edge wing arm: fuller rounded front spar (+u), streamlined tapering rear edge (-u), cambered thickness (v).
                val sFrac = (cumLen[s] + h * segLen[s]) / totalLen
                val shoulderFull = 1f + 0.12f * smoothBump(sFrac, 0.0f, 0.18f, 0.42f) - 0.10f * smoothStep(0.55f, 1.0f, sFrac)
                r *= shoulderFull
                scaleU = if (qu >= 0f) 1.10f else 0.88f
                scaleV = (0.74f - 0.12f * sFrac).coerceAtLeast(0.54f)
            } else if (isHydrofoil) {
                // Aquatic hydrofoil flipper/fluke: firm rounded leading arm (+u), wide thin trailing blade (-u).
                val sFrac = (cumLen[s] + h * segLen[s]) / totalLen
                val midBlade = 1f + 0.14f * sin(sFrac * PI.toFloat())
                scaleU = if (qu >= 0f) 0.92f else (1.48f * midBlade)
                val trailT = ((-qu) / max(r * 1.40f, 1e-4f)).coerceIn(0f, 1f)
                val baseThick = 0.62f - 0.16f * sFrac
                scaleV = (baseThick * (1f - 0.62f * trailT)).coerceAtLeast(0.22f)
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
            var toesD = Float.MAX_VALUE
            // No toe or claw reaches three paw radii from the middle of their roots.
            val toeFar = r * 3f + max(d + toeBlend, 0f)
            val tox = x - pcx; val toy = y - toeBaseY; val toz = z - pcz
            val toes = if (tox * tox + toy * toy + toz * toz > toeFar * toeFar) 0 else toeCount
            for (ti in 0 until toes) {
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
                var toeD = sqrt(tqx * tqx + tqy * tqy + tqz * tqz) - (toeR0 + (toeR1 - toeR0) * th)
                if (pawHardClaws) {
                    val cLen = toeR1 * 1.75f
                    val cR0 = toeR1 * 0.72f
                    val cR1 = max(clawMinR, toeR1 * 0.24f)
                    val c0y = toeTipY + toeR1 * 0.12f
                    val c1y = max(soleY + cR1 * 0.60f, toeTipY - toeR1 * 0.36f)
                    val cdx = dfx * cLen; val cdy = c1y - c0y; val cdz = dfz * cLen
                    val cpx = x - eX; val cpy = y - c0y; val cpz = z - eZ
                    val ch = ((cpx * cdx + cpy * cdy + cpz * cdz) / max(cdx * cdx + cdy * cdy + cdz * cdz, 1e-6f)).coerceIn(0f, 1f)
                    val cqx = cpx - cdx * ch; val cqy = cpy - cdy * ch; val cqz = cpz - cdz * ch
                    val clawD = sqrt(cqx * cqx + cqy * cqy + cqz * cqz) - (cR0 + (cR1 - cR0) * ch)
                    toeD = smoothMin(toeD, clawD, toeR1 * 0.16f)
                }
                if (toeD < toesD) toesD = toeD
            }
            if (toes > 0) d = smoothMin(d, toesD, toeBlend)
            // Ground the sole cleanly flat on the earth plane.
            d = smoothMax(d, soleY - y, 0.012f)
        } else if (trimSoleOnly) {
            d = smoothMax(d, soleY - y, 0.010f)
        }

        if (hasHand) {
            val rx = x - palmCx; val ry = y - palmCy; val rz = z - palmCz
            val pd = (rx * handDx + ry * handDy + rz * handDz) / palmRd
            val pt = (rx * handTx + ry * handTy + rz * handTz) / palmRt
            val pn = (rx * handNx + ry * handNy + rz * handNz) / palmRn
            val k = sqrt(pd * pd + pt * pt + pn * pn)
            val gd = pd / palmRd; val gt = pt / palmRt; val gn = pn / palmRn
            val g = sqrt(gd * gd + gt * gt + gn * gn)
            val palmD = if (g < 1e-6f) -palmRn else k * (k - 1f) / g
            d = smoothMin(d, palmD, palmBlend)

            var digitsD = Float.MAX_VALUE
            val digitsFar = digitReach + max(d + digitPalmBlend, 0f)
            val cCount = if (rx * rx + ry * ry + rz * rz > digitsFar * digitsFar) 0 else digitChains.size - 1
            for (c in 0 until cCount) {
                var chainD = Float.MAX_VALUE
                val s0 = digitChains[c]; val s1 = digitChains[c + 1]
                for (si in s0 until s1) {
                    val o = si * 10
                    val tpx = x - digitSegs[o]; val tpy = y - digitSegs[o + 1]; val tpz = z - digitSegs[o + 2]
                    val sdx = digitSegs[o + 4]; val sdy = digitSegs[o + 5]; val sdz = digitSegs[o + 6]
                    val th = ((tpx * sdx + tpy * sdy + tpz * sdz) * digitSegs[o + 7]).coerceIn(0f, 1f)
                    val tqx = tpx - sdx * th; val tqy = tpy - sdy * th; val tqz = tpz - sdz * th
                    val segR = digitSegs[o + 3] + (digitSegs[o + 8] - digitSegs[o + 3]) * th
                    val segD = sqrt(tqx * tqx + tqy * tqy + tqz * tqz) - segR
                    chainD = if (si == s0) segD else smoothMin(chainD, segD, digitSegs[o + 9])
                }
                if (chainD < digitsD) digitsD = chainD
            }
            if (cCount > 0) d = smoothMin(d, digitsD, digitPalmBlend)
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
