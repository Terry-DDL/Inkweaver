package dev.inkweaver.app.form

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The being that the device makes from the strokes alone, when no answer from the AI arrives. Nothing here names a
 * thing: it measures the lines and gives numbers. The result is written in the format of an answer and read by
 * [DesignParser], so it gets the same skin, body, bond, own life and world as any answer. Pure and repeatable.
 */
object LocalDesign {
    /** What the lines say. Each number is 0 to 1, except [legs] and [paper], the longer side on the sheet. */
    class Measure(val paper: Float, val long: Float, val sharp: Float, val round: Float, val legs: Int, val eyes: Int)

    class Made(val design: FormDesign, val measure: Measure)

    private const val MAX_BALLS = 26
    private const val MAX_LIMBS = 28
    private const val MAX_TOTAL_SEGMENTS = 120
    private const val MAX_DRAWN_SEGMENTS = 48
    private const val NODES = 14

    private class Disc(val x: Float, val y: Float, val r: Float, val rz: Float, val comp: Int)

    private class Stroke(val line: FloatArray) {
        val x0 = (line.indices step 2).minOf { line[it] }
        val x1 = (line.indices step 2).maxOf { line[it] }
        val y0 = (1 until line.size step 2).minOf { line[it] }
        val y1 = (1 until line.size step 2).maxOf { line[it] }
        val spanX = x1 - x0
        val spanY = y1 - y0
        val size = max(spanX, spanY)
        val midX = (x0 + x1) / 2
        val midY = (y0 + y1) / 2
        val length = lengthOf(line)
        val closed = line.size >= 8 && gap(line) < max(0.14f, length * 0.16f) && length > 2.0f * size
    }

    private class RegionGrid(
        val x0: Float,
        val y0: Float,
        val step: Float,
        val nx: Int,
        val ny: Int,
        val wall: BooleanArray,
        val outside: BooleanArray,
        val insideMask: BooleanArray,
        val dist: FloatArray,
        val comp: IntArray,
        val compMaxDist: FloatArray,
        val compArea: FloatArray,
        val pocketCount: Int,
    ) {
        fun gx(x: Float): Int = ((x - x0) / step).toInt().coerceIn(0, nx - 1)
        fun gy(y: Float): Int = ((y - y0) / step).toInt().coerceIn(0, ny - 1)
        fun isInside(x: Float, y: Float): Boolean = insideMask[gx(x) + nx * gy(y)]
        fun distAt(x: Float, y: Float): Float = dist[gx(x) + nx * gy(y)]
        fun compAt(x: Float, y: Float): Int = comp[gx(x) + nx * gy(y)]

        fun horizontalSpan(x: Float, y: Float, targetComp: Int): Pair<Float, Float> {
            val cy = gy(y)
            var lx = gx(x)
            var rx = lx
            while (lx > 0 && comp[lx - 1 + nx * cy] == targetComp) lx--
            while (rx < nx - 1 && comp[rx + 1 + nx * cy] == targetComp) rx++
            return (x0 + lx * step) to (x0 + rx * step)
        }

        fun verticalSpan(x: Float, y: Float, targetComp: Int): Pair<Float, Float> {
            val cx = gx(x)
            var ly = gy(y)
            var ry = ly
            while (ly > 0 && comp[cx + nx * (ly - 1)] == targetComp) ly--
            while (ry < ny - 1 && comp[cx + nx * (ry + 1)] == targetComp) ry++
            return (y0 + ly * step) to (y0 + ry * step)
        }
    }

