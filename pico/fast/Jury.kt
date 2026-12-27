// The jury sheet (IW-164): one row per answer JSON in a folder, showing drawing, own being without AI,
// front, three-quarter, side, 1.5 m before the face, worst moment of rearing, and after 20 s of free life,
// with machine-detected faults in red underneath.
package dev.inkweaver.app.fast

import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.LocalDesign
import dev.inkweaver.app.form.SculptField
import dev.inkweaver.app.look.Picture
import dev.inkweaver.app.look.SUBJECT_FORM_LIMITS
import dev.inkweaver.app.look.SUBJECT_PAINT_LIMITS
import dev.inkweaver.app.look.SubjectStage
import dev.inkweaver.app.look.faceCenterOf
import dev.inkweaver.app.look.frameTwoThirds
import dev.inkweaver.app.look.renderBeing
import dev.inkweaver.app.look.skinSampler
import dev.inkweaver.app.look.subjectOnlyDesign
import dev.inkweaver.app.look.writePng
import dev.inkweaver.app.paint.CreatureLife
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.PaintedBatch
import dev.inkweaver.app.paint.PaintedWorld
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import java.util.concurrent.ForkJoinPool
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.system.exitProcess

private const val COLS = 8
private const val DEFAULT_W = 240
private const val DEFAULT_H = 180
private const val GAP = 4
private const val MARGIN = 10
private const val HEADER_H = 26
private const val CAPTION_H = 26
private const val ROW_GAP = 6
internal const val SEED = 7L
internal const val DT = 1f / 30f
internal const val PAPER_HEX = 0xece5d4
private const val PAPER_LIGHT_HEX = 0xf7f3e8
internal const val LOOSE_MIN_CM = 2.0f

private val HEADERS = arrayOf(
    "Drawing", "Own (no AI)", "Front", "3/4", "Side", "1.5m Face", "Worst Rear", "20s Free Life",
)
private val OWN_HEADERS = arrayOf("Drawing", "Own Front", "Own 3/4", "Own Side")

private class RowOut(
    val index: Int,
    val stem: String,
    val name: String,
    val tiles: Array<Picture?>,
    val alerts: List<String>,
    val crashed: Boolean,
)

internal class Component(val batchIdx: Int, val verts: IntArray)

internal class EyeGroup(
    val batchIdx: Int,
    val verts: IntArray,
    val center: FloatArray,
    val look: FloatArray,
    val radius: Float,
)

internal class LooseReport(val count: Int, val maxCm: Float)

internal class EyeReport(val offCm: Float, val buriedCount: Int)

internal fun resolveFastPath(raw: String): File {
    val f = File(raw)
    if (f.isAbsolute) return f
    val cwd = System.getProperty("fast.cwd")
    return if (!cwd.isNullOrBlank()) File(cwd, raw) else f
}

