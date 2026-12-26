package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shared contract between [MouthBuilder] (form) and `MouthRig` (paint) describing one opening mouth
 * inside a [DetailGroup] mesh (IW-99d).
 *
 * All geometry is stored closed at rest (`open == 0`) with the dark interior and optional tongue parked
 * strictly inside the head SDF so a closed mouth never gapes. Opening moves each sub-part rigidly/smoothly
 * on the existing head bone via `PartRig`.
 */
class MouthPart(
    /** Center of the mouth aperture on the closed head surface (design space). */
    val center: P3,
    /** Jaw hinge pivot recessed inside the head behind the mouth corners (design space). */
    val hinge: P3,
    /** Unit outward normal facing out of the mouth opening. */
    val fwd: P3,
    /** Unit lateral axis running from left corner to right corner. */
    val right: P3,
    /** Unit upward axis perpendicular to [fwd] and [right]. */
    val up: P3,
    /** Half-width of the mouth opening along [right]. */
    val halfWidth: Float,
    /** Vertical opening scale at full openness (`open == 1`). */
    val maxOpenHeight: Float,
    /** Interior cavity depth along -[fwd] behind [center]. */
    val pocketDepth: Float,
    /** Inward retraction offset applied at rest so closed cavity & tongue sit strictly inside the head SDF. */
    val retractDist: Float,
    /** Jaw drop angle in radians around [right] at [hinge] when `open == 1`. */
    val maxJawAngleRad: Float,
    /** True when the mouth sits on a protruding snout/beak rather than a flat front face. */
    val isSnout: Boolean,
    /** True when the design explicitly drew a mouth line (lip curves are visible even when closed). */
    val hasDrawnLine: Boolean,
    /** True when a tongue mesh was built inside the mouth (only where interior room permits). */
    val hasTongue: Boolean,
    /** Vertex range of upper lip curve (empty when [!hasDrawnLine]). */
    val upperLipRange: IntRange,
    /** Vertex range of lower lip curve (empty when [!hasDrawnLine]). */
    val lowerLipRange: IntRange,
    /** Vertex range of dark inner roof & throat back shell. */
    val cavityUpperRange: IntRange,
    /** Vertex range of dark inner lower jaw floor shell. */
    val cavityLowerRange: IntRange,
    /** Vertex range of sculpted tongue cushion (empty when [!hasTongue]). */
    val tongueRange: IntRange,
)

/** Result of [MouthBuilder.build]: the mouth detail group plus any explicit mouth [Line] consumed so it is never drawn twice. */
internal class BuiltMouth(
    val group: DetailGroup,
    val consumedLine: Line?,
)

/**
 * Pure-geometry builder for opening creature mouths (IW-99d):
 * - Reuses and upgrades any explicit facial mouth [Line] without duplicating it.
 * - Derives an anatomically placed snout/beak/muzzle mouth from the skull SDF when none was drawn.
 * - Builds a dark recessed inner throat/floor and adds a tongue only where interior width and depth allow.
 * - Keeps closed mouths completely sealed without any gaping line or protruding dark geometry.
 */
internal object MouthBuilder {
    private const val MIN_TONGUE_HALF_WIDTH = 0.082f
    private const val MIN_TONGUE_DEPTH = 0.072f
    private const val MIN_TONGUE_OPEN_H = 0.044f

    private class Site(
        val center: P3,
        val hinge: P3,
        val fwd: P3,
        val right: P3,
        val up: P3,
        val halfWidth: Float,
        val maxOpenHeight: Float,
        val pocketDepth: Float,
        val retractDist: Float,
        val maxJawAngleRad: Float,
        val isSnout: Boolean,
        val drawnLine: Line?,
        val drawnPath: FloatArray?,
        val lipRadius: Float,
        val hasTongue: Boolean,
        val anchor: P3,
        val restMargin: Float,
    )