    /**
     * @param strokes x, y pairs in sheet units with y down, as [FormEngine.inflate] takes them; [seed] from the drawing.
     * @param colors optional per-stroke 0xRRGGBB colours drawn by the person; when given, the being's skin, accent, and
     *   per-part pigments come directly from these colours (IW-86).
     */
    fun of(
        strokes: List<FloatArray>,
        seed: Long,
        cancel: CancelCheck = CancelCheck.NEVER,
        colors: IntArray? = null,
    ): Made? {
        // Compute the exact same SheetTransform as Inflater.build directly (no Poisson inflation needed).
        var rawMinX = Float.MAX_VALUE; var rawMaxX = -Float.MAX_VALUE
        var rawMinY = Float.MAX_VALUE; var rawMaxY = -Float.MAX_VALUE
        val indexed = ArrayList<Pair<FloatArray, Int>>(strokes.size)
        for (idx in strokes.indices) {
            val s = strokes[idx]
            val pts = FloatArray(s.size)
            var outLen = 0
            var k = 0
            while (k + 1 < s.size) {
                val x = s[k]; val y = s[k + 1]
                if (x.isFinite() && y.isFinite()) {
                    val cx = x.coerceIn(-1e4f, 1e4f)
                    val cy = y.coerceIn(-1e4f, 1e4f)
                    pts[outLen++] = cx; pts[outLen++] = cy
                    if (cx < rawMinX) rawMinX = cx; if (cx > rawMaxX) rawMaxX = cx
                    if (cy < rawMinY) rawMinY = cy; if (cy > rawMaxY) rawMaxY = cy
                }
                k += 2
            }
            if (outLen >= 2) {
                val arr = if (outLen == pts.size) pts else pts.copyOf(outLen)
                val col = if (colors != null && idx < colors.size) (colors[idx] and 0xFFFFFF) else -1
                indexed += arr to col
            }
        }
        if (indexed.isEmpty()) return null
        val paperW = rawMaxX - rawMinX
        val paperH = rawMaxY - rawMinY
        val scale = min(4.4f / max(paperW, 40f), 3.6f / max(paperH, 40f))
        val sheet = SheetTransform(scale, (rawMinX + rawMaxX) * 0.5f, rawMaxY)

        // Cap extreme raw stroke counts evenly before stitching so tiny broken pieces are preserved.
        val rawPool = if (indexed.size > 480) {
            val stride = indexed.size.toFloat() / 480f
            List(480) { indexed[(it * stride).toInt().coerceAtMost(indexed.lastIndex)] }
        } else indexed
        val rawWorld = rawPool.map { (s, col) ->
            thin(FloatArray(s.size) { if (it % 2 == 0) sheet.x(s[it]) else sheet.y(s[it]) }, 0.025f) to col
        }
        val rawLengths = rawWorld.map { lengthOf(it.first) }.sorted()
        val fragmentedInput = rawWorld.size >= 24 && rawLengths[rawLengths.size / 2] < 0.22f

        var wMinX = Float.MAX_VALUE; var wMaxX = -Float.MAX_VALUE
        var wMinY = Float.MAX_VALUE; var wMaxY = -Float.MAX_VALUE
        for ((p, _) in rawWorld) {
            var i = 0
            while (i + 1 < p.size) {
                if (p[i] < wMinX) wMinX = p[i]; if (p[i] > wMaxX) wMaxX = p[i]
                if (p[i + 1] < wMinY) wMinY = p[i + 1]; if (p[i + 1] > wMaxY) wMaxY = p[i + 1]
                i += 2
            }
        }
        val rawWhole = hypot(max(wMaxX - wMinX, 0.3f), max(wMaxY - wMinY, 0.3f))

        // Stitch short hand-broken strokes that continue smoothly head-to-tail before capping count.
        var stitched = stitchBrokenStrokes(rawWorld, rawWhole, fragmentedInput, cancel)
        if (stitched.size > 120) {
            stitched = stitched.sortedByDescending { lengthOf(it.first) }.take(120)
        }
        val lines = stitched.map { Stroke(it.first) }
        val usableCols = stitched.map { it.second }
        val usableLens = lines.map { it.length }
        cancel.check()

        val minX = lines.minOf { it.x0 }; val maxX = lines.maxOf { it.x1 }
        val minY = lines.minOf { it.y0 }; val maxY = lines.maxOf { it.y1 }
        val width = max(maxX - minX, 0.3f)
        val height = max(maxY - minY, 0.3f)
        val whole = hypot(width, height)
        val ground = minY

        // 1. Partition strokes into 2D spatial clusters so separate things stay separate and glyph rows stay letters.
        val clusterId = clusterStrokes(lines, whole)
        val clusterCount = (clusterId.maxOrNull() ?: -1) + 1
        val clusterStrokesMap = Array(clusterCount) { ArrayList<Int>() }
        for (i in lines.indices) clusterStrokesMap[clusterId[i]] += i
        val majorClusterCount = clusterStrokesMap.count { idxs ->
            val cx0 = idxs.minOf { lines[it].x0 }; val cx1 = idxs.maxOf { lines[it].x1 }
            val cy0 = idxs.minOf { lines[it].y0 }; val cy1 = idxs.maxOf { lines[it].y1 }
            max(cx1 - cx0, cy1 - cy0) >= max(0.18f, whole * 0.065f) || idxs.sumOf { lines[it].length.toDouble() } >= 0.22
        }

        // 2. Detect tangled/coiled scribbles from structural segment crossings and length density.
        val longCrossings = countCrossings(lines, minSeg = 0.18f, cancel = cancel)
        val totalLen = lines.sumOf { it.length.toDouble() }.toFloat()
        val perim = 2f * (width + height)
        val scribble = longCrossings >= 12 || (longCrossings >= 6 && totalLen > 1.85f * perim)

        // 3. Detect horizontal baseline-aligned calligraphic glyph rows (letters/digits) so they stay unfilled open lines.
        val glyphClusters = if (scribble) emptySet() else findGlyphClusters(lines, clusterStrokesMap, whole, cancel)
        val glyphStrokes = lines.indices.filterTo(HashSet()) { clusterId[it] in glyphClusters }
        val allGlyphs = glyphClusters.isNotEmpty() && glyphClusters.size == clusterCount

        // 4. Close outline gaps within each outline (including overlapping halves of one nearly-closed shape) and flood-fill.
        val dotCut = min(0.18f, whole * 0.075f)
        val wallIndices = lines.indices.filter { i ->
            if (i in glyphStrokes) return@filter false
            val s = lines[i]
            s.size > dotCut || s.length >= 0.24f || touchesAnyOtherStroke(lines, i, 0.06f)
        }
        val grid = buildRegionGrid(lines, wallIndices, clusterId, minX, maxX, minY, maxY, width, height, whole, cancel)

        // Unify clusters that border the exact same filled interior component (one nearly-closed outline = one body).
        if (grid.compMaxDist.isNotEmpty()) {
            val compOwner = IntArray(grid.compMaxDist.size) { -1 }
            val mergeParent = IntArray(clusterCount) { it }
            fun findC(v: Int): Int { var x = v; while (mergeParent[x] != x) { mergeParent[x] = mergeParent[mergeParent[x]]; x = mergeParent[x] }; return x }
            for (si in wallIndices) {
                val p = lines[si].line
                val cid = findC(clusterId[si])
                for (k in p.indices step 2) {
                    val gx = grid.gx(p[k]); val gy = grid.gy(p[k + 1])
                    for (dy in -2..2) for (dx in -2..2) {
                        val nx2 = (gx + dx).coerceIn(0, grid.nx - 1)
                        val ny2 = (gy + dy).coerceIn(0, grid.ny - 1)
                        val compId = grid.comp[nx2 + grid.nx * ny2]
                        if (compId >= 0) {
                            val prev = compOwner[compId]
                            if (prev < 0) compOwner[compId] = cid
                            else if (findC(prev) != findC(cid)) mergeParent[findC(cid)] = findC(prev)
                        }
                    }
                }
            }
            for (i in clusterId.indices) clusterId[i] = findC(clusterId[i])
        }

        // 5. Extract smooth overlapping discs for enclosed interior regions (none for scribbles or pure glyph rows).
        val discs = if (scribble || allGlyphs || wallIndices.isEmpty()) emptyList() else fillGrid(grid, width, height, cancel)
        val maxDiscR = discs.maxOfOrNull { it.r } ?: 0f
        val bodyScale = max(maxDiscR, min(width, height) * 0.22f).coerceIn(0.18f, 0.68f)

        // 6. Strict eye detection: only small isolated round marks inside a curved upper/end lobe; never on glyphs or angular blocks.
        val eyes = if (scribble || discs.isEmpty()) emptyList() else {
            findEyes(lines, grid, discs, glyphStrokes, fragmentedInput, width, height, whole, ground)
        }

        val palette = resolvePalette(usableLens, usableCols, seed)
        fun partColorJson(strokeIdx: Int): String {
            if (strokeIdx !in usableCols.indices) return ""
            val c = usableCols[strokeIdx]
            if (c < 0) return ""
            val clean = refineUserColor(c)
            return if (colorDistance(clean, palette.tintHex) > 0.14f) ""","color":"${hex(clean)}"""" else ""
        }
        fun depth(x: Float, y: Float): Float {
            var z = 0.09f
            for (d in discs) {
                val q = 1f - ((x - d.x) * (x - d.x) + (y - d.y) * (y - d.y)) / (d.r * d.r)
                if (q > 0f) z = max(z, d.rz * sqrt(q))
            }
            return z
        }

        val parts = ArrayList<String>()
        val solids = ArrayList<List<FloatArray>>()
        val solidCluster = ArrayList<Int>()
        var limbs = 0
        var totalSegments = 0

        fun addLimb(
            points: FloatArray,
            from: Float,
            to: Float,
            move: String?,
            cluster: Int,
            z0: Float = 0f,
            zWave: Float = 0f,
            blend: Float = 0.15f,
            colorJson: String = "",
            simpTol: Float = 0.042f,
            resampleStep: Float = 0.30f,
            maxLimbs: Int = MAX_LIMBS,
            maxSegs: Int = MAX_TOTAL_SEGMENTS,
        ) {
            if (limbs >= maxLimbs || totalSegments >= maxSegs || points.size < 4) return
            var p = resample(simplify(points, simpTol), resampleStep)
            val count = p.size / 2
            if (count < 2) return
            // Only a leg runs downward; every other chain starts at its lower end so none is taken for one.
            var a = from; var b = to
            if (move != "step" && p[1] > p[p.size - 1]) {
                p = FloatArray(p.size) { p[(count - 1 - it / 2) * 2 + it % 2] }
                a = to; b = from
            }
            var start = 0
            do {
                val remainingSegs = maxSegs - totalSegments
                if (remainingSegs <= 0) break
                val end = min(count, start + min(NODES, remainingSegs + 1))
                if (end - start < 2) break
                val nodes = (start until end).joinToString(",") { i ->
                    val t = i / max(1f, count - 1f)
                    val r = a + (b - a) * t
                    val z = z0 + if (zWave != 0f) sin(t * PI.toFloat()) * zWave else 0f
                    "[${n(p[i * 2])},${n(p[i * 2 + 1])},${n(z)},${n(r)}]"
                }
                val moves = if (move != null) ""","move":"$move"""" else ""
                parts += """{"k":"limb","b":${n(blend)}$moves$colorJson,"p":[$nodes]}"""
                solids += (start until end - 1).flatMap { i ->
                    val t0 = i / max(1f, count - 1f); val t1 = (i + 1) / max(1f, count - 1f)
                    val r0 = a + (b - a) * t0; val r1 = a + (b - a) * t1
                    val za = z0 + if (zWave != 0f) sin(t0 * PI.toFloat()) * zWave else 0f
                    val zb = z0 + if (zWave != 0f) sin(t1 * PI.toFloat()) * zWave else 0f
                    val steps = max(1, (hypot(p[i * 2 + 2] - p[i * 2], p[i * 2 + 3] - p[i * 2 + 1]) / 0.09f).toInt())
                    (0..steps).map { k ->
                        val u = k / steps.toFloat()
                        floatArrayOf(
                            p[i * 2] + (p[i * 2 + 2] - p[i * 2]) * u,
                            p[i * 2 + 1] + (p[i * 2 + 3] - p[i * 2 + 1]) * u,
                            za + (zb - za) * u,
                            r0 + (r1 - r0) * u,
                        )
                    }
                }
                solidCluster += cluster
                limbs++
                totalSegments += (end - start - 1)
                start = end - 1
            } while (end < count && limbs < maxLimbs && totalSegments < maxSegs)
        }

        val legStrokes = ArrayList<Pair<Int, FloatArray>>()
        val appendageRuns = ArrayList<Pair<Int, FloatArray>>()
        val cornerRuns = ArrayList<Pair<Int, FloatArray>>()

        if (scribble) {
            // Ribbon-like figure in the drawn form, held together with subtle depth weave, budgeted for speed.
            val minLen = if (fragmentedInput) 0.08f else 0.14f
            val maxPick = if (fragmentedInput) 18 else 10
            val picked = lines.indices.filter { lines[it].length >= minLen }
                .sortedByDescending { lines[it].length }
                .take(maxPick)
                .ifEmpty { listOf(lines.indices.maxBy { lines[it].length }) }
            val ribbonR = (whole * 0.022f).coerceIn(0.058f, 0.088f)
            val dense = picked.sumOf { lines[it].length.toDouble() } > whole * 8.0
            val tol = if (dense) 0.12f else 0.085f
            val step = if (dense) 0.52f else 0.40f
            for ((idx, si) in picked.withIndex()) {
                val zOff = ((idx % 3) - 1) * 0.055f
                val zWave = if (idx % 2 == 0) 0.075f else -0.075f
                addLimb(
                    lines[si].line, ribbonR, ribbonR * 0.78f, "wave", clusterId[si],
                    z0 = zOff, zWave = zWave, blend = 0.14f, colorJson = partColorJson(si),
                    simpTol = tol, resampleStep = step,
                )
            }
        } else {
            // Soft filled interior discs merge into one smooth body per filled cluster.
            for (d in discs) {
                parts += """{"k":"ball","b":0.22,"c":[${n(d.x)},${n(d.y)},0],"s":[${n(d.r)},${n(d.r)},${n(d.rz)}]}"""
                solids += listOf(floatArrayOf(d.x, d.y, 0f, d.r))
                val nearStroke = wallIndices.minByOrNull { pointToStrokeDist(d.x, d.y, lines[it].line).first } ?: 0
                solidCluster += clusterId[nearStroke]
            }
            val bodyY = if (discs.isNotEmpty()) discs.first().y else lines.map { it.midY }.average().toFloat()
            val eyeSet = eyes.toSet()

            // Emit calligraphic strokes for any glyph-row clusters first (never filled, crisp even weight).
            if (glyphStrokes.isNotEmpty()) {
                val glyphR = (whole * 0.021f).coerceIn(0.052f, 0.076f)
                for (si in glyphStrokes.sortedByDescending { lines[it].length }) {
                    val s = lines[si]
                    if (s.line.size == 2 || s.length < 0.05f) {
                        // Drop tiny tracing spurs touching a letter stroke; only emit isolated dots (e.g. i/j dot).
                        val cid = clusterId[si]
                        val touchesSibling = clusterStrokesMap[cid].any { oi -> oi != si && touchesAnyPair(s, lines[oi], 0.08f) }
                        if (!touchesSibling) {
                            val pt = floatArrayOf(s.midX - 0.01f, s.midY, s.midX + 0.01f, s.midY)
                            addLimb(pt, glyphR, glyphR, null, cid, blend = 0.12f, colorJson = partColorJson(si))
                        }
                    } else {
                        addLimb(s.line, glyphR, glyphR, null, clusterId[si], blend = 0.12f, colorJson = partColorJson(si), simpTol = 0.036f, resampleStep = 0.28f)
                    }
                }
            }

            val nonGlyph = lines.indices.filter { it !in glyphStrokes }
            if (nonGlyph.size == 1 && glyphStrokes.isEmpty() && (lines[nonGlyph[0]].line.size == 2 || lines[nonGlyph[0]].length < 0.14f)) {
                val si = nonGlyph[0]
                val s = lines[si]
                parts += """{"k":"ball","b":0.18${partColorJson(si)},"c":[${n(s.midX)},${n(s.midY)},0],"s":[0.20,0.20,0.20]}"""
                solids += listOf(floatArrayOf(s.midX, s.midY, 0f, 0.20f))
                solidCluster += clusterId[si]
            } else if (discs.isEmpty() && nonGlyph.isNotEmpty()) {
                // Pure open-line drawing: slender, tapered curves rather than bloated sausages.
                val primary = nonGlyph.filter { lines[it].length >= 0.06f }.sortedByDescending { lines[it].length }
                    .ifEmpty { listOf(nonGlyph.first()) }
                val baseR = if (primary.size <= 3) (whole * 0.034f).coerceIn(0.072f, 0.115f) else (whole * 0.026f).coerceIn(0.058f, 0.090f)
                val openTotalLen = primary.sumOf { lines[it].length.toDouble() }
                val tol = if (openTotalLen > whole * 6.0) 0.085f else 0.044f
                val step = if (openTotalLen > whole * 6.0) 0.42f else 0.30f
                val moveKind = if (majorClusterCount >= 2) null else "wave"
                for (si in primary) {
                    val s = lines[si]
                    val r0 = min(baseR, s.length * 0.18f + 0.048f).coerceIn(0.054f, baseR)
                    addLimb(
                        s.line, r0, (r0 * 0.62f).coerceAtLeast(0.048f), moveKind, clusterId[si],
                        blend = 0.15f, colorJson = partColorJson(si), simpTol = tol, resampleStep = step,
                    )
                }
            } else if (nonGlyph.isNotEmpty()) {
                // Classify legs, true exterior appendages, and optional rim touch-ups first so legs and major
                // appendages are always emitted before tiny boundary fragments can consume the limb budget.
                val extThreshold = max(0.11f, grid.step * 2.4f)
                for (si in nonGlyph.sortedByDescending { lines[it].length }) {
                    if (si in eyeSet) continue
                    val s = lines[si]
                    if (s.length < 0.06f) continue
                    val extRuns = exteriorRuns(s.line, grid, discs)
                    if (extRuns.isEmpty()) {
                        for (cornerRun in uncoveredBoundaryRuns(s.line, grid, discs)) {
                            cornerRuns += si to cornerRun
                        }
                        continue
                    }
                    for (run in extRuns) {
                        val runLen = lengthOf(run)
                        if (runLen < 0.06f) continue
                        val peakDist = maxDistToDiscs(discs, run)
                        val midIdx = (run.size / 4) * 2
                        val touchesInterior = isNearInside(grid, run[midIdx], run[midIdx + 1])
                        if (peakDist <= extThreshold && touchesInterior) {
                            cornerRuns += si to run
                            continue
                        }
                        val last = run.size - 2
                        val top = if (run[1] >= run[last + 1]) 0 else last
                        val foot = last - top
                        val drop = run[top + 1] - run[foot + 1]
                        val topDist = minDistToDiscs(discs, run[top], run[top + 1])
                        val isLeg = majorClusterCount <= 1 && drop > 0.24f && run[foot + 1] < ground + max(0.32f, height * 0.22f) &&
                            abs(run[top] - run[foot]) < drop * 1.15f && run[top + 1] <= bodyY + max(0.35f, height * 0.25f) &&
                            legStrokes.size < 12 && (topDist < 0.30f || lines.indices.any { it != si && touches(lines[it].line, run[top], run[top + 1]) })
                        if (isLeg) {
                            val ordered = if (top == 0) run else reverseLine(run)
                            legStrokes += si to ordered
                        } else {
                            appendageRuns += si to run
                        }
                    }
                }
            }
        }

        val legs = legStrokes.size
        val preMeasure = measure(lines, grid, discs, 0f, width, height, legs, eyes.size)
        val multiCluster = majorClusterCount >= 2
        val hasGlyphs = glyphClusters.isNotEmpty()
        val front = facesFront(preMeasure, width, height, multiCluster, discs.isEmpty(), hasGlyphs)

        // 1. Emit slim proportional legs first so every drawn leg stays separate and never loses budget to rim stubs.
        val legTopR = (bodyScale * 0.21f).coerceIn(0.066f, 0.108f)
        val legFootR = (legTopR * 0.72f).coerceIn(0.056f, 0.078f)
        for ((k, pair) in legStrokes.sortedBy { it.second[0] }.withIndex()) {
            val (strokeIdx, drawn) = pair
            val x = drawn[0]; val y = drawn[1]
            val z = if (front || legs < 2) 0f else (if (k % 2 == 0) 1f else -1f) * (depth(x, y) * 0.52f).coerceIn(0.09f, 0.22f)
            val joint = discs.minByOrNull { hypot(it.x - x, it.y - y) - it.r }
            val leg = if (joint == null) drawn else {
                val far = hypot(joint.x - x, joint.y - y)
                if (far > joint.r + 0.35f) drawn else {
                    val t = ((far - joint.r * 0.55f) / max(far, 1e-3f)).coerceIn(0f, 1f)
                    floatArrayOf(x + (joint.x - x) * t, y + (joint.y - y) * t) + drawn
                }
            }
            addLimb(leg, legTopR, legFootR, "step", clusterId[strokeIdx], z0 = z, blend = 0.15f, colorJson = partColorJson(strokeIdx))
        }

        // 2. Emit true exterior appendages longest-first so major branches, arms, wings and tails always survive.
        for ((si, run) in appendageRuns.sortedByDescending { lengthOf(it.second) }) {
            val runLen = lengthOf(run)
            val anchored = anchorToBody(run, discs)
            val r0 = min(bodyScale * 0.18f, runLen * 0.14f + 0.054f).coerceIn(0.056f, 0.096f)
            val r1 = (r0 * 0.72f).coerceIn(0.052f, 0.072f)
            val move = if (majorClusterCount >= 2) null else "sway"
            addLimb(anchored, r0, r1, move, clusterId[si], blend = 0.15f, colorJson = partColorJson(si))
        }

        // 3. Spend remaining optional limb allowance on corner rims along filled body boundaries.
        if (cornerRuns.isNotEmpty() && limbs < 22) {
            val rimR = (bodyScale * 0.14f).coerceIn(0.056f, 0.074f)
            var addedRims = 0
            for ((si, cornerRun) in cornerRuns.sortedByDescending { lengthOf(it.second) }) {
                if (addedRims >= 4 || limbs >= 22) break
                val before = limbs
                addLimb(cornerRun, rimR, rimR, null, clusterId[si], blend = 0.15f, colorJson = partColorJson(si))
                if (limbs > before) addedRims++
            }
        }

        // Preserve isolated dot/point clusters (e.g. a drawn dot beside another shape) rather than dropping them.
        if (!scribble) {
            val emittedClusters = solidCluster.toHashSet()
            val eyeSetAll = eyes.toSet()
            val dotR = (whole * 0.032f).coerceIn(0.068f, 0.115f)
            var dotBalls = 0
            for (cid in clusterStrokesMap.indices) {
                if (dotBalls >= 6 || cid in emittedClusters || cid in glyphClusters) continue
                val rep = clusterStrokesMap[cid].firstOrNull { si ->
                    si !in eyeSetAll && !grid.isInside(lines[si].midX, lines[si].midY)
                } ?: continue
                val s = lines[rep]
                parts += """{"k":"ball","b":0.16${partColorJson(rep)},"c":[${n(s.midX)},${n(s.midY)},0],"s":[${n(dotR)},${n(dotR)},${n(dotR)}]}"""
                solids += listOf(floatArrayOf(s.midX, s.midY, 0f, dotR))
                solidCluster += cid
                dotBalls++
            }
        }

        // Guarantee every drawn stroke longer than a tenth of the drawing is visible in the figure.
        run {
            val eyeSetKeep = eyes.toSet()
            val minKeepLen = max(width, height) * 0.095f
            val recoveryR = (whole * 0.022f).coerceIn(0.056f, 0.084f)
            val recMaxLimbs = MAX_LIMBS + 16
            val recMaxSegs = MAX_TOTAL_SEGMENTS + 48
            fun uncoveredBySolids(line: FloatArray): List<FloatArray> {
                val dense = resample(line, 0.08f)
                val count = dense.size / 2
                if (count < 2) return emptyList()
                val miss = BooleanArray(count) { i ->
                    val px = dense[i * 2]; val py = dense[i * 2 + 1]
                    var near = false
                    for (seg in solids) {
                        for (sp in seg) {
                            val dx = sp[0] - px; val dy = sp[1] - py
                            val rad = sp[3] + 0.06f
                            if (dx * dx + dy * dy <= rad * rad) { near = true; break }
                        }
                        if (near) break
                    }
                    !near
                }
                val runs = ArrayList<FloatArray>()
                var i = 0
                while (i < count) {
                    if (!miss[i]) { i++; continue }
                    var j = i
                    while (j < count && miss[j]) j++
                    val a = max(0, i - 1)
                    val b = min(count - 1, j)
                    if (b > a) {
                        val sub = FloatArray((b - a + 1) * 2) { k -> dense[(a + k / 2) * 2 + k % 2] }
                        runs += sub
                    }
                    i = j
                }
                return runs
            }
            for (si in lines.indices.sortedByDescending { lines[it].length }) {
                if (limbs >= recMaxLimbs || totalSegments >= recMaxSegs) break
                if (si in eyeSetKeep) continue
                val s = lines[si]
                if (s.length < minKeepLen) continue
                val runs = uncoveredBySolids(s.line)
                if (runs.isEmpty()) continue
                val minRun = max(0.14f, s.length * 0.25f)
                val move = if (scribble) "wave" else if (majorClusterCount >= 2 || si in glyphStrokes) null else "sway"
                val tol = if (scribble) 0.14f else 0.065f
                val step = if (scribble) 0.65f else 0.42f
                for (run in runs) {
                    if (lengthOf(run) < minRun) continue
                    val anchored = if (discs.isNotEmpty() && si !in glyphStrokes) anchorToBody(run, discs) else run
                    addLimb(
                        anchored, recoveryR, (recoveryR * 0.78f).coerceAtLeast(0.052f), move, clusterId[si],
                        blend = 0.15f, colorJson = partColorJson(si), simpTol = tol, resampleStep = step,
                        maxLimbs = recMaxLimbs, maxSegs = recMaxSegs,
                    )
                }
            }
        }

        // What touched in the drawing touches in the figure: bridge every disconnected solid inside the SAME
        // non-glyph cluster, while separate clusters (separate drawings, letters) stay separate without tubes.
        for ((from, to) in bridges(solids, solidCluster, glyphClusters, cancel)) {
            val (lo, hi) = if (from[1] <= to[1]) from to to else to to from
            val r = if (scribble) 0.054f else min(from[3], to[3]).coerceIn(0.062f, 0.105f)
            parts += """{"k":"limb","b":0.16,"p":[[${n(lo[0])},${n(lo[1])},${n(lo[2])},${n(r)}],[${n(hi[0])},${n(hi[1])},${n(hi[2])},${n(r)}]]}"""
        }

        // Paint the person's non-eye strokes into the skin atlas, capped by segment budget for speed.
        val eyeSet = eyes.toSet()
        val drawnLines = run {
            val maxDrawn = if (discs.isEmpty()) 24 else MAX_DRAWN_SEGMENTS
            val simpTol = when {
                scribble -> 0.09f
                discs.isEmpty() -> 0.055f
                else -> 0.045f
            }
            val picked = lines.indices.filter { it !in eyeSet && (allGlyphs || it !in glyphStrokes) }
                .sortedByDescending { lines[it].length }
            val out = ArrayList<FloatArray>()
            var segs = 0
            for (idx in picked) {
                val rem = maxDrawn - segs
                if (rem <= 0) break
                val p = simplify(lines[idx].line, simpTol)
                val pts = p.size / 2
                if (pts < 2) continue
                if (pts - 1 <= rem) {
                    out += p
                    segs += pts - 1
                } else if (out.isEmpty() || rem >= 4) {
                    val keep = rem + 1
                    val trimmed = FloatArray(keep * 2) { k ->
                        val srcIdx = ((k / 2).toFloat() / (keep - 1) * (pts - 1)).toInt().coerceIn(0, pts - 1)
                        p[srcIdx * 2 + k % 2]
                    }
                    out += trimmed
                    segs += rem
                }
            }
            out
        }

        // Emit provisional eyes (uniform radius for pairs), then seat them onto the exact smooth-union surface below.
        val details = ArrayList<String>()
        val eyeIrisHex = hex(palette.irisHex)
        val bodyCenterX = if (discs.isNotEmpty()) discs.map { it.x }.average().toFloat() else lines.map { it.midX }.average().toFloat()
        if (eyes.isNotEmpty()) {
            val meanSize = eyes.map { lines[it].size }.average().toFloat()
            val eyeMidX = eyes.map { lines[it].midX }.average().toFloat()
            val eyeMidY = eyes.map { lines[it].midY }.average().toFloat()
            val snapY = eyes.size == 2 && abs(lines[eyes[0]].midY - lines[eyes[1]].midY) < 0.06f
            val sharedR = (meanSize * 0.44f).coerceIn(0.056f, 0.115f)
            for ((eIdx, i) in eyes.withIndex()) {
                val s = lines[i]
                val ey = if (snapY) eyeMidY else s.midY
                val localD = depth(s.midX, ey)
                val r = min(sharedR, max(0.052f, localD * 0.44f))
                if (eyes.size == 1 && !front) {
                    val headDir = if (s.midX >= bodyCenterX) 1f else -1f
                    details += """{"k":"eye","m":1,"c":[${n(s.midX)},${n(ey)},${n(localD)}],"r":${n(r)},"d":[${n(headDir * 0.55f)},0.06,0.82],"color":"$eyeIrisHex"}"""
                } else {
                    val side = if (eyes.size == 2) (if (s.midX < eyeMidX) -0.08f else 0.08f) else (if (eIdx == 0) -0.06f else 0.06f)
                    details += """{"k":"eye","c":[${n(s.midX)},${n(ey)},${n(localD)}],"r":${n(r)},"d":[${n(side)},0.04,1.0],"color":"$eyeIrisHex"}"""
                }
            }
        }
        cancel.check()

        val measure = measure(lines, grid, discs, max(paperW, paperH) / 1000f, width, height, legs, eyes.size)
        val asObject = multiCluster || hasGlyphs
        val bellyRaised = discs.isNotEmpty() && legs == 0 && run {
            val maxVol = discs.maxOf { it.r * it.r * it.rz }
            val bodyDiscs = discs.filter { it.r * it.r * it.rz >= 0.25f * maxVol }
            val under = bodyDiscs.minOf { it.y - it.r }
            val avgR = bodyDiscs.map { it.r }.average().toFloat()
            val cutY = under + 0.25f * avgR
            val lowSolid = solids.minOfOrNull { seg -> seg.minOf { it[1] - it[3] } } ?: under
            lowSolid < under - 0.06f || solids.any { seg -> seg.any { it[1] < cutY - 0.06f && it[3] < avgR * 0.65f } }
        }
        val json = write(measure, seed, parts, details, palette, discs.isEmpty(), scribble, front, asObject, bellyRaised)
        val result = DesignParser.parseOwn(json) as? DesignResult.Success ?: return null
        val seated = seatEyesOnSurface(result.design)
        val withLines = FormDesign(
            seated.name, seated.story, seated.kind, seated.viewDistance, seated.skin,
            seated.parts, seated.details.filterNot { it is Line }, seated.world, seated.nature,
            seated.life, seated.declaredLegs, seated.others, seated.atX, seated.atZ,
            drawnLines = drawnLines,
        )
        return Made(withLines, measure)
    }