fun main(args: Array<String>) {
    if (args.any { it == "--film" }) {
        runFilm(args)
        return
    }
    if (args.any { it == "--strange" }) {
        runStrange(args)
        return
    }
    if (args.any { it == "--scrawl" }) {
        runScrawl(args)
        return
    }
    var tileW = DEFAULT_W
    var tileH = DEFAULT_H
    var ownOnly = false
    val plain = ArrayList<String>()
    var i = 0
    while (i < args.size) {
        val a = args[i++]
        if (a == "--size" && i < args.size) {
            val parts = args[i++].split("x")
            tileW = parts[0].toInt()
            tileH = parts[1].toInt()
        } else if (a == "--own") {
            ownOnly = true
        } else if (!a.startsWith("--")) {
            plain += a
        }
    }
    if (plain.size != 2) {
        println("usage: tools/fast.sh jury <folder> <out.png> [--own] [--size 240x180]")
        println("       tools/fast.sh jury --film <folder> <out.png> [--size 144x108]")
        println("       tools/fast.sh jury --strange <seed> <count> <folder> <out.png> [--size 128x96]")
        println("       tools/fast.sh jury --scrawl <seed> <count> <folder> <out.png> [--size 128x96]")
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
    val items: List<Pair<String, File?>> = if (jsonFiles.isNotEmpty()) {
        jsonFiles.map { it.nameWithoutExtension to it }
    } else if (ownOnly) {
        folder.listFiles { f -> f.isFile && f.name.endsWith(".png") }
            ?.sortedBy { it.name }
            ?.map { it.nameWithoutExtension to null }
            .orEmpty()
    } else {
        emptyList()
    }
    if (items.isEmpty()) {
        println("no answer JSON files in ${folder.path}")
        exitProcess(1)
    }

    val started = System.currentTimeMillis()
    val pool = ForkJoinPool(2)
    val rows: List<RowOut> = try {
        pool.submit<List<RowOut>> {
            items.indices.toList().parallelStream().map { idx ->
                val (stem, jsonFile) = items[idx]
                if (ownOnly) processOwnRow(idx + 1, folder, stem, jsonFile, tileW, tileH)
                else processRow(idx + 1, jsonFile!!, tileW, tileH)
            }.toList()
        }.get()
    } finally {
        pool.shutdown()
    }

    val headers = if (ownOnly) OWN_HEADERS else HEADERS
    val sheet = composeSheet(rows, headers, tileW, tileH)
    outFile.parentFile?.mkdirs()
    writePng(outFile, sheet)
    val secs = (System.currentTimeMillis() - started) / 1000.0
    val flagged = rows.count { it.alerts.isNotEmpty() }
    val crashed = rows.count { it.crashed }
    println(String.format(Locale.ROOT, "jury: %d rows (%d flagged, %d crashed) -> %s in %.1f s", rows.size, flagged, crashed, outFile.path, secs))
    for (r in rows) if (r.alerts.isNotEmpty()) {
        println("  #${r.index.toString().padStart(2, '0')} ${r.stem} (${r.name}): ${r.alerts.joinToString("; ")}")
    }
}

internal fun isStrokeArrayFile(file: File): Boolean = runCatching {
    val head = file.bufferedReader().use { r ->
        var ch = r.read()
        while (ch != -1 && ch.toChar().isWhitespace()) ch = r.read()
        ch.toChar()
    }
    head == '['
}.getOrDefault(false)

private fun processRow(index: Int, jsonFile: File, w: Int, h: Int): RowOut {
    val stem = jsonFile.nameWithoutExtension
    val tiles = arrayOfNulls<Picture>(COLS)
    val alerts = ArrayList<String>()
    var designName = stem
    var crashed = false

    // Columns 1 & 2: drawing PNG + own being without AI (isolated so an answer crash never hides the drawing).
    val pngFile = File(jsonFile.parentFile, "$stem.png")
    if (pngFile.isFile) {
        try {
            val img = ImageIO.read(pngFile) ?: error("unreadable png")
            tiles[0] = renderDrawingTile(img, w, h)
            tiles[1] = buildOwnBeingTile(img, stem.hashCode().toLong() and 0xFFFFFFL, w, h)
        } catch (t: Throwable) {
            alerts += "own crash: ${shortError(t)}"
            tiles[1] = tiles[1] ?: labelTile("own crash", w, h, true)
        }
    } else {
        tiles[0] = labelTile("no drawing", w, h, false)
        tiles[1] = labelTile("no drawing", w, h, false)
    }

    // Columns 3..8: the AI answer, views, rearing, 20s free life, and machine checks.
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

        if (mine.isEmpty()) {
            if (design.kind == DesignKind.LANDSCAPE) {
                for (c in 2 until COLS) tiles[c] = labelTile("landscape", w, h, false)
                return RowOut(index, stem, designName, tiles, alerts, false)
            }
            error("no body")
        }

        val stage = SubjectStage(subjectDesign, world, SEED)
        val restBatches = stage.mine
        val front = stage.front
        val ws = stage.worldScale

        // Col 3: Front, Col 4: Three-quarter, Col 5: Side — each fills ~2/3 of the frame.
        tiles[2] = renderFramed(restBatches, stage.skin, front, 0.08f, 45f, w, h)
        tiles[3] = renderFramed(restBatches, stage.skin, front + 0.66f, 0.19f, 45f, w, h)
        tiles[4] = renderFramed(restBatches, stage.skin, front + (PI / 2).toFloat(), 0.12f, 45f, w, h)

        // Col 6: 1.5 m before the face (world metres).
        tiles[5] = renderFaceAt150cm(stage, w, h)

        // Precompute components and eyes once for fast still & moving detachment checks.
        val bodyBatches = restBatches.indices.filter { restBatches[it].contourBase == null }
        val components = extractComponents(restBatches, bodyBatches)
        val rootIdx = findRootComponent(restBatches, components)
        val bodyLongest = max(stage.x1 - stage.x0, max(stage.y1 - stage.y0, stage.z1 - stage.z0)).coerceAtLeast(0.1f)
        val eyeGroups = findEyeGroups(subjectDesign, restBatches, bodyBatches)
        val skinBatchIdx = restBatches.indexOfFirst { it.texture == PaintTexture.SKIN && it.contourBase == null }
            .let { if (it >= 0) it else bodyBatches.first() }

        // Still checks at rest.
        val stillPositions = Array(restBatches.size) { restBatches[it].positions }
        val stillLoose = measureLoose(stillPositions, components, rootIdx, ws, bodyLongest)
        val stillEyes = measureEyesStill(stillPositions, skinBatchIdx, eyeGroups, built.sculpture?.field, ws)

        // Col 8 simulation: 20 s of free life from rest.
        val viewer = floatArrayOf(0f, 1.6f, 7f)
        var maxMovingLooseCm = 0f
        var maxMovingLooseCount = 0
        var maxMovingEyeCm = 0f

        fun sampleMoving(scaleToMeters: Float) {
            val pos = Array(restBatches.size) { stage.localPositions(it) }
            val loose = measureLoose(pos, components, rootIdx, scaleToMeters, bodyLongest)
            if (loose.maxCm > maxMovingLooseCm) {
                maxMovingLooseCm = loose.maxCm
                maxMovingLooseCount = loose.count
            }
            val eyeOff = measureEyesMoving(pos, skinBatchIdx, eyeGroups, scaleToMeters)
            if (eyeOff > maxMovingEyeCm) maxMovingEyeCm = eyeOff
        }

        val freeFrames = (20f / DT).roundToInt()
        for (f in 0..freeFrames) {
            stage.step(DT, f * DT, viewer)
            if (f > 90 && (f % 15 == 0 || f == freeFrames)) {
                sampleMoving(max(stage.life.scaleMul, ws))
            }
        }
        val freeYaw = front - stage.life.yaw + 0.66f
        val freePosed = stage.posedBatches(away = max(2.5f, stage.reach * 2.5f))
        tiles[7] = renderFramed(freePosed, stage.skin, freeYaw, 0.18f, 45f, w, h)

        // Col 7 simulation: reset, finish walk-out cleanly, trigger REAR, find worst moment of rearing.
        stage.life.reset()
        val farEye = floatArrayOf(0f, 1.6f, 20f)
        val settleFrames = ((CreatureLife.WALK_SEC + 0.2f) / DT).roundToInt()
        for (f in 0..settleFrames) stage.step(DT, f * DT, farEye)
        val rearStep = LifeStep(LifeAction.REAR, strength = 1f, secs = 3.0f)
        stage.life.play(rearStep)

        var bestLooseCm = -1f
        var bestPeakScore = -1e9f
        var worstRearBatches: List<PaintedBatch>? = null
        var worstRearYaw = front + 0.78f
        val restTopY = stage.y1
        val rearFrames = (3.4f / DT).roundToInt()

        for (f in 1..rearFrames) {
            val t = (settleFrames + f) * DT
            if (f <= 18) stage.life.play(rearStep)
            stage.step(DT, t, farEye)
            if (f % 3 != 0 && f != rearFrames) continue

            val scaleToMeters = max(stage.life.scaleMul, ws)
            val pos = Array(restBatches.size) { stage.localPositions(it) }
            val loose = measureLoose(pos, components, rootIdx, scaleToMeters, bodyLongest)
            val eyeOff = measureEyesMoving(pos, skinBatchIdx, eyeGroups, scaleToMeters)
            if (loose.maxCm > maxMovingLooseCm) {
                maxMovingLooseCm = loose.maxCm
                maxMovingLooseCount = loose.count
            }
            if (eyeOff > maxMovingEyeCm) maxMovingEyeCm = eyeOff

            val frameGap = max(loose.maxCm, eyeOff)
            // Secondary score picks the highest peak of the rear when nothing detaches.
            val skinPos = pos[skinBatchIdx]
            var topY = -1e9f
            for (k in 1 until skinPos.size step 3) if (skinPos[k] > topY) topY = skinPos[k]
            val peakScore = (topY - restTopY) + stage.life.pitchDeg * 0.02f + stage.life.offsetY

            val isWorse = when {
                frameGap >= LOOSE_MIN_CM && frameGap > bestLooseCm + 0.25f -> true
                bestLooseCm < LOOSE_MIN_CM && frameGap < LOOSE_MIN_CM && peakScore > bestPeakScore -> true
                else -> false
            }
            if (isWorse || worstRearBatches == null) {
                if (frameGap > bestLooseCm) bestLooseCm = frameGap
                if (peakScore > bestPeakScore) bestPeakScore = peakScore
                worstRearYaw = front - stage.life.yaw + 0.78f
                worstRearBatches = stage.posedBatches(away = max(2.5f, stage.reach * 2.5f))
            }
        }
        tiles[6] = renderFramed(worstRearBatches ?: restBatches, stage.skin, worstRearYaw, 0.16f, 45f, w, h)

        // Assemble machine alerts (shown in red under the row).
        if (stillLoose.count > 0) alerts += "loose still ${stillLoose.count} (${stillLoose.maxCm.roundToInt()}cm)"
        if (maxMovingLooseCount > 0 && maxMovingLooseCm >= LOOSE_MIN_CM) {
            alerts += "loose moving $maxMovingLooseCount (${maxMovingLooseCm.roundToInt()}cm)"
        }
        val eyeIssues = ArrayList<String>()
        if (stillEyes.offCm >= LOOSE_MIN_CM) eyeIssues += "still ${stillEyes.offCm.roundToInt()}cm"
        if (maxMovingEyeCm >= LOOSE_MIN_CM) eyeIssues += "moving ${maxMovingEyeCm.roundToInt()}cm"
        if (stillEyes.buriedCount > 0) eyeIssues += "buried ${stillEyes.buriedCount}"
        if (eyeIssues.isNotEmpty()) alerts += "eyes off head (${eyeIssues.joinToString(", ")})"
    } catch (t: Throwable) {
        crashed = true
        alerts += "CRASH: ${shortError(t)}"
        for (c in 2 until COLS) if (tiles[c] == null) tiles[c] = labelTile("CRASH", w, h, true)
    }

    return RowOut(index, stem, designName, tiles, alerts, crashed)
}