    fun build(
        details: List<Detail>,
        sculpture: Sculpture?,
        faceFrame: DetailBuilder.FaceFrame?,
        skinTint: Int,
        lifeTemper: LifeTemper,
        isCreature: Boolean,
        tubeSides: Int,
        material: SubjectMaterial = SubjectMaterial.SOFT,
        hasVoice: Boolean = true,
    ): BuiltMouth? {
        if (!isCreature || sculpture == null || faceFrame == null) return null
        val field = sculpture.field
        val drawn = findDrawnMouthLine(details, field, faceFrame)
        if (drawn == null && !hasVoice && (material == SubjectMaterial.STONE || material == SubjectMaterial.METAL || material == SubjectMaterial.WOOD || material == SubjectMaterial.PAPER)) {
            return null
        }
        val site = if (drawn != null) {
            siteFromDrawnLine(drawn, field, faceFrame, lifeTemper)
        } else {
            siteFromHeadGeometry(field, faceFrame)
        } ?: return null

        val out = MeshBuffer()
        val upperLipRange: IntRange
        val lowerLipRange: IntRange
        if (site.drawnLine != null && site.drawnPath != null) {
            out.color(site.drawnLine.color)
            val uStart = out.vertexCount
            emitLipCurve(out, site.drawnPath, site.lipRadius, tubeSides, offsetX = 0f, offsetY = 0f, offsetZ = 0f)
            upperLipRange = uStart until out.vertexCount

            val lowerDrop = site.lipRadius * 0.16f
            val lowerBack = site.lipRadius * 0.14f
            val lStart = out.vertexCount
            emitLipCurve(
                out, site.drawnPath, site.lipRadius * 0.92f, tubeSides,
                offsetX = -site.up.x * lowerDrop - site.fwd.x * lowerBack,
                offsetY = -site.up.y * lowerDrop - site.fwd.y * lowerBack,
                offsetZ = -site.up.z * lowerDrop - site.fwd.z * lowerBack,
            )
            lowerLipRange = lStart until out.vertexCount
        } else {
            upperLipRange = IntRange.EMPTY
            lowerLipRange = IntRange.EMPTY
        }

        val cavityUpperRange = emitCavityUpper(out, site, field)
        val cavityLowerRange = emitCavityLower(out, site, field)
        val tongueRange = if (site.hasTongue) emitTongue(out, site, field, skinTint) else IntRange.EMPTY

        val mesh = out.build(dropDegenerate = false) ?: return null
        val part = MouthPart(
            center = site.center,
            hinge = site.hinge,
            fwd = site.fwd,
            right = site.right,
            up = site.up,
            halfWidth = site.halfWidth,
            maxOpenHeight = site.maxOpenHeight,
            pocketDepth = site.pocketDepth,
            retractDist = site.retractDist,
            maxJawAngleRad = site.maxJawAngleRad,
            isSnout = site.isSnout,
            hasDrawnLine = site.drawnLine != null,
            hasTongue = site.hasTongue && !tongueRange.isEmpty(),
            upperLipRange = upperLipRange,
            lowerLipRange = lowerLipRange,
            cavityUpperRange = cavityUpperRange,
            cavityLowerRange = cavityLowerRange,
            tongueRange = tongueRange,
        )
        val groupColor = site.drawnLine?.color ?: 0x221418
        return BuiltMouth(
            group = DetailGroup(groupColor, eyes = false, mesh = mesh, mouthParts = listOf(part)),
            consumedLine = site.drawnLine,
        )
    }

    /** Same geometric criterion as facial mouth line detection: unmirrored horizontal open curve below the eyes. */
    private fun findDrawnMouthLine(details: List<Detail>, field: SculptField, ff: DetailBuilder.FaceFrame): Line? {
        for (d in details) {
            if (d !is Line || d.mirror) continue
            val pts = d.points
            if (pts.size !in 2..7) continue
            val p0 = pts.first(); val pLast = pts.last()
            val chord = dist(p0, pLast)
            if (chord < 0.04f) continue
            val chordDx = pLast.x - p0.x; val chordDy = pLast.y - p0.y; val chordDz = pLast.z - p0.z
            val chordLat = abs(chordDx * ff.rightX + chordDy * ff.rightY + chordDz * ff.rightZ)
            val chordFwd = abs(chordDx * ff.fwdX + chordDy * ff.fwdY + chordDz * ff.fwdZ)
            if (chord >= max(ff.spread * 2.5f, 1.15f) || chordLat <= chordFwd * 0.9f) continue
            val pMid = pts[pts.size / 2]
            val dx = pMid.x - ff.midX; val dy = pMid.y - ff.midY; val dz = pMid.z - ff.midZ
            val up = dx * ff.upX + dy * ff.upY + dz * ff.upZ
            val lat = abs(dx * ff.rightX + dy * ff.rightY + dz * ff.rightZ)
            val isMouth = d.tag == "mouth" || (
                pts.size in 3..7 &&
                    ff.eyeCenters.size >= 2 &&
                    up < -ff.maxEyeR * 0.55f &&
                    up > -max(ff.spread * 1.55f, 0.78f) &&
                    lat < max(ff.spread * 0.48f, 0.20f) &&
                    field.sample(pMid.x, pMid.y, pMid.z) < 0.22f
                )
            if (isMouth) return d
        }
        return null
    }

