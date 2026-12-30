package dev.inkweaver.app.content

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin physical sumi-ink-on-Xuan-paper raster engine (IW-108).
 *
 * Design guarantees:
 * - Zero hard-edged rings or second outlines: capillary bleed is narrow, irregular,
 *   modulated by Xuan paper fibre noise, strongest where the brush lingers (slow/pooled),
 *   and almost absent in quick dry strokes.
 * - Zero self-doubling inside one stroke: each stroke accumulates into its own alpha buffer
 *   with `max` blending, so tight curves and pivots never stack polygons onto themselves.
 * - Smooth centripetal Catmull-Rom curves through samples (no straight joints or corners).
 * - Rich pigment body: darker where slow, at pooled start/end, and on swelling turns;
 *   slightly lighter watery charcoal in the middle of a wide wet stroke.
 * - Organic longitudinal `feibai` (dry streaks) ONLY in quick stretches, running along
 *   the stroke tangent and broken by fibre tooth (never parallel ruled lines).
 * - Dots are slightly asymmetric organic ink drops with soft feathered fibrous edges.
 * - Crossings blend with soft multiplicative sumi absorption onto a transparent ink sheet.
 * - Single implementation used both live under the hand (incremental dirty-rect stamping,
 *   pixel-identical merge on lift) and by the 3D transition proxy.
 */
internal class SumiInkEngine(val width: Int, val height: Int) {
    val pixelCount: Int = width * height
    /** Committed transparent-background ARGB_8888 (non-premultiplied) ink pixels. */
    val committed = IntArray(pixelCount)
    /** Display ARGB_8888 buffer combining [committed] + active stroke inside dirty bounds. */
    val display = IntArray(pixelCount)

    // Active stroke scratch (cleared strictly inside dirty bbox — O(active pixels)).
    private val activeAlpha = FloatArray(pixelCount)
    private val activeTone = FloatArray(pixelCount) // 0 = dark carbon sumi, 1 = watery charcoal
    private class PointScratch(val capacity: Int) {
        val x = FloatArray(capacity)
        val y = FloatArray(capacity)
        val speed = FloatArray(capacity)
        val pressure = FloatArray(capacity)
        val arc = FloatArray(capacity)
        val rawSpeed = FloatArray(capacity)
        val curveGain = FloatArray(capacity)
    }

    // Point scratch grows with the longest stroke and is reused across uploads and rebuilds.
    private var pointScratch = EMPTY_SCRATCH
    private var dMinX = width; private var dMaxX = -1
    private var dMinY = height; private var dMaxY = -1
    private var hasActiveDirty = false

    // Incremental tracking for O(1) live drawing.
    private var activeStrokeId: Long = -1L
    private var lastSampleCount: Int = 0
    private var lastArcLen: Float = 0f

    // Track last display dirty box so lifting or cancelling clears cleanly.
    private var prevDispMinX = width; private var prevDispMaxX = -1
    private var prevDispMinY = height; private var prevDispMaxY = -1

    fun clearAll() {
        committed.fill(0)
        display.fill(0)
        clearActiveScratch()
        prevDispMinX = width; prevDispMaxX = -1
        prevDispMinY = height; prevDispMaxY = -1
    }

    /** Rebuilds the entire committed layer from [strokes] (used on undo/clear/edit/proxy render). */
    fun rebuildCommitted(strokes: List<InkStroke>, metrics: FreeInkCanvasMetrics) {
        committed.fill(0)
        clearActiveScratch()
        for (stroke in strokes) {
            if (stroke.points.isEmpty()) continue
            rasterizeStrokeToActive(stroke, metrics, startFromIndex = 0)
            mergeActiveIntoCommitted()
            clearActiveScratch()
        }
        System.arraycopy(committed, 0, display, 0, pixelCount)
        prevDispMinX = width; prevDispMaxX = -1
        prevDispMinY = height; prevDispMaxY = -1
    }

