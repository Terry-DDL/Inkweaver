// The film strip (IW-189): one row per answer JSON, 12 small tiles from a fixed side camera
// following the middle of the body (0, 1, 2, 3 s | 8.0, 8.4, 8.8, 9.2 s | after touch at 12 s:
// 12.4, 13, 14, 16 s), with AI motion parameters, skin movement metrics, and red stiffness/bend alerts.
package dev.inkweaver.app.fast

import dev.inkweaver.app.form.BodyFrame
import dev.inkweaver.app.form.BondWord
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.LegGuard
import dev.inkweaver.app.form.LifeCan
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.OwnWord
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Posture
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.look.Picture
import dev.inkweaver.app.look.SUBJECT_FORM_LIMITS
import dev.inkweaver.app.look.SUBJECT_PAINT_LIMITS
import dev.inkweaver.app.look.SubjectStage
import dev.inkweaver.app.look.frameTwoThirds
import dev.inkweaver.app.look.renderBeing
import dev.inkweaver.app.look.subjectOnlyDesign
import dev.inkweaver.app.look.writePng
import dev.inkweaver.app.paint.BodyBend
import dev.inkweaver.app.paint.CreatureLife
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.PaintedBatch
import dev.inkweaver.app.paint.PaintedWorld
import dev.inkweaver.app.paint.Skeleton
import dev.inkweaver.app.touch.Obstacle
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import java.util.concurrent.ForkJoinPool
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.system.exitProcess

private const val FILM_W = 144
private const val FILM_H = 108
private const val FILM_GAP = 3
private const val FILM_GROUP_GAP = 10
private const val FILM_MARGIN = 10
private const val FILM_TOP_H = 40
private const val FILM_CAP_H = 38
private const val FILM_ROW_GAP = 6
private const val FILM_FOV = 45f
/** Upright, for a tile of 4:3 that is 35 degrees to each side. */
private const val EYE_FOV = 55f
private const val FILM_ELEV = 0.12f
private const val TOUCH_SEC = 12.0f
private const val ROUND_START = 10f
private const val ROUND_END = 40f
private const val ROUND_RADIUS = 3f
private const val SAMPLE_STRIDE = 3 // 0.1 s at 30 Hz
private const val SAMPLE_DT = DT * SAMPLE_STRIDE
private const val N_BINS = 24
private const val MOVE_SHARE_THRESH = 0.02f
private const val WIN_MOVE_THRESH = 0.012f
private const val STILL_RED_SEC = 4.0f
private const val BEND_RED_THICK = 1.5f
private const val JOIN_GAP = 0.08f
private const val SPINE_STATIONS = 24

private val FILM_TIMES = floatArrayOf(
    0.0f, 1.0f, 2.0f, 3.0f,
    8.0f, 8.4f, 8.8f, 9.2f,
    12.4f, 13.0f, 14.0f, 16.0f,
)
private val FILM_LABELS = arrayOf(
    "0s", "1s", "2s", "3s",
    "8.0s", "8.4s", "8.8s", "9.2s",
    "12.4s", "13s", "14s", "16s",
)
private val GROUP_TITLES = arrayOf(
    "First sight (0–3 s)",
    "Own life (8.0–9.2 s)",
    "After touch at 12 s (12.4–16 s)",
)

internal class FilmRow(
    val index: Int,
    val stem: String,
    val name: String,
    val alive: Boolean,
    val tiles: Array<Picture?>,
    val askedText: String,
    val movedPct: Int,
    val headOnlySec: Float,
    val stillAlertSec: Float,
    val sharpestBendThick: Float, // NaN when no bend tighter than drawn or no spine
    val alerts: List<String>,
    val crashed: Boolean,
)

private class SpineStation(val x: Float, val y: Float, val z: Float, val r: Float)

private class SpineTracker(
    val stations: List<SpineStation>,
    val arcLength: Float,
    val meanThick: Float,
    val skinBatchIdx: Int,
    val rings: List<Pair<IntArray, Float>>, // (vertex indices in skinBatch, localThick)
    val drawnRadii: FloatArray,
)

private class SamplePoint(
    val batchIdx: Int,
    val vIdx: Int,
    val bin: Int,
    val isHead: Boolean,
    val isMiddle: Boolean,
    val rx: Float,
    val ry: Float,
    val rz: Float,
)

internal fun runFilm(args: Array<String>) {
    var tileW = FILM_W
    var tileH = FILM_H
    var reach = 0f
    var fromEye = false
    var round = false
    val plain = ArrayList<String>()
    var i = 0
    while (i < args.size) {
        val a = args[i++]
        if (a == "--film") continue
        if (a == "--reach" && i < args.size) { reach = args[i++].toFloat(); continue }
        if (a == "--eye") { fromEye = true; continue }
        if (a == "--round") { round = true; continue }
        if (a == "--size" && i < args.size) {
            val parts = args[i++].split("x")
            tileW = parts[0].toInt()
            tileH = parts[1].toInt()
        } else if (!a.startsWith("--")) {
            plain += a
        }
    }
    if (plain.size != 2) {
        println("usage: tools/fast.sh jury --film <folder> <out.png> [--size 144x108] [--round | --reach <secs> [--eye]]")
        exitProcess(2)
    }
    val folder = resolveFastPath(plain[0])
    val outFile = resolveFastPath(plain[1])
    if (!folder.isDirectory) {
        println("not a folder: ${folder.path}")
        exitProcess(2)
    }
    val jsonFiles = folder.listFiles { f -> f.isFile && f.name.endsWith(".json") }
        ?.sortedBy { it.name }
        ?.filterNot { isStrokeArrayFile(it) }
        .orEmpty()
    if (jsonFiles.isEmpty()) {
        println("no answer JSON files in ${folder.path}")
        exitProcess(1)
    }

    val started = System.currentTimeMillis()
    val pool = ForkJoinPool(2)
    val rows: List<FilmRow> = try {
        pool.submit<List<FilmRow>> {
            jsonFiles.indices.toList().parallelStream().map { idx ->
                processFilmRow(idx + 1, jsonFiles[idx], tileW, tileH, reach, fromEye && reach > 0f, round)
            }.toList()
        }.get()
    } finally {
        pool.shutdown()
    }

    val sheet = composeFilmSheet(rows, tileW, tileH, reach, round)
    outFile.parentFile?.mkdirs()
    writePng(outFile, sheet)
    val secs = (System.currentTimeMillis() - started) / 1000.0
    val flagged = rows.count { it.alerts.isNotEmpty() }
    val crashed = rows.count { it.crashed }
    println(String.format(Locale.ROOT, "film: %d rows (%d flagged, %d crashed) -> %s in %.1f s", rows.size, flagged, crashed, outFile.path, secs))
    for (r in rows) {
        val bendStr = if (r.sharpestBendThick.isFinite()) String.format(Locale.ROOT, "%.2ft", r.sharpestBendThick) else "—"
        val flagStr = if (r.alerts.isNotEmpty()) "  RED: ${r.alerts.joinToString("; ")}" else ""
        println(
            String.format(
                Locale.ROOT,
                "  #%02d %-18s (%-24s) %s | move=%3d%% headOnly=%4.1fs still=%4.1fs bend=%-6s%s",
                r.index, r.stem, r.name.take(24), r.askedText, r.movedPct, r.headOnlySec, r.stillAlertSec, bendStr, flagStr,
            ),
        )
    }
}

