// Strange jury mode (IW-172): disturbs real AI answers as an AI slips, renders small three-quarter,
// near, and moving tiles, ranks them by machine checks (loose, eyes, black faces, holes, head-to-body),
// and lays out paged sheets (or a curated worst-N sheet with causes) for human inspection.
package dev.inkweaver.app.fast

import dev.inkweaver.app.form.Anatomy
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.Curl
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Detail
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Face
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Line
import dev.inkweaver.app.form.Orb
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.SoundBody
import dev.inkweaver.app.form.Spike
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
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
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
private const val MUTATION_KINDS = 12

private class BaseAnswer(
    val label: String,
    val design: FormDesign,
    val hadEyes: Boolean,
)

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
    val rng = Random(entrySeed.toLong() * 2654435761L + 17L)
    val rawBase = pool[poolOrder[Math.floorMod(idx, pool.size)]]

    // Guarantee every disturbance kind is covered cleanly, plus ~45% two-way combinations.
    val k1 = Math.floorMod(idx, MUTATION_KINDS)
    // For eye-specific primary disturbances (missing/extra eye or eye size), prefer a base with eyes.
    val base = if ((k1 == 4 || k1 == 5) && !rawBase.hadEyes && donors.isNotEmpty()) {
        donors[Math.floorMod(idx / MUTATION_KINDS, donors.size)]
    } else {
        rawBase
    }
    val kinds = ArrayList<Int>(2)
    kinds += k1
    if (rng.nextFloat() < 0.45f) {
        var k2 = rng.nextInt(MUTATION_KINDS)
        if (k2 == k1) k2 = (k1 + 1 + rng.nextInt(MUTATION_KINDS - 1)) % MUTATION_KINDS
        if (k2 == 5 && !base.hadEyes) k2 = (k2 + 1) % MUTATION_KINDS
        if (k2 != k1) kinds += k2
    }

    var disturbed = base.design
    val tags = ArrayList<String>(2)
    for (k in kinds) {
        val (next, tag) = disturb(disturbed, k, rng, donors, base.label)
        disturbed = next
        tags += tag
    }
    val mutLabel = tags.joinToString("+")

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

// ---------- The 12 AI-slip disturbances ----------

private fun FormDesign.copyWith(
    parts: List<Part> = this.parts,
    details: List<Detail> = this.details,
    others: List<FormDesign> = this.others,
    atX: Float = this.atX,
    atZ: Float = this.atZ,
    drawnLines: List<FloatArray> = this.drawnLines,
) = FormDesign(
    name, story, kind, viewDistance, skin, parts, details, world, nature, life, declaredLegs, others, atX, atZ, drawnLines,
)

private fun clampP(x: Float, y: Float, z: Float) =
    P3(x.coerceIn(-14f, 14f), y.coerceIn(-0.3f, 14f), z.coerceIn(-14f, 14f))

private fun clampP(p: P3) = clampP(p.x, p.y, p.z)

private fun mapPart(p: Part, mapPt: (P3) -> P3, mapR: (Float) -> Float = { it }): Part = when (p) {
    is Limb -> Limb(
        FloatArray(p.nodes.size).also { out ->
            for (k in p.nodes.indices step 4) {
                val q = clampP(mapPt(P3(p.nodes[k], p.nodes[k + 1], p.nodes[k + 2])))
                out[k] = q.x; out[k + 1] = q.y; out[k + 2] = q.z
                out[k + 3] = mapR(p.nodes[k + 3]).coerceIn(0.015f, 5f)
            }
        },
        p.blend.coerceIn(0f, 0.8f), p.mirror, p.move, p.color, p.pattern,
    )
    is Ball -> Ball(
        clampP(mapPt(p.center)),
        P3(mapR(p.radii.x).coerceIn(0.02f, 5f), mapR(p.radii.y).coerceIn(0.02f, 5f), mapR(p.radii.z).coerceIn(0.02f, 5f)),
        p.cut, p.blend.coerceIn(0f, 0.8f), p.mirror, p.color, p.pattern,
    )
    is Box -> Box(
        clampP(mapPt(p.center)),
        P3(mapR(p.half.x).coerceIn(0.02f, 5f), mapR(p.half.y).coerceIn(0.02f, 5f), mapR(p.half.z).coerceIn(0.02f, 5f)),
        p.round, p.yaw, p.blend.coerceIn(0f, 0.8f), p.mirror,
        p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern,
    )
}.also { it.tag = p.tag }

