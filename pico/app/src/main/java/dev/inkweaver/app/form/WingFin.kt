package dev.inkweaver.app.form

import dev.inkweaver.app.form.DetailBuilder.X
import dev.inkweaver.app.form.DetailBuilder.Y
import dev.inkweaver.app.form.DetailBuilder.cross
import dev.inkweaver.app.form.DetailBuilder.unit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** General wing/fin foil kind derived purely from design signals (`move`, thickness, ground, material, pairs; IW-99c). */
internal enum class FoilKind { NONE, FEATHER_WING, MEMBRANE_WING, RAY_FIN }

/** Pure geometric design signals shared between [OrganicLimb], [DetailBuilder], and [WingFin] (IW-99c). */
class FoilEnv internal constructor(
    val isCreature: Boolean,
    val parts: List<Part>,
    val details: List<Detail>,
    val material: SubjectMaterial,
    val skinPattern: SkinPattern,
    val skinTint: Int,
    val skinAccent: Int,
    val setting: Setting?,
    val ground: Ground,
    val gait: Gait,
    val frontX: Float,
    val frontZ: Float,
    val groundY: Float,
    val effectiveLegCount: Int,
    val coreX: Float,
    val coreY: Float,
    val coreZ: Float,
    val bodyHeight: Float,
    val cranialBalls: List<Ball>,
) {
    val sideX: Float = -frontZ
    val sideZ: Float = frontX

    companion object {
        fun from(design: FormDesign, frontX: Float, frontZ: Float, sculpture: Sculpture?): FoilEnv {
            val fl = sqrt(frontX * frontX + frontZ * frontZ)
            val fx = if (fl > 1e-4f) frontX / fl else -1f
            val fz = if (fl > 1e-4f) frontZ / fl else 0f
            val life = design.effectiveLife()
            val mat = life.effectiveMaterial(design)
            val groundY = sculpture?.mesh?.bounds?.minY ?: 0f
            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
            for (p in design.parts) {
                if (p is Ball && p.cut) continue
                when (p) {
                    is Limb -> {
                        var i = 0
                        while (i + 3 < p.nodes.size) {
                            val r = p.nodes[i + 3]
                            minX = min(minX, p.nodes[i] - r); maxX = max(maxX, p.nodes[i] + r)
                            minY = min(minY, p.nodes[i + 1] - r); maxY = max(maxY, p.nodes[i + 1] + r)
                            minZ = min(minZ, p.nodes[i + 2] - r); maxZ = max(maxZ, p.nodes[i + 2] + r)
                            if (p.mirror) {
                                minZ = min(minZ, -p.nodes[i + 2] - r); maxZ = max(maxZ, -p.nodes[i + 2] + r)
                            }
                            i += 4
                        }
                    }
                    is Ball -> {
                        minX = min(minX, p.center.x - p.radii.x); maxX = max(maxX, p.center.x + p.radii.x)
                        minY = min(minY, p.center.y - p.radii.y); maxY = max(maxY, p.center.y + p.radii.y)
                        minZ = min(minZ, p.center.z - p.radii.z); maxZ = max(maxZ, p.center.z + p.radii.z)
                        if (p.mirror) {
                            minZ = min(minZ, -p.center.z - p.radii.z); maxZ = max(maxZ, -p.center.z + p.radii.z)
                        }
                    }
                    is Box -> {
                        minX = min(minX, p.center.x - p.half.x); maxX = max(maxX, p.center.x + p.half.x)
                        minY = min(minY, p.center.y - p.half.y); maxY = max(maxY, p.center.y + p.half.y)
                        minZ = min(minZ, p.center.z - p.half.z); maxZ = max(maxZ, p.center.z + p.half.z)
                    }
                }
            }
            if (minX > maxX) {
                minX = -0.5f; maxX = 0.5f; minY = 0f; maxY = 1.5f; minZ = -0.5f; maxZ = 0.5f
            }
            val cx = (minX + maxX) * 0.5f
            val cy = (minY + maxY) * 0.5f
            val cz = (minZ + maxZ) * 0.5f
            val bh = (maxY - minY).coerceAtLeast(0.4f)
            val effLegs = design.declaredLegs ?: run {
                var c = 0
                for (p in design.parts) if (p is Limb && (p.move == PartMove.STEP || LegGuard.isLeg(p))) {
                    c += if (p.mirror) 2 else 1
                }
                c
            }
            val eyes = design.details.filterIsInstance<Eye>()
            val cranial = ArrayList<Ball>()
            for (p in design.parts) {
                if (p !is Ball || p.cut) continue
                val avgR = (p.radii.x + p.radii.y + p.radii.z) / 3f
                if (eyes.any { e ->
                    val dx = e.center.x - p.center.x; val dy = e.center.y - p.center.y; val dz = e.center.z - p.center.z
                    sqrt(dx * dx + dy * dy + dz * dz) <= avgR * 1.85f + e.radius * 2f
                }) {
                    cranial += p
                }
            }
            return FoilEnv(
                isCreature = design.kind == DesignKind.CREATURE,
                parts = design.parts,
                details = design.details,
                material = mat,
                skinPattern = design.skin.pattern,
                skinTint = design.skin.tint,
                skinAccent = design.skin.accent,
                setting = design.world.setting,
                ground = design.world.ground,
                gait = design.nature.gait,
                frontX = fx,
                frontZ = fz,
                groundY = groundY,
                effectiveLegCount = effLegs,
                coreX = cx,
                coreY = cy,
                coreZ = cz,
                bodyHeight = bh,
                cranialBalls = cranial,
            )
        }
    }
}

/** Layer assignment for sibling overlapping fans on the same wing or fin (0 = primary/longest, 1+ = coverts). */
internal class FanLayerInfo(
    val kind: FoilKind,
    val layerIndex: Int,
    val groupSize: Int,
    val paired: Boolean,
    val leadingLimb: Limb?,
    val leadingLimbMirrorSign: Float,
)

/**
 * Shared contract and geometry builder for sculpted wings and fins (IW-99c):
 * - Leading-edge arm/spine in front (reusing any drawn leading [Limb], never duplicating it).
 * - Overlapping shingled feather tiers or fluted arched fin rays with scalloped thin translucent membranes.
 * - Thin trailing edges carrying per-vertex translucency hints so light shines through.
 */
internal object WingFin {

    /** Classifies a non-radial [Fan] purely from design signals (no species names). */
    fun classifyFan(fan: Fan, env: FoilEnv, radial: Boolean): FoilKind {
        if (!env.isCreature || radial || fan.tips.size < 2) return FoilKind.NONE
        val span = maxTipDist(fan.root, fan.tips)
        if (span < 0.22f) return FoilKind.NONE
        var minTipY = Float.MAX_VALUE
        for (t in fan.tips) if (t.y < minTipY) minTipY = t.y
        // Ground-contacting fans (feet/skirts) are never wings or fins.
        if (fan.root.y < env.groundY + 0.16f && minTipY < env.groundY + 0.12f &&
            fan.move != PartMove.FLAP && env.setting != Setting.UNDERWATER
        ) {
            return FoilKind.NONE
        }
        val paired = isPairedFan(fan, env)
        // Skip small head crests, ear tufts, and short chest tufts that are neither paired nor flapping.
        if (!paired && fan.move == null) {
            if (span < max(env.bodyHeight * 0.28f, 0.65f) && isNearCranialBall(fan.root, env)) return FoilKind.NONE
            if (span < 0.56f && env.effectiveLegCount > 0) return FoilKind.NONE
        }

        val isAquatic = env.material == SubjectMaterial.WATER ||
            env.setting == Setting.UNDERWATER ||
            env.gait == Gait.SWIM ||
            (env.skinPattern == SkinPattern.SCALES && env.effectiveLegCount == 0 && fan.move != PartMove.FLAP)
        val isHardNonScale = env.material == SubjectMaterial.SHELL && env.skinPattern != SkinPattern.SCALES && fan.move == null
        if (isHardNonScale) return FoilKind.NONE

        val isFeatherSignal = env.skinPattern == SkinPattern.FEATHERS ||
            (fan.move == PartMove.FLAP && env.material == SubjectMaterial.AIR && (fan.web <= 0.001f || env.skinPattern == SkinPattern.FEATHERS)) ||
            (fan.move == PartMove.FLAP && env.material == SubjectMaterial.SOFT && fan.web <= 0.001f && env.setting != Setting.UNDERWATER)

        return when {
            isFeatherSignal && (paired || fan.move == PartMove.FLAP || fan.move == PartMove.WAG || span >= 0.70f) -> FoilKind.FEATHER_WING
            isAquatic && (paired || fan.move != null || span >= 0.45f) -> FoilKind.RAY_FIN
            fan.move == PartMove.FLAP -> FoilKind.MEMBRANE_WING
            paired && fan.web > 0.001f && span >= 0.72f && env.setting != Setting.UNDERWATER -> FoilKind.MEMBRANE_WING
            else -> FoilKind.NONE
        }
    }