    /** Places every eye cleanly on the smooth-union surface of [design]'s solids so none is buried or floating. */
    private fun seatEyesOnSurface(design: FormDesign): FormDesign {
        if (design.details.none { it is Eye }) return design
        val solids = design.parts.filter { !(it is Ball && it.cut) }
        if (solids.isEmpty()) return design
        val maxZ = solids.maxOf { p ->
            when (p) {
                is Ball -> abs(p.center.z) + p.radii.z
                is Box -> abs(p.center.z) + p.half.z
                is Limb -> (0 until p.nodes.size step 4).maxOf { abs(p.nodes[it + 2]) + p.nodes[it + 3] }
            }
        } + 0.6f

        fun sdf(x: Float, y: Float, z: Float): Float {
            var acc = Float.MAX_VALUE
            val q = P3(x, y, z)
            for (p in solids) {
                val d = Anatomy.distance(p, q)
                val k = p.blend.coerceAtLeast(1e-4f)
                acc = if (acc == Float.MAX_VALUE) d else {
                    val h = max(k - abs(acc - d), 0f) / k
                    min(acc, d) - h * h * k * 0.25f
                }
            }
            return acc
        }

        val adjusted = design.details.map { d ->
            if (d !is Eye) return@map d
            val ex = d.center.x; val ey = d.center.y
            // March outward along +z from z = 0 to locate the outermost zero crossing of the clay surface.
            var lo = 0f
            var hi = maxZ
            val step = 0.04f
            var z = maxZ
            var found = false
            while (z >= 0f) {
                if (sdf(ex, ey, z) <= 0f) {
                    lo = z
                    hi = min(maxZ, z + step)
                    found = true
                    break
                }
                z -= step
            }
            if (!found) return@map d
            repeat(12) {
                val mid = (lo + hi) * 0.5f
                if (sdf(ex, ey, mid) <= 0f) lo = mid else hi = mid
            }
            val surfaceZ = (lo + hi) * 0.5f
            Eye(P3(ex, ey, surfaceZ + d.radius * 0.28f), d.radius, d.look, d.color, d.mirror).also { it.tag = d.tag }
        }
        return FormDesign(
            design.name, design.story, design.kind, design.viewDistance, design.skin,
            design.parts, adjusted, design.world, design.nature, design.life,
            design.declaredLegs, design.others, design.atX, design.atZ, design.drawnLines,
        )
    }

    // ---------- Broken-stroke stitching, 2D spatial clustering & calligraphic glyph-row detection ----------

    /**
     * Stitches short broken strokes whose endpoints meet smoothly head-to-tail (hand-broken/dashed lines)
     * in O(N^2) time with cached endpoints and tangents, without joining parallel hatching or separate drawings.
     */
    private fun stitchBrokenStrokes(
        raw: List<Pair<FloatArray, Int>>,
        whole: Float,
        fragmented: Boolean,
        cancel: CancelCheck,
    ): List<Pair<FloatArray, Int>> {
        if (raw.size < 2) return raw
        val tightDist = (whole * 0.018f).coerceIn(0.045f, 0.09f)
        val smoothDist = if (fragmented) (whole * 0.032f).coerceIn(0.075f, 0.145f) else tightDist
        val n = raw.size
        val pts = Array(n) { raw[it].first.copyOf() }
        val cols = IntArray(n) { raw[it].second }
        val active = BooleanArray(n) { true }
        val lens = FloatArray(n)
        val closed = BooleanArray(n)
        val sx = FloatArray(n); val sy = FloatArray(n); val stx = FloatArray(n); val sty = FloatArray(n)
        val ex = FloatArray(n); val ey = FloatArray(n); val etx = FloatArray(n); val ety = FloatArray(n)

        fun refresh(i: Int) {
            val p = pts[i]
            val len = lengthOf(p)
            lens[i] = len
            closed[i] = p.size >= 8 && len > 0.25f && gap(p) < max(0.09f, len * 0.14f)
            if (p.size >= 4) {
                sx[i] = p[0]; sy[i] = p[1]
                ex[i] = p[p.size - 2]; ey[i] = p[p.size - 1]
                val ts = endpointTangent(p, atStart = true)
                val te = endpointTangent(p, atStart = false)
                stx[i] = ts.first; sty[i] = ts.second
                etx[i] = te.first; ety[i] = te.second
            }
        }
        for (i in 0 until n) refresh(i)

        // Never weld across a 3-way T-junction or X-crossing where a third stroke meets the same spot.
        fun isJunction(mx: Float, my: Float, skipA: Int, skipB: Int, rad: Float): Boolean {
            for (k in 0 until n) {
                if (k == skipA || k == skipB || !active[k]) continue
                if (pointToStrokeDist(mx, my, pts[k]).first <= rad) return true
            }
            return false
        }

        // Single-pass chain extension: grow each open stroke from both ends only along smooth, non-junction continuations.
        for (i in 0 until n) {
            if (!active[i] || pts[i].size < 4 || closed[i]) continue
            cancel.check()
            var extended = true
            while (extended && !closed[i]) {
                extended = false
                var bestJ = -1; var bestEndI = false; var bestEndJ = false
                var bestScore = Float.MAX_VALUE
                val ci = cols[i]; val lenI = lens[i]
                for (endI in 0..1) {
                    val xi = if (endI == 0) sx[i] else ex[i]
                    val yi = if (endI == 0) sy[i] else ey[i]
                    val txi = if (endI == 0) stx[i] else etx[i]
                    val tyi = if (endI == 0) sty[i] else ety[i]
                    for (j in 0 until n) {
                        if (j == i || !active[j] || pts[j].size < 4 || closed[j]) continue
                        val cj = cols[j]
                        if (ci >= 0 && cj >= 0 && ci != cj && colorDistance(ci, cj) > 0.25f && max(lenI, lens[j]) > 0.35f) continue
                        for (endJ in 0..1) {
                            val xj = if (endJ == 0) sx[j] else ex[j]
                            val yj = if (endJ == 0) sy[j] else ey[j]
                            val dx = xj - xi; val dy = yj - yi
                            if (abs(dx) > smoothDist || abs(dy) > smoothDist) continue
                            val d = hypot(dx, dy)
                            if (d > smoothDist) continue
                            val txj = if (endJ == 0) stx[j] else etx[j]
                            val tyj = if (endJ == 0) sty[j] else ety[j]
                            val oppose = -(txi * txj + tyi * tyj)
                            val ok = if (d <= tightDist) {
                                oppose >= (if (fragmented) 0.30f else 0.55f)
                            } else if (d > 1e-4f) {
                                val ux = dx / d; val uy = dy / d
                                val aimI = txi * ux + tyi * uy
                                val aimJ = -(txj * ux + tyj * uy)
                                oppose >= 0.45f && aimI >= 0.40f && aimJ >= 0.40f
                            } else true
                            if (ok && !isJunction((xi + xj) * 0.5f, (yi + yj) * 0.5f, i, j, tightDist * 0.9f)) {
                                val sc = d * (1.2f - 0.35f * oppose.coerceIn(-1f, 1f))
                                if (sc < bestScore) {
                                    bestScore = sc; bestJ = j; bestEndI = (endI == 0); bestEndJ = (endJ == 0)
                                }
                            }
                        }
                    }
                }
                if (bestJ >= 0) {
                    val pa = if (bestEndI) reverseLine(pts[i]) else pts[i]
                    val pb = if (bestEndJ) pts[bestJ] else reverseLine(pts[bestJ])
                    val dropFirst = hypot(pa[pa.size - 2] - pb[0], pa[pa.size - 1] - pb[1]) < 0.015f
                    pts[i] = if (dropFirst && pb.size > 2) {
                        FloatArray(pa.size + pb.size - 2) { k -> if (k < pa.size) pa[k] else pb[k - pa.size + 2] }
                    } else {
                        FloatArray(pa.size + pb.size) { k -> if (k < pa.size) pa[k] else pb[k - pa.size] }
                    }
                    if (lens[bestJ] > lens[i]) cols[i] = cols[bestJ]
                    active[bestJ] = false
                    refresh(i)
                    extended = true
                }
            }
        }
        return (0 until n).filter { active[it] }.map { pts[it] to cols[it] }
    }

