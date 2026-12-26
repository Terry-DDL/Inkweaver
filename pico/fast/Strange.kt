// Strange jury mode (IW-172): disturbs real AI answers as an AI slips, renders small three-quarter,
// near, and moving tiles, ranks them by machine checks (loose, eyes, black faces, holes, head-to-body),
// and lays out paged sheets (or a curated worst-N sheet with causes) for human inspection.
package dev.inkweaver.app.fast

import dev.inkweaver.app.form.BaseAnswer
import dev.inkweaver.app.form.disturbAnswer
import dev.inkweaver.app.form.Anatomy
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Face
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.SoundBody
import dev.inkweaver.app.look.Picture
import dev.inkweaver.app.look.SUBJECT_FORM_LIMITS
import dev.inkweaver.app.look.SUBJECT_PAINT_LIMITS
import dev.inkweaver.app.look.SubjectStage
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.system.exitProcess

private const val STRANGE_W = 128
private const val STRANGE_H = 96
private const val PER_SHEET_DEFAULT = 20
private const val PAIR_COLS = 2
private const val TILE_GAP = 2
private const val CELL_GAP = 10
private const val ROW_GAP_S = 8
private const val MARGIN_S = 10
private const val TOP_CAP_H = 16
private const val BOT_CAP_H = 16
private const val HEADER_H_S = 22
private const val PAPER_R = (PAPER_HEX shr 16) and 0xFF
private const val PAPER_G = (PAPER_HEX shr 8) and 0xFF
private const val PAPER_B = PAPER_HEX and 0xFF

private class StrangeMetrics(
    val score: Float,
    val looseCount: Int,
    val looseCm: Float,
    val eyeOffCm: Float,
    val eyeBuried: Int,
    val eyeCount: Int,
    val eyeSizeIssue: String?,
    val blackFacePct: Int,
    val nearCoveragePct: Int,
    val holes: Int,
    val headRatio: Float?,
    val flags: List<String>,
)

private class StrangeOut(
    val idx: Int,
    val seed: Int,
    val baseLabel: String,
    val mutations: String,
    val tiles: Array<Picture?>,
    val metrics: StrangeMetrics,
    val crashed: Boolean,
    val causeNote: String = "",
)