    /** Classifies a bare [Limb] (with no attached [Fan]) that acts as a flapping wing or fin. */
    fun classifyBareLimb(limb: Limb, env: FoilEnv): FoilKind {
        if (!env.isCreature || limb.nodes.size < 8) return FoilKind.NONE
        if (limb.move != PartMove.FLAP) return FoilKind.NONE
        if (hasAttachedFan(limb, env.details)) return FoilKind.NONE
        val nCount = limb.nodes.size / 4
        var hiR = 0f; var chainLen = 0f; var minY = Float.MAX_VALUE
        for (i in 0 until nCount) {
            val o = i * 4
            if (limb.nodes[o + 3] > hiR) hiR = limb.nodes[o + 3]
            if (limb.nodes[o + 1] < minY) minY = limb.nodes[o + 1]
            if (i > 0) {
                val dx = limb.nodes[o] - limb.nodes[o - 4]
                val dy = limb.nodes[o + 1] - limb.nodes[o - 3]
                val dz = limb.nodes[o + 2] - limb.nodes[o - 2]
                chainLen += sqrt(dx * dx + dy * dy + dz * dz)
            }
        }
        if (hiR >= 0.28f && !limb.mirror) return FoilKind.NONE
        if (chainLen < max(hiR * 2.4f, 0.45f)) return FoilKind.NONE
        if (minY <= env.groundY + 0.14f && env.setting != Setting.UNDERWATER) return FoilKind.NONE
        return when {
            env.material == SubjectMaterial.WATER || env.setting == Setting.UNDERWATER -> FoilKind.RAY_FIN
            env.skinPattern == SkinPattern.FEATHERS || env.material == SubjectMaterial.AIR || env.material == SubjectMaterial.SOFT -> FoilKind.FEATHER_WING
            else -> FoilKind.MEMBRANE_WING
        }
    }

    /** True when [limb] is a structural leading arm of a wing (sculpted with airfoil cross-section in [OrganicLimb]). */
    fun isWingArmLimb(limb: Limb, details: List<Detail>): Boolean {
        if (limb.nodes.size < 8) return false
        if (limb.move == PartMove.FLAP) return true
        return hasAttachedFan(limb, details)
    }

    /** True when [limb] is an off-ground aquatic hydrofoil flipper or tail fluke (sculpted flat & swept in [OrganicLimb]). */
    fun isHydrofoilFlipper(
        limb: Limb,
        material: SubjectMaterial,
        effectiveLegCount: Int,
        groundFloorY: Float,
        coreX: Float,
        coreZ: Float,
        bodyFwdX: Float,
        bodyFwdZ: Float,
        details: List<Detail>,
    ): Boolean {
        if (material != SubjectMaterial.WATER || effectiveLegCount > 0) return false
        if (limb.nodes.size < 8 || limb.move == PartMove.STEP) return false
        if (hasAttachedFan(limb, details)) return false
        val nCount = limb.nodes.size / 4
        val lo = (nCount - 1) * 4
        val hipR = limb.nodes[3]; val tipR = limb.nodes[lo + 3]
        if (!limb.mirror && hipR >= 0.28f) return false
        var minY = Float.MAX_VALUE; var chainLen = 0f
        for (i in 0 until nCount) {
            val o = i * 4
            if (limb.nodes[o + 1] < minY) minY = limb.nodes[o + 1]
            if (i > 0) {
                val dx = limb.nodes[o] - limb.nodes[o - 4]
                val dy = limb.nodes[o + 1] - limb.nodes[o - 3]
                val dz = limb.nodes[o + 2] - limb.nodes[o - 2]
                chainLen += sqrt(dx * dx + dy * dy + dz * dz)
            }
        }
        if (minY <= groundFloorY + 0.16f || chainLen < max(hipR * 2.2f, 0.35f)) return false
        val sideX = -bodyFwdZ; val sideZ = bodyFwdX
        val endLat = abs((limb.nodes[lo] - coreX) * sideX + (limb.nodes[lo + 2] - coreZ) * sideZ)
        val rootLat = abs((limb.nodes[0] - coreX) * sideX + (limb.nodes[2] - coreZ) * sideZ)
        val lateralSweep = limb.mirror && (endLat - rootLat > 0.28f || endLat > 0.55f)
        val dorsalSweep = !limb.mirror && (limb.nodes[lo + 1] - limb.nodes[1]) > 0.18f && tipR < hipR * 0.72f
        return lateralSweep || dorsalSweep
    }

    /** Groups sibling fans on the same wing/fin so coverts layer cleanly over primaries without duplicating arms. */
    fun planFanLayers(fans: List<Fan>, env: FoilEnv, radialFlags: Map<Fan, Boolean>): Map<Fan, FanLayerInfo> {
        val kinds = HashMap<Fan, FoilKind>()
        for (f in fans) kinds[f] = classifyFan(f, env, radialFlags[f] == true)
        val active = fans.filter { kinds[it] != FoilKind.NONE }
        val avgDir = HashMap<Fan, P3>()
        val spans = HashMap<Fan, Float>()
        for (f in active) {
            var sx = 0f; var sy = 0f; var sz = 0f
            for (t in f.tips) { sx += t.x - f.root.x; sy += t.y - f.root.y; sz += t.z - f.root.z }
            avgDir[f] = unit(P3(sx, sy, sz))
            spans[f] = maxTipDist(f.root, f.tips)
        }
        val visited = HashSet<Fan>()
        val result = HashMap<Fan, FanLayerInfo>()
        for (f in active) {
            if (f in visited) continue
            val group = ArrayList<Fan>()
            group += f
            visited += f
            val dirF = avgDir[f]!!
            for (other in active) {
                if (other in visited || other.mirror != f.mirror || kinds[other] != kinds[f]) continue
                val dRoot = dist(f.root, other.root)
                val dirO = avgDir[other]!!
                val dot = dirF.x * dirO.x + dirF.y * dirO.y + dirF.z * dirO.z
                if (dRoot <= 0.36f && dot >= 0.50f) {
                    group += other
                    visited += other
                }
            }
            group.sortByDescending { spans[it] ?: 0f }
            val primary = group.first()
            val (leadLimb, leadSign) = findLeadingLimb(primary, env)
            val paired = isPairedFan(primary, env)
            group.forEachIndexed { idx, member ->
                result[member] = FanLayerInfo(
                    kind = kinds[member]!!,
                    layerIndex = idx,
                    groupSize = group.size,
                    paired = paired,
                    leadingLimb = leadLimb,
                    leadingLimbMirrorSign = leadSign,
                )
            }
        }
        return result
    }

    /** Upper bound on triangles for a sculpted wing/fin [Fan] so [DetailBuilder.fit] stays accurate within budget. */
    fun cost(fan: Fan, info: FanLayerInfo, bladeSteps: Int): Int {
        val copies = if (fan.mirror) 2 else 1
        val steps = if (info.layerIndex > 0) max(3, min(5, bladeSteps - 6)) else max(4, min(6, bladeSteps - 5))
        val m = fan.tips.size
        val base = when (info.kind) {
            FoilKind.FEATHER_WING -> {
                val count = clampFeatherCount(m, info)
                val featherTris = count * (8 * steps + 16)
                val armTris = if (info.layerIndex == 0 && info.leadingLimb == null) 84 else 0
                val covertTris = if (info.layerIndex == 0 && info.groupSize == 1) max(4, count - 2) * 40 else 0
                featherTris + armTris + covertTris
            }
            FoilKind.RAY_FIN -> {
                val count = clampRayCount(m, info)
                val rayTris = count * (8 * max(4, steps - 1))
                val webTris = max(1, count - 1) * (4 * 4 * 4 + 8)
                val armTris = if (info.layerIndex == 0 && info.leadingLimb == null) 88 else 0
                rayTris + webTris + armTris
            }
            FoilKind.MEMBRANE_WING -> {
                val count = max(3, min(8, m))
                val rayTris = count * (8 * max(4, steps - 1))
                val webTris = max(1, count - 1) * (5 * 4 * 4 + 10)
                val armTris = if (info.layerIndex == 0 && info.leadingLimb == null) 84 else 0
                rayTris + webTris + armTris
            }
            FoilKind.NONE -> m * (8 * bladeSteps - 4)
        }
        return copies * base
    }

    /** Emits sculpted wing/fin geometry for one [Fan] into opaque structural/vane and translucent edge/web buffers. */
    fun emitFanFoil(
        opaqueOut: MeshBuffer,
        translucentOut: MeshBuffer,
        fan: Fan,
        info: FanLayerInfo,
        env: FoilEnv,
        bladeSteps: Int,
    ) {
        when (info.kind) {
            FoilKind.FEATHER_WING -> emitFeatherWing(opaqueOut, translucentOut, fan, info, env, bladeSteps)
            FoilKind.RAY_FIN -> emitRayFin(opaqueOut, translucentOut, fan, info, env, bladeSteps)
            FoilKind.MEMBRANE_WING -> emitMembraneWing(opaqueOut, translucentOut, fan, info, env, bladeSteps)
            FoilKind.NONE -> Unit
        }
    }

