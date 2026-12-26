package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Vertex ranges and local orthonormal frame of one built eye inside a [DetailGroup] mesh (IW-65). */
class EyePart(
    val center: P3,
    val look: P3,
    val right: P3,
    val up: P3,
    val radius: Float,
    /** First and last (inclusive) vertices of eyeball rings + catchlight (excluding poles). */
    val frontPoleVertex: Int,
    val backPoleVertex: Int,
    val ballRange: IntRange,
    val upperLidRange: IntRange,
    val lowerLidRange: IntRange,
)

class FanGeometry internal constructor(val fan: Fan, val side: Float, val points: FloatArray)

/**
 * All details of one colour merged into one mesh. Eyes are kept apart from other pieces of the same
 * colour because they need a glossy material; their iris, pupil, highlight and lids are in the vertex colours.
 */
class DetailGroup(
    val color: Int,
    val eyes: Boolean,
    val mesh: FormMesh,
    val skinned: Boolean = false,
    val eyeParts: List<EyePart> = emptyList(),
    val fans: List<FanGeometry> = emptyList(),
    /** Optional per-vertex thinness (`0` = solid, `1` = gossamer backlit edge) for translucent wing/fin foils (IW-99c). */
    val translucency: FloatArray? = null,
    /** When true, binds per-vertex smoothly to [PartRig] bones so membranes and fan-only wings/fins bend and fan out cleanly. */
    val smoothSkin: Boolean = false,
    val mouthParts: List<MouthPart> = emptyList(),
    val containsFoil: Boolean = false,
)

/** Builds the crisp separate pieces of a design. */
object DetailBuilder {
    /** Mesh density. Later entries are used when a design exceeds its triangle budget. */
    private class Quality(
        val bladeSteps: Int, val tubeSides: Int, val tubeStepsPerPoint: Int, val curlSteps: Int,
        val ballRings: Int, val ballSides: Int, val coneSides: Int, val eyeAngles: FloatArray, val eyeSides: Int,
        val webRings: Int, val webCols: Int,
    )

    private val QUALITIES = listOf(
        Quality(12, 7, 10, 44, 16, 22, 10, floatArrayOf(6f, 12f, 18f, 24f, 30f, 36f, 43f, 51f, 60f, 74f, 98f, 128f, 156f), 22, 6, 6),
        Quality(8, 6, 7, 32, 10, 14, 8, floatArrayOf(10f, 18f, 27f, 36f, 48f, 64f, 95f, 135f), 14, 4, 5),
        Quality(5, 5, 4, 22, 7, 10, 6, floatArrayOf(14f, 24f, 36f, 56f, 96f, 140f), 10, 3, 4),
    )

    internal class FaceFrame(
        val eyeCenters: List<P3>,
        val eyeRadii: FloatArray,
        val midX: Float, val midY: Float, val midZ: Float,
        val fwdX: Float, val fwdY: Float, val fwdZ: Float,
        val rightX: Float, val rightY: Float, val rightZ: Float,
        val upX: Float, val upY: Float, val upZ: Float,
        val spread: Float,
        val maxEyeR: Float,
    )

    private fun lifeTemperFrom(temper: Temper): LifeTemper = when (temper) {
        Temper.SHY -> LifeTemper(fear = 0.80f, curiosity = 0.35f, anger = 0.05f, play = 0.25f)
        Temper.FRIENDLY -> LifeTemper(fear = 0.10f, curiosity = 0.75f, anger = 0.05f, play = 0.80f)
        Temper.FIERCE -> LifeTemper(fear = 0.10f, curiosity = 0.40f, anger = 0.85f, play = 0.15f)
        Temper.CALM -> LifeTemper(fear = 0.20f, curiosity = 0.55f, anger = 0.15f, play = 0.35f)
    }

    fun build(
        details: List<Detail>,
        sculpture: Sculpture?,
        limits: FormLimits = FormLimits(),
        cancel: CancelCheck = CancelCheck.NEVER,
        skinTint: Int = 0x7a4a30,
        temper: Temper = Temper.CALM,
        frontX: Float = 0f,
        frontZ: Float = 0f,
        isCreature: Boolean = true,
        lifeTemper: LifeTemper = lifeTemperFrom(temper),
        /** Only a being upright like a person has white around its iris and drawn brows (IW-107). */
        person: Boolean = false,
        foilEnv: FoilEnv? = null,
        material: SubjectMaterial = SubjectMaterial.SOFT,
        hasVoice: Boolean = true,
    ): List<DetailGroup> {
        val filtered = if (sculpture != null) filterOrnament(details, sculpture) else details
        val allFans = filtered.filterIsInstance<Fan>()
        val radialFlags = allFans.associateWith { isRadialFan(it.root, it.tips) }
        val fanLayers = if (foilEnv != null && allFans.isNotEmpty()) WingFin.planFanLayers(allFans, foilEnv, radialFlags) else emptyMap()
        val preFaceFrame = buildFaceFrame(filtered, sculpture, frontX, frontZ)
        val mouthReserve = if (isCreature && sculpture != null && preFaceFrame != null && limits.detailTriangles >= 600) 360 else 0
        val detailBudget = (limits.detailTriangles - mouthReserve).coerceAtLeast(0)
        val quality = QUALITIES.firstOrNull { q -> filtered.sumOf { cost(it, q, fanLayers) } <= detailBudget } ?: QUALITIES.last()
        val kept = fit(filtered, quality, detailBudget, fanLayers)
        val webbedFans = kept.filterIsInstance<Fan>().filter { it.web > 0.001f && it.tips.size >= 2 && fanLayers[it] == null }
        val closedLoops = kept.filterIsInstance<Line>().filter { line ->
            line.points.size >= 4 && distP3(line.points.first(), line.points.last()) < 0.04f
        }
        val rawFaceFrame = buildFaceFrame(kept, sculpture, frontX, frontZ)
        // If a creature's paired eyes both look along one shared face front (e.g. a turned head like cat), align eyes to their face front (IW-90).
        val eyeFront = run {
            val looks = ArrayList<P3>()
            for (d in kept) if (d is Eye) {
                val l = unit(d.look); looks += l
                if (d.mirror) looks += P3(l.x, l.y, -l.z)
            }
            if (looks.size >= 2 && (looks[0].x * looks[1].x + looks[0].y * looks[1].y + looks[0].z * looks[1].z) > 0.45f) {
                val sx = looks[0].x + looks[1].x; val sz = looks[0].z + looks[1].z
                val sl = sqrt(sx * sx + sz * sz)
                if (sl > 1e-4f) P3(sx / sl, 0f, sz / sl) else null
            } else null
        }
        val eyeCenters = if (sculpture != null && frontX * frontX + frontZ * frontZ > 0.25f) {
            resolveEyeCenters(kept, sculpture, frontX, frontZ, temper, lifeTemper, rawFaceFrame, eyeFront)
        } else emptyMap()
        val faceFrame = if (eyeCenters.isEmpty()) rawFaceFrame else buildFaceFrame(kept, sculpture, frontX, frontZ, eyeCenters)
        val effEyeFx = eyeFront?.x ?: frontX
        val effEyeFz = eyeFront?.z ?: frontZ
        val builtMouth = if (mouthReserve > 0) {
            MouthBuilder.build(
                kept, sculpture, faceFrame, skinTint, lifeTemper, isCreature,
                tubeSides = quality.tubeSides, material = material, hasVoice = hasVoice,
            )
        } else null
        val groups = LinkedHashMap<Pair<Int, Boolean>, MeshBuffer>()
        val foilGroups = HashSet<MeshBuffer>()
        val eyePartsByKey = HashMap<Pair<Int, Boolean>, ArrayList<EyePart>>()
        val fansByKey = HashMap<Pair<Int, Boolean>, ArrayList<FanGeometry>>()
        val webFans = ArrayList<FanGeometry>()
        val smoothFans = ArrayList<FanGeometry>()
        val transFans = ArrayList<FanGeometry>()
        fun recordFan(d: Fan, side: Float, out: MeshBuffer, first: Int, result: MutableList<FanGeometry>) {
            result += FanGeometry(d, side, out.positions.data.copyOfRange(first * 3, out.vertexCount * 3))
        }
        var webBuffer: MeshBuffer? = null
        var smoothFoilBuffer: MeshBuffer? = null
        var translucentFoilBuffer: MeshBuffer? = null
        for (d in kept) {
            if (builtMouth != null && d === builtMouth.consumedLine) continue
            cancel.check()
            val foilInfo = if (d is Fan) fanLayers[d] else null
            if (d is Fan && foilInfo != null && foilEnv != null) {
                // Fan-only movable wings/fins bind smoothly onto their existing Pass 4 PartRig bones; limb-backed feathers anchor per quill.
                val useSmoothOpaque = d.move != null && foilInfo.leadingLimb == null
                val opaqueTarget = if (useSmoothOpaque) {
                    smoothFoilBuffer ?: MeshBuffer().also { smoothFoilBuffer = it }
                } else {
                    groups.getOrPut(d.color to false) { MeshBuffer() }
                }
                val transTarget = translucentFoilBuffer ?: MeshBuffer().also { translucentFoilBuffer = it }
                foilGroups += opaqueTarget
                opaqueTarget.color(d.color)
                transTarget.color(d.color)
                for (side in if (d.mirror) MIRRORED else SINGLE) {
                    val v0 = opaqueTarget.vertexCount; val t0 = opaqueTarget.indices.size
                    val tv0 = transTarget.vertexCount; val tt0 = transTarget.indices.size
                    WingFin.emitFanFoil(opaqueTarget, transTarget, d, foilInfo, foilEnv, quality.bladeSteps)
                    if (side < 0) {
                        opaqueTarget.reflectZ(v0, t0)
                        transTarget.reflectZ(tv0, tt0)
                    }
                    // A wing on a moving arm follows the arm; any other moving fan hangs on its own bone.
                    if (d.move != null && foilInfo.leadingLimb?.move == null) {
                        recordFan(d, side, opaqueTarget, v0, if (useSmoothOpaque) smoothFans else fansByKey.getOrPut(d.color to false) { ArrayList() })
                        recordFan(d, side, transTarget, tv0, transFans)
                    }
                }
                continue
            }
            val key = d.color to (d is Eye)
            val out = groups.getOrPut(key) { MeshBuffer() }
            out.color(d.color)
            for (side in if (d.mirror) MIRRORED else SINGLE) {
                // The second copy is an exact reflection, so mirrored pieces always match.
                val v = out.vertexCount
                val t = out.indices.size
                val part = emit(out, d, quality, sculpture, side, skinTint, temper, lifeTemper, effEyeFx, effEyeFz, isCreature, webbedFans, closedLoops, faceFrame, eyeCenters, person)
                if (side < 0) out.reflectZ(v, t)
                if (d is Fan && d.move != null) recordFan(d, side, out, v, fansByKey.getOrPut(key) { ArrayList() })
                if (part != null) {
                    val recorded = if (side < 0) reflectEyePartZ(part) else part
                    eyePartsByKey.getOrPut(key) { ArrayList() }.add(recorded)
                }
            }
            if (d is Fan && d.web > 0.001f && d.tips.size >= 2) {
                val wb = webBuffer ?: MeshBuffer().also { webBuffer = it }
                wb.color(d.color)
                for (side in if (d.mirror) MIRRORED else SINGLE) {
                    val v = wb.vertexCount
                    val t = wb.indices.size
                    Web.emit(wb, d, isRadialFan(d.root, d.tips), quality.webRings, quality.webCols)
                    if (side < 0) wb.reflectZ(v, t)
                    if (d.move != null) recordFan(d, side, wb, v, webFans)
                }
            }
        }
        // Synthesize layered feathers or rayed membranes along bare FLAP wing limbs that drew no Fan detail (IW-99c).
        if (foilEnv != null) {
            var currentTris = groups.values.sumOf { it.indices.size / 3 } +
                (smoothFoilBuffer?.indices?.size ?: 0) / 3 +
                (translucentFoilBuffer?.indices?.size ?: 0) / 3 +
                (webBuffer?.indices?.size ?: 0) / 3
            for (p in foilEnv.parts) {
                if (p !is Limb) continue
                val kind = WingFin.classifyBareLimb(p, foilEnv)
                if (kind == FoilKind.NONE) continue
                val est = (if (p.mirror) 2 else 1) * 760
                if (currentTris + est > limits.detailTriangles) continue
                val col = p.color ?: foilEnv.skinTint
                val opaqueTarget = groups.getOrPut(col to false) { MeshBuffer() }
                foilGroups += opaqueTarget
                val transTarget = translucentFoilBuffer ?: MeshBuffer().also { translucentFoilBuffer = it }
                for (side in if (p.mirror) MIRRORED else SINGLE) {
                    val v0 = opaqueTarget.vertexCount; val t0 = opaqueTarget.indices.size
                    val tv0 = transTarget.vertexCount; val tt0 = transTarget.indices.size
                    WingFin.emitBareLimbFoil(opaqueTarget, transTarget, p, kind, foilEnv, quality.bladeSteps)
                    if (side < 0) {
                        opaqueTarget.reflectZ(v0, t0)
                        transTarget.reflectZ(tv0, tt0)
                    }
                }
                currentTris += est
            }
        }
        val result = ArrayList<DetailGroup>()
        for ((key, buffer) in groups) {
            buffer.build(dropDegenerate = true)?.let {
                result += DetailGroup(key.first, key.second, it, eyeParts = eyePartsByKey[key].orEmpty(), fans = fansByKey[key].orEmpty(), containsFoil = buffer in foilGroups)
            }
        }
        smoothFoilBuffer?.build(dropDegenerate = true)?.let {
            result += DetailGroup(0xFFFFFF, eyes = false, it, smoothSkin = true, fans = smoothFans)
        }
        translucentFoilBuffer?.buildWithThin(dropDegenerate = true)?.let { (mesh, thin) ->
            result += DetailGroup(0xFFFFFF, eyes = false, mesh, translucency = thin ?: FloatArray(mesh.vertexCount) { 0.65f }, smoothSkin = true, fans = transFans)
        }
        webBuffer?.build(dropDegenerate = true)?.let {
            result += DetailGroup(0xFFFFFF, eyes = false, it, skinned = true, fans = webFans)
        }
        builtMouth?.group?.let { result += it }
        return result
    }