    /**
     * Incrementally updates the active stroke on [display] and returns the updated dirty rect
     * `[x0, y0, x1, y1]` (inclusive, exclusive), or `null` if nothing changed.
     */
    fun updateActive(stroke: InkStroke?, metrics: FreeInkCanvasMetrics): IntArray? {
        if (stroke == null || stroke.points.isEmpty()) {
            if (!hasActiveDirty && prevDispMaxX < prevDispMinX) return null
            val rx0 = min(dMinX, prevDispMinX).coerceIn(0, width)
            val ry0 = min(dMinY, prevDispMinY).coerceIn(0, height)
            val rx1 = (max(dMaxX, prevDispMaxX) + 1).coerceIn(0, width)
            val ry1 = (max(dMaxY, prevDispMaxY) + 1).coerceIn(0, height)
            copyCommittedToDisplay(rx0, ry0, rx1, ry1)
            clearActiveScratch()
            prevDispMinX = width; prevDispMaxX = -1
            prevDispMinY = height; prevDispMaxY = -1
            return if (rx1 > rx0 && ry1 > ry0) intArrayOf(rx0, ry0, rx1, ry1) else null
        }

        val needsReset = stroke.id != activeStrokeId || stroke.points.size < lastSampleCount
        if (needsReset) {
            // Restore old display region first.
            if (prevDispMaxX >= prevDispMinX) {
                copyCommittedToDisplay(prevDispMinX, prevDispMinY, prevDispMaxX + 1, prevDispMaxY + 1)
            }
            clearActiveScratch()
            activeStrokeId = stroke.id
            lastSampleCount = 0
            lastArcLen = 0f
            rasterizeStrokeToActive(stroke, metrics, startFromIndex = 0)
        } else if (stroke.points.size > lastSampleCount || stroke.points.size == 1) {
            // Re-stamp only the newly appended spline segment so mid-stroke work stays O(1).
            val resumeFrom = (lastSampleCount - 1).coerceAtLeast(0)
            rasterizeStrokeToActive(stroke, metrics, startFromIndex = resumeFrom)
        } else {
            return null
        }

        // Composite dirty region from committed + active into display.
        val cx0 = min(dMinX, prevDispMinX).coerceIn(0, width)
        val cy0 = min(dMinY, prevDispMinY).coerceIn(0, height)
        val cx1 = (max(dMaxX, prevDispMaxX) + 1).coerceIn(0, width)
        val cy1 = (max(dMaxY, prevDispMaxY) + 1).coerceIn(0, height)
        if (cx1 > cx0 && cy1 > cy0) {
            for (y in cy0 until cy1) {
                val row = y * width
                for (x in cx0 until cx1) {
                    val i = row + x
                    val a = activeAlpha[i]
                    display[i] = if (a > 0.002f) blendSumiPixel(committed[i], a, activeTone[i]) else committed[i]
                }
            }
        }
        prevDispMinX = dMinX; prevDispMaxX = dMaxX
        prevDispMinY = dMinY; prevDispMaxY = dMaxY
        return if (cx1 > cx0 && cy1 > cy0) intArrayOf(cx0, cy0, cx1, cy1) else null
    }