    /** Emits synthesized trailing feathers or rayed membrane along any bare [PartMove.FLAP] [Limb] with no attached [Fan]. */
    fun emitBareLimbFoil(
        opaqueOut: MeshBuffer,
        translucentOut: MeshBuffer,
        limb: Limb,
        kind: FoilKind,
        env: FoilEnv,
        bladeSteps: Int,
    ) {
        val nCount = limb.nodes.size / 4
        if (nCount < 2) return
        val root = P3(limb.nodes[0], limb.nodes[1], limb.nodes[2])
        val tip = P3(limb.nodes[(nCount - 1) * 4], limb.nodes[(nCount - 1) * 4 + 1], limb.nodes[(nCount - 1) * 4 + 2])
        val spanVec = P3(tip.x - root.x, tip.y - root.y, tip.z - root.z)
        val spanLen = sqrt(spanVec.x * spanVec.x + spanVec.y * spanVec.y + spanVec.z * spanVec.z).coerceAtLeast(0.2f)
        val spanDir = P3(spanVec.x / spanLen, spanVec.y / spanLen, spanVec.z / spanLen)

        // Trailing sweep direction: opposite body forward, orthogonalized against wing span.
        var trX = -env.frontX; var trY = -0.14f; var trZ = -env.frontZ
        val dotS = trX * spanDir.x + trY * spanDir.y + trZ * spanDir.z
        trX -= spanDir.x * dotS; trY -= spanDir.y * dotS; trZ -= spanDir.z * dotS
        val trLen = sqrt(trX * trX + trY * trY + trZ * trZ)
        val trailDir = if (trLen > 1e-3f) P3(trX / trLen, trY / trLen, trZ / trLen) else P3(-env.frontX, 0f, -env.frontZ)

        val tipCount = 6
        val tips = ArrayList<P3>(tipCount)
        val chordMax = (spanLen * 0.56f).coerceIn(0.32f, 1.35f)
        for (i in 0 until tipCount) {
            val t = i.toFloat() / (tipCount - 1) // 0 = outermost primary, 1 = innermost secondary
            val armU = (0.98f - t * 0.72f).coerceIn(0.12f, 1f)
            val ap = sampleLimbPoint(limb, armU, 1f)
            val chord = chordMax * (0.48f + 0.52f * sin((0.18f + 0.76f * t) * PI).toFloat())
            val sweepOut = (1f - t) * chord * 0.42f
            tips += P3(
                ap.x + trailDir.x * chord + spanDir.x * sweepOut,
                ap.y + trailDir.y * chord + spanDir.y * sweepOut,
                ap.z + trailDir.z * chord + spanDir.z * sweepOut,
            )
        }
        val color = limb.color ?: mixColor(env.skinTint, env.skinAccent, 0.32f)
        val synthFan = Fan(
            root = root,
            tips = tips,
            width = (chordMax * 0.28f).coerceIn(0.14f, 0.30f),
            color = color,
            mirror = limb.mirror,
            move = limb.move,
            web = if (kind == FoilKind.MEMBRANE_WING) 0.85f else 0f,
        )
        val info = FanLayerInfo(
            kind = kind,
            layerIndex = 0,
            groupSize = 1,
            paired = true,
            leadingLimb = limb,
            leadingLimbMirrorSign = 1f,
        )
        opaqueOut.color(color)
        translucentOut.color(color)
        emitFanFoil(opaqueOut, translucentOut, synthFan, info, env, bladeSteps)
    }

    // --- Feathered Wing Builder ---

    private fun emitFeatherWing(
        opaqueOut: MeshBuffer,
        translucentOut: MeshBuffer,
        fan: Fan,
        info: FanLayerInfo,
        env: FoilEnv,
        bladeSteps: Int,
    ) {
        val orderedRaw = orderTipsFrontToBack(fan.root, fan.tips, env, info.leadingLimb, info.leadingLimbMirrorSign)
        val isTail = isBilateralTail(fan.root, orderedRaw, info.paired, env)
        val count = clampFeatherCount(orderedRaw.size, info)
        val tips = resampleTips(orderedRaw, count)
        val steps = if (info.layerIndex > 0) max(3, min(5, bladeSteps - 6)) else max(4, min(6, bladeSteps - 5))
        val span = maxTipDist(fan.root, tips).coerceAtLeast(0.15f)
        val sheetN = foilNormal(fan.root, tips, env)

        // Leading arm curve (either existing Limb or anatomical synthesized arm along the leading edge).
        val armCurve: (Float) -> P3 = if (info.leadingLimb != null && !isTail) {
            { u -> sampleLimbPoint(info.leadingLimb, u, info.leadingLimbMirrorSign) }
        } else {
            val leadTip = tips.first()
            val dLead = P3(leadTip.x - fan.root.x, leadTip.y - fan.root.y, leadTip.z - fan.root.z)
            val lLen = sqrt(dLead.x * dLead.x + dLead.y * dLead.y + dLead.z * dLead.z).coerceAtLeast(0.1f)
            // Elbow bends subtly forward along body front and upward into dorsal camber.
            val elbowBow = lLen * 0.085f
            val fwdU = unit(P3(env.frontX, 0.25f, env.frontZ))
            val wristPt = P3(
                fan.root.x + dLead.x * 0.48f + fwdU.x * elbowBow + sheetN.x * (lLen * 0.03f),
                fan.root.y + dLead.y * 0.48f + fwdU.y * elbowBow + sheetN.y * (lLen * 0.03f),
                fan.root.z + dLead.z * 0.48f + fwdU.z * elbowBow + sheetN.z * (lLen * 0.03f),
            )
            val outerPt = P3(
                fan.root.x + dLead.x * 0.80f,
                fan.root.y + dLead.y * 0.80f,
                fan.root.z + dLead.z * 0.80f,
            )
            val curve: (Float) -> P3 = { u -> quadBezier(fan.root, wristPt, outerPt, u) }
            curve
        }
        val armSpan = dist(armCurve(0f), armCurve(1f)).coerceAtLeast(0.12f)
        val reachScale = (span / armSpan).coerceIn(0.28f, 1.0f)

        // Synthesize solid leading arm in front only when the design did not already draw a leading Limb.
        if (info.layerIndex == 0 && info.leadingLimb == null && !isTail) {
            val armColor = mixColor(fan.color, env.skinTint, 0.48f)
            val baseR = (fan.width * 0.42f).coerceIn(0.042f, 0.125f)
            val tipR = (baseR * 0.24f).coerceAtLeast(0.014f)
            emitLeadingArm(opaqueOut, armCurve, sheetN, baseR, tipR, armColor, steps = 7)
        }

        // Layer depth offset so shorter covert fans sit crisply ABOVE longer primaries without z-fighting.
        val layerLift = info.layerIndex * (0.018f + fan.width * 0.045f)
        val shingleStep = 0.0055f + fan.width * 0.012f
        val armBlend = if (info.leadingLimb != null) 0.78f else 0.72f
        fun rootAlongArm(u: Float): P3 {
            val ap = armCurve(u)
            return P3(
                fan.root.x + (ap.x - fan.root.x) * armBlend,
                fan.root.y + (ap.y - fan.root.y) * armBlend,
                fan.root.z + (ap.z - fan.root.z) * armBlend,
            )
        }

        for (i in 0 until count) {
            val t = if (count <= 1) 0f else i.toFloat() / (count - 1)
            val tipPt = tips[i]
            val tipDist = dist(fan.root, tipPt)
            if (tipDist < 0.04f) continue
            // Root feathers along the leading arm behind their tips (never past or squashing shorter coverts).
            val featherRoot = if (!isTail) {
                val baseArmU = (0.76f * (1f - t).pow(0.80f) + 0.05f).coerceIn(0.04f, 0.86f)
                var armU = (baseArmU * reachScale).coerceIn(0.04f, 0.86f)
                val tipDir = unit(P3(tipPt.x - fan.root.x, tipPt.y - fan.root.y, tipPt.z - fan.root.z))
                val minBladeLen = min(tipDist * 0.82f, max(fan.width * 2.55f, tipDist * 0.48f))
                var cand = rootAlongArm(armU)
                var iter = 0
                while (iter < 8 && armU > 0.04f) {
                    val dTip = dist(cand, tipPt)
                    val fwdAlign = (tipPt.x - cand.x) * tipDir.x + (tipPt.y - cand.y) * tipDir.y + (tipPt.z - cand.z) * tipDir.z
                    if (dTip >= minBladeLen && fwdAlign >= minBladeLen * 0.55f) break
                    armU = (armU * 0.68f).coerceAtLeast(0.04f)
                    cand = rootAlongArm(armU)
                    iter++
                }
                val finalD = dist(cand, tipPt)
                val finalAlign = (tipPt.x - cand.x) * tipDir.x + (tipPt.y - cand.y) * tipDir.y + (tipPt.z - cand.z) * tipDir.z
                if (finalD < minBladeLen * 0.85f || finalAlign < minBladeLen * 0.45f) fan.root else cand
            } else {
                fan.root
            }
            val fLen = dist(featherRoot, tipPt)
            if (fLen < 0.04f) continue
            // Ensure adjacent feathers overlap cleanly into a rich shingled fan while keeping slender feather proportions.
            val neighborDist = if (count > 1) {
                val ni = if (i < count - 1) i + 1 else i - 1
                dist(tips[i], tips[ni])
            } else fan.width
            val maxW = min(fan.width * 1.48f, max(0.065f, fLen * 0.34f))
            val featherW = max(fan.width * (0.70f + 0.24f * (1f - t * 0.28f)), neighborDist * 1.08f).coerceIn(0.065f, maxW)
            val depthOff = layerLift + (count - 1 - i) * shingleStep
            val rollRad = if (isTail) (if (i % 2 == 0) 0.14f else -0.14f) else 0.18f
            val fColor = if (info.layerIndex > 0) mixColor(fan.color, env.skinTint, 0.20f * min(info.layerIndex, 2)) else fan.color
            emitSingleFeather(
                opaqueOut = opaqueOut,
                translucentOut = if (info.layerIndex == 0) translucentOut else null,
                root = featherRoot,
                tip = tipPt,
                sheetN = sheetN,
                width = featherW,
                depthOffset = depthOff,
                shingleRoll = rollRad,
                archGain = if (isTail) 0.08f else 0.10f,
                baseColor = fColor,
                steps = steps,
            )
        }

        // Add one shorter upper covert tier over primary roots ONLY when the design supplied a single fan layer.
        if (info.layerIndex == 0 && info.groupSize == 1 && !isTail) {
            val covCount = max(4, count - 1)
            val covColor = mixColor(fan.color, env.skinTint, 0.38f)
            val covLift = 0.022f + fan.width * 0.055f
            for (i in 0 until covCount) {
                val t = if (covCount <= 1) 0f else i.toFloat() / (covCount - 1)
                val armU = (0.64f * (1f - t).pow(0.85f) + 0.05f).coerceIn(0.04f, 0.72f)
                val cRoot = rootAlongArm(armU)
                val tipIdx = (t * (count - 1)).toInt().coerceIn(0, count - 1)
                val pTip = tips[tipIdx]
                val cLenFrac = 0.46f + 0.12f * sin(t * PI).toFloat()
                val cTip = P3(
                    cRoot.x + (pTip.x - cRoot.x) * cLenFrac,
                    cRoot.y + (pTip.y - cRoot.y) * cLenFrac,
                    cRoot.z + (pTip.z - cRoot.z) * cLenFrac,
                )
                val cLen = dist(cRoot, cTip)
                if (cLen < 0.05f) continue
                val covMaxW = min(span * 0.26f, max(0.055f, cLen * 0.34f))
                val covW = (fan.width * 0.80f).coerceIn(0.055f, covMaxW)
                emitSingleFeather(
                    opaqueOut = opaqueOut,
                    translucentOut = null,
                    root = cRoot,
                    tip = cTip,
                    sheetN = sheetN,
                    width = covW,
                    depthOffset = covLift + (covCount - 1 - i) * (shingleStep * 0.8f),
                    shingleRoll = 0.15f,
                    archGain = 0.09f,
                    baseColor = covColor,
                    steps = 4,
                )
            }
        }
    }