internal fun shortError(t: Throwable): String {
    val name = t.javaClass.simpleName
    val msg = t.message?.replace('\n', ' ')?.trim().orEmpty()
    val joined = if (msg.isEmpty()) name else "$name: $msg"
    return if (joined.length > 70) joined.take(67) + "..." else joined
}

internal fun renderFramed(
    batches: List<PaintedBatch>,
    skin: ((Float, Float, FloatArray) -> Unit)?,
    yawRad: Float,
    elevRad: Float,
    fovDeg: Float,
    w: Int,
    h: Int,
): Picture {
    val (eye, target) = frameTwoThirds(batches, yawRad, elevRad, fovDeg, w, h, fill = 0.67f)
    val dist = sqrt(
        (eye[0] - target[0]) * (eye[0] - target[0]) +
            (eye[1] - target[1]) * (eye[1] - target[1]) +
            (eye[2] - target[2]) * (eye[2] - target[2]),
    )
    val withContours = batches.map { b ->
        if (b.contourBase == null) b
        else {
            val far = dev.inkweaver.app.paint.Contours.batchAtDistance(b, dist).positions
            PaintedBatch(b.texture, b.layer, far, b.uvs, b.colors, b.inkColors, b.indices, b.transparent, b.twoSided)
        }
    }
    return renderBeing(withContours, skin, eye, target, fovDeg, w, h, PAPER_HEX)
}

/** Places the camera 1.5 real-world metres before the face, looking straight at it. */
internal fun renderFaceAt150cm(stage: SubjectStage, w: Int, h: Int): Picture {
    val batches = stage.mine
    val face = faceCenterOf(stage.design, batches, stage.front)
    val fx = cos(stage.front); val fz = sin(stage.front)
    val ws = stage.worldScale
    // Find front-most vertex near the face height so 1.5 m is measured in front of the snout, never inside it.
    var maxFwd = face[0] * fx + face[2] * fz
    val spanY = max(0.3f, (stage.y1 - stage.y0) * 0.45f)
    for (b in batches) if (b.contourBase == null) {
        val p = b.positions
        for (i in p.indices step 3) {
            if (abs(p[i + 1] - face[1]) <= spanY) {
                val fwd = p[i] * fx + p[i + 2] * fz
                if (fwd > maxFwd) maxFwd = fwd
            }
        }
    }
    val snoutOffset = (maxFwd - (face[0] * fx + face[2] * fz)).coerceAtLeast(0f)
    val distDrawing = snoutOffset + 1.5f / ws.coerceAtLeast(0.05f)
    val eye = floatArrayOf(face[0] + fx * distDrawing, face[1] + 0.04f / ws, face[2] + fz * distDrawing)
    val withContours = batches.map { b ->
        if (b.contourBase == null) b
        else {
            val far = dev.inkweaver.app.paint.Contours.batchAtDistance(b, 1.5f).positions
            PaintedBatch(b.texture, b.layer, far, b.uvs, b.colors, b.inkColors, b.indices, b.transparent, b.twoSided)
        }
    }
    return renderBeing(withContours, stage.skin, eye, face, 55f, w, h, PAPER_HEX)
}

// ---------- PNG drawing tile & tracing strokes for own being without AI ----------

private fun renderDrawingTile(img: BufferedImage, w: Int, h: Int): Picture {
    val tile = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
    val g = tile.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
    g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
    g.color = Color.WHITE
    g.fillRect(0, 0, w, h)

    // Crop around ink bounding box if possible so small drawings on big canvases still read clearly.
    val pad = 8
    val availW = w - pad * 2
    val availH = h - pad * 2
    val s = min(availW.toFloat() / img.width, availH.toFloat() / img.height)
    val dw = max(1, (img.width * s).roundToInt())
    val dh = max(1, (img.height * s).roundToInt())
    val dx = (w - dw) / 2
    val dy = (h - dh) / 2
    g.drawImage(img, dx, dy, dw, dh, null)
    g.dispose()
    return bufferedToPicture(tile)
}

internal fun ownThreeQuarterYaw(front: Float): Float {
    val fx = cos(front)
    val fz = sin(front)
    return when {
        fz > 0.5f -> (PI / 2).toFloat() + 0.48f
        fx >= 0f -> (PI / 2).toFloat() - 0.50f
        else -> (PI / 2).toFloat() + 0.50f
    }
}

internal fun ownSideYaw(front: Float): Float =
    if (sin(front) > 0.5f) PI.toFloat() else (PI / 2).toFloat()

private fun processOwnRow(index: Int, folder: File, stem: String, jsonFile: File?, w: Int, h: Int): RowOut {
    val tiles = arrayOfNulls<Picture>(OWN_HEADERS.size)
    val alerts = ArrayList<String>()
    var designName = stem
    var crashed = false
    if (jsonFile != null) {
        runCatching {
            val parsed = DesignParser.parse(jsonFile.readText())
            if (parsed is DesignResult.Success && parsed.design.name.isNotBlank()) designName = parsed.design.name
        }
    }
    val pngFile = File(folder, "$stem.png")
    if (!pngFile.isFile) {
        for (c in tiles.indices) tiles[c] = labelTile("no drawing", w, h, false)
        return RowOut(index, stem, designName, tiles, alerts, false)
    }
    try {
        val img = ImageIO.read(pngFile) ?: error("unreadable png")
        tiles[0] = renderDrawingTile(img, w, h)
        val views = buildOwnBeingViews(img, stem.hashCode().toLong() and 0xFFFFFFL, w, h, alerts)
        tiles[1] = views[0]
        tiles[2] = views[1]
        tiles[3] = views[2]
    } catch (t: Throwable) {
        crashed = true
        alerts += "own crash: ${shortError(t)}"
        for (c in 1 until tiles.size) if (tiles[c] == null) tiles[c] = labelTile("own crash", w, h, true)
    }
    return RowOut(index, stem, designName, tiles, alerts, crashed)
}