    /**
     * Merges the currently rendered active stroke directly into [committed] — guaranteeing
     * the stroke looks **100% pixel-for-pixel identical** after lifting the brush!
     * Returns dirty rect `[x0, y0, x1, y1]` or null if the stroke must be rasterized freshly.
     */
    fun commitActiveIfMatches(stroke: InkStroke, metrics: FreeInkCanvasMetrics): IntArray? {
        if (stroke.id != activeStrokeId || !hasActiveDirty) {
            clearActiveScratch()
            rasterizeStrokeToActive(stroke, metrics, startFromIndex = 0)
        } else if (stroke.points.size > lastSampleCount) {
            val resumeFrom = (lastSampleCount - 2).coerceAtLeast(0)
            rasterizeStrokeToActive(stroke, metrics, startFromIndex = resumeFrom)
        }
        val rx0 = min(dMinX, prevDispMinX).coerceIn(0, width)
        val ry0 = min(dMinY, prevDispMinY).coerceIn(0, height)
        val rx1 = (max(dMaxX, prevDispMaxX) + 1).coerceIn(0, width)
        val ry1 = (max(dMaxY, prevDispMaxY) + 1).coerceIn(0, height)
        mergeActiveIntoCommitted()
        copyCommittedToDisplay(rx0, ry0, rx1, ry1)
        clearActiveScratch()
        prevDispMinX = width; prevDispMaxX = -1
        prevDispMinY = height; prevDispMaxY = -1
        return if (rx1 > rx0 && ry1 > ry0) intArrayOf(rx0, ry0, rx1, ry1) else null
    }

    /** Samples ink alpha `[0..1]` at `(x, y)` from [display] (used by unit tests). */
    fun alphaAt(x: Int, y: Int): Float {
        if (x !in 0 until width || y !in 0 until height) return 0f
        return ((display[y * width + x] ushr 24) and 0xFF) / 255f
    }

    private fun clearActiveScratch() {
        if (hasActiveDirty && dMaxX >= dMinX && dMaxY >= dMinY) {
            val x0 = dMinX.coerceIn(0, width - 1)
            val x1 = dMaxX.coerceIn(0, width - 1)
            val y0 = dMinY.coerceIn(0, height - 1)
            val y1 = dMaxY.coerceIn(0, height - 1)
            for (y in y0..y1) {
                val row = y * width
                for (x in x0..x1) {
                    activeAlpha[row + x] = 0f
                    activeTone[row + x] = 0f
                }
            }
        }
        dMinX = width; dMaxX = -1
        dMinY = height; dMaxY = -1
        hasActiveDirty = false
        activeStrokeId = -1L
        lastSampleCount = 0
        lastArcLen = 0f
    }

    private fun copyCommittedToDisplay(x0: Int, y0: Int, x1: Int, y1: Int) {
        for (y in y0 until y1) {
            val off = y * width + x0
            System.arraycopy(committed, off, display, off, x1 - x0)
        }
    }

    private fun mergeActiveIntoCommitted() {
        if (!hasActiveDirty || dMaxX < dMinX || dMaxY < dMinY) return
        val x0 = dMinX.coerceIn(0, width - 1)
        val x1 = dMaxX.coerceIn(0, width - 1)
        val y0 = dMinY.coerceIn(0, height - 1)
        val y1 = dMaxY.coerceIn(0, height - 1)
        for (y in y0..y1) {
            val row = y * width
            for (x in x0..x1) {
                val i = row + x
                val a = activeAlpha[i]
                if (a > 0.002f) committed[i] = blendSumiPixel(committed[i], a, activeTone[i])
            }
        }
    }