    /** Emits one sculpted asymmetric cambered feather (central rachis + shingled vanes + optional thin backlit edge). */
    private fun emitSingleFeather(
        opaqueOut: MeshBuffer,
        translucentOut: MeshBuffer?,
        root: P3,
        tip: P3,
        sheetN: P3,
        width: Float,
        depthOffset: Float,
        shingleRoll: Float,
        archGain: Float,
        baseColor: Int,
        steps: Int,
    ) {
        val d = P3(tip.x - root.x, tip.y - root.y, tip.z - root.z)
        val len = sqrt(d.x * d.x + d.y * d.y + d.z * d.z)
        if (len < 0.02f) return
        val dir = P3(d.x / len, d.y / len, d.z / len)
        // Orthonormal vane frame rolled slightly around dir for crisp overlapping roof-tile shingling.
        var n0 = P3(
            sheetN.x - dir.x * (sheetN.x * dir.x + sheetN.y * dir.y + sheetN.z * dir.z),
            sheetN.y - dir.y * (sheetN.x * dir.x + sheetN.y * dir.y + sheetN.z * dir.z),
            sheetN.z - dir.z * (sheetN.x * dir.x + sheetN.y * dir.y + sheetN.z * dir.z),
        )
        val nLen = sqrt(n0.x * n0.x + n0.y * n0.y + n0.z * n0.z)
        n0 = if (nLen > 1e-4f) P3(n0.x / nLen, n0.y / nLen, n0.z / nLen) else unit(cross(dir, if (abs(dir.y) < 0.9f) Y else X))
        val v0 = unit(cross(n0, dir))
        val cr = cos(shingleRoll); val sr = sin(shingleRoll)
        val vane = P3(v0.x * cr + n0.x * sr, v0.y * cr + n0.y * sr, v0.z * cr + n0.z * sr)
        val norm = P3(n0.x * cr - v0.x * sr, n0.y * cr - v0.y * sr, n0.z * cr - v0.z * sr)

        val ox = root.x + n0.x * depthOffset
        val oy = root.y + n0.y * depthOffset
        val oz = root.z + n0.z * depthOffset

        val r0 = (baseColor shr 16 and 255) / 255f
        val g0 = (baseColor shr 8 and 255) / 255f
        val b0 = (baseColor and 255) / 255f
        // Warm luminous backlit tint for thin outer margins and tips (preserves hue saturation).
        val edgeR = min(1f, r0 * 1.18f + 0.05f)
        val edgeG = min(1f, g0 * 1.16f + 0.04f)
        val edgeB = min(1f, b0 * 1.12f + 0.03f)

        val first = opaqueOut.vertexCount
        val ringPts = Array(steps + 1) { FloatArray(6) } // store (center, trailEdge) for translucent fringe
        for (k in 0..steps) {
            val u = k.toFloat() / steps
            // Graceful tapered feather vane profile: tucked quill -> broad overlapping mid-vane -> crisp slender tip.
            val envW = (sin(min(1f, u * 0.94f + 0.055f) * PI).toFloat().coerceAtLeast(0.002f)).pow(0.62f)
            val leadW = width * 0.36f * envW
            val trailW = width * 0.64f * envW
            val arch = sin(u * PI).toFloat() * len * archGain
            val cx = ox + d.x * u + norm.x * arch
            val cy = oy + d.y * u + norm.y * arch
            val cz = oz + d.z * u + norm.z * arch
            // Central shaft (rachis) tapers cleanly from firm quill to paper-thin tip.
            val shaftTop = (width * 0.105f * (1f - u * 0.78f)).coerceAtLeast(0.0025f)
            val shaftBot = (shaftTop * 0.42f).coerceAtLeast(0.0015f)
            val droopEdge = width * 0.025f * envW

            // Subtle root-to-tip luminous gradient: shadowed root, crisp shaft, sunlit thin trailing edge.
            val rootShade = 0.84f + 0.16f * min(1f, u * 2.5f)
            val tipLift = smoothStep(0.55f, 1.0f, u)
            val lr = r0 * rootShade + (edgeR - r0 * rootShade) * (tipLift * 0.35f)
            val lg = g0 * rootShade + (edgeG - g0 * rootShade) * (tipLift * 0.35f)
            val lb = b0 * rootShade + (edgeB - b0 * rootShade) * (tipLift * 0.35f)

            // 4-point cambered feather cross-section: [0]=leadEdge, [1]=topRachis, [2]=trailEdge, [3]=botRachis
            // Ring order around +dir so outward normals point cleanly out (positive signed volume!).
            opaqueOut.thin(0f)
            opaqueOut.color(lr, lg, lb)
            opaqueOut.vertex(
                cx + vane.x * leadW - norm.x * droopEdge,
                cy + vane.y * leadW - norm.y * droopEdge,
                cz + vane.z * leadW - norm.z * droopEdge,
            )
            // Slightly deeper shaft pigment along central rachis so individual feathers read crisply at 0.7 m.
            opaqueOut.color(r0 * rootShade * 0.88f, g0 * rootShade * 0.88f, b0 * rootShade * 0.88f)
            opaqueOut.vertex(cx + norm.x * shaftTop, cy + norm.y * shaftTop, cz + norm.z * shaftTop)
            // Sun-catching thin trailing barb margin.
            val trMix = 0.25f + 0.45f * tipLift
            opaqueOut.color(
                r0 * rootShade + (edgeR - r0 * rootShade) * trMix,
                g0 * rootShade + (edgeG - g0 * rootShade) * trMix,
                b0 * rootShade + (edgeB - b0 * rootShade) * trMix,
            )
            val tx = cx - vane.x * trailW - norm.x * droopEdge
            val ty = cy - vane.y * trailW - norm.y * droopEdge
            val tz = cz - vane.z * trailW - norm.z * droopEdge
            opaqueOut.vertex(tx, ty, tz)
            opaqueOut.color(r0 * rootShade * 0.92f, g0 * rootShade * 0.92f, b0 * rootShade * 0.92f)
            opaqueOut.vertex(cx - norm.x * shaftBot, cy - norm.y * shaftBot, cz - norm.z * shaftBot)

            ringPts[k][0] = cx; ringPts[k][1] = cy; ringPts[k][2] = cz
            ringPts[k][3] = tx; ringPts[k][4] = ty; ringPts[k][5] = tz
        }
        // Stitch 4-sided closed rings (CCW seen from outside: cross(dRing, dAlong) points outward).
        // Let's verify winding: vane x dir = -norm, so going lead(+vane)->top(+norm)->trail(-vane)->bot(-norm)
        // is CCW when looking from tip back to root (+dir toward viewer), which means (a, b, aNext) faces OUTWARD!
        for (k in 0 until steps) {
            val a = first + k * 4
            val b = a + 4
            for (s in 0 until 4) {
                val s1 = (s + 1) and 3
                opaqueOut.triangle(a + s, a + s1, b + s)
                opaqueOut.triangle(a + s1, b + s1, b + s)
            }
        }
        // Close root cap and tip cap cleanly so signed volume is strictly positive.
        val rootC = first
        opaqueOut.triangle(rootC, rootC + 3, rootC + 1)
        opaqueOut.triangle(rootC + 1, rootC + 3, rootC + 2)
        val tipC = first + steps * 4
        opaqueOut.triangle(tipC, tipC + 1, tipC + 3)
        opaqueOut.triangle(tipC + 1, tipC + 2, tipC + 3)

        // Emit thin translucent backlit barb fringe along the distal trailing edge & outer tip of primary feathers.
        if (translucentOut != null && steps >= 4) {
            val fringeStart = max(1, steps / 2)
            val extW = width * 0.14f
            val tipExt = len * 0.085f
            val fStart = translucentOut.vertexCount
            val fCount = steps - fringeStart + 1
            for (j in 0 until fCount) {
                val k = fringeStart + j
                val jf = j.toFloat() / max(1, fCount - 1)
                val fade = sin(jf * PI).toFloat()
                val tipBlend = smoothStep(0.35f, 1.0f, jf)
                val inX = ringPts[k][3]; val inY = ringPts[k][4]; val inZ = ringPts[k][5]
                val outX = inX - vane.x * (extW * fade) + dir.x * (tipExt * tipBlend)
                val outY = inY - vane.y * (extW * fade) + dir.y * (tipExt * tipBlend)
                val outZ = inZ - vane.z * (extW * fade) + dir.z * (tipExt * tipBlend)
                val halfT = 0.0014f
                // Top & bottom double-sided gossamer fringe with rising thinness toward outer edge.
                translucentOut.color(r0, g0, b0)
                translucentOut.thin(0.32f)
                translucentOut.vertex(inX + norm.x * halfT, inY + norm.y * halfT, inZ + norm.z * halfT)
                translucentOut.color(edgeR, edgeG, edgeB)
                translucentOut.thin(0.94f)
                translucentOut.vertex(outX + norm.x * (halfT * 0.4f), outY + norm.y * (halfT * 0.4f), outZ + norm.z * (halfT * 0.4f))

                translucentOut.color(r0, g0, b0)
                translucentOut.thin(0.32f)
                translucentOut.vertex(inX - norm.x * halfT, inY - norm.y * halfT, inZ - norm.z * halfT)
                translucentOut.color(edgeR, edgeG, edgeB)
                translucentOut.thin(0.94f)
                translucentOut.vertex(outX - norm.x * (halfT * 0.4f), outY - norm.y * (halfT * 0.4f), outZ - norm.z * (halfT * 0.4f))
            }
            for (j in 0 until fCount - 1) {
                val a = fStart + j * 4
                val b = a + 4
                // Top sheet (+norm)
                translucentOut.triangle(a, b, a + 1)
                translucentOut.triangle(a + 1, b, b + 1)
                // Bottom sheet (-norm)
                translucentOut.triangle(a + 2, a + 3, b + 2)
                translucentOut.triangle(a + 3, b + 3, b + 2)
            }
            translucentOut.thin(0f)
        }
    }