internal fun runStrange(args: Array<String>) {
    var tileW = STRANGE_W
    var tileH = STRANGE_H
    var perSheet = PER_SHEET_DEFAULT
    var picksFile: File? = null
    var reportTsv: File? = null
    val plain = ArrayList<String>()
    var i = 0
    while (i < args.size) {
        when (val a = args[i++]) {
            "--strange" -> Unit
            "--size" -> if (i < args.size) {
                val p = args[i++].split("x")
                tileW = p[0].toInt()
                tileH = p[1].toInt()
            }
            "--per-sheet" -> if (i < args.size) perSheet = args[i++].toInt().coerceAtLeast(1)
            "--picks" -> if (i < args.size) picksFile = resolveFastPath(args[i++])
            "--tsv" -> if (i < args.size) reportTsv = resolveFastPath(args[i++])
            else -> if (!a.startsWith("--")) plain += a
        }
    }
    if (plain.size < 4) {
        println("usage: tools/fast.sh jury --strange <seed> <count> <folder>[,<folder>...] <out.png> [--size 128x96] [--per-sheet 20] [--picks file.tsv] [--tsv out.tsv]")
        exitProcess(2)
    }
    val baseSeed = plain[0].toInt()
    val count = plain[1].toInt()
    val outFile = resolveFastPath(plain.last())
    val folders = plain.subList(2, plain.size - 1).flatMap { it.split(",") }.filter { it.isNotBlank() }.map { resolveFastPath(it) }

    val pool = loadBasePool(folders)
    if (pool.isEmpty()) {
        println("no valid answer JSON files in: ${folders.joinToString { it.path }}")
        exitProcess(1)
    }
    val donors = pool.filter { it.hadEyes && it.design.parts.count { p -> !(p is Ball && p.cut) } >= 2 }
        .ifEmpty { pool.filter { it.hadEyes } }
        .ifEmpty { pool }

    // Deterministic shuffled order of base answers so every base is covered evenly across count.
    val poolOrder = pool.indices.toMutableList().apply { shuffle(Random(baseSeed.toLong() * 31L + 7L)) }

    // Optional curated picks mode: render specific seeds with human causes on one sheet.
    val pickList: List<Pair<Int, String>>? = picksFile?.let { f ->
        if (!f.isFile) {
            println("picks file not found: ${f.path}")
            exitProcess(2)
        }
        f.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
            val tab = line.indexOf('\t')
            if (tab >= 0) line.substring(0, tab).trim().removePrefix("s").toInt() to line.substring(tab + 1).trim()
            else line.removePrefix("s").toInt() to ""
        }
    }

    val targets: List<Pair<Int, String>> = if (pickList != null) {
        pickList.map { (seedVal, note) -> (seedVal - baseSeed) to note }
    } else {
        (0 until count).map { it to "" }
    }

    val started = System.currentTimeMillis()
    val done = AtomicInteger(0)
    val total = targets.size
    val w = if (pickList != null && tileW == STRANGE_W && tileH == STRANGE_H) 180 else tileW
    val h = if (pickList != null && tileW == STRANGE_W && tileH == STRANGE_H) 135 else tileH

    val poolExec = ForkJoinPool(2)
    val rawResults: List<StrangeOut> = try {
        poolExec.submit<List<StrangeOut>> {
            targets.parallelStream().map { (idx, note) ->
                val out = processStrange(baseSeed, idx, pool, donors, poolOrder, w, h, note)
                val n = done.incrementAndGet()
                if (n % 40 == 0 || n == total) {
                    val elapsed = (System.currentTimeMillis() - started) / 1000.0
                    println(String.format(Locale.ROOT, "strange: %d/%d done (%.1f s)", n, total, elapsed))
                }
                out
            }.toList()
        }.get()
    } finally {
        poolExec.shutdown()
    }

    outFile.parentFile?.mkdirs()
    if (pickList != null) {
        // Keep exact order from picks file on one single annotated sheet.
        val sheet = composeWorstSheet(rawResults, w, h)
        writePng(outFile, sheet)
        val secs = (System.currentTimeMillis() - started) / 1000.0
        println(String.format(Locale.ROOT, "strange picks: %d rows -> %s in %.1f s", rawResults.size, outFile.path, secs))
        return
    }

    // Rank descending by machine score (crashes first, then highest score, deterministic tiebreak by seed).
    val ranked = rawResults.sortedWith(compareByDescending<StrangeOut> { it.metrics.score }.thenBy { it.seed })

    if (ranked.size <= perSheet) {
        writePng(outFile, composeStrangePage(ranked, 1, 1, 1, w, h))
    } else {
        val pages = (ranked.size + perSheet - 1) / perSheet
        val stem = outFile.nameWithoutExtension
        val ext = outFile.extension.ifBlank { "png" }
        val dir = outFile.parentFile ?: File(".")
        for (p in 0 until pages) {
            val from = p * perSheet
            val to = min(ranked.size, from + perSheet)
            val pagePic = composeStrangePage(ranked.subList(from, to), p + 1, pages, from + 1, w, h)
            val pageFile = File(dir, String.format(Locale.ROOT, "%s-%02d.%s", stem, p + 1, ext))
            writePng(pageFile, pagePic)
            if (p == 0) writePng(outFile, pagePic)
        }
    }

    reportTsv?.let { tsv ->
        tsv.parentFile?.mkdirs()
        tsv.bufferedWriter().use { bw ->
            bw.write("rank\tseed\tbase\tmutations\tscore\tcrashed\tlooseCnt\tlooseCm\teyeOffCm\teyeBuried\teyeCnt\tblackPct\tnearCovPct\tholes\theadRatio\tflags\n")
            ranked.forEachIndexed { r, o ->
                val m = o.metrics
                bw.write(
                    String.format(
                        Locale.ROOT,
                        "%d\t%d\t%s\t%s\t%.1f\t%b\t%d\t%.1f\t%.1f\t%d\t%d\t%d\t%d\t%d\t%s\t%s\n",
                        r + 1, o.seed, o.baseLabel, o.mutations, m.score, o.crashed,
                        m.looseCount, m.looseCm, m.eyeOffCm, m.eyeBuried, m.eyeCount,
                        m.blackFacePct, m.nearCoveragePct, m.holes,
                        m.headRatio?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "-",
                        m.flags.joinToString("; "),
                    ),
                )
            }
        }
    }

    val secs = (System.currentTimeMillis() - started) / 1000.0
    val flagged = ranked.count { it.metrics.flags.isNotEmpty() }
    val crashed = ranked.count { it.crashed }
    println(
        String.format(
            Locale.ROOT,
            "strange: %d answers from %d bases (%d flagged, %d crashed) -> %s in %.1f s",
            ranked.size, pool.size, flagged, crashed, outFile.path, secs,
        ),
    )
    for (r in 0 until min(25, ranked.size)) {
        val o = ranked[r]
        println(
            String.format(
                Locale.ROOT,
                "  #%03d s%d %-16s [%-16s] score=%5.1f  %s",
                r + 1, o.seed, o.baseLabel, o.mutations, o.metrics.score, o.metrics.flags.joinToString("; "),
            ),
        )
    }
}