/** With a reach the twelve tiles lie evenly from the first sight to it, the being is new and nobody touches it. */
private fun filmTimes(reach: Float, round: Boolean): FloatArray = when {
    round -> FloatArray(FILM_TIMES.size) { ROUND_START + (ROUND_END - ROUND_START) * it / (FILM_TIMES.size - 1) }
    reach > 0f -> FloatArray(FILM_TIMES.size) { reach * it / (FILM_TIMES.size - 1) }
    else -> FILM_TIMES
}

private fun processFilmRow(index: Int, jsonFile: File, w: Int, h: Int, reach: Float, fromEye: Boolean, round: Boolean): FilmRow {
    val times = filmTimes(reach, round)
    val shows = StringBuilder()
    val stem = jsonFile.nameWithoutExtension
    val tiles = arrayOfNulls<Picture>(FILM_TIMES.size)
    val alerts = ArrayList<String>()
    var designName = stem
    var askedText = ""
    var alive = true

    try {
        val raw = jsonFile.readText()
        val design = when (val parsed = DesignParser.parse(raw)) {
            is DesignResult.Success -> parsed.design
            else -> error("parse failed: $parsed")
        }
        designName = design.name.ifBlank { stem }
        val subjectDesign = subjectOnlyDesign(design)
        val built = FormEngine.build(subjectDesign, SEED, SUBJECT_FORM_LIMITS)
        val world = PaintedWorld.of(built, subjectDesign.skin, SEED, SUBJECT_PAINT_LIMITS)
        val mine = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }

        val lifePlan = design.effectiveLife()
        val motion = lifePlan.effectiveMotion(design)
        val hasWings = design.parts.any { it is Limb && it.move == PartMove.FLAP } ||
            design.details.any { it is Fan && it.move == PartMove.FLAP }

        if (mine.isEmpty()) {
            val can = lifePlan.can ?: LifeCan.derive(motion, wings = hasWings, legs = false)
            askedText = formatAsked(motion.carry.name.lowercase(), motion.wave, can)
            val label = if (design.kind == DesignKind.LANDSCAPE) "landscape" else "no body"
            for (c in tiles.indices) tiles[c] = labelTile(label, w, h, label == "no body")
            if (label == "no body") alerts += "no body"
            return FilmRow(index, stem, designName, false, tiles, askedText, 0, 0f, 0f, Float.NaN, alerts, label == "no body")
        }

        // Compute world item layout (2D positions + kinds only, no meshes) so OwnRunner runs authentically.
        val meshes = listOfNotNull(built.sculpture?.mesh) + built.details.map { it.mesh }
        val layoutItems = WorldLayout.of(design, SEED, meshes).items
        val obstacles = layoutItems.map { Obstacle(it.x, it.z, it.core, it.kind) }

        val stage = SubjectStage(subjectDesign, world, SEED, obstacles = obstacles)
        // First seen as in the app: it hangs or stands as drawn before it sets out.
        stage.life.firstSeen = true
        alive = stage.life.alive
        val can = lifePlan.can ?: LifeCan.derive(motion, wings = hasWings, legs = (stage.rig?.legCount ?: 0) > 0)
        askedText = formatAsked(motion.carry.name.lowercase(), motion.wave, can)

        val restBatches = stage.mine
        val bodyBatches = restBatches.indices.filter { restBatches[it].contourBase == null }
        val skinBatchIdx = restBatches.indexOfFirst { it.texture == PaintTexture.SKIN && it.contourBase == null }
            .let { if (it >= 0) it else bodyBatches.first() }

        // Fixed side camera direction: +Z for side-drawn beings, perpendicular side for front-drawn beings.
        val sideYaw = if (abs(sin(stage.front)) < 0.7f) (PI / 2).toFloat() else stage.front + (PI / 2).toFloat()
        val ce = cos(FILM_ELEV); val se = sin(FILM_ELEV)
        val camDx = cos(sideYaw) * ce; val camDy = se; val camDz = sin(sideYaw) * ce
        val (restEye, restTarget) = frameTwoThirds(restBatches, sideYaw, FILM_ELEV, FILM_FOV, w, h, fill = 0.67f)
        val restAway = dist3(restEye[0] - restTarget[0], restEye[1] - restTarget[1], restEye[2] - restTarget[2])

        // Build spine tracker (for bend radius + length coordinate) and sampled body points.
        val boxSpan = max(stage.x1 - stage.x0, max(stage.y1 - stage.y0, stage.z1 - stage.z0)).coerceAtLeast(0.1f)
        val spine = buildSpineTracker(design, stage.front, restBatches[skinBatchIdx].positions, skinBatchIdx, boxSpan)
        val bodyLength = max(spine?.arcLength ?: 0f, boxSpan).coerceAtLeast(0.1f)
        val samples = buildSamplePoints(stage, bodyBatches, spine)

        // Precompute rest middle & rest relative positions.
        val nPts = samples.size
        val rel0 = FloatArray(nPts * 3)
        val restMid = FloatArray(3)
        computeMiddle(samples, null, stage, restMid)
        for (p in 0 until nPts) {
            val s = samples[p]
            rel0[p * 3] = s.rx - restMid[0]
            rel0[p * 3 + 1] = s.ry - restMid[1]
            rel0[p * 3 + 2] = s.rz - restMid[2]
        }

        val maxDisp = FloatArray(nPts)
        // Ring buffer of 6 recent relative-position snapshots (0.0 .. 0.5 s ago).
        val ringCap = 6
        val ring = Array(ringCap) { FloatArray(nPts * 3) }
        rel0.copyInto(ring[0])

        val activeBins = samples.map { it.bin }.distinct().sorted()
        val binPoints = Array(N_BINS) { ArrayList<Int>() }
        val binNonHeadPoints = Array(N_BINS) { ArrayList<Int>() }
        for (p in samples.indices) {
            val s = samples[p]
            binPoints[s.bin].add(p)
            if (!s.isHead) binNonHeadPoints[s.bin].add(p)
        }
        val nonHeadBins = activeBins.filter { b ->
            binNonHeadPoints[b].isNotEmpty() && binNonHeadPoints[b].size * 2 >= binPoints[b].size
        }.ifEmpty { activeBins.filter { binNonHeadPoints[it].isNotEmpty() } }

        // With a reach the person also looks its way, as in the app.
        val viewer = when {
            round -> floatArrayOf(stage.midX, 1.6f, stage.midZ + ROUND_RADIUS, 0f, -1f)
            reach > 0f -> floatArrayOf(0f, 1.6f, 4f, 0f, -1f)
            else -> floatArrayOf(0f, 1.6f, 7f)
        }
        if (reach > 0f) { stage.life.firstSeen = true; stage.life.comesNearer = true }
        var wasShowing = false
        var headsIn = 0
        val totalFrames = (times.last() / DT).roundToInt()
        val captureFrames = IntArray(times.size) { (times[it] / DT).roundToInt() }
        val touchFrame = if (round || reach > 0f) -1 else (TOUCH_SEC / DT).roundToInt()

        val capturedBatches = arrayOfNulls<List<PaintedBatch>>(FILM_TIMES.size)
        val capturedEyes = arrayOfNulls<FloatArray>(FILM_TIMES.size)
        val capturedScales = FloatArray(FILM_TIMES.size) { 1f }
        var nextCapture = 0

        var headOnlyCur = 0f
        var headOnlyMax = 0f
        var stillCur = 0f
        var stillMax = 0f
        var sharpestBend = Float.POSITIVE_INFINITY
        var sampleCount = 0
        val curPos = FloatArray(nPts * 3)
        val curMid = FloatArray(3)
        val winMove = FloatArray(nPts)

        for (frame in 0..totalFrames) {
            val t = frame * DT
            if (round && t >= ROUND_START) {
                val angle = (t - ROUND_START) / (ROUND_END - ROUND_START) * 2f * PI.toFloat()
                viewer[3] = -sin(angle)
                viewer[4] = -cos(angle)
                viewer[0] = stage.midX + stage.life.offsetX - ROUND_RADIUS * viewer[3]
                viewer[2] = stage.midZ + stage.life.offsetZ - ROUND_RADIUS * viewer[4]
            }
            if (frame == touchFrame) {
                stage.touch(t, viewer)
            }
            stage.step(DT, t, viewer)
            if (stage.life.showing && !wasShowing) shows.append(String.format(Locale.ROOT, " %s@%.0fs", stage.life.feat?.name?.lowercase(), t))
            wasShowing = stage.life.showing

            if (frame == 0 && spine != null) {
                // Capture frame-0 posed radii so any initial rest-pose skeleton bind shift is never flagged as a kink.
                val skin0 = stage.localPositions(spine.skinBatchIdx)
                val r0 = curvatureRadii(ringCenters(spine.rings, skin0), spine.rings)
                for (ri in spine.drawnRadii.indices) {
                    if (r0[ri] < spine.drawnRadii[ri]) spine.drawnRadii[ri] = r0[ri]
                }
            }

            if (frame > 0 && frame % SAMPLE_STRIDE == 0) {
                sampleCount++
                val slot = sampleCount % ringCap
                val dst = ring[slot]
                sampleDeformedLocal(stage, samples, curPos, curMid)
                for (p in 0 until nPts) {
                    val o = p * 3
                    val rx = curPos[o] - curMid[0]
                    val ry = curPos[o + 1] - curMid[1]
                    val rz = curPos[o + 2] - curMid[2]
                    dst[o] = rx; dst[o + 1] = ry; dst[o + 2] = rz
                    val d0 = dist3(rx - rel0[o], ry - rel0[o + 1], rz - rel0[o + 2])
                    if (d0 > maxDisp[p]) maxDisp[p] = d0
                }

                // Sliding-window motion (max of 0.2 s and 0.5 s lookbacks so oscillations never dip to 0).
                val backShort = ring[(sampleCount - min(sampleCount, 2) + ringCap) % ringCap]
                val backLong = ring[(sampleCount - min(sampleCount, 5) + ringCap) % ringCap]
                for (p in 0 until nPts) {
                    val o = p * 3
                    val ds = dist3(dst[o] - backShort[o], dst[o + 1] - backShort[o + 1], dst[o + 2] - backShort[o + 2])
                    val dl = dist3(dst[o] - backLong[o], dst[o + 1] - backLong[o + 1], dst[o + 2] - backLong[o + 2])
                    winMove[p] = max(ds, dl)
                }

                val winThresh = WIN_MOVE_THRESH * bodyLength
                // Measurement 2: longest continuous time in which nothing but the head moves.
                if (nonHeadBins.isNotEmpty()) {
                    var movingNonHead = 0
                    for (b in nonHeadBins) {
                        if (percentile80(winMove, binNonHeadPoints[b]) > winThresh) movingNonHead++
                    }
                    val allowedBleed = (nonHeadBins.size * 0.08f).toInt()
                    if (movingNonHead <= allowedBleed) {
                        headOnlyCur += SAMPLE_DT
                        if (headOnlyCur > headOnlyMax) headOnlyMax = headOnlyCur
                    } else {
                        headOnlyCur = 0f
                    }
                }

                // Red check 1: most of the body stands still for > 4 s although not resting or sleeping.
                if (activeBins.isNotEmpty() && alive) {
                    var stillBins = 0
                    for (b in activeBins) {
                        if (percentile80(winMove, binPoints[b]) <= winThresh) stillBins++
                    }
                    val mostStill = stillBins * 2 > activeBins.size
                    if (mostStill && !isRestingOrSleeping(stage.life)) {
                        stillCur += SAMPLE_DT
                        if (stillCur > stillMax) stillMax = stillCur
                    } else {
                        stillCur = 0f
                    }
                }

                // Measurement 3: sharpest bend along the posed skin (radius in thicknesses).
                if (spine != null) {
                    val skinPos = stage.localPositions(spine.skinBatchIdx)
                    val bendNow = measureSharpestBend(spine, skinPos)
                    if (bendNow < sharpestBend) sharpestBend = bendNow
                }
            }

            while (nextCapture < captureFrames.size && frame == captureFrames[nextCapture]) {
                val scaleNow = stage.life.scaleMul.coerceAtLeast(0.05f)
                capturedScales[nextCapture] = scaleNow
                capturedBatches[nextCapture] = stage.posedBatches(away = max(2.5f, restAway * scaleNow))
                if (round) capturedEyes[nextCapture] = viewer.copyOf(3)
                if (fromEye) {
                    // The head as the person sees it: the middle of its posed skin.
                    var hx = 0f; var hy = 0f; var hz = 0f; var n = 0
                    for (p in samples) if (p.isHead) {
                        val v = capturedBatches[nextCapture]!![p.batchIdx].positions
                        hx += v[p.vIdx * 3]; hy += v[p.vIdx * 3 + 1]; hz += v[p.vIdx * 3 + 2]; n++
                    }
                    if (n > 0 && inPicture(hx / n, hy / n, hz / n)) headsIn++
                }
                nextCapture++
            }
        }

        // Measurement 1: share of body length whose displacement against its own middle exceeds 2% of length.
        val dispThresh = MOVE_SHARE_THRESH * bodyLength
        val movedBins = activeBins.count { b -> percentile80(maxDisp, binPoints[b]) > dispThresh }
        val movedPct = if (activeBins.isEmpty()) 0 else (movedBins * 100f / activeBins.size).roundToInt()

        // Choose one fixed unit camera distance: fills ~2/3 at rest, stepping back slightly only if a pose would clip.
        var unitAway = restAway
        for (c in capturedBatches.indices) {
            val batches = capturedBatches[c] ?: continue
            val need = neededDistance(batches, sideYaw, FILM_ELEV, FILM_FOV, w, h, fill = 0.90f) / capturedScales[c]
            if (need > unitAway) unitAway = need
        }

        for (c in capturedBatches.indices) {
            val batches = capturedBatches[c] ?: continue
            val center = bodyCenterOf(batches)
            val away = unitAway * capturedScales[c]
            val eye = floatArrayOf(center[0] + camDx * away, center[1] + camDy * away, center[2] + camDz * away)
            // From where the person stands, looking where they look: what is out of their view is out of the tile.
            tiles[c] = when {
                round -> renderBeing(batches, stage.skin, capturedEyes[c]!!, center, EYE_FOV, w, h, PAPER_HEX)
                fromEye -> renderBeing(batches, stage.skin, floatArrayOf(0f, 1.6f, 4f), floatArrayOf(0f, 1.2f, 0f), EYE_FOV, w, h, PAPER_HEX)
                else -> renderBeing(batches, stage.skin, eye, center, FILM_FOV, w, h, PAPER_HEX)
            }
        }

        if (alive && stillMax > STILL_RED_SEC) {
            alerts += String.format(Locale.ROOT, "still %.1fs (>4s)", stillMax)
        }
        val bendReport = if (sharpestBend.isFinite()) sharpestBend else Float.NaN
        if (bendReport.isFinite() && bendReport < BEND_RED_THICK) {
            alerts += String.format(Locale.ROOT, "sharp bend %.2ft (<1.5t)", bendReport)
        }

        return FilmRow(
            index = index,
            stem = stem,
            name = designName,
            alive = alive,
            tiles = tiles,
            askedText = if (reach > 0f) "$askedText | shows:$shows" + (if (fromEye) " | head ${headsIn}/${times.size}" else "") else askedText,
            movedPct = movedPct,
            headOnlySec = headOnlyMax,
            stillAlertSec = stillMax,
            sharpestBendThick = bendReport,
            alerts = alerts,
            crashed = false,
        )
    } catch (t: Throwable) {
        alerts += "CRASH: ${shortError(t)}"
        for (c in tiles.indices) if (tiles[c] == null) tiles[c] = labelTile("CRASH", w, h, true)
        return FilmRow(index, stem, designName, alive, tiles, askedText, 0, 0f, 0f, Float.NaN, alerts, true)
    }
}