    // --- Rayed Fin Builder ---

    private fun emitRayFin(
        opaqueOut: MeshBuffer,
        translucentOut: MeshBuffer,
        fan: Fan,
        info: FanLayerInfo,
        env: FoilEnv,
        bladeSteps: Int,
    ) {
        val orderedRaw = orderTipsFrontToBack(fan.root, fan.tips, env, info.leadingLimb, info.leadingLimbMirrorSign)
        val isTail = isBilateralTail(fan.root, orderedRaw, info.paired, env)
        val count = clampRayCount(orderedRaw.size, info)
        val tips = resampleTips(orderedRaw, count)
        val steps = max(4, min(6, bladeSteps - 5))
        val sheetN = foilNormal(fan.root, tips, env)

        // Subtle layer offset for secondary overlapping fin fans (e.g., inner silk-fin layer).
        val layerOff = info.layerIndex * (0.010f + fan.width * 0.025f)
        val rayPaths = Array(count) { i ->
            val tipPt = tips[i]
            val stagger = layerOff + (if (i % 2 == 0) 0.0045f else -0.0045f)
            buildArchedRayPath(fan.root, tipPt, sheetN, stagger, archFrac = 0.095f, steps = steps)
        }

        // Leading bony spine/arm along the front margin (and both upper/lower margins on a forked caudal fin).
        if (info.layerIndex == 0 && info.leadingLimb == null) {
            val spineColor = mixColor(fan.color, env.skinTint, 0.36f)
            val baseR = (fan.width * 0.16f).coerceIn(0.016f, 0.048f)
            val tipR = (baseR * 0.24f).coerceAtLeast(0.005f)
            emitRayTube(opaqueOut, rayPaths.first(), sheetN, baseR, tipR, spineColor)
            if (isTail && count >= 3) {
                emitRayTube(opaqueOut, rayPaths.last(), sheetN, baseR * 0.92f, tipR, spineColor)
            }
        }

        // Delicate fluted fin rays fanning from root to tip.
        val rayBaseR = (fan.width * 0.095f).coerceIn(0.010f, 0.028f)
        val rayTipR = (rayBaseR * 0.24f).coerceAtLeast(0.0035f)
        val rayColor = mixColor(fan.color, env.skinAccent, 0.25f)
        for (i in 0 until count) {
            if (info.layerIndex == 0 && info.leadingLimb == null && (i == 0 || (isTail && i == count - 1))) continue
            emitRayTube(opaqueOut, rayPaths[i], sheetN, rayBaseR, rayTipR, rayColor)
        }

        // Thin scalloped translucent fin membrane stretched between adjacent rays (light shines through trailing edge!).
        val webRings = 4
        val webCols = 3
        val sag = if (isTail) 0.11f else 0.14f
        emitTranslucentWebBetweenRays(
            out = translucentOut,
            root = fan.root,
            rayPaths = rayPaths,
            sheetN = sheetN,
            baseColor = fan.color,
            accentColor = env.skinAccent,
            sagFactor = sag,
            rootThick = (rayBaseR * 0.55f).coerceIn(0.004f, 0.011f),
            edgeThick = 0.0012f,
            rootThin = 0.24f,
            edgeThin = 0.96f,
            rings = webRings,
            cols = webCols,
        )
    }

    // --- Membrane Wing Builder ---

    private fun emitMembraneWing(
        opaqueOut: MeshBuffer,
        translucentOut: MeshBuffer,
        fan: Fan,
        info: FanLayerInfo,
        env: FoilEnv,
        bladeSteps: Int,
    ) {
        val orderedRaw = orderTipsFrontToBack(fan.root, fan.tips, env, info.leadingLimb, info.leadingLimbMirrorSign)
        val count = max(3, min(8, orderedRaw.size))
        val tips = resampleTips(orderedRaw, count)
        val steps = max(4, min(6, bladeSteps - 5))
        val sheetN = foilNormal(fan.root, tips, env)

        // Anatomical leading-edge arm in front (elbow bend out to wrist).
        val leadTip = tips.first()
        val dLead = P3(leadTip.x - fan.root.x, leadTip.y - fan.root.y, leadTip.z - fan.root.z)
        val lLen = sqrt(dLead.x * dLead.x + dLead.y * dLead.y + dLead.z * dLead.z).coerceAtLeast(0.1f)
        val fwdU = unit(P3(env.frontX, 0.30f, env.frontZ))
        val wristPt = P3(
            fan.root.x + dLead.x * 0.52f + fwdU.x * (lLen * 0.09f) + sheetN.x * (lLen * 0.03f),
            fan.root.y + dLead.y * 0.52f + fwdU.y * (lLen * 0.09f) + sheetN.y * (lLen * 0.03f),
            fan.root.z + dLead.z * 0.52f + fwdU.z * (lLen * 0.09f) + sheetN.z * (lLen * 0.03f),
        )
        val armCurve: (Float) -> P3 = if (info.leadingLimb != null) {
            { u -> sampleLimbPoint(info.leadingLimb, u, info.leadingLimbMirrorSign) }
        } else {
            { u -> quadBezier(fan.root, wristPt, leadTip, u) }
        }
        if (info.layerIndex == 0 && info.leadingLimb == null) {
            val armColor = mixColor(fan.color, env.skinTint, 0.50f)
            val baseR = (fan.width * 0.34f).coerceIn(0.038f, 0.105f)
            emitLeadingArm(opaqueOut, armCurve, sheetN, baseR, (baseR * 0.24f).coerceAtLeast(0.012f), armColor, steps = 7)
        }

        // Finger-rays radiating smoothly from the wrist/forearm out to every trailing tip (anchored close to root so membrane fills shoulder cleanly).
        val rayPaths = Array(count) { i ->
            if (i == 0) {
                Array(steps + 1) { k -> armCurve(k.toFloat() / steps) }
            } else {
                val t = i.toFloat() / (count - 1)
                val armU = (0.34f * (1f - t * 0.82f)).coerceIn(0.04f, 0.38f)
                val startPt = armCurve(armU)
                val stagger = (if (i % 2 == 0) 0.005f else -0.003f)
                buildArchedRayPath(startPt, tips[i], sheetN, stagger, archFrac = 0.10f, steps = steps)
            }
        }
        val ribBaseR = (fan.width * 0.13f).coerceIn(0.016f, 0.038f)
        val ribTipR = (ribBaseR * 0.24f).coerceAtLeast(0.005f)
        val ribColor = mixColor(fan.color, env.skinTint, 0.38f)
        for (i in 1 until count) {
            emitRayTube(opaqueOut, rayPaths[i], sheetN, ribBaseR, ribTipR, ribColor)
        }

        val sag = (0.11f + (1f - fan.web.coerceIn(0f, 1f)) * 0.14f).coerceIn(0.10f, 0.24f)
        emitTranslucentWebBetweenRays(
            out = translucentOut,
            root = fan.root,
            rayPaths = rayPaths,
            sheetN = sheetN,
            baseColor = fan.color,
            accentColor = env.skinAccent,
            sagFactor = sag,
            rootThick = (ribBaseR * 0.55f).coerceIn(0.005f, 0.012f),
            edgeThick = 0.0016f,
            rootThin = 0.05f,
            edgeThin = 0.78f,
            rings = 5,
            cols = 4,
        )
    }