    /** Partitions strokes into 2D connected clusters separated by more than a small seam gap. */
    private fun clusterStrokes(lines: List<Stroke>, whole: Float): IntArray {
        val n = lines.size
        if (n <= 1) return IntArray(n) { 0 }
        val gap = (whole * 0.032f).coerceIn(0.085f, 0.16f)
        val parent = IntArray(n) { it }
        fun find(v: Int): Int {
            var x = v; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x
        }
        for (i in 0 until n) {
            val a = lines[i]
            for (j in i + 1 until n) {
                if (find(i) == find(j)) continue
                val b = lines[j]
                if (a.x1 + gap < b.x0 || b.x1 + gap < a.x0 || a.y1 + gap < b.y0 || b.y1 + gap < a.y0) continue
                val pa = a.line; val pb = b.line
                val stepA = max(1, (pa.size / 2) / 32)
                var near = false
                for (ka in 0 until pa.size / 2 step stepA) {
                    if (pointToStrokeDist(pa[ka * 2], pa[ka * 2 + 1], pb).first <= gap) { near = true; break }
                }
                if (!near) {
                    val stepB = max(1, (pb.size / 2) / 32)
                    for (kb in 0 until pb.size / 2 step stepB) {
                        if (pointToStrokeDist(pb[kb * 2], pb[kb * 2 + 1], pa).first <= gap) { near = true; break }
                    }
                }
                if (near) parent[find(j)] = find(i)
            }
        }
        // Attach small interior marks (like eyes/mouths inside a head outline) to their enclosing cluster.
        val roots = (0 until n).map { find(it) }.distinct()
        val boxOf = HashMap<Int, FloatArray>(roots.size)
        for (r in roots) {
            var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
            for (i in 0 until n) if (find(i) == r) {
                val s = lines[i]
                if (s.x0 < x0) x0 = s.x0; if (s.x1 > x1) x1 = s.x1
                if (s.y0 < y0) y0 = s.y0; if (s.y1 > y1) y1 = s.y1
            }
            boxOf[r] = floatArrayOf(x0, y0, x1, y1)
        }
        for (r in roots) {
            val br = boxOf[r]!!
            val rw = br[2] - br[0]; val rh = br[3] - br[1]
            val rSize = max(rw, rh)
            for (other in roots) {
                if (other == r) continue
                val bo = boxOf[other]!!
                val ow = bo[2] - bo[0]; val oh = bo[3] - bo[1]
                val oSize = max(ow, oh)
                if (oSize <= rSize * 1.45f) continue
                if (br[0] >= bo[0] + ow * 0.04f && br[2] <= bo[2] - ow * 0.04f &&
                    br[1] >= bo[1] + oh * 0.04f && br[3] <= bo[3] - oh * 0.04f
                ) {
                    parent[find(r)] = find(other)
                    break
                }
            }
        }
        val remap = HashMap<Int, Int>()
        return IntArray(n) { i -> remap.getOrPut(find(i)) { remap.size } }
    }

    /**
     * Detects horizontal baseline-aligned sequences of sparse calligraphic glyphs (letters/digits)
     * so they stay crisp hollow strokes rather than filled blobs or bridged bars.
     */
    private fun findGlyphClusters(
        lines: List<Stroke>,
        clusterStrokesMap: Array<ArrayList<Int>>,
        whole: Float,
        cancel: CancelCheck,
    ): Set<Int> {
        if (clusterStrokesMap.size < 2) return emptySet()
        class Cand(
            val cid: Int,
            val x0: Float, val y0: Float, val x1: Float, val y1: Float,
            val spanX: Float, val spanY: Float, val midX: Float,
            val isOpen: Boolean,
        )
        val cands = ArrayList<Cand>()
        for (cid in clusterStrokesMap.indices) {
            val idxs = clusterStrokesMap[cid]
            if (idxs.isEmpty() || idxs.size > 10) continue
            val x0 = idxs.minOf { lines[it].x0 }; val x1 = idxs.maxOf { lines[it].x1 }
            val y0 = idxs.minOf { lines[it].y0 }; val y1 = idxs.maxOf { lines[it].y1 }
            val spanX = x1 - x0; val spanY = y1 - y0
            if (spanY < max(0.24f, whole * 0.11f)) continue
            if (spanX > spanY * 1.38f) continue
            val totalLen = idxs.sumOf { lines[it].length.toDouble() }.toFloat()
            if (totalLen > spanY * 6.5f) continue
            val subStrokes = idxs.map { lines[it] }
            if (countCrossings(subStrokes, minSeg = 0.14f, cancel = cancel) > 4) continue
            // Simplify before counting corners so hand tremor / pixel jitter never inflates a letter's corner count.
            val cornerTol = max(0.055f, spanY * 0.05f)
            val corners = idxs.sumOf { countSharpCorners(simplify(lines[it].line, cornerTol), 0f) }
            if (corners > 7) continue
            val hasIsolatedInterior = idxs.size >= 2 && idxs.any { si ->
                val s = lines[si]
                (s.size >= 0.06f || s.length >= 0.08f) &&
                    s.size < min(spanX, spanY) * 0.36f &&
                    s.x0 > x0 + spanX * 0.10f && s.x1 < x1 - spanX * 0.10f &&
                    s.y0 > y0 + spanY * 0.10f && s.y1 < y1 - spanY * 0.10f &&
                    idxs.none { oi -> oi != si && touchesAnyPair(lines[si], lines[oi], 0.08f) }
            }
            if (hasIsolatedInterior) continue
            // Check if this glyph has an open stroke or is only closed loops.
            val allClosed = idxs.all { lines[it].closed }
            cands += Cand(cid, x0, y0, x1, y1, spanX, spanY, (x0 + x1) * 0.5f, !allClosed)
        }
        if (cands.size < 2) return emptySet()
        cands.sortBy { it.midX }

        val glyphSet = HashSet<Int>()
        var i = 0
        while (i < cands.size) {
            val chain = ArrayList<Cand>()
            chain += cands[i]
            var j = i + 1
            while (j < cands.size) {
                val prev = chain.last()
                val cur = cands[j]
                val hMin = min(prev.spanY, cur.spanY)
                val hMax = max(prev.spanY, cur.spanY)
                val yOv = min(prev.y1, cur.y1) - max(prev.y0, cur.y0)
                val xGap = cur.x0 - prev.x1
                val minW = min(prev.spanX, cur.spanX).coerceAtLeast(0.05f)
                val aligned = (hMin / hMax) >= 0.45f &&
                    yOv >= hMax * 0.45f &&
                    xGap >= -minW * 0.22f &&
                    xGap <= hMax * 1.15f
                if (aligned) {
                    chain += cur
                    j++
                } else break
            }
            if (chain.size >= 2) {
                val hasOpen = chain.any { it.isOpen }
                val allUprightRings = chain.all { it.spanY >= it.spanX * 1.04f }
                if (hasOpen || allUprightRings) {
                    for (c in chain) glyphSet += c.cid
                }
            }
            i = j
        }
        return glyphSet
    }

    private fun touchesAnyPair(a: Stroke, b: Stroke, margin: Float): Boolean {
        if (a.x1 + margin < b.x0 || b.x1 + margin < a.x0 || a.y1 + margin < b.y0 || b.y1 + margin < a.y0) return false
        for (k in a.line.indices step 2) {
            if (pointToStrokeDist(a.line[k], a.line[k + 1], b.line).first < margin) return true
        }
        return false
    }

    // ---------- Grid gap closing, flood-fill & soft interior fill ----------