private fun loadBasePool(folders: List<File>): List<BaseAnswer> {
    val files = ArrayList<Pair<String, File>>()
    val seen = HashSet<String>()
    for (folder in folders) {
        if (!folder.exists()) continue
        if (folder.isFile && folder.name.endsWith(".json") && !isStrokeArrayFile(folder)) {
            val canon = folder.canonicalPath
            if (seen.add(canon)) files += folder.nameWithoutExtension to folder
            continue
        }
        if (!folder.isDirectory) continue
        val found = folder.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".json") && !isStrokeArrayFile(it) }
            .sortedBy { it.relativeTo(folder).path }
            .toList()
        for (f in found) {
            val canon = f.canonicalPath
            if (!seen.add(canon)) continue
            val rel = f.relativeTo(folder).path.removeSuffix(".json")
            val label = if (rel.contains('/')) rel else "${folder.name}/$rel"
            files += shortBaseLabel(label) to f
        }
    }
    val out = ArrayList<BaseAnswer>()
    for ((label, file) in files) {
        val raw = runCatching { file.readText() }.getOrNull() ?: continue
        val res = DesignParser.parse(raw, stand = false)
        if (res !is DesignResult.Success) continue
        val d = res.design
        if (d.kind == DesignKind.LANDSCAPE) continue
        if (d.parts.none { !(it is Ball && it.cut) }) continue
        out += BaseAnswer(label, d, d.details.any { it is Eye })
    }
    return out
}

private fun shortBaseLabel(raw: String): String {
    val clean = raw.replace("answer-", "").replace("202612", "")
    return if (clean.length <= 18) clean else clean.takeLast(18)
}