private fun setPartMirror(p: Part, m: Boolean): Part = when (p) {
    is Limb -> Limb(p.nodes.copyOf(), p.blend, m, p.move, p.color, p.pattern)
    is Ball -> Ball(p.center, p.radii, p.cut, p.blend, m, p.color, p.pattern)
    is Box -> Box(p.center, p.half, p.round, p.yaw, p.blend, m, p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern)
}.also { it.tag = p.tag }

private fun setDetailMirror(d: Detail, m: Boolean): Detail = when (d) {
    is Eye -> Eye(d.center, d.radius, d.look, d.color, m)
    is Spike -> Spike(d.base, d.tip, d.radius, d.color, m)
    is Line -> Line(d.points, d.radius, d.color, m)
    is Fan -> Fan(d.root, d.tips, d.width, d.color, m, d.move, d.web)
    is Curl -> Curl(d.center, d.radius, d.yaw, d.roll, d.color, m)
    is Orb -> Orb(d.center, d.radius, d.color, m)
}.also { it.tag = d.tag }

private fun scaleDetail(d: Detail, s: Float, mapPt: (P3) -> P3): Detail = when (d) {
    is Eye -> Eye(clampP(mapPt(d.center)), (d.radius * s).coerceIn(0.02f, 0.8f), d.look, d.color, d.mirror)
    is Spike -> Spike(clampP(mapPt(d.base)), clampP(mapPt(d.tip)), (d.radius * s).coerceIn(0.01f, 1.5f), d.color, d.mirror)
    is Line -> Line(d.points.map { clampP(mapPt(it)) }, (d.radius * s).coerceIn(0.008f, 0.6f), d.color, d.mirror)
    is Fan -> Fan(clampP(mapPt(d.root)), d.tips.map { clampP(mapPt(it)) }, (d.width * s).coerceIn(0.03f, 2f), d.color, d.mirror, d.move, d.web)
    is Curl -> Curl(clampP(mapPt(d.center)), (d.radius * s).coerceIn(0.04f, 2f), d.yaw, d.roll, d.color, d.mirror)
    is Orb -> Orb(clampP(mapPt(d.center)), (d.radius * s).coerceIn(0.02f, 2f), d.color, d.mirror)
}.also { it.tag = d.tag }

private fun mirrorXDesign(d: FormDesign): FormDesign = d.copyWith(
    parts = d.parts.map { p ->
        when (p) {
            is Limb -> Limb(
                FloatArray(p.nodes.size) { i -> if (i % 4 == 0) (-p.nodes[i]).coerceIn(-14f, 14f) else p.nodes[i] },
                p.blend, p.mirror, p.move, p.color, p.pattern,
            )
            is Ball -> Ball(clampP(-p.center.x, p.center.y, p.center.z), p.radii, p.cut, p.blend, p.mirror, p.color, p.pattern)
            is Box -> Box(
                clampP(-p.center.x, p.center.y, p.center.z), p.half, p.round, -p.yaw, p.blend, p.mirror,
                p.taperX, p.taperZ, -p.shiftX, p.shiftZ, p.color, p.pattern,
            )
        }.also { it.tag = p.tag }
    },
    details = d.details.map { x ->
        when (x) {
            is Eye -> Eye(clampP(-x.center.x, x.center.y, x.center.z), x.radius, P3(-x.look.x, x.look.y, x.look.z), x.color, x.mirror)
            is Spike -> Spike(clampP(-x.base.x, x.base.y, x.base.z), clampP(-x.tip.x, x.tip.y, x.tip.z), x.radius, x.color, x.mirror)
            is Line -> Line(x.points.map { clampP(-it.x, it.y, it.z) }, x.radius, x.color, x.mirror)
            is Fan -> Fan(clampP(-x.root.x, x.root.y, x.root.z), x.tips.map { clampP(-it.x, it.y, it.z) }, x.width, x.color, x.mirror, x.move, x.web)
            is Curl -> Curl(clampP(-x.center.x, x.center.y, x.center.z), x.radius, -x.yaw, -x.roll, x.color, x.mirror)
            is Orb -> Orb(clampP(-x.center.x, x.center.y, x.center.z), x.radius, x.color, x.mirror)
        }.also { it.tag = x.tag }
    },
    others = d.others.map { mirrorXDesign(it) },
    atX = -d.atX,
    drawnLines = d.drawnLines.map { line -> FloatArray(line.size) { i -> if (i % 2 == 0) -line[i] else line[i] } },
)