/** Seen from the eye the film is taken with: from (0, 1.6, 4) toward (0, 1.2, 0), 4 to 3. */
private fun inPicture(x: Float, y: Float, z: Float): Boolean {
    val len = hypot(0.4f, 4f)
    val fy = -0.4f / len; val fz = -4f / len
    val dy = y - 1.6f; val dz = z - 4f
    val ahead = dy * fy + dz * fz
    val up = dy * -fz + dz * fy
    val half = tan(EYE_FOV / 2f * PI.toFloat() / 180f)
    return ahead > 0.1f && abs(up) <= ahead * half && abs(x) <= ahead * half * 4f / 3f
}

private fun formatAsked(carry: String, wave: Float, can: LifeCan): String =
    String.format(
        Locale.ROOT,
        "carry:%s wave:%.2f fly:%.2f creep:%.2f coil:%.2f",
        carry, wave, can.fly, can.creep, can.coil,
    )

private fun isRestingOrSleeping(life: CreatureLife): Boolean {
    val ow = life.own?.word
    if (ow == OwnWord.SIT || ow == OwnWord.LIE || ow == OwnWord.SLEEP || ow == OwnWord.BASK) return true
    val bw = life.bondWord
    if (bw == BondWord.SIT || bw == BondWord.LIE || bw == BondWord.SLEEP) return true
    if (life.posture == Posture.FLAT && life.postureAmount > 0.4f) return true
    return false
}