private fun processStrange(
    baseSeed: Int,
    idx: Int,
    pool: List<BaseAnswer>,
    donors: List<BaseAnswer>,
    poolOrder: List<Int>,
    w: Int,
    h: Int,
    causeNote: String,
): StrangeOut {
    val entrySeed = baseSeed + idx
    val (base, disturbed, mutLabel) = disturbAnswer(entrySeed, idx, pool, donors, poolOrder)

    val tiles = arrayOfNulls<Picture>(3)
    try {
        // Exact production post-parse pipeline (DesignParser.kt lines 80-81).
        val settled = SoundBody.settle(disturbed)
        val stood = Face.endear(SoundBody.join(SoundBody.shod(settled, Anatomy.standAll(settled))))
        val design = SoundBody.awaken(stood)
        val subjectDesign = subjectOnlyDesign(design)

        val built = FormEngine.build(subjectDesign, SEED, SUBJECT_FORM_LIMITS)
        val world = PaintedWorld.of(built, subjectDesign.skin, SEED, SUBJECT_PAINT_LIMITS)
        val mine = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
        if (mine.isEmpty()) error("no body mesh")

        val stage = SubjectStage(subjectDesign, world, SEED)
        val restBatches = stage.mine
        val front = stage.front
        val ws = stage.worldScale

        // Tile 0: Three-quarter view.
        tiles[0] = renderFramed(restBatches, stage.skin, front + 0.66f, 0.19f, 45f, w, h)
        // Tile 1: Near view (1.5 m before the face).
        val nearPic = renderFaceAt150cm(stage, w, h)
        tiles[1] = nearPic

        // Precompute components and eyes for still + moving detachment checks.
        val bodyBatches = restBatches.indices.filter { restBatches[it].contourBase == null }
        val components = extractComponents(restBatches, bodyBatches)
        val rootIdx = findRootComponent(restBatches, components)
        val bodyLongest = max(stage.x1 - stage.x0, max(stage.y1 - stage.y0, stage.z1 - stage.z0)).coerceAtLeast(0.1f)
        val eyeGroups = findEyeGroups(subjectDesign, restBatches, bodyBatches)
        val skinBatchIdx = restBatches.indexOfFirst { it.texture == PaintTexture.SKIN && it.contourBase == null }
            .let { if (it >= 0) it else bodyBatches.first() }

        val stillPositions = Array(restBatches.size) { restBatches[it].positions }
        val stillLoose = measureLoose(stillPositions, components, rootIdx, ws, bodyLongest)
        val stillEyes = measureEyesStill(stillPositions, skinBatchIdx, eyeGroups, built.sculpture?.field, ws)

        // Tile 2: Moving — walk-out + REAR, tracking worst loose / eye separation and capturing the worst frame.
        val farEye = floatArrayOf(0f, 1.6f, 20f)
        var maxMovingLooseCm = 0f
        var maxMovingLooseCount = 0
        var maxMovingEyeCm = 0f
        var bestFrameGap = -1f
        var bestMotionScore = -1e9f
        var movingBatches: List<PaintedBatch>? = null
        var movingYaw = front + 0.72f
        val restTopY = stage.y1

        fun checkFrame(allowPick: Boolean) {
            val scaleToMeters = max(stage.life.scaleMul, ws)
            val pos = Array(restBatches.size) { stage.localPositions(it) }
            val loose = measureLoose(pos, components, rootIdx, scaleToMeters, bodyLongest)
            val eyeOff = measureEyesMoving(pos, skinBatchIdx, eyeGroups, scaleToMeters)
            if (loose.maxCm > maxMovingLooseCm) {
                maxMovingLooseCm = loose.maxCm
                maxMovingLooseCount = loose.count
            }
            if (eyeOff > maxMovingEyeCm) maxMovingEyeCm = eyeOff
            if (!allowPick) return

            val frameGap = max(loose.maxCm, eyeOff)
            val skinPos = pos[skinBatchIdx]
            var topY = -1e9f
            for (k in 1 until skinPos.size step 3) if (skinPos[k] > topY) topY = skinPos[k]
            val motionScore = (topY - restTopY) + abs(stage.life.pitchDeg) * 0.02f + abs(stage.life.offsetY)

            val take = when {
                movingBatches == null -> true
                frameGap >= LOOSE_MIN_CM && frameGap > bestFrameGap + 0.25f -> true
                bestFrameGap < LOOSE_MIN_CM && frameGap < LOOSE_MIN_CM && motionScore > bestMotionScore -> true
                else -> false
            }
            if (take) {
                if (frameGap > bestFrameGap) bestFrameGap = frameGap
                if (motionScore > bestMotionScore) bestMotionScore = motionScore
                movingYaw = front - stage.life.yaw + 0.72f
                movingBatches = stage.posedBatches(away = max(2.5f, stage.reach * 2.5f))
            }
        }

        val walkFrames = ((CreatureLife.WALK_SEC + 0.2f) / DT).roundToInt()
        for (f in 1..walkFrames) {
            stage.step(DT, f * DT, farEye)
            if (f % 15 == 0 || f == walkFrames) checkFrame(allowPick = f >= walkFrames / 2)
        }
        val rearStep = LifeStep(LifeAction.REAR, strength = 1f, secs = 2.6f)
        stage.life.play(rearStep)
        val rearFrames = (2.6f / DT).roundToInt()
        for (f in 1..rearFrames) {
            val t = (walkFrames + f) * DT
            if (f <= 16) stage.life.play(rearStep)
            stage.step(DT, t, farEye)
            if (f % 5 == 0 || f == rearFrames) checkFrame(allowPick = true)
        }
        tiles[2] = renderFramed(movingBatches ?: restBatches, stage.skin, movingYaw, 0.16f, 45f, w, h)

        val metrics = computeMetrics(
            design = subjectDesign,
            hadEyes = base.hadEyes,
            skinMesh = built.sculpture?.mesh,
            bodyLongest = bodyLongest,
            stillLoose = stillLoose,
            movingLooseCount = maxMovingLooseCount,
            movingLooseCm = maxMovingLooseCm,
            stillEyes = stillEyes,
            movingEyeCm = maxMovingEyeCm,
            nearPic = nearPic,
        )
        return StrangeOut(idx, entrySeed, base.label, mutLabel, tiles, metrics, false, causeNote)
    } catch (t: Throwable) {
        val frame = t.stackTrace.firstOrNull { it.className.startsWith("dev.inkweaver.") }
        val where = frame?.let { " at ${it.fileName}:${it.lineNumber}" }.orEmpty()
        println("  CRASH s$entrySeed (${base.label} [$mutLabel]): ${t.javaClass.simpleName}: ${t.message}$where")
        val err = shortError(t) + where
        for (c in 0 until 3) if (tiles[c] == null) tiles[c] = labelTile("CRASH", w, h, true)
        val metrics = StrangeMetrics(
            score = 10000f,
            looseCount = 0, looseCm = 0f,
            eyeOffCm = 0f, eyeBuried = 0, eyeCount = 0, eyeSizeIssue = null,
            blackFacePct = 0, nearCoveragePct = 0, holes = 0, headRatio = null,
            flags = listOf("CRASH: $err"),
        )
        return StrangeOut(idx, entrySeed, base.label, mutLabel, tiles, metrics, true, causeNote)
    }
}

