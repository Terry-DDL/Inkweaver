package dev.inkweaver.app.content

import dev.inkweaver.app.form.BondWord
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.paint.ItemMesh
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.WorldHabitat
import dev.inkweaver.app.paint.WorldKit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Measured signature of the person's drawing hand extracted solely from their own strokes (IW-208).
 * Drives width, speed, wobble, angularity, simplification coarseness, gaps and open/closed ends.
 */
data class HandProfile(
    val meanSpeed: Float,
    val speedSpread: Float,
    val meanPressure: Float,
    val pressureSpread: Float,
    val startSpeedBias: Float,
    val endSpeedBias: Float,
    val wobbleAmp: Float,
    val wobbleWave: Float,
    val angularity: Float,
    val coarseness: Float,
    val gapTendency: Float,
    val gapSize: Float,
    val openEndRate: Float,
    val overshootRate: Float,
    val sampleStep: Float,
    val estimatedInkHalfWidth: Float,
    val meanStrokeLength: Float,
)

/**
 * Adds the story of a visit around a person's drawing in the person's own hand (IW-208).
 *
 * Contract:
 * 1. The person's strokes are returned first, bit-for-bit unchanged.
 * 2. New strokes never cross any drawn stroke and stay clear by a brush-proportional margin.
 * 3. Every added stroke matches the measured [HandProfile] (width, speed, wobble, angularity, gaps, open/closed ends).
 * 4. Every added mark comes from the visit ([StoryLog]) and [WorldLayout] (simplified 3D model parts), never stock or species lists.
 * 5. Sparse: 8 to 25 added strokes, deterministic for the same visit, distinct for different visits.
 * 6. Ordered the way a hand would draw them: ground/hills -> world things -> travel trail -> person -> touch mark.
 */
object StoryStrokes {
    const val MIN_ADDED_STROKES = 8
    const val MAX_ADDED_STROKES = 25

    private const val MARGIN_X = 0.030f
    private const val MARGIN_Y = 0.024f
    private const val MIN_X = FreeInkState.PAPER_MIN_X + MARGIN_X
    private const val MAX_X = FreeInkState.PAPER_MAX_X - MARGIN_X
    private const val MIN_Y = FreeInkState.PAPER_MIN_Y + MARGIN_Y
    private const val MAX_Y = FreeInkState.PAPER_MAX_Y - MARGIN_Y

    private const val SPACE_COLS = 44
    private const val SPACE_ROWS = 24

    /**
     * Returns [drawn] unchanged followed by the added story strokes in drawing order.
     */
    fun of(drawn: List<InkStroke>, log: StoryLog, world: WorldLayout): List<InkStroke> {
        if (drawn.isEmpty()) return emptyList()
        val hand = measureHand(drawn)
        val seed = computeSeed(drawn, log, world)
        val rng = Random(seed)

        val drawnIndex = DrawnGeometry(drawn)
        val clearance = maxOf(0.022f, hand.estimatedInkHalfWidth * 2.85f).coerceAtMost(0.040f)
        val nextIdStart = (drawn.maxOfOrNull { it.id } ?: 0L) + 1001L
        var nextId = nextIdStart

        val space = OpenSpaceMap(drawnIndex)
        val horizonBaseY = chooseHorizonY(drawnIndex, world, log, rng)
        val ground = buildGroundProfile(world, horizonBaseY, drawnIndex, rng)

        val quietNoContact = !log.hadContact
        val meetingSide = computeMeetingSide(log, rng)

        // 1. The meeting is the heart: place the readable 5-7 stroke person first so nothing crowds them.
        var personPlacement: PersonPlacement? = null
        val personStrokes = ArrayList<InkStroke>(7)
        if (log.hasNearestEncounter) {
            val placed = placeAndBuildPerson(
                log = log,
                world = world,
                drawnIndex = drawnIndex,
                ground = ground,
                meetingSide = meetingSide,
                space = space,
                clearance = clearance,
                rng = rng,
            )
            if (placed != null) {
                for (line in placed.lines) {
                    val styled = stylizePolyline(
                        raw = line.points,
                        hand = hand,
                        rng = rng,
                        closed = line.closed,
                        allowMidGap = false,
                        speedOffset = (rng.nextFloat() - 0.5f) * 0.016f,
                        id = nextId++,
                        forceCurved = line.forceCurved,
                    )
                    val safe = sanitizeAgainstDrawn(styled, drawnIndex, clearance)
                    if (safe != null) {
                        personStrokes += safe
                    }
                }
                if (personStrokes.size >= 4) {
                    personPlacement = placed
                    for (s in personStrokes) space.occupyStroke(s, pad = 0.036f)
                } else {
                    personStrokes.clear()
                }
            }
        }

        // 2. Touch accent: 1-2 gentle curved warmth marks right between the reaching hand and the being.
        val touchStrokes = ArrayList<InkStroke>(2)
        if (log.touches.isNotEmpty()) {
            val markLines = buildTouchMark(
                touches = log.touches,
                drawnIndex = drawnIndex,
                person = personPlacement,
                space = space,
                clearance = clearance,
                rng = rng,
            )
            for (line in markLines) {
                val styled = stylizePolyline(
                    raw = line.points,
                    hand = hand,
                    rng = rng,
                    closed = line.closed,
                    allowMidGap = false,
                    speedOffset = (rng.nextFloat() - 0.5f) * 0.015f,
                    id = nextId++,
                    forceCurved = line.forceCurved,
                )
                val safe = sanitizeAgainstDrawn(styled, drawnIndex, clearance)
                if (safe != null) {
                    touchStrokes += safe
                    space.occupyStroke(safe, pad = 0.012f)
                }
            }
        }

        // 3. What it did, seen: long expressive trail leading the eye (curved air, prints row, dive rings, near arcs).
        val trailStrokes = ArrayList<InkStroke>(8)
        val hasWay = log.pathLength > 0.25f || log.shows.isNotEmpty() || log.nearCount >= 2
        if (hasWay) {
            val trailLines = buildStoryTrail(
                log = log,
                drawnIndex = drawnIndex,
                person = personPlacement,
                ground = ground,
                meetingSide = meetingSide,
                clearance = clearance,
                space = space,
                hand = hand,
                rng = rng,
            )
            for (line in trailLines) {
                val clipped = clipPolylineOutsideDrawn(line.points, drawnIndex, clearance)
                for (seg in clipped) {
                    if (polylineLength(seg) < 0.009f) continue
                    val styled = stylizePolyline(
                        raw = seg,
                        hand = hand,
                        rng = rng,
                        closed = line.closed,
                        allowMidGap = false,
                        speedOffset = (rng.nextFloat() - 0.5f) * 0.018f,
                        id = nextId++,
                        forceCurved = line.forceCurved,
                    )
                    val safe = sanitizeAgainstDrawn(styled, drawnIndex, clearance)
                    if (safe != null) {
                        trailStrokes += safe
                        space.occupyStroke(safe, pad = 0.016f)
                    }
                }
            }
        }

        // 4. Recognisable world things from 3D model parts (3-7 strokes each), smaller, behind; 0-1 with person, 1-2 quiet.
        val worldGroups = ArrayList<StrokeGroup>(2)
        val selectedItems = selectRecognisableWorldItems(world, log, rng)
        val habitat = habitatOf(world)
        val maxItems = if (quietNoContact) 2 else 1
        var placedItems = 0
        val placedItemXs = ArrayList<Float>(2)
        val usedSoFar = personStrokes.size + touchStrokes.size + trailStrokes.size
        for ((idx, item) in selectedItems.withIndex()) {
            if (placedItems >= maxItems) break
            val remainingBudget = MAX_ADDED_STROKES - (usedSoFar + worldGroups.sumOf { it.strokes.size } + 2)
            if (remainingBudget < 3) break

            val mesh = WorldKit.build(
                kind = item.kind,
                variant = Math.floorMod((seed + idx * 31L).toInt(), WorldKit.variants(item.kind)),
                level = 2,
                seed = seed xor (idx.toLong() * -7046029254386353131L),
                habitat = habitat,
            )
            val viewYaw = item.yaw + (rng.nextFloat() - 0.5f) * 0.30f
            val partLines = projectModelPartsToLines(
                kind = item.kind,
                mesh = mesh,
                viewYaw = viewYaw,
                maxStrokes = remainingBudget.coerceIn(3, 6),
            ).let { if (item.kind == WorldKind.PAGODA || item.kind == WorldKind.GATE) loosened(it, rng) else it }
            if (partLines.size !in 3..7) continue

            val pref = preferredWorldItemPlacement(
                item = item,
                index = placedItems,
                ground = ground,
                drawnIndex = drawnIndex,
                person = personPlacement,
                placedItemXs = placedItemXs,
                rng = rng,
            )
            val placed = placeProjectedItem(
                lines = partLines,
                prefX = pref.prefX,
                prefY = pref.prefY,
                targetW = pref.w,
                targetH = pref.h,
                ground = ground,
                space = space,
                drawnIndex = drawnIndex,
                clearance = clearance,
                placedItemXs = placedItemXs,
            ) ?: continue

            val itemStrokes = ArrayList<InkStroke>(placed.lines.size)
            for (line in placed.lines) {
                val styled = stylizePolyline(
                    raw = line.points,
                    hand = hand,
                    rng = rng,
                    closed = line.closed,
                    allowMidGap = false,
                    speedOffset = (rng.nextFloat() - 0.5f) * 0.018f,
                    id = nextId++,
                    forceCurved = line.forceCurved,
                )
                val safe = sanitizeAgainstDrawn(styled, drawnIndex, clearance)
                if (safe != null) {
                    itemStrokes += safe
                }
            }
            if (itemStrokes.size >= 3) {
                for (s in itemStrokes) space.occupyStroke(s, pad = 0.036f)
                placedItemXs += placed.centerX
                worldGroups += StrokeGroup(
                    priority = if (placedItems == 0) Priority.WORLD_MAIN else Priority.WORLD_EXTRA,
                    strokes = itemStrokes,
                )
                placedItems++
            }
        }

        // 5. Ground & hills: broken hand line, hills as hills, never crossing through world items or person!
        val groundLines = buildBrokenGroundAndHills(
            world = world,
            ground = ground,
            drawnIndex = drawnIndex,
            person = personPlacement,
            placedItemXs = placedItemXs,
            quietNoContact = quietNoContact,
            rng = rng,
        )
        val horizonStrokes = ArrayList<InkStroke>(4)
        for (line in groundLines) {
            val clipped = clipPolylineOutsideDrawnAndSpace(
                pts = line.points,
                drawn = drawnIndex,
                space = space,
                margin = clearance,
                avoidSpace = !line.allowNearBase,
            )
            val minSegLen = if (line.allowNearBase) 0.055f else 0.110f
            for (seg in clipped) {
                if (polylineLength(seg) < minSegLen) continue
                val styled = stylizePolyline(
                    raw = seg,
                    hand = hand,
                    rng = rng,
                    closed = false,
                    allowMidGap = hand.gapTendency > 0.45f && polylineLength(seg) > 0.24f,
                    speedOffset = (rng.nextFloat() - 0.5f) * 0.018f,
                    id = nextId++,
                    forceCurved = line.forceCurved,
                )
                val safe = sanitizeAgainstDrawn(styled, drawnIndex, clearance)
                if (safe != null) {
                    horizonStrokes += safe
                    space.occupyStroke(safe, pad = 0.016f)
                }
            }
        }

        // Assemble strictly in human drawing order: horizon/hills -> world -> trail -> person -> touch.
        val rawGroups = ArrayList<StrokeGroup>(8)
        if (horizonStrokes.isNotEmpty()) rawGroups += StrokeGroup(Priority.HORIZON, horizonStrokes)
        rawGroups.addAll(worldGroups)
        if (trailStrokes.isNotEmpty()) rawGroups += StrokeGroup(Priority.TRAIL, trailStrokes)
        if (personStrokes.isNotEmpty()) rawGroups += StrokeGroup(Priority.PERSON, personStrokes)
        if (touchStrokes.isNotEmpty()) rawGroups += StrokeGroup(Priority.TOUCH, touchStrokes)

        var added = assembleInDrawingOrder(rawGroups)

        // Ensure sparse minimum floor (only gentle broken hill echoes if a degenerate scene came up short).
        if (added.size < MIN_ADDED_STROKES) {
            val extras = buildQuietHillFallback(
                needed = MIN_ADDED_STROKES - added.size,
                world = world,
                ground = ground,
                hand = hand,
                drawnIndex = drawnIndex,
                space = space,
                clearance = clearance,
                rng = rng,
                nextId = { nextId++ },
            )
            if (extras.isNotEmpty()) {
                val headEnd = rawGroups.takeWhile {
                    it.priority == Priority.HORIZON || it.priority == Priority.WORLD_MAIN || it.priority == Priority.WORLD_EXTRA
                }.sumOf { it.strokes.size }
                val merged = ArrayList<InkStroke>(added.size + extras.size)
                merged.addAll(added.subList(0, headEnd.coerceAtMost(added.size)))
                merged.addAll(extras)
                merged.addAll(added.subList(headEnd.coerceAtMost(added.size), added.size))
                added = merged
            }
        }

        if (added.size > MAX_ADDED_STROKES) {
            added = trimToBudget(rawGroups, MAX_ADDED_STROKES)
        }

        // Final hard guarantee: drawn strokes come first bit-for-bit unchanged; no added stroke crosses drawn.
        val finalAdded = added
            .filter { !crossesOrTooClose(it, drawnIndex, clearance * 0.90f) }
            .mapIndexed { idx, s -> s.copy(id = nextIdStart + idx) }
        val result = ArrayList<InkStroke>(drawn.size + finalAdded.size)
        result.addAll(drawn)
        result.addAll(finalAdded)
        return result
    }

    // -------------------------------------------------------------------------
    // Stage 1: Hand Profiling (width, speed, wobble, angularity, gaps, open/closed)
    // -------------------------------------------------------------------------

    internal fun measureHand(drawn: List<InkStroke>): HandProfile {
        var speedWeighted = 0.0
        var speedSqWeighted = 0.0
        var pressWeighted = 0.0
        var pressSqWeighted = 0.0
        var weightTotal = 0.0
        var startSpeedSum = 0.0
        var endSpeedSum = 0.0
        var midSpeedSum = 0.0
        var speedStrokeCount = 0

        var totalLen = 0f
        var strokeCountWithLen = 0
        var spacingSum = 0f
        var spacingCount = 0

        var wobbleSqSum = 0.0
        var wobbleSamples = 0
        var wobbleZeroCrossings = 0
        var wobbleArcTotal = 0f

        var sharpAngleSum = 0f
        var totalAngleSum = 0f

        var closedStrokes = 0
        var multiPointStrokes = 0
        var featureSegSum = 0f
        var featureSegCount = 0

        val endpoints = ArrayList<Pair<Int, PaperPoint>>()
        val strokeSegments = ArrayList<Pair<Int, List<PaperPoint>>>()

        for ((sIdx, stroke) in drawn.withIndex()) {
            val pts = stroke.points
            if (pts.isEmpty()) continue
            val n = pts.size
            val hasSpd = stroke.speeds.size == n
            val hasPrs = stroke.pressures.size == n

            var sLen = 0f
            for (i in 1 until n) {
                val d = hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
                sLen += d
                if (d > 1e-4f) {
                    spacingSum += d
                    spacingCount++
                }
            }
            if (sLen > 0.005f) {
                totalLen += sLen
                strokeCountWithLen++
            }

            for (i in 0 until n) {
                val segW = when {
                    n == 1 -> 0.01f
                    i == 0 -> hypot(pts[1].x - pts[0].x, pts[1].y - pts[0].y) * 0.5f
                    i == n - 1 -> hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y) * 0.5f
                    else -> (hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y) +
                        hypot(pts[i + 1].x - pts[i].x, pts[i + 1].y - pts[i].y)) * 0.5f
                }.coerceAtLeast(0.002f).toDouble()
                val u = if (n > 1) i.toFloat() / (n - 1) else 0f
                val sp = if (hasSpd) stroke.speeds[i].coerceIn(0f, 1f) else (0.14f + 0.34f * sin(u * PI.toFloat()) + 0.36f * u * u)
                val pr = if (hasPrs) stroke.pressures[i].coerceIn(0.15f, 1f) else (0.78f - 0.22f * u)
                speedWeighted += sp * segW
                speedSqWeighted += sp * sp * segW
                pressWeighted += pr * segW
                pressSqWeighted += pr * pr * segW
                weightTotal += segW
            }
            if (n >= 4 && hasSpd) {
                startSpeedSum += stroke.speeds.first()
                endSpeedSum += stroke.speeds.last()
                midSpeedSum += stroke.speeds[n / 2]
                speedStrokeCount++
            }