// ---------- Body centerline, thickness & sharpest bend (measured on the posed skin) ----------

private fun buildSpineTracker(
    design: FormDesign,
    frontAngle: Float,
    restSkin: FloatArray,
    skinBatchIdx: Int,
    boxSpan: Float,
): SpineTracker? {
    val nodes = ArrayList<FloatArray>() // (x, y, z, r)
    val links = ArrayList<ArrayList<Int>>()
    val ends = ArrayList<Pair<Int, IntRange>>()
    fun link(a: Int, b: Int) {
        links[a].add(b)
        links[b].add(a)
    }
    for (p in design.parts) {
        if (p !is Limb || p.mirror || p.move == PartMove.STEP || p.move == PartMove.FLAP) continue
        if (p.move == null && LegGuard.isLeg(p)) continue
        val start = nodes.size
        for (i in p.nodes.indices step 4) {
            nodes.add(floatArrayOf(p.nodes[i], p.nodes[i + 1], p.nodes[i + 2], p.nodes[i + 3]))
            links.add(ArrayList())
            if (i > 0) link(nodes.size - 2, nodes.size - 1)
        }
        if (nodes.size - start >= 2) {
            ends.add(start to (start until nodes.size))
            ends.add((nodes.size - 1) to (start until nodes.size))
        }
    }
    if (nodes.size < 2) return null

    fun nodeGap(a: Int, b: Int) = dist3(
        nodes[a][0] - nodes[b][0],
        nodes[a][1] - nodes[b][1],
        nodes[a][2] - nodes[b][2],
    )
    for ((end, own) in ends) {
        val other = nodes.indices.filter { it !in own }.minByOrNull { nodeGap(end, it) } ?: continue
        if (nodeGap(end, other) <= nodes[end][3] + nodes[other][3] + JOIN_GAP && other !in links[end]) {
            link(end, other)
        }
    }

    val from = IntArray(nodes.size)
    val far = FloatArray(nodes.size)
    fun farthest(start: Int): Int {
        far.fill(Float.MAX_VALUE); from.fill(-1)
        far[start] = 0f
        val q = ArrayDeque<Int>()
        q.add(start)
        while (q.isNotEmpty()) {
            val a = q.removeFirst()
            for (b in links[a]) {
                val nd = far[a] + nodeGap(a, b)
                if (nd < far[b] - 1e-4f) {
                    far[b] = nd; from[b] = a; q.addLast(b)
                }
            }
        }
        return nodes.indices.filter { far[it] < Float.MAX_VALUE }.maxByOrNull { far[it] } ?: start
    }

    var bestPath: List<Int> = emptyList()
    var bestLen = 0f
    val seen = HashSet<Int>()
    for (s in nodes.indices) {
        if (s in seen) continue
        val a = farthest(s)
        for (i in nodes.indices) if (far[i] < Float.MAX_VALUE) seen.add(i)
        val b = farthest(a)
        if (far[b] > bestLen) {
            bestLen = far[b]
            bestPath = generateSequence(b) { from[it].takeIf { p -> p >= 0 } }.toList()
        }
    }
    if (bestPath.size < 2 || bestLen < 1e-3f) return null

    // Orient path so station 0 is the front/head end along frontAngle.
    val fx = cos(frontAngle); val fz = sin(frontAngle)
    val first = nodes[bestPath.first()]; val last = nodes[bestPath.last()]
    val ordered = if (first[0] * fx + first[2] * fz >= last[0] * fx + last[2] * fz) bestPath else bestPath.reversed()

    val stations = ArrayList<SpineStation>(SPINE_STATIONS)
    var seg = 0
    var before = 0f
    for (j in 0 until SPINE_STATIONS) {
        val want = bestLen * j / (SPINE_STATIONS - 1f)
        while (seg < ordered.size - 2 && before + nodeGap(ordered[seg], ordered[seg + 1]) < want) {
            before += nodeGap(ordered[seg], ordered[seg + 1])
            seg++
        }
        val a = nodes[ordered[seg]]; val b = nodes[ordered[seg + 1]]
        val l = nodeGap(ordered[seg], ordered[seg + 1])
        val u = if (l < 1e-5f) 0f else ((want - before) / l).coerceIn(0f, 1f)
        stations.add(
            SpineStation(
                x = a[0] + (b[0] - a[0]) * u,
                y = a[1] + (b[1] - a[1]) * u,
                z = a[2] + (b[2] - a[2]) * u,
                r = a[3] + (b[3] - a[3]) * u,
            ),
        )
    }

    val meanThick = stations.map { it.r }.average().toFloat().coerceAtLeast(1e-4f)
    if (bestLen < max(2.5f * meanThick, 0.50f * boxSpan)) return null

    // Bind rest skin vertices to nearest spine station within local thickness * 1.35 (matches HoldsTogetherTest).
    val around = Array(stations.size) { ArrayList<Int>() }
    val vCount = restSkin.size / 3
    for (v in 0 until vCount) {
        val px = restSkin[v * 3]; val py = restSkin[v * 3 + 1]; val pz = restSkin[v * 3 + 2]
        var best = -1
        var bestD = Float.POSITIVE_INFINITY
        for (n in stations.indices) {
            val st = stations[n]
            val limit = max(st.r * 1.35f, meanThick * 0.85f)
            val d = dist3(px - st.x, py - st.y, pz - st.z)
            if (d < limit && d < bestD) {
                bestD = d
                best = n
            }
        }
        if (best >= 0) around[best].add(v * 3)
    }

    val rings = ArrayList<Pair<IntArray, Float>>()
    for (n in stations.indices) {
        if (around[n].size >= 3) {
            val localThick = max(stations[n].r, meanThick * 0.35f)
            rings.add(around[n].toIntArray() to localThick)
        }
    }
    if (rings.size < 4) return null

    val drawnPts = ringCenters(rings, restSkin)
    val drawnRadii = curvatureRadii(drawnPts, rings)
    return SpineTracker(stations, bestLen, meanThick, skinBatchIdx, rings, drawnRadii)
}