    private fun reflectEyePartZ(p: EyePart): EyePart {
        val look = unit(P3(p.look.x, p.look.y, -p.look.z))
        val up = unit(P3(p.up.x, p.up.y, -p.up.z))
        val right = unit(cross(up, look))
        return EyePart(
            center = P3(p.center.x, p.center.y, -p.center.z),
            look = look,
            right = right,
            up = unit(cross(look, right)),
            radius = p.radius,
            frontPoleVertex = p.frontPoleVertex,
            backPoleVertex = p.backPoleVertex,
            ballRange = p.ballRange,
            upperLidRange = p.upperLidRange,
            lowerLidRange = p.lowerLidRange,
        )
    }

    /** Drops the smallest pieces until the rest fit. Eyes go last, because a face needs them most. */
    private fun fit(details: List<Detail>, q: Quality, budget: Int, fanLayers: Map<Fan, FanLayerInfo>): List<Detail> {
        var total = details.sumOf { cost(it, q, fanLayers) }
        if (total <= budget) return details
        val drop = HashSet<Int>()
        for (i in details.indices.sortedWith(compareBy({ details[it] is Eye }, { size(details[it]) }))) {
            if (total <= budget) break
            total -= cost(details[i], q, fanLayers)
            drop.add(i)
        }
        return details.filterIndexed { i, _ -> i !in drop }
    }