// ---------- Machine checks (loose, eyes, black faces, holes, head-to-body) ----------

private fun computeMetrics(
    design: FormDesign,
    hadEyes: Boolean,
    skinMesh: FormMesh?,
    bodyLongest: Float,
    stillLoose: LooseReport,
    movingLooseCount: Int,
    movingLooseCm: Float,
    stillEyes: EyeReport,
    movingEyeCm: Float,
    nearPic: Picture,
): StrangeMetrics {
    val flags = ArrayList<String>()
    var score = 0f

    // 1. Loose pieces (still & moving).
    val looseCount = max(stillLoose.count, if (movingLooseCm >= LOOSE_MIN_CM) movingLooseCount else 0)
    val looseCm = max(stillLoose.maxCm, if (movingLooseCm >= LOOSE_MIN_CM) movingLooseCm else 0f)
    if (stillLoose.count > 0) {
        flags += "looseS ${stillLoose.count}(${stillLoose.maxCm.roundToInt()}cm)"
        score += 30f + stillLoose.count * 18f + min(stillLoose.maxCm, 120f) * 1.5f
    }
    if (movingLooseCount > 0 && movingLooseCm >= LOOSE_MIN_CM) {
        flags += "looseM $movingLooseCount(${movingLooseCm.roundToInt()}cm)"
        score += 20f + movingLooseCount * 12f + min(movingLooseCm, 120f) * 1.0f
    }

    // 2. Eyes (off-head, buried, count, unequal/extreme radius).
    val eyeList = design.details.filterIsInstance<Eye>()
    val eyeCount = eyeList.sumOf { (if (it.mirror) 2 else 1).toInt() }
    val eyeOffCm = max(stillEyes.offCm, movingEyeCm)
    if (stillEyes.offCm >= LOOSE_MIN_CM) {
        flags += "eyeOffS ${stillEyes.offCm.roundToInt()}cm"
        score += 35f + min(stillEyes.offCm, 100f) * 2.0f
    }
    if (movingEyeCm >= LOOSE_MIN_CM) {
        flags += "eyeOffM ${movingEyeCm.roundToInt()}cm"
        score += 25f + min(movingEyeCm, 100f) * 1.4f
    }
    if (stillEyes.buriedCount > 0) {
        flags += "eyeBuried ${stillEyes.buriedCount}"
        score += 35f * stillEyes.buriedCount
    }
    if (eyeCount == 1 || eyeCount >= 3 || (hadEyes && eyeCount == 0)) {
        flags += "eyes=$eyeCount"
        score += if (eyeCount == 0) 45f else 38f
    }
    val heads = Anatomy.faceAttachments(design)
    val headSpan = heads.maxOfOrNull { h ->
        val partSpan = h.parts.maxOfOrNull { fp ->
            when (val p = fp.part) {
                is Ball -> maxOf(p.radii.x, p.radii.y, p.radii.z)
                is Box -> maxOf(p.half.x, p.half.y, p.half.z)
                is Limb -> (3 until p.nodes.size step 4).maxOfOrNull { p.nodes[it] } ?: h.radius
            }
        } ?: h.radius
        max(h.radius, partSpan)
    } ?: (bodyLongest * 0.25f)
    var eyeSizeIssue: String? = null
    if (eyeList.isNotEmpty()) {
        val minR = eyeList.minOf { it.radius }
        val maxR = eyeList.maxOf { it.radius }
        if (maxR > minR * 1.55f) {
            eyeSizeIssue = "eyesUnequal"
            flags += String.format(Locale.ROOT, "eyeRatio %.1fx", maxR / minR)
            score += 30f
        }
        if (headSpan > 0.02f) {
            if (maxR / headSpan > 0.52f) {
                eyeSizeIssue = "eyesHuge"
                flags += String.format(Locale.ROOT, "eyeHuge %.0f%%", 100f * maxR / headSpan)
                score += 28f + 30f * (maxR / headSpan - 0.52f)
            } else if (minR / headSpan < 0.045f) {
                eyeSizeIssue = "eyesTiny"
                flags += "eyeTiny"
                score += 20f
            }
        }
    }

    // 3. Black faces & framing in Near tile.
    val (blackPct, meanLuma, covPct) = measureNearPicture(nearPic)
    if (blackPct >= 32 || (covPct >= 4 && meanLuma < 0.20f)) {
        flags += "black ${blackPct}%"
        score += 25f + (blackPct - 25).coerceAtLeast(0) * 1.2f
    }
    if (covPct < 2) {
        flags += "nearEmpty"
        score += 40f
    } else if (covPct > 94) {
        flags += "nearClip ${covPct}%"
        score += 30f
    }

    // 4. Holes & bad mesh topology (open edges, NaNs, collapsed triangles).
    val holes = skinMesh?.let { openEdges(it) } ?: 0
    val nanCount = skinMesh?.let { m -> m.positions.count { !it.isFinite() } + m.normals.count { !it.isFinite() } } ?: 0
    val triCount = skinMesh?.triangleCount ?: 0
    if (holes > 0) {
        flags += "holes $holes"
        score += 30f + min(holes, 200) * 0.8f
    }
    if (nanCount > 0) {
        flags += "nan $nanCount"
        score += 200f
    }
    if (triCount < 40) {
        flags += "tris $triCount"
        score += 60f
    }

    // 5. Head-to-body size ratio (volume-equivalent diameter ratio so thin tails/wings do not skew it).
    val solids = design.parts.filter { !(it is Ball && it.cut) }
    val totalVol = solids.sumOf { (Anatomy.volume(it) * if (it.mirror) 2f else 1f).toDouble() }.toFloat()
    val bodyEquivR = cbrt((totalVol / 4.19f).coerceAtLeast(1e-5f))
    val headRatio: Float? = if (heads.isNotEmpty() && bodyEquivR > 0.02f) {
        heads.maxOf { it.radius } / bodyEquivR
    } else {
        null
    }
    if (headRatio != null) {
        if (solids.size >= 2 && headRatio > 0.88f) {
            flags += String.format(Locale.ROOT, "headBig %.2f", headRatio)
            score += 22f + (headRatio - 0.88f) * 90f
        } else if (headRatio < 0.22f) {
            flags += String.format(Locale.ROOT, "headTiny %.2f", headRatio)
            score += 22f + (0.22f - headRatio) * 140f
        }
    }

    return StrangeMetrics(
        score = score,
        looseCount = looseCount,
        looseCm = looseCm,
        eyeOffCm = eyeOffCm,
        eyeBuried = stillEyes.buriedCount,
        eyeCount = eyeCount,
        eyeSizeIssue = eyeSizeIssue,
        blackFacePct = blackPct,
        nearCoveragePct = covPct,
        holes = holes,
        headRatio = headRatio,
        flags = flags,
    )
}