private fun buildOwnBeingTile(img: BufferedImage, seed: Long, w: Int, h: Int): Picture {
    val (strokes, colors) = tracePngStrokes(img)
    if (strokes.isEmpty()) return labelTile("blank drawing", w, h, false)
    val hasColor = colors.any { c ->
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        max(r, max(g, b)) - min(r, min(g, b)) > 45
    }

    // Match the app's own-being pipeline: LocalDesign.of (which reuses FormEngine.inflate), falling back to FormEngine.inflate.
    val local = LocalDesign.of(strokes, seed, colors = if (hasColor) colors else null)?.design
    if (local != null) {
        val clean = subjectOnlyDesign(local)
        val built = FormEngine.build(clean, seed, SUBJECT_FORM_LIMITS)
        val world = PaintedWorld.of(built, clean.skin, seed, SUBJECT_PAINT_LIMITS)
        val mine = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
        if (mine.isNotEmpty()) {
            val front = BodyFront.angle(clean)
            return renderFramed(mine, skinSampler(world), ownThreeQuarterYaw(front), 0.16f, 45f, w, h)
        }
    }
    val inflated = FormEngine.inflate(strokes, SUBJECT_FORM_LIMITS) ?: return labelTile("no form", w, h, false)
    val world = PaintedWorld.of(inflated, seed, SUBJECT_PAINT_LIMITS)
    val mine = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
    if (mine.isEmpty()) return labelTile("no form", w, h, false)
    return renderFramed(mine, skinSampler(world), (PI / 2).toFloat() + 0.35f, 0.14f, 45f, w, h)
}

/** Returns [Front, 3/4, Side] renders for `--own` mode, plus still loose / eye diagnostics. */
private fun buildOwnBeingViews(
    img: BufferedImage,
    seed: Long,
    w: Int,
    h: Int,
    alerts: MutableList<String>,
): Array<Picture> {
    val (strokes, colors) = tracePngStrokes(img)
    if (strokes.isEmpty()) return Array(3) { labelTile("blank drawing", w, h, false) }
    val hasColor = colors.any { c ->
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        max(r, max(g, b)) - min(r, min(g, b)) > 45
    }
    val local = LocalDesign.of(strokes, seed, colors = if (hasColor) colors else null)?.design
    if (local != null) {
        val clean = subjectOnlyDesign(local)
        val built = FormEngine.build(clean, seed, SUBJECT_FORM_LIMITS)
        val world = PaintedWorld.of(built, clean.skin, seed, SUBJECT_PAINT_LIMITS)
        val mine = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
        if (mine.isNotEmpty()) {
            val stage = SubjectStage(clean, world, seed)
            val restBatches = stage.mine
            val front = stage.front
            val ws = stage.worldScale
            val bodyBatches = restBatches.indices.filter { restBatches[it].contourBase == null }
            val components = extractComponents(restBatches, bodyBatches)
            val rootIdx = findRootComponent(restBatches, components)
            val bodyLongest = max(stage.x1 - stage.x0, max(stage.y1 - stage.y0, stage.z1 - stage.z0)).coerceAtLeast(0.1f)
            val eyeGroups = findEyeGroups(clean, restBatches, bodyBatches)
            val skinBatchIdx = restBatches.indexOfFirst { it.texture == PaintTexture.SKIN && it.contourBase == null }
                .let { if (it >= 0) it else bodyBatches.first() }
            val stillPositions = Array(restBatches.size) { restBatches[it].positions }
            val stillLoose = measureLoose(stillPositions, components, rootIdx, ws, bodyLongest)
            val stillEyes = measureEyesStill(stillPositions, skinBatchIdx, eyeGroups, built.sculpture?.field, ws)
            if (stillLoose.count > 0) alerts += "loose still ${stillLoose.count} (${stillLoose.maxCm.roundToInt()}cm)"
            val eyeIssues = ArrayList<String>()
            if (stillEyes.offCm >= LOOSE_MIN_CM) eyeIssues += "still ${stillEyes.offCm.roundToInt()}cm"
            if (stillEyes.buriedCount > 0) eyeIssues += "buried ${stillEyes.buriedCount}"
            if (eyeIssues.isNotEmpty()) alerts += "eyes off head (${eyeIssues.joinToString(", ")})"
            val skin = stage.skin
            return arrayOf(
                renderFramed(restBatches, skin, front, 0.08f, 45f, w, h),
                renderFramed(restBatches, skin, ownThreeQuarterYaw(front), 0.16f, 45f, w, h),
                renderFramed(restBatches, skin, ownSideYaw(front), 0.10f, 45f, w, h),
            )
        }
    }
    val inflated = FormEngine.inflate(strokes, SUBJECT_FORM_LIMITS) ?: return Array(3) { labelTile("no form", w, h, false) }
    val world = PaintedWorld.of(inflated, seed, SUBJECT_PAINT_LIMITS)
    val mine = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
    if (mine.isEmpty()) return Array(3) { labelTile("no form", w, h, false) }
    val skin = skinSampler(world)
    return arrayOf(
        renderFramed(mine, skin, (PI / 2).toFloat(), 0.08f, 45f, w, h),
        renderFramed(mine, skin, (PI / 2).toFloat() + 0.35f, 0.14f, 45f, w, h),
        renderFramed(mine, skin, PI.toFloat(), 0.10f, 45f, w, h),
    )
}

/**
 * Traces dark ink lines of a drawing PNG into polylines `(x, y)` in PNG pixel coordinates (y down)
 * using downsampled min-luminance thresholding, Zhang-Suen skeletonization, and edge-walk tracing.
 */