    // --- Shared Low-Level Geometry Primitives ---

    /** Emits a smooth oval airfoil leading-edge arm/spar along [curve] (strictly closed, positive signed volume). */
    private fun emitLeadingArm(
        out: MeshBuffer,
        curve: (Float) -> P3,
        sheetN: P3,
        baseR: Float,
        tipR: Float,
        color: Int,
        steps: Int,
    ) {
        val sides = 6
        val pts = Array(steps + 1) { k -> curve(k.toFloat() / steps) }
        val r0 = (color shr 16 and 255) / 255f
        val g0 = (color shr 8 and 255) / 255f
        val b0 = (color and 255) / 255f
        val first = out.vertexCount
        out.thin(0f)
        for (k in 0..steps) {
            val u = k.toFloat() / steps
            val pPrev = pts[max(0, k - 1)]
            val pNext = pts[min(steps, k + 1)]
            val dir = unit(P3(pNext.x - pPrev.x, pNext.y - pPrev.y, pNext.z - pPrev.z))
            var n = P3(
                sheetN.x - dir.x * (sheetN.x * dir.x + sheetN.y * dir.y + sheetN.z * dir.z),
                sheetN.y - dir.y * (sheetN.x * dir.x + sheetN.y * dir.y + sheetN.z * dir.z),
                sheetN.z - dir.z * (sheetN.x * dir.x + sheetN.y * dir.y + sheetN.z * dir.z),
            )
            val nl = sqrt(n.x * n.x + n.y * n.y + n.z * n.z)
            n = if (nl > 1e-4f) P3(n.x / nl, n.y / nl, n.z / nl) else unit(cross(dir, if (abs(dir.y) < 0.9f) Y else X))
            val b = unit(cross(n, dir))
            // Subtle muscular shoulder & elbow fullness along the arm.
            val shoulder = 0.14f * sin(min(1f, u * 2.2f) * PI).toFloat() * (1f - u)
            val elbow = 0.08f * sin(((u - 0.35f) / 0.30f).coerceIn(0f, 1f) * PI).toFloat()
            val rad = (baseR * (1f - u) + tipR * u) * (1f + shoulder + elbow)
            val rChord = rad * 1.15f
            val rThick = rad * 0.78f
            val shade = 0.88f + 0.14f * u
            out.color(r0 * shade, g0 * shade, b0 * shade)
            val c = pts[k]
            for (s in 0 until sides) {
                val ang = (2.0 * PI * s / sides).toFloat()
                val ca = cos(ang); val sa = sin(ang)
                out.vertex(
                    c.x + b.x * (ca * rChord) + n.x * (sa * rThick),
                    c.y + b.y * (ca * rChord) + n.y * (sa * rThick),
                    c.z + b.z * (ca * rChord) + n.z * (sa * rThick),
                )
            }
        }
        for (k in 0 until steps) {
            val a = first + k * sides
            val b = a + sides
            for (s in 0 until sides) {
                val s1 = (s + 1) % sides
                out.triangle(a + s, a + s1, b + s)
                out.triangle(a + s1, b + s1, b + s)
            }
        }
        // Close root and tip caps.
        val rootCenter = out.vertex(pts.first().x, pts.first().y, pts.first().z)
        val tipCenter = out.vertex(pts.last().x, pts.last().y, pts.last().z)
        val tipRing = first + steps * sides
        for (s in 0 until sides) {
            val s1 = (s + 1) % sides
            out.triangle(rootCenter, first + s1, first + s)
            out.triangle(tipCenter, tipRing + s, tipRing + s1)
        }
    }

    /** Emits a crisp 4-sided tapered arched ray tube along [path]. */
    private fun emitRayTube(
        out: MeshBuffer,
        path: Array<P3>,
        sheetN: P3,
        baseR: Float,
        tipR: Float,
        color: Int,
    ) {
        val steps = path.size - 1
        if (steps < 1) return
        val r0 = (color shr 16 and 255) / 255f
        val g0 = (color shr 8 and 255) / 255f
        val b0 = (color and 255) / 255f
        val first = out.vertexCount
        out.thin(0f)
        for (k in 0..steps) {
            val u = k.toFloat() / steps
            val pPrev = path[max(0, k - 1)]
            val pNext = path[min(steps, k + 1)]
            val dir = unit(P3(pNext.x - pPrev.x, pNext.y - pPrev.y, pNext.z - pPrev.z))
            var n = P3(
                sheetN.x - dir.x * (sheetN.x * dir.x + sheetN.y * dir.y + sheetN.z * dir.z),
                sheetN.y - dir.y * (sheetN.x * dir.x + sheetN.y * dir.y + sheetN.z * dir.z),
                sheetN.z - dir.z * (sheetN.x * dir.x + sheetN.y * dir.y + sheetN.z * dir.z),
            )
            val nl = sqrt(n.x * n.x + n.y * n.y + n.z * n.z)
            n = if (nl > 1e-4f) P3(n.x / nl, n.y / nl, n.z / nl) else unit(cross(dir, if (abs(dir.y) < 0.9f) Y else X))
            val b = unit(cross(n, dir))
            val rad = baseR * (1f - u).pow(0.75f) + tipR * u
            val shade = 0.90f + 0.22f * u
            out.color(min(1f, r0 * shade), min(1f, g0 * shade), min(1f, b0 * shade))
            val c = path[k]
            out.vertex(c.x + b.x * rad, c.y + b.y * rad, c.z + b.z * rad)
            out.vertex(c.x + n.x * rad * 1.15f, c.y + n.y * rad * 1.15f, c.z + n.z * rad * 1.15f)
            out.vertex(c.x - b.x * rad, c.y - b.y * rad, c.z - b.z * rad)
            out.vertex(c.x - n.x * rad * 1.15f, c.y - n.y * rad * 1.15f, c.z - n.z * rad * 1.15f)
        }
        for (k in 0 until steps) {
            val a = first + k * 4
            val b = a + 4
            for (s in 0 until 4) {
                val s1 = (s + 1) and 3
                out.triangle(a + s, a + s1, b + s)
                out.triangle(a + s1, b + s1, b + s)
            }
        }
        val tipRing = first + steps * 4
        out.triangle(first, first + 3, first + 1)
        out.triangle(first + 1, first + 3, first + 2)
        out.triangle(tipRing, tipRing + 1, tipRing + 3)
        out.triangle(tipRing + 1, tipRing + 2, tipRing + 3)
    }