    private fun buildRegionGrid(
        lines: List<Stroke>,
        wallIndices: List<Int>,
        clusterId: IntArray,
        minX: Float,
        maxX: Float,
        minY: Float,
        maxY: Float,
        width: Float,
        height: Float,
        whole: Float,
        cancel: CancelCheck,
    ): RegionGrid {
        val step = max(0.036f, max(width, height) / 112f)
        val pad = step * 3f
        val x0 = minX - pad
        val y0 = minY - pad
        val nx = (ceil((maxX + pad - x0) / step).toInt() + 1).coerceIn(8, 130)
        val ny = (ceil((maxY + pad - y0) / step).toInt() + 1).coerceIn(8, 130)
        val wall = BooleanArray(nx * ny)

        fun rasterizeSeg(ax: Float, ay: Float, bx: Float, by: Float) {
            val dist = hypot(bx - ax, by - ay)
            val steps = max(1, ceil(dist / (step * 0.42f)).toInt())
            for (k in 0..steps) {
                val t = k / steps.toFloat()
                val gx = ((ax + (bx - ax) * t - x0) / step).toInt().coerceIn(1, nx - 2)
                val gy = ((ay + (by - ay) * t - y0) / step).toInt().coerceIn(1, ny - 2)
                wall[gx + nx * gy] = true
            }
        }

        for (i in wallIndices) {
            val p = lines[i].line
            for (k in 0 until p.size - 2 step 2) rasterizeSeg(p[k], p[k + 1], p[k + 2], p[k + 3])
            if (lines[i].closed && p.size >= 4) rasterizeSeg(p[p.size - 2], p[p.size - 1], p[0], p[1])
        }

        // Close small gaps between open endpoints that belong to an outline without bridging parallel hanging limbs.
        val gapLimit = (whole * 0.14f).coerceIn(0.22f, 0.52f)
        val sealDist = step * 1.75f
        val lowBand = minY + height * 0.24f
        class Endpoint(val strokeIdx: Int, val atStart: Boolean, val x: Float, val y: Float, val tx: Float, val ty: Float)
        val endpoints = ArrayList<Endpoint>()
        for (i in wallIndices) {
            val s = lines[i]
            if (s.closed || s.line.size < 4) continue
            val p = s.line
            val tStart = endpointTangent(p, atStart = true)
            val tEnd = endpointTangent(p, atStart = false)
            endpoints += Endpoint(i, true, p[0], p[1], tStart.first, tStart.second)
            endpoints += Endpoint(i, false, p[p.size - 2], p[p.size - 1], tEnd.first, tEnd.second)
        }

        // Per-cluster bounding boxes so overlapping halves of one nearly-closed outline can still close,
        // while disjoint separate objects (e.g. mountain + sun, two drawings) stay strictly separate.
        val clusterCount = (clusterId.maxOrNull() ?: -1) + 1
        val cX0 = FloatArray(clusterCount) { Float.MAX_VALUE }
        val cY0 = FloatArray(clusterCount) { Float.MAX_VALUE }
        val cX1 = FloatArray(clusterCount) { -Float.MAX_VALUE }
        val cY1 = FloatArray(clusterCount) { -Float.MAX_VALUE }
        for (i in wallIndices) {
            val c = clusterId[i]; val s = lines[i]
            if (s.x0 < cX0[c]) cX0[c] = s.x0; if (s.x1 > cX1[c]) cX1[c] = s.x1
            if (s.y0 < cY0[c]) cY0[c] = s.y0; if (s.y1 > cY1[c]) cY1[c] = s.y1
        }
        fun clustersCanClose(a: Int, b: Int): Boolean {
            if (a == b) return true
            val pad = 0.16f
            return cX1[a] + pad >= cX0[b] && cX1[b] + pad >= cX0[a] &&
                cY1[a] + pad >= cY0[b] && cY1[b] + pad >= cY0[a]
        }

        val bridgedEnds = HashSet<Int>()
        val closedBridges = ArrayList<FloatArray>()
        val junctionTol = max(sealDist * 1.5f, 0.11f)
        fun isLimbTip(ep: Endpoint): Boolean {
            val s = lines[ep.strokeIdx]
            val p = s.line
            val ox = if (ep.atStart) p[p.size - 2] else p[0]
            val oy = if (ep.atStart) p[p.size - 1] else p[1]
            val chord = hypot(ep.x - ox, ep.y - oy)
            if (chord / max(s.length, 1e-4f) <= 0.62f) return false
            val outward = (ep.x - ox) * ep.tx + (ep.y - oy) * ep.ty
            if (outward <= chord * 0.25f) return false
            val epCluster = clusterId[ep.strokeIdx]
            for (j in wallIndices) {
                if (j == ep.strokeIdx || clusterId[j] != epCluster) continue
                if (pointToStrokeDist(ox, oy, lines[j].line).first <= junctionTol) return true
            }
            return false
        }

        for ((epIdx, ep) in endpoints.withIndex()) {
            cancel.check()
            val s = lines[ep.strokeIdx]
            val epCluster = clusterId[ep.strokeIdx]
            // First seal any 1-cell junction/raster gap (<= sealDist) within the same cluster so flood-fill cannot leak.
            var nearestOtherD = Float.MAX_VALUE
            var nearestOtherX = Float.NaN; var nearestOtherY = Float.NaN
            for (j in wallIndices) if (j != ep.strokeIdx && clusterId[j] == epCluster) {
                val (d, qx, qy) = pointToStrokeDist(ep.x, ep.y, lines[j].line)
                if (d < nearestOtherD) { nearestOtherD = d; nearestOtherX = qx; nearestOtherY = qy }
            }
            if (nearestOtherD <= sealDist) {
                bridgedEnds += epIdx
                if (nearestOtherD > step * 0.35f && nearestOtherX.isFinite()) {
                    rasterizeSeg(ep.x, ep.y, nearestOtherX, nearestOtherY)
                    closedBridges += floatArrayOf(ep.x, ep.y, nearestOtherX, nearestOtherY)
                }
                continue
            }
            if (s.length < 0.14f) continue
            // Never bridge a downward-pointing ground-level tip across to a neighbouring limb.
            if (ep.ty < -0.45f && ep.y < lowBand) continue
            val epIsLimb = isLimbTip(ep)

            val maxGap = min(gapLimit, s.length * 0.85f)
            var bestD = maxGap
            var bestX = Float.NaN; var bestY = Float.NaN
            var bestOtherIdx = -1

            // 1. Check other open endpoints (same cluster, or overlapping halves of one nearly-closed outline).
            for ((otherIdx, other) in endpoints.withIndex()) {
                if (other === ep) continue
                val sameCluster = clusterId[other.strokeIdx] == epCluster
                if (!sameCluster && !clustersCanClose(epCluster, clusterId[other.strokeIdx])) continue
                if (other.ty < -0.45f && other.y < lowBand) continue
                val d = hypot(other.x - ep.x, other.y - ep.y)
                if (d >= bestD || d < 1e-4f) continue
                if (!sameCluster && d > 0.36f) continue
                if (other.strokeIdx == ep.strokeIdx && s.length < d * 2.1f) continue
                val ux = (other.x - ep.x) / d; val uy = (other.y - ep.y) / d
                val sameDir = ep.tx * other.tx + ep.ty * other.ty
                val aimedA = ep.tx * ux + ep.ty * uy
                val aimedB = -(other.tx * ux + other.ty * uy)
                if (sameDir > 0.35f) continue
                val ok = if (epIsLimb && isLimbTip(other)) {
                    // Two free limb tips never close across the space between them unless aiming straight head-on.
                    sameDir < -0.15f && aimedA > 0.45f && aimedB > 0.45f
                } else if (sameCluster) {
                    sameDir < 0.35f && aimedA > -0.05f && aimedB > -0.05f
                } else {
                    sameDir < 0.35f && aimedA > 0.15f && aimedB > 0.15f
                }
                if (ok) { bestD = d; bestX = other.x; bestY = other.y; bestOtherIdx = otherIdx }
            }

            // 2. Check nearest interior point on another wall stroke (same cluster, or overlapping outline half).
            val otherEndX = if (ep.atStart) s.line[s.line.size - 2] else s.line[0]
            val otherEndY = if (ep.atStart) s.line[s.line.size - 1] else s.line[1]
            val chordRatio = hypot(ep.x - otherEndX, ep.y - otherEndY) / max(s.length, 1e-4f)
            for (j in wallIndices) {
                if (j == ep.strokeIdx) continue
                val sameCluster = clusterId[j] == epCluster
                if (!sameCluster && !clustersCanClose(epCluster, clusterId[j])) continue
                val (d, qx, qy) = pointToStrokeDist(ep.x, ep.y, lines[j].line)
                if (d >= bestD || d < 1e-4f) continue
                if (!sameCluster && d > 0.30f) continue
                val otherTouchesSame = pointToStrokeDist(otherEndX, otherEndY, lines[j].line).first < 0.08f
                if (otherTouchesSame && chordRatio > 0.78f && d > 0.08f) continue
                val ux = (qx - ep.x) / d; val uy = (qy - ep.y) / d
                val aimed = ep.tx * ux + ep.ty * uy
                if (epIsLimb && aimed < 0.50f && isStrokeParallelAt(lines[j].line, qx, qy, ep.tx, ep.ty)) continue
                if (aimed > (if (sameCluster) 0.05f else 0.20f)) { bestD = d; bestX = qx; bestY = qy; bestOtherIdx = -1 }
            }

            if (bestX.isFinite()) {
                rasterizeSeg(ep.x, ep.y, bestX, bestY)
                closedBridges += floatArrayOf(ep.x, ep.y, bestX, bestY)
                bridgedEnds += epIdx
                if (bestOtherIdx >= 0) bridgedEnds += bestOtherIdx
            }
        }

        // 4-connected BFS flood-fill from border to mark all exterior cells.
        val outside = BooleanArray(nx * ny)
        val queue = IntArray(nx * ny)
        var head = 0; var tail = 0
        fun push(idx: Int) {
            if (!outside[idx] && !wall[idx]) { outside[idx] = true; queue[tail++] = idx }
        }
        for (x in 0 until nx) { push(x); push(x + nx * (ny - 1)) }
        for (y in 0 until ny) { push(y * nx); push(nx - 1 + y * nx) }
        while (head < tail) {
            val c = queue[head++]
            val cx = c % nx; val cy = c / nx
            if (cx > 0) push(c - 1)
            if (cx < nx - 1) push(c + 1)
            if (cy > 0) push(c - nx)
            if (cy < ny - 1) push(c + nx)
        }

        // Build a wall mask for morphological closing that excludes open hanging limb tails (lines that only meet
        // the body at one end and point out into open space), so space between limbs never fuses into an interior,
        // while gapped outline arcs whose ends face another wall across the gap still close cleanly.
        val wideR = (min(nx, ny) * 0.11f).toInt().coerceIn(5, 7)
        val gapReach = max(gapLimit * 1.45f, wideR * step * 2.5f)
        val morphWall = BooleanArray(nx * ny)
        fun rasterizeMorph(ax: Float, ay: Float, bx: Float, by: Float) {
            val dist = hypot(bx - ax, by - ay)
            val steps = max(1, ceil(dist / (step * 0.42f)).toInt())
            for (k in 0..steps) {
                val t = k / steps.toFloat()
                val gx = ((ax + (bx - ax) * t - x0) / step).toInt().coerceIn(1, nx - 2)
                val gy = ((ay + (by - ay) * t - y0) / step).toInt().coerceIn(1, ny - 2)
                morphWall[gx + nx * gy] = true
            }
        }
        val endIdxOf = HashMap<Long, Int>(endpoints.size * 2)
        for ((epIdx, ep) in endpoints.withIndex()) {
            endIdxOf[(ep.strokeIdx.toLong() shl 1) or (if (ep.atStart) 0L else 1L)] = epIdx
        }
        fun touchesOtherWall(si: Int, x: Float, y: Float): Boolean {
            val cid = clusterId[si]
            for (j in wallIndices) {
                if (j == si || clusterId[j] != cid) continue
                if (pointToStrokeDist(x, y, lines[j].line).first <= junctionTol) return true
            }
            return false
        }
        fun isOutlineGapEnd(si: Int, ep: Endpoint, tailDy: Float): Boolean {
            // A downward-pointing foot tip at the bottom of the drawing points into ground space, not an outline gap.
            if (ep.y < lowBand && tailDy < -0.55f && ep.ty < -0.25f) return false
            // 1. Another non-parallel open endpoint nearby (e.g. a 90-deg corner or opposing gap of a broken outline).
            for (other in endpoints) {
                if (other === ep) continue
                val d = hypot(other.x - ep.x, other.y - ep.y)
                if (d <= sealDist || d > gapReach) continue
                val sameDir = ep.tx * other.tx + ep.ty * other.ty
                if (sameDir < 0.35f) return true
            }
            // 2. Another wall segment lying ahead of this endpoint across a closing gap.
            for (j in wallIndices) {
                if (j == si) continue
                val (d, qx, qy) = pointToStrokeDist(ep.x, ep.y, lines[j].line)
                if (d <= sealDist || d > gapReach) continue
                val aim = ((qx - ep.x) * ep.tx + (qy - ep.y) * ep.ty) / d
                if (aim > 0.30f) return true
            }
            return false
        }
        for (i in wallIndices) {
            val s = lines[i]
            val p = s.line
            val pts = p.size / 2
            if (pts < 2) continue
            var startPt = 0
            var endPt = pts - 1
            if (!s.closed) {
                val startKey = (i.toLong() shl 1)
                val endKey = startKey or 1L
                val startEp = endIdxOf[startKey]?.takeIf { it !in bridgedEnds }?.let { endpoints[it] }
                val endEp = endIdxOf[endKey]?.takeIf { it !in bridgedEnds }?.let { endpoints[it] }
                if (startEp != null) {
                    var arc = 0f
                    var jIdx = -1
                    for (k in 1 until pts) {
                        arc += hypot(p[k * 2] - p[(k - 1) * 2], p[k * 2 + 1] - p[(k - 1) * 2 + 1])
                        if (touchesOtherWall(i, p[k * 2], p[k * 2 + 1])) { jIdx = k; break }
                    }
                    if (jIdx > 0) {
                        val dx = p[0] - p[jIdx * 2]; val dy = p[1] - p[jIdx * 2 + 1]
                        val chord = hypot(dx, dy)
                        val tailDy = dy / max(chord, 1e-4f)
                        if (chord / max(arc, 1e-4f) > 0.58f && !isOutlineGapEnd(i, startEp, tailDy)) {
                            startPt = jIdx
                        }
                    }
                }
                if (endEp != null && startPt < endPt) {
                    var arc = 0f
                    var jIdx = -1
                    for (k in pts - 2 downTo startPt) {
                        arc += hypot(p[k * 2] - p[(k + 1) * 2], p[k * 2 + 1] - p[(k + 1) * 2 + 1])
                        if (touchesOtherWall(i, p[k * 2], p[k * 2 + 1])) { jIdx = k; break }
                    }
                    if (jIdx in startPt until pts - 1) {
                        val dx = p[(pts - 1) * 2] - p[jIdx * 2]; val dy = p[(pts - 1) * 2 + 1] - p[jIdx * 2 + 1]
                        val chord = hypot(dx, dy)
                        val tailDy = dy / max(chord, 1e-4f)
                        if (chord / max(arc, 1e-4f) > 0.58f && !isOutlineGapEnd(i, endEp, tailDy)) {
                            endPt = jIdx
                        }
                    }
                }
            }
            for (k in startPt until endPt) rasterizeMorph(p[k * 2], p[k * 2 + 1], p[(k + 1) * 2], p[(k + 1) * 2 + 1])
            if (s.closed && p.size >= 4) rasterizeMorph(p[p.size - 2], p[p.size - 1], p[0], p[1])
        }
        for (b in closedBridges) rasterizeMorph(b[0], b[1], b[2], b[3])

        // Scale-aware morphological closing on morphWall (body outlines without hanging limbs):
        // Pass 1 (r = 3 cells): closes small hand gaps in outlines without filling V-notches between limbs.
        // Pass 2 (r = 5..7 cells): closes wider outline openings only when the enclosed body is much larger than the gap.
        fun morphologicalFill(closeR: Int, minAreaFrac: Float, minSpanOverGap: Float, minWallRatio: Float) {
            val closedWall = BooleanArray(nx * ny)
            for (y in 0 until ny) for (x in 0 until nx) {
                if (!morphWall[x + nx * y]) continue
                val y0c = max(0, y - closeR); val y1c = min(ny - 1, y + closeR)
                val x0c = max(0, x - closeR); val x1c = min(nx - 1, x + closeR)
                for (yy in y0c..y1c) {
                    val dy = yy - y
                    for (xx in x0c..x1c) {
                        val dx = xx - x
                        if (dx * dx + dy * dy <= closeR * closeR + 1) closedWall[xx + nx * yy] = true
                    }
                }
            }
            val outsideClosed = BooleanArray(nx * ny)
            head = 0; tail = 0
            fun pushC(idx: Int) {
                if (!outsideClosed[idx] && !closedWall[idx]) { outsideClosed[idx] = true; queue[tail++] = idx }
            }
            for (x in 0 until nx) { pushC(x); pushC(x + nx * (ny - 1)) }
            for (y in 0 until ny) { pushC(y * nx); pushC(nx - 1 + y * nx) }
            while (head < tail) {
                val c = queue[head++]
                val cx = c % nx; val cy = c / nx
                if (cx > 0) pushC(c - 1)
                if (cx < nx - 1) pushC(c + 1)
                if (cy > 0) pushC(c - nx)
                if (cy < ny - 1) pushC(c + nx)
            }
            val morphInside = BooleanArray(nx * ny)
            val depthBfs = IntArray(nx * ny) { -1 }
            head = 0; tail = 0
            for (i in morphInside.indices) {
                if (!outsideClosed[i] && !closedWall[i]) {
                    morphInside[i] = true; depthBfs[i] = 0; queue[tail++] = i
                }
            }
            val maxGrow = closeR * 2
            while (head < tail) {
                val c = queue[head++]
                val d0 = depthBfs[c]
                if (d0 >= maxGrow) continue
                val cx = c % nx; val cy = c / nx
                fun grow(nb: Int) {
                    if (!wall[nb] && !outsideClosed[nb] && depthBfs[nb] < 0) {
                        morphInside[nb] = true; depthBfs[nb] = d0 + 1; queue[tail++] = nb
                    }
                }
                if (cx > 0) grow(c - 1)
                if (cx < nx - 1) grow(c + 1)
                if (cy > 0) grow(c - nx)
                if (cy < ny - 1) grow(c + nx)
            }
            // Filter every closed cavity component: require genuine wall enclosure and size, never open notches.
            val seen = BooleanArray(nx * ny)
            val cellsBuf = IntArray(nx * ny)
            val gapSpan = 2f * closeR * step
            val minArea = max(0.035f, minAreaFrac * width * height)
            for (i in morphInside.indices) {
                if (!morphInside[i] || seen[i]) continue
                var h2 = 0; var t2 = 0
                seen[i] = true; cellsBuf[t2++] = i
                var bx0 = nx; var bx1 = 0; var by0 = ny; var by1 = 0
                var wallBorder = 0; var openBorder = 0
                while (h2 < t2) {
                    val c = cellsBuf[h2++]
                    val cx = c % nx; val cy = c / nx
                    if (cx < bx0) bx0 = cx; if (cx > bx1) bx1 = cx
                    if (cy < by0) by0 = cy; if (cy > by1) by1 = cy
                    fun checkNb(nb: Int) {
                        when {
                            morphInside[nb] -> if (!seen[nb]) { seen[nb] = true; cellsBuf[t2++] = nb }
                            wall[nb] -> wallBorder++
                            outsideClosed[nb] -> openBorder++
                        }
                    }
                    if (cx > 0) checkNb(c - 1)
                    if (cx < nx - 1) checkNb(c + 1)
                    if (cy > 0) checkNb(c - nx)
                    if (cy < ny - 1) checkNb(c + nx)
                }
                val area = t2 * step * step
                val span = max(bx1 - bx0 + 1, by1 - by0 + 1) * step
                val enclosed = openBorder == 0 || wallBorder >= openBorder * minWallRatio
                if (area >= minArea && span >= gapSpan * minSpanOverGap && enclosed) {
                    for (k in 0 until t2) outside[cellsBuf[k]] = false
                }
            }
        }
        morphologicalFill(closeR = 3, minAreaFrac = 0f, minSpanOverGap = 0f, minWallRatio = 0.75f)
        morphologicalFill(closeR = wideR, minAreaFrac = 0.105f, minSpanOverGap = 2.0f, minWallRatio = 1.2f)

        // Internal walls flanked on all sides by non-outside dissolve into the smooth interior body.
        val insideMask = BooleanArray(nx * ny)
        for (y in 1 until ny - 1) for (x in 1 until nx - 1) {
            val c = x + nx * y
            if (outside[c]) continue
            if (!wall[c]) {
                insideMask[c] = true
            } else if (!outside[c - 1] && !outside[c + 1] && !outside[c - nx] && !outside[c + nx]) {
                insideMask[c] = true
            }
        }

        // Two-pass Chamfer distance transform inside insideMask.
        val dist = FloatArray(nx * ny) { if (insideMask[it]) 1e6f else 0f }
        for (y in 1 until ny - 1) for (x in 1 until nx - 1) {
            val c = x + nx * y
            if (!insideMask[c]) continue
            dist[c] = minOf(dist[c], dist[c - 1] + step, dist[c - nx] + step, dist[c - nx - 1] + step * 1.414f, dist[c - nx + 1] + step * 1.414f)
        }
        for (y in ny - 2 downTo 1) for (x in nx - 2 downTo 1) {
            val c = x + nx * y
            if (!insideMask[c]) continue
            dist[c] = minOf(dist[c], dist[c + 1] + step, dist[c + nx] + step, dist[c + nx + 1] + step * 1.414f, dist[c + nx - 1] + step * 1.414f)
        }

        // Connected components of insideMask, plus raw pocket count (separated by walls) for scribble detection.
        val comp = IntArray(nx * ny) { -1 }
        val maxList = ArrayList<Float>()
        val areaList = ArrayList<Float>()
        for (i in insideMask.indices) {
            if (!insideMask[i] || comp[i] >= 0) continue
            val cid = maxList.size
            var h2 = 0; var t2 = 0
            comp[i] = cid; queue[t2++] = i
            var maxD = 0f; var cells = 0
            while (h2 < t2) {
                val c = queue[h2++]
                cells++
                if (dist[c] > maxD) maxD = dist[c]
                val cx = c % nx; val cy = c / nx
                if (cx > 0 && insideMask[c - 1] && comp[c - 1] < 0) { comp[c - 1] = cid; queue[t2++] = c - 1 }
                if (cx < nx - 1 && insideMask[c + 1] && comp[c + 1] < 0) { comp[c + 1] = cid; queue[t2++] = c + 1 }
                if (cy > 0 && insideMask[c - nx] && comp[c - nx] < 0) { comp[c - nx] = cid; queue[t2++] = c - nx }
                if (cy < ny - 1 && insideMask[c + nx] && comp[c + nx] < 0) { comp[c + nx] = cid; queue[t2++] = c + nx }
            }
            maxList += maxD
            areaList += cells * step * step
        }

        val seenPocket = BooleanArray(nx * ny)
        var pockets = 0
        for (i in insideMask.indices) {
            if (outside[i] || wall[i] || seenPocket[i]) continue
            var h2 = 0; var t2 = 0
            seenPocket[i] = true; queue[t2++] = i
            var cells = 0
            while (h2 < t2) {
                val c = queue[h2++]
                cells++
                val cx = c % nx; val cy = c / nx
                fun visit(nb: Int) { if (!outside[nb] && !wall[nb] && !seenPocket[nb]) { seenPocket[nb] = true; queue[t2++] = nb } }
                if (cx > 0) visit(c - 1)
                if (cx < nx - 1) visit(c + 1)
                if (cy > 0) visit(c - nx)
                if (cy < ny - 1) visit(c + nx)
            }
            if (cells >= 4) pockets++
        }

        return RegionGrid(
            x0, y0, step, nx, ny, wall, outside, insideMask, dist, comp,
            maxList.toFloatArray(), areaList.toFloatArray(), pockets,
        )
    }

