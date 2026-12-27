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
 * 4. Every added mark comes from the visit ([StoryLog]) and [WorldLayout] ([WorldKit] silhouettes), never stock or species lists.
 * 5. Sparse: 8 to 25 added strokes, deterministic for the same visit, distinct for different visits.
 * 6. Ordered the way a hand would draw them: horizon -> world things -> travel trail -> person -> touch mark.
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

    private const val SIL_GRID = 64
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
        val clearance = maxOf(0.022f, hand.estimatedInkHalfWidth * 2.85f).coerceAtMost(0.042f)
        val nextIdStart = (drawn.maxOfOrNull { it.id } ?: 0L) + 1001L
        var nextId = nextIdStart

        val space = OpenSpaceMap(drawnIndex)
        val rawGroups = ArrayList<StrokeGroup>()

        // 1. Living horizon curve derived from world.land + world.ridge + world.ground + world.setting.
        val horizonBaseY = chooseHorizonY(drawnIndex, world, rng)
        val horizon = buildHorizonCurve(world, horizonBaseY, drawnIndex, hand, rng)
        val horizonStrokes = ArrayList<InkStroke>()
        for (poly in horizon.polylines) {
            val clipped = clipPolylineOutsideDrawn(poly, drawnIndex, clearance)
            for (seg in clipped) {
                if (polylineLength(seg) < 0.055f) continue
                val styled = stylizePolyline(
                    raw = seg,
                    hand = hand,
                    rng = rng,
                    closed = false,
                    allowMidGap = hand.gapTendency > 0.45f && polylineLength(seg) > 0.26f,
                    speedOffset = (rng.nextFloat() - 0.5f) * 0.02f,
                    id = nextId++,
                )
                val safe = sanitizeAgainstDrawn(styled, drawnIndex, clearance)
                if (safe != null) {
                    horizonStrokes += safe
                }
            }
        }
        if (horizonStrokes.isNotEmpty()) {
            rawGroups += StrokeGroup(Priority.HORIZON, horizonStrokes)
        }

        // 2. Reserve & build the person as a tiny plain figure where the two were nearest (nothing if no contact!).
        // Computed before world landmarks so nothing crowds the person, then emitted in drawing order after trail.
        var personAnchor: PaperPoint? = null
        val personStrokes = ArrayList<InkStroke>()
        if (log.hasNearestEncounter) {
            val dx = log.nearestPersonX - log.nearestBeingX
            val dz = log.nearestPersonZ - log.nearestBeingZ
            val sideX = if (abs(dx) > 0.15f) (if (dx >= 0f) 1f else -1f) else (if (rng.nextBoolean()) 1f else -1f)
            val closeness = (1f - (log.nearestDistance / 5.5f).coerceIn(0f, 1f))
            val figureH = (0.064f + 0.014f * closeness).coerceIn(0.062f, 0.082f)
            val figureW = figureH * 0.46f
            val prefX = (if (sideX > 0f) drawnIndex.maxX + clearance + figureW * 1.9f else drawnIndex.minX - clearance - figureW * 1.9f)
                .coerceIn(MIN_X + figureW * 1.2f, MAX_X - figureW * 1.2f)
            val spot = findGroundedSpot(
                prefX = prefX,
                w = figureW * 1.45f,
                h = figureH * 1.15f,
                horizon = horizon,
                space = space,
                clearance = clearance,
                baseLift = 0.002f,
                allowVerticalFloat = world.setting == Setting.AIR || world.ground == Ground.CLOUD,
            )
            if (spot != null) {
                personAnchor = spot
                val reachingTowardDrawing = log.touches.isNotEmpty() || log.peakTrust > 0.55f
                val facingSign = if (drawnIndex.centerX >= spot.x) 1f else -1f
                val figureLines = buildTinyPerson(
                    centerX = spot.x,
                    baseY = spot.y - figureH * 0.5f,
                    height = figureH,
                    facingSign = facingSign,
                    reaching = reachingTowardDrawing,
                    dzHint = dz,
                )
                for (line in figureLines) {
                    val styled = stylizePolyline(
                        raw = line.points,
                        hand = hand,
                        rng = rng,
                        closed = line.closed,
                        allowMidGap = false,
                        speedOffset = (rng.nextFloat() - 0.5f) * 0.02f,
                        id = nextId++,
                    )
                    val safe = sanitizeAgainstDrawn(styled, drawnIndex, clearance)
                    if (safe != null) {
                        personStrokes += safe
                        space.occupyStroke(safe, pad = 0.044f)
                    }
                }
            }
        }

        // 3. Two or three things that really stood in this world, projected from their actual 3D WorldKit meshes.
        // Strictly seated on the horizon for grounded things, simplified to the drawing's coarseness, never floating blobs.
        val selectedItems = selectWorldItems(world, log, rng)
        val habitat = habitatOf(world)
        val targetItems = if (log.hasNearestEncounter) 2 else 3
        var placedItems = 0
        val placedItemXs = ArrayList<Float>(3)
        for ((idx, item) in selectedItems.withIndex()) {
            if (placedItems >= targetItems) break
            val mesh = WorldKit.build(
                kind = item.kind,
                variant = Math.floorMod((seed + idx * 31L).toInt(), WorldKit.variants(item.kind)),
                level = 2,
                seed = seed xor (idx.toLong() * -7046029254386353131L),
                habitat = habitat,
            )
            if (mesh.pieces.isEmpty() && mesh.foliage.isEmpty()) continue
            val floating = WorldKit.moves(item.kind) || item.kind == WorldKind.CLOUD
            val (prefX, prefY, targetW, targetH) = preferredItemPlacement(
                item = item,
                index = placedItems,
                horizon = horizon,
                personAnchor = personAnchor,
                placedItemXs = placedItemXs,
                rng = rng,
            )
            val viewYaw = item.yaw + (rng.nextFloat() - 0.5f) * 0.35f
            val projected = projectItemMeshToLines(
                mesh = mesh,
                floating = floating,
                viewYaw = viewYaw,
                coarsenessPaper = hand.coarseness,
                targetH = targetH,
            )
            if (projected.isEmpty()) continue

            val placed = placeProjectedItem(
                lines = projected,
                prefX = prefX,
                prefY = prefY,
                targetW = targetW,
                targetH = targetH,
                horizon = horizon,
                space = space,
                drawnIndex = drawnIndex,
                clearance = clearance,
                floating = floating,
                placedItemXs = placedItemXs,
            ) ?: continue

            val itemStrokes = ArrayList<InkStroke>()
            for (line in placed.lines) {
                val styled = stylizePolyline(
                    raw = line.points,
                    hand = hand,
                    rng = rng,
                    closed = line.closed,
                    allowMidGap = false,
                    speedOffset = (rng.nextFloat() - 0.5f) * 0.02f,
                    id = nextId++,
                )
                val safe = sanitizeAgainstDrawn(styled, drawnIndex, clearance)
                if (safe != null) {
                    itemStrokes += safe
                }
            }
            if (itemStrokes.isNotEmpty()) {
                for (s in itemStrokes) space.occupyStroke(s, pad = 0.044f)
                placedItemXs += placed.centerX
                rawGroups += StrokeGroup(
                    priority = if (placedItems < 2) Priority.WORLD_MAIN else Priority.WORLD_EXTRA,
                    strokes = itemStrokes,
                )
                placedItems++
            }
        }

        // 4. Trail of where the being actually went, in its kind of movement (prints, line of air, ripples, roll).
        val trailStrokes = ArrayList<InkStroke>()
        if (log.pathLength > 0.35f && log.path.size >= 2) {
            val paperTrail = projectVisitPathToOpenPaper(
                log = log,
                drawnIndex = drawnIndex,
                personAnchor = personAnchor,
                horizon = horizon,
                clearance = clearance,
                space = space,
                rng = rng,
            )
            if (paperTrail.size >= 2) {
                val trailLines = buildTrailLines(
                    trail = paperTrail,
                    mode = log.travelMode,
                    shows = log.shows,
                    hand = hand,
                    rng = rng,
                )
                for (line in trailLines) {
                    val clipped = clipPolylineOutsideDrawn(line.points, drawnIndex, clearance)
                    for (seg in clipped) {
                        if (seg.size == 1 && line.points.size == 1) {
                            val dot = InkStroke(
                                id = nextId++,
                                points = seg,
                                speeds = listOf(hand.meanSpeed.coerceIn(0.05f, 0.94f)),
                                pressures = listOf(hand.meanPressure.coerceIn(0.25f, 0.96f)),
                            )
                            if (drawnIndex.minDistToPoint(seg[0]) >= clearance) {
                                trailStrokes += dot
                                space.occupyStroke(dot, pad = 0.012f)
                            }
                            continue
                        }
                        if (polylineLength(seg) < 0.008f) continue
                        val styled = stylizePolyline(
                            raw = seg,
                            hand = hand,
                            rng = rng,
                            closed = line.closed,
                            allowMidGap = false,
                            speedOffset = (rng.nextFloat() - 0.5f) * 0.02f,
                            id = nextId++,
                        )
                        val safe = sanitizeAgainstDrawn(styled, drawnIndex, clearance)
                        if (safe != null) {
                            trailStrokes += safe
                            space.occupyStroke(safe, pad = 0.014f)
                        }
                    }
                }
            }
        }
        if (trailStrokes.isNotEmpty()) {
            rawGroups += StrokeGroup(Priority.TRAIL, trailStrokes)
        }
        if (personStrokes.isNotEmpty()) {
            rawGroups += StrokeGroup(Priority.PERSON, personStrokes)
        }

        // 5. Where it was touched: a small mark right outside the touched side (nothing if never touched!).
        val touchStrokes = ArrayList<InkStroke>()
        if (log.touches.isNotEmpty()) {
            val distinctTouches = pickDistinctTouches(log.touches, maxCount = 2)
            for ((tIdx, touch) in distinctTouches.withIndex()) {
                val markLines = buildTouchMark(
                    touch = touch,
                    touchIndex = tIdx,
                    drawnIndex = drawnIndex,
                    personAnchor = personAnchor,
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
                        speedOffset = (rng.nextFloat() - 0.5f) * 0.02f,
                        id = nextId++,
                    )
                    val safe = sanitizeAgainstDrawn(styled, drawnIndex, clearance)
                    if (safe != null) {
                        touchStrokes += safe
                        space.occupyStroke(safe, pad = 0.012f)
                    }
                }
            }
        }
        if (touchStrokes.isNotEmpty()) {
            rawGroups += StrokeGroup(Priority.TOUCH, touchStrokes)
        }

        // Assemble strictly in human drawing order: horizon -> world -> trail -> person -> touch.
        var added = assembleInDrawingOrder(rawGroups)

        // If fewer than MIN_ADDED_STROKES (e.g., quiet no-contact or still landscape), add 1-3 distant ridge/cloud echoes.
        if (added.size < MIN_ADDED_STROKES) {
            val extras = buildFallbackWorldEchoes(
                needed = MIN_ADDED_STROKES - added.size,
                world = world,
                horizon = horizon,
                hand = hand,
                drawnIndex = drawnIndex,
                space = space,
                clearance = clearance,
                rng = rng,
                nextId = { nextId++ },
            )
            val headEnd = rawGroups.takeWhile {
                it.priority == Priority.HORIZON || it.priority == Priority.WORLD_MAIN || it.priority == Priority.WORLD_EXTRA
            }.sumOf { it.strokes.size }
            val merged = ArrayList<InkStroke>(added.size + extras.size)
            merged.addAll(added.subList(0, headEnd.coerceAtMost(added.size)))
            merged.addAll(extras)
            merged.addAll(added.subList(headEnd.coerceAtMost(added.size), added.size))
            added = merged
        }

        if (added.size > MAX_ADDED_STROKES) {
            added = trimToBudget(rawGroups, MAX_ADDED_STROKES)
        }

        // Final hard guarantee: drawn strokes come first bit-for-bit unchanged; no added stroke crosses drawn.
        // Assign strictly monotonic IDs in final human drawing order: horizon -> world -> trail -> person -> touch.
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
    // Stage 2: Expressive Horizon from WorldLayout (Land + Ridge + Ground)
    // -------------------------------------------------------------------------

    private class HorizonCurve(
        val baseY: Float,
        private val sampleXs: FloatArray,
        private val sampleYs: FloatArray,
        val polylines: List<List<PaperPoint>>,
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

    private fun chooseHorizonY(drawn: DrawnGeometry, world: WorldLayout, rng: Random): Float {
        val jitter = (rng.nextFloat() - 0.5f) * 0.022f
        return when {
            world.setting == Setting.AIR || world.ground == Ground.CLOUD -> {
                (-0.135f + jitter).coerceIn(MIN_Y + 0.035f, -0.075f)
            }
            world.setting == Setting.UNDERWATER -> {
                (MIN_Y + 0.052f + jitter * 0.5f).coerceIn(MIN_Y + 0.030f, -0.125f)
            }
            else -> {
                // Seat horizon gracefully near the drawing's lower fifth, giving room above for hills/landmarks and below for foreground tracks.
                val base = drawn.minY + drawn.height * 0.16f
                (base + jitter).coerceIn(-0.140f, 0.015f)
            }
        }
    }

    private fun buildHorizonCurve(
        world: WorldLayout,
        horizonY: Float,
        drawn: DrawnGeometry,
        hand: HandProfile,
        rng: Random,
    ): HorizonCurve {
        val samples = 36
        val zFar = -22f
        val xSpanWorld = 34f
        val phase = rng.nextFloat() * 6.283f
        val xLeft = MIN_X + rng.nextFloat() * 0.018f
        val xRight = MAX_X - rng.nextFloat() * 0.018f
        val xs = FloatArray(samples + 1)
        val ys = FloatArray(samples + 1)

        val isAirCloud = world.setting == Setting.AIR || world.ground == Ground.CLOUD
        val ridgeAmp = when (world.ridge) {
            Ridge.PEAKS -> 0.088f
            Ridge.KARST -> 0.082f
            Ridge.HILLS -> 0.052f
            Ridge.DUNES -> 0.044f
        }

        // Let hills/peaks rise naturally on the open wings while staying calmer near the drawing's center.
        for (i in 0..samples) {
            val u = i.toFloat() / samples
            val px = xLeft + (xRight - xLeft) * u
            val wx = (u - 0.5f) * 2f * xSpanWorld
            val landH = world.land.height(wx, zFar) / Land.LIMIT // -1..1
            val wingWeight = (abs(px - drawn.centerX) / 0.36f).coerceIn(0.32f, 1.0f)

            val shape = when {
                world.ground == Ground.WATER -> {
                    0.014f * sin(u * 8.5f + phase) + 0.008f * cos(u * 14f - phase)
                }
                isAirCloud -> {
                    // Airy cloud-bank swells with distant mountain/karst hint on one wing.
                    val swell = 0.032f * abs(sin(u * 4.2f + phase)) + 0.016f * sin(u * 8.4f + phase * 0.7f)
                    val peakHint = if (world.ridge == Ridge.PEAKS || world.ridge == Ridge.KARST) {
                        val tri = 1f - abs(((u * 2.2f + phase * 0.2f) % 1f) * 2f - 1f)
                        0.052f * tri * tri * wingWeight
                    } else 0f
                    swell * 0.75f + peakHint
                }
                world.ridge == Ridge.PEAKS -> {
                    val tri1 = 1f - abs(((u * 2.6f + phase * 0.22f) % 1f) * 2f - 1f)
                    val tri2 = 1f - abs(((u * 4.1f + phase * 0.6f) % 1f) * 2f - 1f)
                    ridgeAmp * wingWeight * (tri1 * tri1 * 0.78f + tri2 * 0.22f + 0.22f * landH)
                }
                world.ridge == Ridge.KARST -> {
                    val dome = sin(u * 6.4f + phase).coerceAtLeast(0f)
                    val mound = dome * dome * sqrt(dome.coerceAtLeast(1e-4f))
                    ridgeAmp * wingWeight * (mound * 0.92f + 0.24f * landH)
                }
                world.ridge == Ridge.DUNES -> {
                    val s = sin(u * 4.6f + phase)
                    val asym = 0.65f * s + 0.26f * sin(u * 9.2f + phase + 0.85f)
                    ridgeAmp * (0.45f + 0.55f * wingWeight) * (asym * 0.55f + 0.35f + 0.22f * landH)
                }
                else -> { // HILLS
                    val hill = 0.55f * sin(u * 5.2f + phase) + 0.35f * cos(u * 2.9f - phase) + 0.30f * landH
                    ridgeAmp * (0.40f + 0.60f * wingWeight) * (hill * 0.55f + 0.42f)
                }
            }
            xs[i] = px
            ys[i] = (horizonY + shape).coerceIn(MIN_Y + 0.018f, MAX_Y - 0.045f)
        }

        val raw = List(samples + 1) { i -> PaperPoint(xs[i], ys[i]) }
        val eps = hand.coarseness * (0.34f + 0.36f * hand.angularity)
        val simplified = simplifyRdp(raw, eps.coerceIn(0.0035f, 0.011f))

        // For air/cloud worlds, break into 2 open airy cloud/ridge sweeps on left & right wings rather than a rigid floor shelf.
        val polys = if (isAirCloud && simplified.size >= 6) {
            val mid = simplified.size / 2
            val leftWing = simplified.subList(0, (mid + 1).coerceAtMost(simplified.size))
            val rightWing = simplified.subList((mid).coerceAtLeast(0), simplified.size)
            listOf(leftWing, rightWing).filter { it.size >= 2 }
        } else {
            listOf(simplified)
        }
        return HorizonCurve(horizonY, xs, ys, polys)
    }

    // -------------------------------------------------------------------------
    // Stage 3: World Landmarks Projected Directly from WorldKit 3D Meshes
    // -------------------------------------------------------------------------

    private fun habitatOf(world: WorldLayout): WorldHabitat = when {
        world.setting == Setting.UNDERWATER -> WorldHabitat.SEA
        world.ground == Ground.SAND -> WorldHabitat.DESERT
        else -> WorldHabitat.LAND
    }

    private fun selectWorldItems(world: WorldLayout, log: StoryLog, rng: Random): List<WorldItem> {
        if (world.items.isEmpty()) return emptyList()
        val endSpot = log.path.lastOrNull()
        val scored = world.items.withIndex()
            .filter { (_, item) ->
                item.kind != WorldKind.CLOUD && (
                    item.kind.height >= 0.45f || item.kind == WorldKind.BOAT ||
                        item.kind == WorldKind.DUNE || item.kind == WorldKind.ROCK || item.kind == WorldKind.SCHOLAR_ROCK
                    )
            }
            .map { (idx, item) ->
                val floating = WorldKit.moves(item.kind)
                val plannedBonus = if (idx < world.planned) 3.2f else 0f
                val groundedBonus = if (!floating) 3.5f else -2.0f
                val landmarkBonus = when {
                    item.kind.height >= 2.2f -> 1.8f
                    item.kind.height >= 1.2f -> 1.1f
                    else -> 0.4f
                }
                val nearPathBonus = if (endSpot != null) {
                    val d = hypot(item.x - endSpot.x, item.z - endSpot.z)
                    (1.0f / (1f + d * 0.12f))
                } else 0f
                item to (plannedBonus + groundedBonus + landmarkBonus + nearPathBonus + rng.nextFloat() * 0.65f)
            }
            .sortedByDescending { it.second }

        val picked = ArrayList<WorldItem>(6)
        val usedKinds = HashSet<WorldKind>()
        for ((item, _) in scored) {
            if (item.kind in usedKinds) continue
            picked += item
            usedKinds += item.kind
            if (picked.size >= 6) break
        }
        return picked
    }

    private data class RawLine(val points: List<PaperPoint>, val closed: Boolean)

    /**
     * Projects any 3D [ItemMesh] from [WorldKit] into 1-2 clean 2D silhouette lines,
     * smoothed against grid staircasing and simplified to the person's drawing coarseness.
     */
    private fun projectItemMeshToLines(
        mesh: ItemMesh,
        floating: Boolean,
        viewYaw: Float,
        coarsenessPaper: Float,
        targetH: Float,
    ): List<RawLine> {
        val c = cos(viewYaw)
        val s = sin(viewYaw)
        fun projX(x: Float, z: Float) = x * c - z * s

        var minU = Float.POSITIVE_INFINITY
        var maxU = Float.NEGATIVE_INFINITY
        var minV = Float.POSITIVE_INFINITY
        var maxV = Float.NEGATIVE_INFINITY

        fun scanBounds(pos: FloatArray) {
            var i = 0
            while (i + 2 < pos.size) {
                val u = projX(pos[i], pos[i + 2])
                val v = pos[i + 1]
                if (u < minU) minU = u
                if (u > maxU) maxU = u
                if (v < minV) minV = v
                if (v > maxV) maxV = v
                i += 3
            }
        }
        for (p in mesh.pieces) scanBounds(p.mesh.positions)
        for (f in mesh.foliage) scanBounds(f.positions)
        if (!minU.isFinite() || maxU - minU < 1e-4f || maxV - minV < 1e-4f) return emptyList()

        val spanU = maxU - minU
        val spanV = maxV - minV
        val maxSpan = maxOf(spanU, spanV)
        val pad = 4
        val usable = (SIL_GRID - 2 * pad).toFloat()
        val scale = usable / maxSpan
        val offX = pad + (usable - spanU * scale) * 0.5f
        val offY = pad + (usable - spanV * scale) * 0.5f

        fun toGx(u: Float) = offX + (u - minU) * scale
        fun toGy(v: Float) = offY + (v - minV) * scale
        fun toNorm(gx: Float, gy: Float): PaperPoint = PaperPoint(
            x = ((gx - offX) / (spanU * scale).coerceAtLeast(1f) - 0.5f) * (spanU / maxSpan),
            y = ((gy - offY) / (spanV * scale).coerceAtLeast(1f) - 0.5f) * (spanV / maxSpan),
        )

        val hasFoliage = mesh.foliage.any { it.indices.size >= 3 }
        val fullMask = BooleanArray(SIL_GRID * SIL_GRID)
        for (p in mesh.pieces) rasterizeTriangles(p.mesh.positions, p.mesh.indices, c, s, ::toGx, ::toGy, fullMask, splatVertices = false)
        for (f in mesh.foliage) rasterizeTriangles(f.positions, f.indices, c, s, ::toGx, ::toGy, fullMask, splatVertices = true)

        // Bridge sparse foliage leaves into one cohesive organic silhouette, while keeping solid openings (arches/gates) crisp.
        val cleanMask = if (hasFoliage) closeMask(fullMask, radius = 2) else fullMask

        val outer = traceOuterBoundary(cleanMask)
        if (outer.size < 6) return emptyList()

        // Smooth out 64x64 raster staircasing before paper-scale coarseness simplification.
        val smoothOuter = smoothBoundary(outer, closed = true, passes = 2).map { toNorm(it.x, it.y) }
        val trimmedOuter = if (floating) smoothOuter else dropBottomFlatEdge(smoothOuter, keepClosed = false, cutoffFrac = 0.05f)

        // Convert paper-space coarseness into normalized silhouette units so items keep iconic shape at the drawing's coarseness.
        val normEps = (coarsenessPaper * 0.62f / targetH.coerceAtLeast(0.05f)).coerceIn(0.032f, 0.078f)
        val outerSimp = simplifyRdp(trimmedOuter, normEps)
        if (outerSimp.size < 3) return emptyList()

        val lines = ArrayList<RawLine>(2)
        lines += RawLine(outerSimp, closed = floating)

        // If the 3D mesh has a genuine architectural/natural opening (bridge arch, gate, pavilion, reef arch), draw that inner arch!
        val hole = traceLargestInteriorHole(cleanMask)
        if (hole != null && hole.size >= 8) {
            val smoothHole = smoothBoundary(hole, closed = true, passes = 2).map { toNorm(it.x, it.y) }
            val holeNorm = dropBottomFlatEdge(smoothHole, keepClosed = false, cutoffFrac = 0.09f)
            val holeSimp = simplifyRdp(holeNorm, (normEps * 0.90f).coerceIn(0.032f, 0.075f))
            if (holeSimp.size >= 3) {
                lines += RawLine(holeSimp, closed = false)
            }
        }
        return lines
    }

    private fun smoothBoundary(pts: List<PaperPoint>, closed: Boolean, passes: Int): List<PaperPoint> {
        var cur = pts
        val n = cur.size
        if (n < 4) return cur
        repeat(passes) {
            val next = ArrayList<PaperPoint>(n)
            for (i in 0 until n) {
                if (!closed && (i == 0 || i == n - 1)) {
                    next += cur[i]
                } else {
                    val p = cur[(i - 1 + n) % n]
                    val c = cur[i]
                    val q = cur[(i + 1) % n]
                    next += PaperPoint(
                        x = (p.x + 2f * c.x + q.x) * 0.25f,
                        y = (p.y + 2f * c.y + q.y) * 0.25f,
                    )
                }
            }
            cur = next
        }
        return cur
    }

    private fun rasterizeTriangles(
        positions: FloatArray,
        indices: IntArray,
        c: Float,
        s: Float,
        toGx: (Float) -> Float,
        toGy: (Float) -> Float,
        mask: BooleanArray,
        splatVertices: Boolean = false,
    ) {
        fun mark(gx: Float, gy: Float) {
            val ix = gx.roundToInt().coerceIn(1, SIL_GRID - 2)
            val iy = gy.roundToInt().coerceIn(1, SIL_GRID - 2)
            mask[iy * SIL_GRID + ix] = true
        }
        var t = 0
        while (t + 2 < indices.size) {
            val i0 = indices[t] * 3
            val i1 = indices[t + 1] * 3
            val i2 = indices[t + 2] * 3
            t += 3
            if (i0 + 2 >= positions.size || i1 + 2 >= positions.size || i2 + 2 >= positions.size) continue
            val x0 = toGx(positions[i0] * c - positions[i0 + 2] * s)
            val y0 = toGy(positions[i0 + 1])
            val x1 = toGx(positions[i1] * c - positions[i1 + 2] * s)
            val y1 = toGy(positions[i1 + 1])
            val x2 = toGx(positions[i2] * c - positions[i2 + 2] * s)
            val y2 = toGy(positions[i2 + 1])

            if (splatVertices) {
                mark(x0, y0); mark(x1, y1); mark(x2, y2)
                mark((x0 + x1 + x2) / 3f, (y0 + y1 + y2) / 3f)
            }

            val minX = floor(minOf(x0, x1, x2)).toInt().coerceIn(1, SIL_GRID - 2)
            val maxX = ceil(maxOf(x0, x1, x2)).toInt().coerceIn(1, SIL_GRID - 2)
            val minY = floor(minOf(y0, y1, y2)).toInt().coerceIn(1, SIL_GRID - 2)
            val maxY = ceil(maxOf(y0, y1, y2)).toInt().coerceIn(1, SIL_GRID - 2)

            val area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
            if (abs(area) < 1e-4f) {
                mark(x0, y0); mark(x1, y1)
                continue
            }
            val invArea = 1f / area
            for (gy in minY..maxY) {
                val py = gy + 0.5f
                val row = gy * SIL_GRID
                for (gx in minX..maxX) {
                    val px = gx + 0.5f
                    val w0 = ((x1 - px) * (y2 - py) - (y1 - py) * (x2 - px)) * invArea
                    val w1 = ((x2 - px) * (y0 - py) - (y2 - py) * (x0 - px)) * invArea
                    val w2 = 1f - w0 - w1
                    if (w0 >= -0.02f && w1 >= -0.02f && w2 >= -0.02f) {
                        mask[row + gx] = true
                    }
                }
            }
        }
    }

    private fun closeMask(src: BooleanArray, radius: Int = 1): BooleanArray {
        var cur = src.copyOf()
        repeat(radius) {
            val dil = BooleanArray(cur.size)
            for (y in 1 until SIL_GRID - 1) {
                val row = y * SIL_GRID
                for (x in 1 until SIL_GRID - 1) {
                    if (cur[row + x] || cur[row + x - 1] || cur[row + x + 1] ||
                        cur[row - SIL_GRID + x] || cur[row + SIL_GRID + x]
                    ) {
                        dil[row + x] = true
                    }
                }
            }
            cur = dil
        }
        repeat((radius - 1).coerceAtLeast(1)) {
            val ero = BooleanArray(cur.size)
            for (y in 1 until SIL_GRID - 1) {
                val row = y * SIL_GRID
                for (x in 1 until SIL_GRID - 1) {
                    if (cur[row + x] && cur[row + x - 1] && cur[row + x + 1] &&
                        cur[row - SIL_GRID + x] && cur[row + SIL_GRID + x]
                    ) {
                        ero[row + x] = true
                    }
                }
            }
            if (ero.any { it }) cur = ero
        }
        return cur
    }

    /** Traces the outer boundary of the largest connected component in [mask] via Moore-Neighbor walk. */
    private fun traceOuterBoundary(mask: BooleanArray): List<PaperPoint> {
        val visited = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        var bestComp: IntArray? = null
        var bestSize = 0
        val compBuf = IntArray(mask.size)
        for (i in mask.indices) {
            if (!mask[i] || visited[i]) continue
            var head = 0; var tail = 0
            visited[i] = true; queue[tail++] = i
            while (head < tail) {
                val cur = queue[head]
                compBuf[head++] = cur
                val cx = cur % SIL_GRID; val cy = cur / SIL_GRID
                if (cx > 0 && mask[cur - 1] && !visited[cur - 1]) { visited[cur - 1] = true; queue[tail++] = cur - 1 }
                if (cx < SIL_GRID - 1 && mask[cur + 1] && !visited[cur + 1]) { visited[cur + 1] = true; queue[tail++] = cur + 1 }
                if (cy > 0 && mask[cur - SIL_GRID] && !visited[cur - SIL_GRID]) { visited[cur - SIL_GRID] = true; queue[tail++] = cur - SIL_GRID }
                if (cy < SIL_GRID - 1 && mask[cur + SIL_GRID] && !visited[cur + SIL_GRID]) { visited[cur + SIL_GRID] = true; queue[tail++] = cur + SIL_GRID }
            }
            if (tail > bestSize) {
                bestSize = tail
                bestComp = compBuf.copyOf(tail)
            }
        }
        val main = bestComp ?: return emptyList()
        val mainMask = BooleanArray(mask.size)
        var startX = -1; var startY = SIL_GRID
        for (idx in main) {
            mainMask[idx] = true
            val x = idx % SIL_GRID; val y = idx / SIL_GRID
            if (y < startY || (y == startY && x < startX)) {
                startY = y; startX = x
            }
        }
        if (startX < 0) return emptyList()
        return mooreWalk(mainMask, startX, startY, enterDir = 6)
    }

    /** Finds the largest enclosed background hole inside [mask] (e.g. bridge arch or gate opening). */
    private fun traceLargestInteriorHole(mask: BooleanArray): List<PaperPoint>? {
        val outside = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        var head = 0
        var tail = 0
        fun enqueue(idx: Int) {
            if (!mask[idx] && !outside[idx]) {
                outside[idx] = true
                queue[tail++] = idx
            }
        }
        for (x in 0 until SIL_GRID) {
            enqueue(x)
            enqueue((SIL_GRID - 1) * SIL_GRID + x)
        }
        for (y in 0 until SIL_GRID) {
            enqueue(y * SIL_GRID)
            enqueue(y * SIL_GRID + SIL_GRID - 1)
        }
        while (head < tail) {
            val cur = queue[head++]
            val cx = cur % SIL_GRID
            val cy = cur / SIL_GRID
            if (cx > 0) enqueue(cur - 1)
            if (cx < SIL_GRID - 1) enqueue(cur + 1)
            if (cy > 0) enqueue(cur - SIL_GRID)
            if (cy < SIL_GRID - 1) enqueue(cur + SIL_GRID)
        }
        val solidCount = mask.count { it }
        if (solidCount < 35) return null
        val holeMask = BooleanArray(mask.size) { !mask[it] && !outside[it] }
        val holeCount = holeMask.count { it }
        if (holeCount < maxOf(18, (solidCount * 0.05f).toInt())) return null

        var sx = -1
        var sy = -1
        find@ for (y in 1 until SIL_GRID - 1) {
            for (x in 1 until SIL_GRID - 1) {
                if (holeMask[y * SIL_GRID + x]) {
                    sx = x; sy = y; break@find
                }
            }
        }
        if (sx < 0) return null
        return mooreWalk(holeMask, sx, sy, enterDir = 6)
    }

    private fun mooreWalk(mask: BooleanArray, startX: Int, startY: Int, enterDir: Int): List<PaperPoint> {
        val dx = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
        val dy = intArrayOf(1, 1, 0, -1, -1, -1, 0, 1)
        val pts = ArrayList<PaperPoint>(96)
        var cx = startX
        var cy = startY
        var backDir = enterDir
        val maxSteps = SIL_GRID * 8
        for (step in 0 until maxSteps) {
            pts += PaperPoint(cx + 0.5f, cy + 0.5f)
            var found = false
            for (k in 1..8) {
                val dir = (backDir + k) and 7
                val nx = cx + dx[dir]
                val ny = cy + dy[dir]
                if (nx in 0 until SIL_GRID && ny in 0 until SIL_GRID && mask[ny * SIL_GRID + nx]) {
                    cx = nx
                    cy = ny
                    backDir = (dir + 4) and 7
                    found = true
                    break
                }
            }
            if (!found || (cx == startX && cy == startY && step > 2)) break
        }
        return pts
    }

    /** Drops the flat bottom baseline of a grounded silhouette so it sits naturally on the horizon. */
    private fun dropBottomFlatEdge(pts: List<PaperPoint>, keepClosed: Boolean, cutoffFrac: Float = 0.07f): List<PaperPoint> {
        if (keepClosed || pts.size < 6) return pts
        val minY = pts.minOf { it.y }
        val maxY = pts.maxOf { it.y }
        val h = (maxY - minY).coerceAtLeast(1e-4f)
        val cutoff = minY + h * cutoffFrac
        val isBottom = BooleanArray(pts.size) { pts[it].y <= cutoff }
        if (isBottom.all { !it } || isBottom.all { it }) return pts

        var bestStart = 0
        var bestLen = 0
        val n = pts.size
        var i = 0
        while (i < n) {
            if (!isBottom[i]) {
                var j = i
                while (j < i + n && !isBottom[j % n]) j++
                val len = j - i
                if (len > bestLen) {
                    bestLen = len
                    bestStart = i
                }
                i = j
            } else {
                i++
            }
        }
        if (bestLen < 3) return pts
        val out = ArrayList<PaperPoint>(bestLen + 2)
        out += pts[(bestStart - 1 + n) % n]
        for (k in 0 until bestLen) out += pts[(bestStart + k) % n]
        out += pts[(bestStart + bestLen) % n]
        return if (out.first().x > out.last().x) out.reversed() else out
    }

    private data class ItemPref(val prefX: Float, val prefY: Float, val w: Float, val h: Float)
    private data class PlacedItem(val lines: List<RawLine>, val centerX: Float, val centerY: Float)

    private fun preferredItemPlacement(
        item: WorldItem,
        index: Int,
        horizon: HorizonCurve,
        personAnchor: PaperPoint?,
        placedItemXs: List<Float>,
        rng: Random,
    ): ItemPref {
        val floating = WorldKit.moves(item.kind) || item.kind == WorldKind.CLOUD
        // Balance landmarks across left & right margins opposite the tiny person so the sheet breathes cleanly.
        val side = when {
            index == 0 && personAnchor != null -> if (personAnchor.x >= 0f) -0.82f else 0.82f
            index == 0 -> if (item.x < -0.5f) -0.80f else if (item.x > 0.5f) 0.80f else -0.80f
            placedItemXs.isNotEmpty() -> if (placedItemXs.last() < 0f) 0.82f else -0.82f
            else -> if (index % 2 == 0) -0.78f else 0.78f
        }
        val prefX = (side * 0.41f + (rng.nextFloat() - 0.5f) * 0.06f).coerceIn(MIN_X + 0.06f, MAX_X - 0.06f)
        val sizeH = when {
            floating -> (0.062f + rng.nextFloat() * 0.022f)
            item.kind.height >= 3.5f -> (0.118f + rng.nextFloat() * 0.028f)
            item.kind.height >= 1.5f -> (0.092f + rng.nextFloat() * 0.026f)
            else -> (0.070f + rng.nextFloat() * 0.022f)
        }
        val sizeW = sizeH * 1.10f
        val prefY = if (floating) {
            (MAX_Y - sizeH * 0.80f - rng.nextFloat() * 0.04f).coerceIn(0.05f, MAX_Y - sizeH * 0.55f)
        } else {
            (horizon.heightAt(prefX) + sizeH * 0.48f).coerceIn(MIN_Y + sizeH * 0.55f, MAX_Y - sizeH * 0.55f)
        }
        return ItemPref(prefX, prefY, sizeW, sizeH)
    }

    private fun placeProjectedItem(
        lines: List<RawLine>,
        prefX: Float,
        prefY: Float,
        targetW: Float,
        targetH: Float,
        horizon: HorizonCurve,
        space: OpenSpaceMap,
        drawnIndex: DrawnGeometry,
        clearance: Float,
        floating: Boolean,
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
        val aspect = (srcW / srcH).coerceIn(0.45f, 2.0f)

        for (shrink in floatArrayOf(1.0f, 0.84f, 0.70f)) {
            val h = targetH * shrink
            val w = (h * aspect).coerceAtMost(targetW * 1.30f * shrink)
            val spot = if (floating) {
                space.findOpenBox(prefX, prefY, w, h, clearance, minCenterY = horizon.baseY + 0.06f)
            } else {
                // Grounded items MUST stay seated directly on the horizon curve — NEVER floating in midair!
                findGroundedSpot(
                    prefX = prefX,
                    w = w,
                    h = h,
                    horizon = horizon,
                    space = space,
                    clearance = clearance,
                    baseLift = -0.002f,
                    allowVerticalFloat = false,
                    avoidXs = placedItemXs,
                )
            } ?: continue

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

    /**
     * Searches along the horizon curve for an open spot where an object's bottom sits directly on [horizon].
     * Never pushes a grounded object into the sky!
     */
    private fun findGroundedSpot(
        prefX: Float,
        w: Float,
        h: Float,
        horizon: HorizonCurve,
        space: OpenSpaceMap,
        clearance: Float,
        baseLift: Float,
        allowVerticalFloat: Boolean,
        avoidXs: List<Float> = emptyList(),
    ): PaperPoint? {
        val halfW = w * 0.5f
        val halfH = h * 0.5f
        var bestScore = Float.POSITIVE_INFINITY
        var bestSpot: PaperPoint? = null

        val yOffsets = if (allowVerticalFloat) floatArrayOf(0f, 0.02f, -0.015f, 0.045f) else floatArrayOf(0f, 0.008f, -0.008f)
        for (c in 0 until SPACE_COLS) {
            val cx = MIN_X + (c + 0.5f) / SPACE_COLS * (MAX_X - MIN_X)
            if (cx - halfW < MIN_X || cx + halfW > MAX_X) continue
            if (avoidXs.any { abs(cx - it) < w * 1.15f + 0.06f }) continue
            val groundY = horizon.heightAt(cx)
            for (dy in yOffsets) {
                val cy = groundY + halfH + baseLift + dy
                if (cy - halfH < MIN_Y || cy + halfH > MAX_Y) continue
                val minClear = space.checkBoxClearance(cx, cy, w, h, clearance) ?: continue
                val score = abs(cx - prefX) + abs(dy) * 3.0f - minClear.coerceAtMost(0.06f) * 0.2f
                if (score < bestScore) {
                    bestScore = score
                    bestSpot = PaperPoint(cx, cy)
                }
            }
        }
        return bestSpot
    }

    // -------------------------------------------------------------------------
    // Stage 4: Movement Trail (prints, line of air, ripples, rolling track)
    // -------------------------------------------------------------------------

    private fun projectVisitPathToOpenPaper(
        log: StoryLog,
        drawnIndex: DrawnGeometry,
        personAnchor: PaperPoint?,
        horizon: HorizonCurve,
        clearance: Float,
        space: OpenSpaceMap,
        rng: Random,
    ): List<PaperPoint> {
        val spots = log.path
        if (spots.size < 2) return emptyList()
        val first = spots.first()
        val end = spots.last()
        var maxR = 0.01f
        for (sp in spots) {
            maxR = maxOf(maxR, hypot(sp.x - first.x, sp.z - first.z))
        }

        val grounded = log.travelMode == TravelMode.GROUND || log.travelMode == TravelMode.ROLL
        val inAir = log.travelMode == TravelMode.AIR

        val rawSideX = when {
            personAnchor != null -> personAnchor.x - drawnIndex.centerX
            abs(end.x - first.x) > 0.15f -> end.x - first.x
            else -> if (rng.nextBoolean()) 1f else -1f
        }
        val sideSign = if (rawSideX >= 0f) 1f else -1f
        val span = (0.16f + (log.pathLength * 0.009f).coerceAtMost(0.11f))

        // Build candidate corridors and pick the one with the longest clean open run (never losing the trail!).
        val candidates = ArrayList<Pair<PaperPoint, PaperPoint>>(4)
        val lowFloorY = FreeInkState.PAPER_MIN_Y + 0.018f
        if (grounded) {
            val leftEdge = MIN_X + 0.03f
            val rightEdge = MAX_X - 0.03f
            // Corridor 1: foreground directly below the drawing if room exists.
            if (drawnIndex.minY - lowFloorY >= clearance + 0.012f) {
                val bandY = (drawnIndex.minY - clearance * 1.12f).coerceIn(lowFloorY + 0.004f, horizon.baseY - 0.010f)
                val x0 = (drawnIndex.centerX - sideSign * span * 0.45f).coerceIn(leftEdge, rightEdge)
                val x1 = (drawnIndex.centerX + sideSign * span * 0.55f).coerceIn(leftEdge, rightEdge)
                candidates += PaperPoint(x0, bandY) to PaperPoint(x1, (bandY + 0.006f).coerceIn(lowFloorY + 0.004f, horizon.baseY - 0.006f))
            }
            // Corridor 2 & 3: clean foreground band below the horizon on preferred side, then opposite side.
            for (s in floatArrayOf(sideSign, -sideSign)) {
                val x0 = if (s > 0f) (drawnIndex.maxX + clearance * 1.12f).coerceIn(leftEdge, rightEdge - 0.06f)
                else (drawnIndex.minX - clearance * 1.12f).coerceIn(leftEdge + 0.06f, rightEdge)
                val x1 = (x0 + s * span).coerceIn(leftEdge, rightEdge)
                val yLow = (horizon.heightAt((x0 + x1) * 0.5f) - 0.044f).coerceIn(lowFloorY + 0.006f, horizon.baseY - 0.014f)
                if (abs(x1 - x0) >= 0.070f) {
                    candidates += PaperPoint(x0, yLow) to PaperPoint(x1, (yLow - 0.005f).coerceIn(lowFloorY + 0.004f, horizon.baseY - 0.010f))
                }
            }
        } else if (inAir) {
            // Try sweeping upward-outward into open sky on both sides, preferring the visit side.
            for (s in floatArrayOf(sideSign, -sideSign)) {
                val start = findHaloEdgePoint(drawnIndex, s * 0.82f, 0.55f, clearance * 1.35f)
                val endX = (start.x + s * span).coerceIn(MIN_X + 0.035f, MAX_X - 0.035f)
                val endY = (start.y + 0.055f).coerceIn(horizon.baseY + 0.07f, MAX_Y - 0.028f)
                if (hypot(endX - start.x, endY - start.y) >= 0.08f) {
                    candidates += start to PaperPoint(endX, endY)
                }
            }
        } else {
            // Water ripples trailing below or beside the swimming being.
            if (drawnIndex.minY - MIN_Y >= clearance + 0.038f) {
                val y = (drawnIndex.minY - clearance * 1.18f).coerceIn(MIN_Y + 0.024f, horizon.baseY + 0.01f)
                val x0 = (drawnIndex.centerX - sideSign * span * 0.45f).coerceIn(MIN_X + 0.03f, MAX_X - 0.03f)
                val x1 = (drawnIndex.centerX + sideSign * span * 0.55f).coerceIn(MIN_X + 0.03f, MAX_X - 0.03f)
                candidates += PaperPoint(x0, y) to PaperPoint(x1, y)
            }
            for (s in floatArrayOf(sideSign, -sideSign)) {
                val start = findHaloEdgePoint(drawnIndex, s * 0.95f, -0.22f, clearance * 1.32f)
                val endX = (start.x + s * span).coerceIn(MIN_X + 0.03f, MAX_X - 0.03f)
                val endY = (start.y - 0.012f).coerceIn(MIN_Y + 0.025f, horizon.baseY + 0.03f)
                if (abs(endX - start.x) >= 0.075f) {
                    candidates += start to PaperPoint(endX, endY)
                }
            }
        }

        val pathDirX = end.x - first.x
        val pathDirZ = end.z - first.z
        val pathChord = hypot(pathDirX, pathDirZ).coerceAtLeast(0.25f)

        var bestTrail: List<PaperPoint> = emptyList()
        var bestScore = -1f
        for ((cIdx, pair) in candidates.withIndex()) {
            val (start, targetEnd) = pair
            val sampleCount = 10
            val raw = ArrayList<PaperPoint>(sampleCount)
            val ex = targetEnd.x - start.x
            val ey = targetEnd.y - start.y
            val baseLen = hypot(ex, ey).coerceAtLeast(0.06f)
            val nx = -ey / baseLen
            val ny = ex / baseLen

            for (i in 0 until sampleCount) {
                val u = i.toFloat() / (sampleCount - 1)
                val idx = ((spots.size - 1) * u).roundToInt().coerceIn(0, spots.lastIndex)
                val sp = spots[idx]
                val rx = sp.x - first.x
                val rz = sp.z - first.z
                val cross = (rx * pathDirZ - rz * pathDirX) / (pathChord * maxR.coerceAtLeast(1f))
                val lateralCap = if (grounded) 0.016f else 0.040f
                val lateral = (cross * lateralCap).coerceIn(-lateralCap, lateralCap) * sin(u * PI.toFloat())
                val liftOffset = when {
                    inAir -> (0.032f * sin(u * PI.toFloat())).coerceIn(0f, 0.045f)
                    StoryShow.DIVED in log.shows -> (-0.024f * sin(u * PI.toFloat())).coerceIn(-0.038f, 0.008f)
                    StoryShow.LEAPT in log.shows && grounded -> (0.018f * abs(sin(u * 2f * PI.toFloat()))).coerceIn(0f, 0.024f)
                    else -> 0f
                }
                var px = (start.x + ex * u + nx * lateral).coerceIn(MIN_X + 0.014f, MAX_X - 0.014f)
                var py = (start.y + ey * u + ny * lateral + liftOffset).coerceIn(lowFloorY, MAX_Y - 0.016f)
                if (grounded) py = py.coerceAtMost(horizon.heightAt(px) - 0.008f).coerceAtLeast(lowFloorY)

                val push = repelFromDrawn(PaperPoint(px, py), drawnIndex, clearance * 1.10f)
                px = push.x.coerceIn(MIN_X + 0.014f, MAX_X - 0.014f)
                py = push.y.coerceIn(lowFloorY, MAX_Y - 0.016f)
                // Grounded trails sit in the lower foreground band below horizon landmarks, so only reject direct person/item collisions above them.
                val blocked = if (grounded && py < horizon.heightAt(px) - 0.018f) false else space.isOccupied(px, py)
                if (drawnIndex.minDistToPoint(PaperPoint(px, py)) >= clearance * 1.02f && !blocked) {
                    raw += PaperPoint(px, py)
                }
            }
            val score = if (raw.size >= 2) polylineLength(raw) - cIdx * 0.025f else -1f
            if (score > bestScore) {
                bestScore = score
                bestTrail = raw
            }
        }
        return bestTrail
    }

    private fun buildTrailLines(
        trail: List<PaperPoint>,
        mode: TravelMode,
        shows: List<StoryShow>,
        hand: HandProfile,
        rng: Random,
    ): List<RawLine> {
        val len = polylineLength(trail)
        if (len < 0.035f) return emptyList()
        val lines = ArrayList<RawLine>(6)
        when (mode) {
            TravelMode.AIR -> {
                // One flowing wind arc + one staggered, tapering wisp (NEVER a parallel double-walled pipe!).
                val smoothTrail = smoothBoundary(trail, closed = false, passes = 2)
                lines += RawLine(smoothTrail, closed = false)
                if (smoothTrail.size >= 5) {
                    val wisp = ArrayList<PaperPoint>()
                    val startI = (smoothTrail.size * 0.35f).toInt().coerceIn(1, smoothTrail.size - 3)
                    val endI = smoothTrail.lastIndex
                    val sign = if (rng.nextBoolean()) 1f else -1f
                    for (i in startI..endI) {
                        val u = (i - startI).toFloat() / (endI - startI).coerceAtLeast(1)
                        val t = tangentAt(smoothTrail, i)
                        // Diverges gently like wind fanning out rather than staying parallel.
                        val off = sign * (0.012f + 0.018f * u)
                        wisp += PaperPoint(
                            x = (smoothTrail[i].x - t.y * off + t.x * 0.014f).coerceIn(MIN_X, MAX_X),
                            y = (smoothTrail[i].y + t.x * off + t.y * 0.014f).coerceIn(MIN_Y, MAX_Y),
                        )
                    }
                    if (wisp.size >= 2) lines += RawLine(wisp, closed = false)
                }
                if (StoryShow.COILED in shows || StoryShow.SPREAD in shows) {
                    val tip = smoothTrail.last()
                    val t = tangentAt(smoothTrail, smoothTrail.lastIndex)
                    val curlPts = List(6) { k ->
                        val a = k * 0.72f
                        val r = 0.015f * (1f - k * 0.11f)
                        PaperPoint(
                            x = (tip.x - t.x * 0.010f + cos(a) * r).coerceIn(MIN_X, MAX_X),
                            y = (tip.y - t.y * 0.010f + sin(a) * r).coerceIn(MIN_Y, MAX_Y),
                        )
                    }
                    lines += RawLine(curlPts, closed = false)
                }
            }
            TravelMode.WATER -> {
                // 3-4 graceful staggered water ripple curves along the swim/dive path.
                val count = (len / 0.048f).roundToInt().coerceIn(3, 4)
                val uniform = resampleUniform(trail, (len / count).coerceAtLeast(0.025f))
                for (i in 0 until minOf(count, uniform.size)) {
                    val p = uniform[i]
                    val t = tangentAt(uniform, i)
                    val nx = -t.y
                    val ny = t.x
                    val halfSpan = 0.017f + 0.005f * (i % 2)
                    val bow = 0.007f
                    val arc = listOf(
                        PaperPoint((p.x + nx * halfSpan - t.x * bow).coerceIn(MIN_X, MAX_X), (p.y + ny * halfSpan - t.y * bow).coerceIn(MIN_Y, MAX_Y)),
                        PaperPoint((p.x + t.x * bow * 0.5f).coerceIn(MIN_X, MAX_X), (p.y + t.y * bow * 0.5f).coerceIn(MIN_Y, MAX_Y)),
                        PaperPoint((p.x - nx * halfSpan - t.x * bow).coerceIn(MIN_X, MAX_X), (p.y - ny * halfSpan - t.y * bow).coerceIn(MIN_Y, MAX_Y)),
                    )
                    lines += RawLine(arc, closed = false)
                }
            }
            TravelMode.ROLL -> {
                // One continuous rolling ground track + one shorter staggered companion rut.
                val smoothTrail = smoothBoundary(trail, closed = false, passes = 1)
                lines += RawLine(smoothTrail, closed = false)
                if (smoothTrail.size >= 4) {
                    val i0 = (smoothTrail.size * 0.22f).toInt().coerceIn(1, smoothTrail.size - 2)
                    val i1 = (smoothTrail.size * 0.78f).toInt().coerceIn(i0 + 1, smoothTrail.lastIndex)
                    val off = 0.011f
                    val rut = (i0..i1).map { i ->
                        val p = smoothTrail[i]
                        val t = tangentAt(smoothTrail, i)
                        PaperPoint((p.x - t.y * off).coerceIn(MIN_X, MAX_X), (p.y + t.x * off).coerceIn(MIN_Y, MAX_Y))
                    }
                    if (rut.size >= 2) lines += RawLine(rut, closed = false)
                }
            }
            TravelMode.GROUND -> {
                // 4-5 crisp staggered prints/tracks along the path; leaping arc if it leapt.
                val count = (len / 0.038f).roundToInt().coerceIn(4, 5)
                val uniform = resampleUniform(trail, (len / count).coerceAtLeast(0.022f))
                val printLen = (0.012f + hand.estimatedInkHalfWidth * 0.7f).coerceIn(0.012f, 0.019f)
                val stagger = 0.008f
                for (i in 0 until minOf(count, uniform.size)) {
                    if (StoryShow.LEAPT in shows && i == count / 2) continue
                    val p = uniform[i]
                    val t = tangentAt(uniform, i)
                    val side = if (i % 2 == 0) 1f else -1f
                    val cx = p.x - t.y * stagger * side
                    val cy = p.y + t.x * stagger * side
                    val p0 = PaperPoint((cx - t.x * printLen * 0.5f).coerceIn(MIN_X, MAX_X), (cy - t.y * printLen * 0.5f).coerceIn(MIN_Y, MAX_Y))
                    val p1 = PaperPoint((cx + t.x * printLen * 0.5f).coerceIn(MIN_X, MAX_X), (cy + t.y * printLen * 0.5f).coerceIn(MIN_Y, MAX_Y))
                    lines += RawLine(listOf(p0, p1), closed = false)
                }
                if (StoryShow.LEAPT in shows && uniform.size >= 4) {
                    val a = uniform[(uniform.size / 2 - 1).coerceAtLeast(0)]
                    val b = uniform[(uniform.size / 2 + 1).coerceAtMost(uniform.lastIndex)]
                    val mid = PaperPoint(
                        x = ((a.x + b.x) * 0.5f).coerceIn(MIN_X, MAX_X),
                        y = ((a.y + b.y) * 0.5f + 0.024f).coerceIn(MIN_Y, MAX_Y),
                    )
                    lines += RawLine(listOf(a, mid, b), closed = false)
                }
            }
        }
        return lines
    }

    // -------------------------------------------------------------------------
    // Stage 5: Tiny Plain Person Figure & Touch Mark
    // -------------------------------------------------------------------------

    private fun buildTinyPerson(
        centerX: Float,
        baseY: Float,
        height: Float,
        facingSign: Float,
        reaching: Boolean,
        dzHint: Float,
    ): List<RawLine> {
        val headR = height * 0.145f
        val headY = baseY + height - headR
        val neckY = headY - headR * 1.15f
        val hipY = baseY + height * 0.40f
        val footSpread = height * 0.17f
        val lean = if (reaching) facingSign * height * 0.05f else 0f

        val headPts = List(9) { i ->
            val a = i * (2f * PI.toFloat() / 8f) + 0.35f
            PaperPoint(
                x = (centerX + lean + cos(a) * headR).coerceIn(MIN_X, MAX_X),
                y = (headY + sin(a) * headR * 1.05f).coerceIn(MIN_Y, MAX_Y),
            )
        }

        val bodyPts = listOf(
            PaperPoint((centerX - footSpread).coerceIn(MIN_X, MAX_X), baseY.coerceIn(MIN_Y, MAX_Y)),
            PaperPoint((centerX + lean * 0.4f).coerceIn(MIN_X, MAX_X), hipY.coerceIn(MIN_Y, MAX_Y)),
            PaperPoint((centerX + lean * 0.8f).coerceIn(MIN_X, MAX_X), neckY.coerceIn(MIN_Y, MAX_Y)),
            PaperPoint((centerX + lean * 0.4f + facingSign * 0.002f).coerceIn(MIN_X, MAX_X), hipY.coerceIn(MIN_Y, MAX_Y)),
            PaperPoint((centerX + footSpread).coerceIn(MIN_X, MAX_X), baseY.coerceIn(MIN_Y, MAX_Y)),
        )

        val out = ArrayList<RawLine>(3)
        out += RawLine(headPts, closed = true)
        out += RawLine(bodyPts, closed = false)

        val shoulderY = neckY - height * 0.06f
        val armReach = if (reaching) height * 0.32f else height * 0.20f
        val armLift = if (reaching) height * 0.05f else -height * 0.07f
        val backArm = if (dzHint < 0f) -facingSign * height * 0.12f else -facingSign * height * 0.16f
        val armPts = listOf(
            PaperPoint((centerX + lean * 0.6f + backArm).coerceIn(MIN_X, MAX_X), (shoulderY - height * 0.08f).coerceIn(MIN_Y, MAX_Y)),
            PaperPoint((centerX + lean * 0.8f).coerceIn(MIN_X, MAX_X), shoulderY.coerceIn(MIN_Y, MAX_Y)),
            PaperPoint((centerX + lean * 0.8f + facingSign * armReach).coerceIn(MIN_X, MAX_X), (shoulderY + armLift).coerceIn(MIN_Y, MAX_Y)),
        )
        out += RawLine(armPts, closed = false)
        return out
    }

    private fun pickDistinctTouches(touches: List<StoryTouch>, maxCount: Int): List<StoryTouch> {
        if (touches.size <= 1) return touches
        val picked = ArrayList<StoryTouch>(maxCount)
        picked += touches.first()
        if (maxCount <= 1) return picked
        val a0 = atan2(touches.first().personZ - touches.first().atZ, touches.first().personX - touches.first().atX)
        var bestIdx = -1
        var bestDiff = 0.50f // Only draw a 2nd mark if touched from a genuinely different angle (> ~60 deg).
        for (i in 1 until touches.size) {
            val ai = atan2(touches[i].personZ - touches[i].atZ, touches[i].personX - touches[i].atX)
            val diff = abs(sin((ai - a0) * 0.5f))
            if (diff > bestDiff) {
                bestDiff = diff
                bestIdx = i
            }
        }
        if (bestIdx > 0) picked += touches[bestIdx]
        return picked
    }

    private fun buildTouchMark(
        touch: StoryTouch,
        touchIndex: Int,
        drawnIndex: DrawnGeometry,
        personAnchor: PaperPoint?,
        space: OpenSpaceMap,
        clearance: Float,
        rng: Random,
    ): List<RawLine> {
        val baseDirX = personAnchor?.let { it.x - drawnIndex.centerX }
            ?: (touch.personX - touch.atX).let { if (abs(it) > 0.05f) it else 1f }
        val flip = if (touchIndex == 0) 1f else -0.8f
        val baseAng = atan2(0.45f, baseDirX * flip)

        // Probe a small fan of directions near the touched side to find clean open paper right outside the drawing.
        var anchor: PaperPoint? = null
        var chosenAng = baseAng
        for (delta in floatArrayOf(0f, 0.35f, -0.35f, 0.70f, -0.70f)) {
            val ang = baseAng + delta
            val ux = cos(ang)
            val uy = sin(ang)
            val cand = findHaloEdgePoint(drawnIndex, ux, uy, clearance * 1.32f)
            if (!space.isOccupied(cand.x, cand.y)) {
                anchor = cand
                chosenAng = ang
                break
            }
        }
        val spot = anchor ?: findHaloEdgePoint(drawnIndex, cos(baseAng), sin(baseAng), clearance * 1.32f)
        val ux = cos(chosenAng)
        val uy = sin(chosenAng)
        val lively = isLivelyAnswer(touch.answerAction, touch.answerWord)
        val lines = ArrayList<RawLine>(3)

        if (lively) {
            val angles = floatArrayOf(chosenAng - 0.52f, chosenAng, chosenAng + 0.52f)
            val tickLen = 0.018f + rng.nextFloat() * 0.005f
            for (ang in angles) {
                val p0 = PaperPoint(
                    x = (spot.x + cos(ang) * 0.004f).coerceIn(MIN_X, MAX_X),
                    y = (spot.y + sin(ang) * 0.004f).coerceIn(MIN_Y, MAX_Y),
                )
                val p1 = PaperPoint(
                    x = (spot.x + cos(ang) * (0.004f + tickLen)).coerceIn(MIN_X, MAX_X),
                    y = (spot.y + sin(ang) * (0.004f + tickLen)).coerceIn(MIN_Y, MAX_Y),
                )
                lines += RawLine(listOf(p0, p1), closed = false)
            }
        } else {
            for (ring in 0..1) {
                val r = 0.013f + ring * 0.011f
                val cx = spot.x + ux * (ring * 0.004f)
                val cy = spot.y + uy * (ring * 0.004f)
                val arc = List(5) { k ->
                    val ang = chosenAng + (k - 2) * 0.36f
                    PaperPoint(
                        x = (cx + cos(ang) * r).coerceIn(MIN_X, MAX_X),
                        y = (cy + sin(ang) * r).coerceIn(MIN_Y, MAX_Y),
                    )
                }
                lines += RawLine(arc, closed = false)
            }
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
    ): InkStroke {
        if (raw.size <= 1) {
            return InkStroke(
                id = id,
                points = raw,
                speeds = List(raw.size) { (hand.meanSpeed + speedOffset).coerceIn(0.05f, 0.94f) },
                pressures = List(raw.size) { hand.meanPressure.coerceIn(0.20f, 0.96f) },
            )
        }

        // 1. Simplify gently to match the drawing's coarseness and angularity without flattening graceful curves on smooth hands.
        val simpEps = if (hand.angularity > 0.44f) {
            (hand.coarseness * (0.48f + 0.45f * hand.angularity)).coerceIn(0.004f, 0.016f)
        } else {
            (hand.coarseness * 0.24f).coerceIn(0.0022f, 0.0065f)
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

        // 3. Resample: crisp corner anchors for angular hands; fine tremor sampling for shaky hands.
        val isAngular = hand.angularity > 0.44f
        val isShaky = hand.wobbleAmp > 0.0012f && !isAngular
        val resampled = when {
            isAngular -> resampleAngular(base, hand.sampleStep)
            isShaky -> resampleUniform(base, minOf(0.0055f, hand.wobbleWave * 0.28f).coerceIn(0.0045f, 0.0065f))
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

    private fun buildFallbackWorldEchoes(
        needed: Int,
        world: WorldLayout,
        horizon: HorizonCurve,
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
            val w = 0.085f + rng.nextFloat() * 0.065f
            val h = 0.028f + rng.nextFloat() * 0.024f
            val prefX = (if (a % 2 == 0) -0.35f else 0.35f) + (rng.nextFloat() - 0.5f) * 0.14f
            val prefY = if (world.ground == Ground.CLOUD || world.setting == Setting.AIR) {
                (0.12f - (a % 3) * 0.05f).coerceIn(MIN_Y + 0.04f, MAX_Y - 0.04f)
            } else {
                (horizon.heightAt(prefX) + 0.032f + (a % 2) * 0.038f).coerceIn(MIN_Y + 0.03f, MAX_Y - 0.04f)
            }
            val spot = space.findOpenBox(prefX, prefY, w, h, clearance) ?: continue
            val pts = when {
                world.ground == Ground.CLOUD || world.setting == Setting.AIR -> listOf(
                    PaperPoint(spot.x - w * 0.48f, spot.y - h * 0.10f),
                    PaperPoint(spot.x - w * 0.15f, spot.y + h * 0.38f),
                    PaperPoint(spot.x + w * 0.18f, spot.y + h * 0.22f),
                    PaperPoint(spot.x + w * 0.48f, spot.y - h * 0.12f),
                )
                world.ridge == Ridge.PEAKS || world.ridge == Ridge.KARST -> listOf(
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
            val styled = stylizePolyline(pts, hand, rng, closed = false, allowMidGap = false, speedOffset = 0f, id = nextId())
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

    private fun clipPolylineOutsideDrawn(
        pts: List<PaperPoint>,
        drawn: DrawnGeometry,
        margin: Float,
    ): List<List<PaperPoint>> {
        if (pts.isEmpty()) return emptyList()
        if (pts.size == 1) return if (drawn.minDistToPoint(pts[0]) >= margin) listOf(pts) else emptyList()
        val dense = resampleUniform(pts, 0.008f)
        val out = ArrayList<List<PaperPoint>>()
        var cur = ArrayList<PaperPoint>()
        for (i in dense.indices) {
            val p = dense[i]
            val okPoint = drawn.minDistToPoint(p) >= margin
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