    /**
     * Emits a double-sided, scalloped, tapering thin translucent membrane between adjacent ray curves.
     * Thickness tapers from [rootThick] down to razor-thin [edgeThick] while per-vertex thinness rises to [edgeThin]
     * so light shines cleanly through the outer margin and scallops.
     */
    private fun emitTranslucentWebBetweenRays(
        out: MeshBuffer,
        root: P3,
        rayPaths: Array<Array<P3>>,
        sheetN: P3,
        baseColor: Int,
        accentColor: Int,
        sagFactor: Float,
        rootThick: Float,
        edgeThick: Float,
        rootThin: Float,
        edgeThin: Float,
        rings: Int,
        cols: Int,
    ) {
        if (rayPaths.size < 2) return
        val r0 = (baseColor shr 16 and 255) / 255f
        val g0 = (baseColor shr 8 and 255) / 255f
        val b0 = (baseColor and 255) / 255f
        val ar = (accentColor shr 16 and 255) / 255f
        val ag = (accentColor shr 8 and 255) / 255f
        val ab = (accentColor and 255) / 255f
        // Luminous sunlit edge pigment keeping base hue rich while lifting toward warm transmitted light.
        val er = min(1f, r0 * 0.80f + ar * 0.20f + 0.07f)
        val eg = min(1f, g0 * 0.80f + ag * 0.20f + 0.06f)
        val eb = min(1f, b0 * 0.80f + ab * 0.20f + 0.04f)

        val stride = cols + 1
        for (sec in 0 until rayPaths.size - 1) {
            val pathA = rayPaths[sec]
            val pathB = rayPaths[sec + 1]
            val pts = Array((rings + 1) * stride) { P3(0f, 0f, 0f) }
            val nrms = Array((rings + 1) * stride) { sheetN }
            val thicks = FloatArray((rings + 1) * stride)
            val thinArr = FloatArray((rings + 1) * stride)
            val uArr = FloatArray((rings + 1) * stride)

            for (r in 0..rings) {
                val u = r.toFloat() / rings
                val pA = samplePath(pathA, u)
                val pB = samplePath(pathB, u)
                val secRoot = P3(
                    pathA[0].x * 0.5f + pathB[0].x * 0.5f,
                    pathA[0].y * 0.5f + pathB[0].y * 0.5f,
                    pathA[0].z * 0.5f + pathB[0].z * 0.5f,
                )
                for (c in 0..cols) {
                    val s = c.toFloat() / cols
                    val scallop = sin(s * PI).toFloat()
                    val pull = 1f - sagFactor * scallop * u * u
                    val bx = pA.x * (1f - s) + pB.x * s
                    val by = pA.y * (1f - s) + pB.y * s
                    val bz = pA.z * (1f - s) + pB.z * s
                    val camber = -0.012f * scallop * u
                    val idx = r * stride + c
                    pts[idx] = P3(
                        secRoot.x + (bx - secRoot.x) * pull + sheetN.x * camber,
                        secRoot.y + (by - secRoot.y) * pull + sheetN.y * camber,
                        secRoot.z + (bz - secRoot.z) * pull + sheetN.z * camber,
                    )
                    thicks[idx] = (rootThick * (1f - u) + edgeThick * u) * (1f - 0.35f * scallop)
                    // Thinness rises smoothly both toward the trailing edge (u->1) AND midway between rays (scallop->1).
                    val edgeFactor = (u * 0.78f + scallop * 0.22f * (0.35f + 0.65f * u)).coerceIn(0f, 1f)
                    thinArr[idx] = rootThin + (edgeThin - rootThin) * edgeFactor
                    uArr[idx] = edgeFactor
                }
            }
            for (r in 0..rings) for (c in 0..cols) {
                val r0i = max(0, r - 1); val r1i = min(rings, r + 1)
                val c0i = max(0, c - 1); val c1i = min(cols, c + 1)
                val pr0 = pts[r0i * stride + c]; val pr1 = pts[r1i * stride + c]
                val pc0 = pts[r * stride + c0i]; val pc1 = pts[r * stride + c1i]
                val dr = P3(pr1.x - pr0.x, pr1.y - pr0.y, pr1.z - pr0.z)
                val dc = P3(pc1.x - pc0.x, pc1.y - pc0.y, pc1.z - pc0.z)
                val cn = cross(dr, dc)
                val nl = sqrt(cn.x * cn.x + cn.y * cn.y + cn.z * cn.z)
                if (nl > 1e-5f) {
                    val uN = P3(cn.x / nl, cn.y / nl, cn.z / nl)
                    nrms[r * stride + c] = if (uN.x * sheetN.x + uN.y * sheetN.y + uN.z * sheetN.z >= 0f) uN else P3(-uN.x, -uN.y, -uN.z)
                }
            }

            val topStart = out.vertexCount
            for (i in pts.indices) {
                val p = pts[i]; val nm = nrms[i]; val ht = thicks[i]; val f = uArr[i]
                out.color(r0 + (er - r0) * f, g0 + (eg - g0) * f, b0 + (eb - b0) * f)
                out.thin(thinArr[i])
                out.vertex(p.x + nm.x * ht, p.y + nm.y * ht, p.z + nm.z * ht)
            }
            val botStart = out.vertexCount
            for (i in pts.indices) {
                val p = pts[i]; val nm = nrms[i]; val ht = thicks[i]; val f = uArr[i]
                out.color(r0 + (er - r0) * f, g0 + (eg - g0) * f, b0 + (eb - b0) * f)
                out.thin(thinArr[i])
                out.vertex(p.x - nm.x * ht, p.y - nm.y * ht, p.z - nm.z * ht)
            }
            // Choose one consistent winding for the entire sector (and matching outer rim) from the mid-panel cross product.
            val midA = pts[(rings / 2) * stride]
            val midB = pts[(rings / 2) * stride + cols]
            val midBase = pts[0]
            val midEnd = pts[rings * stride + cols / 2]
            val drx = midEnd.x - midBase.x; val dry = midEnd.y - midBase.y; val drz = midEnd.z - midBase.z
            val dcx = midB.x - midA.x; val dcy = midB.y - midA.y; val dcz = midB.z - midA.z
            val scx = dry * dcz - drz * dcy
            val scy = drz * dcx - drx * dcz
            val scz = drx * dcy - dry * dcx
            val flip = (scx * sheetN.x + scy * sheetN.y + scz * sheetN.z) < 0f

            for (r in 0 until rings) for (c in 0 until cols) {
                val a = r * stride + c
                val b = a + 1
                val d = a + stride
                val e = d + 1
                if (!flip) {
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
            // Close the thin outer scalloped rim with winding strictly opposing both top and bottom shared edges.
            val rimBase = rings * stride
            for (c in 0 until cols) {
                val t0 = topStart + rimBase + c; val t1 = t0 + 1
                val b0i = botStart + rimBase + c; val b1i = b0i + 1
                if (!flip) {
                    out.triangle(t1, t0, b0i); out.triangle(t1, b0i, b1i)
                } else {
                    out.triangle(t0, t1, b0i); out.triangle(t1, b1i, b0i)
                }
            }
        }
        out.thin(0f)
    }

    // --- Geometric Helpers ---

    private fun buildArchedRayPath(root: P3, tip: P3, sheetN: P3, depthOff: Float, archFrac: Float, steps: Int): Array<P3> {
        val d = P3(tip.x - root.x, tip.y - root.y, tip.z - root.z)
        val len = sqrt(d.x * d.x + d.y * d.y + d.z * d.z).coerceAtLeast(1e-4f)
        return Array(steps + 1) { k ->
            val u = k.toFloat() / steps
            val arch = sin(u * PI).toFloat() * len * archFrac
            val off = depthOff * (0.25f + 0.75f * u)
            P3(
                root.x + d.x * u + sheetN.x * (arch + off),
                root.y + d.y * u + sheetN.y * (arch + off),
                root.z + d.z * u + sheetN.z * (arch + off),
            )
        }
    }

    private fun samplePath(path: Array<P3>, u: Float): P3 {
        val last = path.size - 1
        val f = (u.coerceIn(0f, 1f)) * last
        val i = min(last - 1, f.toInt())
        val t = f - i
        val a = path[i]; val b = path[i + 1]
        return P3(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t)
    }

    private fun quadBezier(p0: P3, p1: P3, p2: P3, u: Float): P3 {
        val t = u.coerceIn(0f, 1f)
        val omt = 1f - t
        return P3(
            omt * omt * p0.x + 2f * omt * t * p1.x + t * t * p2.x,
            omt * omt * p0.y + 2f * omt * t * p1.y + t * t * p2.y,
            omt * omt * p0.z + 2f * omt * t * p1.z + t * t * p2.z,
        )
    }

    private fun sampleLimbPoint(limb: Limb, u: Float, mirrorSign: Float): P3 {
        val n = limb.nodes.size / 4
        if (n <= 1) return P3(limb.nodes[0], limb.nodes[1], limb.nodes[2] * mirrorSign)
        val cum = FloatArray(n)
        for (i in 1 until n) {
            val dx = limb.nodes[i * 4] - limb.nodes[(i - 1) * 4]
            val dy = limb.nodes[i * 4 + 1] - limb.nodes[(i - 1) * 4 + 1]
            val dz = (limb.nodes[i * 4 + 2] - limb.nodes[(i - 1) * 4 + 2]) * mirrorSign
            cum[i] = cum[i - 1] + sqrt(dx * dx + dy * dy + dz * dz)
        }
        val target = cum[n - 1] * u.coerceIn(0f, 1f)
        var seg = 0
        while (seg < n - 2 && cum[seg + 1] < target) seg++
        val span = (cum[seg + 1] - cum[seg]).coerceAtLeast(1e-5f)
        val t = ((target - cum[seg]) / span).coerceIn(0f, 1f)
        val a = seg * 4; val b = (seg + 1) * 4
        return P3(
            limb.nodes[a] + (limb.nodes[b] - limb.nodes[a]) * t,
            limb.nodes[a + 1] + (limb.nodes[b + 1] - limb.nodes[a + 1]) * t,
            (limb.nodes[a + 2] + (limb.nodes[b + 2] - limb.nodes[a + 2]) * t) * mirrorSign,
        )
    }

    private fun clampFeatherCount(rawTips: Int, info: FanLayerInfo): Int = when {
        info.layerIndex == 0 -> max(5, min(9, rawTips + if (rawTips <= 5) 2 else 0))
        else -> max(3, min(7, rawTips))
    }

    private fun clampRayCount(rawTips: Int, info: FanLayerInfo): Int = when {
        info.layerIndex == 0 -> max(5, min(9, if (rawTips <= 4) rawTips * 2 - 1 else rawTips))
        else -> max(3, min(7, rawTips))
    }

    /** Orders tips from leading (arm/front/upper) to trailing (rear/lower) using unit directions so swept-back wings stay upright. */
    private fun orderTipsFrontToBack(
        root: P3,
        tips: List<P3>,
        env: FoilEnv,
        leadingLimb: Limb? = null,
        leadingLimbMirrorSign: Float = 1f,
    ): List<P3> {
        if (tips.size <= 1) return tips
        val first = tips.first(); val last = tips.last()
        val u0 = unit(P3(first.x - root.x, first.y - root.y, first.z - root.z))
        val u1 = unit(P3(last.x - root.x, last.y - root.y, last.z - root.z))
        if (leadingLimb != null && leadingLimb.nodes.size >= 8) {
            val lo = leadingLimb.nodes.size - 4
            val lDir = unit(
                P3(
                    leadingLimb.nodes[lo] - leadingLimb.nodes[0],
                    leadingLimb.nodes[lo + 1] - leadingLimb.nodes[1],
                    (leadingLimb.nodes[lo + 2] - leadingLimb.nodes[2]) * leadingLimbMirrorSign,
                ),
            )
            val a0 = u0.x * lDir.x + u0.y * lDir.y + u0.z * lDir.z
            val a1 = u1.x * lDir.x + u1.y * lDir.y + u1.z * lDir.z
            return if (a1 > a0 + 0.05f) tips.reversed() else tips
        }
        val f0 = u0.x * env.frontX + u0.z * env.frontZ + u0.y * 0.45f
        val f1 = u1.x * env.frontX + u1.z * env.frontZ + u1.y * 0.45f
        return if (f1 > f0 + 0.05f) tips.reversed() else tips
    }

    private fun resampleTips(tips: List<P3>, targetCount: Int): List<P3> {
        if (tips.size == targetCount || tips.size < 2) return tips
        val out = ArrayList<P3>(targetCount)
        val maxIdx = tips.size - 1
        for (i in 0 until targetCount) {
            val f = i.toFloat() / (targetCount - 1) * maxIdx
            val idx = min(maxIdx - 1, f.toInt())
            val t = f - idx
            val a = tips[idx]; val b = tips[idx + 1]
            out += P3(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t)
        }
        return out
    }

    /** Computes a consistent outward/dorsal normal for a foil fan so left/right mirror cleanly. */
    private fun foilNormal(root: P3, tips: List<P3>, env: FoilEnv): P3 {
        val dA = P3(tips.first().x - root.x, tips.first().y - root.y, tips.first().z - root.z)
        val dB = P3(tips.last().x - root.x, tips.last().y - root.y, tips.last().z - root.z)
        val c = cross(dA, dB)
        val l = sqrt(c.x * c.x + c.y * c.y + c.z * c.z)
        val n = if (l > 1e-4f) P3(c.x / l, c.y / l, c.z / l) else {
            val mid = P3((dA.x + dB.x) * 0.5f, (dA.y + dB.y) * 0.5f, (dA.z + dB.z) * 0.5f)
            unit(cross(mid, if (abs(mid.y) < 0.85f) Y else X))
        }
        // Orient consistently: dorsal (+Y) for horizontal foils, lateral (+side) for vertical midline foils.
        val preferY = n.y
        return if (abs(preferY) > 0.25f) {
            if (preferY >= 0f) n else P3(-n.x, -n.y, -n.z)
        } else {
            val latDot = n.x * env.sideX + n.z * env.sideZ
            if (latDot >= 0f) n else P3(-n.x, -n.y, -n.z)
        }
    }

    private fun isBilateralTail(root: P3, tips: List<P3>, paired: Boolean, env: FoilEnv): Boolean {
        if (paired || tips.size < 3) return false
        var avgX = 0f; var avgY = 0f; var avgZ = 0f
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (t in tips) {
            avgX += t.x - root.x; avgY += t.y - root.y; avgZ += t.z - root.z
            if (t.y < minY) minY = t.y; if (t.y > maxY) maxY = t.y
        }
        val avgU = unit(P3(avgX, avgY, avgZ))
        val backDot = -(avgU.x * env.frontX + avgU.z * env.frontZ)
        return backDot > 0.45f && (maxY - minY > 0.25f || abs(root.y - env.coreY) < env.bodyHeight * 0.45f)
    }

    private fun findLeadingLimb(fan: Fan, env: FoilEnv): Pair<Limb?, Float> {
        val fSpan = maxTipDist(fan.root, fan.tips).coerceAtLeast(0.15f)
        val dirFirst = unit(P3(fan.tips.first().x - fan.root.x, fan.tips.first().y - fan.root.y, fan.tips.first().z - fan.root.z))
        val dirLast = unit(P3(fan.tips.last().x - fan.root.x, fan.tips.last().y - fan.root.y, fan.tips.last().z - fan.root.z))
        var best: Limb? = null
        var bestSign = 1f
        var bestScore = -Float.MAX_VALUE
        for (p in env.parts) {
            if (p !is Limb || p.nodes.size < 8) continue
            if (p.move == PartMove.STEP) continue
            val lo = p.nodes.size - 4
            if (!p.mirror && p.nodes[3] >= 0.28f) continue
            val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
            for (ms in sides) {
                val rx = p.nodes[0]; val ry = p.nodes[1]; val rz = p.nodes[2] * ms
                val ex = p.nodes[lo]; val ey = p.nodes[lo + 1]; val ez = p.nodes[lo + 2] * ms
                val dRoot = sqrt((rx - fan.root.x) * (rx - fan.root.x) + (ry - fan.root.y) * (ry - fan.root.y) + (rz - fan.root.z) * (rz - fan.root.z))
                if (dRoot > max(0.45f, p.nodes[3] * 2.6f)) continue
                val lVec = P3(ex - rx, ey - ry, ez - rz)
                val lLen = sqrt(lVec.x * lVec.x + lVec.y * lVec.y + lVec.z * lVec.z)
                if (lLen < fSpan * 0.34f) continue
                val lDir = P3(lVec.x / lLen, lVec.y / lLen, lVec.z / lLen)
                val align = max(
                    lDir.x * dirFirst.x + lDir.y * dirFirst.y + lDir.z * dirFirst.z,
                    lDir.x * dirLast.x + lDir.y * dirLast.y + lDir.z * dirLast.z,
                )
                if (align < 0.42f) continue
                val score = align * 2f - dRoot + (if (p.move == PartMove.FLAP) 1f else 0f)
                if (score > bestScore) { bestScore = score; best = p; bestSign = ms }
            }
        }
        return best to bestSign
    }

    private fun isPairedFan(fan: Fan, env: FoilEnv): Boolean {
        if (fan.mirror) return true
        val lat1 = (fan.root.x - env.coreX) * env.sideX + (fan.root.z - env.coreZ) * env.sideZ
        if (abs(lat1) < 0.14f) return false
        val along1 = (fan.root.x - env.coreX) * env.frontX + (fan.root.z - env.coreZ) * env.frontZ
        for (dt in env.details) {
            if (dt === fan || dt !is Fan) continue
            val lat2 = (dt.root.x - env.coreX) * env.sideX + (dt.root.z - env.coreZ) * env.sideZ
            val along2 = (dt.root.x - env.coreX) * env.frontX + (dt.root.z - env.coreZ) * env.frontZ
            if (lat1 * lat2 < -0.015f && abs(along1 - along2) <= max(env.bodyHeight * 0.30f, 0.42f) &&
                abs(dt.root.y - fan.root.y) <= max(env.bodyHeight * 0.24f, 0.32f)
            ) {
                return true
            }
        }
        return false
    }

    private fun hasAttachedFan(limb: Limb, details: List<Detail>): Boolean {
        if (details.isEmpty() || limb.nodes.size < 4) return false
        val lSides = if (limb.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
        for (dt in details) {
            if (dt !is Fan) continue
            val fSides = if (dt.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
            for (fs in fSides) {
                val rx = dt.root.x; val ry = dt.root.y; val rz = dt.root.z * fs
                var i = 0
                while (i + 3 < limb.nodes.size) {
                    val tol = max(limb.nodes[i + 3] * 2.2f, 0.30f)
                    val tol2 = tol * tol
                    for (ls in lSides) {
                        val dx = limb.nodes[i] - rx; val dy = limb.nodes[i + 1] - ry; val dz = limb.nodes[i + 2] * ls - rz
                        if (dx * dx + dy * dy + dz * dz <= tol2) return true
                    }
                    i += 4
                }
            }
        }
        return false
    }

    private fun isNearCranialBall(pt: P3, env: FoilEnv): Boolean {
        for (b in env.cranialBalls) {
            val rx = b.radii.x.coerceAtLeast(0.05f)
            val ry = b.radii.y.coerceAtLeast(0.05f)
            val rz = b.radii.z.coerceAtLeast(0.05f)
            val nx = (pt.x - b.center.x) / rx
            val ny = (pt.y - b.center.y) / ry
            val nz = (pt.z - b.center.z) / rz
            if (sqrt(nx * nx + ny * ny + nz * nz) <= 1.55f) return true
        }
        return false
    }

    private fun maxTipDist(root: P3, tips: List<P3>): Float {
        var m = 0f
        for (t in tips) {
            val d = dist(root, t)
            if (d > m) m = d
        }
        return m
    }

    private fun dist(a: P3, b: P3): Float {
        val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun smoothStep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun mixColor(a: Int, b: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val r = (((a shr 16 and 255) * (1f - f) + (b shr 16 and 255) * f) + 0.5f).toInt().coerceIn(0, 255)
        val g = (((a shr 8 and 255) * (1f - f) + (b shr 8 and 255) * f) + 0.5f).toInt().coerceIn(0, 255)
        val bl = (((a and 255) * (1f - f) + (b and 255) * f) + 0.5f).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or bl
    }
}