    /** Extracts overlapping soft discs covering every significant enclosed interior component, including narrow waists. */
    private fun fillGrid(grid: RegionGrid, width: Float, height: Float, cancel: CancelCheck): List<Disc> {
        val minCompR = 0.075f
        val minNarrow = max(grid.step * 1.0f, 0.045f)
        val minArea = 0.045f
        val maxDepth = max(0.26f, min(width, height) * 0.27f)
        val valid = BooleanArray(grid.compMaxDist.size) { grid.compMaxDist[it] >= minCompR && grid.compArea[it] >= minArea }
        if (valid.none { it }) return emptyList()

        val candidates = ArrayList<Int>()
        for (i in grid.dist.indices) {
            val cid = grid.comp[i]
            if (cid >= 0 && valid[cid] && grid.dist[i] >= minNarrow) candidates += i
        }
        candidates.sortByDescending { grid.dist[it] }

        val covered = BooleanArray(grid.nx * grid.ny)
        val found = ArrayList<Disc>()
        for (i in candidates) {
            if (found.size >= MAX_BALLS) break
            if (covered[i]) continue
            cancel.check()
            val cx = grid.x0 + (i % grid.nx) * grid.step
            val cy = grid.y0 + (i / grid.nx) * grid.step
            val r = max(grid.dist[i], 0.075f)
            val rz = min(r * 0.76f, maxDepth).coerceAtLeast(0.082f)
            found += Disc(cx, cy, r, rz, grid.comp[i])
            val reach = r * 0.88f
            val gx0 = max(0, ((cx - reach - grid.x0) / grid.step).toInt())
            val gx1 = min(grid.nx - 1, ((cx + reach - grid.x0) / grid.step).toInt())
            val gy0 = max(0, ((cy - reach - grid.y0) / grid.step).toInt())
            val gy1 = min(grid.ny - 1, ((cy + reach - grid.y0) / grid.step).toInt())
            for (gy in gy0..gy1) for (gx in gx0..gx1) {
                if (hypot(grid.x0 + gx * grid.step - cx, grid.y0 + gy * grid.step - cy) <= reach) {
                    covered[gx + grid.nx * gy] = true
                }
            }
        }
        return found
    }

    // ---------- Strict eye detection (Law 2) ----------

    private fun findEyes(
        lines: List<Stroke>,
        grid: RegionGrid,
        discs: List<Disc>,
        glyphStrokes: Set<Int>,
        fragmentedInput: Boolean,
        width: Float,
        height: Float,
        whole: Float,
        ground: Float,
    ): List<Int> {
        val angularOuter = isPredominantlyAngular(lines, grid, whole)
        val maxMark = max(0.30f, whole * 0.12f)
        val candidates = ArrayList<Int>()
        for (i in lines.indices) {
            if (i in glyphStrokes) continue
            val s = lines[i]
            if (s.size > maxMark || s.length > max(0.75f, s.size * 3.6f)) continue
            if (s.size > 0.05f) {
                val aspect = max(s.spanX, s.spanY) / max(min(s.spanX, s.spanY), 0.025f)
                if (aspect > 2.3f) continue
            }
            // Must be a dot/short mark or a smooth closed oval/circle (never a triangle/square/diamond or broken contour dash).
            val roundMark = if (s.closed) {
                val perim = s.length + gap(s.line)
                val circ = 4f * PI.toFloat() * abs(area(s.line)) / max(perim * perim, 1e-4f)
                circ >= 0.58f && countSharpCorners(s.line, 0.03f) < 3
            } else {
                !fragmentedInput && s.size <= 0.17f && s.length <= 0.40f
            }
            if (!roundMark) continue

            // Must sit strictly inside a filled region, away from the outer boundary and isolated from other strokes.
            val cid = grid.compAt(s.midX, s.midY)
            if (cid < 0) continue
            val boundaryDist = grid.distAt(s.midX, s.midY)
            if (boundaryDist < max(0.045f, s.size * 0.32f)) continue
            if (touchesAnyOtherStroke(lines, i, max(0.055f, s.size * 0.28f))) continue
            // Must sit in the upper part of the whole drawing.
            if (s.midY < ground + height * 0.43f) continue
            candidates += i
        }
        if (candidates.isEmpty() || candidates.size > 6) return emptyList()

        val high = candidates.sortedByDescending { lines[it].midY }

        // 1. Look for one clean, symmetric, same-sized pair in the same head region.
        var bestPair: Pair<Int, Int>? = null
        var bestScore = Float.MAX_VALUE
        for (aIdx in high.indices) {
            val a = lines[high[aIdx]]
            val compA = grid.compAt(a.midX, a.midY)
            for (bIdx in aIdx + 1 until high.size) {
                val b = lines[high[bIdx]]
                if (grid.compAt(b.midX, b.midY) != compA) continue
                val dx = abs(a.midX - b.midX)
                val dy = abs(a.midY - b.midY)
                if (dx < 0.09f || dx > width * 0.55f) continue
                if (dy > max(0.12f, dx * 0.28f)) continue
                val sMin = min(a.size, b.size); val sMax = max(a.size, b.size)
                if (sMax > max(sMin * 1.85f, 0.07f)) continue
                val midX = (a.midX + b.midX) * 0.5f
                val midY = (a.midY + b.midY) * 0.5f
                if (!segmentInsideComp(grid, a.midX, a.midY, b.midX, b.midY, compA)) continue
                val (lx, rx) = grid.horizontalSpan(midX, midY, compA)
                val localW = (rx - lx).coerceAtLeast(0.1f)
                if (dx > localW * 0.68f) continue
                val centerOff = abs(midX - (lx + rx) * 0.5f) / localW
                if (centerOff > 0.28f) continue
                val score = centerOff + dy / max(dx, 0.1f) - (midY - ground) / height * 0.35f
                if (score < bestScore) { bestScore = score; bestPair = high[aIdx] to high[bIdx] }
            }
        }
        if (bestPair != null) {
            // If many marks exist, accept the pair only if it clearly sits near the top above the rest.
            if (candidates.size > 4) {
                val pairY = (lines[bestPair.first].midY + lines[bestPair.second].midY) * 0.5f
                val othersAbove = candidates.count { it != bestPair.first && it != bestPair.second && lines[it].midY >= pairY - 0.05f }
                if (othersAbove > 0) return emptyList()
            }
            return listOf(bestPair.first, bestPair.second)
        }

        // 2. Single side-profile eye: never on angular/polygonal outer shapes, and only in an upper/end head lobe.
        if (angularOuter || candidates.size > 2) return emptyList()
        val maxDiscR = discs.maxOf { it.r }
        val compBoxX0 = FloatArray(grid.compMaxDist.size) { Float.MAX_VALUE }
        val compBoxX1 = FloatArray(grid.compMaxDist.size) { -Float.MAX_VALUE }
        for (d in discs) {
            if (d.x - d.r < compBoxX0[d.comp]) compBoxX0[d.comp] = d.x - d.r
            if (d.x + d.r > compBoxX1[d.comp]) compBoxX1[d.comp] = d.x + d.r
        }
        for (i in high) {
            val s = lines[i]
            val cid = grid.compAt(s.midX, s.midY)
            val (ly, ry) = grid.verticalSpan(s.midX, s.midY, cid)
            val localH = (ry - ly).coerceAtLeast(0.1f)
            val localRelY = (s.midY - ly) / localH
            if (localRelY < 0.42f) continue
            val localR = grid.distAt(s.midX, s.midY)
            val inSmallLobe = localR < maxDiscR * 0.72f || localH < height * 0.62f
            val cx0 = compBoxX0[cid]; val cx1 = compBoxX1[cid]
            val span = (cx1 - cx0).coerceAtLeast(0.1f)
            val nearEnd = (s.midX - cx0) / span < 0.36f || (cx1 - s.midX) / span < 0.36f
            val elongated = width > height * 1.15f
            if (inSmallLobe || (elongated && nearEnd)) return listOf(i)
        }
        return emptyList()
    }

    /** True when the outer boundary strokes are predominantly straight line segments meeting at crisp corners. */
    private fun isPredominantlyAngular(lines: List<Stroke>, grid: RegionGrid, whole: Float): Boolean {
        var straightLen = 0f
        var outerLen = 0f
        var corners = 0
        for (s in lines) {
            if (s.length < max(0.28f, whole * 0.08f)) continue
            // Measure only strokes that lie on or near the outer boundary.
            val p = s.line
            var onOuter = 0
            val pts = p.size / 2
            for (k in 0 until pts) {
                val gx = grid.gx(p[k * 2]); val gy = grid.gy(p[k * 2 + 1])
                val c = gx + grid.nx * gy
                if (!grid.insideMask[c] || grid.dist[c] < grid.step * 2.2f) onOuter++
            }
            if (onOuter < pts * 0.45f) continue
            val simp = simplify(p, 0.055f)
            val segs = simp.size / 2 - 1
            if (segs <= 0) continue
            outerLen += s.length
            // Long straight segments with sharp turns between them indicate polygonal / geometric contours.
            for (k in 0 until segs) {
                val dx = simp[(k + 1) * 2] - simp[k * 2]
                val dy = simp[(k + 1) * 2 + 1] - simp[k * 2 + 1]
                val segLen = hypot(dx, dy)
                if (segLen >= max(0.32f, whole * 0.09f)) straightLen += segLen
            }
            corners += countSharpCorners(simp, 0.02f)
        }
        return outerLen > 0.5f && corners >= 4 && (straightLen / outerLen) >= 0.72f
    }

    private fun countSharpCorners(line: FloatArray, thinStep: Float): Int {
        val p = if (thinStep > 0f) thin(line, thinStep) else line
        var corners = 0
        var k = 2
        while (k + 3 < p.size) {
            val ax = p[k] - p[k - 2]; val ay = p[k + 1] - p[k - 1]
            val bx = p[k + 2] - p[k]; val by = p[k + 3] - p[k + 1]
            val d = hypot(ax, ay) * hypot(bx, by)
            if (d > 1e-6f && acos(((ax * bx + ay * by) / d).coerceIn(-1f, 1f)) > (PI * 0.34)) {
                corners++
                k += 4
            } else k += 2
        }
        return corners
    }