    /** Upper bound on triangles, including the mirrored copy. */
    private fun cost(d: Detail, q: Quality, fanLayers: Map<Fan, FanLayerInfo>): Int = when (d) {
        is Fan -> {
            val info = fanLayers[d]
            if (info != null) WingFin.cost(d, info, q.bladeSteps)
            else (if (d.mirror) 2 else 1) * run {
                val bladeTris = d.tips.size * (8 * q.bladeSteps - 4)
                if (d.web > 0.001f && d.tips.size >= 2) {
                    val sectors = if (isRadialFan(d.root, d.tips)) d.tips.size else d.tips.size - 1
                    bladeTris + sectors * (2 * q.webCols * (2 * q.webRings + 1))
                } else bladeTris
            }
        }
        else -> (if (d.mirror) 2 else 1) * when (d) {
            is Eye -> {
                val lidU = max(6, q.eyeSides / 2)
                val upperTris = 2 * (2 * lidU * 3 + 2 * lidU + 6)
                val lowerTris = 2 * (2 * lidU * 2 + 2 * lidU + 4)
                2 * q.eyeSides * q.eyeAngles.size + 104 + upperTris + lowerTris
            }
            is Spike -> 2 * q.coneSides
            is Line -> Curve.tubeTriangles(lineSteps(d, q), q.tubeSides)
            is Curl -> Curve.tubeTriangles(q.curlSteps, q.tubeSides)
            is Orb -> 2 * q.ballSides * (q.ballRings - 1)
            is Fan -> 0
        }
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

    private fun buildFaceFrame(
        details: List<Detail>,
        sculpture: Sculpture?,
        frontX: Float,
        frontZ: Float,
        eyeCenters: Map<Pair<Eye, Float>, P3> = emptyMap(),
    ): FaceFrame? {
        val centers = ArrayList<P3>()
        val radii = ArrayList<Float>()
        var lx = 0f; var ly = 0f; var lz = 0f
        for (d in details) if (d is Eye) {
            val l = unit(d.look)
            for (s in if (d.mirror) MIRRORED else SINGLE) {
                val c = eyeCenters[d to s] ?: if (sculpture == null) d.center else settle(d, sculpture, s)
                centers += P3(c.x, c.y, c.z * s)
                radii += d.radius
                lx += l.x; ly += l.y; lz += l.z * s
            }
        }
        if (centers.isEmpty()) return null
        var mx = 0f; var my = 0f; var mz = 0f
        for (c in centers) { mx += c.x; my += c.y; mz += c.z }
        mx /= centers.size; my /= centers.size; mz /= centers.size
        var spread = 0f
        for (c in centers) {
            val dd = distP3(c, P3(mx, my, mz)) * 2f
            if (dd > spread) spread = dd
        }
        var fx = lx; var fy = ly; var fz = lz
        val fl = sqrt(fx * fx + fy * fy + fz * fz)
        if (fl > 1e-4f) {
            fx /= fl; fy /= fl; fz /= fl
        } else if (frontX * frontX + frontZ * frontZ > 0.25f) {
            val hf = sqrt(frontX * frontX + frontZ * frontZ)
            fx = frontX / hf; fy = 0f; fz = frontZ / hf
        } else {
            fx = 0f; fy = 0f; fz = 1f
        }
        val right = unit(if (abs(fy) < 0.9f) cross(Y, P3(fx, fy, fz)) else cross(X, P3(fx, fy, fz)))
        val up = unit(cross(P3(fx, fy, fz), right))
        return FaceFrame(
            eyeCenters = centers,
            eyeRadii = radii.toFloatArray(),
            midX = mx, midY = my, midZ = mz,
            fwdX = fx, fwdY = fy, fwdZ = fz,
            rightX = right.x, rightY = right.y, rightZ = right.z,
            upX = up.x, upY = up.y, upZ = up.z,
            spread = max(spread, (radii.maxOrNull() ?: 0.06f) * 2.4f),
            maxEyeR = radii.maxOrNull() ?: 0.06f,
        )
    }

    private fun emit(
        out: MeshBuffer, d: Detail, q: Quality, sculpture: Sculpture?, side: Float,
        skinTint: Int, temper: Temper, lifeTemper: LifeTemper, frontX: Float, frontZ: Float,
        isCreature: Boolean, webbedFans: List<Fan>, closedLoops: List<Line>, faceFrame: FaceFrame?,
        eyeCenters: Map<Pair<Eye, Float>, P3> = emptyMap(), person: Boolean,
    ): EyePart? {
        when (d) {
            is Eye -> {
                val c = eyeCenters[d to side] ?: if (sculpture == null) d.center else settle(d, sculpture, side)
                return eye(out, d, c, q, skinTint, temper, lifeTemper, side, frontX, frontZ * side, faceFrame, person)
            }
            is Orb -> {
                val angles = FloatArray(q.ballRings - 1) { 180f * (it + 1) / q.ballRings }
                ball(out, d.center, d.radius, Y, angles, q.ballSides) {}
            }
            is Spike -> {
                val seated = if (isCreature && sculpture != null) seatSpikeRoot(d, sculpture, side) else d
                spike(out, seated, q.coneSides)
            }
            is Line -> emitLine(out, d, q, sculpture, side, isCreature, webbedFans, closedLoops, faceFrame, lifeTemper)
            is Curl -> curl(out, d, q, sculpture, side)
            is Fan -> {
                val radial = isRadialFan(d.root, d.tips)
                val webbed = d.web > 0.001f && d.tips.size >= 2
                val ribW = if (webbed) max(0.032f, d.width * 0.24f) else d.width
                val domeAxis = if (radial && webbed) Web.radialArchAxis(d.root, d.tips) else null
                val ordered = if (radial && webbed) Web.sortRadialTips(d.root, d.tips) else d.tips
                val (fanRoot, rooted) = if (isCreature && !webbed && sculpture != null) {
                    seatFanRoot(d.root, ordered, ribW, sculpture, side)
                } else {
                    d.root to false
                }
                ordered.forEachIndexed { i, tip ->
                    blade(out, fanRoot, tip, ribW, i % 2 == 1, q.bladeSteps, radial, domeAxis, rooted = rooted)
                }
            }
        }
        return null
    }

    /**
     * Builds a smooth, even-thickness [Line] where appropriate (closed loops, 2-point spokes/ribs/struts,
     * object/abstract thin lines, and lines anchored at both ends), arches ribs that match a webbed [Fan],
     * and snaps near-miss structural ends onto their rim, sculpture or canopy so no thin end floats (IW-72).
     */
    private fun emitLine(
        out: MeshBuffer,
        d: Line,
        q: Quality,
        sculpture: Sculpture?,
        side: Float,
        isCreature: Boolean,
        webbedFans: List<Fan>,
        closedLoops: List<Line>,
        faceFrame: FaceFrame?,
        lifeTemper: LifeTemper,
    ) {
        val control = FloatArray(d.points.size * 3) { d.points[it / 3].axis(it % 3) }
        val steps = lineSteps(d, q)
        if (Curve.isClosed(control)) {
            Curve.sampleClosed(control, steps)?.let { path ->
                Curve.tubeClosed(out, path, q.tubeSides) { d.radius }
            }
            return
        }

        // Expressive brows and skull-nested mouths on creatures (IW-81): shaped by temper, conformed to the skull SDF,
        // and tapered smoothly like ink-brush strokes so they belong to the head instead of floating as uniform tubes.
        val scField = sculpture?.field
        if (isCreature && scField != null && faceFrame != null && d.points.size in 2..7) {
            if (tryEmitFacialLine(out, d, q, scField, side, faceFrame, lifeTemper)) return
        }

        // Two-point structural lines (ribs, spokes, struts): match webbed fan arch or anchor near-miss ends.
        if (d.points.size == 2) {
            var a = d.points[0]
            var b = d.points[1]
            // 1. If endpoints match a webbed Fan's root and one of its tips, follow that fan's exact arched rib curve.
            for (fan in webbedFans) {
                val radial = isRadialFan(fan.root, fan.tips)
                val domeAxis = if (radial) Web.radialArchAxis(fan.root, fan.tips) else null
                val matchedTip: P3? = when {
                    distP3(a, fan.root) < 0.16f -> fan.tips.minByOrNull { distP3(b, it) }?.takeIf { distP3(b, it) < 0.16f }
                    distP3(b, fan.root) < 0.16f -> fan.tips.minByOrNull { distP3(a, it) }?.takeIf { distP3(a, it) < 0.16f }
                    else -> null
                }
                if (matchedTip != null) {
                    val vec = P3(matchedTip.x - fan.root.x, matchedTip.y - fan.root.y, matchedTip.z - fan.root.z)
                    val len = max(sqrt(vec.x * vec.x + vec.y * vec.y + vec.z * vec.z), 1e-4f)
                    val archDir = Web.ribArchVector(vec, len, radial, domeAxis)
                    val path = FloatArray((steps + 1) * 3)
                    for (i in 0..steps) {
                        val u = i.toFloat() / steps
                        val arch = sin(u * PI).toFloat() * len * 0.13f
                        path[i * 3] = fan.root.x + vec.x * u + archDir.x * arch
                        path[i * 3 + 1] = fan.root.y + vec.y * u + archDir.y * arch
                        path[i * 3 + 2] = fan.root.z + vec.z * u + archDir.z * arch
                    }
                    Curve.tube(out, path, q.tubeSides) { d.radius }
                    return
                }
            }
            // 2. For structural non-creature lines (spokes, struts, bars), anchor ends cleanly and keep even thickness;
            //    creature 2-point whiskers/hairs keep their natural taper without shifting roots across bend seams.
            val dir = unit(P3(b.x - a.x, b.y - a.y, b.z - a.z))
            if (!isCreature) {
                a = anchorLineEnd(a, P3(-dir.x, -dir.y, -dir.z), d, sculpture, side, closedLoops, webbedFans)
                b = anchorLineEnd(b, dir, d, sculpture, side, closedLoops, webbedFans)
                val adj = floatArrayOf(a.x, a.y, a.z, b.x, b.y, b.z)
                Curve.sample(adj, steps)?.let { path ->
                    Curve.tube(out, path, q.tubeSides) { d.radius }
                }
                return
            }
            val pts2 = mutableListOf(a, b)
            val rootEnd = if (sculpture != null) seatCreatureStrandRoot(pts2, d.radius, sculpture, side) else -1
            val ra = pts2[0]; val rb = pts2[1]
            // A thin hair that leaves the face sideways is fine and curved, like a whisker, not a rod.
            val len = distP3(ra, rb)
            val whisker = faceFrame != null && d.radius <= 0.035f && len > 0.12f && abs(rb.y - ra.y) < 0.5f * len
            val thick = if (whisker) d.radius * 0.6f else d.radius
            val adj = if (whisker) {
                val bow = 0.09f * len
                if (rootEnd == 1) {
                    floatArrayOf(ra.x, ra.y - bow, ra.z, (ra.x + rb.x) / 2, (ra.y + rb.y) / 2 + bow, (ra.z + rb.z) / 2, rb.x, rb.y, rb.z)
                } else {
                    floatArrayOf(ra.x, ra.y, ra.z, (ra.x + rb.x) / 2, (ra.y + rb.y) / 2 + bow, (ra.z + rb.z) / 2, rb.x, rb.y - bow, rb.z)
                }
            } else {
                floatArrayOf(ra.x, ra.y, ra.z, rb.x, rb.y, rb.z)
            }
            Curve.sample(adj, steps)?.let { path ->
                when (rootEnd) {
                    0 -> Curve.tube(out, path, q.tubeSides) { u -> rootedStrandRadius(thick, u) }
                    1 -> Curve.tube(out, path, q.tubeSides) { u -> rootedStrandRadius(thick, 1f - u) }
                    else -> Curve.tube(out, path, q.tubeSides) { u -> thick * (1f - 0.72f * u) }
                }
            }
            return
        }

        // Multi-point open curve: keep even thickness for non-creatures (kite string, kite tail, pedals, cords)
        // and for creature lines anchored at both ends (brows, smiles, collars, straps).
        // Seat single-ended creature strands (whiskers, barbels, filaments, hanging strands) into the skull/body with a root (IW-99d).
        val field = sculpture?.field
        val pts = d.points.toMutableList()
        val rootEnd = if (isCreature && sculpture != null && pts.size >= 3) {
            seatCreatureStrandRoot(pts, d.radius, sculpture, side)
        } else -1
        val adjControl = FloatArray(pts.size * 3) { pts[it / 3].axis(it % 3) }
        val anchorTol = max(d.radius * 3.5f, 0.14f)
        val startSdf = field?.sample(pts.first().x, pts.first().y, pts.first().z * side) ?: 1f
        val endSdf = field?.sample(pts.last().x, pts.last().y, pts.last().z * side) ?: 1f
        val bothAnchored = startSdf < anchorTol && endSdf < anchorTol
        val evenThickness = !isCreature || (bothAnchored && rootEnd < 0)
        val baseR = if (!isCreature) max(d.radius, 0.015f) else d.radius
        Curve.sample(adjControl, steps)?.let { path ->
            if (evenThickness) {
                Curve.tube(out, path, q.tubeSides) { baseR }
            } else if (rootEnd == 0) {
                Curve.tube(out, path, q.tubeSides) { u -> rootedStrandRadius(baseR, u) }
            } else if (rootEnd == pts.lastIndex) {
                Curve.tube(out, path, q.tubeSides) { u -> rootedStrandRadius(baseR, 1f - u) }
            } else if (endSdf + 0.04f < startSdf) {
                Curve.tube(out, path, q.tubeSides) { u -> baseR * (0.34f + 0.66f * u) }
            } else {
                Curve.tube(out, path, q.tubeSides) { u -> baseR * (1f - 0.66f * u) }
            }
        }
    }

    /** Tapered profile for a rooted strand (whisker/barbel/filament): flared root seat tapering to a crisp tip. */
    private fun rootedStrandRadius(baseR: Float, uFromRoot: Float): Float {
        val flare = 1f + 0.34f * (1f - (uFromRoot / 0.16f).coerceIn(0f, 1f))
        return baseR * (1f - 0.74f * uFromRoot) * flare
    }

    /**
     * Marches from `(wx, wy, wz)` inward into [sculpture] until `field <= -embed` (within `maxDist`).
     * Handles roots starting outside the narrow SDF pad (`field == 1f`) or skimming curved surfaces by
     * falling back to the nearest vertex on [sculpture]'s extracted mesh and stepping strictly inward (IW-99d).
     */
    private fun marchIntoSurface(
        wx: Float, wy: Float, wz: Float,
        inTx: Float, inTy: Float, inTz: Float,
        sculpture: Sculpture,
        embed: Float,
        maxDist: Float,
        normalWeight: Float = 0.68f,
    ): P3? {
        val field = sculpture.field
        val startSdf = field.sample(wx, wy, wz)
        if (startSdf <= -embed) return P3(wx, wy, wz)

        fun nearestMeshPoint(px: Float, py: Float, pz: Float, limit: Float): FloatArray? {
            val mp = sculpture.mesh.positions
            val mn = sculpture.mesh.normals
            var bestIdx = -1
            var bestD2 = limit * limit
            for (i in mp.indices step 3) {
                val dx = mp[i] - px; val dy = mp[i + 1] - py; val dz = mp[i + 2] - pz
                val d2 = dx * dx + dy * dy + dz * dz
                if (d2 < bestD2) { bestD2 = d2; bestIdx = i }
            }
            if (bestIdx < 0) return null
            return floatArrayOf(mp[bestIdx], mp[bestIdx + 1], mp[bestIdx + 2], mn[bestIdx], mn[bestIdx + 1], mn[bestIdx + 2])
        }

        // First try smooth SDF-gradient march when already inside the filled SDF band.
        if (startSdf < 0.9f) {
            val step = 0.012f
            val maxSteps = (maxDist / step).toInt().coerceAtLeast(1)
            var qx = wx; var qy = wy; var qz = wz
            var curSdf = startSdf
            for (st in 1..maxSteps) {
                if (curSdf >= 0.9f) break
                val e = max(field.step, 0.02f)
                val gx = field.sample(qx + e, qy, qz) - field.sample(qx - e, qy, qz)
                val gy = field.sample(qx, qy + e, qz) - field.sample(qx, qy - e, qz)
                val gz = field.sample(qx, qy, qz + e) - field.sample(qx, qy, qz - e)
                val gl = sqrt(gx * gx + gy * gy + gz * gz)
                val dir = if (gl > 1e-4f) {
                    val inNx = -gx / gl; val inNy = -gy / gl; val inNz = -gz / gl
                    val dot = inNx * inTx + inNy * inTy + inNz * inTz
                    if (dot > -0.20f) {
                        val tw = 1f - normalWeight
                        unit(P3(inNx * normalWeight + inTx * tw, inNy * normalWeight + inTy * tw, inNz * normalWeight + inTz * tw))
                    } else {
                        P3(inNx, inNy, inNz)
                    }
                } else {
                    P3(inTx, inTy, inTz)
                }
                qx += dir.x * step; qy += dir.y * step; qz += dir.z * step
                curSdf = field.sample(qx, qy, qz)
                if (curSdf <= -embed) return P3(qx, qy, qz)
            }
        }

        // Fallback (outside narrow SDF pad or tangential skim): snap to nearest mesh vertex within maxDist
        // and march straight along its inward normal until strictly embedded inside the sculpture SDF.
        val hit = nearestMeshPoint(wx, wy, wz, maxDist) ?: return null
        val vx = hit[0]; val vy = hit[1]; val vz = hit[2]
        val fn = fieldNormal(field, vx, vy, vz)
        val nDot = fn.x * hit[3] + fn.y * hit[4] + fn.z * hit[5]
        val outN = if (nDot > 0.25f) fn else unit(P3(hit[3], hit[4], hit[5]))
        var bestX = vx; var bestY = vy; var bestZ = vz
        var bestSdf = field.sample(vx, vy, vz)
        val maxIn = max(embed * 2.4f, 0.09f)
        val inStep = 0.008f
        var d = inStep
        while (d <= maxIn) {
            val px = vx - outN.x * d; val py = vy - outN.y * d; val pz = vz - outN.z * d
            val s = field.sample(px, py, pz)
            if (s < bestSdf) { bestSdf = s; bestX = px; bestY = py; bestZ = pz }
            if (s <= -embed) return P3(px, py, pz)
            d += inStep
        }
        return if (bestSdf <= -0.012f) P3(bestX, bestY, bestZ) else null
    }

    /**
     * Seats the body-facing end of a single-ended creature strand (whisker, barbel, feeler, hanging strand)
     * inside the sculpture SDF so it grows from a root rather than floating off the head/body (IW-99d).
     * Returns the rooted endpoint index (`0` or `pts.lastIndex`), or `-1` when both ends are anchored or far away.
     */
    private fun seatCreatureStrandRoot(pts: MutableList<P3>, radius: Float, sculpture: Sculpture, side: Float): Int {
        val field = sculpture.field
        val p0 = pts.first()
        val pLast = pts.last()
        val s0 = field.sample(p0.x, p0.y, p0.z * side)
        val s1 = field.sample(pLast.x, pLast.y, pLast.z * side)
        val bothTol = 0.015f
        if (s0 <= bothTol && s1 <= bothTol) return -1
        val embed = max(radius * 1.4f, 0.028f).coerceAtMost(0.085f)
        val order = if (s1 + 0.05f < s0) intArrayOf(pts.lastIndex, 0) else intArrayOf(0, pts.lastIndex)
        for (rootIdx in order) {
            val root = pts[rootIdx]
            val nbr = pts[if (rootIdx == 0) 1 else pts.lastIndex - 1]
            val wx = root.x; val wy = root.y; val wz = root.z * side
            val tx = wx - nbr.x; val ty = wy - nbr.y; val tz = wz - nbr.z * side
            val tl = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-5f)
            val seated = marchIntoSurface(wx, wy, wz, tx / tl, ty / tl, tz / tl, sculpture, embed, maxDist = 0.38f, normalWeight = 0.68f)
            if (seated != null) {
                pts[rootIdx] = P3(seated.x, seated.y, seated.z * side)
                return rootIdx
            }
        }
        return -1
    }