private fun ringCenters(rings: List<Pair<IntArray, Float>>, pos: FloatArray): Array<FloatArray> =
    Array(rings.size) { i ->
        val verts = rings[i].first
        var sx = 0.0; var sy = 0.0; var sz = 0.0
        for (off in verts) {
            sx += pos[off]; sy += pos[off + 1]; sz += pos[off + 2]
        }
        val inv = 1.0 / verts.size
        floatArrayOf((sx * inv).toFloat(), (sy * inv).toFloat(), (sz * inv).toFloat())
    }

/** Circumradius through three centerline stations at least 1.5 local thicknesses apart (matches HoldsTogetherTest). */
private fun curvatureRadii(pts: Array<FloatArray>, rings: List<Pair<IntArray, Float>>): FloatArray {
    val n = pts.size
    val out = FloatArray(n) { 999f }
    for (i in 0 until n) {
        val span = 1.5f * rings[i].second
        var a = i
        var b = i
        while (a > 0 && dist3(pts[a][0] - pts[i][0], pts[a][1] - pts[i][1], pts[a][2] - pts[i][2]) < span) a--
        while (b < n - 1 && dist3(pts[b][0] - pts[i][0], pts[b][1] - pts[i][1], pts[b][2] - pts[i][2]) < span) b++
        if (a == i || b == i) continue
        val x = dist3(pts[a][0] - pts[i][0], pts[a][1] - pts[i][1], pts[a][2] - pts[i][2])
        val y = dist3(pts[i][0] - pts[b][0], pts[i][1] - pts[b][1], pts[i][2] - pts[b][2])
        val z = dist3(pts[a][0] - pts[b][0], pts[a][1] - pts[b][1], pts[a][2] - pts[b][2])
        val s = (x + y + z) * 0.5f
        val area = sqrt(max(0f, s * (s - x) * (s - y) * (s - z)))
        out[i] = when {
            area > 1e-6f -> x * y * z / (4f * area)
            z < max(x, y) -> 0f
            else -> 999f
        }
    }
    return out
}