internal fun tracePngStrokes(img: BufferedImage): Pair<List<FloatArray>, IntArray> {
    val maxSide = 180
    val scale = max(1f, max(img.width, img.height).toFloat() / maxSide)
    val gw = max(4, ceil(img.width / scale).toInt())
    val gh = max(4, ceil(img.height / scale).toInt())

    val minLum = FloatArray(gw * gh) { 255f }
    val darkRgb = IntArray(gw * gh) { 0x1b1714 }
    for (py in 0 until img.height) {
        val gy = min(gh - 1, (py / scale).toInt())
        for (px in 0 until img.width) {
            val gx = min(gw - 1, (px / scale).toInt())
            val argb = img.getRGB(px, py)
            val a = (argb ushr 24) and 0xFF
            val r = ((argb shr 16) and 0xFF) * a / 255f + 255f * (255 - a) / 255f
            val g = ((argb shr 8) and 0xFF) * a / 255f + 255f * (255 - a) / 255f
            val b = (argb and 0xFF) * a / 255f + 255f * (255 - a) / 255f
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val cell = gy * gw + gx
            if (lum < minLum[cell]) {
                minLum[cell] = lum
                darkRgb[cell] = (r.roundToInt().coerceIn(0, 255) shl 16) or
                    (g.roundToInt().coerceIn(0, 255) shl 8) or
                    b.roundToInt().coerceIn(0, 255)
            }
        }
    }

    var thresh = 200f
    var mask = BooleanArray(gw * gh) { minLum[it] < thresh }
    if (mask.count { it } < 12) {
        thresh = 235f
        mask = BooleanArray(gw * gh) { minLum[it] < thresh }
    }
    if (mask.none { it }) return emptyList<FloatArray>() to IntArray(0)

    zhangSuenThin(mask, gw, gh)

    // Build 8-connected neighbor lists and trace edges.
    val dxs = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
    val dys = intArrayOf(-1, -1, 0, 1, 1, 1, 0, -1)
    val deg = IntArray(gw * gh)
    for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
        val c = y * gw + x
        if (!mask[c]) continue
        var n = 0
        for (k in 0 until 8) if (mask[(y + dys[k]) * gw + (x + dxs[k])]) n++
        deg[c] = n
    }

    val visitedEdge = HashSet<Long>()
    fun edgeKey(a: Int, b: Int) = if (a < b) (a.toLong() shl 32) or b.toLong() else (b.toLong() shl 32) or a.toLong()

    val rawPaths = ArrayList<IntArray>()

    fun walk(start: Int, firstNext: Int) {
        val pts = ArrayList<Int>(32)
        pts += start
        var prev = start
        var cur = firstNext
        visitedEdge += edgeKey(prev, cur)
        pts += cur
        while (true) {
            if (cur == start && pts.size > 2) break
            val cx = cur % gw; val cy = cur / gw
            val pdx = cx - (prev % gw); val pdy = cy - (prev / gw)
            var best = -1
            var bestDot = -2f
            for (k in 0 until 8) {
                val nx = cx + dxs[k]; val ny = cy + dys[k]
                if (nx !in 1 until gw - 1 || ny !in 1 until gh - 1) continue
                val nb = ny * gw + nx
                if (!mask[nb] || edgeKey(cur, nb) in visitedEdge) continue
                val len = hypot(dxs[k].toFloat(), dys[k].toFloat())
                val dot = (dxs[k] * pdx + dys[k] * pdy) / (len * hypot(pdx.toFloat(), pdy.toFloat()).coerceAtLeast(1f))
                if (dot > bestDot) { bestDot = dot; best = nb }
            }
            if (best < 0) break
            visitedEdge += edgeKey(cur, best)
            pts += best
            prev = cur
            cur = best
            if (deg[cur] != 2 && cur != start && pts.size > 3) {
                // Continue through junctions if straight enough, else stop so branches stay distinct.
                if (bestDot < 0.5f) break
            }
        }
        rawPaths += pts.toIntArray()
    }

    // Trace from endpoints first, then junctions, then remaining pure closed loops.
    for (pass in 0..2) {
        for (y in 1 until gh - 1) for (x in 1 until gw - 1) {
            val c = y * gw + x
            if (!mask[c]) continue
            val ok = when (pass) {
                0 -> deg[c] == 1
                1 -> deg[c] >= 3
                else -> deg[c] == 2
            }
            if (!ok) continue
            for (k in 0 until 8) {
                val nb = (y + dys[k]) * gw + (x + dxs[k])
                if (mask[nb] && edgeKey(c, nb) !in visitedEdge) walk(c, nb)
            }
        }
    }

    val strokes = ArrayList<FloatArray>()
    val colors = ArrayList<Int>()
    for (path in rawPaths) {
        if (path.size < 3) continue
        val simplified = rdpSimplify(path, gw, eps = 1.15f)
        if (simplified.size < 2) continue
        val arr = FloatArray(simplified.size * 2)
        var rSum = 0L; var gSum = 0L; var bSum = 0L
        for (i in simplified.indices) {
            val cell = simplified[i]
            arr[i * 2] = (cell % gw + 0.5f) * scale
            arr[i * 2 + 1] = (cell / gw + 0.5f) * scale
            val c = darkRgb[cell]
            rSum += (c shr 16) and 0xFF; gSum += (c shr 8) and 0xFF; bSum += c and 0xFF
        }
        val n = simplified.size
        val col = ((rSum / n).toInt() shl 16) or ((gSum / n).toInt() shl 8) or (bSum / n).toInt()
        strokes += arr
        colors += col
    }
    if (strokes.isEmpty()) {
        // Preserve isolated single-dot drawings (e.g. rough2/23) as a one-point stroke at the ink centroid.
        var sx = 0f; var sy = 0f; var n = 0
        var rSum = 0L; var gSum = 0L; var bSum = 0L
        for (py in 0 until img.height) for (px in 0 until img.width) {
            val argb = img.getRGB(px, py)
            val a = (argb ushr 24) and 0xFF
            val r = ((argb shr 16) and 0xFF) * a / 255f + 255f * (255 - a) / 255f
            val g = ((argb shr 8) and 0xFF) * a / 255f + 255f * (255 - a) / 255f
            val b = (argb and 0xFF) * a / 255f + 255f * (255 - a) / 255f
            if (0.299f * r + 0.587f * g + 0.114f * b < thresh) {
                sx += px; sy += py; n++
                rSum += r.roundToInt(); gSum += g.roundToInt(); bSum += b.roundToInt()
            }
        }
        if (n > 0) {
            val col = ((rSum / n).toInt() shl 16) or ((gSum / n).toInt() shl 8) or (bSum / n).toInt()
            strokes += floatArrayOf(sx / n, sy / n)
            colors += col
        }
    }
    return strokes to colors.toIntArray()
}

private fun zhangSuenThin(mask: BooleanArray, w: Int, h: Int) {
    val drop = BooleanArray(w * h)
    for (iter in 0 until 28) {
        var changed = false
        for (step in 0..1) {
            drop.fill(false)
            for (y in 1 until h - 1) for (x in 1 until w - 1) {
                val c = y * w + x
                if (!mask[c]) continue
                val p2 = if (mask[(y - 1) * w + x]) 1 else 0
                val p3 = if (mask[(y - 1) * w + x + 1]) 1 else 0
                val p4 = if (mask[y * w + x + 1]) 1 else 0
                val p5 = if (mask[(y + 1) * w + x + 1]) 1 else 0
                val p6 = if (mask[(y + 1) * w + x]) 1 else 0
                val p7 = if (mask[(y + 1) * w + x - 1]) 1 else 0
                val p8 = if (mask[y * w + x - 1]) 1 else 0
                val p9 = if (mask[(y - 1) * w + x - 1]) 1 else 0
                val b = p2 + p3 + p4 + p5 + p6 + p7 + p8 + p9
                if (b !in 2..6) continue
                val a = (if (p2 == 0 && p3 == 1) 1 else 0) + (if (p3 == 0 && p4 == 1) 1 else 0) +
                    (if (p4 == 0 && p5 == 1) 1 else 0) + (if (p5 == 0 && p6 == 1) 1 else 0) +
                    (if (p6 == 0 && p7 == 1) 1 else 0) + (if (p7 == 0 && p8 == 1) 1 else 0) +
                    (if (p8 == 0 && p9 == 1) 1 else 0) + (if (p9 == 0 && p2 == 1) 1 else 0)
                if (a != 1) continue
                val cond = if (step == 0) (p2 * p4 * p6 == 0 && p4 * p6 * p8 == 0) else (p2 * p4 * p8 == 0 && p2 * p6 * p8 == 0)
                if (cond) drop[c] = true
            }
            for (k in mask.indices) if (drop[k]) { mask[k] = false; changed = true }
        }
        if (!changed) break
    }
}