private fun designBounds(d: FormDesign): FloatArray {
    var x0 = 1e9f; var y0 = 1e9f; var z0 = 1e9f
    var x1 = -1e9f; var y1 = -1e9f; var z1 = -1e9f
    fun add(x: Float, y: Float, z: Float, rx: Float, ry: Float, rz: Float) {
        if (x - rx < x0) x0 = x - rx; if (x + rx > x1) x1 = x + rx
        if (y - ry < y0) y0 = y - ry; if (y + ry > y1) y1 = y + ry
        if (z - rz < z0) z0 = z - rz; if (z + rz > z1) z1 = z + rz
    }
    for (p in d.parts) {
        if (p is Ball && p.cut) continue
        val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
        for (s in sides) when (p) {
            is Limb -> for (k in p.nodes.indices step 4) {
                val r = p.nodes[k + 3]
                add(p.nodes[k], p.nodes[k + 1], p.nodes[k + 2] * s, r, r, r)
            }
            is Ball -> add(p.center.x, p.center.y, p.center.z * s, p.radii.x, p.radii.y, p.radii.z)
            is Box -> add(p.center.x, p.center.y, p.center.z * s, p.half.x, p.half.y, p.half.z)
        }
    }
    if (x0 > x1) return floatArrayOf(-0.5f, 0f, -0.5f, 0.5f, 1f, 0.5f)
    return floatArrayOf(x0, y0, z0, x1, y1, z1)
}

private fun headCluster(d: FormDesign): Pair<Set<Part>, Set<Detail>> {
    val headParts = HashSet<Part>()
    val headDetails = HashSet<Detail>()
    val attachments = Anatomy.faceAttachments(d)
    if (attachments.isNotEmpty()) {
        val main = attachments.first()
        for (fp in main.parts) headParts += fp.part
        val reach = max(main.radius * 1.45f, 0.25f)
        for (det in d.details) {
            val near = Anatomy.points(det).any { pt ->
                val dx = pt.x - main.center.x; val dy = pt.y - main.center.y; val dz = pt.z - main.center.z
                sqrt(dx * dx + dy * dy + dz * dz) <= reach || headParts.any { Anatomy.distance(it, pt) < 0.14f }
            }
            if (near || det is Eye) headDetails += det
        }
    }
    if (headParts.isEmpty()) {
        val solids = d.parts.filter { !(it is Ball && it.cut) }
        val eyes = d.details.filterIsInstance<Eye>()
        if (eyes.isNotEmpty()) {
            val e = eyes.first()
            val nearest = solids.minByOrNull { Anatomy.distance(it, e.center) }
            if (nearest != null) headParts += nearest
            for (det in d.details) {
                if (det is Eye || Anatomy.points(det).any { pt ->
                        hypot(hypot(pt.x - e.center.x, pt.y - e.center.y), pt.z - e.center.z) <= max(e.radius * 4f, 0.35f)
                    }
                ) headDetails += det
            }
        } else if (solids.isNotEmpty()) {
            // Highest part as head proxy for eyeless forms.
            val top = solids.maxBy { Anatomy.centre(it).y }
            headParts += top
            val c = Anatomy.centre(top)
            for (det in d.details) {
                if (Anatomy.points(det).any { pt -> hypot(hypot(pt.x - c.x, pt.y - c.y), pt.z - c.z) <= 0.35f }) {
                    headDetails += det
                }
            }
        }
    }
    return headParts to headDetails
}