    private fun siteFromDrawnLine(
        d: Line,
        field: SculptField,
        ff: DetailBuilder.FaceFrame,
        lt: LifeTemper,
    ): Site? {
        val pts = d.points
        val er = ff.maxEyeR
        val merry = lt.play.coerceIn(0f, 1f)
        val proud = lt.anger.coerceIn(0f, 1f)
        val shy = lt.fear.coerceIn(0f, 1f)
        val cornerLift = ((merry - 0.35f) * 0.34f - (proud - 0.20f) * 0.30f - (shy - 0.35f) * 0.10f) * er
        val shaped = FloatArray(pts.size * 3)
        for (i in pts.indices) {
            val t = if (pts.size <= 1) 0.5f else i.toFloat() / (pts.size - 1)
            val endness = abs(t * 2f - 1f)
            val lift = cornerLift * endness * endness
            shaped[i * 3] = pts[i].x + ff.upX * lift
            shaped[i * 3 + 1] = pts[i].y + ff.upY * lift
            shaped[i * 3 + 2] = pts[i].z + ff.upZ * lift
        }
        val baseR = min(d.radius * 0.62f, max(er * 0.23f, 0.012f)).coerceAtLeast(0.008f)
        val sampled = Curve.sample(shaped, max(14, pts.size * 4)) ?: return null
        conformCurve(sampled, field, proudOffset = baseR * 0.34f)

        val midIdx = (sampled.size / 3 / 2) * 3
        val center = P3(sampled[midIdx], sampled[midIdx + 1], sampled[midIdx + 2])
        val p0 = P3(sampled[0], sampled[1], sampled[2])
        val pLast = P3(sampled[sampled.size - 3], sampled[sampled.size - 2], sampled[sampled.size - 1])

        val n = fieldNormal(field, center.x, center.y, center.z)
        val nDot = n.x * ff.fwdX + n.y * ff.fwdY + n.z * ff.fwdZ
        val fwd = if (nDot > 0.2f) {
            DetailBuilder.unit(P3(n.x * 0.68f + ff.fwdX * 0.32f, n.y * 0.68f + ff.fwdY * 0.32f, n.z * 0.68f + ff.fwdZ * 0.32f))
        } else {
            DetailBuilder.unit(P3(ff.fwdX, ff.fwdY, ff.fwdZ))
        }
        var rx = pLast.x - p0.x; var ry = pLast.y - p0.y; var rz = pLast.z - p0.z
        val rProj = rx * fwd.x + ry * fwd.y + rz * fwd.z
        rx -= rProj * fwd.x; ry -= rProj * fwd.y; rz -= rProj * fwd.z
        var right = DetailBuilder.unit(P3(rx, ry, rz))
        var up = DetailBuilder.unit(DetailBuilder.cross(fwd, right))
        if (up.y < 0f) {
            right = P3(-right.x, -right.y, -right.z)
            up = P3(-up.x, -up.y, -up.z)
        }

        val chord = dist(p0, pLast)
        val skullDepth = probeInteriorDepth(field, center, fwd, maxDist = 1.2f)
        if (skullDepth < 0.08f) return null
        val lateralRoom = probeHalfWidth(field, P3(center.x - fwd.x * min(0.08f, skullDepth * 0.3f), center.y - fwd.y * min(0.08f, skullDepth * 0.3f), center.z - fwd.z * min(0.08f, skullDepth * 0.3f)), right, maxW = 0.8f)
        val halfWidth = min(chord * 0.50f, max(lateralRoom * 0.92f, 0.055f)).coerceIn(0.055f, 0.48f)
        val chinClear = probeDownClearance(field, P3(center.x - fwd.x * min(0.06f, skullDepth * 0.25f), center.y - fwd.y * min(0.06f, skullDepth * 0.25f), center.z - fwd.z * min(0.06f, skullDepth * 0.25f)), up, maxD = 0.6f)

        val pocketDepth = min(skullDepth * 0.42f, halfWidth * 0.88f).coerceIn(0.048f, 0.26f)
        val (anchor, anchorSdf) = findDeepestAnchor(field, center, fwd, min(skullDepth * 0.55f, pocketDepth * 0.90f))
        val rawRetract = min(skullDepth * 0.14f, max(0.020f, pocketDepth * 0.24f)).coerceIn(0.018f, 0.038f)
        val retractDist = min(rawRetract, (-anchorSdf * 0.62f).coerceAtLeast(0.012f)).coerceIn(0.012f, 0.038f)
        val restMargin = min(retractDist + 0.008f, (-anchorSdf * 0.88f).coerceAtLeast(0.014f)).coerceAtLeast(0.014f)
        val maxOpenHeight = min(halfWidth * 0.56f, max(chinClear * 0.68f, halfWidth * 0.34f)).coerceIn(0.036f, 0.22f)
        val hinge = P3(
            center.x - fwd.x * (pocketDepth * 1.15f) - up.x * (maxOpenHeight * 0.10f),
            center.y - fwd.y * (pocketDepth * 1.15f) - up.y * (maxOpenHeight * 0.10f),
            center.z - fwd.z * (pocketDepth * 1.15f) - up.z * (maxOpenHeight * 0.10f),
        )
        val hasTongue = halfWidth >= MIN_TONGUE_HALF_WIDTH && pocketDepth >= MIN_TONGUE_DEPTH && maxOpenHeight >= MIN_TONGUE_OPEN_H
        return Site(
            center = center, hinge = hinge, fwd = fwd, right = right, up = up,
            halfWidth = halfWidth, maxOpenHeight = maxOpenHeight, pocketDepth = pocketDepth,
            retractDist = retractDist, maxJawAngleRad = (23f * PI / 180.0).toFloat(),
            isSnout = false, drawnLine = d, drawnPath = sampled, lipRadius = baseR, hasTongue = hasTongue,
            anchor = anchor, restMargin = restMargin,
        )
    }