/** Returns (blackSubjectPct, meanSubjectLuma, subjectCoveragePct) on the near-face picture. */
private fun measureNearPicture(pic: Picture): Triple<Int, Float, Int> {
    val rgb = pic.rgb
    val total = pic.w * pic.h
    var subject = 0
    var black = 0
    var lumaSum = 0.0
    for (i in 0 until total) {
        val r = rgb[i * 3].toInt() and 0xFF
        val g = rgb[i * 3 + 1].toInt() and 0xFF
        val b = rgb[i * 3 + 2].toInt() and 0xFF
        val diff = abs(r - PAPER_R) + abs(g - PAPER_G) + abs(b - PAPER_B)
        if (diff > 24) {
            subject++
            val luma = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
            lumaSum += luma
            if (luma < 0.15) black++
        }
    }
    val covPct = if (total > 0) (subject * 100f / total).roundToInt() else 0
    val blackPct = if (subject > 0) (black * 100f / subject).roundToInt() else 0
    val meanLuma = if (subject > 0) (lumaSum / subject).toFloat() else 1f
    return Triple(blackPct, meanLuma, covPct)
}

private fun openEdges(m: FormMesh): Int {
    val ix = m.indices
    val edges = HashSet<Long>(ix.size * 2)
    fun next(i: Int) = ix[if (i % 3 == 2) i - 2 else i + 1].toLong()
    for (i in ix.indices) edges.add((ix[i].toLong() shl 32) or next(i))
    return ix.indices.count { !edges.contains((next(it) shl 32) or ix[it].toLong()) }
}