            if (n >= 2 && sLen > 0.012f) {
                multiPointStrokes++
                endpoints += sIdx to pts.first()
                endpoints += sIdx to pts.last()
                strokeSegments += sIdx to pts

                val endGap = hypot(pts.last().x - pts.first().x, pts.last().y - pts.first().y)
                if (sLen > 0.04f && endGap < maxOf(0.016f, sLen * 0.07f)) {
                    closedStrokes++
                }

                // Feature coarseness via RDP at 0.006 m.
                val simp = simplifyRdp(pts, 0.006f)
                for (i in 1 until simp.size) {
                    featureSegSum += hypot(simp[i].x - simp[i - 1].x, simp[i].y - simp[i - 1].y)
                    featureSegCount++
                }

                // Resample uniformly at 0.0045 m to measure hand tremor (wobble) and angularity.
                if (sLen >= 0.032f) {
                    val uniform = resampleUniform(pts, 0.0045f)
                    if (uniform.size >= 11) {
                        var prevSign = 0
                        var runArc = 0f
                        for (i in 5 until uniform.size - 5) {
                            val maxDx = uniform[i].x - uniform[i - 5].x
                            val maxDy = uniform[i].y - uniform[i - 5].y
                            val mbx = uniform[i + 5].x - uniform[i].x
                            val mby = uniform[i + 5].y - uniform[i].y
                            val mla = hypot(maxDx, maxDy)
                            val mlb = hypot(mbx, mby)
                            if (mla < 1e-4f || mlb < 1e-4f) continue
                            val mDot = ((maxDx * mbx + maxDy * mby) / (mla * mlb)).coerceIn(-1f, 1f)
                            val macroAng = kotlin.math.acos(mDot)
                            totalAngleSum += macroAng
                            if (macroAng > 0.65f) {
                                sharpAngleSum += macroAng
                                prevSign = 0
                                continue
                            }
                            val ax = uniform[i - 3].x; val ay = uniform[i - 3].y
                            val bx = uniform[i + 3].x; val by = uniform[i + 3].y
                            val chx = bx - ax; val chy = by - ay
                            val chl = hypot(chx, chy).coerceAtLeast(1e-5f)
                            val nx = -chy / chl; val ny = chx / chl
                            val mx = (ax + bx) * 0.5f; val my = (ay + by) * 0.5f
                            val residual = (uniform[i].x - mx) * nx + (uniform[i].y - my) * ny
                            wobbleSqSum += residual * residual
                            wobbleSamples++
                            runArc += 0.0045f
                            val sg = if (residual > 0.00020f) 1 else if (residual < -0.00020f) -1 else 0
                            if (sg != 0 && prevSign != 0 && sg != prevSign) {
                                wobbleZeroCrossings++
                            }
                            if (sg != 0) prevSign = sg
                        }
                        wobbleArcTotal += runArc
                    }
                }
            }
        }

        // Measure junction gaps and overshoots between strokes.
        val nearGaps = ArrayList<Float>()
        var nearJunctionCount = 0
        var openGapCount = 0
        var overshootCount = 0
        for ((sIdx, ep) in endpoints) {
            var bestDist = Float.POSITIVE_INFINITY
            var hitInterior = false
            for ((otherIdx, otherPts) in strokeSegments) {
                if (otherIdx == sIdx) continue
                for (i in 1 until otherPts.size) {
                    val d = pointToSegmentDist(ep, otherPts[i - 1], otherPts[i])
                    if (d < bestDist) {
                        bestDist = d
                        val dEnd = minOf(
                            hypot(ep.x - otherPts.first().x, ep.y - otherPts.first().y),
                            hypot(ep.x - otherPts.last().x, ep.y - otherPts.last().y),
                        )
                        hitInterior = d < dEnd - 0.004f
                    }
                }
            }
            if (bestDist < 0.036f) {
                nearJunctionCount++
                if (bestDist > 0.0045f) {
                    openGapCount++
                    nearGaps += bestDist
                } else if (hitInterior && bestDist < 0.005f) {
                    overshootCount++
                }
            }
        }

        val meanSpd = if (weightTotal > 0.0) (speedWeighted / weightTotal).toFloat().coerceIn(0.05f, 0.92f) else 0.34f
        val varSpd = if (weightTotal > 0.0) ((speedSqWeighted / weightTotal) - meanSpd * meanSpd).coerceAtLeast(0.0) else 0.01
        val spdSpread = sqrt(varSpd).toFloat().coerceIn(0.03f, 0.22f)

        val meanPrs = if (weightTotal > 0.0) (pressWeighted / weightTotal).toFloat().coerceIn(0.22f, 0.96f) else 0.72f
        val varPrs = if (weightTotal > 0.0) ((pressSqWeighted / weightTotal) - meanPrs * meanPrs).coerceAtLeast(0.0) else 0.008
        val prsSpread = sqrt(varPrs).toFloat().coerceIn(0.02f, 0.18f)

        val startBias = if (speedStrokeCount > 0) ((startSpeedSum - midSpeedSum) / speedStrokeCount).toFloat().coerceIn(-0.22f, 0.22f) else -0.08f
        val endBias = if (speedStrokeCount > 0) ((endSpeedSum - midSpeedSum) / speedStrokeCount).toFloat().coerceIn(-0.22f, 0.22f) else 0.10f

        val rmsResidual = if (wobbleSamples >= 6) sqrt(wobbleSqSum / wobbleSamples).toFloat() else 0.0005f
        val wobbleAmp = (rmsResidual * 1.45f).coerceIn(0.00025f, 0.0075f)
        val wobbleWave = if (wobbleZeroCrossings >= 2 && wobbleArcTotal > 0.04f) {
            (2f * wobbleArcTotal / wobbleZeroCrossings).coerceIn(0.014f, 0.046f)
        } else {
            0.024f
        }

        val angularity = if (totalAngleSum > 0.35f) (sharpAngleSum / totalAngleSum).coerceIn(0f, 1f) else 0.25f
        val meanFeature = if (featureSegCount > 0) featureSegSum / featureSegCount else 0.050f
        val coarseness = (meanFeature * 0.22f).coerceIn(0.0075f, 0.022f)

        val openEndRate = if (multiPointStrokes > 0) (1f - closedStrokes.toFloat() / multiPointStrokes).coerceIn(0f, 1f) else 0.7f
        val gapTendency = if (nearJunctionCount > 0) (openGapCount.toFloat() / nearJunctionCount).coerceIn(0f, 1f) else 0.3f
        val gapSize = if (nearGaps.isNotEmpty()) {
            nearGaps.sort()
            nearGaps[nearGaps.size / 2].coerceIn(0.006f, 0.020f)
        } else {
            0.010f
        }
        val overshootRate = if (nearJunctionCount > 0) (overshootCount.toFloat() / nearJunctionCount).coerceIn(0f, 1f) else 0.15f
        val sampleStep = if (spacingCount > 0) (spacingSum / spacingCount).coerceIn(0.006f, 0.016f) else 0.010f

        val speedFactor = (1.34f - 0.90f * meanSpd).coerceIn(0.38f, 1.36f)
        val pressFactor = (0.52f + 0.78f * meanPrs).coerceIn(0.48f, 1.32f)
        val inkHalfWidth = (8.4f * speedFactor * pressFactor / 950f).coerceIn(0.0045f, 0.016f)
        val meanStrokeLen = if (strokeCountWithLen > 0) totalLen / strokeCountWithLen else 0.22f

        return HandProfile(
            meanSpeed = meanSpd,
            speedSpread = spdSpread,
            meanPressure = meanPrs,
            pressureSpread = prsSpread,
            startSpeedBias = startBias,
            endSpeedBias = endBias,
            wobbleAmp = wobbleAmp,
            wobbleWave = wobbleWave,
            angularity = angularity,
            coarseness = coarseness,
            gapTendency = gapTendency,
            gapSize = gapSize,
            openEndRate = openEndRate,
            overshootRate = overshootRate,
            sampleStep = sampleStep,
            estimatedInkHalfWidth = inkHalfWidth,
            meanStrokeLength = meanStrokeLen,
        )
    }

    // -------------------------------------------------------------------------
    // Stage 2: Ground Profile & Broken Asymmetric Ground / Hills
    // -------------------------------------------------------------------------

    private data class RawLine(
        val points: List<PaperPoint>,
        val closed: Boolean,
        val forceCurved: Boolean = false,
        val allowNearBase: Boolean = false,
    )

    private class GroundProfile(
        val baseY: Float,
        private val sampleXs: FloatArray,
        private val sampleYs: FloatArray,
    ) {
        fun heightAt(x: Float): Float {
            if (sampleXs.isEmpty()) return baseY
            if (x <= sampleXs.first()) return sampleYs.first()
            if (x >= sampleXs.last()) return sampleYs.last()
            var lo = 0
            var hi = sampleXs.lastIndex
            while (hi - lo > 1) {
                val mid = (lo + hi) ushr 1
                if (sampleXs[mid] <= x) lo = mid else hi = mid
            }
            val span = (sampleXs[hi] - sampleXs[lo]).coerceAtLeast(1e-5f)
            val f = ((x - sampleXs[lo]) / span).coerceIn(0f, 1f)
            return sampleYs[lo] + (sampleYs[hi] - sampleYs[lo]) * f
        }
    }

    private fun chooseHorizonY(drawn: DrawnGeometry, world: WorldLayout, log: StoryLog, rng: Random): Float {
        val jitter = (rng.nextFloat() - 0.5f) * 0.016f
        return when {
            world.setting == Setting.AIR || world.ground == Ground.CLOUD || log.travelMode == TravelMode.AIR -> {
                (-0.145f + jitter).coerceIn(MIN_Y + 0.025f, -0.095f)
            }
            world.setting == Setting.UNDERWATER -> {
                (MIN_Y + 0.042f + jitter * 0.5f).coerceIn(MIN_Y + 0.028f, -0.135f)
            }
            else -> {
                // Seat the ground right near the being's feet so the person and being share the same ground plane.
                val base = drawn.minY + drawn.height * 0.05f
                (base + jitter).coerceIn(-0.148f, -0.005f)
            }
        }
    }

    private fun buildGroundProfile(
        world: WorldLayout,
        horizonY: Float,
        drawn: DrawnGeometry,
        rng: Random,
    ): GroundProfile {
        val samples = 36
        val zFar = -18f
        val xSpanWorld = 30f
        val phase = rng.nextFloat() * 6.283f
        val xs = FloatArray(samples + 1)
        val ys = FloatArray(samples + 1)
        val slopeTilt = (rng.nextFloat() - 0.5f) * 0.024f

        for (i in 0..samples) {
            val u = i.toFloat() / samples
            val px = MIN_X + (MAX_X - MIN_X) * u
            val wx = (u - 0.5f) * 2f * xSpanWorld
            val landH = world.land.height(wx, zFar) / Land.LIMIT
            val wingWeight = (abs(px - drawn.centerX) / 0.34f).coerceIn(0.18f, 1.0f)
            val undulation = when {
                world.ground == Ground.WATER || world.setting == Setting.UNDERWATER ->
                    0.009f * sin(u * 7.5f + phase)
                world.setting == Setting.AIR || world.ground == Ground.CLOUD ->
                    0.018f * sin(u * 4.5f + phase) * wingWeight
                else ->
                    (0.016f * sin(u * 4.8f + phase) + 0.014f * landH) * wingWeight + (u - 0.5f) * slopeTilt
            }
            xs[i] = px
            ys[i] = (horizonY + undulation).coerceIn(MIN_Y + 0.018f, MAX_Y - 0.095f)
        }
        return GroundProfile(horizonY, xs, ys)
    }

    private fun buildBrokenGroundAndHills(
        world: WorldLayout,
        ground: GroundProfile,
        drawnIndex: DrawnGeometry,
        person: PersonPlacement?,
        placedItemXs: List<Float>,
        quietNoContact: Boolean,
        rng: Random,
    ): List<RawLine> {
        val lines = ArrayList<RawLine>(4)
        val isAirCloud = world.setting == Setting.AIR || world.ground == Ground.CLOUD
        val isWater = world.setting == Setting.UNDERWATER || world.ground == Ground.WATER

        // Determine asymmetric composition sides from where things actually are.
        val personSide = person?.let { if (it.centerX >= drawnIndex.centerX) 1f else -1f } ?: 0f
        val itemSide = placedItemXs.firstOrNull()?.let { if (it >= drawnIndex.centerX) 1f else -1f } ?: 0f
        val hillSide = when {
            itemSide != 0f -> itemSide
            personSide != 0f -> -personSide
            else -> if (rng.nextBoolean()) -1f else 1f
        }
        val onlyOneGroundSide = isAirCloud || (!quietNoContact && rng.nextFloat() < 0.45f)

        // 1. Broken hand-drawn ground segments (never one flat edge-to-edge bar, never slashing through items).
        if (person != null) {
            val px = person.centerX
            val spanL = 0.068f + rng.nextFloat() * 0.028f
            val spanR = 0.068f + rng.nextFloat() * 0.028f
            val x0 = (px - spanL).coerceIn(MIN_X + 0.01f, MAX_X - 0.08f)
            val x1 = (px + spanR).coerceIn(x0 + 0.07f, MAX_X - 0.01f)
            val yAnchor = person.baseY - 0.006f
            lines += sampleGroundSegment(x0, x1, yAnchor, ground, gentleCurve = isAirCloud || isWater, rng = rng, allowNearBase = true)
        }

        if (!onlyOneGroundSide || person == null) {
            val side = if (personSide != 0f) -personSide else hillSide
            val x0 = if (side < 0f) (MIN_X + 0.018f + rng.nextFloat() * 0.03f) else (drawnIndex.maxX + 0.045f)
            val x1 = if (side < 0f) (drawnIndex.minX - 0.042f) else (MAX_X - 0.018f - rng.nextFloat() * 0.03f)
            if (x1 - x0 >= 0.085f) {
                val yBase = ground.heightAt((x0 + x1) * 0.5f) - 0.004f
                lines += sampleGroundSegment(x0, x1, yBase, ground, gentleCurve = isAirCloud || isWater, rng = rng, allowNearBase = true)
            }
        }

        // 2. Hills as real hills (placed in OPEN background space — NEVER crossing through a world item or leaving severed stubs!).
        val leftHasItem = placedItemXs.any { it < drawnIndex.centerX }
        val rightHasItem = placedItemXs.any { it >= drawnIndex.centerX }
        val chosenHillSide = when {
            !leftHasItem && rightHasItem -> -1f
            leftHasItem && !rightHasItem -> 1f
            personSide != 0f -> -personSide
            else -> hillSide
        }
        val hillSideClearOfItems = placedItemXs.none { (it - drawnIndex.centerX) * chosenHillSide > 0f }
        val hillX0 = if (chosenHillSide < 0f) (MIN_X + 0.012f) else (drawnIndex.maxX + 0.025f).coerceAtMost(MAX_X - 0.22f)
        val hillX1 = if (chosenHillSide < 0f) (drawnIndex.minX - 0.020f).coerceAtLeast(MIN_X + 0.22f) else (MAX_X - 0.012f)
        // Draw a hill crest on an open side (or gently above/beside in air/sand worlds where hills define the place).
        if (hillX1 - hillX0 >= 0.14f && (hillSideClearOfItems || isAirCloud || world.ground == Ground.SAND)) {
            val midX = (hillX0 + hillX1) * 0.5f
            val baseY = (ground.heightAt(midX) + if (isAirCloud) 0.010f else 0.014f)
                .coerceIn(MIN_Y + 0.035f, MAX_Y - 0.12f)
            when {
                isAirCloud -> {
                    val cloudW = (hillX1 - hillX0).coerceAtMost(0.24f)
                    val cx = midX + (rng.nextFloat() - 0.5f) * 0.03f
                    val cy = (baseY + 0.016f).coerceIn(MIN_Y + 0.03f, MAX_Y - 0.08f)
                    val pts = listOf(
                        PaperPoint((cx - cloudW * 0.48f).coerceIn(MIN_X, MAX_X), (cy - 0.006f).coerceIn(MIN_Y, MAX_Y)),
                        PaperPoint((cx - cloudW * 0.22f).coerceIn(MIN_X, MAX_X), (cy + 0.022f).coerceIn(MIN_Y, MAX_Y)),
                        PaperPoint((cx + cloudW * 0.04f).coerceIn(MIN_X, MAX_X), (cy + 0.010f).coerceIn(MIN_Y, MAX_Y)),
                        PaperPoint((cx + cloudW * 0.26f).coerceIn(MIN_X, MAX_X), (cy + 0.026f).coerceIn(MIN_Y, MAX_Y)),
                        PaperPoint((cx + cloudW * 0.48f).coerceIn(MIN_X, MAX_X), (cy - 0.004f).coerceIn(MIN_Y, MAX_Y)),
                    )
                    lines += RawLine(pts, closed = false, forceCurved = true)
                }
                isWater -> {
                    val pts = List(9) { i ->
                        val u = i / 8f
                        val px = hillX0 + (hillX1 - hillX0) * u
                        val py = (baseY + 0.012f * sin(u * PI.toFloat()) + 0.006f * sin(u * 2.5f * PI.toFloat()))
                            .coerceIn(MIN_Y + 0.02f, MAX_Y - 0.05f)
                        PaperPoint(px, py)
                    }
                    lines += RawLine(pts, closed = false, forceCurved = true)
                }
                world.ridge == Ridge.DUNES || world.ground == Ground.SAND -> {
                    // Sweeping asymmetric sand dune crest (clipped outside any watchtower/tree).
                    val peakU = if (chosenHillSide < 0f) 0.34f else 0.66f
                    val hAmp = 0.056f + rng.nextFloat() * 0.022f
                    val dunePts = List(11) { i ->
                        val u = i / 10f
                        val px = hillX0 + (hillX1 - hillX0) * u
                        val t = if (u < peakU) u / peakU else (1f - u) / (1f - peakU)
                        val swell = sin(t.coerceIn(0f, 1f) * PI.toFloat() * 0.5f)
                        val py = (baseY + hAmp * swell * swell).coerceIn(MIN_Y + 0.02f, MAX_Y - 0.045f)
                        PaperPoint(px, py)
                    }
                    lines += RawLine(dunePts, closed = false, forceCurved = true)
                    val peakX = hillX0 + (hillX1 - hillX0) * peakU
                    val peakY = baseY + hAmp
                    val foldDir = if (chosenHillSide < 0f) 1f else -1f
                    lines += RawLine(
                        listOf(
                            PaperPoint(peakX.coerceIn(MIN_X, MAX_X), (peakY - 0.004f).coerceIn(MIN_Y, MAX_Y)),
                            PaperPoint((peakX + foldDir * 0.028f).coerceIn(MIN_X, MAX_X), (baseY + hAmp * 0.45f).coerceIn(MIN_Y, MAX_Y)),
                            PaperPoint((peakX + foldDir * 0.068f).coerceIn(MIN_X, MAX_X), (baseY + 0.004f).coerceIn(MIN_Y, MAX_Y)),
                        ),
                        closed = false,
                        forceCurved = true,
                    )
                }
                world.ridge == Ridge.PEAKS || world.ridge == Ridge.KARST -> {
                    val peakU = if (chosenHillSide < 0f) 0.36f else 0.64f
                    val hAmp = 0.070f + rng.nextFloat() * 0.024f
                    val peakX = hillX0 + (hillX1 - hillX0) * peakU
                    val peakY = (baseY + hAmp).coerceIn(MIN_Y + 0.05f, MAX_Y - 0.035f)
                    if (world.ridge == Ridge.KARST) {
                        val dome = List(11) { i ->
                            val u = i / 10f
                            val px = hillX0 + (hillX1 - hillX0) * u
                            val d = abs(u - peakU) / maxOf(peakU, 1f - peakU)
                            val h = hAmp * (1f - d * d).coerceAtLeast(0f).let { sqrt(it) * it }
                            PaperPoint(px, (baseY + h).coerceIn(MIN_Y + 0.02f, MAX_Y - 0.035f))
                        }
                        lines += RawLine(dome, closed = false, forceCurved = true)
                    } else {
                        val ridgePts = listOf(
                            PaperPoint(hillX0, baseY),
                            PaperPoint(hillX0 + (peakX - hillX0) * 0.52f, baseY + hAmp * 0.46f),
                            PaperPoint(peakX, peakY),
                            PaperPoint(peakX + (hillX1 - peakX) * 0.45f, baseY + hAmp * 0.52f),
                            PaperPoint(hillX1, baseY + 0.005f),
                        )
                        lines += RawLine(ridgePts, closed = false, forceCurved = false)
                    }
                    val foldDir = if (chosenHillSide < 0f) 1f else -1f
                    lines += RawLine(
                        listOf(
                            PaperPoint(peakX, (peakY - 0.008f).coerceIn(MIN_Y, MAX_Y)),
                            PaperPoint((peakX + foldDir * 0.022f).coerceIn(MIN_X, MAX_X), (baseY + hAmp * 0.52f).coerceIn(MIN_Y, MAX_Y)),
                            PaperPoint((peakX + foldDir * 0.052f).coerceIn(MIN_X, MAX_X), (baseY + 0.010f).coerceIn(MIN_Y, MAX_Y)),
                        ),
                        closed = false,
                        forceCurved = true,
                    )
                }
                else -> {
                    val hAmp = 0.054f + rng.nextFloat() * 0.024f
                    val peakU = if (chosenHillSide < 0f) 0.36f else 0.64f
                    val hillPts = List(11) { i ->
                        val u = i / 10f
                        val px = hillX0 + (hillX1 - hillX0) * u
                        val bell = sin(u * PI.toFloat()).coerceAtLeast(0f)
                        val skew = 1f + 0.25f * cos((u - peakU) * PI.toFloat())
                        val py = (baseY + hAmp * bell * bell * skew * 0.85f).coerceIn(MIN_Y + 0.02f, MAX_Y - 0.045f)
                        PaperPoint(px, py)
                    }
                    lines += RawLine(hillPts, closed = false, forceCurved = true)
                    if (quietNoContact && hillX1 - hillX0 > 0.20f) {
                        val sh0 = hillX0 + (hillX1 - hillX0) * 0.28f
                        val sh1 = (hillX1 + 0.06f).coerceAtMost(MAX_X - 0.015f)
                        val shPts = List(8) { i ->
                            val u = i / 7f
                            val px = sh0 + (sh1 - sh0) * u
                            val py = (baseY + 0.036f * sin(u * PI.toFloat())).coerceIn(MIN_Y + 0.02f, MAX_Y - 0.045f)
                            PaperPoint(px, py)
                        }
                        lines += RawLine(shPts, closed = false, forceCurved = true)
                    }
                }
            }
        }

        return lines
    }

    private fun sampleGroundSegment(
        x0: Float,
        x1: Float,
        yAnchor: Float,
        ground: GroundProfile,
        gentleCurve: Boolean,
        rng: Random,
        allowNearBase: Boolean = false,
    ): RawLine {
        val count = 8
        val tilt = (rng.nextFloat() - 0.5f) * 0.008f
        val pts = List(count) { i ->
            val u = i.toFloat() / (count - 1)
            val px = x0 + (x1 - x0) * u
            val gY = ground.heightAt(px)
            val blendY = yAnchor * 0.70f + gY * 0.30f + (u - 0.5f) * tilt
            val arch = if (gentleCurve) 0.008f * sin(u * PI.toFloat()) else 0.003f * sin(u * PI.toFloat())
            PaperPoint(px.coerceIn(MIN_X, MAX_X), (blendY + arch).coerceIn(MIN_Y + 0.014f, MAX_Y - 0.04f))
        }
        return RawLine(pts, closed = false, forceCurved = gentleCurve, allowNearBase = allowNearBase)
    }

    // -------------------------------------------------------------------------
    // Stage 3: The Meeting — Readable 5-7 Stroke Person & Touch Warmth
    // -------------------------------------------------------------------------

    private enum class PersonPose {
        STANDING_NEAR,
        REACHING_TOUCH,
        SITTING_TOUCH,
        SITTING_WAVE,
    }

    private data class PersonPlacement(
        val lines: List<RawLine>,
        val centerX: Float,
        val baseY: Float,
        val height: Float,
        val facingSign: Float,
        val handTip: PaperPoint,
        val pose: PersonPose,
    )

    private fun computeMeetingSide(log: StoryLog, rng: Random): Float {
        if (log.touches.isNotEmpty()) {
            val avgDx = log.touches.map { it.personX - it.atX }.average().toFloat()
            if (abs(avgDx) > 0.05f) return if (avgDx >= 0f) 1f else -1f
        }
        if (log.hasNearestEncounter) {
            val dx = log.nearestPersonX - log.nearestBeingX
            if (abs(dx) > 0.05f) return if (dx >= 0f) 1f else -1f
        }
        return if (rng.nextBoolean()) 1f else -1f
    }

    private fun placeAndBuildPerson(
        log: StoryLog,
        world: WorldLayout,
        drawnIndex: DrawnGeometry,
        ground: GroundProfile,
        meetingSide: Float,
        space: OpenSpaceMap,
        clearance: Float,
        rng: Random,
    ): PersonPlacement? {
        val touched = log.touches.isNotEmpty()
        val stayedLong = log.stayedLong
        val pose = when {
            stayedLong && touched -> PersonPose.SITTING_TOUCH
            stayedLong -> PersonPose.SITTING_WAVE
            touched -> PersonPose.REACHING_TOUCH
            else -> PersonPose.STANDING_NEAR
        }

        // About a third to a half of the being's height — clearly readable as a human figure!
        val idealH = (drawnIndex.height * 0.48f).coerceIn(0.096f, 0.148f)
        val facingSign = -meetingSide // Person on right (+1) faces left (-1) toward being; on left (-1) faces right (+1).
        val isGrounded = log.travelMode == TravelMode.GROUND || log.travelMode == TravelMode.ROLL
        val isAirOrWater = !isGrounded || world.setting == Setting.AIR || world.ground == Ground.CLOUD

        for (scale in floatArrayOf(1.0f, 0.88f, 0.78f)) {
            val h = idealH * scale
            val boxW = if (pose == PersonPose.SITTING_TOUCH || pose == PersonPose.SITTING_WAVE) h * 0.78f else h * 0.68f
            val boxH = if (pose == PersonPose.SITTING_TOUCH || pose == PersonPose.SITTING_WAVE) h * 0.90f else h * 1.04f

            // Place the person CLOSE to the being on the true side where they met, with room for the reaching arm!
            val armMargin = if (touched) h * 0.22f else 0f
            val nearEdgeX = if (meetingSide > 0f) {
                drawnIndex.maxX + clearance * 1.15f + boxW * 0.50f + armMargin
            } else {
                drawnIndex.minX - clearance * 1.15f - boxW * 0.50f - armMargin
            }
            val prefX = nearEdgeX.coerceIn(MIN_X + boxW * 0.55f, MAX_X - boxW * 0.55f)
            val prefBaseY = if (isAirOrWater) {
                ground.heightAt(prefX).coerceIn(MIN_Y + 0.022f, -0.055f)
            } else {
                minOf(drawnIndex.minY + 0.008f, ground.heightAt(prefX) + 0.010f)
                    .coerceIn(MIN_Y + 0.020f, MAX_Y - boxH - 0.02f)
            }

            // Search outward from the meeting edge on the true meeting side first.
            val spot = findPersonSpot(
                prefX = prefX,
                prefBaseY = prefBaseY,
                boxW = boxW,
                boxH = boxH,
                meetingSide = meetingSide,
                drawnIndex = drawnIndex,
                space = space,
                clearance = clearance,
            ) ?: continue

            val built = buildPersonStrokes(
                centerX = spot.x,
                baseY = spot.y,
                height = h,
                facingSign = facingSign,
                pose = pose,
                drawnIndex = drawnIndex,
                clearance = clearance,
                rng = rng,
            )
            // Verify every stroke sits clear of the drawn being.
            val allClear = built.lines.all { l ->
                l.points.all { drawnIndex.minDistToPoint(it) >= clearance * 0.94f }
            }
            if (allClear) return built
        }
        return null
    }

    private fun findPersonSpot(
        prefX: Float,
        prefBaseY: Float,
        boxW: Float,
        boxH: Float,
        meetingSide: Float,
        drawnIndex: DrawnGeometry,
        space: OpenSpaceMap,
        clearance: Float,
    ): PaperPoint? {
        val halfW = boxW * 0.5f
        val halfH = boxH * 0.5f
        // Try stepping outward from right beside the being on the true meeting side.
        val xSteps = 16
        val yOffsets = floatArrayOf(0f, -0.016f, 0.016f, -0.032f, 0.032f, -0.048f)
        for (s in 0 until xSteps) {
            val cx = prefX + meetingSide * (s * 0.016f)
            if (cx - halfW < MIN_X + 0.008f || cx + halfW > MAX_X - 0.008f) break
            for (dy in yOffsets) {
                val baseY = (prefBaseY + dy).coerceIn(MIN_Y + 0.016f, MAX_Y - boxH - 0.014f)
                val cy = baseY + halfH
                if (space.checkBoxClearance(cx, cy, boxW, boxH, clearance) != null) {
                    return PaperPoint(cx, baseY)
                }
            }
        }
        // Fallback: allow searching slightly nearer the paper center if the edge was tight.
        val fallback = space.findOpenBox(
            prefX = prefX,
            prefY = prefBaseY + halfH,
            w = boxW,
            h = boxH,
            clearance = clearance,
            minCenterY = MIN_Y + halfH + 0.01f,
        )
        return fallback?.let { PaperPoint(it.x, (it.y - halfH).coerceIn(MIN_Y + 0.014f, MAX_Y - boxH - 0.012f)) }
    }

    private fun buildPersonStrokes(
        centerX: Float,
        baseY: Float,
        height: Float,
        facingSign: Float,
        pose: PersonPose,
        drawnIndex: DrawnGeometry,
        clearance: Float,
        rng: Random,
    ): PersonPlacement {
        val f = facingSign
        val headR = height * 0.145f
        val sitting = pose == PersonPose.SITTING_TOUCH || pose == PersonPose.SITTING_WAVE
        val reaching = pose == PersonPose.REACHING_TOUCH || pose == PersonPose.SITTING_TOUCH
        val waving = pose == PersonPose.SITTING_WAVE

        val bodyH = if (sitting) height * 0.88f else height
        val hipX = if (sitting) centerX - f * height * 0.09f else centerX
        val hipY = if (sitting) baseY + height * 0.10f else baseY + height * 0.44f
        val lean = when (pose) {
            PersonPose.REACHING_TOUCH -> f * height * 0.095f
            PersonPose.SITTING_TOUCH -> f * height * 0.090f
            PersonPose.STANDING_NEAR -> f * height * 0.030f
            PersonPose.SITTING_WAVE -> -f * height * 0.020f
        }
        val headX = (hipX + lean + f * height * 0.028f).coerceIn(MIN_X + headR, MAX_X - headR)
        val headY = (baseY + bodyH - headR).coerceIn(MIN_Y + headR, MAX_Y - headR)
        val neckX = hipX + lean * 0.82f
        val neckY = headY - headR * 1.15f
        val shoulderX = neckX + f * height * 0.018f
        val shoulderY = neckY - height * 0.055f

        val lines = ArrayList<RawLine>(7)

        // 1. Head: soft curved oval turned slightly toward the being.
        val headPts = List(10) { i ->
            val a = i * (2f * PI.toFloat() / 9f) + 0.30f + (rng.nextFloat() - 0.5f) * 0.08f
            PaperPoint(
                x = (headX + cos(a) * headR * 0.96f).coerceIn(MIN_X, MAX_X),
                y = (headY + sin(a) * headR * 1.06f).coerceIn(MIN_Y, MAX_Y),
            )
        }
        lines += RawLine(headPts, closed = true, forceCurved = true)

        // 2. Torso: natural gentle S-back from neck to hip.
        val midBackX = (neckX + hipX) * 0.5f - f * height * 0.032f
        val midBackY = (neckY + hipY) * 0.5f
        lines += RawLine(
            listOf(
                PaperPoint(neckX.coerceIn(MIN_X, MAX_X), neckY.coerceIn(MIN_Y, MAX_Y)),
                PaperPoint(midBackX.coerceIn(MIN_X, MAX_X), midBackY.coerceIn(MIN_Y, MAX_Y)),
                PaperPoint(hipX.coerceIn(MIN_X, MAX_X), hipY.coerceIn(MIN_Y, MAX_Y)),
            ),
            closed = false,
            forceCurved = true,
        )

        // 3 & 4. Legs: clearly separated front leg & back leg (standing stride OR sitting knees bent forward).
        if (sitting) {
            lines += RawLine(
                listOf(
                    PaperPoint(hipX.coerceIn(MIN_X, MAX_X), hipY.coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint((hipX + f * height * 0.24f).coerceIn(MIN_X, MAX_X), (baseY + height * 0.24f).coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint((hipX + f * height * 0.38f).coerceIn(MIN_X, MAX_X), baseY.coerceIn(MIN_Y, MAX_Y)),
                ),
                closed = false,
                forceCurved = true,
            )
            lines += RawLine(
                listOf(
                    PaperPoint(hipX.coerceIn(MIN_X, MAX_X), hipY.coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint((hipX + f * height * 0.16f).coerceIn(MIN_X, MAX_X), (baseY + height * 0.06f).coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint((hipX + f * height * 0.31f).coerceIn(MIN_X, MAX_X), baseY.coerceIn(MIN_Y, MAX_Y)),
                ),
                closed = false,
                forceCurved = true,
            )
        } else {
            lines += RawLine(
                listOf(
                    PaperPoint(hipX.coerceIn(MIN_X, MAX_X), hipY.coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint((hipX + f * height * 0.15f).coerceIn(MIN_X, MAX_X), (baseY + height * 0.23f).coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint((hipX + f * height * 0.21f).coerceIn(MIN_X, MAX_X), baseY.coerceIn(MIN_Y, MAX_Y)),
                ),
                closed = false,
                forceCurved = false,
            )
            lines += RawLine(
                listOf(
                    PaperPoint(hipX.coerceIn(MIN_X, MAX_X), hipY.coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint((hipX - f * height * 0.10f).coerceIn(MIN_X, MAX_X), (baseY + height * 0.22f).coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint((hipX - f * height * 0.19f).coerceIn(MIN_X, MAX_X), baseY.coerceIn(MIN_Y, MAX_Y)),
                ),
                closed = false,
                forceCurved = false,
            )
        }

        // 5. Front arm (reaching out toward being on touch, waving high on long stay, attentive forward otherwise).
        val beingAimY = (drawnIndex.centerY + drawnIndex.height * 0.06f)
            .coerceIn(baseY + bodyH * 0.42f, (baseY + bodyH * 0.96f).coerceAtMost(MAX_Y - 0.02f))
        val handTip: PaperPoint
        if (reaching) {
            val desiredLen = height * 0.50f
            var reachLen = desiredLen
            var tipX = (shoulderX + f * reachLen).coerceIn(MIN_X + 0.01f, MAX_X - 0.01f)
            var tipY = (shoulderY * 0.40f + beingAimY * 0.60f).coerceIn(MIN_Y + 0.02f, MAX_Y - 0.02f)
            while (reachLen > height * 0.22f && drawnIndex.minDistToPoint(PaperPoint(tipX, tipY)) < clearance * 1.06f) {
                reachLen -= 0.008f
                tipX = (shoulderX + f * reachLen).coerceIn(MIN_X + 0.01f, MAX_X - 0.01f)
                tipY = (shoulderY * 0.45f + beingAimY * 0.55f).coerceIn(MIN_Y + 0.02f, MAX_Y - 0.02f)
            }
            val elbowX = (shoulderX + tipX) * 0.5f
            val elbowY = (shoulderY + tipY) * 0.5f - height * 0.032f
            handTip = PaperPoint(tipX, tipY)
            lines += RawLine(
                listOf(
                    PaperPoint(shoulderX.coerceIn(MIN_X, MAX_X), shoulderY.coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint(elbowX.coerceIn(MIN_X, MAX_X), elbowY.coerceIn(MIN_Y, MAX_Y)),
                    handTip,
                ),
                closed = false,
                forceCurved = true,
            )
        } else if (waving) {
            val elbowX = (shoulderX + f * height * 0.20f).coerceIn(MIN_X + 0.01f, MAX_X - 0.01f)
            val elbowY = (shoulderY + height * 0.12f).coerceIn(MIN_Y + 0.02f, MAX_Y - 0.02f)
            val tipX = (shoulderX + f * height * 0.25f).coerceIn(MIN_X + 0.01f, MAX_X - 0.01f)
            val tipY = (headY + headR * 1.30f).coerceIn(MIN_Y + 0.02f, MAX_Y - 0.018f)
            handTip = PaperPoint(tipX, tipY)
            lines += RawLine(
                listOf(
                    PaperPoint(shoulderX.coerceIn(MIN_X, MAX_X), shoulderY.coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint(elbowX, elbowY),
                    handTip,
                ),
                closed = false,
                forceCurved = true,
            )
        } else {
            val elbowX = (shoulderX + f * height * 0.15f).coerceIn(MIN_X, MAX_X)
            val elbowY = (shoulderY - height * 0.11f).coerceIn(MIN_Y, MAX_Y)
            handTip = PaperPoint((shoulderX + f * height * 0.26f).coerceIn(MIN_X, MAX_X), (shoulderY - height * 0.04f).coerceIn(MIN_Y, MAX_Y))
            lines += RawLine(
                listOf(
                    PaperPoint(shoulderX.coerceIn(MIN_X, MAX_X), shoulderY.coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint(elbowX, elbowY),
                    handTip,
                ),
                closed = false,
                forceCurved = true,
            )
        }

        // 6. Back arm: resting behind on ground when sitting, clearly hanging/balanced behind when standing.
        if (sitting) {
            lines += RawLine(
                listOf(
                    PaperPoint(shoulderX.coerceIn(MIN_X, MAX_X), shoulderY.coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint((hipX - f * height * 0.17f).coerceIn(MIN_X, MAX_X), (baseY + bodyH * 0.36f).coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint((hipX - f * height * 0.25f).coerceIn(MIN_X, MAX_X), baseY.coerceIn(MIN_Y, MAX_Y)),
                ),
                closed = false,
                forceCurved = true,
            )
        } else {
            lines += RawLine(
                listOf(
                    PaperPoint(shoulderX.coerceIn(MIN_X, MAX_X), shoulderY.coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint((shoulderX - f * height * 0.14f).coerceIn(MIN_X, MAX_X), (shoulderY - height * 0.14f).coerceIn(MIN_Y, MAX_Y)),
                    PaperPoint((shoulderX - f * height * 0.19f).coerceIn(MIN_X, MAX_X), (shoulderY - height * 0.27f).coerceIn(MIN_Y, MAX_Y)),
                ),
                closed = false,
                forceCurved = true,
            )
        }

        // 7. When waving (stayed long, no touch), one tiny curved wave shimmer beside the raised hand.
        if (waving) {
            val wx = (handTip.x + f * 0.015f).coerceIn(MIN_X + 0.01f, MAX_X - 0.01f)
            val wy = handTip.y
            val waveArc = List(5) { k ->
                val a = (k - 2) * 0.38f + if (f > 0f) 0f else PI.toFloat()
                PaperPoint(
                    x = (wx + cos(a) * 0.014f).coerceIn(MIN_X, MAX_X),
                    y = (wy + sin(a) * 0.018f).coerceIn(MIN_Y, MAX_Y),
                )
            }
            if (waveArc.all { drawnIndex.minDistToPoint(it) >= clearance * 1.02f }) {
                lines += RawLine(waveArc, closed = false, forceCurved = true)
            }
        }

        return PersonPlacement(
            lines = lines,
            centerX = centerX,
            baseY = baseY,
            height = height,
            facingSign = facingSign,
            handTip = handTip,
            pose = pose,
        )
    }

    private fun buildTouchMark(
        touches: List<StoryTouch>,
        drawnIndex: DrawnGeometry,
        person: PersonPlacement?,
        space: OpenSpaceMap,
        clearance: Float,
        rng: Random,
    ): List<RawLine> {
        val touch = touches.firstOrNull() ?: return emptyList()
        val lively = isLivelyAnswer(touch.answerAction, touch.answerWord)
        val lines = ArrayList<RawLine>(2)

        if (person != null) {
            // Place 1-2 gentle curved warmth arcs right between the reaching hand tip and the being.
            val f = person.facingSign
            val tip = person.handTip
            val aimAng = atan2(drawnIndex.centerY - tip.y, drawnIndex.centerX - tip.x)
            val center = PaperPoint(
                x = (tip.x + cos(aimAng) * 0.010f).coerceIn(MIN_X + 0.01f, MAX_X - 0.01f),
                y = (tip.y + sin(aimAng) * 0.010f).coerceIn(MIN_Y + 0.01f, MAX_Y - 0.01f),
            )
            val ringCount = if (touches.size >= 2 || lively) 2 else 1
            for (rIdx in 0 until ringCount) {
                val radius = 0.014f + rIdx * 0.010f
                val arc = List(6) { k ->
                    val ang = aimAng + (k - 2.5f) * 0.36f
                    PaperPoint(
                        x = (center.x + cos(ang) * radius).coerceIn(MIN_X, MAX_X),
                        y = (center.y + sin(ang) * radius).coerceIn(MIN_Y, MAX_Y),
                    )
                }
                if (arc.all { drawnIndex.minDistToPoint(it) >= clearance * 0.98f }) {
                    lines += RawLine(arc, closed = false, forceCurved = true)
                } else {
                    // Fallback slightly above the hand tip if the gap to the being is tight.
                    val upArc = List(6) { k ->
                        val ang = (PI.toFloat() * 0.5f) + (k - 2.5f) * 0.34f - f * 0.25f
                        PaperPoint(
                            x = (tip.x + cos(ang) * (radius + 0.004f)).coerceIn(MIN_X, MAX_X),
                            y = (tip.y + sin(ang) * (radius + 0.004f) + 0.008f).coerceIn(MIN_Y, MAX_Y),
                        )
                    }
                    if (upArc.all { drawnIndex.minDistToPoint(it) >= clearance * 0.98f }) {
                        lines += RawLine(upArc, closed = false, forceCurved = true)
                    }
                }
            }
            return lines
        }

        // If no person figure could fit, fall back to one gentle arc beside the touched side.
        val side = if (touch.personX - touch.atX >= 0f) 1f else -1f
        val spot = findHaloEdgePoint(drawnIndex, side, 0.35f, clearance * 1.28f)
        if (!space.isOccupied(spot.x, spot.y)) {
            val ang0 = atan2(0.35f, side)
            val arc = List(6) { k ->
                val a = ang0 + (k - 2.5f) * 0.38f + (rng.nextFloat() - 0.5f) * 0.05f
                PaperPoint((spot.x + cos(a) * 0.018f).coerceIn(MIN_X, MAX_X), (spot.y + sin(a) * 0.018f).coerceIn(MIN_Y, MAX_Y))
            }
            lines += RawLine(arc, closed = false, forceCurved = true)
        }
        return lines
    }

    private fun isLivelyAnswer(action: LifeAction?, word: BondWord?): Boolean = when {
        action == LifeAction.SPARKS || action == LifeAction.HOP || action == LifeAction.SPIN ||
            action == LifeAction.FLY || action == LifeAction.SPREAD || action == LifeAction.REAR ||
            action == LifeAction.GLOW || action == LifeAction.PETALS -> true
        word == BondWord.POUNCE || word == BondWord.DANCE || word == BondWord.ROAR ||
            word == BondWord.LUNGE || word == BondWord.ROLL_OVER -> true
        else -> false
    }

    // -------------------------------------------------------------------------
    // Stage 4: What It Did, Seen (curved air, prints to person, dive rings, N arcs)
    // -------------------------------------------------------------------------

    private fun buildStoryTrail(
        log: StoryLog,
        drawnIndex: DrawnGeometry,
        person: PersonPlacement?,
        ground: GroundProfile,
        meetingSide: Float,
        clearance: Float,
        space: OpenSpaceMap,
        hand: HandProfile,
        rng: Random,
    ): List<RawLine> {
        val lines = ArrayList<RawLine>(8)
        val multiNear = log.nearCount >= 2 && person != null
        val nearArcCount = if (multiNear) log.nearCount.coerceIn(2, 4) else 0

        val pathDx = if (log.path.size >= 2) log.path.last().x - log.path.first().x else 0f
        val behindSign = when {
            person != null -> -meetingSide
            abs(pathDx) > 0.15f -> if (pathDx >= 0f) -1f else 1f
            else -> if (rng.nextBoolean()) -1f else 1f
        }

        val flew = StoryShow.FLEW in log.shows || log.travelMode == TravelMode.AIR
        val dived = StoryShow.DIVED in log.shows || log.travelMode == TravelMode.WATER
        val rolled = log.travelMode == TravelMode.ROLL

        when {
            flew -> {
                // Loose swinging curved lines of air behind the flying being — NEVER angular, long enough to lead the eye!
                val edge = findHaloEdgePoint(drawnIndex, behindSign * 0.90f, 0.15f, clearance * 1.25f)
                val availSpan = if (behindSign < 0f) (edge.x - (MIN_X + 0.015f)) else ((MAX_X - 0.015f) - edge.x)
                val side = if (availSpan >= 0.12f) behindSign else -behindSign
                val startEdge = if (side == behindSign) edge else findHaloEdgePoint(drawnIndex, side * 0.90f, 0.25f, clearance * 1.25f)
                val streamCount = if (multiNear) 2 else 3
                val maxSpan = if (side < 0f) (startEdge.x - (MIN_X + 0.012f)) else ((MAX_X - 0.012f) - startEdge.x)
                val span = maxSpan.coerceIn(0.18f, 0.38f)
                val phase = rng.nextFloat() * 1.4f

                for (s in 0 until streamCount) {
                    val frac = if (streamCount == 1) 0f else (s - (streamCount - 1) * 0.5f)
                    val sLen = span * when (s) {
                        0 -> 1.00f
                        1 -> 0.84f
                        else -> 0.66f
                    }
                    val yBase = (startEdge.y + frac * 0.056f + (if (s == 1) 0.014f else 0f))
                        .coerceIn(ground.baseY + 0.060f, MAX_Y - 0.032f)
                    val waveAmp = 0.026f + 0.014f * (s % 2)
                    val climb = (0.026f - s * 0.016f)
                    val pts = ArrayList<PaperPoint>(15)
                    for (k in 0..14) {
                        val u = k / 14f
                        val px = (startEdge.x + side * (0.008f + sLen * u)).coerceIn(MIN_X + 0.012f, MAX_X - 0.012f)
                        // Loose swinging S-wave fanning outward behind it.
                        val swing = sin(u * PI.toFloat() * (1.35f + 0.25f * s) + phase + s * 0.9f) * waveAmp * (0.35f + 0.65f * u)
                        val fan = frac * 0.022f * u
                        val py = (yBase + swing + climb * u + fan).coerceIn(MIN_Y + 0.035f, MAX_Y - 0.020f)
                        val p = repelFromDrawn(PaperPoint(px, py), drawnIndex, clearance * 1.06f)
                        if (drawnIndex.minDistToPoint(p) >= clearance * 1.00f) pts += p
                    }
                    if (pts.size >= 4) {
                        // Optional graceful air curl at the trailing tail if coiled/spread.
                        if (s == 0 && (StoryShow.COILED in log.shows || StoryShow.SPREAD in log.shows)) {
                            val tail = pts.last()
                            for (c in 1..4) {
                                val a = c * 0.85f
                                val r = 0.016f * (1f - c * 0.14f)
                                val cp = PaperPoint(
                                    x = (tail.x + side * 0.006f + cos(a) * r).coerceIn(MIN_X + 0.01f, MAX_X - 0.01f),
                                    y = (tail.y + 0.012f + sin(a) * r).coerceIn(MIN_Y + 0.02f, MAX_Y - 0.018f),
                                )
                                if (drawnIndex.minDistToPoint(cp) >= clearance * 1.00f) pts += cp
                            }
                        }
                        lines += RawLine(pts, closed = false, forceCurved = true)
                    }
                }
            }
            dived -> {
                // Concentric oval water rings (2-3 perspective ripples) right beneath/beside the diving/swimming being!
                val lowFloorY = FreeInkState.PAPER_MIN_Y + 0.018f
                val belowRoom = drawnIndex.minY - lowFloorY
                val ringCenter: PaperPoint
                val maxRx: Float
                val maxRy: Float
                if (belowRoom >= clearance + 0.052f) {
                    val cx = (drawnIndex.centerX + behindSign * 0.02f).coerceIn(MIN_X + 0.14f, MAX_X - 0.14f)
                    val cy = (drawnIndex.minY - clearance * 1.15f - 0.028f).coerceIn(lowFloorY + 0.028f, drawnIndex.minY - clearance * 1.08f)
                    ringCenter = PaperPoint(cx, cy)
                    maxRx = 0.145f
                    maxRy = minOf(0.028f, (cy - lowFloorY) * 0.82f).coerceAtLeast(0.016f)
                } else {
                    val sideX = if (behindSign < 0f) {
                        (drawnIndex.minX - clearance * 1.15f - 0.105f).coerceAtLeast(MIN_X + 0.105f)
                    } else {
                        (drawnIndex.maxX + clearance * 1.15f + 0.105f).coerceAtMost(MAX_X - 0.105f)
                    }
                    val sideY = (drawnIndex.minY + 0.01f).coerceIn(lowFloorY + 0.032f, ground.baseY + 0.05f)
                    ringCenter = PaperPoint(sideX, sideY)
                    maxRx = 0.105f
                    maxRy = 0.024f
                }

                val ringSpecs = if (StoryShow.DIVED in log.shows && !multiNear) {
                    listOf(Triple(1.00f, 0.35f, 5.45f), Triple(0.54f, 1.15f, 5.50f))
                } else {
                    listOf(Triple(1.00f, 0.35f, 5.45f), Triple(0.50f, 1.25f, 5.40f))
                }
                for ((scale, aStart, aSpan) in ringSpecs) {
                    val rx = maxRx * scale
                    val ry = maxRy * scale
                    val pts = ArrayList<PaperPoint>(15)
                    for (k in 0..14) {
                        val a = aStart + aSpan * (k / 14f)
                        val px = (ringCenter.x + cos(a) * rx).coerceIn(MIN_X + 0.01f, MAX_X - 0.01f)
                        val py = (ringCenter.y + sin(a) * ry).coerceIn(lowFloorY, MAX_Y - 0.02f)
                        val p = PaperPoint(px, py)
                        if (drawnIndex.minDistToPoint(p) >= clearance * 1.00f) pts += p
                    }
                    if (pts.size >= 4) {
                        lines += RawLine(pts, closed = false, forceCurved = true)
                    }
                }
                // Add one long leading water-wake curve into the rings from behind.
                val wakeStartX = (ringCenter.x + behindSign * (maxRx + 0.11f)).coerceIn(MIN_X + 0.015f, MAX_X - 0.015f)
                val wakeEndX = (ringCenter.x + behindSign * (maxRx * 0.72f)).coerceIn(MIN_X + 0.015f, MAX_X - 0.015f)
                if (abs(wakeStartX - wakeEndX) >= 0.06f) {
                    val wakePts = List(9) { k ->
                        val u = k / 8f
                        val px = wakeStartX + (wakeEndX - wakeStartX) * u
                        val py = (ringCenter.y + 0.014f * sin(u * PI.toFloat() * 1.4f) + (1f - u) * 0.018f)
                            .coerceIn(lowFloorY + 0.005f, MAX_Y - 0.02f)
                        PaperPoint(px, py)
                    }
                    lines += RawLine(wakePts, closed = false, forceCurved = true)
                }
            }
            rolled -> {
                // Long sweeping rolling wheel track leading across the ground right toward the person!
                val track = buildForegroundCorridor(
                    drawnIndex = drawnIndex,
                    person = person,
                    ground = ground,
                    behindSign = behindSign,
                    clearance = clearance,
                    log = log,
                    preferBehindWing = true,
                )
                if (track.size >= 3) {
                    lines += RawLine(track, closed = false, forceCurved = true)
                    // Second staggered companion track slightly offset below.
                    val i0 = (track.size * 0.14f).toInt().coerceIn(0, track.size - 2)
                    val i1 = (track.size * 0.86f).toInt().coerceIn(i0 + 1, track.lastIndex)
                    val comp = (i0..i1).mapNotNull { i ->
                        val t = tangentAt(track, i)
                        val p = PaperPoint(
                            x = (track[i].x + t.y * 0.013f).coerceIn(MIN_X + 0.01f, MAX_X - 0.01f),
                            y = (track[i].y - t.x * 0.013f).coerceIn(FreeInkState.PAPER_MIN_Y + 0.012f, MAX_Y - 0.02f),
                        )
                        if (drawnIndex.minDistToPoint(p) >= clearance * 0.96f) p else null
                    }
                    if (comp.size >= 3) lines += RawLine(comp, closed = false, forceCurved = true)
                }
            }
            else -> {
                // Ground prints in a long curving row leading right to the person!
                val corridor = buildForegroundCorridor(
                    drawnIndex = drawnIndex,
                    person = person,
                    ground = ground,
                    behindSign = behindSign,
                    clearance = clearance,
                    log = log,
                )
                val len = polylineLength(corridor)
                if (len >= 0.06f) {
                    val ran = StoryShow.RAN in log.shows
                    val leapt = StoryShow.LEAPT in log.shows
                    val targetCount = when {
                        multiNear -> 5
                        ran -> 7
                        else -> 6
                    }
                    val uniform = resampleUniform(corridor, (len / targetCount).coerceAtLeast(0.028f))
                    val printCount = minOf(targetCount, uniform.size)
                    val printLen = (0.021f + hand.estimatedInkHalfWidth * 0.85f).coerceIn(0.020f, 0.029f)
                    val stagger = if (ran) 0.0115f else 0.0095f
                    val lowY = FreeInkState.PAPER_MIN_Y + 0.014f

                    for (i in 0 until printCount) {
                        if (leapt && i == printCount / 2) continue
                        val p = uniform[i]
                        val t = tangentAt(uniform, i)
                        val side = if (i % 2 == 0) 1f else -1f
                        val cx = p.x - t.y * stagger * side
                        val cy = p.y + t.x * stagger * side
                        // Crisp slightly curved paw/step mark tilted along direction of travel.
                        val p0 = PaperPoint((cx - t.x * printLen * 0.52f).coerceIn(MIN_X, MAX_X), (cy - t.y * printLen * 0.52f).coerceIn(lowY, MAX_Y))
                        val pm = PaperPoint(
                            (cx - t.y * 0.0032f * side).coerceIn(MIN_X, MAX_X),
                            (cy + t.x * 0.0032f * side).coerceIn(lowY, MAX_Y),
                        )
                        val p1 = PaperPoint((cx + t.x * printLen * 0.52f).coerceIn(MIN_X, MAX_X), (cy + t.y * printLen * 0.52f).coerceIn(lowY, MAX_Y))
                        val printPts = listOf(p0, pm, p1)
                        if (printPts.all { drawnIndex.minDistToPoint(it) >= clearance * 1.00f }) {
                            lines += RawLine(printPts, closed = false, forceCurved = true)
                        }
                    }
                    if (leapt && uniform.size >= 4) {
                        val a = uniform[(printCount / 2 - 1).coerceAtLeast(0)]
                        val b = uniform[(printCount / 2 + 1).coerceAtMost(uniform.lastIndex)]
                        val mid = PaperPoint(((a.x + b.x) * 0.5f).coerceIn(MIN_X, MAX_X), ((a.y + b.y) * 0.5f + 0.028f).coerceIn(lowY, MAX_Y))
                        val leapArc = listOf(a, mid, b)
                        if (leapArc.all { drawnIndex.minDistToPoint(it) >= clearance * 1.00f }) {
                            lines += RawLine(leapArc, closed = false, forceCurved = true)
                        }
                    }
                }
            }
        }

        // Came near several times: draw that exact count (2..4) of clear, countable curved approach arcs!
        if (nearArcCount >= 2 && person != null) {
            lines += buildMultipleApproachArcs(
                count = nearArcCount,
                drawnIndex = drawnIndex,
                person = person,
                meetingSide = meetingSide,
                clearance = clearance,
                space = space,
            )
        }

        return lines
    }

    /**
     * Builds a long graceful ground corridor starting behind the being and curving right up to the person's feet
     * (or across the open ground when there is no contact).
     */
    private fun buildForegroundCorridor(
        drawnIndex: DrawnGeometry,
        person: PersonPlacement?,
        ground: GroundProfile,
        behindSign: Float,
        clearance: Float,
        log: StoryLog,
        preferBehindWing: Boolean = false,
    ): List<PaperPoint> {
        val lowFloorY = FreeInkState.PAPER_MIN_Y + 0.020f
        val leftLim = MIN_X + 0.022f
        val rightLim = MAX_X - 0.022f

        val behindReach = if (preferBehindWing) 0.22f else 0.18f
        val startX = if (behindSign < 0f) {
            (drawnIndex.minX - behindReach).coerceIn(leftLim, (drawnIndex.minX - clearance * 1.2f).coerceAtLeast(leftLim))
        } else {
            (drawnIndex.maxX + behindReach).coerceIn((drawnIndex.maxX + clearance * 1.2f).coerceAtMost(rightLim), rightLim)
        }
        val endX = if (person != null) {
            (person.centerX + person.facingSign * 0.036f).coerceIn(leftLim, rightLim)
        } else {
            (drawnIndex.centerX - behindSign * 0.20f).coerceIn(leftLim, rightLim)
        }

        val hasBelowRoom = drawnIndex.minY - lowFloorY >= clearance + 0.016f
        val midY = if (hasBelowRoom) {
            (drawnIndex.minY - clearance * 1.15f).coerceIn(lowFloorY + 0.006f, ground.baseY - 0.008f)
        } else {
            (ground.baseY - 0.026f).coerceIn(lowFloorY + 0.006f, MAX_Y - 0.05f)
        }
        val startY = (ground.heightAt(startX) - 0.020f).coerceIn(lowFloorY + 0.006f, MAX_Y - 0.05f)
        val endY = if (person != null) {
            (person.baseY - 0.012f).coerceIn(lowFloorY + 0.006f, midY + 0.036f)
        } else {
            (ground.heightAt(endX) - 0.016f).coerceIn(lowFloorY + 0.006f, MAX_Y - 0.05f)
        }

        val spots = log.path
        val pts = ArrayList<PaperPoint>(14)
        for (i in 0..13) {
            val u = i / 13f
            val px = startX + (endX - startX) * u
            val q0 = (1f - u) * (1f - u)
            val q1 = 2f * (1f - u) * u
            val q2 = u * u
            val basePy = q0 * startY + q1 * midY + q2 * endY
            val pathWave = if (spots.size >= 3) {
                val idx = ((spots.size - 1) * u).roundToInt().coerceIn(0, spots.lastIndex)
                val dz = spots[idx].z - spots.first().z
                (sin(dz * 0.45f) * 0.008f * sin(u * PI.toFloat()))
            } else 0f
            val raw = PaperPoint(px.coerceIn(leftLim, rightLim), (basePy + pathWave).coerceIn(lowFloorY, MAX_Y - 0.03f))
            val safe = repelFromDrawn(raw, drawnIndex, clearance * 1.04f)
            if (drawnIndex.minDistToPoint(safe) >= clearance * 0.96f) {
                pts += safe
            }
        }
        return pts
    }

    /**
     * Draws [count] distinct, well-separated, countable curved arcs stepping toward the person
     * when the being came near several times (`log.nearCount >= 2`).
     */
    private fun buildMultipleApproachArcs(
        count: Int,
        drawnIndex: DrawnGeometry,
        person: PersonPlacement,
        meetingSide: Float,
        clearance: Float,
        space: OpenSpaceMap,
    ): List<RawLine> {
        val arcs = ArrayList<RawLine>(count)
        // Draw count clearly separated stepping/bounding curved arcs in the clean open sky above the meeting!
        val baseY = (maxOf(drawnIndex.maxY, person.baseY + person.height) + clearance * 0.65f)
            .coerceIn(0.06f, MAX_Y - 0.085f)
        val xStart = (drawnIndex.centerX - meetingSide * 0.04f).coerceIn(MIN_X + 0.06f, MAX_X - 0.06f)
        val xEnd = (person.centerX + meetingSide * 0.05f).coerceIn(MIN_X + 0.04f, MAX_X - 0.04f)
        val totalSpan = xEnd - xStart
        val hopSpan = (totalSpan / count)
        val hopHeight = 0.046f

        for (i in 0 until count) {
            val aX0 = xStart + hopSpan * i
            val aX1 = aX0 + hopSpan * 0.86f
            val aY0 = (baseY + (if (i == 0) 0.010f else 0f) - i * 0.008f).coerceIn(MIN_Y + 0.04f, MAX_Y - 0.055f)
            val aY1 = (aY0 - 0.006f).coerceIn(MIN_Y + 0.04f, MAX_Y - 0.055f)
            val midX = (aX0 + aX1) * 0.5f
            val midY = (maxOf(aY0, aY1) + hopHeight).coerceIn(MIN_Y + 0.05f, MAX_Y - 0.016f)

            val pts = ArrayList<PaperPoint>(11)
            for (k in 0..10) {
                val u = k / 10f
                val q0 = (1f - u) * (1f - u)
                val q1 = 2f * (1f - u) * u
                val q2 = u * u
                val cand = PaperPoint(
                    x = (q0 * aX0 + q1 * midX + q2 * aX1).coerceIn(MIN_X + 0.012f, MAX_X - 0.012f),
                    y = (q0 * aY0 + q1 * midY + q2 * aY1).coerceIn(MIN_Y + 0.015f, MAX_Y - 0.014f),
                )
                if (drawnIndex.minDistToPoint(cand) >= clearance * 1.00f && !space.isOccupied(cand.x, cand.y)) {
                    pts += cand
                }
            }
            if (pts.size >= 4) {
                arcs += RawLine(pts, closed = false, forceCurved = true)
            }
        }
        return arcs
    }

    // -------------------------------------------------------------------------
    // Stage 5: Recognisable World Things Simplified from 3D Model Parts (3-7 strokes)
    // -------------------------------------------------------------------------

    private val RECOGNISABLE_KINDS = setOf(
        WorldKind.PAGODA,
        WorldKind.PAVILION,
        WorldKind.HOUSE,
        WorldKind.GATE,
        WorldKind.HUT,
        WorldKind.PINE,
        WorldKind.OLD_TREE,
        WorldKind.PLUM,
        WorldKind.POPLAR,
        WorldKind.WILLOW,
        WorldKind.BAMBOO,
        WorldKind.MOUNTAIN,
        WorldKind.BRIDGE,
        WorldKind.BOAT,
        WorldKind.REEF_ARCH,
        WorldKind.BEACON,
        WorldKind.KELP,
    )

    private fun habitatOf(world: WorldLayout): WorldHabitat = when {
        world.setting == Setting.UNDERWATER -> WorldHabitat.SEA
        world.ground == Ground.SAND -> WorldHabitat.DESERT
        else -> WorldHabitat.LAND
    }

    private fun selectRecognisableWorldItems(world: WorldLayout, log: StoryLog, rng: Random): List<WorldItem> {
        if (world.items.isEmpty()) return emptyList()
        val endSpot = log.path.lastOrNull()
        val scored = world.items.withIndex()
            .filter { (_, item) -> item.kind in RECOGNISABLE_KINDS }
            .map { (idx, item) ->
                val plannedBonus = if (idx < world.planned) 3.4f else 0f
                val iconicBonus = when (item.kind) {
                    WorldKind.PAGODA, WorldKind.PAVILION, WorldKind.BRIDGE, WorldKind.GATE,
                    WorldKind.PINE, WorldKind.WILLOW, WorldKind.BOAT, WorldKind.REEF_ARCH,
                    WorldKind.BEACON -> 2.4f
                    WorldKind.MOUNTAIN, WorldKind.HOUSE, WorldKind.OLD_TREE, WorldKind.PLUM,
                    WorldKind.BAMBOO, WorldKind.POPLAR, WorldKind.HUT, WorldKind.KELP -> 1.6f
                    else -> 0.5f
                }
                val nearPathBonus = if (endSpot != null) {
                    1.0f / (1f + hypot(item.x - endSpot.x, item.z - endSpot.z) * 0.12f)
                } else 0f
                item to (plannedBonus + iconicBonus + nearPathBonus + rng.nextFloat() * 0.45f)
            }
            .sortedByDescending { it.second }

        val picked = ArrayList<WorldItem>(4)
        val usedKinds = HashSet<WorldKind>()
        for ((item, _) in scored) {
            if (item.kind in usedKinds) continue
            picked += item
            usedKinds += item.kind
            if (picked.size >= 4) break
        }
        return picked
    }

    private class ProjVerts(
        val u: FloatArray,
        val v: FloatArray,
        val d: FloatArray,
        val uMin: Float,
        val uMax: Float,
        val vMin: Float,
        val vMax: Float,
    ) {
        val count: Int get() = u.size
        val width: Float get() = uMax - uMin
        val height: Float get() = vMax - vMin
    }

    private fun projectPositions(pos: FloatArray, c: Float, s: Float): ProjVerts {
        val n = pos.size / 3
        val us = FloatArray(n)
        val vs = FloatArray(n)
        val ds = FloatArray(n)
        var u0 = Float.POSITIVE_INFINITY
        var u1 = Float.NEGATIVE_INFINITY
        var v0 = Float.POSITIVE_INFINITY
        var v1 = Float.NEGATIVE_INFINITY
        for (i in 0 until n) {
            val x = pos[i * 3]
            val y = pos[i * 3 + 1]
            val z = pos[i * 3 + 2]
            val u = x * c - z * s
            val d = x * s + z * c
            us[i] = u; vs[i] = y; ds[i] = d
            if (u < u0) u0 = u
            if (u > u1) u1 = u
            if (y < v0) v0 = y
            if (y > v1) v1 = y
        }
        return ProjVerts(us, vs, ds, u0, u1, v0, v1)
    }

    /**
     * Simplifies the actual 3D parts of [mesh] (`pieces`, `sheets`, `foliage`) projected at [viewYaw]
     * into 3 to 7 unmistakable hand-drawn strokes (never a blobby outer outline).
     * Returns empty if the model has no cleanly recognisable main structure.
     */
    /** Built things as a hand draws them: every straight run bows a little to one side and its ends do not quite meet. */
    private fun loosened(lines: List<RawLine>, rng: Random): List<RawLine> = lines.map { line ->
        if (line.points.size < 2) return@map line
        val out = ArrayList<PaperPoint>(line.points.size * 2)
        for (i in line.points.indices) {
            val a = line.points[i]
            val jx = (rng.nextFloat() - 0.5f) * 0.05f
            val jy = (rng.nextFloat() - 0.5f) * 0.05f
            val b = line.points.getOrNull(i + 1)
            val before = line.points.getOrNull(i - 1)
            val len = (b ?: before)?.let { hypot(it.x - a.x, it.y - a.y) } ?: 0f
            val corner = PaperPoint(a.x + jx * len, a.y + jy * len)
            out += corner
            if (b != null) {
                val bow = (0.04f + rng.nextFloat() * 0.06f) * if (rng.nextBoolean()) 1f else -1f
                out += PaperPoint((corner.x + b.x) * 0.5f - (b.y - a.y) * bow, (corner.y + b.y) * 0.5f + (b.x - a.x) * bow)
            }
        }
        RawLine(out, line.closed, forceCurved = true)
    }

    private fun projectModelPartsToLines(
        kind: WorldKind,
        mesh: ItemMesh,
        viewYaw: Float,
        maxStrokes: Int,
    ): List<RawLine> {
        if (kind !in RECOGNISABLE_KINDS || maxStrokes < 3) return emptyList()
        val c = cos(viewYaw)
        val s = sin(viewYaw)

        val pieceVerts = mesh.pieces.map { projectPositions(it.mesh.positions, c, s) }.filter { it.count >= 3 }
        val sheetVerts = mesh.sheets.map { it.texture to projectPositions(it.positions, c, s) }.filter { it.second.count >= 3 }
        val foliageVerts = mesh.foliage.map { projectPositions(it.positions, c, s) }.filter { it.count >= 3 }
        val allVerts = pieceVerts + sheetVerts.map { it.second } + foliageVerts
        if (allVerts.isEmpty()) return emptyList()

        val uMin = allVerts.minOf { it.uMin }
        val uMax = allVerts.maxOf { it.uMax }
        val vMin = allVerts.minOf { it.vMin }
        val vMax = allVerts.maxOf { it.vMax }
        val spanU = (uMax - uMin).coerceAtLeast(1e-4f)
        val spanV = (vMax - vMin).coerceAtLeast(1e-4f)
        val normScale = maxOf(spanU, spanV)
        val midU = (uMin + uMax) * 0.5f

        fun pt(u: Float, v: Float) = PaperPoint((u - midU) / normScale, (v - vMin) / normScale)

        fun upperEnvelope(pv: ProjVerts, bins: Int, uLo: Float = pv.uMin, uHi: Float = pv.uMax): List<PaperPoint> {
            val maxVs = FloatArray(bins) { Float.NEGATIVE_INFINITY }
            val sumUs = FloatArray(bins)
            val counts = IntArray(bins)
            val span = (uHi - uLo).coerceAtLeast(1e-4f)
            for (i in 0 until pv.count) {
                val ui = pv.u[i]
                if (ui < uLo - 1e-4f || ui > uHi + 1e-4f) continue
                val b = (((ui - uLo) / span) * bins).toInt().coerceIn(0, bins - 1)
                if (pv.v[i] > maxVs[b]) maxVs[b] = pv.v[i]
                sumUs[b] += ui
                counts[b]++
            }
            val out = ArrayList<PaperPoint>(bins)
            for (b in 0 until bins) {
                if (counts[b] > 0 && maxVs[b].isFinite()) {
                    out += pt(sumUs[b] / counts[b], maxVs[b])
                }
            }
            return out
        }

        fun lowerEnvelope(pv: ProjVerts, bins: Int, uLo: Float = pv.uMin, uHi: Float = pv.uMax): List<PaperPoint> {
            val minVs = FloatArray(bins) { Float.POSITIVE_INFINITY }
            val sumUs = FloatArray(bins)
            val counts = IntArray(bins)
            val span = (uHi - uLo).coerceAtLeast(1e-4f)
            for (i in 0 until pv.count) {
                val ui = pv.u[i]
                if (ui < uLo - 1e-4f || ui > uHi + 1e-4f) continue
                val b = (((ui - uLo) / span) * bins).toInt().coerceIn(0, bins - 1)
                if (pv.v[i] < minVs[b]) minVs[b] = pv.v[i]
                sumUs[b] += ui
                counts[b]++
            }
            val out = ArrayList<PaperPoint>(bins)
            for (b in 0 until bins) {
                if (counts[b] > 0 && minVs[b].isFinite()) {
                    out += pt(sumUs[b] / counts[b], minVs[b])
                }
            }
            return out
        }

        fun trunkSpine(pv: ProjVerts, slices: Int): List<PaperPoint> {
            val span = (pv.vMax - pv.vMin).coerceAtLeast(1e-4f)
            val out = ArrayList<PaperPoint>(slices)
            for (sIdx in 0 until slices) {
                val lo = pv.vMin + span * (sIdx.toFloat() / slices)
                val hi = pv.vMin + span * ((sIdx + 1).toFloat() / slices)
                val bandUs = ArrayList<Float>()
                for (i in 0 until pv.count) {
                    if (pv.v[i] in lo..hi) bandUs += pv.u[i]
                }
                if (bandUs.isNotEmpty()) {
                    bandUs.sort()
                    out += pt(bandUs[bandUs.size / 2], (lo + hi) * 0.5f)
                }
            }
            return out
        }

        val lines = ArrayList<RawLine>(7)
        when (kind) {
            WorldKind.PAGODA -> {
                // Pagoda from 3D parts: 3 wide upturned sweeping roofs overhanging narrow tapered walls + spire.
                val roofs = pieceVerts
                    .filter { it.width > it.height * 1.35f && it.vMin > vMin + spanV * 0.10f }
                    .sortedBy { it.vMin }
                if (roofs.size < 2) return emptyList()
                val pickedRoofs = when {
                    roofs.size >= 3 -> listOf(roofs.first(), roofs[roofs.size / 2], roofs.last())
                    else -> roofs
                }
                for ((rIdx, r) in pickedRoofs.withIndex()) {
                    val tierScale = 1.0f - rIdx * 0.22f
                    val halfW = maxOf(r.width * 0.85f, spanU * 0.78f * tierScale)
                    val yEave = r.vMin
                    val yPeak = r.vMax + r.height * 0.18f
                    val yTip = yEave + r.height * 0.42f
                    lines += RawLine(
                        listOf(
                            pt(midU - halfW, yTip),
                            pt(midU - halfW * 0.50f, yEave),
                            pt(midU, yPeak),
                            pt(midU + halfW * 0.50f, yEave),
                            pt(midU + halfW, yTip),
                        ),
                        closed = false,
                        forceCurved = true,
                    )
                }
                val botRoof = pickedRoofs.first()
                val topRoof = pickedRoofs.last()
                val botW = maxOf(botRoof.width * 0.24f, spanU * 0.24f)
                val topW = maxOf(topRoof.width * 0.18f, spanU * 0.14f)
                lines += RawLine(listOf(pt(midU - botW, vMin), pt(midU - topW, topRoof.vMin)), closed = false)
                lines += RawLine(listOf(pt(midU + botW, vMin), pt(midU + topW, topRoof.vMin)), closed = false)
                if (lines.size < maxStrokes && vMax > topRoof.vMax + spanV * 0.04f) {
                    lines += RawLine(listOf(pt(midU, topRoof.vMax), pt(midU, vMax)), closed = false)
                }
            }

            WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.GATE, WorldKind.HUT -> {
                // Find the TRUE upper roof piece (highest elevated wide piece — never the lower pillars/beams!).
                val roof = pieceVerts
                    .filter { it.vMin >= vMin + spanV * 0.42f && it.width >= spanU * 0.42f && it.height <= spanV * 0.58f }
                    .maxByOrNull { it.vMin + it.width * 0.15f }
                    ?: pieceVerts.maxByOrNull { it.vMin }
                    ?: return emptyList()
                val halfR = maxOf(roof.width * 0.55f, spanU * 0.48f)
                val yBase = roof.vMin
                val yRidge = roof.vMax
                val yTip = yBase + roof.height * 0.34f
                // Wide sweeping upturned roofline (classic flat ridge with flared corner tips).
                lines += RawLine(
                    listOf(
                        pt(midU - halfR, yTip),
                        pt(midU - halfR * 0.52f, yBase + roof.height * 0.12f),
                        pt(midU - halfR * 0.24f, yRidge),
                        pt(midU + halfR * 0.24f, yRidge),
                        pt(midU + halfR * 0.52f, yBase + roof.height * 0.12f),
                        pt(midU + halfR, yTip),
                    ),
                    closed = false,
                    forceCurved = true,
                )
                // Clean eave underside bar.
                lines += RawLine(
                    listOf(
                        pt(midU - halfR * 0.86f, yBase),
                        pt(midU, yBase - roof.height * 0.04f),
                        pt(midU + halfR * 0.86f, yBase),
                    ),
                    closed = false,
                    forceCurved = true,
                )
                val lowerVerts = pieceVerts.filter { it !== roof && it.vMin < yBase }
                val pillarSpanU = if (lowerVerts.isNotEmpty()) {
                    val lMin = lowerVerts.minOf { it.uMin }
                    val lMax = lowerVerts.maxOf { it.uMax }
                    ((lMax - lMin) * 0.32f).coerceIn(halfR * 0.48f, halfR * 0.68f)
                } else {
                    halfR * 0.58f
                }
                lines += RawLine(listOf(pt(midU - pillarSpanU, vMin), pt(midU - pillarSpanU, yBase)), closed = false)
                lines += RawLine(listOf(pt(midU + pillarSpanU, vMin), pt(midU + pillarSpanU, yBase)), closed = false)
                if (lines.size < maxStrokes) {
                    when (kind) {
                        WorldKind.GATE -> {
                            val beamV = yBase - (yBase - vMin) * 0.20f
                            lines += RawLine(listOf(pt(midU - pillarSpanU * 1.28f, beamV), pt(midU + pillarSpanU * 1.28f, beamV)), closed = false)
                        }
                        WorldKind.PAVILION -> {
                            lines += RawLine(listOf(pt(midU, yRidge), pt(midU, (yRidge + spanV * 0.14f).coerceAtMost(vMax))), closed = false)
                        }
                        else -> {
                            val doorTop = vMin + (yBase - vMin) * 0.50f
                            lines += RawLine(listOf(pt(midU - pillarSpanU * 0.24f, vMin), pt(midU - pillarSpanU * 0.24f, doorTop), pt(midU + pillarSpanU * 0.24f, doorTop), pt(midU + pillarSpanU * 0.24f, vMin)), closed = false)
                        }
                    }
                }
            }

            WorldKind.PINE, WorldKind.OLD_TREE, WorldKind.PLUM, WorldKind.POPLAR -> {
                val trunk = pieceVerts.firstOrNull() ?: return emptyList()
                val spine = trunkSpine(trunk, 6)
                if (spine.size < 2) return emptyList()
                lines += RawLine(spine, closed = false, forceCurved = true)

                val canopyU = ArrayList<Float>(128)
                val canopyV = ArrayList<Float>(128)
                for ((_, pv) in sheetVerts) {
                    for (i in 0 until pv.count) { canopyU += pv.u[i]; canopyV += pv.v[i] }
                }
                if (canopyU.isEmpty()) {
                    for (pv in foliageVerts) {
                        for (i in 0 until pv.count) { canopyU += pv.u[i]; canopyV += pv.v[i] }
                    }
                }
                if (canopyU.size < 6) return emptyList()

                val cMinV = canopyV.min()
                val cMaxV = canopyV.max()
                val cSpanV = (cMaxV - cMinV).coerceAtLeast(0.1f)
                val topCluster = ArrayList<Int>()
                val leftCluster = ArrayList<Int>()
                val rightCluster = ArrayList<Int>()
                val trunkTopU = spine.last().x * normScale + midU
                for (i in canopyU.indices) {
                    val vFrac = (canopyV[i] - cMinV) / cSpanV
                    when {
                        vFrac >= 0.65f -> topCluster += i
                        canopyU[i] <= trunkTopU -> leftCluster += i
                        else -> rightCluster += i
                    }
                }

                val pine = kind == WorldKind.PINE
                val clusters = if (pine) listOf(canopyU.indices.toList(), canopyU.indices.toList())
                else listOf(topCluster, leftCluster, rightCluster).filter { it.size >= 3 }
                if (clusters.isEmpty()) return emptyList()

                for ((clIdx, cl) in clusters.withIndex()) {
                    if (lines.size >= maxStrokes) break
                    var u0 = Float.POSITIVE_INFINITY; var u1 = Float.NEGATIVE_INFINITY
                    var v0 = Float.POSITIVE_INFINITY; var v1 = Float.NEGATIVE_INFINITY
                    for (idx in cl) {
                        val ui = canopyU[idx]; val vi = canopyV[idx]
                        if (ui < u0) u0 = ui; if (ui > u1) u1 = ui
                        if (vi < v0) v0 = vi; if (vi > v1) v1 = vi
                    }
                    val cw = maxOf(u1 - u0, spanU * (if (clIdx == 0) 0.62f else 0.54f))
                    val ch = (v1 - v0).coerceAtLeast(spanV * 0.16f)
                    val cu = (u0 + u1) * 0.5f
                    val cv = (v0 + v1) * 0.5f
                    if (pine) {
                        val wide = (u1 - u0) * if (clIdx == 0) 0.9f else 0.55f
                        val top = spine.last().y * normScale + vMin
                        val low = top - (v1 - v0) * if (clIdx == 0) 0.3f else 0f
                        // Crisp flat-bottomed, softly arched sumi-e pine crown cap (never a squashed bar!).
                        val padH = wide * 0.22f
                        lines += RawLine(
                            listOf(
                                pt(trunkTopU - wide * 0.50f, low - padH * 0.25f),
                                pt(trunkTopU - wide * 0.26f, low + padH * 0.62f),
                                pt(trunkTopU + wide * 0.12f, low + padH * 0.72f),
                                pt(trunkTopU + wide * 0.50f, low - padH * 0.20f),
                            ),
                            closed = false,
                            forceCurved = true,
                        )
                    } else {
                        // Generous open billowing tree crown arc.
                        val domeH = maxOf(ch * 0.60f, cw * 0.34f)
                        lines += RawLine(
                            listOf(
                                pt(cu - cw * 0.50f, cv - domeH * 0.18f),
                                pt(cu - cw * 0.26f, cv + domeH * 0.54f),
                                pt(cu + cw * 0.08f, cv + domeH * 0.64f),
                                pt(cu + cw * 0.36f, cv + domeH * 0.42f),
                                pt(cu + cw * 0.50f, cv - domeH * 0.20f),
                            ),
                            closed = false,
                            forceCurved = true,
                        )
                    }
                }
            }

            WorldKind.WILLOW -> {
                val trunk = pieceVerts.firstOrNull() ?: return emptyList()
                val spine = trunkSpine(trunk, 6)
                if (spine.size < 2) return emptyList()
                lines += RawLine(spine, closed = false, forceCurved = true)
                val curtain = sheetVerts.firstOrNull { it.first == PaintTexture.WILLOW }?.second
                    ?: sheetVerts.firstOrNull()?.second
                    ?: return emptyList()
                val crownTop = spine.last()
                val crownTopU = crownTop.x * normScale + midU
                val leanSign = if (crownTop.x >= spine.first().x) 1f else -1f
                // 3 long graceful sweeping weeping arcs cascading outward in one breeze direction!
                val frondCount = (maxStrokes - 1).coerceIn(3, 4)
                val cSpan = maxOf(curtain.width, spanU * 0.72f)
                for (fIdx in 0 until frondCount) {
                    val reach = (0.28f + fIdx * 0.28f) * cSpan * leanSign
                    val archU = crownTopU + reach * 0.62f
                    val tipU = crownTopU + reach * 1.12f
                    val topV = curtain.vMax - fIdx * curtain.height * 0.06f
                    val lowV = (curtain.vMin + (fIdx % 2) * curtain.height * 0.14f).coerceAtLeast(vMin + spanV * 0.12f)
                    lines += RawLine(
                        listOf(
                            crownTop,
                            pt(archU, topV),
                            pt(tipU, topV * 0.52f + lowV * 0.48f),
                            pt(tipU - leanSign * cSpan * 0.08f, lowV),
                        ),
                        closed = false,
                        forceCurved = true,
                    )
                }
            }

            WorldKind.BAMBOO -> {
                val culmCount = minOf(3, maxStrokes - 2).coerceAtLeast(2)
                val solid = pieceVerts.firstOrNull() ?: return emptyList()
                for (k in 0 until culmCount) {
                    val frac = (k + 0.5f) / culmCount
                    val uBase = solid.uMin + solid.width * frac
                    val lean = (k - (culmCount - 1) * 0.5f) * solid.width * 0.16f
                    val hTop = solid.vMax - (k % 2) * solid.height * 0.14f
                    lines += RawLine(
                        listOf(pt(uBase, solid.vMin), pt(uBase + lean * 0.5f, (solid.vMin + hTop) * 0.5f), pt(uBase + lean, hTop)),
                        closed = false,
                        forceCurved = true,
                    )
                }
                // Crisp flicked bamboo leaf sprays near top.
                for (k in 0 until minOf(2, maxStrokes - lines.size)) {
                    val side = if (k == 0) -1f else 1f
                    val baseU = midU + side * spanU * 0.16f
                    val baseV = vMin + spanV * (0.68f + k * 0.12f)
                    lines += RawLine(
                        listOf(pt(baseU, baseV), pt(baseU + side * spanU * 0.24f, baseV + spanV * 0.08f), pt(baseU + side * spanU * 0.34f, baseV - spanV * 0.02f)),
                        closed = false,
                        forceCurved = true,
                    )
                }
            }

            WorldKind.MOUNTAIN -> {
                // Mountain from 3D mesh: crisp peak silhouette + descending diagonal fold + shoulder ridge.
                val main = pieceVerts.maxByOrNull { it.count } ?: return emptyList()
                val skyline = upperEnvelope(main, 11)
                if (skyline.size < 4) return emptyList()
                lines += RawLine(skyline, closed = false, forceCurved = false)

                // Find true summit and trace frontmost 3D ridge crease descending down the face.
                val peak = skyline.maxByOrNull { it.y } ?: return emptyList()
                val peakU = peak.x * normScale + midU
                val peakV = peak.y * normScale + vMin
                val foldPts = ArrayList<PaperPoint>(5)
                foldPts += PaperPoint(peak.x, (peak.y - 0.02f).coerceAtLeast(0.05f))
                val foldSlices = 4
                for (sIdx in 1..foldSlices) {
                    val frac = 1f - sIdx.toFloat() / (foldSlices + 0.8f)
                    val targetV = vMin + (peakV - vMin) * frac
                    val band = (peakV - vMin) * 0.12f
                    var bestD = Float.NEGATIVE_INFINITY
                    var bestU = peakU
                    for (i in 0 until main.count) {
                        if (abs(main.v[i] - targetV) <= band && main.d[i] > bestD) {
                            bestD = main.d[i]
                            bestU = main.u[i]
                        }
                    }
                    // Keep the fold descending diagonally away from the summit.
                    val nudge = if (abs(bestU - peakU) < spanU * 0.04f) peakU + spanU * 0.08f * sIdx else bestU
                    foldPts += pt(nudge.coerceIn(uMin + spanU * 0.12f, uMax - spanU * 0.12f), targetV)
                }
                lines += RawLine(foldPts, closed = false, forceCurved = true)

                // Secondary opposing flank fold for unmistakable mountain volume.
                if (lines.size < maxStrokes) {
                    val foldDir = if (foldPts.last().x >= peak.x) -1f else 1f
                    lines += RawLine(
                        listOf(
                            PaperPoint((peak.x + foldDir * 0.07f), (peak.y * 0.68f)),
                            PaperPoint((peak.x + foldDir * 0.22f), (peak.y * 0.22f)),
                        ),
                        closed = false,
                        forceCurved = true,
                    )
                }
            }

            WorldKind.BRIDGE -> {
                // Arched bridge from 3D railing + deck pieces + vertical posts.
                val deck = pieceVerts.firstOrNull() ?: return emptyList()
                val rail = pieceVerts.getOrNull(1) ?: deck
                val topArch = upperEnvelope(rail, 9)
                val botArch = lowerEnvelope(deck, 9)
                if (topArch.size < 3 || botArch.size < 3) return emptyList()
                lines += RawLine(topArch, closed = false, forceCurved = true)
                lines += RawLine(botArch, closed = false, forceCurved = true)
                val postCount = (maxStrokes - 2).coerceIn(2, 3)
                for (p in 0 until postCount) {
                    val frac = (p + 1f) / (postCount + 1f)
                    val ti = ((topArch.size - 1) * frac).roundToInt().coerceIn(0, topArch.lastIndex)
                    val bi = ((botArch.size - 1) * frac).roundToInt().coerceIn(0, botArch.lastIndex)
                    lines += RawLine(listOf(PaperPoint(topArch[ti].x, botArch[bi].y), topArch[ti]), closed = false)
                }
            }

            WorldKind.BOAT -> {
                val hull = pieceVerts.firstOrNull() ?: return emptyList()
                val rim = upperEnvelope(hull, 7)
                val keel = lowerEnvelope(hull, 7)
                if (rim.size < 3 || keel.size < 3) return emptyList()
                lines += RawLine(rim, closed = false, forceCurved = true)
                lines += RawLine(keel, closed = false, forceCurved = true)
                val canopy = pieceVerts.getOrNull(1)
                if (canopy != null && lines.size < maxStrokes) {
                    val dome = upperEnvelope(canopy, 7)
                    if (dome.size >= 3) lines += RawLine(dome, closed = false, forceCurved = true)
                }
                if (lines.size < maxStrokes) {
                    lines += RawLine(listOf(pt(uMin + spanU * 0.12f, vMin - spanV * 0.08f), pt(uMax - spanU * 0.12f, vMin - spanV * 0.08f)), closed = false, forceCurved = true)
                }
            }

            WorldKind.REEF_ARCH -> {
                val rock = pieceVerts.firstOrNull() ?: return emptyList()
                val outer = upperEnvelope(rock, 9)
                if (outer.size < 4) return emptyList()
                // Complete outer arch legs down to seabed.
                val fullOuter = ArrayList<PaperPoint>(outer.size + 2)
                fullOuter += pt(rock.uMin, rock.vMin)
                fullOuter.addAll(outer)
                fullOuter += pt(rock.uMax, rock.vMin)
                lines += RawLine(fullOuter, closed = false, forceCurved = true)

                // Inner arch opening from vertices in the upper bridge span.
                val innerU0 = rock.uMin + rock.width * 0.24f
                val innerU1 = rock.uMax - rock.width * 0.24f
                val archUnder = lowerEnvelope(
                    ProjVerts(
                        u = rock.u.indices.filter { rock.v[it] > rock.vMin + rock.height * 0.42f }.map { rock.u[it] }.toFloatArray(),
                        v = rock.u.indices.filter { rock.v[it] > rock.vMin + rock.height * 0.42f }.map { rock.v[it] }.toFloatArray(),
                        d = FloatArray(rock.u.count { true }),
                        uMin = innerU0, uMax = innerU1, vMin = rock.vMin, vMax = rock.vMax,
                    ),
                    bins = 5,
                    uLo = innerU0,
                    uHi = innerU1,
                )
                val innerPts = ArrayList<PaperPoint>(7)
                innerPts += pt(innerU0, rock.vMin)
                if (archUnder.size >= 2) innerPts.addAll(archUnder) else innerPts += pt(midU, rock.vMin + rock.height * 0.58f)
                innerPts += pt(innerU1, rock.vMin)
                lines += RawLine(innerPts, closed = false, forceCurved = true)

                // Chiseled strata fold on the left shoulder.
                lines += RawLine(
                    listOf(pt(rock.uMin + rock.width * 0.15f, rock.vMin + rock.height * 0.65f), pt(rock.uMin + rock.width * 0.08f, rock.vMin + rock.height * 0.20f)),
                    closed = false,
                    forceCurved = true,
                )
            }

            WorldKind.BEACON -> {
                val tower = pieceVerts.firstOrNull() ?: return emptyList()
                val botW = tower.width * 0.44f
                val topW = tower.width * 0.28f
                val roofV = tower.vMin + tower.height * 0.86f
                // Tapered earth walls.
                lines += RawLine(listOf(pt(midU - botW, tower.vMin), pt(midU - topW, roofV)), closed = false)
                lines += RawLine(listOf(pt(midU + botW, tower.vMin), pt(midU + topW, roofV)), closed = false)
                // Crenellated stepped parapet top.
                val crenelTop = tower.vMax
                lines += RawLine(
                    listOf(
                        pt(midU - topW, roofV),
                        pt(midU - topW, crenelTop),
                        pt(midU - topW * 0.35f, crenelTop),
                        pt(midU - topW * 0.35f, roofV),
                        pt(midU + topW * 0.35f, roofV),
                        pt(midU + topW * 0.35f, crenelTop),
                        pt(midU + topW, crenelTop),
                        pt(midU + topW, roofV),
                    ),
                    closed = false,
                )
                // Rammed-earth horizontal course line.
                if (lines.size < maxStrokes) {
                    val midV = tower.vMin + tower.height * 0.45f
                    val mw = (botW + topW) * 0.46f
                    lines += RawLine(listOf(pt(midU - mw, midV), pt(midU + mw, midV)), closed = false)
                }
            }

            WorldKind.KELP -> {
                val frondCount = minOf(3, maxStrokes)
                for (k in 0 until frondCount) {
                    val uBase = uMin + spanU * ((k + 0.5f) / frondCount)
                    val hFrac = 0.78f + (k % 2) * 0.22f
                    val sway = (if (k % 2 == 0) 1f else -1f) * spanU * 0.14f
                    lines += RawLine(
                        listOf(
                            pt(uBase, vMin),
                            pt(uBase + sway, vMin + spanV * hFrac * 0.38f),
                            pt(uBase - sway * 0.7f, vMin + spanV * hFrac * 0.72f),
                            pt(uBase + sway * 0.5f, vMin + spanV * hFrac),
                        ),
                        closed = false,
                        forceCurved = true,
                    )
                }
            }

            else -> return emptyList()
        }
        return lines.take(maxStrokes)
    }

    private data class ItemPref(val prefX: Float, val prefY: Float, val w: Float, val h: Float)
    private data class PlacedItem(val lines: List<RawLine>, val centerX: Float, val centerY: Float)

    private fun preferredWorldItemPlacement(
        item: WorldItem,
        index: Int,
        ground: GroundProfile,
        drawnIndex: DrawnGeometry,
        person: PersonPlacement?,
        placedItemXs: List<Float>,
        rng: Random,
    ): ItemPref {
        // Place world things SMALLER and BEHIND, respecting where they actually stand in the world without crowding the person.
        val realSide = if (item.x < -0.5f) -1f else if (item.x > 0.5f) 1f else if (rng.nextBoolean()) -1f else 1f
        val side = when {
            person != null -> {
                val pSide = if (person.centerX >= drawnIndex.centerX) 1f else -1f
                // Prefer open side opposite the person so the meeting stays uncluttered, unless far behind.
                if (realSide != pSide) realSide else -pSide
            }
            placedItemXs.isNotEmpty() -> if (placedItemXs.last() < 0f) 1f else -1f
            else -> realSide
        }
        val distOut = 0.30f + rng.nextFloat() * 0.08f
        val prefX = (side * distOut).coerceIn(MIN_X + 0.06f, MAX_X - 0.06f)
        // Smaller than the being and person so it reads clearly as background place.
        val sizeH = when (item.kind) {
            WorldKind.PAGODA, WorldKind.MOUNTAIN -> (0.105f + rng.nextFloat() * 0.018f)
            WorldKind.PINE, WorldKind.WILLOW, WorldKind.OLD_TREE, WorldKind.PAVILION, WorldKind.BEACON -> (0.092f + rng.nextFloat() * 0.016f)
            else -> (0.080f + rng.nextFloat() * 0.016f)
        }
        val sizeW = sizeH * 1.25f
        val backLift = 0.022f + index * 0.012f
        val prefY = (ground.heightAt(prefX) + backLift + sizeH * 0.50f).coerceIn(MIN_Y + sizeH * 0.55f, MAX_Y - sizeH * 0.55f)
        return ItemPref(prefX, prefY, sizeW, sizeH)
    }

    private fun placeProjectedItem(
        lines: List<RawLine>,
        prefX: Float,
        prefY: Float,
        targetW: Float,
        targetH: Float,
        ground: GroundProfile,
        space: OpenSpaceMap,
        drawnIndex: DrawnGeometry,
        clearance: Float,
        placedItemXs: List<Float>,
    ): PlacedItem? {
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (l in lines) for (p in l.points) {
            if (p.x < minX) minX = p.x
            if (p.x > maxX) maxX = p.x
            if (p.y < minY) minY = p.y
            if (p.y > maxY) maxY = p.y
        }
        val srcW = (maxX - minX).coerceAtLeast(0.05f)
        val srcH = (maxY - minY).coerceAtLeast(0.05f)
        val aspect = (srcW / srcH).coerceIn(0.68f, 1.95f)

        for (shrink in floatArrayOf(1.0f, 0.84f, 0.72f)) {
            val h = targetH * shrink
            val w = (h * aspect).coerceAtMost(targetW * 1.35f * shrink)
            val spot = findBackgroundSpot(
                prefX = prefX,
                prefY = prefY,
                w = w,
                h = h,
                ground = ground,
                space = space,
                clearance = clearance,
                avoidXs = placedItemXs,
            ) ?: continue

            val scaleX = w / srcW
            val scaleY = h / srcH
            val midX = (minX + maxX) * 0.5f
            val midY = (minY + maxY) * 0.5f
            val transformed = lines.map { raw ->
                RawLine(
                    points = raw.points.map { p ->
                        PaperPoint(
                            x = (spot.x + (p.x - midX) * scaleX).coerceIn(MIN_X, MAX_X),
                            y = (spot.y + (p.y - midY) * scaleY).coerceIn(MIN_Y, MAX_Y),
                        )
                    },
                    closed = raw.closed,
                    forceCurved = raw.forceCurved,
                )
            }
            val anyTooClose = transformed.any { l ->
                l.points.any { drawnIndex.minDistToPoint(it) < clearance * 0.96f }
            }
            if (!anyTooClose) {
                return PlacedItem(transformed, spot.x, spot.y)
            }
        }
        return null
    }

    private fun findBackgroundSpot(
        prefX: Float,
        prefY: Float,
        w: Float,
        h: Float,
        ground: GroundProfile,
        space: OpenSpaceMap,
        clearance: Float,
        avoidXs: List<Float>,
    ): PaperPoint? {
        val halfW = w * 0.5f
        val halfH = h * 0.5f
        var bestScore = Float.POSITIVE_INFINITY
        var bestSpot: PaperPoint? = null
        val yLifts = floatArrayOf(0.020f, 0.036f, 0.008f, 0.056f, 0.080f)

        for (c in 0 until SPACE_COLS) {
            val cx = MIN_X + (c + 0.5f) / SPACE_COLS * (MAX_X - MIN_X)
            if (cx - halfW < MIN_X || cx + halfW > MAX_X) continue
            if (avoidXs.any { abs(cx - it) < w * 1.25f + 0.08f }) continue
            val gY = ground.heightAt(cx)
            for (lift in yLifts) {
                val cy = gY + lift + halfH
                if (cy - halfH < MIN_Y || cy + halfH > MAX_Y) continue
                val minClear = space.checkBoxClearance(cx, cy, w, h, clearance) ?: continue
                val score = abs(cx - prefX) + abs(cy - prefY) * 1.4f - minClear.coerceAtMost(0.06f) * 0.2f
                if (score < bestScore) {
                    bestScore = score
                    bestSpot = PaperPoint(cx, cy)
                }
            }
        }
        return bestSpot
    }

    // -------------------------------------------------------------------------
    // Stage 6: Hand Stylization (matching width, speed, wobble, angularity, gaps)
    // -------------------------------------------------------------------------

    private fun stylizePolyline(
        raw: List<PaperPoint>,
        hand: HandProfile,
        rng: Random,
        closed: Boolean,
        allowMidGap: Boolean,
        speedOffset: Float,
        id: Long,
        forceCurved: Boolean = false,
    ): InkStroke {
        if (raw.size <= 1) {
            return InkStroke(
                id = id,
                points = raw,
                speeds = List(raw.size) { (hand.meanSpeed + speedOffset).coerceIn(0.05f, 0.94f) },
                pressures = List(raw.size) { hand.meanPressure.coerceIn(0.20f, 0.96f) },
            )
        }

        // 1. Simplify gently to match the drawing's coarseness; never flatten forced-curved arcs/air/rings/head!
        val simpEps = when {
            forceCurved -> (hand.coarseness * 0.14f).coerceIn(0.0014f, 0.0032f)
            hand.angularity > 0.44f -> (hand.coarseness * (0.48f + 0.45f * hand.angularity)).coerceIn(0.004f, 0.016f)
            else -> (hand.coarseness * 0.24f).coerceIn(0.0022f, 0.0065f)
        }
        var base = simplifyRdp(raw, simpEps)
        if (base.size < 2) base = listOf(raw.first(), raw.last())

        // 2. Open vs closed end handling matching the person's own hand.
        if (closed) {
            val shouldLeaveOpen = hand.openEndRate > 0.42f || hand.gapTendency > 0.38f
            val list = ArrayList(base)
            if (!shouldLeaveOpen) {
                if (hypot(list.last().x - list.first().x, list.last().y - list.first().y) > 0.003f) {
                    list += list.first()
                }
            } else {
                val trim = (hand.gapSize * 0.65f).coerceAtMost(polylineLength(list) * 0.18f)
                base = trimEndBy(list, trim)
            }
            if (!shouldLeaveOpen) base = list
        }

        // 3. Resample: crisp corner anchors for angular hands (except forced-curved air/rings/person curves!).
        val isAngular = !forceCurved && hand.angularity > 0.44f
        val isShaky = hand.wobbleAmp > 0.0012f && !isAngular
        val resampled = when {
            isAngular -> resampleAngular(base, hand.sampleStep)
            isShaky -> resampleUniform(base, minOf(0.0055f, hand.wobbleWave * 0.28f).coerceIn(0.0045f, 0.0065f))
            forceCurved -> resampleUniform(base, minOf(hand.sampleStep, 0.0095f).coerceIn(0.006f, 0.010f))
            else -> resampleUniform(base, hand.sampleStep.coerceIn(0.007f, 0.014f))
        }

        // 4. Correlated hand wobble & matching brush physics (zero systematic thinning bias!).
        val phase1 = rng.nextFloat() * 100f
        val phase2 = rng.nextFloat() * 100f
        val driftPhase = rng.nextFloat() * 100f
        val totalLen = polylineLength(resampled).coerceAtLeast(1e-4f)
        val outPts = ArrayList<PaperPoint>(resampled.size)
        val speeds = ArrayList<Float>(resampled.size)
        val pressures = ArrayList<Float>(resampled.size)

        var arc = 0f
        for (i in resampled.indices) {
            if (i > 0) arc += hypot(resampled[i].x - resampled[i - 1].x, resampled[i].y - resampled[i - 1].y)
            val u = (arc / totalLen).coerceIn(0f, 1f)
            val t = tangentAt(resampled, i)
            val nx = -t.y
            val ny = t.x

            val n1 = valueNoise1D(arc / hand.wobbleWave + phase1)
            val n2 = valueNoise1D(arc / (hand.wobbleWave * 0.48f) + phase2)
            val n3 = linearNoise1D(arc / (hand.wobbleWave * 0.30f) + phase1 * 0.7f)
            val drift = valueNoise1D(u * 1.5f + driftPhase)
            val endTaper = if (closed && hand.openEndRate <= 0.42f && !isShaky) {
                sin(u * PI.toFloat()).coerceIn(0.15f, 1f)
            } else 1f
            val disp = when {
                isShaky -> (n1 * 0.50f + n2 * 0.30f + n3 * 0.38f + drift * 0.22f) * hand.wobbleAmp * 2.15f * endTaper
                isAngular -> (n1 * 0.65f + drift * 0.35f) * hand.wobbleAmp * 0.30f * endTaper
                else -> (n1 * 0.75f + drift * 0.25f) * hand.wobbleAmp * 0.55f * endTaper
            }

            val px = (resampled[i].x + nx * disp).coerceIn(MIN_X, MAX_X)
            val py = (resampled[i].y + ny * disp).coerceIn(MIN_Y, MAX_Y)
            outPts += PaperPoint(px, py)

            val startMix = (1f - u * 4f).coerceIn(0f, 1f)
            val endMix = ((u - 0.75f) * 4f).coerceIn(0f, 1f)
            val spNoise = valueNoise1D(u * 4.5f + phase2) * hand.speedSpread * 0.65f
            val prNoise = valueNoise1D(u * 3.8f + phase1) * hand.pressureSpread * 0.65f
            val sp = (hand.meanSpeed + speedOffset + hand.startSpeedBias * startMix + hand.endSpeedBias * endMix + spNoise)
                .coerceIn(0.04f, 0.94f)
            val pr = (hand.meanPressure + prNoise).coerceIn(0.20f, 0.96f)
            speeds += sp
            pressures += pr
        }

        if (!closed && hand.overshootRate > 0.30f && outPts.size >= 3 && rng.nextFloat() < 0.45f) {
            val last = outPts.last()
            val prev = outPts[outPts.size - 2]
            val dx = last.x - prev.x
            val dy = last.y - prev.y
            val dl = hypot(dx, dy).coerceAtLeast(1e-4f)
            val over = (0.004f + rng.nextFloat() * 0.004f)
            outPts += PaperPoint(
                x = (last.x + dx / dl * over).coerceIn(MIN_X, MAX_X),
                y = (last.y + dy / dl * over).coerceIn(MIN_Y, MAX_Y),
            )
            speeds += (speeds.last() + 0.06f).coerceAtMost(0.95f)
            pressures += (pressures.last() * 0.88f).coerceAtLeast(0.2f)
        }

        if (allowMidGap && outPts.size > 12) {
            val trim = (hand.gapSize * 0.8f).coerceAtMost(0.018f)
            val trimmed = trimEndBy(outPts, trim)
            if (trimmed.size >= 3) {
                return InkStroke(
                    id = id,
                    points = trimmed,
                    speeds = speeds.take(trimmed.size),
                    pressures = pressures.take(trimmed.size),
                )
            }
        }

        return InkStroke(
            id = id,
            points = outPts,
            speeds = speeds,
            pressures = pressures,
        )
    }

    /** Inserts tight corner anchor points so Catmull-Rom stays genuinely crisp for angular hands. */
    private fun resampleAngular(pts: List<PaperPoint>, step: Float): List<PaperPoint> {
        if (pts.size <= 2) return resampleUniform(pts, step)
        val out = ArrayList<PaperPoint>(pts.size * 3)
        val anchor = 0.0028f
        for (i in 0 until pts.size - 1) {
            val a = pts[i]
            val b = pts[i + 1]
            val d = hypot(b.x - a.x, b.y - a.y)
            if (d < 1e-4f) continue
            if (i == 0) out += a
            if (d > anchor * 3f) {
                val ux = (b.x - a.x) / d
                val uy = (b.y - a.y) / d
                out += PaperPoint(a.x + ux * anchor, a.y + uy * anchor)
                val midCount = ((d - 2f * anchor) / step.coerceAtLeast(0.010f)).toInt().coerceIn(0, 12)
                for (m in 1..midCount) {
                    val f = m.toFloat() / (midCount + 1)
                    val dist = anchor + (d - 2f * anchor) * f
                    out += PaperPoint(a.x + ux * dist, a.y + uy * dist)
                }
                out += PaperPoint(b.x - ux * anchor, b.y - uy * anchor)
            }
            out += b
        }
        return if (out.size >= 2) out else pts
    }

    // -------------------------------------------------------------------------
    // Budget, Fallback World Echoes, Drawing Order, Determinism
    // -------------------------------------------------------------------------

    private enum class Priority { HORIZON, WORLD_MAIN, WORLD_EXTRA, TRAIL, PERSON, TOUCH }
    private class StrokeGroup(val priority: Priority, val strokes: MutableList<InkStroke>)

    private fun assembleInDrawingOrder(groups: List<StrokeGroup>): List<InkStroke> {
        val out = ArrayList<InkStroke>(24)
        for (g in groups) out.addAll(g.strokes)
        return out
    }

    private fun trimToBudget(groups: List<StrokeGroup>, maxBudget: Int): List<InkStroke> {
        val dropOrder = listOf(Priority.WORLD_EXTRA, Priority.TRAIL, Priority.WORLD_MAIN, Priority.TOUCH, Priority.HORIZON)
        var total = groups.sumOf { it.strokes.size }
        for (prio in dropOrder) {
            if (total <= maxBudget) break
            val matching = groups.filter { it.priority == prio }.asReversed()
            for (g in matching) {
                while (total > maxBudget && g.strokes.size > 1) {
                    g.strokes.removeAt(g.strokes.lastIndex)
                    total--
                }
            }
        }
        return assembleInDrawingOrder(groups).take(maxBudget)
    }

    private fun buildQuietHillFallback(
        needed: Int,
        world: WorldLayout,
        ground: GroundProfile,
        hand: HandProfile,
        drawnIndex: DrawnGeometry,
        space: OpenSpaceMap,
        clearance: Float,
        rng: Random,
        nextId: () -> Long,
    ): List<InkStroke> {
        val extras = ArrayList<InkStroke>(needed)
        val attempts = needed * 5
        for (a in 0 until attempts) {
            if (extras.size >= needed) break
            val w = 0.090f + rng.nextFloat() * 0.065f
            val h = 0.026f + rng.nextFloat() * 0.024f
            val prefX = (if (a % 2 == 0) -0.34f else 0.34f) + (rng.nextFloat() - 0.5f) * 0.12f
            val prefY = if (world.ground == Ground.CLOUD || world.setting == Setting.AIR) {
                (0.11f - (a % 3) * 0.05f).coerceIn(MIN_Y + 0.04f, MAX_Y - 0.04f)
            } else {
                (ground.heightAt(prefX) + 0.032f + (a % 2) * 0.036f).coerceIn(MIN_Y + 0.03f, MAX_Y - 0.04f)
            }
            val spot = space.findOpenBox(prefX, prefY, w, h, clearance) ?: continue
            val pts = when {
                world.ground == Ground.CLOUD || world.setting == Setting.AIR -> listOf(
                    PaperPoint(spot.x - w * 0.48f, spot.y - h * 0.10f),
                    PaperPoint(spot.x - w * 0.15f, spot.y + h * 0.38f),
                    PaperPoint(spot.x + w * 0.18f, spot.y + h * 0.22f),
                    PaperPoint(spot.x + w * 0.48f, spot.y - h * 0.12f),
                )
                world.ridge == Ridge.PEAKS -> listOf(
                    PaperPoint(spot.x - w * 0.48f, spot.y - h * 0.35f),
                    PaperPoint(spot.x - w * 0.06f, spot.y + h * 0.48f),
                    PaperPoint(spot.x + w * 0.48f, spot.y - h * 0.30f),
                )
                else -> listOf(
                    PaperPoint(spot.x - w * 0.48f, spot.y - h * 0.15f),
                    PaperPoint(spot.x, spot.y + h * 0.36f),
                    PaperPoint(spot.x + w * 0.48f, spot.y - h * 0.10f),
                )
            }
            val styled = stylizePolyline(pts, hand, rng, closed = false, allowMidGap = false, speedOffset = 0f, id = nextId(), forceCurved = world.ridge != Ridge.PEAKS)
            val safe = sanitizeAgainstDrawn(styled, drawnIndex, clearance)
            if (safe != null) {
                extras += safe
                space.occupyStroke(safe, pad = 0.022f)
            }
        }
        return extras
    }

    private fun computeSeed(drawn: List<InkStroke>, log: StoryLog, world: WorldLayout): Long {
        var h = 0x517cc1b727220a95L
        fun mix(v: Long) {
            h = (h xor v) * -7046029254386353131L
            h = h xor (h ushr 31)
        }
        fun mixF(f: Float) = mix(if (f.isFinite()) f.toBits().toLong() else 0x1234567L)

        mix(drawn.size.toLong())
        for (s in drawn) {
            mix(s.points.size.toLong())
            if (s.points.isNotEmpty()) {
                mixF(s.points.first().x); mixF(s.points.first().y)
                mixF(s.points.last().x); mixF(s.points.last().y)
            }
        }
        mix(log.path.size.toLong())
        for (sp in log.path) {
            mixF(sp.x); mixF(sp.y); mixF(sp.z); mixF(sp.timeSec)
        }
        mixF(log.nearestBeingX); mixF(log.nearestBeingZ)
        mixF(log.nearestPersonX); mixF(log.nearestPersonZ)
        mix(log.nearCount.toLong())
        mix(log.touches.size.toLong())
        for (t in log.touches) {
            mixF(t.timeSec); mixF(t.atX); mixF(t.atZ); mixF(t.personX); mixF(t.personZ)
            mix((t.answerAction?.ordinal ?: -1).toLong())
            mix((t.answerWord?.ordinal ?: -1).toLong())
        }
        for (sh in log.shows) mix(sh.ordinal.toLong() + 17L)
        mix(log.travelMode.ordinal.toLong())
        mixF(log.peakTrust)
        mixF(log.durationSec)
        mixF(log.nearDurationSec)
        mix(world.mood.ordinal.toLong())
        mix(world.ground.ordinal.toLong())
        mix(world.ridge.ordinal.toLong())
        mix(world.items.size.toLong())
        for (item in world.items.take(8)) {
            mix(item.kind.ordinal.toLong()); mixF(item.x); mixF(item.z)
        }
        return h
    }

    // -------------------------------------------------------------------------
    // Geometry: Drawn Protection, Open Space Map, Clipping & Noise
    // -------------------------------------------------------------------------

    private class Segment(val ax: Float, val ay: Float, val bx: Float, val by: Float)

    private class DrawnGeometry(drawn: List<InkStroke>) {
        val segments: List<Segment>
        val points: List<PaperPoint>
        val minX: Float
        val maxX: Float
        val minY: Float
        val maxY: Float
        val centerX: Float
        val centerY: Float
        val width: Float
        val height: Float

        init {
            val segs = ArrayList<Segment>(256)
            val pts = ArrayList<PaperPoint>(256)
            var x0 = Float.POSITIVE_INFINITY
            var x1 = Float.NEGATIVE_INFINITY
            var y0 = Float.POSITIVE_INFINITY
            var y1 = Float.NEGATIVE_INFINITY
            for (s in drawn) {
                for (i in s.points.indices) {
                    val p = s.points[i]
                    pts += p
                    if (p.x < x0) x0 = p.x
                    if (p.x > x1) x1 = p.x
                    if (p.y < y0) y0 = p.y
                    if (p.y > y1) y1 = p.y
                    if (i > 0) {
                        val prev = s.points[i - 1]
                        segs += Segment(prev.x, prev.y, p.x, p.y)
                    } else if (s.points.size == 1) {
                        segs += Segment(p.x, p.y, p.x, p.y)
                    }
                }
            }
            segments = segs
            points = pts
            minX = if (x0.isFinite()) x0 else -0.1f
            maxX = if (x1.isFinite()) x1 else 0.1f
            minY = if (y0.isFinite()) y0 else -0.1f
            maxY = if (y1.isFinite()) y1 else 0.1f
            centerX = (minX + maxX) * 0.5f
            centerY = (minY + maxY) * 0.5f
            width = (maxX - minX).coerceAtLeast(0.05f)
            height = (maxY - minY).coerceAtLeast(0.05f)
        }

        fun minDistToPoint(p: PaperPoint): Float {
            var best = Float.POSITIVE_INFINITY
            for (seg in segments) {
                val d = pointToSegmentDist(p.x, p.y, seg.ax, seg.ay, seg.bx, seg.by)
                if (d < best) best = d
            }
            return best
        }

        fun segmentTooClose(a: PaperPoint, b: PaperPoint, margin: Float): Boolean {
            val sMinX = minOf(a.x, b.x) - margin
            val sMaxX = maxOf(a.x, b.x) + margin
            val sMinY = minOf(a.y, b.y) - margin
            val sMaxY = maxOf(a.y, b.y) + margin
            for (seg in segments) {
                if (maxOf(seg.ax, seg.bx) < sMinX || minOf(seg.ax, seg.bx) > sMaxX ||
                    maxOf(seg.ay, seg.by) < sMinY || minOf(seg.ay, seg.by) > sMaxY
                ) continue
                if (segmentToSegmentDist(a.x, a.y, b.x, b.y, seg.ax, seg.ay, seg.bx, seg.by) < margin) {
                    return true
                }
            }
            return false
        }
    }

    private class OpenSpaceMap(drawn: DrawnGeometry) {
        private val drawnDist = FloatArray(SPACE_COLS * SPACE_ROWS)
        private val occupied = BooleanArray(SPACE_COLS * SPACE_ROWS)

        init {
            for (r in 0 until SPACE_ROWS) {
                val y = cellY(r)
                for (c in 0 until SPACE_COLS) {
                    val x = cellX(c)
                    drawnDist[r * SPACE_COLS + c] = drawn.minDistToPoint(PaperPoint(x, y))
                }
            }
        }

        private fun cellX(c: Int) = MIN_X + (c + 0.5f) / SPACE_COLS * (MAX_X - MIN_X)
        private fun cellY(r: Int) = MIN_Y + (r + 0.5f) / SPACE_ROWS * (MAX_Y - MIN_Y)

        fun isOccupied(x: Float, y: Float): Boolean {
            val c = (((x - MIN_X) / (MAX_X - MIN_X)) * SPACE_COLS).toInt().coerceIn(0, SPACE_COLS - 1)
            val r = (((y - MIN_Y) / (MAX_Y - MIN_Y)) * SPACE_ROWS).toInt().coerceIn(0, SPACE_ROWS - 1)
            return occupied[r * SPACE_COLS + c]
        }

        fun occupyStroke(stroke: InkStroke, pad: Float) {
            if (stroke.points.isEmpty()) return
            for (r in 0 until SPACE_ROWS) {
                val y = cellY(r)
                val row = r * SPACE_COLS
                for (c in 0 until SPACE_COLS) {
                    if (occupied[row + c]) continue
                    val x = cellX(c)
                    for (i in stroke.points.indices) {
                        val p = stroke.points[i]
                        val d = if (i > 0) {
                            val prev = stroke.points[i - 1]
                            pointToSegmentDist(x, y, prev.x, prev.y, p.x, p.y)
                        } else {
                            hypot(x - p.x, y - p.y)
                        }
                        if (d < pad) {
                            occupied[row + c] = true
                            break
                        }
                    }
                }
            }
        }

        fun checkBoxClearance(cx: Float, cy: Float, w: Float, h: Float, clearance: Float): Float? {
            val halfW = w * 0.5f
            val halfH = h * 0.5f
            val c0 = (((cx - halfW - MIN_X) / (MAX_X - MIN_X)) * SPACE_COLS).toInt().coerceIn(0, SPACE_COLS - 1)
            val c1 = (((cx + halfW - MIN_X) / (MAX_X - MIN_X)) * SPACE_COLS).toInt().coerceIn(0, SPACE_COLS - 1)
            val r0 = (((cy - halfH - MIN_Y) / (MAX_Y - MIN_Y)) * SPACE_ROWS).toInt().coerceIn(0, SPACE_ROWS - 1)
            val r1 = (((cy + halfH - MIN_Y) / (MAX_Y - MIN_Y)) * SPACE_ROWS).toInt().coerceIn(0, SPACE_ROWS - 1)
            var minClear = Float.POSITIVE_INFINITY
            for (rr in r0..r1) {
                val row = rr * SPACE_COLS
                for (cc in c0..c1) {
                    val d = drawnDist[row + cc]
                    if (d < clearance * 1.06f || occupied[row + cc]) return null
                    if (d < minClear) minClear = d
                }
            }
            return minClear
        }

        fun findOpenBox(
            prefX: Float,
            prefY: Float,
            w: Float,
            h: Float,
            clearance: Float,
            minCenterY: Float = MIN_Y,
        ): PaperPoint? {
            val halfW = w * 0.5f
            val halfH = h * 0.5f
            var bestScore = Float.POSITIVE_INFINITY
            var bestX = Float.NaN
            var bestY = Float.NaN

            for (r in 0 until SPACE_ROWS) {
                val cy = cellY(r)
                if (cy < minCenterY || cy - halfH < MIN_Y || cy + halfH > MAX_Y) continue
                for (c in 0 until SPACE_COLS) {
                    val cx = cellX(c)
                    if (cx - halfW < MIN_X || cx + halfW > MAX_X) continue
                    val minClear = checkBoxClearance(cx, cy, w, h, clearance) ?: continue
                    val distToPref = hypot((cx - prefX), (cy - prefY) * 1.4f)
                    val score = distToPref - minClear.coerceAtMost(0.06f) * 0.25f
                    if (score < bestScore) {
                        bestScore = score
                        bestX = cx
                        bestY = cy
                    }
                }
            }
            return if (bestX.isFinite()) PaperPoint(bestX, bestY) else null
        }
    }

    private fun findHaloEdgePoint(drawn: DrawnGeometry, ux: Float, uy: Float, clearance: Float): PaperPoint {
        var bestProj = Float.NEGATIVE_INFINITY
        var anchor = PaperPoint(drawn.centerX, drawn.centerY)
        for (p in drawn.points) {
            val proj = (p.x - drawn.centerX) * ux + (p.y - drawn.centerY) * uy
            if (proj > bestProj) {
                bestProj = proj
                anchor = p
            }
        }
        var step = clearance
        while (step < 0.25f) {
            val cand = PaperPoint(
                x = (anchor.x + ux * step).coerceIn(MIN_X + 0.01f, MAX_X - 0.01f),
                y = (anchor.y + uy * step).coerceIn(MIN_Y + 0.01f, MAX_Y - 0.01f),
            )
            if (drawn.minDistToPoint(cand) >= clearance) return cand
            step += 0.010f
        }
        return repelFromDrawn(anchor, drawn, clearance)
    }

    private fun repelFromDrawn(p: PaperPoint, drawn: DrawnGeometry, clearance: Float): PaperPoint {
        var cx = p.x
        var cy = p.y
        repeat(6) {
            var bestD = Float.POSITIVE_INFINITY
            var nearX = drawn.centerX
            var nearY = drawn.centerY
            for (seg in drawn.segments) {
                val (nx, ny) = closestPointOnSegment(cx, cy, seg.ax, seg.ay, seg.bx, seg.by)
                val d = hypot(cx - nx, cy - ny)
                if (d < bestD) {
                    bestD = d
                    nearX = nx
                    nearY = ny
                }
            }
            if (bestD >= clearance) return PaperPoint(cx, cy)
            val dx = cx - nearX
            val dy = cy - nearY
            val dl = hypot(dx, dy)
            val push = (clearance - bestD) + 0.006f
            if (dl > 1e-4f) {
                cx += dx / dl * push
                cy += dy / dl * push
            } else {
                cx += push
            }
            cx = cx.coerceIn(MIN_X + 0.01f, MAX_X - 0.01f)
            cy = cy.coerceIn(MIN_Y + 0.01f, MAX_Y - 0.01f)
        }
        return PaperPoint(cx, cy)
    }

    private fun clipPolylineOutsideDrawnAndSpace(
        pts: List<PaperPoint>,
        drawn: DrawnGeometry,
        space: OpenSpaceMap,
        margin: Float,
        avoidSpace: Boolean,
    ): List<List<PaperPoint>> {
        if (pts.isEmpty()) return emptyList()
        if (pts.size == 1) {
            val ok = drawn.minDistToPoint(pts[0]) >= margin && (!avoidSpace || !space.isOccupied(pts[0].x, pts[0].y))
            return if (ok) listOf(pts) else emptyList()
        }
        val dense = resampleUniform(pts, 0.008f)
        val out = ArrayList<List<PaperPoint>>()
        var cur = ArrayList<PaperPoint>()
        for (i in dense.indices) {
            val p = dense[i]
            val okPoint = drawn.minDistToPoint(p) >= margin && (!avoidSpace || !space.isOccupied(p.x, p.y))
            val okSeg = cur.isEmpty() || !drawn.segmentTooClose(cur.last(), p, margin)
            if (okPoint && okSeg) {
                cur += p
            } else {
                if (cur.size >= 2) out += cur
                cur = ArrayList()
                if (okPoint) cur += p
            }
        }
        if (cur.size >= 2) out += cur
        return out
    }

    private fun clipPolylineOutsideDrawn(
        pts: List<PaperPoint>,
        drawn: DrawnGeometry,
        margin: Float,
    ): List<List<PaperPoint>> = clipPolylineOutsideDrawnAndSpace(pts, drawn, OpenSpaceMap(drawn), margin, avoidSpace = false)

    private fun sanitizeAgainstDrawn(stroke: InkStroke, drawn: DrawnGeometry, clearance: Float): InkStroke? {
        if (stroke.points.isEmpty()) return null
        if (!crossesOrTooClose(stroke, drawn, clearance * 0.92f)) return stroke
        val pts = stroke.points
        var bestStart = 0
        var bestLen = 0
        var runStart = -1
        for (i in pts.indices) {
            val ok = drawn.minDistToPoint(pts[i]) >= clearance * 0.94f &&
                (runStart < 0 || !drawn.segmentTooClose(pts[i - 1], pts[i], clearance * 0.94f))
            if (ok) {
                if (runStart < 0) runStart = i
                val len = i - runStart + 1
                if (len > bestLen) {
                    bestLen = len
                    bestStart = runStart
                }
            } else {
                runStart = if (drawn.minDistToPoint(pts[i]) >= clearance * 0.94f) i else -1
            }
        }
        if (bestLen < 2) return null
        val subPts = pts.subList(bestStart, bestStart + bestLen)
        if (polylineLength(subPts) < 0.008f) return null
        return InkStroke(
            id = stroke.id,
            points = subPts,
            speeds = if (stroke.speeds.size == pts.size) stroke.speeds.subList(bestStart, bestStart + bestLen) else emptyList(),
            pressures = if (stroke.pressures.size == pts.size) stroke.pressures.subList(bestStart, bestStart + bestLen) else emptyList(),
        )
    }

    private fun crossesOrTooClose(stroke: InkStroke, drawn: DrawnGeometry, margin: Float): Boolean {
        val pts = stroke.points
        if (pts.isEmpty()) return false
        if (pts.size == 1) return drawn.minDistToPoint(pts[0]) < margin
        for (i in 1 until pts.size) {
            if (drawn.segmentTooClose(pts[i - 1], pts[i], margin)) return true
        }
        return false
    }

    private fun polylineLength(pts: List<PaperPoint>): Float {
        var len = 0f
        for (i in 1 until pts.size) len += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        return len
    }

    private fun resampleUniform(pts: List<PaperPoint>, step: Float): List<PaperPoint> {
        if (pts.size <= 1) return pts
        val total = polylineLength(pts)
        if (total < 1e-4f) return listOf(pts.first())
        val count = max(2, ceil(total / step.coerceAtLeast(0.003f)).toInt() + 1).coerceAtMost(96)
        val out = ArrayList<PaperPoint>(count)
        out += pts.first()
        val targetStep = total / (count - 1)
        var acc = 0f
        var nextAt = targetStep
        for (i in 1 until pts.size) {
            val a = pts[i - 1]
            val b = pts[i]
            val seg = hypot(b.x - a.x, b.y - a.y)
            if (seg < 1e-6f) continue
            while (acc + seg >= nextAt && out.size < count - 1) {
                val f = ((nextAt - acc) / seg).coerceIn(0f, 1f)
                out += PaperPoint(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)
                nextAt += targetStep
            }
            acc += seg
        }
        out += pts.last()
        return out
    }

    private fun simplifyRdp(pts: List<PaperPoint>, eps: Float): List<PaperPoint> {
        if (pts.size <= 2) return pts
        val keep = BooleanArray(pts.size)
        keep[0] = true
        keep[pts.lastIndex] = true
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to pts.lastIndex)
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            var bestIdx = -1
            var bestD = eps
            for (i in a + 1 until b) {
                val d = pointToSegmentDist(pts[i].x, pts[i].y, pts[a].x, pts[a].y, pts[b].x, pts[b].y)
                if (d > bestD) {
                    bestD = d
                    bestIdx = i
                }
            }
            if (bestIdx >= 0) {
                keep[bestIdx] = true
                stack.addLast(a to bestIdx)
                stack.addLast(bestIdx to b)
            }
        }
        val out = ArrayList<PaperPoint>()
        for (i in pts.indices) if (keep[i]) out += pts[i]
        return out
    }

    private fun trimEndBy(pts: List<PaperPoint>, trimLen: Float): List<PaperPoint> {
        if (pts.size <= 2 || trimLen <= 1e-4f) return pts
        var rem = trimLen
        val out = ArrayList(pts)
        while (out.size > 2 && rem > 0f) {
            val a = out[out.size - 2]
            val b = out.last()
            val d = hypot(b.x - a.x, b.y - a.y)
            if (d <= rem) {
                out.removeAt(out.lastIndex)
                rem -= d
            } else {
                val f = (d - rem) / d
                out[out.lastIndex] = PaperPoint(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f)
                rem = 0f
            }
        }
        return out
    }

    private fun tangentAt(pts: List<PaperPoint>, idx: Int): PaperPoint {
        val i0 = (idx - 1).coerceAtLeast(0)
        val i1 = (idx + 1).coerceAtMost(pts.lastIndex)
        val dx = pts[i1].x - pts[i0].x
        val dy = pts[i1].y - pts[i0].y
        val dl = hypot(dx, dy)
        return if (dl > 1e-5f) PaperPoint(dx / dl, dy / dl) else PaperPoint(1f, 0f)
    }

    private fun valueNoise1D(x: Float): Float {
        val xi = floor(x).toInt()
        val f = x - xi
        val u = f * f * (3f - 2f * f)
        return hash1D(xi) * (1f - u) + hash1D(xi + 1) * u
    }

    private fun linearNoise1D(x: Float): Float {
        val xi = floor(x).toInt()
        val f = x - xi
        return hash1D(xi) * (1f - f) + hash1D(xi + 1) * f
    }

    private fun hash1D(n: Int): Float {
        var h = n * 0x27d4eb2d
        h = (h xor (h ushr 15)) * 0x165667b1
        h = h xor (h ushr 16)
        return (h and 0xFFFF) / 32767.5f - 1f
    }

    private fun pointToSegmentDist(p: PaperPoint, a: PaperPoint, b: PaperPoint): Float =
        pointToSegmentDist(p.x, p.y, a.x, a.y, b.x, b.y)

    private fun pointToSegmentDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val (nx, ny) = closestPointOnSegment(px, py, ax, ay, bx, by)
        return hypot(px - nx, py - ny)
    }

    private fun closestPointOnSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Pair<Float, Float> {
        val vx = bx - ax
        val vy = by - ay
        val l2 = vx * vx + vy * vy
        if (l2 < 1e-10f) return ax to ay
        val t = (((px - ax) * vx + (py - ay) * vy) / l2).coerceIn(0f, 1f)
        return (ax + vx * t) to (ay + vy * t)
    }

    internal fun segmentToSegmentDist(
        ax: Float, ay: Float, bx: Float, by: Float,
        cx: Float, cy: Float, dx: Float, dy: Float,
    ): Float {
        if (segmentsIntersect(ax, ay, bx, by, cx, cy, dx, dy)) return 0f
        return minOf(
            pointToSegmentDist(ax, ay, cx, cy, dx, dy),
            pointToSegmentDist(bx, by, cx, cy, dx, dy),
            pointToSegmentDist(cx, cy, ax, ay, bx, by),
            pointToSegmentDist(dx, dy, ax, ay, bx, by),
        )
    }

    private fun segmentsIntersect(
        ax: Float, ay: Float, bx: Float, by: Float,
        cx: Float, cy: Float, dx: Float, dy: Float,
    ): Boolean {
        fun orient(px: Float, py: Float, qx: Float, qy: Float, rx: Float, ry: Float): Float =
            (qx - px) * (ry - py) - (qy - py) * (rx - px)
        val o1 = orient(ax, ay, bx, by, cx, cy)
        val o2 = orient(ax, ay, bx, by, dx, dy)
        val o3 = orient(cx, cy, dx, dy, ax, ay)
        val o4 = orient(cx, cy, dx, dy, bx, by)
        if ((o1 > 0f && o2 < 0f || o1 < 0f && o2 > 0f) &&
            (o3 > 0f && o4 < 0f || o3 < 0f && o4 > 0f)
        ) return true
        return false
    }
}