private fun disturb(
    d: FormDesign,
    kind: Int,
    rng: Random,
    donors: List<BaseAnswer>,
    selfLabel: String,
): Pair<FormDesign, String> {
    fun signed(lo: Float, hi: Float) = (lo + (hi - lo) * rng.nextFloat()) * if (rng.nextBoolean()) 1f else -1f

    return when (kind) {
        // 0. Mirrored drawing (horizontal x-flip across the whole answer).
        0 -> mirrorXDesign(d) to "mirror"

        // 1. Spine wound in depth (sinusoidal z-wave along x across parts and details).
        1 -> {
            val amp = signed(0.18f, 0.55f)
            val freq = 0.7f + 0.9f * rng.nextFloat()
            val phase = rng.nextFloat() * 6.283f
            fun dz(x: Float) = amp * sin(freq * x + phase)
            d.copyWith(
                parts = d.parts.map { p -> mapPart(p, { q -> P3(q.x, q.y, q.z + dz(q.x)) }) },
                details = d.details.map { x -> Anatomy.moved(x) { q -> clampP(q.x, q.y, q.z + dz(q.x)) } },
            ) to "spineZ"
        }

        // 2. Head beside the plane (head parts & details shifted off z=0).
        2 -> {
            val dz = signed(0.18f, 0.55f)
            val (hp, hd) = headCluster(d)
            val moveDetails = rng.nextFloat() < 0.75f
            d.copyWith(
                parts = d.parts.map { p -> if (p in hp) mapPart(p, { q -> P3(q.x, q.y, q.z + dz) }) else p },
                details = if (moveDetails) d.details.map { x -> if (x in hd) Anatomy.moved(x) { q -> clampP(q.x, q.y, q.z + dz) } else x } else d.details,
            ) to "headZ"
        }

        // 3. A pair without `m` (mirror flag dropped on an eye or mirrored part/detail).
        3 -> {
            val mEyes = d.details.indices.filter { d.details[it] is Eye && d.details[it].mirror }
            val mParts = d.parts.indices.filter { d.parts[it].mirror && !(d.parts[it] is Ball && (d.parts[it] as Ball).cut) }
            val mDets = d.details.indices.filter { d.details[it].mirror }
            when {
                mEyes.isNotEmpty() && (mParts.isEmpty() || rng.nextBoolean()) -> {
                    val idx = mEyes[rng.nextInt(mEyes.size)]
                    d.copyWith(details = d.details.mapIndexed { i, x -> if (i == idx) setDetailMirror(x, false) else x }) to "noM-eye"
                }
                mParts.isNotEmpty() -> {
                    val idx = mParts[rng.nextInt(mParts.size)]
                    d.copyWith(parts = d.parts.mapIndexed { i, p -> if (i == idx) setPartMirror(p, false) else p }) to "noM-part"
                }
                mDets.isNotEmpty() -> {
                    val idx = mDets[rng.nextInt(mDets.size)]
                    d.copyWith(details = d.details.mapIndexed { i, x -> if (i == idx) setDetailMirror(x, false) else x }) to "noM-det"
                }
                else -> {
                    // Explicit L/R pair fallback: drop one side of an off-plane part or eye.
                    val off = d.parts.indices.filter { abs(Anatomy.centre(d.parts[it]).z) > 0.08f }
                    if (off.isNotEmpty()) {
                        val drop = off[rng.nextInt(off.size)]
                        d.copyWith(parts = d.parts.filterIndexed { i, _ -> i != drop }) to "noM-drop"
                    } else d to "noM-none"
                }
            }
        }

        // 4. One eye missing or three eyes.
        4 -> {
            val eyeIndices = d.details.indices.filter { d.details[it] is Eye }
            val makeThree = eyeIndices.isEmpty() || rng.nextBoolean()
            if (!makeThree) {
                val mirrored = eyeIndices.firstOrNull { d.details[it].mirror }
                when {
                    mirrored != null -> d.copyWith(
                        details = d.details.mapIndexed { i, x -> if (i == mirrored) setDetailMirror(x, false) else x },
                    ) to "eye1"
                    eyeIndices.size >= 2 -> {
                        val drop = eyeIndices[rng.nextInt(eyeIndices.size)]
                        d.copyWith(details = d.details.filterIndexed { i, _ -> i != drop }) to "eye1"
                    }
                    else -> d.copyWith(details = d.details.filterIndexed { i, _ -> i != eyeIndices.first() }) to "eye0"
                }
            } else {
                val baseEye = eyeIndices.firstOrNull()?.let { d.details[it] as Eye }
                val extra = if (baseEye != null) {
                    val offsetY = baseEye.radius * (1.2f + 0.8f * rng.nextFloat())
                    val offsetX = signed(0.0f, baseEye.radius * 0.9f)
                    val zPos = if (baseEye.mirror) 0f else signed(0.02f, baseEye.radius * 1.6f)
                    val r = (baseEye.radius * (0.75f + 0.55f * rng.nextFloat())).coerceIn(0.02f, 0.8f)
                    Eye(clampP(baseEye.center.x + offsetX, baseEye.center.y + offsetY, zPos), r, baseEye.look, baseEye.color, false)
                } else {
                    val b = designBounds(d)
                    val cx = (b[0] + b[3]) * 0.5f; val cy = b[1] + (b[4] - b[1]) * 0.72f; val cz = (b[2] + b[5]) * 0.5f
                    val r = ((b[4] - b[1]) * 0.08f).coerceIn(0.03f, 0.25f)
                    Eye(clampP(cx, cy, cz + 0.15f), r, P3(0f, 0f, 1f), 0x222222, false)
                }
                d.copyWith(details = d.details + extra) to "eye3"
            }
        }

        // 5. Eyes twice or a third as large (all eyes or one eye).
        5 -> {
            val big = rng.nextBoolean()
            val factor = if (big) 2.0f + 0.7f * rng.nextFloat() else 0.28f + 0.10f * rng.nextFloat()
            val allEyes = rng.nextBoolean()
            val firstIdx = d.details.indexOfFirst { it is Eye }
            if (firstIdx < 0) {
                d to "eyeSz-none"
            } else {
                d.copyWith(
                    details = d.details.mapIndexed { i, x ->
                        if (x is Eye && (allEyes || i == firstIdx)) {
                            Eye(x.center, (x.radius * factor).coerceIn(0.02f, 0.8f), x.look, x.color, x.mirror)
                        } else x
                    },
                ) to (if (big) "eyeBig" else "eyeSmall")
            }
        }

        // 6. A doubled chain (major limb/part duplicated slightly shifted through itself).
        6 -> {
            val limbs = d.parts.filterIsInstance<Limb>()
            val target = limbs.filter { !it.mirror }.maxByOrNull { Anatomy.volume(it) }
                ?: limbs.maxByOrNull { Anatomy.volume(it) }
            if (target != null && d.parts.size < DesignParser.MAX_PARTS) {
                val dySign = if (rng.nextBoolean()) -1f else 1f
                val dzShift = signed(0.0f, 0.12f)
                val rScale = 0.75f + 0.30f * rng.nextFloat()
                val n = FloatArray(target.nodes.size) { i ->
                    when (i % 4) {
                        1 -> (target.nodes[i] + dySign * 0.42f * target.nodes[i + 2]).coerceIn(-0.3f, 14f)
                        2 -> (target.nodes[i] + dzShift).coerceIn(-14f, 14f)
                        3 -> (target.nodes[i] * rScale).coerceIn(0.015f, 5f)
                        else -> target.nodes[i]
                    }
                }
                val dup = Limb(n, target.blend, target.mirror, null, target.color ?: 0xd9b468, target.pattern)
                d.copyWith(parts = d.parts + dup) to "dupChain"
            } else {
                val solids = d.parts.filter { !(it is Ball && it.cut) }
                val biggest = solids.maxByOrNull { Anatomy.volume(it) }
                if (biggest != null && d.parts.size < DesignParser.MAX_PARTS) {
                    val dup = mapPart(biggest, { q -> P3(q.x + 0.06f, q.y - 0.14f, q.z + 0.08f) }, { r -> r * 0.85f })
                    d.copyWith(parts = d.parts + dup) to "dupPart"
                } else d to "dupNone"
            }
        }

        // 7. Parts 0.1 to 0.6 m off.
        7 -> {
            val solids = d.parts.indices.filter { !(d.parts[it] is Ball && (d.parts[it] as Ball).cut) }
            if (solids.isEmpty()) d to "off-none"
            else {
                val moveCount = if (solids.size >= 3 && rng.nextFloat() < 0.35f) 2 else 1
                val chosen = solids.shuffled(rng).take(moveCount).toSet()
                val dist = 0.10f + 0.50f * rng.nextFloat()
                val theta = rng.nextFloat() * 6.283f
                val phi = (rng.nextFloat() - 0.5f) * 1.4f
                val dx = cos(theta) * cos(phi) * dist
                val dy = sin(theta) * cos(phi) * dist
                val dz = sin(phi) * dist
                d.copyWith(
                    parts = d.parts.mapIndexed { i, p -> if (i in chosen) mapPart(p, { q -> P3(q.x + dx, q.y + dy, q.z + dz) }) else p },
                ) to String.format(Locale.ROOT, "off%.0fcm", dist * 100f)
            }
        }

        // 8. Legs too short or much too long.
        8 -> {
            val b = designBounds(d)
            val hSpan = (b[4] - b[1]).coerceAtLeast(0.2f)
            val lowCut = b[1] + hSpan * 0.38f
            val legIndices = d.parts.indices.filter { i ->
                val p = d.parts[i]
                if (p is Ball && p.cut) return@filter false
                if (p is Limb && p.move == PartMove.STEP) return@filter true
                if (p is Limb) {
                    var minY = 1e9f; var maxY = -1e9f; var minX = 1e9f; var maxX = -1e9f
                    for (k in p.nodes.indices step 4) {
                        val x = p.nodes[k]; val y = p.nodes[k + 1]
                        if (x < minX) minX = x; if (x > maxX) maxX = x
                        if (y < minY) minY = y; if (y > maxY) maxY = y
                    }
                    minY <= lowCut && (maxY - minY) >= 0.14f && (p.mirror || (maxY - minY) >= (maxX - minX) * 0.5f)
                } else false
            }.ifEmpty {
                // Fallback: lowest non-cut parts below mid height.
                val midY = (b[1] + b[4]) * 0.5f
                d.parts.indices.filter { i -> !(d.parts[i] is Ball && (d.parts[i] as Ball).cut) && Anatomy.centre(d.parts[i]).y <= midY }
                    .sortedBy { Anatomy.centre(d.parts[it]).y }.take(2)
            }.toSet()
            val longLegs = rng.nextBoolean()
            val factor = if (longLegs) 1.9f + 1.1f * rng.nextFloat() else 0.25f + 0.20f * rng.nextFloat()
            val newParts = d.parts.mapIndexed { i, p ->
                if (i !in legIndices) p
                else when (p) {
                    is Limb -> {
                        var topY = -1e9f
                        for (k in p.nodes.indices step 4) if (p.nodes[k + 1] > topY) topY = p.nodes[k + 1]
                        Limb(
                            FloatArray(p.nodes.size) { k ->
                                if (k % 4 == 1) (topY + (p.nodes[k] - topY) * factor).coerceIn(-0.3f, 14f) else p.nodes[k]
                            },
                            p.blend, p.mirror, p.move, p.color, p.pattern,
                        ).also { it.tag = p.tag }
                    }
                    is Ball -> {
                        val topY = p.center.y + p.radii.y
                        val ry = (p.radii.y * factor).coerceIn(0.02f, 5f)
                        Ball(clampP(p.center.x, topY - ry, p.center.z), P3(p.radii.x, ry, p.radii.z), p.cut, p.blend, p.mirror, p.color, p.pattern).also { it.tag = p.tag }
                    }
                    is Box -> {
                        val topY = p.center.y + p.half.y
                        val hy = (p.half.y * factor).coerceIn(0.02f, 5f)
                        Box(clampP(p.center.x, topY - hy, p.center.z), P3(p.half.x, hy, p.half.z), p.round, p.yaw, p.blend, p.mirror, p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern).also { it.tag = p.tag }
                    }
                }
            }
            // Keep feet above y = 0 if elongated legs pushed below ground.
            val tmp = d.copyWith(parts = newParts)
            val nb = designBounds(tmp)
            val lift = if (nb[1] < 0f) -nb[1] else 0f
            val lifted = if (lift > 0.01f) {
                tmp.copyWith(
                    parts = tmp.parts.map { p -> mapPart(p, { q -> P3(q.x, q.y + lift, q.z) }) },
                    details = tmp.details.map { x -> Anatomy.moved(x) { q -> clampP(q.x, q.y + lift, q.z) } },
                )
            } else tmp
            lifted to (if (longLegs) "legsLong" else "legsShort")
        }

        // 9. A very thick or very thin body.
        9 -> {
            val thick = rng.nextBoolean()
            val factor = if (thick) 1.85f + 0.95f * rng.nextFloat() else 0.24f + 0.18f * rng.nextFloat()
            val solids = d.parts.filter { !(it is Ball && it.cut) }
            val maxVol = solids.maxOfOrNull { Anatomy.volume(it) } ?: 0f
            val bodySet = solids.filter { !it.mirror || Anatomy.volume(it) >= maxVol * 0.22f }.toSet()
                .ifEmpty { solids.toSet() }
            d.copyWith(
                parts = d.parts.map { p ->
                    if (p !in bodySet) p
                    else when (p) {
                        is Limb -> mapPart(p, { it }, { r -> r * factor })
                        is Ball -> Ball(
                            p.center,
                            P3((p.radii.x * (0.65f + 0.35f * factor)).coerceIn(0.02f, 5f), (p.radii.y * factor).coerceIn(0.02f, 5f), (p.radii.z * factor).coerceIn(0.02f, 5f)),
                            p.cut, p.blend, p.mirror, p.color, p.pattern,
                        ).also { it.tag = p.tag }
                        is Box -> Box(
                            p.center,
                            P3((p.half.x * (0.65f + 0.35f * factor)).coerceIn(0.02f, 5f), (p.half.y * factor).coerceIn(0.02f, 5f), (p.half.z * factor).coerceIn(0.02f, 5f)),
                            p.round, p.yaw, p.blend, p.mirror, p.taperX, p.taperZ, p.shiftX, p.shiftZ, p.color, p.pattern,
                        ).also { it.tag = p.tag }
                    }
                },
            ) to (if (thick) "bodyThick" else "bodyThin")
        }

        // 10. A very big or tiny being.
        10 -> {
            val big = rng.nextBoolean()
            val s = if (big) 2.2f + 1.6f * rng.nextFloat() else 0.22f + 0.18f * rng.nextFloat()
            val b = designBounds(d)
            val cx = (b[0] + b[3]) * 0.5f; val minY = b[1]; val cz = (b[2] + b[5]) * 0.5f
            fun sp(q: P3) = P3(cx + (q.x - cx) * s, minY + (q.y - minY) * s, cz + (q.z - cz) * s)
            d.copyWith(
                parts = d.parts.map { p ->
                    when (p) {
                        is Limb -> Limb(
                            FloatArray(p.nodes.size).also { out ->
                                for (k in p.nodes.indices step 4) {
                                    val q = clampP(sp(P3(p.nodes[k], p.nodes[k + 1], p.nodes[k + 2])))
                                    out[k] = q.x; out[k + 1] = q.y; out[k + 2] = q.z
                                    out[k + 3] = (p.nodes[k + 3] * s).coerceIn(0.015f, 5f)
                                }
                            },
                            (p.blend * s).coerceIn(0f, 0.8f), p.mirror, p.move, p.color, p.pattern,
                        )
                        is Ball -> Ball(
                            clampP(sp(p.center)),
                            P3((p.radii.x * s).coerceIn(0.02f, 5f), (p.radii.y * s).coerceIn(0.02f, 5f), (p.radii.z * s).coerceIn(0.02f, 5f)),
                            p.cut, (p.blend * s).coerceIn(0f, 0.8f), p.mirror, p.color, p.pattern,
                        )
                        is Box -> Box(
                            clampP(sp(p.center)),
                            P3((p.half.x * s).coerceIn(0.02f, 5f), (p.half.y * s).coerceIn(0.02f, 5f), (p.half.z * s).coerceIn(0.02f, 5f)),
                            (p.round * s).coerceIn(0f, 0.5f), p.yaw, (p.blend * s).coerceIn(0f, 0.8f), p.mirror,
                            p.taperX, p.taperZ, (p.shiftX * s).coerceIn(-4f, 4f), (p.shiftZ * s).coerceIn(-4f, 4f), p.color, p.pattern,
                        )
                    }.also { it.tag = p.tag }
                },
                details = d.details.map { x -> scaleDetail(x, s, ::sp) },
            ) to (if (big) "big" else "tiny")
        }

        // 11. Two answers' parts mixed (head of one on the body of another).
        else -> {
            val donor = donors.filter { it.label != selfLabel }.ifEmpty { donors }[rng.nextInt(max(1, donors.size - 1))]
            val (hostHeadP, hostHeadD) = headCluster(d)
            val (donorHeadP, donorHeadD) = headCluster(donor.design)
            val hostBodyParts = d.parts.filter { it !in hostHeadP }
            val keepParts = if (hostBodyParts.any { !(it is Ball && it.cut) }) hostBodyParts else d.parts.take(max(1, d.parts.size - 1))
            val keepDetails = d.details.filter { it !in hostHeadD && it !is Eye }

            // Find host head anchor and donor head anchor.
            val hostAnchor = if (hostHeadP.isNotEmpty()) {
                avgCentre(hostHeadP)
            } else {
                val b = designBounds(d)
                P3((b[0] + b[3]) * 0.5f, b[4], (b[2] + b[5]) * 0.5f)
            }
            val donorHeadList = donorHeadP.ifEmpty { donor.design.parts.take(1).toSet() }
            val donorAnchor = avgCentre(donorHeadList)
            val dx = hostAnchor.x - donorAnchor.x
            val dy = hostAnchor.y - donorAnchor.y
            val dz = hostAnchor.z - donorAnchor.z

            val movedHeadParts = donorHeadList.map { p -> mapPart(p, { q -> P3(q.x + dx, q.y + dy, q.z + dz) }) }
            val movedHeadDetails = donorHeadD.map { x -> Anatomy.moved(x) { q -> clampP(q.x + dx, q.y + dy, q.z + dz) } }
            val mergedParts = (keepParts + movedHeadParts).take(DesignParser.MAX_PARTS)
            val mergedDetails = (keepDetails + movedHeadDetails).take(DesignParser.MAX_DETAILS)
            d.copyWith(parts = mergedParts, details = mergedDetails) to "mix(${donor.label.substringAfterLast('/')})"
        }
    }
}

private fun avgCentre(parts: Collection<Part>): P3 {
    var sx = 0f; var sy = 0f; var sz = 0f
    for (p in parts) {
        val c = Anatomy.centre(p)
        sx += c.x; sy += c.y; sz += c.z
    }
    val n = parts.size.coerceAtLeast(1).toFloat()
    return P3(sx / n, sy / n, sz / n)
}

// ---------- Sheet composition: paged 2-up triplet grids & curated worst-N sheet ----------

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