private fun composeStrangePage(
    entries: List<StrangeOut>,
    page: Int,
    pages: Int,
    rankStart: Int,
    tileW: Int,
    tileH: Int,
): Picture {
    val cellW = tileW * 3 + TILE_GAP * 2
    val cellH = TOP_CAP_H + tileH + BOT_CAP_H
    val rows = (entries.size + PAIR_COLS - 1) / PAIR_COLS
    val sheetW = MARGIN_S * 2 + PAIR_COLS * cellW + (PAIR_COLS - 1) * CELL_GAP
    val sheetH = MARGIN_S * 2 + HEADER_H_S + rows * cellH + (rows - 1).coerceAtLeast(0) * ROW_GAP_S

    val img = BufferedImage(sheetW, sheetH, BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

    g.color = Color(0xf4efe3)
    g.fillRect(0, 0, sheetW, sheetH)

    // Page header.
    g.font = Font(Font.SANS_SERIF, Font.BOLD, 12)
    g.color = Color(0x3a342c)
    val head = "Strangers  page $page/$pages  (ranks #$rankStart..#${rankStart + entries.size - 1})  —  [3/4 | Near | Moving]"
    g.drawString(head, MARGIN_S, MARGIN_S + 14)
    g.color = Color(0xd2c9b6)
    g.drawLine(MARGIN_S, MARGIN_S + HEADER_H_S - 3, sheetW - MARGIN_S, MARGIN_S + HEADER_H_S - 3)

    val topFont = Font(Font.SANS_SERIF, Font.BOLD, 11)
    val botFont = Font(Font.SANS_SERIF, Font.PLAIN, 10)
    val botBold = Font(Font.SANS_SERIF, Font.BOLD, 10)

    for (i in entries.indices) {
        val e = entries[i]
        val rank = rankStart + i
        val col = i % PAIR_COLS
        val row = i / PAIR_COLS
        val x0 = MARGIN_S + col * (cellW + CELL_GAP)
        val y0 = MARGIN_S + HEADER_H_S + row * (cellH + ROW_GAP_S)

        // Top caption: rank, seed, base, mutations.
        g.font = topFont
        g.color = if (e.crashed) Color(0xb51818) else Color(0x1f1b17)
        val topText = clipText(g, "#$rank s${e.seed} ${e.baseLabel} [${e.mutations}]", cellW)
        g.drawString(topText, x0 + 1, y0 + 12)

        // 3 tiles: 3/4, Near, Moving.
        val tileY = y0 + TOP_CAP_H
        for (t in 0 until 3) {
            val tx = x0 + t * (tileW + TILE_GAP)
            val pic = e.tiles[t] ?: labelTile("—", tileW, tileH, false)
            blitPicture(img, pic, tx, tileY)
            g.color = if (e.crashed) Color(0xc81e1e) else if (e.metrics.flags.isNotEmpty()) Color(0xb87654) else Color(0xd0c7b4)
            g.drawRect(tx, tileY, tileW - 1, tileH - 1)
        }

        // Bottom caption: machine flags or clean metrics.
        val botY = tileY + tileH + 12
        val m = e.metrics
        if (m.flags.isNotEmpty()) {
            g.font = botBold
            g.color = Color(0xc01a1a)
            val flagText = clipText(g, m.flags.joinToString(" | "), cellW)
            g.drawString(flagText, x0 + 1, botY)
        } else {
            g.font = botFont
            g.color = Color(0x6e665b)
            val hr = m.headRatio?.let { String.format(Locale.ROOT, " head=%.2f", it) } ?: ""
            val okText = clipText(g, "ok  eyes=${m.eyeCount} black=${m.blackFacePct}%$hr", cellW)
            g.drawString(okText, x0 + 1, botY)
        }
    }
    g.dispose()
    return bufferedToPicture(img)
}

private fun composeWorstSheet(entries: List<StrangeOut>, tileW: Int, tileH: Int): Picture {
    val notesW = 460
    val rowW = tileW * 3 + TILE_GAP * 2 + 12 + notesW
    val rowH = tileH + 10
    val sheetW = MARGIN_S * 2 + rowW
    val sheetH = MARGIN_S * 2 + HEADER_H_S + entries.size * rowH

    val img = BufferedImage(sheetW, sheetH, BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    g.color = Color(0xf4efe3)
    g.fillRect(0, 0, sheetW, sheetH)

    g.font = Font(Font.SANS_SERIF, Font.BOLD, 13)
    g.color = Color(0x3a342c)
    g.drawString("IW-172 Ten Worst Strangers (3/4 | Near | Moving) — What frightens & probable cause", MARGIN_S, MARGIN_S + 15)
    g.color = Color(0xd2c9b6)
    g.drawLine(MARGIN_S, MARGIN_S + HEADER_H_S - 2, sheetW - MARGIN_S, MARGIN_S + HEADER_H_S - 2)

    val titleFont = Font(Font.SANS_SERIF, Font.BOLD, 12)
    val flagFont = Font(Font.SANS_SERIF, Font.BOLD, 11)
    val bodyFont = Font(Font.SANS_SERIF, Font.PLAIN, 11)

    for (i in entries.indices) {
        val e = entries[i]
        val y0 = MARGIN_S + HEADER_H_S + i * rowH + 4
        for (t in 0 until 3) {
            val tx = MARGIN_S + t * (tileW + TILE_GAP)
            val pic = e.tiles[t] ?: labelTile("—", tileW, tileH, false)
            blitPicture(img, pic, tx, y0)
            g.color = if (e.crashed) Color(0xc81e1e) else Color(0xb87654)
            g.drawRect(tx, y0, tileW - 1, tileH - 1)
        }
        val nx = MARGIN_S + tileW * 3 + TILE_GAP * 2 + 12
        var ny = y0 + 15
        g.font = titleFont
        g.color = Color(0x1f1b17)
        g.drawString(clipText(g, "#${i + 1}  seed ${e.seed}  |  ${e.baseLabel}  [${e.mutations}]", notesW), nx, ny)
        ny += 18
        if (e.metrics.flags.isNotEmpty()) {
            g.font = flagFont
            g.color = Color(0xc01a1a)
            for (line in wrapText(g, "Machine: ${e.metrics.flags.joinToString(" | ")}", notesW).take(2)) {
                g.drawString(line, nx, ny)
                ny += 15
            }
        } else {
            g.font = flagFont
            g.color = Color(0x6e665b)
            g.drawString("Machine: none (missed by machine)", nx, ny)
            ny += 15
        }
        ny += 4
        g.font = bodyFont
        g.color = Color(0x2d2822)
        for (line in wrapText(g, e.causeNote.ifBlank { "(no note)" }, notesW).take(5)) {
            g.drawString(line, nx, ny)
            ny += 15
        }
        g.color = Color(0xded6c5)
        g.drawLine(MARGIN_S, y0 + tileH + 4, sheetW - MARGIN_S, y0 + tileH + 4)
    }
    g.dispose()
    return bufferedToPicture(img)
}

private fun clipText(g: java.awt.Graphics2D, text: String, maxW: Int): String {
    val fm = g.fontMetrics
    if (fm.stringWidth(text) <= maxW) return text
    var end = text.length
    while (end > 3 && fm.stringWidth(text.substring(0, end) + "..") > maxW) end--
    return text.substring(0, end) + ".."
}

private fun wrapText(g: java.awt.Graphics2D, text: String, maxW: Int): List<String> {
    val fm = g.fontMetrics
    val out = ArrayList<String>()
    for (para in text.split('\n')) {
        val words = para.split(' ')
        val cur = StringBuilder()
        for (w in words) {
            val cand = if (cur.isEmpty()) w else "$cur $w"
            if (fm.stringWidth(cand) <= maxW) {
                cur.clear(); cur.append(cand)
            } else {
                if (cur.isNotEmpty()) out += cur.toString()
                cur.clear(); cur.append(w)
            }
        }
        if (cur.isNotEmpty()) out += cur.toString()
    }
    return out
}