    /**
     * Locates an opening mouth on a creature head without an explicit mouth line (snout, beak, or muzzle),
     * rejecting eye-stalked or hollow-below faces via SDF probing.
     */
    private fun siteFromHeadGeometry(field: SculptField, ff: DetailBuilder.FaceFrame): Site? {
        val fwd = DetailBuilder.unit(P3(ff.fwdX, ff.fwdY, ff.fwdZ))
        var right = DetailBuilder.unit(P3(ff.rightX, ff.rightY, ff.rightZ))
        var up = DetailBuilder.unit(DetailBuilder.cross(fwd, right))
        if (up.y < 0f) {
            right = P3(-right.x, -right.y, -right.z)
            up = P3(-up.x, -up.y, -up.z)
        }
        val er = ff.maxEyeR.coerceIn(0.04f, 0.14f)

        // Probe below the eye midpoint to verify there is solid head directly beneath/ahead of the eyes.
        var bestHit: P3? = null
        var bestScore = -Float.MAX_VALUE
        var bestDepth = 0f
        var bestHalfW = 0f
        var bestReach = 0f

        val drops = floatArrayOf(1.1f, 1.6f, 2.2f, 2.9f, 3.6f, 4.4f)
        for (dropMul in drops) {
            val drop = dropMul * er
            val baseX = ff.midX - up.x * drop
            val baseY = ff.midY - up.y * drop
            val baseZ = ff.midZ - up.z * drop
            // Start slightly behind eye midpoint along -fwd so we find the interior first, then exit the front face.
            var seenInside = false
            var insideDist = 0f
            var exitPt: P3? = null
            var t = -0.35f
            while (t <= 1.55f) {
                val px = baseX + fwd.x * t
                val py = baseY + fwd.y * t
                val pz = baseZ + fwd.z * t
                val s = field.sample(px, py, pz)
                if (s <= -0.01f) {
                    seenInside = true
                    insideDist = t
                } else if (seenInside && s >= 0f) {
                    // Refine surface crossing
                    val prevT = t - 0.025f
                    val ps = field.sample(baseX + fwd.x * prevT, baseY + fwd.y * prevT, baseZ + fwd.z * prevT)
                    val frac = if (s - ps > 1e-5f) (-ps / (s - ps)).coerceIn(0f, 1f) else 0.5f
                    val ht = prevT + frac * 0.025f
                    exitPt = P3(baseX + fwd.x * ht, baseY + fwd.y * ht, baseZ + fwd.z * ht)
                    insideDist = ht
                    break
                }
                t += 0.025f
            }
            val hit = exitPt ?: continue
            val n = fieldNormal(field, hit.x, hit.y, hit.z)
            val facing = n.x * fwd.x + n.y * fwd.y + n.z * fwd.z
            if (facing < 0.20f) continue
            val depth = probeInteriorDepth(field, hit, fwd, maxDist = 1.4f)
            if (depth < 0.10f) continue
            val backCheck = min(0.14f, depth * 0.35f)
            val hw = probeHalfWidth(
                field,
                P3(hit.x - fwd.x * backCheck, hit.y - fwd.y * backCheck, hit.z - fwd.z * backCheck),
                right,
                maxW = 0.85f,
            )
            if (hw < 0.028f) continue
            // Reject hits that fall far below a hanging column (e.g. long vertical trunk/neck) rather than the front snout.
            val reach = insideDist.coerceAtLeast(0f)
            // Prefer forwardmost snout/beak tip or clean lower-face front near natural mouth drop (~1.8..3.2 eye radii).
            val idealDrop = 2.4f
            val score = reach * 1.6f + facing * 0.35f - abs(dropMul - idealDrop) * 0.14f + min(hw, 0.25f) * 0.3f
            if (score > bestScore) {
                bestScore = score
                bestHit = hit
                bestDepth = depth
                bestHalfW = hw
                bestReach = reach
            }
        }
        val center = bestHit ?: return null

        val isSnout = bestReach > er * 1.45f
        // For protruding tapered beaks/snouts, measure lateral room mid-way back from the tip so a narrow tip
        // doesn't collapse the interior mouth cavity.
        val midProbeBack = if (isSnout) min(bestReach * 0.50f, bestDepth * 0.42f) else min(0.10f, bestDepth * 0.30f)
        val probePt = P3(
            center.x - fwd.x * midProbeBack,
            center.y - fwd.y * midProbeBack,
            center.z - fwd.z * midProbeBack,
        )
        val midHalfW = probeHalfWidth(field, probePt, right, maxW = 0.85f)
        val effHalfW = if (isSnout) max(bestHalfW, midHalfW * 0.85f) else bestHalfW
        val halfWidth = (effHalfW * 0.82f).coerceIn(0.036f, 0.45f)
        val chinClear = probeDownClearance(field, probePt, up, maxD = 0.65f)
        val pocketDepth = if (isSnout) {
            min(bestDepth * 0.54f, max(halfWidth * 1.15f, bestReach * 0.68f)).coerceIn(0.065f, 0.38f)
        } else {
            min(bestDepth * 0.44f, halfWidth * 0.92f).coerceIn(0.050f, 0.32f)
        }
        val (anchor, anchorSdf) = findDeepestAnchor(field, center, fwd, min(bestDepth * 0.55f, pocketDepth * 0.90f))
        val rawRetract = min(bestDepth * 0.14f, max(0.018f, pocketDepth * 0.20f)).coerceIn(0.016f, 0.036f)
        val retractDist = min(rawRetract, (-anchorSdf * 0.62f).coerceAtLeast(0.012f)).coerceIn(0.012f, 0.036f)
        val restMargin = min(retractDist + 0.008f, (-anchorSdf * 0.88f).coerceAtLeast(0.014f)).coerceAtLeast(0.014f)
        val maxJawAngleRad = ((if (isSnout) 28f else 22f) * PI / 180.0).toFloat()
        val snoutLeverOpen = if (isSnout) pocketDepth * sin(maxJawAngleRad) * 1.15f else 0f
        val maxOpenHeight = if (isSnout) {
            max(snoutLeverOpen, min(halfWidth * 0.62f, max(chinClear * 0.85f, 0.055f))).coerceIn(0.055f, 0.26f)
        } else {
            min(halfWidth * 0.58f, max(chinClear * 0.78f, 0.045f)).coerceIn(0.038f, 0.24f)
        }
        val hingeBack = if (isSnout) max(pocketDepth * 1.10f, min(bestReach * 0.78f, bestDepth * 0.68f)) else pocketDepth * 1.15f
        val hinge = P3(
            center.x - fwd.x * hingeBack - up.x * (maxOpenHeight * 0.06f),
            center.y - fwd.y * hingeBack - up.y * (maxOpenHeight * 0.06f),
            center.z - fwd.z * hingeBack - up.z * (maxOpenHeight * 0.06f),
        )
        // Tongue only where the actual interior width (near tip & mid-mouth) has room (slender beaks stay tongue-free).
        val tipRoomW = bestHalfW * 0.82f
        val hasTongue = tipRoomW >= MIN_TONGUE_HALF_WIDTH && halfWidth >= MIN_TONGUE_HALF_WIDTH &&
            pocketDepth >= MIN_TONGUE_DEPTH && maxOpenHeight >= MIN_TONGUE_OPEN_H
        return Site(
            center = center, hinge = hinge, fwd = fwd, right = right, up = up,
            halfWidth = halfWidth, maxOpenHeight = maxOpenHeight, pocketDepth = pocketDepth,
            retractDist = retractDist, maxJawAngleRad = maxJawAngleRad,
            isSnout = isSnout, drawnLine = null, drawnPath = null, lipRadius = 0f, hasTongue = hasTongue,
            anchor = anchor, restMargin = restMargin,
        )
    }