/** Returns sharpest animated bend radius in local thicknesses (ignoring static curves as tight as drawn). */
private fun measureSharpestBend(spine: SpineTracker, posedSkin: FloatArray): Float {
    val pts = ringCenters(spine.rings, posedSkin)
    val now = curvatureRadii(pts, spine.rings)
    var sharpest = Float.POSITIVE_INFINITY
    for (i in now.indices) {
        val rNow = now[i]
        val rDrawn = spine.drawnRadii[i]
        // Only count bends that tighten beyond the drawn rest shape (a drawn spiral at rest is its own shape).
        if (rNow < rDrawn * 0.95f) {
            val inThick = rNow / spine.rings[i].second
            if (inThick < sharpest) sharpest = inThick
        }
    }
    return sharpest
}

// ---------- Sampling body points, length bins, head mask, and local deformation ----------

private fun buildSamplePoints(
    stage: SubjectStage,
    bodyBatches: List<Int>,
    spine: SpineTracker?,
): List<SamplePoint> {
    val restBatches = stage.mine
    val totalVerts = bodyBatches.sumOf { restBatches[it].positions.size / 3 }
    val stride = max(1, totalVerts / 900)

    val raw = ArrayList<Triple<Int, Int, FloatArray>>(min(totalVerts, 950))
    for (bIdx in bodyBatches) {
        val p = restBatches[bIdx].positions
        val vCount = p.size / 3
        var v = 0
        while (v < vCount) {
            val x = p[v * 3]; val y = p[v * 3 + 1]; val z = p[v * 3 + 2]
            if (x.isFinite() && y.isFinite() && z.isFinite()) {
                raw.add(Triple(bIdx, v, floatArrayOf(x, y, z)))
            }
            v += stride
        }
    }
    if (raw.isEmpty()) return emptyList()

    // Length coordinate u in [0, 1] for each sampled point.
    val uVals = FloatArray(raw.size)
    if (spine != null) {
        val sts = spine.stations
        val denom = (sts.size - 1).coerceAtLeast(1).toFloat()
        for (i in raw.indices) {
            val pt = raw[i].third
            var best = 0; var bestD = Float.POSITIVE_INFINITY
            for (s in sts.indices) {
                val st = sts[s]
                val d = dist3(pt[0] - st.x, pt[1] - st.y, pt[2] - st.z)
                if (d < bestD) { bestD = d; best = s }
            }
            uVals[i] = best / denom
        }
    } else {
        val axis = principalAxis(raw, stage.front)
        var sMin = Float.POSITIVE_INFINITY; var sMax = Float.NEGATIVE_INFINITY
        val proj = FloatArray(raw.size)
        for (i in raw.indices) {
            val pt = raw[i].third
            val d = pt[0] * axis[0] + pt[1] * axis[1] + pt[2] * axis[2]
            proj[i] = d
            if (d < sMin) sMin = d
            if (d > sMax) sMax = d
        }
        val span = (sMax - sMin).coerceAtLeast(1e-4f)
        for (i in raw.indices) {
            // u = 0 at the front/top end, u = 1 at the rear/bottom end.
            uVals[i] = ((sMax - proj[i]) / span).coerceIn(0f, 1f)
        }
    }

    // Head classification: BodyBend head weights -> Walker neck/head bones -> BodyBend.face -> front 18% fallback.
    val frame = BodyFrame(stage.front)
    val face = BodyBend.face(stage.design, frame)
    val spec = stage.drive.walking?.spec
    val hung = stage.prepared?.hung
    val headFlags = BooleanArray(raw.size)

    for (i in raw.indices) {
        val (bIdx, v, pt) = raw[i]
        val bind = stage.binds[bIdx]
        var isHead = false
        val bendHead = bind?.bend?.head
        if (bendHead != null && v < bendHead.size && bendHead[v] > 0.25f) {
            isHead = true
        }
        if (!isHead && spec != null && bind != null && hung != null) {
            val weights = hung[bind]
            if (weights != null && (v + 1) * Skeleton.SLOTS <= weights.bone.size) {
                var headW = 0f
                for (k in 0 until Skeleton.SLOTS) {
                    val bone = weights.bone[v * Skeleton.SLOTS + k]
                    if (bone in spec.neckBone until spec.firstLegBone) headW += weights.share[v * Skeleton.SLOTS + k]
                }
                if (headW > 0.25f) isHead = true
            }
        }
        if (!isHead && face != null) {
            val cx = frame.toCanonX(pt[0], pt[2])
            val cz = frame.toCanonZ(pt[0], pt[2])
            val d = dist3(cx - face.eyeX, pt[1] - face.eyeY, cz)
            if (d < face.size * 0.85f || (cx > face.eyeX - face.size * 0.55f && abs(pt[1] - face.eyeY) < face.size * 0.90f)) {
                isHead = true
            }
        }
        headFlags[i] = isHead
    }

    val headCount = headFlags.count { it }
    val distinctBins = IntArray(N_BINS)
    val nonHeadBinsCount = IntArray(N_BINS)
    for (i in raw.indices) {
        val b = (uVals[i] * N_BINS).toInt().coerceIn(0, N_BINS - 1)
        distinctBins[b]++
        if (!headFlags[i]) nonHeadBinsCount[b]++
    }
    val activeBinCount = distinctBins.count { it > 0 }
    val nhBinCount = (0 until N_BINS).count { distinctBins[it] > 0 && nonHeadBinsCount[it] * 2 >= distinctBins[it] }
    if ((headCount == 0 && stage.life.alive) || headCount > raw.size * 0.45f || nhBinCount * 2 < activeBinCount) {
        for (i in raw.indices) headFlags[i] = uVals[i] < 0.18f
    }

    var midCount = 0
    for (i in raw.indices) if (uVals[i] in 0.35f..0.65f) midCount++
    val useAllForMid = midCount < 5

    return List(raw.size) { i ->
        val (bIdx, v, pt) = raw[i]
        val u = uVals[i]
        SamplePoint(
            batchIdx = bIdx,
            vIdx = v,
            bin = (u * N_BINS).toInt().coerceIn(0, N_BINS - 1),
            isHead = headFlags[i],
            isMiddle = useAllForMid || u in 0.35f..0.65f,
            rx = pt[0],
            ry = pt[1],
            rz = pt[2],
        )
    }
}