    private fun touchesAnyOtherStroke(lines: List<Stroke>, idx: Int, margin: Float): Boolean {
        val s = lines[idx]
        for (j in lines.indices) {
            if (j == idx) continue
            val o = lines[j]
            if (s.x1 + margin < o.x0 || o.x1 + margin < s.x0 || s.y1 + margin < o.y0 || o.y1 + margin < s.y0) continue
            for (k in s.line.indices step 2) {
                if (pointToStrokeDist(s.line[k], s.line[k + 1], o.line).first < margin) return true
            }
        }
        return false
    }

    private fun segmentInsideComp(grid: RegionGrid, ax: Float, ay: Float, bx: Float, by: Float, cid: Int): Boolean {
        val steps = max(2, ceil(hypot(bx - ax, by - ay) / grid.step).toInt())
        for (k in 1 until steps) {
            val t = k / steps.toFloat()
            if (grid.compAt(ax + (bx - ax) * t, ay + (by - ay) * t) != cid) return false
        }
        return true
    }

    // ---------- Splitting strokes into exterior appendages vs interior/boundary contours ----------

    /** Extracts contiguous sub-polylines of [line] that lie outside the filled interior discs. */
    private fun exteriorRuns(line: FloatArray, grid: RegionGrid, discs: List<Disc>): List<FloatArray> {
        if (line.size < 4) return emptyList()
        val sampled = resample(line, 0.08f)
        val count = sampled.size / 2
        if (count < 2) return emptyList()
        val ext = BooleanArray(count) { i ->
            val x = sampled[i * 2]; val y = sampled[i * 2 + 1]
            !grid.isInside(x, y) && minDistToDiscs(discs, x, y) > 0.045f
        }
        val runs = ArrayList<FloatArray>()
        var i = 0
        while (i < count) {
            if (!ext[i]) { i++; continue }
            var j = i
            while (j < count && ext[j]) j++
            // Include one neighboring anchor point on each side if available so the branch meets the boundary cleanly.
            val a = max(0, i - 1)
            val b = min(count - 1, j)
            if (b > a) {
                val sub = FloatArray((b - a + 1) * 2) { k -> sampled[(a + k / 2) * 2 + k % 2] }
                if (lengthOf(sub) >= 0.12f) runs += sub
            }
            i = j
        }
        return runs
    }

    /** Boundary runs where discs leave a sharp corner or narrow tip unfilled. */
    private fun uncoveredBoundaryRuns(line: FloatArray, grid: RegionGrid, discs: List<Disc>): List<FloatArray> {
        val count = line.size / 2
        if (count < 3) return emptyList()
        val need = BooleanArray(count) { i ->
            val x = line[i * 2]; val y = line[i * 2 + 1]
            val gx = grid.gx(x); val gy = grid.gy(y)
            val onEdge = !grid.insideMask[gx + grid.nx * gy] || grid.dist[gx + grid.nx * gy] < grid.step * 1.5f
            onEdge && minDistToDiscs(discs, x, y) > 0.032f
        }
        val runs = ArrayList<FloatArray>()
        var i = 0
        while (i < count) {
            if (!need[i]) { i++; continue }
            var j = i
            while (j < count && need[j]) j++
            val a = max(0, i - 1)
            val b = min(count - 1, j)
            if (b > a) {
                val sub = FloatArray((b - a + 1) * 2) { k -> line[(a + k / 2) * 2 + k % 2] }
                if (lengthOf(sub) >= 0.14f) runs += sub
            }
            i = j
        }
        return runs
    }

    /** Extends the body-facing end of an exterior branch slightly into the nearest disc so it fuses cleanly. */
    private fun anchorToBody(run: FloatArray, discs: List<Disc>): FloatArray {
        if (discs.isEmpty() || run.size < 4) return run
        val d0 = minDistToDiscs(discs, run[0], run[1])
        val d1 = minDistToDiscs(discs, run[run.size - 2], run[run.size - 1])
        val ordered = if (d0 <= d1) run else reverseLine(run)
        val x = ordered[0]; val y = ordered[1]
        val joint = discs.minByOrNull { hypot(it.x - x, it.y - y) - it.r } ?: return ordered
        val far = hypot(joint.x - x, joint.y - y)
        if (far > joint.r + 0.12f) return ordered
        val pull = min(far, max(0.08f, far - joint.r * 0.65f))
        if (pull <= 0.01f || far < 1e-4f) return ordered
        val t = (pull / far).coerceIn(0f, 1f)
        return floatArrayOf(x + (joint.x - x) * t, y + (joint.y - y) * t) + ordered
    }

    private fun minDistToDiscs(discs: List<Disc>, x: Float, y: Float): Float {
        var best = Float.MAX_VALUE
        for (d in discs) {
            val v = hypot(d.x - x, d.y - y) - d.r
            if (v < best) best = v
        }
        return best
    }

    private fun maxDistToDiscs(discs: List<Disc>, line: FloatArray): Float {
        var best = -Float.MAX_VALUE
        for (k in line.indices step 2) {
            val v = minDistToDiscs(discs, line[k], line[k + 1])
            if (v > best) best = v
        }
        return best
    }

    private fun isNearInside(grid: RegionGrid, x: Float, y: Float): Boolean {
        val gx = grid.gx(x); val gy = grid.gy(y)
        for (dy in -1..1) for (dx in -1..1) {
            val nx2 = (gx + dx).coerceIn(0, grid.nx - 1)
            val ny2 = (gy + dy).coerceIn(0, grid.ny - 1)
            if (grid.insideMask[nx2 + grid.nx * ny2]) return true
        }
        return false
    }

    private fun reverseLine(p: FloatArray): FloatArray {
        val count = p.size / 2
        return FloatArray(p.size) { p[(count - 1 - it / 2) * 2 + it % 2] }
    }

    // ---------- Geometry helpers ----------

    private fun endpointTangent(p: FloatArray, atStart: Boolean): Pair<Float, Float> {
        val count = p.size / 2
        val ex = if (atStart) p[0] else p[(count - 1) * 2]
        val ey = if (atStart) p[1] else p[(count - 1) * 2 + 1]
        var acc = 0f
        var bx = ex; var by = ey
        if (atStart) {
            for (i in 1 until count) {
                val nx = p[i * 2]; val ny = p[i * 2 + 1]
                acc += hypot(nx - bx, ny - by)
                bx = nx; by = ny
                if (acc >= 0.20f) break
            }
        } else {
            for (i in count - 2 downTo 0) {
                val nx = p[i * 2]; val ny = p[i * 2 + 1]
                acc += hypot(nx - bx, ny - by)
                bx = nx; by = ny
                if (acc >= 0.20f) break
            }
        }
        val dx = ex - bx; val dy = ey - by
        val len = hypot(dx, dy).coerceAtLeast(1e-5f)
        return (dx / len) to (dy / len)
    }

    private fun isStrokeParallelAt(p: FloatArray, qx: Float, qy: Float, tx: Float, ty: Float): Boolean {
        if (p.size < 4) return false
        var bestD = Float.MAX_VALUE; var bestSeg = 0
        for (i in 0 until p.size - 2 step 2) {
            val ax = p[i]; val ay = p[i + 1]
            val dx = p[i + 2] - ax; val dy = p[i + 3] - ay
            val u = (((qx - ax) * dx + (qy - ay) * dy) / max(dx * dx + dy * dy, 1e-12f)).coerceIn(0f, 1f)
            val d = hypot(qx - (ax + dx * u), qy - (ay + dy * u))
            if (d < bestD) { bestD = d; bestSeg = i }
        }
        val dx = p[bestSeg + 2] - p[bestSeg]; val dy = p[bestSeg + 3] - p[bestSeg + 1]
        val len = hypot(dx, dy)
        return len > 1e-4f && abs((dx * tx + dy * ty) / len) > 0.65f
    }

    private fun pointToStrokeDist(x: Float, y: Float, p: FloatArray): Triple<Float, Float, Float> {
        if (p.size == 2) return Triple(hypot(x - p[0], y - p[1]), p[0], p[1])
        var bestD = Float.MAX_VALUE; var bx = p[0]; var by = p[1]
        for (i in 0 until p.size - 2 step 2) {
            val ax = p[i]; val ay = p[i + 1]
            val dx = p[i + 2] - ax; val dy = p[i + 3] - ay
            val u = (((x - ax) * dx + (y - ay) * dy) / max(dx * dx + dy * dy, 1e-12f)).coerceIn(0f, 1f)
            val qx = ax + dx * u; val qy = ay + dy * u
            val d = hypot(x - qx, y - qy)
            if (d < bestD) { bestD = d; bx = qx; by = qy }
        }
        return Triple(bestD, bx, by)
    }

    /** Counts strict interior crossings of structural segments (length >= [minSeg], filtering pixel jitter). */
    private fun countCrossings(lines: List<Stroke>, minSeg: Float, cancel: CancelCheck): Int {
        val simp = lines.map { simplify(it.line, 0.06f) }
        var total = 0
        for (a in simp.indices) {
            cancel.check()
            val pa = simp[a]; val sa = lines[a]
            val nA = pa.size / 2 - 1
            if (nA <= 0) continue
            for (b in a until simp.indices.last + 1) {
                val pb = simp[b]; val sb = lines[b]
                if (a != b && (sa.x1 < sb.x0 || sb.x1 < sa.x0 || sa.y1 < sb.y0 || sb.y1 < sa.y0)) continue
                val nB = pb.size / 2 - 1
                if (nB <= 0) continue
                for (i in 0 until nA) {
                    val ax = pa[i * 2]; val ay = pa[i * 2 + 1]; val bx = pa[i * 2 + 2]; val by = pa[i * 2 + 3]
                    if (hypot(bx - ax, by - ay) < minSeg) continue
                    val jStart = if (a == b) i + 3 else 0
                    for (j in jStart until nB) {
                        val cx = pb[j * 2]; val cy = pb[j * 2 + 1]; val dx = pb[j * 2 + 2]; val dy = pb[j * 2 + 3]
                        if (hypot(dx - cx, dy - cy) < minSeg) continue
                        if (max(ax, bx) < min(cx, dx) || max(cx, dx) < min(ax, bx) || max(ay, by) < min(cy, dy) || max(cy, dy) < min(ay, by)) continue
                        val den = (bx - ax) * (dy - cy) - (by - ay) * (dx - cx)
                        if (abs(den) < 1e-8f) continue
                        val u = ((cx - ax) * (dy - cy) - (cy - ay) * (dx - cx)) / den
                        val v = ((cx - ax) * (by - ay) - (cy - ay) * (bx - ax)) / den
                        if (u > 0.14f && u < 0.86f && v > 0.14f && v < 0.86f) {
                            total++
                            if (total >= 24) return total
                        }
                    }
                }
            }
        }
        return total
    }

    private fun measure(
        lines: List<Stroke>,
        grid: RegionGrid,
        discs: List<Disc>,
        paper: Float,
        w: Float,
        h: Float,
        legs: Int,
        eyes: Int,
    ): Measure {
        var corners = 0
        var length = 0f
        for (s in lines) {
            length += s.length
            if (s.size < 0.45f) continue
            val p = thin(s.line, 0.11f)
            var k = 2
            while (k + 5 < p.size) {
                val ax = p[k] - p[k - 2]; val ay = p[k + 1] - p[k - 1]
                val bx = p[k + 4] - p[k + 2]; val by = p[k + 5] - p[k + 3]
                val d = hypot(ax, ay) * hypot(bx, by)
                if (d > 1e-6f && acos(((ax * bx + ay * by) / d).coerceIn(-1f, 1f)) > PI / 3) {
                    corners++
                    k += 6
                } else k += 2
            }
        }
        val mainArea = grid.compArea.maxOrNull() ?: 0f
        val mainR = grid.compMaxDist.maxOrNull() ?: 0f
        val roundness = if (discs.isNotEmpty() && mainArea > 0.04f) {
            // Ratio of inscribed circle area to total component area: 1 for a perfect circle, low for thin/star shapes.
            (PI.toFloat() * mainR * mainR / mainArea).coerceIn(0f, 1f)
        } else 0f
        return Measure(
            paper = paper.coerceIn(0f, 1f),
            long = ((max(w, h) / min(w, h) - 1.3f) / 2.2f).coerceIn(0f, 1f),
            sharp = (corners / max(length, 2f) * 1.6f).coerceIn(0f, 1f),
            round = ((roundness - 0.35f) / 0.50f).coerceIn(0f, 1f),
            legs = legs,
            eyes = eyes,
        )
    }

    /** Drawn from the front it looks at the person; only a single filled side-profile creature keeps its side view. */
    private fun facesFront(
        m: Measure,
        w: Float,
        h: Float,
        multiCluster: Boolean,
        openOnly: Boolean,
        hasGlyphs: Boolean,
    ): Boolean = when {
        hasGlyphs || multiCluster || openOnly -> true
        m.eyes >= 2 -> true
        m.eyes == 1 -> false
        else -> (w / h) < 1.85f && (m.legs < 3 || (w / h) < 1.25f)
    }

    /** Connects every disconnected solid within the SAME non-glyph cluster; separate clusters stay separate. */
    private fun bridges(
        solids: List<List<FloatArray>>,
        solidCluster: List<Int>,
        glyphClusters: Set<Int>,
        cancel: CancelCheck,
    ): List<Pair<FloatArray, FloatArray>> {
        if (solids.size < 2) return emptyList()
        fun between(a: FloatArray, b: FloatArray) =
            sqrt((a[0] - b[0]).let { it * it } + (a[1] - b[1]).let { it * it } + (a[2] - b[2]).let { it * it }) - a[3] - b[3]
        val byCluster = solids.indices.groupBy { solidCluster[it] }
        val found = ArrayList<Pair<FloatArray, FloatArray>>()
        for ((cid, idxs) in byCluster) {
            if (cid in glyphClusters || idxs.size < 2) continue
            val first = idxs.maxBy { i -> solids[i].sumOf { (it[3] * it[3]).toDouble() } }
            class Way(var gap: Float, var from: FloatArray, var to: FloatArray)
            val open = idxs.filter { it != first }.associateWithTo(LinkedHashMap()) { Way(Float.MAX_VALUE, solids[it][0], solids[first][0]) }
            fun reach(added: List<FloatArray>) {
                for ((i, way) in open) {
                    cancel.check()
                    for (a in solids[i]) for (b in added) {
                        val d = between(a, b)
                        if (d < way.gap) { way.gap = d; way.from = a; way.to = b }
                    }
                }
            }
            reach(solids[first])
            while (open.isNotEmpty()) {
                val next = open.minBy { it.value.gap }
                open.remove(next.key)
                if (next.value.gap > 0.015f) found += next.value.from to next.value.to
                reach(solids[next.key])
            }
        }
        return found
    }