private fun rdpSimplify(path: IntArray, gw: Int, eps: Float): IntArray {
    if (path.size <= 3) return path
    val keep = BooleanArray(path.size)
    keep[0] = true; keep[path.lastIndex] = true
    val stack = ArrayDeque<Pair<Int, Int>>()
    // Handle closed loops by splitting at farthest point first.
    if (path.first() == path.last() && path.size > 4) {
        val mid = path.size / 2
        keep[mid] = true
        stack.add(0 to mid); stack.add(mid to path.lastIndex)
    } else {
        stack.add(0 to path.lastIndex)
    }
    while (stack.isNotEmpty()) {
        val (a, b) = stack.removeLast()
        if (b - a <= 1) continue
        val ax = (path[a] % gw).toFloat(); val ay = (path[a] / gw).toFloat()
        val bx = (path[b] % gw).toFloat(); val by = (path[b] / gw).toFloat()
        val dx = bx - ax; val dy = by - ay
        val len = hypot(dx, dy).coerceAtLeast(1e-5f)
        var maxD = -1f; var best = -1
        for (i in a + 1 until b) {
            val px = (path[i] % gw).toFloat(); val py = (path[i] / gw).toFloat()
            val d = abs((px - ax) * dy - (py - ay) * dx) / len
            if (d > maxD) { maxD = d; best = i }
        }
        if (maxD > eps && best > a) {
            keep[best] = true
            stack.add(a to best); stack.add(best to b)
        }
    }
    val out = ArrayList<Int>()
    for (i in path.indices) if (keep[i]) out += path[i]
    return out.toIntArray()
}

// ---------- Machine checks: loose pieces (still & moving, in cm) and eyes not on the head ----------

internal fun extractComponents(batches: List<PaintedBatch>, indices: List<Int>): List<Component> {
    val out = ArrayList<Component>()
    for (bIdx in indices) {
        val b = batches[bIdx]
        val vCount = b.positions.size / 3
        if (vCount == 0) continue
        val parent = IntArray(vCount) { it }
        fun find(v: Int): Int {
            var x = v
            while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
            return x
        }
        val ix = b.indices
        for (t in ix.indices step 3) {
            val a = find(ix[t])
            val c1 = find(ix[t + 1])
            val c2 = find(ix[t + 2])
            if (a != c1) parent[c1] = a
            if (a != c2) parent[c2] = a
        }
        val groups = HashMap<Int, ArrayList<Int>>()
        for (v in 0 until vCount) groups.getOrPut(find(v)) { ArrayList() }.add(v)
        for (verts in groups.values) out += Component(bIdx, verts.toIntArray())
    }
    return out
}

internal fun findRootComponent(batches: List<PaintedBatch>, components: List<Component>): Int {
    var bestSkin = -1; var bestSkinSize = -1
    var bestAny = 0; var bestAnySize = -1
    for (i in components.indices) {
        val c = components[i]
        val sz = c.verts.size
        if (sz > bestAnySize) { bestAnySize = sz; bestAny = i }
        if (batches[c.batchIdx].texture == PaintTexture.SKIN && sz > bestSkinSize) { bestSkinSize = sz; bestSkin = i }
    }
    return if (bestSkin >= 0) bestSkin else bestAny
}

/**
 * Measures connected components that touch neither the main body nor any transitively attached piece.
 * Returns the count of loose pieces (>= [LOOSE_MIN_CM]) and the largest gap in real-world centimetres.
 */