private fun principalAxis(raw: List<Triple<Int, Int, FloatArray>>, frontAngle: Float): FloatArray {
    var mx = 0.0; var my = 0.0; var mz = 0.0
    for (r in raw) { mx += r.third[0]; my += r.third[1]; mz += r.third[2] }
    val inv = 1.0 / raw.size
    mx *= inv; my *= inv; mz *= inv
    var cxx = 0.0; var cxy = 0.0; var cxz = 0.0; var cyy = 0.0; var cyz = 0.0; var czz = 0.0
    for (r in raw) {
        val dx = r.third[0] - mx; val dy = r.third[1] - my; val dz = r.third[2] - mz
        cxx += dx * dx; cxy += dx * dy; cxz += dx * dz
        cyy += dy * dy; cyz += dy * dz; czz += dz * dz
    }
    var vx = cos(frontAngle).toDouble(); var vy = 0.1; var vz = sin(frontAngle).toDouble()
    for (iter in 0 until 16) {
        val nx = cxx * vx + cxy * vy + cxz * vz
        val ny = cxy * vx + cyy * vy + cyz * vz
        val nz = cxz * vx + cyz * vy + czz * vz
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len < 1e-9) break
        vx = nx / len; vy = ny / len; vz = nz / len
    }
    val fx = cos(frontAngle).toDouble(); val fz = sin(frontAngle).toDouble()
    val dotF = vx * fx + vz * fz
    if (abs(dotF) > 0.2) {
        if (dotF < 0) { vx = -vx; vy = -vy; vz = -vz }
    } else if (vy < 0) {
        vx = -vx; vy = -vy; vz = -vz
    }
    return floatArrayOf(vx.toFloat(), vy.toFloat(), vz.toFloat())
}

private fun computeMiddle(samples: List<SamplePoint>, pos: FloatArray?, stage: SubjectStage, out: FloatArray) {
    var sx = 0.0; var sy = 0.0; var sz = 0.0; var n = 0
    for (i in samples.indices) {
        val s = samples[i]
        if (!s.isMiddle) continue
        if (pos == null) {
            sx += s.rx; sy += s.ry; sz += s.rz
        } else {
            sx += pos[i * 3]; sy += pos[i * 3 + 1]; sz += pos[i * 3 + 2]
        }
        n++
    }
    if (n == 0) {
        out[0] = stage.midX; out[1] = stage.midY; out[2] = stage.midZ
    } else {
        val inv = 1.0 / n
        out[0] = (sx * inv).toFloat(); out[1] = (sy * inv).toFloat(); out[2] = (sz * inv).toFloat()
    }
}

/** Reads unscaled body-local positions (including rig/bend/act/squash deformations, excluding rigid world pose & scale). */
private fun sampleDeformedLocal(
    stage: SubjectStage,
    samples: List<SamplePoint>,
    outPos: FloatArray,
    outMid: FloatArray,
) {
    val batchCache = arrayOfNulls<FloatArray>(stage.mine.size)
    val squash = stage.life.squashY.coerceIn(0.6f, 1.45f)
    val wide = 1f / sqrt(squash)
    val mx = stage.midX; val mz = stage.midZ
    for (i in samples.indices) {
        val s = samples[i]
        val arr = batchCache[s.batchIdx] ?: stage.localPositions(s.batchIdx).also { batchCache[s.batchIdx] = it }
        val vo = s.vIdx * 3
        outPos[i * 3] = mx + (arr[vo] - mx) * wide
        outPos[i * 3 + 1] = arr[vo + 1] * squash
        outPos[i * 3 + 2] = mz + (arr[vo + 2] - mz) * wide
    }
    computeMiddle(samples, outPos, stage, outMid)
}

private fun percentile80(values: FloatArray, indices: List<Int>): Float {
    val n = indices.size
    if (n == 0) return 0f
    val buf = FloatArray(n) { values[indices[it]] }
    buf.sort()
    return buf[((n - 1) * 0.80f).roundToInt().coerceIn(0, n - 1)]
}

// ---------- Fixed side camera helpers ----------

private fun bodyCenterOf(batches: List<PaintedBatch>): FloatArray {
    val src = batches.filter { it.contourBase == null }.ifEmpty { batches }
    var x0 = 1e9f; var x1 = -1e9f; var y0 = 1e9f; var y1 = -1e9f; var z0 = 1e9f; var z1 = -1e9f
    for (b in src) {
        val p = b.positions
        for (i in p.indices step 3) {
            val x = p[i]; val y = p[i + 1]; val z = p[i + 2]
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) continue
            if (x < x0) x0 = x; if (x > x1) x1 = x
            if (y < y0) y0 = y; if (y > y1) y1 = y
            if (z < z0) z0 = z; if (z > z1) z1 = z
        }
    }
    return if (x0 <= x1) floatArrayOf((x0 + x1) * 0.5f, (y0 + y1) * 0.5f, (z0 + z1) * 0.5f) else floatArrayOf(0f, 1f, 0f)
}

private fun neededDistance(
    batches: List<PaintedBatch>,
    yawRad: Float,
    elevRad: Float,
    fovDeg: Float,
    width: Int,
    height: Int,
    fill: Float,
): Float {
    val src = batches.filter { it.contourBase == null }.ifEmpty { batches }
    val center = bodyCenterOf(src)
    val ce = cos(elevRad); val se = sin(elevRad)
    val dx = cos(yawRad) * ce; val dy = se; val dz = sin(yawRad) * ce
    val fx = -dx; val fy = -dy; val fz = -dz
    val rl = sqrt(fx * fx + fz * fz).coerceAtLeast(1e-6f)
    val rx = -fz / rl; val rz = fx / rl
    val ux = -rz * fy; val uy = rz * fx - rx * fz; val uz = rx * fy
    val halfV = tan(fovDeg * PI.toFloat() / 360f)
    val halfH = halfV * (width.toFloat() / height.toFloat())
    val limH = fill * halfH
    val limV = fill * halfV
    var away = 0.2f
    for (b in src) {
        val p = b.positions
        for (i in p.indices step 3) {
            val x = p[i] - center[0]; val y = p[i + 1] - center[1]; val z = p[i + 2] - center[2]
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) continue
            val pr = abs(x * rx + z * rz)
            val pu = abs(x * ux + y * uy + z * uz)
            val pd = x * dx + y * dy + z * dz
            val need = pd + max(pr / limH, pu / limV)
            if (need > away) away = need
        }
    }
    return away
}