    private fun emitLipCurve(
        out: MeshBuffer,
        path: FloatArray,
        baseR: Float,
        tubeSides: Int,
        offsetX: Float,
        offsetY: Float,
        offsetZ: Float,
    ) {
        val shifted = if (offsetX == 0f && offsetY == 0f && offsetZ == 0f) {
            path
        } else {
            FloatArray(path.size) { i ->
                when (i % 3) {
                    0 -> path[i] + offsetX
                    1 -> path[i] + offsetY
                    else -> path[i] + offsetZ
                }
            }
        }
        Curve.tube(out, shifted, tubeSides) { u ->
            val arch = sin(u * PI).toFloat().coerceAtLeast(0f).pow(0.60f)
            baseR * (0.18f + 0.82f * arch)
        }
    }

    /**
     * Emits the dark inner palate + curved deep throat backdrop (`cavityUpperRange`),
     * parked strictly inside the head SDF at rest so nothing shows when closed.
     */
    private fun emitCavityUpper(out: MeshBuffer, s: Site, field: SculptField): IntRange {
        val start = out.vertexCount
        val cols = 7
        val rows = 5 // row 0 = lower-back throat edge, row 2 = deep throat center, row 4 = upper front lip rim
        val grid = IntArray((rows + 1) * (cols + 1))
        val hasDrawn = s.drawnLine != null
        val backZ = -s.retractDist - s.pocketDepth * 0.62f
        val frontZ = -s.retractDist - if (hasDrawn) 0.010f else 0.022f
        val safeW = s.halfWidth * (if (hasDrawn) 0.88f else 0.80f)
        val upH = s.maxOpenHeight * (if (hasDrawn) 0.20f else 0.08f)
        val downThroatH = s.maxOpenHeight * 0.80f

        for (r in 0..rows) {
            val v = r.toFloat() / rows // 0 = bottom of throat back, 0.5 = deep throat apex, 1 = front upper lip edge
            val isBackWall = v < 0.5f
            val localZ: Float
            val localYBase: Float
            val depthShade: Float
            if (isBackWall) {
                val t = v * 2f // 0 (bottom back) -> 1 (mid back)
                localZ = backZ - 0.004f * (1f - t)
                localYBase = -downThroatH * (1f - t)
                depthShade = 0.08f + 0.05f * (1f - t)
            } else {
                val t = (v - 0.5f) * 2f // 0 (deep throat) -> 1 (front upper lip)
                localZ = backZ + (frontZ - backZ) * t
                localYBase = upH * sin(t * PI * 0.5).toFloat()
                depthShade = 0.08f + 0.14f * t
            }
            val colHex = mixRgb(0x0B0609, 0x261419, depthShade)
            out.color(colHex)
            for (c in 0..cols) {
                val u = c.toFloat() / cols * 2f - 1f // -1..+1
                val arch = sqrt(max(0f, 1f - u * u))
                val lx = u * safeW * (if (isBackWall) 0.84f else (0.84f + 0.16f * ((v - 0.5f) * 2f)))
                val ly = localYBase * (0.28f + 0.72f * arch)
                val lz = localZ - (1f - arch) * s.pocketDepth * 0.14f
                val p = pullStrictlyInside(toWorld(s, lx, ly, lz), s, field, margin = s.restMargin)
                grid[r * (cols + 1) + c] = out.vertex(p.x, p.y, p.z)
            }
        }
        // Winding faces +fwd (toward viewer looking into the open mouth).
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val a = grid[r * (cols + 1) + c]
                val b = grid[r * (cols + 1) + c + 1]
                val d = grid[(r + 1) * (cols + 1) + c]
                val e = grid[(r + 1) * (cols + 1) + c + 1]
                out.triangle(a, b, e)
                out.triangle(a, e, d)
            }
        }
        return start until out.vertexCount
    }

    /**
     * Emits the dark inner lower jaw floor (`cavityLowerRange`) that hinges downward with the jaw when calling,
     * parked strictly inside the head SDF at rest.
     */
    private fun emitCavityLower(out: MeshBuffer, s: Site, field: SculptField): IntRange {
        val start = out.vertexCount
        val cols = 7
        val rows = 3
        val grid = IntArray((rows + 1) * (cols + 1))
        val backZ = -s.retractDist - s.pocketDepth * 0.62f
        val frontZ = -s.retractDist - 0.010f
        val safeW = s.halfWidth * 0.88f
        val floorCup = s.maxOpenHeight * 0.24f

        for (r in 0..rows) {
            val v = r.toFloat() / rows // 0 = throat back, 1 = front lower lip edge
            val localZ = backZ + (frontZ - backZ) * v
            val colHex = mixRgb(0x0E070B, 0x29151B, v)
            out.color(colHex)
            for (c in 0..cols) {
                val u = c.toFloat() / cols * 2f - 1f
                val arch = sqrt(max(0f, 1f - u * u))
                val lx = u * safeW * (0.82f + 0.18f * v)
                val ly = -floorCup * arch * (0.4f + 0.6f * (1f - v)) - 0.008f
                val lz = localZ - (1f - arch) * s.pocketDepth * 0.12f
                val p = pullStrictlyInside(toWorld(s, lx, ly, lz), s, field, margin = s.restMargin)
                grid[r * (cols + 1) + c] = out.vertex(p.x, p.y, p.z)
            }
        }
        // Top-facing floor (+up / +fwd toward viewer).
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val a = grid[r * (cols + 1) + c]
                val b = grid[r * (cols + 1) + c + 1]
                val d = grid[(r + 1) * (cols + 1) + c]
                val e = grid[(r + 1) * (cols + 1) + c + 1]
                out.triangle(a, e, b)
                out.triangle(a, d, e)
            }
        }
        return start until out.vertexCount
    }

    /**
     * Emits a soft, ink-harmonized 3D tongue cushion (`tongueRange`) resting on the lower floor inside the mouth,
     * parked strictly inside the head SDF at rest and hinging into view with the lower jaw when calling.
     */
    private fun emitTongue(out: MeshBuffer, s: Site, field: SculptField, skinTint: Int): IntRange {
        val start = out.vertexCount
        val cols = 6
        val rows = 4
        val topGrid = IntArray((rows + 1) * (cols + 1))
        val backZ = -s.retractDist - s.pocketDepth * 0.56f
        val tipZ = -s.retractDist - 0.016f
        val halfW = s.halfWidth * 0.56f
        val thick = min(s.maxOpenHeight * 0.30f, halfW * 0.42f).coerceIn(0.012f, 0.048f)
        // Warm muted cinnabar-rose gently harmonized toward the subject's ink palette (never neon).
        val tipColor = mixRgb(0xAD5256, skinTint, 0.16f)
        val rootColor = mixRgb(0x4E1E24, 0x1A0B0E, 0.25f)

        for (r in 0..rows) {
            val v = r.toFloat() / rows // 0 = throat root, 1 = rounded tongue tip
            val widthEnv = sin(min(1f, v * 0.72f + 0.28f) * PI * 0.85).toFloat().coerceAtLeast(0.18f)
            val localZ = backZ + (tipZ - backZ) * v
            val colHex = mixRgb(rootColor, tipColor, v.pow(0.75f))
            out.color(colHex)
            for (c in 0..cols) {
                val u = c.toFloat() / cols * 2f - 1f // -1..+1
                val round = sqrt(max(0f, 1f - u * u))
                val tipTaper = sqrt(max(0f, 1f - max(0f, v - 0.72f) / 0.28f)).coerceAtLeast(0.15f)
                val groove = 1f - 0.16f * (1f - u * u) // subtle central tongue groove
                val lx = u * halfW * widthEnv
                val ly = -s.maxOpenHeight * 0.18f + thick * round * tipTaper * groove
                val lz = localZ - (1f - round) * (tipZ - backZ) * 0.12f * v
                val p = pullStrictlyInside(toWorld(s, lx, ly, lz), s, field, margin = s.restMargin)
                topGrid[r * (cols + 1) + c] = out.vertex(p.x, p.y, p.z)
            }
        }
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val a = topGrid[r * (cols + 1) + c]
                val b = topGrid[r * (cols + 1) + c + 1]
                val d = topGrid[(r + 1) * (cols + 1) + c]
                val e = topGrid[(r + 1) * (cols + 1) + c + 1]
                out.triangle(a, e, b)
                out.triangle(a, d, e)
            }
        }
        // Soft underside rim along the front half so the tongue reads as plump 3D from 3/4 angles.
        out.color(mixRgb(rootColor, tipColor, 0.45f))
        val rimBase = out.vertexCount
        val tipRow = rows * (cols + 1)
        for (c in 0..cols) {
            val u = c.toFloat() / cols * 2f - 1f
            val lx = u * halfW * 0.48f
            val ly = -s.maxOpenHeight * 0.22f - thick * 0.22f
            val lz = tipZ - 0.010f
            val p = pullStrictlyInside(toWorld(s, lx, ly, lz), s, field, margin = s.restMargin)
            out.vertex(p.x, p.y, p.z)
        }
        for (c in 0 until cols) {
            val t0 = topGrid[tipRow + c]
            val t1 = topGrid[tipRow + c + 1]
            val b0 = rimBase + c
            val b1 = rimBase + c + 1
            out.triangle(t0, b0, b1)
            out.triangle(t0, b1, t1)
        }
        return start until out.vertexCount
    }

    /** Finds the deepest interior point along `-fwd` behind the mouth surface so rest retraction never exceeds skull thickness. */
    private fun findDeepestAnchor(field: SculptField, surface: P3, fwd: P3, maxDist: Float): Pair<P3, Float> {
        var bestPt = P3(surface.x - fwd.x * 0.04f, surface.y - fwd.y * 0.04f, surface.z - fwd.z * 0.04f)
        var bestSdf = field.sample(bestPt.x, bestPt.y, bestPt.z)
        var d = 0.02f
        val end = max(0.06f, maxDist)
        while (d <= end) {
            val px = surface.x - fwd.x * d
            val py = surface.y - fwd.y * d
            val pz = surface.z - fwd.z * d
            val s = field.sample(px, py, pz)
            if (s < bestSdf) {
                bestSdf = s
                bestPt = P3(px, py, pz)
            }
            d += 0.015f
        }
        return bestPt to bestSdf
    }

    /** Ensures every closed-mouth interior vertex sits strictly inside the head SDF (`field <= -margin`). */
    private fun pullStrictlyInside(p: P3, s: Site, field: SculptField, margin: Float): P3 {
        var px = p.x; var py = p.y; var pz = p.z
        var sd = field.sample(px, py, pz)
        if (sd <= -margin) return p
        val ax = s.anchor.x; val ay = s.anchor.y; val az = s.anchor.z
        // Binary search along segment p -> anchor so we stay as close to ideal geometry as possible while hitting -margin.
        var lo = 0f
        var hi = 1f
        if (field.sample(ax, ay, az) > -margin) {
            repeat(12) {
                if (sd <= -margin) return P3(px, py, pz)
                px = px * 0.76f + ax * 0.24f
                py = py * 0.76f + ay * 0.24f
                pz = pz * 0.76f + az * 0.24f
                sd = field.sample(px, py, pz)
            }
            return P3(px, py, pz)
        }
        repeat(10) {
            val mid = (lo + hi) * 0.5f
            val mx = p.x + (ax - p.x) * mid
            val my = p.y + (ay - p.y) * mid
            val mz = p.z + (az - p.z) * mid
            if (field.sample(mx, my, mz) <= -margin) hi = mid else lo = mid
        }
        return P3(p.x + (ax - p.x) * hi, p.y + (ay - p.y) * hi, p.z + (az - p.z) * hi)
    }

    private fun toWorld(s: Site, lx: Float, ly: Float, lz: Float): P3 = P3(
        s.center.x + s.right.x * lx + s.up.x * ly + s.fwd.x * lz,
        s.center.y + s.right.y * lx + s.up.y * ly + s.fwd.y * lz,
        s.center.z + s.right.z * lx + s.up.z * ly + s.fwd.z * lz,
    )

    private fun conformCurve(path: FloatArray, field: SculptField, proudOffset: Float) {
        for (i in path.indices step 3) {
            var px = path[i]; var py = path[i + 1]; var pz = path[i + 2]
            repeat(3) {
                val sd = field.sample(px, py, pz) - proudOffset
                if (abs(sd) > 0.28f) return@repeat
                val n = fieldNormal(field, px, py, pz)
                px -= n.x * sd; py -= n.y * sd; pz -= n.z * sd
            }
            path[i] = px; path[i + 1] = py; path[i + 2] = pz
        }
    }

    private fun probeInteriorDepth(field: SculptField, surface: P3, fwd: P3, maxDist: Float): Float {
        var d = 0.02f
        var inside = 0f
        while (d <= maxDist) {
            val s = field.sample(surface.x - fwd.x * d, surface.y - fwd.y * d, surface.z - fwd.z * d)
            if (s <= 0f) {
                inside = d
            } else if (inside > 0.02f) {
                return inside
            }
            d += 0.02f
        }
        return inside
    }

    private fun probeHalfWidth(field: SculptField, origin: P3, right: P3, maxW: Float): Float {
        var posW = 0f; var negW = 0f
        var w = 0.02f
        while (w <= maxW) {
            if (field.sample(origin.x + right.x * w, origin.y + right.y * w, origin.z + right.z * w) <= 0f) posW = w else break
            w += 0.02f
        }
        w = 0.02f
        while (w <= maxW) {
            if (field.sample(origin.x - right.x * w, origin.y - right.y * w, origin.z - right.z * w) <= 0f) negW = w else break
            w += 0.02f
        }
        return min(posW, negW).let { if (it < 0.02f) max(posW, negW) * 0.7f else it }
    }

    private fun probeDownClearance(field: SculptField, origin: P3, up: P3, maxD: Float): Float {
        var d = 0.02f
        var clear = 0f
        while (d <= maxD) {
            if (field.sample(origin.x - up.x * d, origin.y - up.y * d, origin.z - up.z * d) <= 0f) clear = d else break
            d += 0.02f
        }
        return clear
    }

    private fun fieldNormal(field: SculptField, x: Float, y: Float, z: Float): P3 {
        val e = max(field.step, 0.02f)
        val gx = field.sample(x + e, y, z) - field.sample(x - e, y, z)
        val gy = field.sample(x, y + e, z) - field.sample(x, y - e, z)
        val gz = field.sample(x, y, z + e) - field.sample(x, y, z - e)
        return DetailBuilder.unit(P3(gx, gy, gz))
    }

    private fun dist(a: P3, b: P3): Float {
        val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun mixRgb(a: Int, b: Int, tIn: Float): Int {
        val t = tIn.coerceIn(0f, 1f)
        val ar = (a ushr 16) and 0xFF; val ag = (a ushr 8) and 0xFF; val ab = a and 0xFF
        val br = (b ushr 16) and 0xFF; val bg = (b ushr 8) and 0xFF; val bb = b and 0xFF
        val r = (ar + (br - ar) * t).toInt().coerceIn(0, 255)
        val g = (ag + (bg - ag) * t).toInt().coerceIn(0, 255)
        val bl = (ab + (bb - ab) * t).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or bl
    }
}