internal fun measureLoose(
    positions: Array<FloatArray>,
    components: List<Component>,
    rootIdx: Int,
    scaleToMeters: Float,
    bodyLongest: Float,
): LooseReport {
    if (components.size <= 1) return LooseReport(0, 0f)
    val s = scaleToMeters.coerceAtLeast(0.05f)
    // A piece within 2 cm (or 2.5% of body length for mesh step tolerance) counts as touching.
    val touchLocal = max(0.02f / s, bodyLongest * 0.025f)
    val cellSize = touchLocal
    val touchSq = touchLocal * touchLocal

    val totalVerts = components.sumOf { it.verts.size }
    val vx = FloatArray(totalVerts); val vy = FloatArray(totalVerts); val vz = FloatArray(totalVerts)
    val next = IntArray(totalVerts) { -1 }
    val head = HashMap<Long, Int>(totalVerts)
    var addedCount = 0

    fun cellKey(ix: Int, iy: Int, iz: Int) = ((ix + 4096L) shl 26) or ((iy + 4096L) shl 13) or (iz + 4096L)
    fun cellOf(v: Float) = floor(v / cellSize).toInt()

    fun addComponent(c: Component) {
        val p = positions[c.batchIdx]
        for (v in c.verts) {
            val x = p[v * 3]; val y = p[v * 3 + 1]; val z = p[v * 3 + 2]
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) continue
            val slot = addedCount++
            vx[slot] = x; vy[slot] = y; vz[slot] = z
            val k = cellKey(cellOf(x), cellOf(y), cellOf(z))
            next[slot] = head.put(k, slot) ?: -1
        }
    }

    fun touchesAttached(c: Component): Boolean {
        val p = positions[c.batchIdx]
        for (v in c.verts) {
            val x = p[v * 3]; val y = p[v * 3 + 1]; val z = p[v * 3 + 2]
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) continue
            val cx = cellOf(x); val cy = cellOf(y); val cz = cellOf(z)
            for (di in -1..1) for (dj in -1..1) for (dk in -1..1) {
                var idx = head[cellKey(cx + di, cy + dj, cz + dk)] ?: continue
                while (idx >= 0) {
                    val dx = vx[idx] - x; val dy = vy[idx] - y; val dz = vz[idx] - z
                    if (dx * dx + dy * dy + dz * dz <= touchSq) return true
                    idx = next[idx]
                }
            }
        }
        return false
    }

    val attached = BooleanArray(components.size)
    attached[rootIdx] = true
    addComponent(components[rootIdx])

    var progress = true
    while (progress) {
        progress = false
        for (i in components.indices) {
            if (attached[i]) continue
            if (touchesAttached(components[i])) {
                attached[i] = true
                addComponent(components[i])
                progress = true
            }
        }
    }

    val looseIndices = ArrayList<Int>()
    var maxGapCm = 0f
    // Sample stride over attached vertices if huge for speed + accuracy.
    val attStep = max(1, addedCount / 2500)
    for (i in components.indices) {
        if (attached[i]) continue
        val c = components[i]
        val p = positions[c.batchIdx]
        val cStep = max(1, c.verts.size / 120)
        var bestSq = Float.POSITIVE_INFINITY
        var k = 0
        while (k < c.verts.size) {
            val v = c.verts[k]
            val x = p[v * 3]; val y = p[v * 3 + 1]; val z = p[v * 3 + 2]
            if (x.isFinite() && y.isFinite() && z.isFinite()) {
                var a = 0
                while (a < addedCount) {
                    val dx = vx[a] - x; val dy = vy[a] - y; val dz = vz[a] - z
                    val d2 = dx * dx + dy * dy + dz * dz
                    if (d2 < bestSq) bestSq = d2
                    a += attStep
                }
            }
            k += cStep
        }
        if (bestSq.isFinite()) {
            val cm = sqrt(bestSq) * s * 100f
            if (cm >= LOOSE_MIN_CM) {
                looseIndices += i
                if (cm > maxGapCm) maxGapCm = cm
            }
        }
    }
    if (looseIndices.size <= 1) return LooseReport(looseIndices.size, maxGapCm)

    // Group touching unattached components into distinct floating islands (e.g. a detached multi-feather fan = 1 piece).
    val islandParent = IntArray(looseIndices.size) { it }
    fun findIsland(u: Int): Int {
        var x = u
        while (islandParent[x] != x) { islandParent[x] = islandParent[islandParent[x]]; x = islandParent[x] }
        return x
    }
    val lHead = HashMap<Long, Int>(looseIndices.size * 16)
    val lMaxVerts = looseIndices.sumOf { components[it].verts.size }
    val lVx = FloatArray(lMaxVerts); val lVy = FloatArray(lMaxVerts); val lVz = FloatArray(lMaxVerts)
    val lOwner = IntArray(lMaxVerts); val lNext = IntArray(lMaxVerts) { -1 }
    var lCount = 0
    for (li in looseIndices.indices) {
        val c = components[looseIndices[li]]
        val p = positions[c.batchIdx]
        for (v in c.verts) {
            val x = p[v * 3]; val y = p[v * 3 + 1]; val z = p[v * 3 + 2]
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) continue
            val cx = cellOf(x); val cy = cellOf(y); val cz = cellOf(z)
            for (di in -1..1) for (dj in -1..1) for (dk in -1..1) {
                var idx = lHead[cellKey(cx + di, cy + dj, cz + dk)] ?: continue
                while (idx >= 0) {
                    val other = lOwner[idx]
                    if (other != li) {
                        val dx = lVx[idx] - x; val dy = lVy[idx] - y; val dz = lVz[idx] - z
                        if (dx * dx + dy * dy + dz * dz <= touchSq) {
                            val ra = findIsland(li); val rb = findIsland(other)
                            if (ra != rb) islandParent[rb] = ra
                        }
                    }
                    idx = lNext[idx]
                }
            }
            val slot = lCount++
            lVx[slot] = x; lVy[slot] = y; lVz[slot] = z; lOwner[slot] = li
            val k = cellKey(cx, cy, cz)
            lNext[slot] = lHead.put(k, slot) ?: -1
        }
    }
    val islands = (looseIndices.indices).map { findIsland(it) }.distinct().size
    return LooseReport(islands, maxGapCm)
}

/** Expands declared eyes (including mirrored pairs) and binds each to its built mesh vertices. */
internal fun findEyeGroups(design: FormDesign, batches: List<PaintedBatch>, bodyBatches: List<Int>): List<EyeGroup> {
    val declared = ArrayList<Triple<FloatArray, FloatArray, Float>>()
    for (e in design.details.filterIsInstance<Eye>()) {
        val len = sqrt(e.look.x * e.look.x + e.look.y * e.look.y + e.look.z * e.look.z).coerceAtLeast(1e-5f)
        val look = floatArrayOf(e.look.x / len, e.look.y / len, e.look.z / len)
        declared += Triple(floatArrayOf(e.center.x, e.center.y, e.center.z), look, e.radius)
        if (e.mirror) {
            declared += Triple(floatArrayOf(e.center.x, e.center.y, -e.center.z), floatArrayOf(look[0], look[1], -look[2]), e.radius)
        }
    }
    if (declared.isEmpty()) return emptyList()

    val detailBatches = bodyBatches.filter { batches[it].texture == PaintTexture.GRAIN }
    return declared.map { (center, look, radius) ->
        val reachSq = max(radius * 2.2f, 0.14f).let { it * it }
        var bestBatch = -1
        var bestVerts = IntArray(0)
        for (bIdx in detailBatches) {
            val p = batches[bIdx].positions
            val matched = ArrayList<Int>()
            for (v in 0 until p.size / 3) {
                val dx = p[v * 3] - center[0]; val dy = p[v * 3 + 1] - center[1]; val dz = p[v * 3 + 2] - center[2]
                if (dx * dx + dy * dy + dz * dz <= reachSq) matched += v
            }
            if (matched.size > bestVerts.size) {
                bestBatch = bIdx
                bestVerts = matched.toIntArray()
            }
        }
        EyeGroup(bestBatch, bestVerts, center, look, radius)
    }
}

internal fun measureEyesStill(
    positions: Array<FloatArray>,
    skinBatchIdx: Int,
    eyes: List<EyeGroup>,
    field: SculptField?,
    worldScale: Float,
): EyeReport {
    if (eyes.isEmpty()) return EyeReport(0f, 0)
    val skin = positions[skinBatchIdx]
    val s = worldScale.coerceAtLeast(0.05f)
    var maxOffCm = 0f
    var buried = 0
    for (eye in eyes) {
        val dLocal = minEyeToSkinDist(positions, skin, eye)
        val cm = dLocal * s * 100f
        if (cm >= LOOSE_MIN_CM && dLocal > eye.radius * 0.45f) {
            if (cm > maxOffCm) maxOffCm = cm
        }
        if (field != null) {
            val fx = eye.center[0] + eye.look[0] * eye.radius * 0.95f
            val fy = eye.center[1] + eye.look[1] * eye.radius * 0.95f
            val fz = eye.center[2] + eye.look[2] * eye.radius * 0.95f
            val sdf = field.sample(fx, fy, fz)
            if (sdf < -eye.radius * 0.35f) buried++
        }
    }
    return EyeReport(maxOffCm, buried)
}

internal fun measureEyesMoving(
    positions: Array<FloatArray>,
    skinBatchIdx: Int,
    eyes: List<EyeGroup>,
    scaleToMeters: Float,
): Float {
    if (eyes.isEmpty()) return 0f
    val skin = positions[skinBatchIdx]
    val s = scaleToMeters.coerceAtLeast(0.05f)
    var maxOffCm = 0f
    for (eye in eyes) {
        if (eye.batchIdx < 0 || eye.verts.isEmpty()) continue
        val dLocal = minEyeToSkinDist(positions, skin, eye)
        val cm = dLocal * s * 100f
        if (cm >= LOOSE_MIN_CM && dLocal > eye.radius * 0.45f && cm > maxOffCm) {
            maxOffCm = cm
        }
    }
    return maxOffCm
}