    /** Seats an unwebbed creature fan (ear, crest, mane, tuft) into the sculpture SDF with a recessed root (IW-99d). */
    private fun seatFanRoot(root: P3, tips: List<P3>, width: Float, sculpture: Sculpture, side: Float): Pair<P3, Boolean> {
        val wx = root.x; val wy = root.y; val wz = root.z * side
        val embed = (width * 0.30f).coerceIn(0.036f, 0.11f)
        var ox = 0f; var oy = 0f; var oz = 0f
        for (t in tips) { ox += t.x - root.x; oy += t.y - root.y; oz += (t.z - root.z) * side }
        val ol = sqrt(ox * ox + oy * oy + oz * oz).coerceAtLeast(1e-5f)
        val seated = marchIntoSurface(wx, wy, wz, -ox / ol, -oy / ol, -oz / ol, sculpture, embed, maxDist = 0.44f, normalWeight = 0.70f)
        return if (seated != null) P3(seated.x, seated.y, seated.z * side) to true else root to false
    }

    /** Seats a creature spike (horn, crest spine, ear cone) into the sculpture SDF with a recessed root (IW-99d). */
    private fun seatSpikeRoot(d: Spike, sculpture: Sculpture, side: Float): Spike {
        val wx = d.base.x; val wy = d.base.y; val wz = d.base.z * side
        val embed = max(d.radius * 0.55f, 0.032f).coerceAtMost(0.10f)
        val tx = wx - d.tip.x; val ty = wy - d.tip.y; val tz = wz - d.tip.z * side
        val tl = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-5f)
        val seated = marchIntoSurface(wx, wy, wz, tx / tl, ty / tl, tz / tl, sculpture, embed, maxDist = 0.40f, normalWeight = 0.60f)
        return if (seated != null) {
            Spike(P3(seated.x, seated.y, seated.z * side), d.tip, d.radius * 1.12f, d.color, d.mirror)
        } else d
    }

    /**
     * Detects facial brows (short open curves directly above an eye) and facial mouths (open curves across the
     * midline below the eyes), shapes them with [lifeTemper], conforms every sampled point directly onto the
     * skull SDF so nothing floats, and tapers both ends cleanly into the skin (IW-81).
     */
    private fun tryEmitFacialLine(
        out: MeshBuffer,
        d: Line,
        q: Quality,
        field: SculptField,
        side: Float,
        ff: FaceFrame,
        lt: LifeTemper,
    ): Boolean {
        val pts = d.points
        val p0 = pts.first(); val pLast = pts.last()
        val pMid = pts[pts.size / 2]
        val chord = distP3(p0, pLast)
        val midWorld = P3(pMid.x, pMid.y, pMid.z * side)

        // 1. Facial brow: short horizontal curve (3..5 points) directly above one of the eyes.
        val chordDx = pLast.x - p0.x; val chordDy = pLast.y - p0.y; val chordDz = (pLast.z - p0.z) * side
        val chordLat = abs(chordDx * ff.rightX + chordDy * ff.rightY + chordDz * ff.rightZ)
        val chordFwd = abs(chordDx * ff.fwdX + chordDy * ff.fwdY + chordDz * ff.fwdZ)
        if (pts.size in 3..5 && chord < max(ff.maxEyeR * 5.2f, 0.56f) && chordLat > chordFwd * 0.75f) {
            var bestEyeIdx = -1; var bestEyeDist = Float.MAX_VALUE
            for (ei in ff.eyeCenters.indices) {
                val ec = ff.eyeCenters[ei]
                val er = ff.eyeRadii[ei]
                val dx = midWorld.x - ec.x; val dy = midWorld.y - ec.y; val dz = midWorld.z - ec.z
                val up = dx * ff.upX + dy * ff.upY + dz * ff.upZ
                val lat = abs(dx * ff.rightX + dy * ff.rightY + dz * ff.rightZ)
                val fwd = abs(dx * ff.fwdX + dy * ff.fwdY + dz * ff.fwdZ)
                if (up in (er * 0.45f)..(er * 3.1f) && lat < er * 1.9f && fwd < er * 2.6f) {
                    val dd = sqrt(dx * dx + dy * dy + dz * dz)
                    if (dd < bestEyeDist) { bestEyeDist = dd; bestEyeIdx = ei }
                }
            }
            if (bestEyeIdx >= 0) {
                val er = ff.eyeRadii[bestEyeIdx]
                // Determine which endpoint is closer to the nose bridge (inner) vs temple (outer).
                val d0Mid = distP3(P3(p0.x, p0.y, p0.z * side), P3(ff.midX, ff.midY, ff.midZ))
                val d1Mid = distP3(P3(pLast.x, pLast.y, pLast.z * side), P3(ff.midX, ff.midY, ff.midZ))
                val startIsInner = d0Mid <= d1Mid
                val proud = lt.anger.coerceIn(0f, 1f)
                val shy = lt.fear.coerceIn(0f, 1f)
                val merry = lt.play.coerceIn(0f, 1f)
                val innerShift = (-proud * 0.44f + shy * 0.36f + merry * 0.08f) * er
                val midShift = (-proud * 0.16f + shy * 0.14f + merry * 0.24f) * er
                val outerShift = (proud * 0.18f - shy * 0.22f + merry * 0.16f) * er

                val shaped = FloatArray(pts.size * 3)
                for (i in pts.indices) {
                    val t = if (pts.size <= 1) 0.5f else i.toFloat() / (pts.size - 1)
                    val s = if (startIsInner) t else (1f - t) // 0 = inner, 1 = outer
                    val shiftUp = if (s < 0.5f) {
                        val u = s * 2f; innerShift + (midShift - innerShift) * u
                    } else {
                        val u = (s - 0.5f) * 2f; midShift + (outerShift - midShift) * u
                    }
                    shaped[i * 3] = pts[i].x + ff.upX * shiftUp
                    shaped[i * 3 + 1] = pts[i].y + ff.upY * shiftUp
                    shaped[i * 3 + 2] = pts[i].z + ff.upZ * shiftUp * side
                }
                val baseR = min(d.radius * 0.72f, er * 0.22f).coerceAtLeast(0.008f)
                val sampled = Curve.sample(shaped, max(12, lineSteps(d, q))) ?: return false
                conformCurveToSkull(sampled, field, side, proudOffset = baseR * 0.26f)
                Curve.tube(out, sampled, q.tubeSides) { u ->
                    val arch = sin(u * PI).toFloat().coerceAtLeast(0f).pow(0.65f)
                    baseR * (0.22f + 0.78f * arch)
                }
                return true
            }
        }

        // 2. Facial mouth: unmirrored horizontal open curve (3..7 points) below the eyes spanning the midline near the face.
        if (!d.mirror && pts.size in 3..7 && chord < max(ff.spread * 2.5f, 1.15f) && chordLat > chordFwd * 0.9f) {
            val dx = midWorld.x - ff.midX; val dy = midWorld.y - ff.midY; val dz = midWorld.z - ff.midZ
            val up = dx * ff.upX + dy * ff.upY + dz * ff.upZ
            val lat = abs(dx * ff.rightX + dy * ff.rightY + dz * ff.rightZ)
            val isMouth = d.tag == "mouth" || (
                ff.eyeCenters.size >= 2 &&
                    up < -ff.maxEyeR * 0.55f &&
                    up > -max(ff.spread * 1.55f, 0.78f) &&
                    lat < max(ff.spread * 0.48f, 0.20f) &&
                    field.sample(midWorld.x, midWorld.y, midWorld.z) < 0.22f
                )
            if (isMouth) {
                val er = ff.maxEyeR
                val merry = lt.play.coerceIn(0f, 1f)
                val proud = lt.anger.coerceIn(0f, 1f)
                val shy = lt.fear.coerceIn(0f, 1f)
                // Gentle temper inflection at the mouth corners (smile for merry, calm/firm for proud, soft for shy).
                val cornerLift = ((merry - 0.35f) * 0.34f - (proud - 0.20f) * 0.30f - (shy - 0.35f) * 0.10f) * er
                val shaped = FloatArray(pts.size * 3)
                for (i in pts.indices) {
                    val t = if (pts.size <= 1) 0.5f else i.toFloat() / (pts.size - 1)
                    val endness = abs(t * 2f - 1f)
                    val lift = cornerLift * endness * endness
                    shaped[i * 3] = pts[i].x + ff.upX * lift
                    shaped[i * 3 + 1] = pts[i].y + ff.upY * lift
                    shaped[i * 3 + 2] = pts[i].z + ff.upZ * lift * side
                }
                val baseR = min(d.radius * 0.62f, max(er * 0.23f, 0.012f)).coerceAtLeast(0.008f)
                val sampled = Curve.sample(shaped, max(14, lineSteps(d, q))) ?: return false
                conformCurveToSkull(sampled, field, side, proudOffset = baseR * 0.36f)
                Curve.tube(out, sampled, q.tubeSides) { u ->
                    val arch = sin(u * PI).toFloat().coerceAtLeast(0f).pow(0.60f)
                    baseR * (0.18f + 0.82f * arch)
                }
                return true
            }
        }
        return false
    }

    /** Pulls every point of a sampled facial curve snugly onto the skull SDF (`field == proudOffset`) so nothing floats. */
    private fun conformCurveToSkull(path: FloatArray, field: SculptField, side: Float, proudOffset: Float) {
        for (i in path.indices step 3) {
            var px = path[i]; var py = path[i + 1]; var pz = path[i + 2] * side
            repeat(3) {
                val sd = field.sample(px, py, pz) - proudOffset
                if (abs(sd) > 0.28f) return@repeat
                val n = fieldNormal(field, px, py, pz)
                px -= n.x * sd; py -= n.y * sd; pz -= n.z * sd
            }
            path[i] = px; path[i + 1] = py; path[i + 2] = pz * side
        }
    }

    private fun anchorLineEnd(
        end: P3, dir: P3, self: Line, sculpture: Sculpture?, side: Float,
        closedLoops: List<Line>, webbedFans: List<Fan>,
    ): P3 {
        // 1. Snap near-miss endpoint onto a closed loop (e.g. bicycle spoke -> wheel rim).
        var bestLoopPt: P3? = null
        var bestLoopD = 0.14f
        for (loop in closedLoops) {
            if (loop === self) continue
            for (i in 0 until loop.points.size - 1) {
                val p0 = loop.points[i]; val p1 = loop.points[i + 1]
                val q = closestPointOnSeg(end, p0, p1)
                val dist = distP3(end, q)
                if (dist in 0.005f..bestLoopD) {
                    val dot = (q.x - end.x) * dir.x + (q.y - end.y) * dir.y + (q.z - end.z) * dir.z
                    if (dot > -0.02f) { bestLoopD = dist; bestLoopPt = q }
                }
            }
        }
        if (bestLoopPt != null) return bestLoopPt

        // 2. Extend slightly along ray into sculpture if just shy of contact.
        val field = sculpture?.field
        if (field != null && field.sample(end.x, end.y, end.z * side) > 0.005f) {
            for (step in 1..12) {
                val t = step * 0.01f
                val px = end.x + dir.x * t; val py = end.y + dir.y * t; val pz = end.z + dir.z * t
                if (field.sample(px, py, pz * side) <= 0f) {
                    return P3(px + dir.x * 0.01f, py + dir.y * 0.01f, pz + dir.z * 0.01f)
                }
            }
        }

        // 3. Extend upward-pointing strut ray until it meets a webbed radial canopy rib above it.
        if (dir.y > 0.08f) {
            for (fan in webbedFans) {
                if (!isRadialFan(fan.root, fan.tips)) continue
                val domeAxis = Web.radialArchAxis(fan.root, fan.tips)
                var bestHit: P3? = null
                var bestErr = 0.08f
                for (tip in fan.tips) {
                    val vx = tip.x - fan.root.x; val vy = tip.y - fan.root.y; val vz = tip.z - fan.root.z
                    val len = max(sqrt(vx * vx + vy * vy + vz * vz), 1e-4f)
                    val archDir = Web.ribArchVector(P3(vx, vy, vz), len, true, domeAxis)
                    for (k in 2..18) {
                        val u = k / 20f
                        val arch = sin(u * PI).toFloat() * len * 0.13f
                        val rx = fan.root.x + vx * u + archDir.x * arch
                        val ry = fan.root.y + vy * u + archDir.y * arch
                        val rz = fan.root.z + vz * u + archDir.z * arch
                        val tRay = (rx - end.x) * dir.x + (ry - end.y) * dir.y + (rz - end.z) * dir.z
                        if (tRay !in 0.02f..0.60f) continue
                        val px = end.x + dir.x * tRay; val py = end.y + dir.y * tRay; val pz = end.z + dir.z * tRay
                        val err = sqrt((rx - px) * (rx - px) + (ry - py) * (ry - py) + (rz - pz) * (rz - pz))
                        if (err < bestErr) { bestErr = err; bestHit = P3(rx, ry, rz) }
                    }
                }
                if (bestHit != null) return bestHit
            }
        }
        return end
    }

    private fun distP3(a: P3, b: P3): Float {
        val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun closestPointOnSeg(p: P3, a: P3, b: P3): P3 {
        val dx = b.x - a.x; val dy = b.y - a.y; val dz = b.z - a.z
        val l2 = dx * dx + dy * dy + dz * dz
        val t = if (l2 < 1e-8f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy + (p.z - a.z) * dz) / l2).coerceIn(0f, 1f)
        return P3(a.x + dx * t, a.y + dy * t, a.z + dz * t)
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

    /** Forward-turned living gaze pole for an eye in the `+z` build frame (IW-86 / IW-90). */
    private fun eyePole(look: P3, frontX: Float, frontZ: Float): P3 {
        var pole = unit(look)
        val hasFront = frontX * frontX + frontZ * frontZ > 0.25f
        if (hasFront) {
            val origFwdDot = pole.x * frontX + pole.z * frontZ
            if (origFwdDot < 0.86f && origFwdDot > -0.25f) {
                val sideAmt = (1f - origFwdDot.coerceIn(0f, 0.86f) / 0.86f)
                val turn = 0.70f * sideAmt + 0.16f
                pole = unit(P3(pole.x + frontX * turn, pole.y * (1f - sideAmt * 0.30f), pole.z + frontZ * turn))
            } else if (origFwdDot >= 0.86f) {
                pole = unit(P3(pole.x * 0.86f + frontX * 0.14f, pole.y, pole.z * 0.86f + frontZ * 0.14f))
            }
        }
        return pole
    }

    /** Scaled eyeball visual radius shared between clearance settling and mesh emission (IW-90). */
    private fun eyeVisualRadius(d: Eye, center: P3): Float {
        val eyeScale = when {
            d.radius <= 0.10f -> 1.40f
            else -> (1.40f - (d.radius - 0.10f) * 6.5f).coerceAtLeast(1.12f)
        }
        val scaled = d.radius * eyeScale
        return if (d.mirror && abs(center.z) > 0.02f) {
            min(scaled, max(d.radius * 1.18f, abs(center.z) * 0.76f))
        } else scaled
    }

    /** Temper-shaped resting lid arch angles (upper, lower) in degrees, always leaving >= 82% of the iris open (IW-90). */
    private fun eyeLidArches(temper: Temper, lifeTemper: LifeTemper): Pair<Float, Float> {
        val proud = max(lifeTemper.anger, if (temper == Temper.FIERCE) 0.85f else 0f).coerceIn(0f, 1f)
        val shy = max(lifeTemper.fear, if (temper == Temper.SHY) 0.80f else 0f).coerceIn(0f, 1f)
        val merry = max(lifeTemper.play, if (temper == Temper.FRIENDLY) 0.80f else 0f).coerceIn(0f, 1f)
        val upper = (39.0f - 5.5f * proud + 2.5f * shy + 1.0f * merry).coerceIn(33.5f, 43.5f)
        val lower = (58.5f - 7.0f * merry - 3.5f * proud + 2.5f * shy).coerceIn(49f, 63f)
        return upper to lower
    }

    /**
     * Ensures no head skin (brow, cheek, bridge, snout, or asymmetric neighbouring disc) ever covers an eye's iris
     * at rest, and balances paired eyes so left and right show the same iris share from front / 45° side view (IW-90).
     */
    private fun resolveEyeCenters(
        details: List<Detail>,
        sculpture: Sculpture,
        frontX: Float,
        frontZ: Float,
        temper: Temper,
        lifeTemper: LifeTemper,
        faceFrame: FaceFrame?,
        pairFaceFwd: P3? = null,
    ): Map<Pair<Eye, Float>, P3> {
        val out = LinkedHashMap<Pair<Eye, Float>, P3>()
        val fl = sqrt(frontX * frontX + frontZ * frontZ).coerceAtLeast(1e-5f)
        val fxN = frontX / fl; val fzN = frontZ / fl
        val (upperArch, lowerArch) = eyeLidArches(temper, lifeTemper)
        val proud = max(lifeTemper.anger, if (temper == Temper.FIERCE) 0.85f else 0f).coerceIn(0f, 1f)
        val shy = max(lifeTemper.fear, if (temper == Temper.SHY) 0.80f else 0f).coerceIn(0f, 1f)
        val merry = max(lifeTemper.play, if (temper == Temper.FRIENDLY) 0.80f else 0f).coerceIn(0f, 1f)
        val curious = lifeTemper.curiosity.coerceIn(0f, 1f)
        val field = sculpture.field
        val marchStep = max(field.step * 0.45f, 0.015f)
        val skinMargin = 0.002f

        class EyeEval(
            val key: Pair<Eye, Float>,
            val d: Eye,
            val side: Float,
            val base: P3,
            var center: P3,
            val pole: P3,
            val right: P3,
            val up: P3,
            val r: Float,
            val gazeIn: Float,
            val gazeUp: Float,
            val view: P3,
            val surfNormal: P3,
            var totalVis: Float = 1f,
            var unliddedClear: Float = 1f,
            var minSdf: Float = 1f,
        )

        fun evalClearance(e: EyeEval, c: P3): FloatArray {
            var total = 0; var unlidded = 0; var clear = 0
            var minSdf = Float.MAX_VALUE
            val reach = max(e.r * 6.5f, 0.65f)
            var gi = -4
            while (gi <= 4) {
                var gj = -4
                while (gj <= 4) {
                    val gx = gi * 0.165f; val gy = gj * 0.165f
                    if (gx * gx + gy * gy <= 0.67f * 0.67f) {
                        val lx = gx + e.gazeIn; val ly = gy + e.gazeUp
                        val l2 = lx * lx + ly * ly
                        if (l2 < 0.94f) {
                            total++
                            val cosA = sqrt(1f - l2)
                            val thetaDeg = (acos(cosA.coerceIn(-1f, 1f)) * 180.0 / PI).toFloat()
                            var phiDeg = (atan2(ly, lx) * 180.0 / PI).toFloat()
                            if (phiDeg < -6f) phiDeg += 360f
                            val inLid = if (phiDeg in -6f..186f) {
                                val uf = (phiDeg + 6f) / 192f
                                val arch = sin(uf * PI).toFloat()
                                val lidTheta = 64f + (upperArch - 64f) * arch
                                thetaDeg >= lidTheta - 1.5f
                            } else {
                                val uf = ((phiDeg - 186f) / 168f).coerceIn(0f, 1f)
                                val arch = sin(uf * PI).toFloat()
                                val lidTheta = 66f + (lowerArch - 66f) * arch
                                thetaDeg >= lidTheta - 1.5f
                            }
                            if (!inLid) {
                                unlidded++
                                val nx = e.pole.x * cosA + e.right.x * lx + e.up.x * ly
                                val ny = e.pole.y * cosA + e.right.y * lx + e.up.y * ly
                                val nz = e.pole.z * cosA + e.right.z * lx + e.up.z * ly
                                val px = c.x + nx * e.r
                                val py = c.y + ny * e.r
                                val pz = c.z + nz * e.r
                                val sdf = field.sample(px, py, pz * e.side)
                                if (sdf < minSdf) minSdf = sdf
                                var ok = sdf >= skinMargin && (nx * e.view.x + ny * e.view.y + nz * e.view.z) > 0.04f
                                if (ok) {
                                    var t = marchStep
                                    while (t <= reach) {
                                        if (field.sample(px + e.view.x * t, py + e.view.y * t, (pz + e.view.z * t) * e.side) < 0.004f) {
                                            ok = false; break
                                        }
                                        t += marchStep
                                    }
                                }
                                if (ok) clear++
                            }
                        }
                    }
                    gj++
                }
                gi++
            }
            val tVis = if (total > 0) clear.toFloat() / total else 1f
            val uVis = if (unlidded > 0) clear.toFloat() / unlidded else 1f
            return floatArrayOf(tVis, uVis, if (minSdf == Float.MAX_VALUE) 1f else minSdf)
        }

        fun surfaceNormalAt(c: P3, side: Float, fallback: P3): P3 {
            val h = max(field.step * 0.5f, 0.015f)
            val gx = field.sample(c.x + h, c.y, c.z * side) - field.sample(c.x - h, c.y, c.z * side)
            val gy = field.sample(c.x, c.y + h, c.z * side) - field.sample(c.x, c.y - h, c.z * side)
            val gz = (field.sample(c.x, c.y, (c.z + h) * side) - field.sample(c.x, c.y, (c.z - h) * side))
            val gl = sqrt(gx * gx + gy * gy + gz * gz)
            return if (gl > 1e-5f) P3(gx / gl, gy / gl, gz / gl) else fallback
        }

        val evals = ArrayList<EyeEval>()
        for (d in details) if (d is Eye) {
            for (side in if (d.mirror) MIRRORED else SINGLE) {
                val base = settle(d, sculpture, side)
                val effFx = pairFaceFwd?.x ?: fxN
                val effFzS = (pairFaceFwd?.z ?: fzN) * side
                val origLook = unit(d.look)
                val origFwdDot = origLook.x * effFx + origLook.z * effFzS
                val pole = eyePole(d.look, effFx, effFzS)
                val a = unit(if (abs(pole.y) < 0.9f) cross(Y, pole) else cross(X, pole))
                val b = cross(pole, a)
                val innerSign = if (faceFrame != null && faceFrame.eyeCenters.size >= 2) {
                    val tx = faceFrame.midX - base.x; val ty = faceFrame.midY - base.y; val tz = faceFrame.midZ * side - base.z
                    if (tx * a.x + ty * a.y + tz * a.z >= 0f) 1f else -1f
                } else {
                    if (base.z * a.z <= 0f) 1f else -1f
                }
                val sideTurnBonus = (1f - origFwdDot.coerceIn(0f, 1f)) * 0.12f
                val gazeIn = (0.045f + 0.035f * curious + sideTurnBonus) * innerSign
                val gazeUp = (0.025f * proud - 0.045f * shy + 0.015f * merry)
                val r = eyeVisualRadius(d, base)
                val view = if (pairFaceFwd != null) {
                    P3(pairFaceFwd.x, 0f, pairFaceFwd.z * side)
                } else if (origFwdDot < 0.72f) {
                    val c45 = 0.70710678f
                    val vA = P3(fxN * c45 - effFzS * c45, 0f, fxN * c45 + effFzS * c45)
                    val vB = P3(fxN * c45 + effFzS * c45, 0f, -fxN * c45 + effFzS * c45)
                    if (vA.x * origLook.x + vA.z * origLook.z >= vB.x * origLook.x + vB.z * origLook.z) vA else vB
                } else {
                    P3(effFx, 0f, effFzS)
                }
                val sn = surfaceNormalAt(base, side, pole)
                val ev = EyeEval(d to side, d, side, base, base, pole, a, b, r, gazeIn, gazeUp, view, sn)
                val init = evalClearance(ev, base)
                ev.totalVis = init[0]; ev.unliddedClear = init[1]; ev.minSdf = init[2]

                // Only shift an eye outward when head skin actually covers part of its unlidded iris (never pop already-clear eyes).
                if (ev.unliddedClear < 0.92f || ev.totalVis < 0.76f) {
                    val dirs = listOf(
                        unit(P3(pole.x * 0.65f + sn.x * 0.35f, pole.y * 0.65f + sn.y * 0.35f, pole.z * 0.65f + sn.z * 0.35f)),
                        unit(P3(view.x * 0.60f + pole.x * 0.40f, view.y * 0.60f + pole.y * 0.40f, view.z * 0.60f + pole.z * 0.40f)),
                        view,
                    )
                    var bestC = base
                    var bestScore = ev.unliddedClear * 2f + ev.totalVis
                    var bestInit = init
                    var done = false
                    for (dir in dirs) {
                        if (done) break
                        var s = 0.006f
                        val maxS = r * 1.05f
                        while (s <= maxS) {
                            val cand = P3(base.x + dir.x * s, base.y + dir.y * s, base.z + dir.z * s)
                            // Keep eyeball back hemisphere anchored inside the head so the eye never floats.
                            val backSdf = field.sample(cand.x - dir.x * r * 0.80f, cand.y - dir.y * r * 0.80f, (cand.z - dir.z * r * 0.80f) * side)
                            if (s > r * 0.42f && backSdf > 0.02f) break
                            val res = evalClearance(ev, cand)
                            val score = res[1] * 2f + res[0]
                            if (score > bestScore + 0.005f) {
                                bestScore = score; bestC = cand; bestInit = res
                            }
                            if (res[1] >= 0.94f && res[0] >= 0.78f) {
                                bestC = cand; bestInit = res; done = true; break
                            }
                            s += 0.006f
                        }
                    }
                    ev.center = bestC
                    ev.totalVis = bestInit[0]; ev.unliddedClear = bestInit[1]; ev.minSdf = bestInit[2]
                }
                evals += ev
            }
        }

        // Balance paired eyes so both eyes of a pair show the same iris share (within 5%).
        if (evals.size == 2 && max(evals[0].r, evals[1].r) <= min(evals[0].r, evals[1].r) * 1.5f) {
            val a = evals[0]; val b = evals[1]
            if (abs(a.totalVis - b.totalVis) > 0.04f) {
                val lower = if (a.totalVis < b.totalVis) a else b
                val targetVis = max(a.totalVis, b.totalVis) - 0.03f
                val dirs = listOf(lower.view, lower.pole, lower.surfNormal)
                var bestC = lower.center
                var bestVis = lower.totalVis
                for (dir in dirs) {
                    var s = 0.008f
                    while (s <= lower.r * 0.75f) {
                        val cand = P3(lower.center.x + dir.x * s, lower.center.y + dir.y * s, lower.center.z + dir.z * s)
                        val backSdf = field.sample(cand.x - dir.x * lower.r * 0.88f, cand.y - dir.y * lower.r * 0.88f, (cand.z - dir.z * lower.r * 0.88f) * lower.side)
                        if (backSdf > 0.025f) break
                        val res = evalClearance(lower, cand)
                        if (res[0] > bestVis + 0.005f) { bestVis = res[0]; bestC = cand }
                        if (res[0] >= targetVis) break
                        s += 0.008f
                    }
                    if (bestVis >= targetVis) break
                }
                lower.center = bestC
                lower.totalVis = bestVis
            }
        }

        for (ev in evals) out[ev.key] = ev.center
        return out
    }

    /**
     * Expressive eye with resting-on-iris upper lid, focused gaze direction, and asymmetric brow/lid mood driven by
     * [lifeTemper] (shy, proud/stern, merry, calm/curious) so eyes never stare blankly (IW-65 / IW-81).
     * Emits front pole first and back pole last so `(first + last) / 2 == center`.
     */
    private fun eye(
        out: MeshBuffer, d: Eye, center: P3, q: Quality, skinTint: Int, temper: Temper,
        lifeTemper: LifeTemper, side: Float, frontX: Float, frontZ: Float, faceFrame: FaceFrame?, person: Boolean,
    ): EyePart {
        val origLook = unit(d.look)
        val hasFront = frontX * frontX + frontZ * frontZ > 0.25f
        val origFwdDot = if (hasFront) origLook.x * frontX + origLook.z * frontZ else 1f
        val pole = eyePole(d.look, frontX, frontZ)
        // Right-handed eye frame: a = right (horizontal across eye), b = up (vertical), pole = look.
        val a = unit(if (abs(pole.y) < 0.9f) cross(Y, pole) else cross(X, pole))
        val b = cross(pole, a)

        // Which horizontal direction (`+a` or `-a`) points toward the nose bridge (inner corner) vs temple (outer corner).
        val innerSign = if (faceFrame != null && faceFrame.eyeCenters.size >= 2) {
            val tx = faceFrame.midX - center.x; val ty = faceFrame.midY - center.y; // The eye is built on the +z side and reflected afterwards, so the middle of the face is taken there too.
            val tz = faceFrame.midZ * side - center.z
            if (tx * a.x + ty * a.y + tz * a.z >= 0f) 1f else -1f
        } else {
            if (center.z * a.z <= 0f) 1f else -1f
        }

        // Temper axes (0..1) driving lid rest height, inner/outer slant, smiling lower lid, pupil shape, and gaze poise.
        val proud = max(lifeTemper.anger, if (temper == Temper.FIERCE) 0.85f else 0f).coerceIn(0f, 1f)
        val shy = max(lifeTemper.fear, if (temper == Temper.SHY) 0.80f else 0f).coerceIn(0f, 1f)
        val merry = max(lifeTemper.play, if (temper == Temper.FRIENDLY) 0.80f else 0f).coerceIn(0f, 1f)
        val curious = lifeTemper.curiosity.coerceIn(0f, 1f)

        // Subtle resting gaze direction inside the socket (gives focus & forward contact even on side-set eyes, IW-86).
        val sideTurnBonus = (1f - origFwdDot.coerceIn(0f, 1f)) * 0.12f
        val gazeInward = (0.045f + 0.035f * curious + sideTurnBonus) * innerSign
        val gazeUp = (0.025f * proud - 0.045f * shy + 0.015f * merry)

        val r = eyeVisualRadius(d, center)
        val angles = q.eyeAngles
        val sides = q.eyeSides

        val irisRgb = contrastingIris(d.color, skinTint)
        val irBase = irisRgb[0]; val igBase = irisRgb[1]; val ibBase = irisRgb[2]
        val skinR = ((skinTint shr 16) and 255) / 255f
        val skinG = ((skinTint shr 8) and 255) / 255f
        val skinB = (skinTint and 255) / 255f

        // An animal's iris fills the opening; its pupil is wide in calm and narrow in fright. A person's stays small.
        val iris = if (person) 0.72f else 0.95f
        val pupilRx = if (person) (0.28f - 0.11f * proud + 0.08f * shy + 0.02f * merry).coerceIn(0.16f, 0.37f) else
            (0.56f - 0.30f * shy - 0.22f * proud).coerceIn(0.24f, 0.56f)
        val pupilRy = if (person) (0.32f + 0.11f * proud + 0.05f * shy + 0.01f * merry).coerceIn(0.28f, 0.44f) else
            (0.58f - 0.06f * shy).coerceIn(0.50f, 0.58f)
        // Deeper than the pigment alone, so that a large iris glows and does not glare.
        val deep = if (person) 1f else 0.72f

        fun paintEyeballVertex(angleDeg: Float, phi: Float) {
            val radAngle = (angleDeg * PI / 180.0).toFloat()
            val sinA = sin(radAngle)
            val cosA = cos(radAngle)
            val lx = sinA * cos(phi)
            val ly = sinA * sin(phi)
            // Shift iris/pupil gently toward the resting gaze direction so eyes look somewhere with intention.
            val gx = lx - gazeInward
            val gy = ly - gazeUp
            val dist = if (cosA >= 0f) sqrt(gx * gx + gy * gy) else (2f - sinA)

            // Warm-ivory sclera with realistic upper-lid cast shadow across the top of the eye and subtle corner depth.
            val rimShade = 1f - smoothStep(0.68f, 1.05f, sinA) * 0.32f
            val topLidShade = 1f - smoothStep(0.06f, 0.52f, ly) * (0.42f + 0.14f * proud)
            val tearGlint = (1f - smoothStep(0.05f, 0.18f, abs(ly + 0.56f))) * (1f - smoothStep(0.18f, 0.48f, abs(lx))) * 0.14f
            var cr = (0.91f * rimShade * topLidShade + tearGlint).coerceIn(0f, 1f)
            var cg = (0.87f * rimShade * topLidShade + tearGlint).coerceIn(0f, 1f)
            var cb = (0.83f * rimShade * topLidShade + tearGlint).coerceIn(0f, 1f)
            if (!person) { cr = 0.075f; cg = 0.055f; cb = 0.050f }

            // Jewel-clear iris (~46 deg radius) framed by upper lid resting directly across its top rim (no staring halo!).
            val irisMask = 1f - smoothStep(iris - 0.04f, iris + 0.04f, dist)
            if (irisMask > 0.001f) {
                val limbal = smoothStep(iris - 0.17f, iris, dist)
                val innerGlow = 1f - smoothStep(0.24f, 0.56f, dist)
                val stria = 0.90f + 0.18f * sin(phi * 13f + cos(phi * 5f))
                val irisShade = (0.86f + 0.30f * innerGlow) * stria * (0.68f + 0.32f * topLidShade)
                var ir = (irBase * deep * irisShade + innerGlow * 0.08f).coerceIn(0f, 1f)
                var ig = (igBase * deep * irisShade + innerGlow * 0.06f).coerceIn(0f, 1f)
                var ib = (ibBase * deep * irisShade + innerGlow * 0.04f).coerceIn(0f, 1f)
                // Luminous wet crescent bounce in lower-opposite iris for moist depth.
                val bounceD = sqrt((gx - 0.14f) * (gx - 0.14f) + (gy + 0.24f) * (gy + 0.24f))
                val bounce = (1f - smoothStep(0.04f, 0.28f, bounceD)) * (0.40f + 0.12f * merry)
                ir = (ir + bounce).coerceIn(0f, 1f)
                ig = (ig + bounce * 0.96f).coerceIn(0f, 1f)
                ib = (ib + bounce * 0.88f).coerceIn(0f, 1f)
                // Clean dark ink limbal ring.
                ir += (0.040f - ir) * limbal * 0.90f
                ig += (0.036f - ig) * limbal * 0.90f
                ib += (0.048f - ib) * limbal * 0.90f
                cr += (ir - cr) * irisMask
                cg += (ig - cg) * irisMask
                cb += (ib - cb) * irisMask
            }

            // Shaped deep-ink pupil.
            if (cosA > 0f) {
                val pDist = sqrt((gx / pupilRx) * (gx / pupilRx) + (gy / pupilRy) * (gy / pupilRy))
                val pupil = 1f - smoothStep(0.84f, 1.04f, pDist)
                cr += (0.020f - cr) * pupil
                cg += (0.018f - cg) * pupil
                cb += (0.026f - cb) * pupil
            }
            out.color(cr.coerceIn(0f, 1f), cg.coerceIn(0f, 1f), cb.coerceIn(0f, 1f))
        }

        // 1. Eyeball front pole (vertex 0 of this eye).
        paintEyeballVertex(0f, 0f)
        val top = out.vertex(center.x + pole.x * r, center.y + pole.y * r, center.z + pole.z * r)
        val ringStart = out.vertexCount
        for (angle in angles) {
            val h = cos(angle * PI / 180.0).toFloat() * r
            val w = sin(angle * PI / 180.0).toFloat() * r
            for (s in 0 until sides) {
                val phi = (2.0 * PI * s / sides).toFloat()
                paintEyeballVertex(angle, phi)
                val u = cos(phi) * w
                val v = sin(phi) * w
                out.vertex(
                    center.x + pole.x * h + a.x * u + b.x * v,
                    center.y + pole.y * h + a.y * u + b.y * v,
                    center.z + pole.z * h + a.z * u + b.z * v,
                )
            }
        }
        // 2. Round crisp specular catchlight + subtle wet spark on cornea (placed near upper-inner iris edge).
        val pipSides = if (sides >= 18) 10 else 8
        val pipDir = unit(P3(
            pole.x * 0.95f + a.x * (gazeInward - 0.14f) + b.x * (gazeUp + 0.16f),
            pole.y * 0.95f + a.y * (gazeInward - 0.14f) + b.y * (gazeUp + 0.16f),
            pole.z * 0.95f + a.z * (gazeInward - 0.14f) + b.z * (gazeUp + 0.16f),
        ))
        val pipCenter = P3(
            center.x + pipDir.x * (r * 0.99f),
            center.y + pipDir.y * (r * 0.99f),
            center.z + pipDir.z * (r * 0.99f),
        )
        ball(out, pipCenter, r * (0.15f + 0.03f * merry), pipDir, floatArrayOf(50f, 100f, 145f), pipSides) {
            out.color(1.0f, 1.0f, 0.98f)
        }
        val sparkDir = unit(P3(
            pole.x * 0.93f + a.x * (gazeInward + 0.20f) + b.x * (gazeUp - 0.18f),
            pole.y * 0.93f + a.y * (gazeInward + 0.20f) + b.y * (gazeUp - 0.18f),
            pole.z * 0.93f + a.z * (gazeInward + 0.20f) + b.z * (gazeUp - 0.18f),
        ))
        val sparkCenter = P3(
            center.x + sparkDir.x * (r * 0.985f),
            center.y + sparkDir.y * (r * 0.985f),
            center.z + sparkDir.z * (r * 0.985f),
        )
        ball(out, sparkCenter, r * 0.08f, sparkDir, floatArrayOf(60f, 120f), pipSides) {
            out.color(1.0f, 0.99f, 0.96f)
        }
        val ballEnd = out.vertexCount - 1

        // 3. Thickened watertight upper eyelid hood resting ON the upper iris (~34..45 deg) with temper slant!
        val lidU = max(6, sides / 2)
        val (upperArchCenter, lowerArchCenter) = eyeLidArches(temper, lifeTemper)
        // Positive innerTiltDeg lowers the inner (nose-side) lid for stern/proud; negative lifts inner lid for shy/tender.
        val upperInnerDropDeg = (6.0f * proud - 5.5f * shy - 1.5f * merry)
        val upperStart = out.vertexCount
        lidShell(
            out = out, c = center, rIn = r * 1.016f, rOut = r * 1.105f,
            pole = pole, right = a, up = b,
            phiStartDeg = -6f, phiEndDeg = 186f,
            thetaFrontCenterDeg = upperArchCenter, thetaFrontCornerDeg = 64f, thetaBackDeg = 136f,
            uSegs = lidU, vSegs = 3,
            skinR = skinR, skinG = skinG, skinB = skinB, darkRimStrength = 0.92f,
            innerSign = innerSign, innerDropDeg = upperInnerDropDeg,
        )
        val upperEnd = out.vertexCount - 1

        // 4. Thickened watertight lower eyelid cradle: rises gently in a warm smile for merry tempers, taut for proud!
        val lowerStart = out.vertexCount
        lidShell(
            out = out, c = center, rIn = r * 1.014f, rOut = r * 1.088f,
            pole = pole, right = a, up = b,
            phiStartDeg = 186f, phiEndDeg = 354f,
            thetaFrontCenterDeg = lowerArchCenter, thetaFrontCornerDeg = 66f, thetaBackDeg = 134f,
            uSegs = lidU, vSegs = 2,
            skinR = skinR, skinG = skinG, skinB = skinB, darkRimStrength = 0.72f,
            innerSign = innerSign, innerDropDeg = 2.0f * merry,
        )
        val lowerEnd = out.vertexCount - 1

        // 5. Eyeball back pole LAST so `(first + last) / 2 == center` for surface-settling invariants.
        paintEyeballVertex(180f, 0f)
        val bottom = out.vertex(center.x - pole.x * r, center.y - pole.y * r, center.z - pole.z * r)

        for (s in 0 until sides) {
            val t = (s + 1) % sides
            out.triangle(top, ringStart + s, ringStart + t)
            for (i in 1 until angles.size) {
                val upRow = ringStart + (i - 1) * sides
                val lowRow = upRow + sides
                out.triangle(upRow + s, lowRow + s, lowRow + t)
                out.triangle(upRow + s, lowRow + t, upRow + t)
            }
            val lastRow = ringStart + (angles.size - 1) * sides
            out.triangle(bottom, lastRow + t, lastRow + s)
        }

        return EyePart(
            center = center, look = pole, right = a, up = b, radius = r,
            frontPoleVertex = top, backPoleVertex = bottom,
            ballRange = ringStart..ballEnd,
            upperLidRange = upperStart..upperEnd,
            lowerLidRange = lowerStart..lowerEnd,
        )
    }

    /**
     * Emits one watertight closed crescent shell around an eye between [rIn] and [rOut], with a dark ink lash margin
     * along the front rim (`iv == 0`), temper-shaped inner-vs-outer tilt ([innerDropDeg]), and smooth face-matching skin.
     */
    private fun lidShell(
        out: MeshBuffer, c: P3, rIn: Float, rOut: Float,
        pole: P3, right: P3, up: P3,
        phiStartDeg: Float, phiEndDeg: Float,
        thetaFrontCenterDeg: Float, thetaFrontCornerDeg: Float, thetaBackDeg: Float,
        uSegs: Int, vSegs: Int,
        skinR: Float, skinG: Float, skinB: Float, darkRimStrength: Float,
        innerSign: Float = 1f, innerDropDeg: Float = 0f,
    ) {
        val cols = uSegs + 1
        val rows = vSegs + 1
        val outerBase = out.vertexCount
        val rimR = (skinR * 0.14f + 0.05f).coerceIn(0f, 1f)
        val rimG = (skinG * 0.13f + 0.045f).coerceIn(0f, 1f)
        val rimB = (skinB * 0.16f + 0.055f).coerceIn(0f, 1f)
        val hoodR = (skinR * 0.91f).coerceIn(0f, 1f)
        val hoodG = (skinG * 0.89f).coerceIn(0f, 1f)
        val hoodB = (skinB * 0.90f).coerceIn(0f, 1f)

        fun emitGrid(radius: Float, isInner: Boolean) {
            for (iv in 0 until rows) {
                val vf = iv.toFloat() / vSegs
                for (iu in 0 until cols) {
                    val uf = iu.toFloat() / uSegs
                    val arch = sin(uf * PI).toFloat()
                    val phiDeg = phiStartDeg + (phiEndDeg - phiStartDeg) * uf
                    val ph = (phiDeg * PI / 180.0).toFloat()
                    val innerBias = cos(ph) * innerSign // +1 inner (nose), -1 outer (temple)
                    val tilt = -innerDropDeg * innerBias * (0.35f + 0.65f * arch)
                    val thetaFront = (thetaFrontCornerDeg + (thetaFrontCenterDeg - thetaFrontCornerDeg) * arch + tilt).coerceIn(18f, 88f)
                    val thetaDeg = thetaFront + (thetaBackDeg - thetaFront) * vf
                    val th = (thetaDeg * PI / 180.0).toFloat()
                    val sinT = sin(th); val cosT = cos(th)
                    // Taper shell gently at corners so the lid tucks seamlessly into the face socket.
                    val localR = if (isInner) radius else (rIn + (radius - rIn) * (0.40f + 0.60f * arch))
                    val px = c.x + (pole.x * cosT + right.x * sinT * cos(ph) + up.x * sinT * sin(ph)) * localR
                    val py = c.y + (pole.y * cosT + right.y * sinT * cos(ph) + up.y * sinT * sin(ph)) * localR
                    val pz = c.z + (pole.z * cosT + right.z * sinT * cos(ph) + up.z * sinT * sin(ph)) * localR
                    val rimMix = if (iv == 0) darkRimStrength else if (isInner) 0.42f else (0.14f * (1f - vf))
                    val cr = hoodR + (rimR - hoodR) * rimMix
                    val cg = hoodG + (rimG - hoodG) * rimMix
                    val cb = hoodB + (rimB - hoodB) * rimMix
                    out.color(cr, cg, cb)
                    out.vertex(px, py, pz)
                }
            }
        }

        emitGrid(rOut, isInner = false)
        val innerBase = out.vertexCount
        emitGrid(rIn, isInner = true)

        fun o(iu: Int, iv: Int) = outerBase + iv * cols + iu
        fun n(iu: Int, iv: Int) = innerBase + iv * cols + iu

        // Outer surface (facing outward) and inner lining (facing inward).
        for (iv in 0 until vSegs) for (iu in 0 until uSegs) {
            out.triangle(o(iu, iv), o(iu, iv + 1), o(iu + 1, iv + 1))
            out.triangle(o(iu, iv), o(iu + 1, iv + 1), o(iu + 1, iv))
            out.triangle(n(iu, iv), n(iu + 1, iv + 1), n(iu, iv + 1))
            out.triangle(n(iu, iv), n(iu + 1, iv), n(iu + 1, iv + 1))
        }
        // Front lid margin (iv == 0) and back socket rim (iv == vSegs).
        for (iu in 0 until uSegs) {
            out.triangle(o(iu, 0), o(iu + 1, 0), n(iu + 1, 0))
            out.triangle(o(iu, 0), n(iu + 1, 0), n(iu, 0))
            out.triangle(o(iu + 1, vSegs), o(iu, vSegs), n(iu, vSegs))
            out.triangle(o(iu + 1, vSegs), n(iu, vSegs), n(iu + 1, vSegs))
        }
        // Left corner (iu == 0) and right corner (iu == uSegs).
        for (iv in 0 until vSegs) {
            out.triangle(o(0, iv + 1), o(0, iv), n(0, iv))
            out.triangle(o(0, iv + 1), n(0, iv), n(0, iv + 1))
            out.triangle(o(uSegs, iv), o(uSegs, iv + 1), n(uSegs, iv + 1))
            out.triangle(o(uSegs, iv), n(uSegs, iv + 1), n(uSegs, iv))
        }
    }

    /** Produces a saturated jewel-tone iris guaranteed to contrast cleanly with the body pigment (IW-65 review). */
    private fun contrastingIris(eyeColor: Int, skinTint: Int): FloatArray {
        fun toHsv(rgb: Int): FloatArray {
            val r = ((rgb shr 16) and 255) / 255f
            val g = ((rgb shr 8) and 255) / 255f
            val b = (rgb and 255) / 255f
            val hi = max(r, max(g, b)); val lo = min(r, min(g, b)); val d = hi - lo
            val h = when {
                d < 1e-5f -> 0f
                hi == r -> 60f * (((g - b) / d) % 6f)
                hi == g -> 60f * ((b - r) / d + 2f)
                else -> 60f * ((r - g) / d + 4f)
            }
            return floatArrayOf((h + 360f) % 360f, if (hi > 1e-5f) d / hi else 0f, hi)
        }
        val eHsv = toHsv(eyeColor)
        val sHsv = toHsv(skinTint)
        val hDiff = min(abs(eHsv[0] - sHsv[0]), 360f - abs(eHsv[0] - sHsv[0]))
        val valDiff = abs(eHsv[2] - sHsv[2])
        // Preserve deliberately dark warm-brown/chestnut eyes on pale skin (e.g. a person) instead of forcing neon green;
        // still shift same-brightness same-hue eyes (e.g. gold on gold) to vivid emerald-jade (IW-81).
        val darkNaturalEye = eHsv[2] < 0.44f && valDiff >= 0.36f
        val clash = !darkNaturalEye && sHsv[1] > 0.16f && (hDiff < 58f || eHsv[1] < 0.25f)
        val h: Float
        val s: Float
        val v: Float
        if (darkNaturalEye) {
            h = if (eHsv[1] > 0.15f) eHsv[0] else 26f
            s = max(eHsv[1], 0.68f).coerceAtMost(0.84f)
            v = 0.56f
        } else if (clash) {
            val bodyIsWarm = sHsv[0] < 78f || sHsv[0] > 310f
            h = if (bodyIsWarm) 154f else 42f // Vivid jade-emerald on warm bodies, luminous amber-gold on cool bodies.
            s = 0.88f
            v = if (bodyIsWarm) 0.90f else 0.96f
        } else {
            h = eHsv[0]
            s = max(eHsv[1], 0.86f).coerceAtMost(0.96f)
            v = max(eHsv[2], 0.92f).coerceAtMost(0.98f)
        }
        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (rp, gp, bp) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return floatArrayOf((rp + m).coerceIn(0f, 1f), (gp + m).coerceIn(0f, 1f), (bp + m).coerceIn(0f, 1f))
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

    /**
     * Drops ornamental curls and orbs that lie on bare skin or across the front face like stickers (IW-65),
     * while preserving structural tips, floating pearls, tiny midline noses, and curls on shoulders/flanks/tails.
     */
    private fun filterOrnament(details: List<Detail>, sculpture: Sculpture): List<Detail> {
        val eyes = ArrayList<Eye>()
        val eyeCenters = ArrayList<P3>()
        val anchors = ArrayList<P3>()
        var lookX = 0f; var lookY = 0f; var lookZ = 0f
        for (d in details) {
            when (d) {
                is Eye -> {
                    eyes += d
                    for (s in if (d.mirror) MIRRORED else SINGLE) {
                        val c = settle(d, sculpture, s)
                        eyeCenters += P3(c.x, c.y, c.z * s)
                        val l = unit(d.look)
                        lookX += l.x; lookY += l.y; lookZ += l.z * s
                    }
                }
                is Spike -> for (s in if (d.mirror) MIRRORED else SINGLE) anchors += P3(d.tip.x, d.tip.y, d.tip.z * s)
                is Line -> if (d.points.isNotEmpty()) for (s in if (d.mirror) MIRRORED else SINGLE) {
                    val f = d.points.first(); val e = d.points.last()
                    anchors += P3(f.x, f.y, f.z * s); anchors += P3(e.x, e.y, e.z * s)
                }
                is Fan -> for (s in if (d.mirror) MIRRORED else SINGLE) {
                    anchors += P3(d.root.x, d.root.y, d.root.z * s)
                    for (t in d.tips) anchors += P3(t.x, t.y, t.z * s)
                }
                else -> {}
            }
        }
        var eyeMidX = 0f; var eyeMidY = 0f; var eyeMidZ = 0f
        var eyeSpread = 0f
        if (eyeCenters.isNotEmpty()) {
            for (c in eyeCenters) { eyeMidX += c.x; eyeMidY += c.y; eyeMidZ += c.z }
            eyeMidX /= eyeCenters.size; eyeMidY /= eyeCenters.size; eyeMidZ /= eyeCenters.size
            for (c in eyeCenters) {
                val dd = sqrt((c.x - eyeMidX) * (c.x - eyeMidX) + (c.y - eyeMidY) * (c.y - eyeMidY) + (c.z - eyeMidZ) * (c.z - eyeMidZ))
                if (dd > eyeSpread) eyeSpread = dd
            }
            val ll = sqrt(lookX * lookX + lookY * lookY + lookZ * lookZ)
            if (ll > 1e-4f) { lookX /= ll; lookY /= ll; lookZ /= ll }
        }
        val field = sculpture.field
        return details.filter { d ->
            when (d) {
                is Orb -> keepOrb(d, field, eyes, eyeCenters, eyeMidX, eyeMidY, eyeMidZ, eyeSpread, anchors)
                is Curl -> keepCurl(d, field, eyeCenters, eyeMidX, eyeMidY, eyeMidZ, eyeSpread, lookX, lookY, lookZ)
                else -> true
            }
        }
    }

    private fun keepOrb(
        d: Orb, field: SculptField, eyes: List<Eye>, eyeCenters: List<P3>,
        eyeMidX: Float, eyeMidY: Float, eyeMidZ: Float, eyeSpread: Float, anchors: List<P3>,
    ): Boolean {
        // Drop stray highlight/bead orbs sitting right on an eye.
        for (e in eyes) for (s in if (e.mirror) MIRRORED else SINGLE) {
            val dx = d.center.x - e.center.x; val dy = d.center.y - e.center.y; val dz = d.center.z - e.center.z * s
            if (dx * dx + dy * dy + dz * dz < (e.radius * 1.85f) * (e.radius * 1.85f)) return false
        }
        val sdf = field.sample(d.center.x, d.center.y, d.center.z)
        // Floating pearls / held orbs / crest jewels stay.
        if (sdf > d.radius * 0.55f) return true
        // Orbs anchoring a finial, horn, ribbon or fan tip stay.
        val nearR2 = (d.radius * 2.6f) * (d.radius * 2.6f)
        for (a in anchors) {
            val dx = d.center.x - a.x; val dy = d.center.y - a.y; val dz = d.center.z - a.z
            if (dx * dx + dy * dy + dz * dz <= nearR2) return true
        }
        // Small nose tip sitting symmetrically right below the midpoint of a pair of eyes stays.
        if (eyeCenters.size >= 2 && d.radius <= 0.075f) {
            val dx = d.center.x - eyeMidX; val dy = d.center.y - eyeMidY; val dz = d.center.z - eyeMidZ
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            if (dy < 0.04f && dist < max(eyeSpread * 1.6f, 0.35f)) return true
        }
        // Otherwise it is an isolated decorative pimple glued onto bare skin: omit it.
        return false
    }

    private fun keepCurl(
        d: Curl, field: SculptField, eyeCenters: List<P3>,
        eyeMidX: Float, eyeMidY: Float, eyeMidZ: Float, eyeSpread: Float,
        lookX: Float, lookY: Float, lookZ: Float,
    ): Boolean {
        if (eyeCenters.isEmpty()) return true
        val sdf = field.sample(d.center.x, d.center.y, d.center.z)
        // Floating cloud scrolls (e.g. at a tail tip or crest) are kept.
        if (sdf > d.radius * 0.9f) return true
        // Check surface normal at the curl's position: if plastered onto the front face/front carapace
        // facing the same way as the eyes and close to the face, leave it out.
        val n = fieldNormal(field, d.center.x, d.center.y, d.center.z)
        val facesFront = n.x * lookX + n.y * lookY + n.z * lookZ > 0.45f
        val dx = d.center.x - eyeMidX; val dy = d.center.y - eyeMidY; val dz = d.center.z - eyeMidZ
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        val faceSpan = max(eyeSpread * 2.6f, 1.15f)
        if (facesFront && dist < faceSpan) return false
        return true
    }

    internal fun fieldNormal(field: SculptField, x: Float, y: Float, z: Float): P3 {
        val e = max(field.step, 0.02f)
        val gx = field.sample(x + e, y, z) - field.sample(x - e, y, z)
        val gy = field.sample(x, y + e, z) - field.sample(x, y - e, z)
        val gz = field.sample(x, y, z + e) - field.sample(x, y, z - e)
        return unit(P3(gx, gy, gz))
    }

    private fun curl(out: MeshBuffer, d: Curl, q: Quality, sculpture: Sculpture?, side: Float) {
        val field = sculpture?.field
        val centerSdf = field?.sample(d.center.x, d.center.y, d.center.z * side) ?: 10f
        val control = FloatArray(25 * 3)
        if (field != null && centerSdf < d.radius * 1.1f) {
            // Conform the spiral onto the 3D sculpture surface as graceful low-relief carving (IW-65).
            var sx = d.center.x; var sy = d.center.y; var sz = d.center.z * side
            repeat(3) {
                val sd = field.sample(sx, sy, sz)
                val n = fieldNormal(field, sx, sy, sz)
                sx -= n.x * sd; sy -= n.y * sd; sz -= n.z * sd
            }
            val n0 = fieldNormal(field, sx, sy, sz)
            val t1 = unit(if (abs(n0.y) < 0.85f) cross(Y, n0) else cross(X, n0))
            val t2 = cross(n0, t1)
            val roll = d.roll * PI / 180.0
            val cr = cos(roll).toFloat(); val sr = sin(roll).toFloat()
            val u1 = P3(t1.x * cr + t2.x * sr, t1.y * cr + t2.y * sr, t1.z * cr + t2.z * sr)
            val u2 = P3(-t1.x * sr + t2.x * cr, -t1.y * sr + t2.y * cr, -t1.z * sr + t2.z * cr)
            for (i in 0..24) {
                val u = i / 24f
                val r = d.radius * (1f - 0.84f * u)
                val px = cos(u * 10.5f) * r
                val py = sin(u * 10.5f) * r
                var qx = sx + u1.x * px + u2.x * py
                var qy = sy + u1.y * px + u2.y * py
                var qz = sz + u1.z * px + u2.z * py
                val tubeR = d.radius * 0.16f * sin(min(1f, u * 0.92f + 0.08f) * PI.toFloat())
                // Pull onto the curved surface, proud by 35% of local tube radius so it reads as sculpted relief.
                repeat(2) {
                    val sd = field.sample(qx, qy, qz) - tubeR * 0.35f
                    val nn = fieldNormal(field, qx, qy, qz)
                    qx -= nn.x * sd; qy -= nn.y * sd; qz -= nn.z * sd
                }
                // Write back in +z space; build() applies reflectZ for side < 0.
                control[i * 3] = qx
                control[i * 3 + 1] = qy
                control[i * 3 + 2] = qz * side
            }
            val path = Curve.sample(control, q.curlSteps) ?: return
            Curve.tube(out, path, q.tubeSides) { u ->
                d.radius * 0.16f * (0.18f + 0.82f * sin(min(1f, u * 0.94f + 0.06f) * PI.toFloat()))
            }
            return
        }
        val yaw = d.yaw * PI / 180
        val roll = d.roll * PI / 180
        val cy = cos(yaw).toFloat(); val sy = sin(yaw).toFloat()
        val cr = cos(roll).toFloat(); val sr = sin(roll).toFloat()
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

    /** Bowed leaf from root to tip. Radial fans orient width tangentially so canopies open flat and full. */
    private fun blade(
        out: MeshBuffer, root: P3, tip: P3, width: Float, odd: Boolean, steps: Int,
        radial: Boolean = false, domeAxis: P3? = null, rooted: Boolean = false,
    ) {
        val d = P3(tip.x - root.x, tip.y - root.y, tip.z - root.z)
        val length = sqrt(d.x * d.x + d.y * d.y + d.z * d.z)
        if (length < 0.01f) return
        val bow: P3
        val face: P3
        val archDir = Web.ribArchVector(d, length, radial, domeAxis)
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
            val leafShape = sin(min(1f, u * 0.93f + 0.07f) * PI).toFloat().pow(0.7f)
            val rootFullness = if (rooted) 0.54f * (1f - (u / 0.24f).coerceIn(0f, 1f)) else 0f
            val h = width * 0.5f * max(leafShape, rootFullness)
            val arch = sin(u * PI).toFloat() * length * 0.13f
            val x = root.x + d.x * u + archDir.x * arch
            val y = root.y + d.y * u + archDir.y * arch
            val z = root.z + d.z * u + archDir.z * arch
            val ridgeBoost = if (rooted) 1f + 0.45f * (1f - (u / 0.25f).coerceIn(0f, 1f)) else 1f
            for (sheet in 0..1) {
                val ridge = h * (if (sheet == 0) 0.3f else 0.1f) * lift * ridgeBoost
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

    internal val X = P3(1f, 0f, 0f)
    internal val Y = P3(0f, 1f, 0f)
    private val SINGLE = floatArrayOf(1f)
    private val MIRRORED = floatArrayOf(1f, -1f)

    private fun P3.axis(i: Int) = if (i == 0) x else if (i == 1) y else z

    internal fun cross(a: P3, b: P3) = P3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)

    internal fun unit(v: P3): P3 {
        val l = max(sqrt(v.x * v.x + v.y * v.y + v.z * v.z), 1e-9f)
        return P3(v.x / l, v.y / l, v.z / l)
    }
}