    /** Points no farther apart than [step], so that a line on the skin follows its curve. */
    private fun resample(line: FloatArray, step: Float): FloatArray {
        val out = ArrayList<Float>()
        out += line[0]; out += line[1]
        for (i in 2 until line.size step 2) {
            val count = max(1, (hypot(line[i] - line[i - 2], line[i + 1] - line[i - 1]) / step).toInt())
            for (k in 1..count) {
                out += line[i - 2] + (line[i] - line[i - 2]) * k / count
                out += line[i - 1] + (line[i + 1] - line[i - 1]) * k / count
            }
        }
        return out.toFloatArray()
    }

    /** The size it stands at, in metres: a small drawing is a small being. */
    fun stature(paper: Float): Float = 0.5f + 2.6f * paper.coerceIn(0f, 1f)

    private class LocalPalette(val tintHex: Int, val accentHex: Int, val irisHex: Int)

    /** SplitMix64 bit-mix so nearby or short-hash seeds spread evenly across the mineral palette. */
    private fun mixSeed(seed: Long): Int {
        var z = seed + -7046029254386353131L
        z = (z xor (z ushr 30)) * -4658895280553007687L
        z = (z xor (z ushr 27)) * -7723592293110778485L
        z = z xor (z ushr 31)
        return (z ushr 33).toInt() and 0x7fffffff
    }

    private fun resolvePalette(lengths: List<Float>, colors: List<Int>, seed: Long): LocalPalette {
        val pick = mixSeed(seed)
        val weighted = HashMap<Int, Float>()
        for (i in lengths.indices) {
            val c = colors.getOrElse(i) { -1 }
            if (c < 0) continue
            val clean = refineUserColor(c)
            weighted[clean] = (weighted[clean] ?: 0f) + max(lengths[i], 0.12f)
        }
        if (weighted.isNotEmpty()) {
            val ranked = weighted.entries.sortedByDescending { it.value }.map { it.key }
            val tint = ranked.first()
            val accent = ranked.drop(1).firstOrNull { colorDistance(it, tint) > 0.16f } ?: partnerAccent(tint)
            val iris = partnerIris(tint)
            return LocalPalette(tint, accent, iris)
        }
        val (tHex, aHex, iHex) = SKINS[pick % SKINS.size]
        return LocalPalette(tHex, aHex, iHex)
    }

    /** Keeps pure dark ink or user pigments light, luminous and readable under painterly light. */
    private fun refineUserColor(rgb: Int): Int {
        val r = ((rgb shr 16) and 0xFF) / 255f
        val g = ((rgb shr 8) and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f
        val lum = r * 0.299f + g * 0.587f + b * 0.114f
        if (lum < 0.18f) return 0x6a86a4
        if (lum < 0.40f) {
            val lift = ((0.42f - lum) / 0.24f).coerceIn(0f, 0.38f)
            val nr = ((r + (0.95f - r) * lift) * 255f).toInt().coerceIn(0, 255)
            val ng = ((g + (0.92f - g) * lift) * 255f).toInt().coerceIn(0, 255)
            val nb = ((b + (0.86f - b) * lift) * 255f).toInt().coerceIn(0, 255)
            return (nr shl 16) or (ng shl 8) or nb
        }
        return rgb and 0xFFFFFF
    }

    private fun partnerAccent(tint: Int): Int {
        val r = ((tint shr 16) and 0xFF) / 255f
        val g = ((tint shr 8) and 0xFF) / 255f
        val b = (rgbBlue(tint)) / 255f
        val lum = r * 0.299f + g * 0.587f + b * 0.114f
        return if (lum > 0.72f) 0x568b86 else 0xf6eed8
    }

    private fun rgbBlue(rgb: Int): Int = rgb and 0xFF

    private fun partnerIris(tint: Int): Int {
        val r = ((tint shr 16) and 0xFF) / 255f
        val b = (tint and 0xFF) / 255f
        return if (r > b + 0.18f) 0x2d7e6b else 0xd4902a
    }

    private fun colorDistance(a: Int, b: Int): Float {
        val dr = (((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) / 255f
        val dg = (((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) / 255f
        val db = ((a and 0xFF) - (b and 0xFF)) / 255f
        return sqrt(dr * dr + dg * dg + db * db)
    }

    private fun hex(rgb: Int): String = String.format(Locale.ROOT, "#%06x", rgb and 0xFFFFFF)

    private fun write(
        m: Measure,
        seed: Long,
        parts: List<String>,
        details: List<String>,
        palette: LocalPalette,
        openOnly: Boolean,
        scribble: Boolean,
        front: Boolean,
        asObject: Boolean,
        bellyRaised: Boolean,
    ): String {
        val pick = mixSeed(seed)
        val small = m.paper < 0.25f
        val fear = 0.15f + 0.65f * m.sharp + if (small) 0.15f else 0f
        val curiosity = 0.45f + 0.3f * m.long + if (small) 0.15f else 0f
        val anger = 0.05f + 0.5f * m.sharp * m.paper
        val play = 0.3f + 0.45f * m.round + if (small) 0.15f else 0f
        val mood = when {
            m.sharp > 0.45f -> "nervous and quick"
            m.round > 0.5f -> "calm and gentle"
            m.long > 0.4f -> "curious and flowing"
            small -> "shy and playful"
            else -> "curious"
        }
        val tempo = 0.75f + 0.8f * m.sharp + if (small) 0.3f else 0f
        val motion = when {
            asObject -> """"carry":"float","wave":0.06,"spring":0.16,"squash":0.08,"pulse":0.18"""
            m.legs > 0 -> """"carry":"ground","wave":0.08,"order":"alternate","spring":0.1,"squash":0.22"""
            bellyRaised -> """"carry":"float","wave":0.22,"spring":0.18,"squash":0.24,"pulse":0.32"""
            m.long > 0.35f -> """"carry":"ground","wave":0.6,"wave_axis":"side","spring":0.2,"squash":0.2,"stride":0.5"""
            m.round > 0.35f -> """"carry":"ground","wave":0,"order":"together","spring":0.75,"squash":0.55,"stride":0.45"""
            else -> """"carry":"float","wave":0.3,"spring":0.2,"squash":0.4,"pulse":0.5"""
        }
        val family = when {
            m.sharp > 0.45f -> "chirp"
            small -> "squeak"
            m.round > 0.5f -> "bell"
            m.long > 0.4f -> "water"
            else -> "string"
        }
        val tint = hex(palette.tintHex)
        val accent = hex(palette.accentHex)
        val material = when {
            scribble || openOnly -> "paper"
            m.round > 0.55f -> "shell"
            else -> "soft"
        }
        // Keep the wash calm so the lighter belly and the person's own fine ink lines stay clear.
        val pattern = if (scribble || openOnly) "none" else "clouds"
        val dark = 0.03f
        val idle = if (m.round > 0.5f) "swell" else "sway"
        val touch = if (m.sharp > 0.45f) """{"do":"shrink"},{"do":"hop"}""" else """{"do":"swell"},{"do":"spin"}"""
        val first = if (small) "Small" else listOf("Quiet", "Warm", "Young", "Kind")[pick % 4]
        val name = first + " " + when {
            m.sharp > 0.45f -> "Thorn"
            m.long > 0.4f -> "Stream"
            m.round > 0.5f -> "Pebble"
            m.legs > 0 -> "Walker"
            else -> "Spirit"
        }
        val kind = if (asObject) "object" else "creature"
        return """{"name":"$name","story":"Your own lines, awake.","kind":"$kind","dist":7,"legs":${m.legs},""" +
            """"rest":true,"skin":{"pattern":"$pattern","tint":"$tint","accent":"$accent","dark":${n(dark)}},""" +
            """"parts":[${parts.joinToString(",")}],"details":[${details.joinToString(",")}],""" +
            """"nature":{"temper":"${if (fear > 0.5f) "shy" else if (play > 0.55f) "friendly" else "calm"}"},""" +
            """"life":{"mood":"$mood","front":$front,"stature":${n(stature(m.paper))},"material":"$material",""" +
            """"motion":{$motion,"tempo":${n(tempo)}},""" +
            """"voice":{"family":"$family","pitch":${n(0.6f - 1.2f * m.paper)}},""" +
            """"temper":{"fear":${n(fear)},"curiosity":${n(curiosity)},"anger":${n(anger)},"play":${n(play)}},""" +
            """"idle":[{"do":"look"},{"do":"$idle","strength":0.5,"secs":1.4}],""" +
            """"touch":[[{"do":"call"},$touch]]},""" +
            """"world":${WORLDS[(pick / SKINS.size) % WORLDS.size]}}"""
    }

    /** Light, friendly mineral pigments from the paintings (tint, warm companion accent, iris). */
    private val SKINS = listOf(
        Triple(0x6ea894, 0xf6eed8, 0xd48e2a), // celadon jade & rice-paper cream
        Triple(0x5f98be, 0xf4e5be, 0xd6932e), // clear azurite & warm parchment
        Triple(0xd4a65e, 0xf9f2df, 0x2f7e6a), // warm golden ochre & ivory
        Triple(0x7ca97c, 0xf5ecd6, 0xcf842c), // soft sage malachite & linen
        Triple(0xd5c09b, 0x528b8a, 0x2d7568), // warm sand-paper & mineral teal
        Triple(0x7892b8, 0xf5ebd4, 0xd69630), // gentle indigo mist & pearl cream
        Triple(0xd9997c, 0xf8edd6, 0x2d7d6c), // soft apricot-wash & ivory
    )

    private val WORLDS = listOf(
        """{"setting":"land","mood":"dawn","ground":"grass","ridge":"hills","light":"sun","scatter":[{"k":"plum","n":5},""" +
            """{"k":"peony","n":10},{"k":"rock","n":8},{"k":"reed","n":30},{"k":"butterfly","n":10},{"k":"cloud","n":6}],""" +
            """"place":[{"k":"pavilion","x":12,"z":-10,"s":1}]}""",
        """{"setting":"land","mood":"noon","ground":"grass","ridge":"karst","light":"sun","scatter":[{"k":"pine","n":6},""" +
            """{"k":"bamboo","n":6},{"k":"iris","n":14},{"k":"rock","n":10},{"k":"dragonfly","n":8},{"k":"cloud","n":6}],""" +
            """"place":[{"k":"pond","x":-7,"z":-6,"s":1},{"k":"bridge","x":-12,"z":-9,"s":1}]}""",
        """{"setting":"land","mood":"dusk","ground":"grass","ridge":"peaks","light":"moon","scatter":[{"k":"willow","n":6},""" +
            """{"k":"azalea","n":10},{"k":"rock","n":10},{"k":"lantern","n":9},{"k":"butterfly","n":8},{"k":"cloud","n":6}],""" +
            """"place":[{"k":"house","x":-11,"z":-10,"s":1},{"k":"pagoda","x":14,"z":-14,"s":1}]}""",
    )

    private fun n(v: Float): String = String.format(Locale.ROOT, "%.3f", v)

    private fun area(ring: FloatArray): Float {
        var sum = 0f
        var j = ring.size - 2
        for (i in 0 until ring.size - 1 step 2) {
            sum += ring[j] * ring[i + 1] - ring[i] * ring[j + 1]
            j = i
        }
        return sum / 2
    }

    private fun touches(line: FloatArray, x: Float, y: Float) = (line.indices step 2).any { hypot(line[it] - x, line[it + 1] - y) < 0.3f }

    private fun gap(line: FloatArray) = hypot(line[0] - line[line.size - 2], line[1] - line[line.size - 1])

    private fun lengthOf(line: FloatArray): Float {
        var sum = 0f
        for (i in 2 until line.size step 2) sum += hypot(line[i] - line[i - 2], line[i + 1] - line[i - 1])
        return sum
    }

    /** Drops points that lie nearer than [step] to the one kept before. */
    private fun thin(line: FloatArray, step: Float): FloatArray {
        val out = ArrayList<Float>()
        out += line[0]; out += line[1]
        for (i in 2 until line.size step 2) {
            if (hypot(line[i] - out[out.size - 2], line[i + 1] - out[out.size - 1]) >= step || i == line.size - 2) {
                out += line[i]; out += line[i + 1]
            }
        }
        return out.toFloatArray()
    }

    /** Keeps the points that give the line its shape (Ramer, Douglas and Peucker). */
    private fun simplify(line: FloatArray, tolerance: Float = 0.045f): FloatArray {
        val count = line.size / 2
        if (count <= 2) return line
        val keep = BooleanArray(count)
        keep[0] = true; keep[count - 1] = true
        val open = ArrayDeque(listOf(0 to count - 1))
        while (open.isNotEmpty()) {
            val (a, b) = open.removeLast()
            val dx = line[b * 2] - line[a * 2]; val dy = line[b * 2 + 1] - line[a * 2 + 1]
            val len = hypot(dx, dy)
            var far = -1; var most = tolerance
            for (i in a + 1 until b) {
                val px = line[i * 2] - line[a * 2]; val py = line[i * 2 + 1] - line[a * 2 + 1]
                val off = if (len < 1e-4f) hypot(px, py) else abs(px * dy - py * dx) / len
                if (off > most) { most = off; far = i }
            }
            if (far >= 0) { keep[far] = true; open.add(a to far); open.add(far to b) }
        }
        val kept = (0 until count).filter { keep[it] }
        return FloatArray(kept.size * 2) { line[kept[it / 2] * 2 + it % 2] }
    }
}