private fun dist3(x: Float, y: Float, z: Float): Float = sqrt(x * x + y * y + z * z)

// ---------- Sheet composition ----------

private fun tileX(col: Int, tileW: Int): Int {
    val group = col / 4
    return FILM_MARGIN + col * (tileW + FILM_GAP) + group * (FILM_GROUP_GAP - FILM_GAP)
}

private fun composeFilmSheet(rows: List<FilmRow>, tileW: Int, tileH: Int, reach: Float, round: Boolean): Picture {
    val times = filmTimes(reach, round)
    val cols = FILM_TIMES.size
    val sheetW = tileX(cols - 1, tileW) + tileW + FILM_MARGIN
    val rowH = tileH + FILM_CAP_H + FILM_ROW_GAP
    val sheetH = FILM_MARGIN * 2 + FILM_TOP_H + rows.size * rowH
    val img = BufferedImage(sheetW, sheetH, BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

    g.color = Color(0xf4efe3)
    g.fillRect(0, 0, sheetW, sheetH)

    // Group titles on line 1, timestamps on line 2.
    val groupFont = Font(Font.SANS_SERIF, Font.BOLD, 12)
    val timeFont = Font(Font.SANS_SERIF, Font.BOLD, 11)
    g.font = groupFont
    g.color = Color(0x52493d)
    val gFm = g.fontMetrics
    for (grp in 0 until 3) {
        val xStart = tileX(grp * 4, tileW)
        val xEnd = tileX(grp * 4 + 3, tileW) + tileW
        val title = if (round || reach > 0f) String.format(Locale.ROOT, "%.0f–%.0f s", times[grp * 4], times[grp * 4 + 3]) else GROUP_TITLES[grp]
        g.drawString(title, xStart + (xEnd - xStart - gFm.stringWidth(title)) / 2, FILM_MARGIN + gFm.ascent)
    }

    g.font = timeFont
    g.color = Color(0x3a342c)
    val tFm = g.fontMetrics
    for (c in 0 until cols) {
        val x = tileX(c, tileW)
        val label = if (round || reach > 0f) String.format(Locale.ROOT, "%.0fs", times[c]) else FILM_LABELS[c]
        g.drawString(label, x + (tileW - tFm.stringWidth(label)) / 2, FILM_MARGIN + 22 + tFm.ascent)
    }
    g.color = Color(0xd2c9b6)
    g.drawLine(FILM_MARGIN, FILM_MARGIN + FILM_TOP_H - 3, sheetW - FILM_MARGIN, FILM_MARGIN + FILM_TOP_H - 3)

    // Vertical phase separators between groups.
    for (grp in 1..2) {
        val xSep = tileX(grp * 4, tileW) - FILM_GROUP_GAP / 2
        g.color = Color(0xc8beaa)
        g.drawLine(xSep, FILM_MARGIN + 2, xSep, sheetH - FILM_MARGIN)
    }

    val nameFont = Font(Font.SANS_SERIF, Font.BOLD, 12)
    val infoFont = Font(Font.SANS_SERIF, Font.PLAIN, 11)
    val alertFont = Font(Font.SANS_SERIF, Font.BOLD, 12)

    for (rIdx in rows.indices) {
        val row = rows[rIdx]
        val y0 = FILM_MARGIN + FILM_TOP_H + rIdx * rowH
        val hasRed = row.alerts.isNotEmpty()

        for (c in 0 until cols) {
            val x0 = tileX(c, tileW)
            val pic = row.tiles[c] ?: labelTile("—", tileW, tileH, false)
            blitPicture(img, pic, x0, y0)
            g.color = if (row.crashed) Color(0xc81e1e) else Color(0xd0c7b4)
            g.drawRect(x0, y0, tileW - 1, tileH - 1)
        }

        // Caption line 1: #index, stem & name, and red alerts (if any).
        val capY1 = y0 + tileH + 14
        val num = "#${row.index.toString().padStart(2, '0')}"
        val title = if (row.name.equals(row.stem, ignoreCase = true)) "$num  ${row.name}" else "$num  ${row.stem} — ${row.name}"
        g.font = nameFont
        g.color = if (hasRed) Color(0xb51818) else Color(0x1f1b17)
        g.drawString(title, FILM_MARGIN + 2, capY1)
        var xCursor = FILM_MARGIN + 2 + g.fontMetrics.stringWidth(title) + 16

        if (row.askedText.isNotEmpty()) {
            g.font = infoFont
            g.color = Color(0x52493d)
            g.drawString(row.askedText, xCursor, capY1)
            xCursor += g.fontMetrics.stringWidth(row.askedText) + 16
        }

        val bendStr = if (row.sharpestBendThick.isFinite()) String.format(Locale.ROOT, "%.2ft", row.sharpestBendThick) else "—"
        val measText = String.format(
            Locale.ROOT,
            "moved>2%%: %d%%   head-only: %.1fs   bend: %s",
            row.movedPct, row.headOnlySec, bendStr,
        )
        g.font = infoFont
        g.color = Color(0x2d2822)
        g.drawString(measText, xCursor, capY1)

        // Caption line 2: Red warnings (or calm OK / still object note).
        val capY2 = y0 + tileH + 30
        if (hasRed) {
            g.font = alertFont
            g.color = Color(0xc81e1e)
            g.drawString("RED: ${row.alerts.joinToString("   |   ")}", FILM_MARGIN + 2, capY2)
        } else if (!row.alive) {
            g.font = infoFont
            g.color = Color(0x7c7468)
            g.drawString("non-living", FILM_MARGIN + 2, capY2)
        }

        g.color = Color(0xded6c5)
        g.drawLine(FILM_MARGIN, y0 + rowH - 3, sheetW - FILM_MARGIN, y0 + rowH - 3)
    }
    g.dispose()
    return bufferedToPicture(img)
}