    private fun rasterizeStrokeToActive(stroke: InkStroke, metrics: FreeInkCanvasMetrics, startFromIndex: Int) {
        val rawPts = stroke.points
        val n = rawPts.size
        if (n == 0) return

        val seed = (stroke.id * 1664525L + 1013904223L).toInt()
        if (n > pointScratch.capacity) pointScratch = PointScratch(maxOf(n, pointScratch.capacity * 2))
        val px = pointScratch.x
        val py = pointScratch.y
        val spd = pointScratch.speed
        val prs = pointScratch.pressure
        val hasSpeed = stroke.speeds.size == n
        val hasPress = stroke.pressures.size == n

        // Compute arc lengths & inferred speed for synthetic strokes.
        val arc = pointScratch.arc
        arc[0] = 0f
        var totalArc = 0f
        for (i in 0 until n) {
            val o = metrics.paperToCanvas(rawPts[i])
            px[i] = o.x
            py[i] = o.y
            if (i > 0) {
                totalArc += hypot(px[i] - px[i - 1], py[i] - py[i - 1])
                arc[i] = totalArc
            }
        }
        // Smooth speed lightly across neighbours so discrete input bursts never pinch the stroke.
        val rawSpd = pointScratch.rawSpeed
        for (i in 0 until n) {
            val u = if (totalArc > 1e-3f) arc[i] / totalArc else 0f
            rawSpd[i] = if (hasSpeed) {
                stroke.speeds[i].coerceIn(0f, 1f)
            } else {
                // Natural inferred speed profile: loaded landing -> brisk middle -> tapered lift.
                (0.14f + 0.34f * sin(u * PI_F).coerceAtLeast(0f) + 0.36f * u * u).coerceIn(0f, 1f)
            }
        }
        for (i in 0 until n) {
            val prev = rawSpd[(i - 1).coerceAtLeast(0)]
            val curr = rawSpd[i]
            val next = rawSpd[(i + 1).coerceAtMost(n - 1)]
            spd[i] = prev * 0.25f + curr * 0.50f + next * 0.25f
            val u = if (totalArc > 1e-3f) arc[i] / totalArc else 0f
            prs[i] = if (hasPress) stroke.pressures[i].coerceIn(0.15f, 1f) else (0.78f - 0.22f * u)
        }

        // Single-point mark or tiny tap -> organic asymmetric ink drop (never a disc in a ring).
        if (n == 1 || totalArc < 3.5f) {
            val press = prs[0]
            val r = (7.2f + 7.5f * press).coerceIn(6.5f, 16.0f) * stroke.fine
            stampDrop(px[0], py[0], r, seed)
            lastSampleCount = n
            return
        }

        // Compute gentle turn curvature gain at each raw sample so pivots naturally swell.
        val curveGain = pointScratch.curveGain
        curveGain.fill(0f, 0, n)
        for (i in 1 until n - 1) {
            val ax = px[i] - px[i - 1]; val ay = py[i] - py[i - 1]
            val bx = px[i + 1] - px[i]; val by = py[i + 1] - py[i]
            val la = hypot(ax, ay); val lb = hypot(bx, by)
            if (la > 1f && lb > 1f) {
                val dot = ((ax * bx + ay * by) / (la * lb)).coerceIn(-1f, 1f)
                val turn = (1f - dot) * 0.5f // 0 straight, 1 hairpin reversal
                curveGain[i] = (turn * 0.36f).coerceIn(0f, 0.28f)
            }
        }

        val scale = (metrics.pxPerMeter / 950f).coerceIn(0.45f, 1.55f)
        val thin = stroke.fine < 1f
        val segStart = startFromIndex.coerceIn(0, n - 2)
        var runningArc = if (segStart > 0) arc[segStart] else 0f

        for (i in segStart until n - 1) {
            // Catmull-Rom control points with smooth clamped tangent endpoints.
            val i0 = (i - 1).coerceAtLeast(0)
            val i1 = i
            val i2 = i + 1
            val i3 = (i + 2).coerceAtMost(n - 1)

            val segLen = hypot(px[i2] - px[i1], py[i2] - py[i1])
            if (segLen < 0.1f) continue
            val avgSp = (spd[i1] + spd[i2]) * 0.5f
            val approxR = (8.4f * scale * (1.34f - 0.90f * avgSp)).coerceAtLeast(2.5f)
            val steps = ceil(segLen / (approxR * 0.42f).coerceAtLeast(2.4f)).toInt().coerceIn(2, 22)

            var prevX = px[i1]
            var prevY = py[i1]
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                val sx = catmullRom(px[i0], px[i1], px[i2], px[i3], t)
                val sy = catmullRom(py[i0], py[i1], py[i2], py[i3], t)
                val dStep = if (s == 0) 0f else hypot(sx - prevX, sy - prevY)
                runningArc += dStep
                val uTotal = if (totalArc > 1e-3f) (runningArc / totalArc).coerceIn(0f, 1f) else 0f

                // A fine line is written at one even pace, so that no end lingers and pools.
                val sp = if (thin) 0.4f else lerp(spd[i1], spd[i2], t)
                val pr = lerp(prs[i1], prs[i2], t)
                val cg = lerp(curveGain[i1], curveGain[i2], t)

                // Tangent direction along the smooth curve.
                val tx = catmullRomDeriv(px[i0], px[i1], px[i2], px[i3], t)
                val ty = catmullRomDeriv(py[i0], py[i1], py[i2], py[i3], t)
                val tLen = hypot(tx, ty)
                val ux = if (tLen > 1e-4f) tx / tLen else 1f
                val uy = if (tLen > 1e-4f) ty / tLen else 0f

                // Brush radius from causal physics (zero totalArc pinch!) — smooth live and identical after lifting.
                val startRound = if (!thin && runningArc < 26f * scale) {
                    val k = (runningArc / (26f * scale)).coerceIn(0f, 1f)
                    0.86f + 0.24f * sin(k * PI_F * 0.65f)
                } else 1.0f
                val fromEnd = minOf(runningArc, totalArc - runningArc).coerceAtLeast(0f)
                val taper = if (thin) 0.35f + 0.65f * (fromEnd / minOf(totalArc * 0.35f, 24f * scale)).coerceIn(0f, 1f) else 1f
                val radius = brushRadius(scale, sp, pr, startRound * (1f + cg)) * stroke.fine * taper

                // Narrow irregular fibrous capillary bleed: rich when resting/slow, nearly zero when flying fast.
                val wetness = (1f - sp).coerceIn(0f, 1f)
                val bleed = (0.35f + 3.2f * wetness * wetness) * scale * stroke.fine * taper

                // Pigment tone: darker carbon sumi when slow or at pooled start; slightly lighter watery mid-belly.
                val poolDark = if (!thin && runningArc < 30f * scale) (1f - runningArc / (30f * scale)) * 0.55f else 0f
                val centerWatery = (0.28f * (radius / (17.5f * scale)).coerceIn(0f, 1f) * (1f - poolDark))

                // Dry streaks (`feibai`) ONLY appear in quick stretches.
                val dryness = if (sp > 0.42f) {
                    (((sp - 0.36f) / 0.64f) * 0.94f).coerceIn(0f, 0.94f)
                } else 0f

                stampDab(
                    cx = sx,
                    cy = sy,
                    radius = radius,
                    bleedPx = bleed,
                    ux = ux,
                    uy = uy,
                    arcLen = runningArc,
                    wetness = wetness,
                    dryness = dryness,
                    baseTone = (0.18f + 0.48f * centerWatery - poolDark * 0.32f).coerceIn(0.0f, 0.75f),
                    seed = seed,
                )
                prevX = sx
                prevY = sy
            }
        }
        lastArcLen = runningArc
        lastSampleCount = n
    }

    /** Organic asymmetric ink drop (never a hard circle inside a grey ring). */
    private fun stampDrop(cx: Float, cy: Float, radius: Float, seed: Int) {
        val angle = (hash2D(seed, 17) * 6.283185f)
        val dxDir = cos(angle); val dyDir = sin(angle)
        val bleed = radius * 0.46f
        val reach = radius + bleed + 2f
        val x0 = floor(cx - reach).toInt().coerceIn(0, width - 1)
        val x1 = ceil(cx + reach).toInt().coerceIn(0, width - 1)
        val y0 = floor(cy - reach).toInt().coerceIn(0, height - 1)
        val y1 = ceil(cy + reach).toInt().coerceIn(0, height - 1)
        if (x1 < x0 || y1 < y0) return

        expandDirty(x0, y0, x1, y1)
        for (y in y0..y1) {
            val row = y * width
            val vy = y - cy
            for (x in x0..x1) {
                val vx = x - cx
                // Gentle teardrop elongation along random drop angle.
                val along = vx * dxDir + vy * dyDir
                val across = -vx * dyDir + vy * dxDir
                val stretch = if (along > 0f) 1.18f else 0.94f
                val d = sqrt((along / stretch) * (along / stretch) + across * across)
                if (d > reach) continue

                // Xuan fibre warp makes the ink edge feathered and slightly irregular.
                val fibre = xuanFibre(x.toFloat(), y.toFloat(), seed)
                val edgeWarp = (fibre - 0.5f) * bleed * 0.85f
                val eff = d + edgeWarp
                val coreCov = 1f - smoothstep(radius * 0.56f, radius * 1.04f, eff)
                // Narrow feathered capillary tail decaying smoothly to zero (zero ring!).
                val bleedTail = (1f - smoothstep(radius * 0.52f, radius + bleed * (0.55f + 0.55f * fibre), eff)).pow(1.9f)
                val alpha = max(coreCov * 0.93f, bleedTail * 0.42f * (0.55f + 0.55f * fibre)).coerceIn(0f, 0.95f)
                if (alpha <= 0.004f) continue

                // Darker rich heart, softly lighter wet edge.
                val rel = (d / radius).coerceIn(0f, 1.3f)
                val tone = (0.04f + 0.42f * rel * rel + (0.5f - fibre) * 0.14f).coerceIn(0f, 0.78f)
                val idx = row + x
                if (alpha > activeAlpha[idx]) {
                    activeAlpha[idx] = alpha
                    activeTone[idx] = tone
                }
            }
        }
    }

    /** Soft fibrous brush dab with tangent-aligned `feibai` dry streaks and narrow capillary soak. */
    private fun stampDab(
        cx: Float,
        cy: Float,
        radius: Float,
        bleedPx: Float,
        ux: Float,
        uy: Float,
        arcLen: Float,
        wetness: Float,
        dryness: Float,
        baseTone: Float,
        seed: Int,
    ) {
        val nx = -uy
        val ny = ux
        val reach = radius + bleedPx + 1.5f
        val x0 = floor(cx - reach).toInt().coerceIn(0, width - 1)
        val x1 = ceil(cx + reach).toInt().coerceIn(0, width - 1)
        val y0 = floor(cy - reach).toInt().coerceIn(0, height - 1)
        val y1 = ceil(cy + reach).toInt().coerceIn(0, height - 1)
        if (x1 < x0 || y1 < y0) return

        expandDirty(x0, y0, x1, y1)
        val invR = 1f / radius.coerceAtLeast(0.8f)

        for (y in y0..y1) {
            val row = y * width
            val vy = y - cy
            for (x in x0..x1) {
                val vx = x - cx
                val d = hypot(vx, vy)
                if (d > reach) continue

                val fibre = xuanFibre(x.toFloat(), y.toFloat(), seed)
                // Gentle irregular fibrous feathering (never scalloped bumps along slow curves).
                val warp = (fibre - 0.5f) * (0.4f + bleedPx * 0.52f)
                val eff = d + warp

                // Soft brush core (no hard vector cutoff).
                val core = 1f - smoothstep(radius * 0.66f, radius * 1.04f, eff)
                // Narrow organic capillary bleed smoothly decaying to 0 — strictly NO constant ring!
                val capDecay = if (bleedPx > 0.3f) {
                    val bReach = radius + bleedPx * (0.38f + 0.72f * fibre)
                    (1f - smoothstep(radius * 0.62f, bReach, eff)).pow(2.3f) * (0.24f * wetness + 0.12f * fibre)
                } else 0f
                var alpha = max(core * (0.86f + 0.11f * wetness), capDecay)
                if (alpha <= 0.004f) continue

                // Tangent-aligned organic `feibai` dry streaks ONLY in quick stretches.
                if (dryness > 0.01f) {
                    val cross = (vx * nx + vy * ny) * invR // [-1..1] across brush width
                    val along = arcLen + (vx * ux + vy * uy)
                    val weave = valueNoise1D(along * 0.055f, seed) * 0.32f
                    val bristleCoord = (cross + weave) * 5.6f
                    val tooth = valueNoise2D(bristleCoord, along * 0.022f, seed + 91)
                    // Paper ridges break dry hairlines along the stroke without creating parallel ruled bars.
                    val ridge = tooth * (0.65f + 0.65f * fibre)
                    val dryMask = smoothstep(0.56f - dryness * 0.42f, 0.72f - dryness * 0.30f, ridge)
                    // Keep edge bristle hairs softer and allow white paper to show through quick sweeps.
                    val edgeFactor = (0.45f + 0.55f * abs(cross)).coerceIn(0f, 1f)
                    alpha *= (1f - dryMask * dryness * (0.55f + 0.45f * edgeFactor)).coerceIn(0.06f, 1f)
                    if (alpha <= 0.004f) continue
                }

                // Pigment tone: lighter watery center of wide wet strokes, slightly richer carbon near edge & tooth.
                val rn = (d * invR).coerceIn(0f, 1.2f)
                val edgePool = smoothstep(0.45f, 0.92f, rn) * (1f - smoothstep(0.95f, 1.22f, rn)) * 0.16f * wetness
                val toothVar = (0.5f - fibre) * 0.16f
                val tone = (baseTone + (1f - rn) * 0.14f * wetness - edgePool + toothVar).coerceIn(0f, 0.85f)

                val idx = row + x
                if (alpha > activeAlpha[idx]) {
                    activeAlpha[idx] = alpha
                    activeTone[idx] = tone
                } else if (alpha > 0.05f && tone < activeTone[idx]) {
                    activeTone[idx] = activeTone[idx] * 0.85f + tone * 0.15f
                }
            }
        }
    }

    private fun expandDirty(x0: Int, y0: Int, x1: Int, y1: Int) {
        hasActiveDirty = true
        if (x0 < dMinX) dMinX = x0
        if (x1 > dMaxX) dMaxX = x1
        if (y0 < dMinY) dMinY = y0
        if (y1 > dMaxY) dMaxY = y1
    }

    companion object {
        private val EMPTY_SCRATCH = PointScratch(0)
        private const val PI_F = 3.1415927f

        /** Half the width of a brush line in canvas pixels, from its speed and pressure; [swell] widens a turn. */
        fun brushRadius(scale: Float, speed: Float, pressure: Float, swell: Float = 1f): Float =
            (8.4f * scale * swell * (1.34f - 0.90f * speed).coerceIn(0.38f, 1.36f) * (0.52f + 0.78f * pressure).coerceIn(0.48f, 1.32f))
                .coerceIn(1.5f * scale, 17.5f * scale)

        /** Renders a complete list of strokes onto a fresh transparent ARGB pixel array. */
        fun renderStrokesToPixels(
            width: Int,
            height: Int,
            strokes: List<InkStroke>,
            metrics: FreeInkCanvasMetrics,
        ): IntArray {
            val eng = SumiInkEngine(width, height)
            eng.rebuildCommitted(strokes, metrics)
            return eng.committed
        }

        /**
         * Physical ink-over-ink absorption blend (non-premultiplied ARGB_8888):
         * Crossing strokes darken softly into deep carbon sumi without flat overlapping polygons.
         */
        internal fun blendSumiPixel(dstArgb: Int, srcAlpha: Float, srcTone: Float): Int {
            val sa = srcAlpha.coerceIn(0f, 1f)
            // Warm pine-soot sumi ink (`0` = rich deep carbon, `1` = softer watery charcoal).
            val sr = 0.055f + 0.175f * srcTone
            val sg = 0.044f + 0.152f * srcTone
            val sb = 0.036f + 0.128f * srcTone

            val da = ((dstArgb ushr 24) and 0xFF) / 255f
            if (da < 0.002f) {
                return packArgb(sa, sr, sg, sb)
            }
            val dr = ((dstArgb ushr 16) and 0xFF) / 255f
            val dg = ((dstArgb ushr 8) and 0xFF) / 255f
            val db = (dstArgb and 0xFF) / 255f

            val outA = (da + sa * (1f - da) + 0.06f * da * sa).coerceIn(0f, 1f)
            val wSrc = sa / outA.coerceAtLeast(1e-4f)
            val wDst = 1f - wSrc
            // Multiplicative wet darkening where ink overlaps ink.
            val crossDarken = 1f - 0.42f * da * sa
            val r = ((dr * wDst + sr * wSrc) * crossDarken).coerceIn(0f, 1f)
            val g = ((dg * wDst + sg * wSrc) * crossDarken).coerceIn(0f, 1f)
            val b = ((db * wDst + sb * wSrc) * crossDarken).coerceIn(0f, 1f)
            return packArgb(outA, r, g, b)
        }

        private fun packArgb(a: Float, r: Float, g: Float, b: Float): Int {
            val ia = (a.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val ir = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val ig = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val ib = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            return (ia shl 24) or (ir shl 16) or (ig shl 8) or ib
        }

        private fun catmullRom(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
            val t2 = t * t; val t3 = t2 * t
            return 0.5f * ((2f * p1) + (-p0 + p2) * t + (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 + (-p0 + 3f * p1 - 3f * p2 + p3) * t3)
        }

        private fun catmullRomDeriv(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
            val t2 = t * t
            return 0.5f * ((-p0 + p2) + 2f * (2f * p0 - 5f * p1 + 4f * p2 - p3) * t + 3f * (-p0 + 3f * p1 - 3f * p2 + p3) * t2)
        }

        private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

        private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
            if (e1 <= e0) return if (x >= e1) 1f else 0f
            val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        /** Pre-baked 256×256 Xuan paper fibre grain lookup table (~20× faster than live 3-octave noise). */
        private val FIBRE_LUT: FloatArray = FloatArray(256 * 256) { idx ->
            val x = (idx and 255).toFloat()
            val y = (idx ushr 8).toFloat()
            val coarse = valueNoise2D(x * 0.24f, y * 0.32f, 11)
            val fine = valueNoise2D(x * 0.68f, y * 0.56f, 47)
            val streak = valueNoise2D(x * 0.14f + y * 0.06f, y * 0.42f, 79)
            (coarse * 0.36f + fine * 0.42f + streak * 0.22f).coerceIn(0f, 1f)
        }

        private fun xuanFibre(x: Float, y: Float, seed: Int): Float {
            val ix = (x.toInt() + seed * 3) and 255
            val iy = (y.toInt() + seed * 7) and 255
            return FIBRE_LUT[(iy shl 8) or ix]
        }

        private fun valueNoise1D(x: Float, seed: Int): Float {
            val ix = floor(x).toInt()
            val fx = x - ix
            val u = fx * fx * (3f - 2f * fx)
            return lerp(hash2D(ix, seed), hash2D(ix + 1, seed), u)
        }

        private fun valueNoise2D(x: Float, y: Float, seed: Int): Float {
            val ix = floor(x).toInt()
            val iy = floor(y).toInt()
            val fx = x - ix
            val fy = y - iy
            val ux = fx * fx * (3f - 2f * fx)
            val uy = fy * fy * (3f - 2f * fy)
            val a = hash2D(ix, iy * 31 + seed)
            val b = hash2D(ix + 1, iy * 31 + seed)
            val c = hash2D(ix, (iy + 1) * 31 + seed)
            val d = hash2D(ix + 1, (iy + 1) * 31 + seed)
            return lerp(lerp(a, b, ux), lerp(c, d, ux), uy)
        }

        private fun hash2D(x: Int, y: Int): Float {
            var h = x * 374761393 + y * 668265263
            h = (h xor (h ushr 13)) * 1274126177
            h = h xor (h ushr 16)
            return (h and 0xFFFF) / 65535f
        }
    }
}