private fun minEyeToSkinDist(positions: Array<FloatArray>, skin: FloatArray, eye: EyeGroup): Float {
    val skinCount = skin.size / 3
    if (skinCount == 0) return 0f
    val skinStep = max(1, skinCount / 3000)
    var bestSq = Float.POSITIVE_INFINITY
    if (eye.batchIdx >= 0 && eye.verts.isNotEmpty()) {
        val ep = positions[eye.batchIdx]
        val vStep = max(1, eye.verts.size / 40)
        var i = 0
        while (i < eye.verts.size) {
            val v = eye.verts[i]
            val x = ep[v * 3]; val y = ep[v * 3 + 1]; val z = ep[v * 3 + 2]
            if (x.isFinite() && y.isFinite() && z.isFinite()) {
                var k = 0
                while (k < skinCount) {
                    val dx = skin[k * 3] - x; val dy = skin[k * 3 + 1] - y; val dz = skin[k * 3 + 2] - z
                    val d2 = dx * dx + dy * dy + dz * dz
                    if (d2 < bestSq) bestSq = d2
                    k += skinStep
                }
            }
            i += vStep
        }
    } else {
        val x = eye.center[0]; val y = eye.center[1]; val z = eye.center[2]
        var k = 0
        while (k < skinCount) {
            val dx = skin[k * 3] - x; val dy = skin[k * 3 + 1] - y; val dz = skin[k * 3 + 2] - z
            val d2 = dx * dx + dy * dy + dz * dz
            if (d2 < bestSq) bestSq = d2
            k += skinStep
        }
        return (sqrt(bestSq) - eye.radius).coerceAtLeast(0f)
    }
    return if (bestSq.isFinite()) sqrt(bestSq) else 0f
}

// ---------- Sheet composition & labels ----------

internal fun labelTile(text: String, w: Int, h: Int, danger: Boolean): Picture {
    val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    g.color = if (danger) Color(0xf5dede) else Color(PAPER_HEX)
    g.fillRect(0, 0, w, h)
    if (danger) {
        g.color = Color(0xc81e1e)
        g.fillRect(0, 0, w, 5)
    }
    g.font = Font(Font.SANS_SERIF, Font.BOLD, 13)
    g.color = if (danger) Color(0xa81616) else Color(0x7c7468)
    val fm = g.fontMetrics
    g.drawString(text, (w - fm.stringWidth(text)) / 2, (h + fm.ascent - fm.descent) / 2)
    g.dispose()
    return bufferedToPicture(img)
}

private fun composeSheet(rows: List<RowOut>, headers: Array<String>, tileW: Int, tileH: Int): Picture {
    val cols = headers.size
    val sheetW = MARGIN * 2 + cols * tileW + (cols - 1) * GAP
    val rowH = tileH + CAPTION_H + ROW_GAP
    val sheetH = MARGIN * 2 + HEADER_H + rows.size * rowH
    val img = BufferedImage(sheetW, sheetH, BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

    g.color = Color(0xf4efe3)
    g.fillRect(0, 0, sheetW, sheetH)

    // Column headers.
    val headFont = Font(Font.SANS_SERIF, Font.BOLD, 13)
    g.font = headFont
    g.color = Color(0x3a342c)
    val hFm = g.fontMetrics
    for (c in 0 until cols) {
        val x = MARGIN + c * (tileW + GAP)
        val label = headers[c]
        g.drawString(label, x + (tileW - hFm.stringWidth(label)) / 2, MARGIN + hFm.ascent + 2)
    }
    g.color = Color(0xd2c9b6)
    g.drawLine(MARGIN, MARGIN + HEADER_H - 3, sheetW - MARGIN, MARGIN + HEADER_H - 3)

    val nameFont = Font(Font.SANS_SERIF, Font.BOLD, 13)
    val alertFont = Font(Font.SANS_SERIF, Font.BOLD, 13)

    for (rIdx in rows.indices) {
        val row = rows[rIdx]
        val y0 = MARGIN + HEADER_H + rIdx * rowH

        for (c in 0 until cols) {
            val x0 = MARGIN + c * (tileW + GAP)
            val pic = row.tiles[c] ?: labelTile("—", tileW, tileH, false)
            blitPicture(img, pic, x0, y0)
            g.color = if (row.crashed && c >= 1) Color(0xc81e1e) else Color(0xd0c7b4)
            g.drawRect(x0, y0, tileW - 1, tileH - 1)
        }

        // Caption line under the row: number, file stem (if distinct), name, and red machine alerts.
        val capY = y0 + tileH + 17
        val num = "#${row.index.toString().padStart(2, '0')}"
        val title = if (row.name.equals(row.stem, ignoreCase = true)) "$num  ${row.name}" else "$num  ${row.stem}  —  ${row.name}"
        g.font = nameFont
        g.color = Color(0x1f1b17)
        g.drawString(title, MARGIN + 2, capY)

        if (row.alerts.isNotEmpty()) {
            val alertText = row.alerts.joinToString("   |   ")
            g.font = alertFont
            g.color = Color(0xc81e1e)
            val xStart = MARGIN + 2 + g.fontMetrics.stringWidth(title) + 22
            g.drawString(alertText, xStart, capY)
        }

        // Subtle divider between rows.
        g.color = Color(0xded6c5)
        g.drawLine(MARGIN, y0 + rowH - 3, sheetW - MARGIN, y0 + rowH - 3)
    }
    g.dispose()
    return bufferedToPicture(img)
}

internal fun blitPicture(dst: BufferedImage, src: Picture, x0: Int, y0: Int) {
    val rgb = IntArray(src.w * src.h)
    val bytes = src.rgb
    for (i in rgb.indices) {
        val o = i * 3
        rgb[i] = ((bytes[o].toInt() and 0xFF) shl 16) or
            ((bytes[o + 1].toInt() and 0xFF) shl 8) or
            (bytes[o + 2].toInt() and 0xFF)
    }
    dst.setRGB(x0, y0, src.w, src.h, rgb, 0, src.w)
}

internal fun bufferedToPicture(img: BufferedImage): Picture {
    val w = img.width; val h = img.height
    val rgb = IntArray(w * h)
    img.getRGB(0, 0, w, h, rgb, 0, w)
    val out = ByteArray(w * h * 3)
    for (i in rgb.indices) {
        val c = rgb[i]
        out[i * 3] = ((c shr 16) and 0xFF).toByte()
        out[i * 3 + 1] = ((c shr 8) and 0xFF).toByte()
        out[i * 3 + 2] = (c and 0xFF).toByte()
    }
    return Picture(w, h, out)
}
