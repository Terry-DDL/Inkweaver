// Scrawl jury mode (IW-177): disturbs the 48 real drawings as hands do and makes up scrawls
// (broken lines, double/hatched, scribble fill, tiny corner, over edge, few points, single stroke,
// two drawings, letters, spirals, zigzags, 1..5 colours), builds each with LocalDesign, runs 20 s
// of free life, times every drawing, ranks worst first, and lays out paged or curated sheets.
package dev.inkweaver.app.fast

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.LocalDesign
import dev.inkweaver.app.look.Picture
import dev.inkweaver.app.look.SUBJECT_FORM_LIMITS
import dev.inkweaver.app.look.SUBJECT_PAINT_LIMITS
import dev.inkweaver.app.look.SubjectStage
import dev.inkweaver.app.look.renderBeing
import dev.inkweaver.app.look.subjectOnlyDesign
import dev.inkweaver.app.look.writePng
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.PaintedBatch
import dev.inkweaver.app.paint.PaintedWorld
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.Locale
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.system.exitProcess

private const val SHEET_W = 768f
private const val SHEET_H = 640f
private const val SCRAWL_W = 128
private const val SCRAWL_H = 96
private const val SCRAWL_COLS = 5
private const val SCRAWL_PER_SHEET = 16
private const val SCRAWL_GAP = 3
private const val SCRAWL_MARGIN = 10
private const val SCRAWL_HEADER_H = 24
private const val SCRAWL_TOP_H = 16
private const val SCRAWL_BOT_H = 16
private const val SCRAWL_ROW_GAP = 6
private const val SCRAWL_KINDS = 12
private const val SCRAWL_TIME_LIMIT_MS = 1500L

private val SCRAWL_TILES = arrayOf("Drawing", "Front", "3/4", "Side", "20s Free Life")

private val USER_INK_PALETTE = intArrayOf(
    0x1b1714, // sumi ink
    0xc83e2b, // vermilion
    0x2a669c, // azurite blue
    0x2f7d57, // malachite green
    0xd4962a, // golden ochre
    0x7e4d8c, // plum violet
    0xd86f2c, // burnt orange
    0x2a888c, // teal
    0xc85c7e, // rose
    0x6e4a2e, // sepia
)

private class BaseDrawing(
    val label: String,
    val strokes: List<FloatArray>,
    val w: Float,
    val h: Float,
)

private class ScrawlInput(
    val seed: Int,
    val kind: String,
    val baseLabel: String,
    val strokes: List<FloatArray>,
    val colors: IntArray?,
    val drawColors: IntArray,
    val showSheetFrame: Boolean,
    val expectSeparate: Boolean,
    val expectLetters: Boolean,
    val expectNoEyes: Boolean,
)

private class ScrawlMetrics(
    val score: Float,
    val localMs: Long,
    val buildMs: Long,
    val eyeCount: Int,
    val eyeOffCm: Float,
    val eyeBuried: Int,
    val blackPct: Int,
    val holes: Int,
    val balls: Int,
    val limbs: Int,
    val inputClusters: Int,
    val meshIslands: Int,
    val flags: List<String>,
)

private class ScrawlOut(
    val idx: Int,
    val seed: Int,
    val label: String,
    val kind: String,
    val tiles: Array<Picture?>,
    val metrics: ScrawlMetrics,
    val crashed: Boolean,
    val note: String = "",
)

internal fun runScrawl(args: Array<String>) {
    var tileW = SCRAWL_W
    var tileH = SCRAWL_H
    var perSheet = SCRAWL_PER_SHEET
    var picksFile: File? = null
    var reportTsv: File? = null
    var singleThread = false
    val plain = ArrayList<String>()
    var i = 0
    while (i < args.size) {
        when (val a = args[i++]) {
            "--scrawl" -> Unit
            "--serial" -> singleThread = true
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
        println("usage: tools/fast.sh jury --scrawl <seed> <count> <folder>[,<folder>...] <out.png> [--size 128x96] [--per-sheet 16] [--picks file.tsv] [--tsv out.tsv] [--serial]")
        exitProcess(2)
    }
    val baseSeed = plain[0].toInt()
    val count = plain[1].toInt()
    val outFile = resolveFastPath(plain.last())
    val folders = plain.subList(2, plain.size - 1).flatMap { it.split(",") }.filter { it.isNotBlank() }.map { resolveFastPath(it) }

    val bases = loadBaseDrawings(folders)
    if (bases.isEmpty()) {
        println("no PNG drawings in: ${folders.joinToString { it.path }}")
        exitProcess(1)
    }
    val order = bases.indices.toMutableList().apply { shuffle(Random(baseSeed.toLong() * 31L + 7L)) }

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

    val w = if (pickList != null && tileW == SCRAWL_W && tileH == SCRAWL_H) 160 else tileW
    val h = if (pickList != null && tileW == SCRAWL_W && tileH == SCRAWL_H) 120 else tileH

    val started = System.currentTimeMillis()
    val done = AtomicInteger(0)
    val total = targets.size

    // Warm up JIT once so timing of the first entry is not skewed by class loading.
    if (bases.isNotEmpty()) {
        runCatching {
            val warm = LocalDesign.of(bases[0].strokes, 1L)?.design
            if (warm != null) {
                val c = subjectOnlyDesign(warm)
                val b = FormEngine.build(c, 1L, SUBJECT_FORM_LIMITS)
                PaintedWorld.of(b, c.skin, 1L, SUBJECT_PAINT_LIMITS)
            }
        }
    }

    val rawResults: List<ScrawlOut> = if (singleThread) {
        targets.map { (idx, note) ->
            val out = processScrawl(baseSeed, idx, bases, order, w, h, note)
            val n = done.incrementAndGet()
            if (n % 25 == 0 || n == total) {
                println(String.format(Locale.ROOT, "scrawl: %d/%d done (%.1f s)", n, total, (System.currentTimeMillis() - started) / 1000.0))
            }
            out
        }
    } else {
        val exec = ForkJoinPool(2)
        try {
            exec.submit<List<ScrawlOut>> {
                targets.parallelStream().map { (idx, note) ->
                    val out = processScrawl(baseSeed, idx, bases, order, w, h, note)
                    val n = done.incrementAndGet()
                    if (n % 25 == 0 || n == total) {
                        println(String.format(Locale.ROOT, "scrawl: %d/%d done (%.1f s)", n, total, (System.currentTimeMillis() - started) / 1000.0))
                    }
                    out
                }.toList()
            }.get()
        } finally {
            exec.shutdown()
        }
    }

    outFile.parentFile?.mkdirs()
    if (pickList != null) {
        writePng(outFile, composeScrawlSheet(rawResults, 1, 1, 1, w, h, curated = true))
        val secs = (System.currentTimeMillis() - started) / 1000.0
        val maxMs = rawResults.maxOfOrNull { it.metrics.buildMs } ?: 0L
        println(String.format(Locale.ROOT, "scrawl picks: %d rows (max %d ms) -> %s in %.1f s", rawResults.size, maxMs, outFile.path, secs))
        return
    }

    val ranked = rawResults.sortedWith(compareByDescending<ScrawlOut> { it.metrics.score }.thenBy { it.seed })
    if (ranked.size <= perSheet) {
        writePng(outFile, composeScrawlSheet(ranked, 1, 1, 1, w, h, curated = false))
    } else {
        val pages = (ranked.size + perSheet - 1) / perSheet
        val stem = outFile.nameWithoutExtension
        val ext = outFile.extension.ifBlank { "png" }
        val dir = outFile.parentFile ?: File(".")
        for (p in 0 until pages) {
            val from = p * perSheet
            val to = min(ranked.size, from + perSheet)
            val pagePic = composeScrawlSheet(ranked.subList(from, to), p + 1, pages, from + 1, w, h, curated = false)
            val pageFile = File(dir, String.format(Locale.ROOT, "%s-%02d.%s", stem, p + 1, ext))
            writePng(pageFile, pagePic)
            if (p == 0) writePng(outFile, pagePic)
        }
    }

    reportTsv?.let { tsv ->
        tsv.parentFile?.mkdirs()
        tsv.bufferedWriter().use { bw ->
            bw.write("rank\tseed\tkind\tbase\tscore\tcrashed\tlocalMs\tbuildMs\teyes\teyeOffCm\teyeBuried\tblackPct\tholes\tballs\tlimbs\tinClust\tmeshIsl\tflags\n")
            ranked.forEachIndexed { r, o ->
                val m = o.metrics
                bw.write(
                    String.format(
                        Locale.ROOT,
                        "%d\t%d\t%s\t%s\t%.1f\t%b\t%d\t%d\t%d\t%.1f\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%s\n",
                        r + 1, o.seed, o.kind, o.label, m.score, o.crashed,
                        m.localMs, m.buildMs, m.eyeCount, m.eyeOffCm, m.eyeBuried,
                        m.blackPct, m.holes, m.balls, m.limbs, m.inputClusters, m.meshIslands,
                        m.flags.joinToString("; "),
                    ),
                )
            }
        }
    }

    val secs = (System.currentTimeMillis() - started) / 1000.0
    val flagged = ranked.count { it.metrics.flags.isNotEmpty() }
    val crashed = ranked.count { it.crashed }
    val slow = ranked.count { it.metrics.buildMs >= SCRAWL_TIME_LIMIT_MS }
    val maxMs = ranked.maxOfOrNull { it.metrics.buildMs } ?: 0L
    val avgMs = if (ranked.isNotEmpty()) ranked.map { it.metrics.buildMs }.average() else 0.0
    println(
        String.format(
            Locale.ROOT,
            "scrawl: %d drawings from %d bases (%d flagged, %d crashed, %d slow >=1.5s, avg %.0fms max %dms) -> %s in %.1f s",
            ranked.size, bases.size, flagged, crashed, slow, avgMs, maxMs, outFile.path, secs,
        ),
    )
    for (r in 0 until min(30, ranked.size)) {
        val o = ranked[r]
        println(
            String.format(
                Locale.ROOT,
                "  #%03d s%d %-14s %-14s %4dms score=%5.1f  %s",
                r + 1, o.seed, o.kind, o.label, o.metrics.buildMs, o.metrics.score, o.metrics.flags.joinToString("; "),
            ),
        )
    }
}

private fun loadBaseDrawings(folders: List<File>): List<BaseDrawing> {
    val files = ArrayList<Pair<String, File>>()
    val seen = HashSet<String>()
    for (folder in folders) {
        if (!folder.isDirectory) continue
        val found = folder.listFiles { f -> f.isFile && f.name.endsWith(".png") }?.sortedBy { it.name }.orEmpty()
        for (f in found) {
            if (seen.add(f.canonicalPath)) files += "${folder.name}/${f.nameWithoutExtension}" to f
        }
    }
    val out = ArrayList<BaseDrawing>(files.size)
    for ((label, file) in files) {
        val img = runCatching { ImageIO.read(file) }.getOrNull() ?: continue
        val (strokes, _) = tracePngStrokes(img)
        if (strokes.isEmpty()) continue
        out += BaseDrawing(label, strokes, img.width.toFloat(), img.height.toFloat())
    }
    return out
}

// ---------- Generating the 200 hand-disturbed and made-up scrawls ----------

private fun makeScrawlInput(baseSeed: Int, idx: Int, bases: List<BaseDrawing>, order: List<Int>): ScrawlInput {
    val seed = baseSeed + idx
    val rng = Random(seed.toLong() * 2654435761L + 31L)
    val base = bases[order[Math.floorMod(idx, bases.size)]]
    val base2 = bases[order[Math.floorMod(idx * 7 + 13, bases.size)]]

    // Special anchor seeds 0, 1, 2 inside combo or dedicated slots ensure rough2/21, rough2/13, rough2/24 are always included.
    val kindIdx = Math.floorMod(idx, SCRAWL_KINDS)
    var showFrame = false
    var expectSeparate = false
    var expectLetters = false
    var expectNoEyes = false
    var baseLabel = base.label

    val rawStrokes: List<FloatArray>
    val kindName: String

    when (kindIdx) {
        0 -> {
            kindName = "broken"
            rawStrokes = disturbBroken(base.strokes, rng)
        }
        1 -> {
            kindName = "hatched"
            rawStrokes = disturbHatched(base.strokes, rng)
        }
        2 -> {
            kindName = "scribble_fill"
            rawStrokes = disturbScribbleFill(base.strokes, rng)
            expectNoEyes = true
        }
        3 -> {
            kindName = "tiny_corner"
            rawStrokes = disturbTinyCorner(base.strokes, rng)
            showFrame = true
        }
        4 -> {
            kindName = "oversize_edge"
            rawStrokes = disturbOversizeEdge(base.strokes, rng)
            showFrame = true
        }
        5 -> {
            kindName = "few_points"
            baseLabel = "made-up"
            rawStrokes = makeFewPoints(rng)
            expectNoEyes = true
        }
        6 -> {
            kindName = "single_stroke"
            rawStrokes = disturbSingleStroke(base.strokes, rng)
        }
        7 -> {
            kindName = "two_drawings"
            baseLabel = "${base.label.substringAfterLast('/')}+${base2.label.substringAfterLast('/')}"
            rawStrokes = makeTwoDrawings(base.strokes, base2.strokes, rng)
            expectSeparate = true
        }
        8 -> {
            kindName = "letters"
            val (word, strokes) = makeLetters(rng)
            baseLabel = word
            rawStrokes = strokes
            expectLetters = true
            expectSeparate = word.length >= 2
            expectNoEyes = true
        }
        9 -> {
            kindName = "spirals"
            baseLabel = "spiral"
            rawStrokes = makeSpiral(rng)
            expectNoEyes = true
        }
        10 -> {
            kindName = "zigzags"
            baseLabel = "zigzag"
            rawStrokes = makeZigzag(rng)
            expectNoEyes = true
        }
        else -> {
            // Combinations + explicit regression anchors for rough2/21, rough2/13, rough2/24.
            val sub = Math.floorMod(idx / SCRAWL_KINDS, 6)
            when (sub) {
                0 -> {
                    val b21 = bases.firstOrNull { it.label == "rough2/21" } ?: base
                    kindName = "rough2_21"
                    baseLabel = b21.label
                    rawStrokes = jitterStrokes(b21.strokes, rng, 2.5f)
                    expectLetters = true
                    expectSeparate = true
                    expectNoEyes = true
                }
                1 -> {
                    val b13 = bases.firstOrNull { it.label == "rough2/13" } ?: base
                    kindName = "rough2_13"
                    baseLabel = b13.label
                    rawStrokes = jitterStrokes(b13.strokes, rng, 2.5f)
                    expectSeparate = true
                }
                2 -> {
                    val b24 = bases.firstOrNull { it.label == "rough2/24" } ?: base
                    kindName = "rough2_24"
                    baseLabel = b24.label
                    rawStrokes = jitterStrokes(b24.strokes, rng, 2.5f)
                    expectSeparate = true
                }
                3 -> {
                    kindName = "broken+hatch"
                    rawStrokes = disturbHatched(disturbBroken(base.strokes, rng), rng)
                }
                4 -> {
                    kindName = "two+broken"
                    baseLabel = "${base.label.substringAfterLast('/')}+${base2.label.substringAfterLast('/')}"
                    rawStrokes = makeTwoDrawings(disturbBroken(base.strokes, rng), base2.strokes, rng)
                    expectSeparate = true
                }
                else -> {
                    kindName = "single+tiny"
                    rawStrokes = disturbTinyCorner(disturbSingleStroke(base.strokes, rng), rng)
                    showFrame = true
                }
            }
        }
    }

    // Assign 1 to 5 colours per drawing.
    val numColors = 1 + rng.nextInt(5)
    val chosen = ArrayList<Int>(numColors)
    if (numColors == 1) {
        chosen += if (rng.nextFloat() < 0.55f) USER_INK_PALETTE[0] else USER_INK_PALETTE[1 + rng.nextInt(USER_INK_PALETTE.size - 1)]
    } else {
        val shuffled = USER_INK_PALETTE.toMutableList().apply { shuffle(rng) }
        for (c in 0 until numColors) chosen += shuffled[c]
    }
    val drawCols = IntArray(rawStrokes.size) { si ->
        if (numColors == 1) chosen[0]
        else chosen[Math.floorMod(si * 3 + rng.nextInt(numColors), numColors)]
    }
    val passColors = if (numColors == 1 && chosen[0] == USER_INK_PALETTE[0] && rng.nextBoolean()) null else drawCols

    return ScrawlInput(
        seed = seed,
        kind = kindName,
        baseLabel = baseLabel,
        strokes = rawStrokes,
        colors = passColors,
        drawColors = drawCols,
        showSheetFrame = showFrame,
        expectSeparate = expectSeparate,
        expectLetters = expectLetters,
        expectNoEyes = expectNoEyes,
    )
}

private fun boundsOf(strokes: List<FloatArray>): FloatArray {
    var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE
    var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
    for (s in strokes) for (i in s.indices step 2) {
        if (s[i] < x0) x0 = s[i]; if (s[i] > x1) x1 = s[i]
        if (s[i + 1] < y0) y0 = s[i + 1]; if (s[i + 1] > y1) y1 = s[i + 1]
    }
    if (x0 > x1) return floatArrayOf(0f, 0f, 100f, 100f)
    return floatArrayOf(x0, y0, x1, y1)
}

private fun jitterStrokes(strokes: List<FloatArray>, rng: Random, amp: Float): List<FloatArray> =
    strokes.map { s ->
        FloatArray(s.size) { i -> s[i] + (rng.nextFloat() - 0.5f) * 2f * amp }
    }

private fun resamplePx(line: FloatArray, stepPx: Float): FloatArray {
    if (line.size < 4) return line.copyOf()
    val out = ArrayList<Float>(line.size * 2)
    out += line[0]; out += line[1]
    for (i in 2 until line.size step 2) {
        val d = hypot(line[i] - line[i - 2], line[i + 1] - line[i - 1])
        val n = max(1, (d / stepPx).roundToInt())
        for (k in 1..n) {
            val t = k.toFloat() / n
            out += line[i - 2] + (line[i] - line[i - 2]) * t
            out += line[i - 1] + (line[i + 1] - line[i - 1]) * t
        }
    }
    return out.toFloatArray()
}

/** Disturbance 0: lines broken into many short sketchy strokes with small hand gaps. */
private fun disturbBroken(strokes: List<FloatArray>, rng: Random): List<FloatArray> {
    val segPx = 14f + rng.nextFloat() * 20f
    val out = ArrayList<FloatArray>()
    for (s in strokes) {
        val res = resamplePx(s, 7f)
        val pts = res.size / 2
        if (pts <= 3) { out += res; continue }
        val chunkPts = max(2, (segPx / 7f).roundToInt())
        var i = 0
        while (i < pts - 1) {
            val end = min(pts - 1, i + chunkPts)
            if (end > i) {
                val jx = (rng.nextFloat() - 0.5f) * 5f
                val jy = (rng.nextFloat() - 0.5f) * 5f
                val arr = FloatArray((end - i + 1) * 2) { k ->
                    val pi = i + k / 2
                    res[pi * 2 + k % 2] + if (k % 2 == 0) jx else jy
                }
                out += arr
            }
            // Small gap (skip 0 or 1 sample point) between broken strokes.
            i = end + if (rng.nextFloat() < 0.55f) 1 else 0
        }
    }
    return out.ifEmpty { strokes }
}

/** Disturbance 1: double-traced contours plus diagonal/cross hatching lines. */
private fun disturbHatched(strokes: List<FloatArray>, rng: Random): List<FloatArray> {
    val out = ArrayList<FloatArray>(strokes.size * 2 + 24)
    val ox = (rng.nextFloat() - 0.5f) * 14f
    val oy = (rng.nextFloat() - 0.5f) * 14f
    for (s in strokes) {
        out += s.copyOf()
        // Double trace with slight offset & hand wobble.
        out += FloatArray(s.size) { k ->
            s[k] + (if (k % 2 == 0) ox else oy) + (rng.nextFloat() - 0.5f) * 6f
        }
    }
    val b = boundsOf(strokes)
    val bw = max(40f, b[2] - b[0]); val bh = max(40f, b[3] - b[1])
    val cx = (b[0] + b[2]) * 0.5f; val cy = (b[1] + b[3]) * 0.5f
    val hatchCount = 8 + rng.nextInt(14)
    val angle = (rng.nextFloat() * 0.6f + 0.35f) * PI.toFloat()
    val dx = cos(angle); val dy = sin(angle)
    val nx = -dy; val ny = dx
    val span = hypot(bw, bh) * 0.42f
    for (k in 0 until hatchCount) {
        val u = ((k + 0.5f) / hatchCount - 0.5f) * span * 1.4f
        val half = span * (0.35f + rng.nextFloat() * 0.35f)
        val x0 = cx + nx * u - dx * half; val y0 = cy + ny * u - dy * half
        val x1 = cx + nx * u + dx * half; val y1 = cy + ny * u + dy * half
        out += floatArrayOf(x0, y0, (x0 + x1) * 0.5f + (rng.nextFloat() - 0.5f) * 8f, (y0 + y1) * 0.5f + (rng.nextFloat() - 0.5f) * 8f, x1, y1)
    }
    if (rng.nextBoolean()) {
        // Cross hatch second direction.
        for (k in 0 until hatchCount / 2) {
            val u = ((k + 0.5f) / (hatchCount / 2) - 0.5f) * span * 1.1f
            val half = span * 0.35f
            out += floatArrayOf(cx + dx * u - nx * half, cy + dy * u - ny * half, cx + dx * u + nx * half, cy + dy * u + ny * half)
        }
    }
    return out
}

/** Disturbance 2: everything filled in with dense back-and-forth scribble. */
private fun disturbScribbleFill(strokes: List<FloatArray>, rng: Random): List<FloatArray> {
    val out = ArrayList<FloatArray>(strokes.size + 12)
    out.addAll(strokes.map { it.copyOf() })
    val b = boundsOf(strokes)
    val bw = max(40f, b[2] - b[0]); val bh = max(40f, b[3] - b[1])
    val passes = 2 + rng.nextInt(3)
    for (p in 0 until passes) {
        val pts = ArrayList<Float>()
        val rows = 8 + rng.nextInt(10)
        val horiz = (p % 2 == 0)
        for (r in 0..rows) {
            val t = r.toFloat() / rows
            val leftToRight = (r % 2 == 0)
            val steps = 6
            for (s in 0..steps) {
                val u = if (leftToRight) s.toFloat() / steps else 1f - s.toFloat() / steps
                val jitterX = (rng.nextFloat() - 0.5f) * bw * 0.08f
                val jitterY = (rng.nextFloat() - 0.5f) * bh * 0.08f
                val px = if (horiz) b[0] + bw * (0.08f + 0.84f * u) else b[0] + bw * (0.08f + 0.84f * t)
                val py = if (horiz) b[1] + bh * (0.08f + 0.84f * t) else b[1] + bh * (0.08f + 0.84f * u)
                pts += px + jitterX; pts += py + jitterY
            }
        }
        out += pts.toFloatArray()
    }
    return out
}

/** Disturbance 3: very small in a corner of the sheet. */
private fun disturbTinyCorner(strokes: List<FloatArray>, rng: Random): List<FloatArray> {
    val b = boundsOf(strokes)
    val bw = max(1f, b[2] - b[0]); val bh = max(1f, b[3] - b[1])
    val target = 28f + rng.nextFloat() * 52f // 28..80 px on a 768x640 sheet
    val sc = target / max(bw, bh)
    val corner = rng.nextInt(4)
    val ox = if (corner % 2 == 0) 14f + rng.nextFloat() * 26f else SHEET_W - target - 14f - rng.nextFloat() * 26f
    val oy = if (corner < 2) 14f + rng.nextFloat() * 26f else SHEET_H - target - 14f - rng.nextFloat() * 26f
    return strokes.map { s ->
        FloatArray(s.size) { k ->
            if (k % 2 == 0) ox + (s[k] - b[0]) * sc else oy + (s[k] - b[1]) * sc
        }
    }
}

/** Disturbance 4: very large, running far over the sheet edges (including negative and >1200 coords). */
private fun disturbOversizeEdge(strokes: List<FloatArray>, rng: Random): List<FloatArray> {
    val b = boundsOf(strokes)
    val bw = max(1f, b[2] - b[0]); val bh = max(1f, b[3] - b[1])
    val sc = (1.55f + rng.nextFloat() * 1.15f) * max(SHEET_W / bw, SHEET_H / bh)
    val shiftX = (rng.nextFloat() - 0.5f) * SHEET_W * 0.9f
    val shiftY = (rng.nextFloat() - 0.5f) * SHEET_H * 0.9f
    val cx = (b[0] + b[2]) * 0.5f; val cy = (b[1] + b[3]) * 0.5f
    val clipToEdge = rng.nextBoolean()
    return strokes.map { s ->
        FloatArray(s.size) { k ->
            val v = if (k % 2 == 0) SHEET_W * 0.5f + shiftX + (s[k] - cx) * sc else SHEET_H * 0.5f + shiftY + (s[k] - cy) * sc
            if (clipToEdge) {
                if (k % 2 == 0) v.coerceIn(0f, SHEET_W) else v.coerceIn(0f, SHEET_H)
            } else {
                v
            }
        }
    }
}

/** Disturbance 5: only a few points (1 to 6 points total). */
private fun makeFewPoints(rng: Random): List<FloatArray> {
    val cx = 180f + rng.nextFloat() * 400f
    val cy = 150f + rng.nextFloat() * 340f
    return when (rng.nextInt(6)) {
        0 -> listOf(floatArrayOf(cx, cy)) // single tap dot
        1 -> listOf(floatArrayOf(cx - 80f, cy, cx + 80f, cy + (rng.nextFloat() - 0.5f) * 90f)) // 2-point line
        2 -> listOf(floatArrayOf(cx - 90f, cy + 50f, cx, cy - 70f, cx + 90f, cy + 50f)) // 3-point chevron
        3 -> listOf(floatArrayOf(cx - 70f, cy - 60f, cx + 70f, cy - 60f, cx - 70f, cy + 60f, cx + 70f, cy + 60f)) // 4-point Z
        4 -> listOf(floatArrayOf(cx - 60f, cy, cx + 60f, cy), floatArrayOf(cx, cy - 60f, cx, cy + 60f)) // 4-point cross
        else -> listOf(
            floatArrayOf(cx - 110f, cy - 30f, cx - 80f, cy + 10f),
            floatArrayOf(cx + 10f, cy - 20f, cx + 40f, cy + 20f),
            floatArrayOf(cx + 95f, cy - 10f, cx + 120f, cy + 30f),
        ) // 6 points in 3 tiny strokes
    }
}

/** Disturbance 6: one single continuous stroke for the entire drawing. */
private fun disturbSingleStroke(strokes: List<FloatArray>, rng: Random): List<FloatArray> {
    if (strokes.size <= 1) return strokes.map { it.copyOf() }
    val remaining = strokes.map { it.copyOf() }.toMutableList()
    val pts = ArrayList<Float>()
    var cur = remaining.removeAt(rng.nextInt(remaining.size))
    for (v in cur) pts += v
    while (remaining.isNotEmpty()) {
        val lx = pts[pts.size - 2]; val ly = pts[pts.size - 1]
        var bestIdx = 0; var bestRev = false; var bestD = Float.MAX_VALUE
        for (i in remaining.indices) {
            val s = remaining[i]
            val d0 = hypot(s[0] - lx, s[1] - ly)
            val d1 = hypot(s[s.size - 2] - lx, s[s.size - 1] - ly)
            if (d0 < bestD) { bestD = d0; bestIdx = i; bestRev = false }
            if (d1 < bestD) { bestD = d1; bestIdx = i; bestRev = true }
        }
        cur = remaining.removeAt(bestIdx)
        val n = cur.size / 2
        // Add 2 intermediate drag points so it's truly one pen sweep.
        val nx = if (bestRev) cur[(n - 1) * 2] else cur[0]
        val ny = if (bestRev) cur[(n - 1) * 2 + 1] else cur[1]
        pts += (lx + nx) * 0.5f + (rng.nextFloat() - 0.5f) * 14f
        pts += (ly + ny) * 0.5f + (rng.nextFloat() - 0.5f) * 14f
        if (bestRev) {
            for (k in n - 1 downTo 0) { pts += cur[k * 2]; pts += cur[k * 2 + 1] }
        } else {
            for (v in cur) pts += v
        }
    }
    return listOf(pts.toFloatArray())
}

/** Disturbance 7: two distinct drawings placed clearly apart on one sheet. */
private fun makeTwoDrawings(a: List<FloatArray>, b: List<FloatArray>, rng: Random): List<FloatArray> {
    fun fit(s: List<FloatArray>, tx: Float, ty: Float, tw: Float, th: Float): List<FloatArray> {
        val bb = boundsOf(s)
        val bw = max(1f, bb[2] - bb[0]); val bh = max(1f, bb[3] - bb[1])
        val sc = min(tw / bw, th / bh)
        val ox = tx + (tw - bw * sc) * 0.5f
        val oy = ty + (th - bh * sc) * 0.5f
        return s.map { line ->
            FloatArray(line.size) { k ->
                if (k % 2 == 0) ox + (line[k] - bb[0]) * sc else oy + (line[k] - bb[1]) * sc
            }
        }
    }
    val sideBySide = rng.nextFloat() < 0.72f
    return if (sideBySide) {
        val gap = 90f + rng.nextFloat() * 70f
        val wEach = (SHEET_W - 80f - gap) * 0.5f
        fit(a, 40f, 110f, wEach, 420f) + fit(b, 40f + wEach + gap, 110f, wEach, 420f)
    } else {
        val gap = 75f + rng.nextFloat() * 55f
        val hEach = (SHEET_H - 70f - gap) * 0.5f
        fit(a, 140f, 35f, 480f, hEach) + fit(b, 140f, 35f + hEach + gap, 480f, hEach)
    }
}

/** Disturbance 8: hand-drawn letters / words (mix of open and closed-loop glyphs). */
private fun makeLetters(rng: Random): Pair<String, List<FloatArray>> {
    val words = arrayOf("LOP", "HI", "CAT", "INK", "AB", "OPQ", "MWZ", "DAD", "SUN", "BOAT", "808", "742", "EYES", "DOG", "POP")
    val word = words[rng.nextInt(words.size)]
    val out = ArrayList<FloatArray>()
    val count = word.length
    val cellW = min(135f, (SHEET_W - 140f) / count)
    val glyphW = cellW * 0.64f
    val glyphH = glyphW * (1.25f + rng.nextFloat() * 0.35f)
    val startX = (SHEET_W - count * cellW) * 0.5f + (cellW - glyphW) * 0.5f
    val baseY = (SHEET_H - glyphH) * 0.5f
    val slant = (rng.nextFloat() - 0.5f) * 18f

    fun pt(ox: Float, oy: Float, u: Float, v: Float): Pair<Float, Float> {
        val jx = (rng.nextFloat() - 0.5f) * 5f
        val jy = (rng.nextFloat() - 0.5f) * 5f
        return (ox + u * glyphW + (1f - v) * slant + jx) to (oy + v * glyphH + jy)
    }
    fun poly(ox: Float, oy: Float, vararg uv: Float) {
        val raw = FloatArray(uv.size)
        for (i in uv.indices step 2) {
            val (px, py) = pt(ox, oy, uv[i], uv[i + 1])
            raw[i] = px; raw[i + 1] = py
        }
        out += resamplePx(raw, 14f)
    }
    fun oval(ox: Float, oy: Float, cx: Float, cy: Float, rx: Float, ry: Float, n: Int = 14) {
        val raw = FloatArray((n + 1) * 2)
        for (k in 0..n) {
            val a = k.toFloat() / n * 2f * PI.toFloat()
            val (px, py) = pt(ox, oy, cx + rx * cos(a), cy + ry * sin(a))
            raw[k * 2] = px; raw[k * 2 + 1] = py
        }
        out += raw
    }

    for ((idx, ch) in word.withIndex()) {
        val ox = startX + idx * cellW
        val oy = baseY + (rng.nextFloat() - 0.5f) * 18f
        when (ch) {
            'L' -> poly(ox, oy, 0.1f, 0f, 0.1f, 1f, 0.9f, 1f)
            'O', '0' -> oval(ox, oy, 0.5f, 0.5f, 0.44f, 0.48f, 12)
            'P' -> {
                poly(ox, oy, 0.1f, 1f, 0.1f, 0f, 0.72f, 0f, 0.92f, 0.22f, 0.72f, 0.48f, 0.12f, 0.48f)
            }
            'H' -> {
                poly(ox, oy, 0.1f, 0f, 0.1f, 1f)
                poly(ox, oy, 0.9f, 0f, 0.9f, 1f)
                poly(ox, oy, 0.1f, 0.5f, 0.9f, 0.5f)
            }
            'I' -> {
                poly(ox, oy, 0.25f, 0f, 0.75f, 0f)
                poly(ox, oy, 0.5f, 0f, 0.5f, 1f)
                poly(ox, oy, 0.25f, 1f, 0.75f, 1f)
            }
            'C' -> poly(ox, oy, 0.9f, 0.18f, 0.55f, 0f, 0.15f, 0.22f, 0.12f, 0.78f, 0.55f, 1f, 0.9f, 0.82f)
            'A' -> {
                poly(ox, oy, 0.05f, 1f, 0.5f, 0f, 0.95f, 1f)
                poly(ox, oy, 0.22f, 0.65f, 0.78f, 0.65f)
            }
            'T' -> {
                poly(ox, oy, 0f, 0f, 1f, 0f)
                poly(ox, oy, 0.5f, 0f, 0.5f, 1f)
            }
            'N' -> poly(ox, oy, 0.1f, 1f, 0.1f, 0f, 0.9f, 1f, 0.9f, 0f)
            'K' -> {
                poly(ox, oy, 0.1f, 0f, 0.1f, 1f)
                poly(ox, oy, 0.9f, 0f, 0.12f, 0.5f, 0.9f, 1f)
            }
            'B' -> {
                poly(ox, oy, 0.1f, 1f, 0.1f, 0f, 0.75f, 0f, 0.88f, 0.24f, 0.68f, 0.48f, 0.12f, 0.48f)
                poly(ox, oy, 0.68f, 0.48f, 0.92f, 0.74f, 0.75f, 1f, 0.1f, 1f)
            }
            'Q' -> {
                oval(ox, oy, 0.5f, 0.48f, 0.42f, 0.45f, 12)
                poly(ox, oy, 0.58f, 0.68f, 0.96f, 1.04f)
            }
            'M' -> poly(ox, oy, 0.05f, 1f, 0.05f, 0f, 0.5f, 0.58f, 0.95f, 0f, 0.95f, 1f)
            'W' -> poly(ox, oy, 0.05f, 0f, 0.25f, 1f, 0.5f, 0.42f, 0.75f, 1f, 0.95f, 0f)
            'Z' -> poly(ox, oy, 0.05f, 0f, 0.95f, 0f, 0.05f, 1f, 0.95f, 1f)
            'D' -> poly(ox, oy, 0.1f, 1f, 0.1f, 0f, 0.65f, 0.05f, 0.92f, 0.35f, 0.92f, 0.65f, 0.65f, 0.95f, 0.1f, 1f)
            'S' -> poly(ox, oy, 0.88f, 0.14f, 0.5f, 0f, 0.12f, 0.2f, 0.5f, 0.5f, 0.88f, 0.8f, 0.5f, 1f, 0.12f, 0.86f)
            'U' -> poly(ox, oy, 0.1f, 0f, 0.1f, 0.82f, 0.5f, 1f, 0.9f, 0.82f, 0.9f, 0f)
            'E' -> {
                poly(ox, oy, 0.9f, 0f, 0.1f, 0f, 0.1f, 1f, 0.9f, 1f)
                poly(ox, oy, 0.1f, 0.5f, 0.74f, 0.5f)
            }
            'Y' -> {
                poly(ox, oy, 0.05f, 0f, 0.5f, 0.48f, 0.95f, 0f)
                poly(ox, oy, 0.5f, 0.48f, 0.5f, 1f)
            }
            'G' -> poly(ox, oy, 0.9f, 0.18f, 0.5f, 0f, 0.12f, 0.25f, 0.12f, 0.78f, 0.55f, 1f, 0.9f, 0.78f, 0.9f, 0.52f, 0.52f, 0.52f)
            '8' -> {
                oval(ox, oy, 0.5f, 0.26f, 0.34f, 0.24f, 10)
                oval(ox, oy, 0.5f, 0.74f, 0.40f, 0.26f, 10)
            }
            '7' -> poly(ox, oy, 0.08f, 0f, 0.92f, 0f, 0.35f, 1f)
            '4' -> {
                poly(ox, oy, 0.72f, 1f, 0.72f, 0f, 0.08f, 0.65f, 0.92f, 0.65f)
            }
            '2' -> poly(ox, oy, 0.12f, 0.24f, 0.5f, 0f, 0.88f, 0.24f, 0.12f, 1f, 0.92f, 1f)
            else -> poly(ox, oy, 0.1f, 0f, 0.9f, 1f)
        }
    }
    return word to out
}

/** Disturbance 9: spirals (single, tight, double, concentric). */
private fun makeSpiral(rng: Random): List<FloatArray> {
    val cx = SHEET_W * 0.5f; val cy = SHEET_H * 0.5f
    val maxR = 160f + rng.nextFloat() * 100f
    return when (rng.nextInt(3)) {
        0 -> {
            val turns = 2.5f + rng.nextFloat() * 3.0f
            val n = (turns * 28).roundToInt()
            val arr = FloatArray(n * 2)
            for (k in 0 until n) {
                val t = k.toFloat() / (n - 1)
                val a = t * turns * 2f * PI.toFloat()
                val r = 10f + t * maxR
                arr[k * 2] = cx + cos(a) * r + (rng.nextFloat() - 0.5f) * 5f
                arr[k * 2 + 1] = cy + sin(a) * r * 0.85f + (rng.nextFloat() - 0.5f) * 5f
            }
            listOf(arr)
        }
        1 -> {
            // Double spiral (two side-by-side or nested opposing spirals).
            val out = ArrayList<FloatArray>()
            for (side in listOf(-1f, 1f)) {
                val turns = 2.2f + rng.nextFloat() * 1.5f
                val n = (turns * 24).roundToInt()
                val arr = FloatArray(n * 2)
                for (k in 0 until n) {
                    val t = k.toFloat() / (n - 1)
                    val a = side * t * turns * 2f * PI.toFloat()
                    val r = 8f + t * (maxR * 0.55f)
                    arr[k * 2] = cx + side * maxR * 0.55f + cos(a) * r
                    arr[k * 2 + 1] = cy + sin(a) * r
                }
                out += arr
            }
            out
        }
        else -> {
            // Concentric hand-drawn spirals / rings.
            val rings = 3 + rng.nextInt(3)
            List(rings) { idx ->
                val r = 35f + idx * (maxR - 35f) / max(1, rings - 1)
                val n = 28
                FloatArray((n + 1) * 2) { k ->
                    val a = (k / 2).toFloat() / n * 2f * PI.toFloat()
                    val rr = r + (rng.nextFloat() - 0.5f) * 8f
                    if (k % 2 == 0) cx + cos(a) * rr else cy + sin(a) * rr * 0.88f
                }
            }
        }
    }
}

/** Disturbance 10: zigzags (single sawtooth, stacked bands, lightning bolts). */
private fun makeZigzag(rng: Random): List<FloatArray> {
    val bands = 1 + rng.nextInt(3)
    val out = ArrayList<FloatArray>(bands)
    val peaks = 4 + rng.nextInt(7)
    val amp = 45f + rng.nextFloat() * 75f
    val x0 = 90f; val x1 = SHEET_W - 90f
    for (b in 0 until bands) {
        val cy = if (bands == 1) SHEET_H * 0.5f else 150f + b * ((SHEET_H - 300f) / (bands - 1))
        val raw = FloatArray((peaks + 1) * 2)
        for (k in 0..peaks) {
            val t = k.toFloat() / peaks
            raw[k * 2] = x0 + (x1 - x0) * t + (rng.nextFloat() - 0.5f) * 14f
            raw[k * 2 + 1] = cy + (if (k % 2 == 0) -amp else amp) * (0.75f + rng.nextFloat() * 0.35f)
        }
        out += resamplePx(raw, 18f)
    }
    return out
}

// ---------- Rendering Drawing tile & evaluating LocalDesign + 20s free life ----------

private fun renderStrokesTile(input: ScrawlInput, w: Int, h: Int): Picture {
    val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.color = Color.WHITE
    g.fillRect(0, 0, w, h)

    val b = boundsOf(input.strokes)
    var minX = b[0]; var minY = b[1]; var maxX = b[2]; var maxY = b[3]
    if (input.showSheetFrame) {
        minX = min(minX, 0f); minY = min(minY, 0f)
        maxX = max(maxX, SHEET_W); maxY = max(maxY, SHEET_H)
    }
    val spanX = max(20f, maxX - minX)
    val spanY = max(20f, maxY - minY)
    val pad = 8f
    val sc = min((w - pad * 2) / spanX, (h - pad * 2) / spanY)
    val ox = (w - spanX * sc) * 0.5f - minX * sc
    val oy = (h - spanY * sc) * 0.5f - minY * sc

    if (input.showSheetFrame) {
        g.color = Color(0xe2ddd2)
        g.stroke = BasicStroke(1f)
        g.drawRect((ox).roundToInt(), (oy).roundToInt(), (SHEET_W * sc).roundToInt(), (SHEET_H * sc).roundToInt())
    }

    g.stroke = BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
    for (si in input.strokes.indices) {
        val s = input.strokes[si]
        val c = input.drawColors.getOrElse(si) { 0x1b1714 }
        g.color = Color(c)
        if (s.size == 2) {
            val px = (ox + s[0] * sc).roundToInt()
            val py = (oy + s[1] * sc).roundToInt()
            g.fillOval(px - 2, py - 2, 5, 5)
        } else {
            for (k in 0 until s.size - 2 step 2) {
                g.drawLine(
                    (ox + s[k] * sc).roundToInt(), (oy + s[k + 1] * sc).roundToInt(),
                    (ox + s[k + 2] * sc).roundToInt(), (oy + s[k + 3] * sc).roundToInt(),
                )
            }
        }
    }
    g.dispose()
    return bufferedToPicture(img)
}

/** Counts clearly separated stroke clusters on the drawing sheet (gap > 8% of drawing diagonal). */
private fun countInputClusters(strokes: List<FloatArray>): Int {
    if (strokes.size <= 1) return strokes.size
    val b = boundsOf(strokes)
    val diag = hypot(max(1f, b[2] - b[0]), max(1f, b[3] - b[1]))
    val gap = max(22f, diag * 0.08f)
    val parent = IntArray(strokes.size) { it }
    fun find(v: Int): Int {
        var x = v; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x
    }
    val boxes = Array(strokes.size) { i -> boundsOf(listOf(strokes[i])) }
    for (i in strokes.indices) {
        val bi = boxes[i]
        for (j in i + 1 until strokes.size) {
            if (find(i) == find(j)) continue
            val bj = boxes[j]
            if (bi[2] + gap < bj[0] || bj[2] + gap < bi[0] || bi[3] + gap < bj[1] || bj[3] + gap < bi[1]) continue
            // Exact point-to-point distance check (strided for speed on huge strokes).
            val sa = strokes[i]; val sb = strokes[j]
            val stepA = max(1, (sa.size / 2) / 36)
            val stepB = max(1, (sb.size / 2) / 36)
            var near = false
            outer@ for (ka in 0 until sa.size / 2 step stepA) {
                val ax = sa[ka * 2]; val ay = sa[ka * 2 + 1]
                for (kb in 0 until sb.size / 2 step stepB) {
                    if (hypot(ax - sb[kb * 2], ay - sb[kb * 2 + 1]) <= gap) { near = true; break@outer }
                }
            }
            if (near) parent[find(j)] = find(i)
        }
    }
    return strokes.indices.map { find(it) }.distinct().size
}

private fun processScrawl(
    baseSeed: Int,
    idx: Int,
    bases: List<BaseDrawing>,
    order: List<Int>,
    w: Int,
    h: Int,
    note: String,
): ScrawlOut {
    val input = makeScrawlInput(baseSeed, idx, bases, order)
    val tiles = arrayOfNulls<Picture>(SCRAWL_COLS)
    tiles[0] = renderStrokesTile(input, w, h)
    val inClusters = countInputClusters(input.strokes)

    try {
        val t0 = System.nanoTime()
        val made = LocalDesign.of(input.strokes, input.seed.toLong() and 0xFFFFFFL, colors = input.colors)
            ?: error("LocalDesign returned null")
        val tLocal = (System.nanoTime() - t0) / 1_000_000L

        val clean = subjectOnlyDesign(made.design)
        val built = FormEngine.build(clean, SEED, SUBJECT_FORM_LIMITS)
        val world = PaintedWorld.of(built, clean.skin, SEED, SUBJECT_PAINT_LIMITS)
        val tBuild = (System.nanoTime() - t0) / 1_000_000L

        val allSubjects = world.batches.filter { it.layer == PaintLayer.SCULPTURE }
        if (allSubjects.isEmpty()) error("no sculpture batches")

        val stage = SubjectStage(clean, world, SEED)
        val restBatches = allSubjects
        val front = stage.front
        val ws = stage.worldScale
        val skin = stage.skin

        // Render Front, 3/4, Side across all subjects (including any separate `others`).
        val frontPic = renderFramed(restBatches, skin, front, 0.08f, 45f, w, h)
        val threeQPic = renderFramed(restBatches, skin, ownThreeQuarterYaw(front), 0.16f, 45f, w, h)
        val sidePic = renderFramed(restBatches, skin, ownSideYaw(front), 0.10f, 45f, w, h)
        tiles[1] = frontPic
        tiles[2] = threeQPic
        tiles[3] = sidePic

        // Still mesh diagnostics (on primary subject + any separate subjects).
        val mineBatches = stage.mine
        val bodyBatches = mineBatches.indices.filter { mineBatches[it].contourBase == null }
        val components = extractComponents(mineBatches, bodyBatches)
        val eyeGroups = findEyeGroups(clean, mineBatches, bodyBatches)
        val skinBatchIdx = mineBatches.indexOfFirst { it.texture == PaintTexture.SKIN && it.contourBase == null }
            .let { if (it >= 0) it else bodyBatches.first() }
        val stillPositions = Array(mineBatches.size) { mineBatches[it].positions }
        val stillEyes = measureEyesStill(stillPositions, skinBatchIdx, eyeGroups, built.sculpture?.field, ws)

        // Count true 3D solid islands from the design's solid parts (UV seams never split a connected clay body).
        val allIslands = countSolidIslands(clean)

        // 20 s of free life on primary subject (+ static others if present).
        val restSpan = max(stage.x1 - stage.x0, max(stage.y1 - stage.y0, stage.z1 - stage.z0)).coerceAtLeast(0.1f)
        val viewer = floatArrayOf(0f, 1.6f, 7f)
        var maxMovingEyeCm = 0f
        var lifeNan = false
        var lifeBlowup = false
        val freeFrames = (20f / DT).roundToInt()
        for (f in 0..freeFrames) {
            stage.step(DT, f * DT, viewer)
            if (f > 90 && (f % 30 == 0 || f == freeFrames)) {
                val pos = Array(mineBatches.size) { stage.localPositions(it) }
                val sp = pos[skinBatchIdx]
                var lx0 = 1e9f; var lx1 = -1e9f; var ly0 = 1e9f; var ly1 = -1e9f; var lz0 = 1e9f; var lz1 = -1e9f
                for (k in sp.indices step 3) {
                    val x = sp[k]; val y = sp[k + 1]; val z = sp[k + 2]
                    if (!x.isFinite() || !y.isFinite() || !z.isFinite()) { lifeNan = true; break }
                    if (x < lx0) lx0 = x; if (x > lx1) lx1 = x
                    if (y < ly0) ly0 = y; if (y > ly1) ly1 = y
                    if (z < lz0) lz0 = z; if (z > lz1) lz1 = z
                }
                val curSpan = max(lx1 - lx0, max(ly1 - ly0, lz1 - lz0))
                if (curSpan > restSpan * 3.5f || curSpan < restSpan * 0.15f) lifeBlowup = true
                val eyeOff = measureEyesMoving(pos, skinBatchIdx, eyeGroups, max(stage.life.scaleMul, ws))
                if (eyeOff > maxMovingEyeCm) maxMovingEyeCm = eyeOff
            }
        }
        val freeYaw = front - stage.life.yaw + 0.50f
        val otherBatches = allSubjects.filter { it.subject != 0 }
        val freePosed = stage.posedBatches(away = max(2.5f, stage.reach * 2.5f)) + otherBatches
        tiles[4] = renderFramed(freePosed, skin, freeYaw, 0.16f, 45f, w, h)

        val metrics = computeScrawlMetrics(
            input = input,
            design = clean,
            skinMesh = built.sculpture?.mesh,
            localMs = tLocal,
            buildMs = tBuild,
            stillEyes = stillEyes,
            movingEyeCm = maxMovingEyeCm,
            frontPic = frontPic,
            threeQPic = threeQPic,
            inClusters = inClusters,
            meshIslands = allIslands,
            lifeNan = lifeNan,
            lifeBlowup = lifeBlowup,
        )
        return ScrawlOut(idx, input.seed, input.baseLabel, input.kind, tiles, metrics, false, note)
    } catch (t: Throwable) {
        val frame = t.stackTrace.firstOrNull { it.className.startsWith("dev.inkweaver.") }
        val where = frame?.let { " at ${it.fileName}:${it.lineNumber}" }.orEmpty()
        println("  CRASH s${input.seed} (${input.kind} ${input.baseLabel}): ${t.javaClass.simpleName}: ${t.message}$where")
        val err = shortError(t) + where
        for (c in 1 until SCRAWL_COLS) if (tiles[c] == null) tiles[c] = labelTile("CRASH", w, h, true)
        val metrics = ScrawlMetrics(
            score = 10000f, localMs = 0L, buildMs = 0L,
            eyeCount = 0, eyeOffCm = 0f, eyeBuried = 0, blackPct = 0, holes = 0,
            balls = 0, limbs = 0, inputClusters = inClusters, meshIslands = 0,
            flags = listOf("CRASH: $err"),
        )
        return ScrawlOut(idx, input.seed, input.baseLabel, input.kind, tiles, metrics, true, note)
    }
}

private fun computeScrawlMetrics(
    input: ScrawlInput,
    design: FormDesign,
    skinMesh: FormMesh?,
    localMs: Long,
    buildMs: Long,
    stillEyes: EyeReport,
    movingEyeCm: Float,
    frontPic: Picture,
    threeQPic: Picture,
    inClusters: Int,
    meshIslands: Int,
    lifeNan: Boolean,
    lifeBlowup: Boolean,
): ScrawlMetrics {
    val flags = ArrayList<String>()
    var score = 0f

    if (buildMs >= SCRAWL_TIME_LIMIT_MS) {
        flags += "slow ${buildMs}ms"
        score += 100f + (buildMs - SCRAWL_TIME_LIMIT_MS) * 0.1f
    }
    if (lifeNan) {
        flags += "lifeNaN"
        score += 500f
    }
    if (lifeBlowup) {
        flags += "lifeBlowup"
        score += 140f
    }

    val allDesigns = listOf(design) + design.others
    val balls = allDesigns.sumOf { d -> d.parts.count { it is Ball && !it.cut } }
    val limbs = allDesigns.sumOf { d -> d.parts.count { it is Limb } }
    val eyes = allDesigns.flatMap { it.details.filterIsInstance<Eye>() }
    val eyeCount = eyes.sumOf { (if (it.mirror) 2 else 1).toInt() }
    val eyeOffCm = max(stillEyes.offCm, movingEyeCm)

    if (stillEyes.offCm >= LOOSE_MIN_CM) {
        flags += "eyeOffS ${stillEyes.offCm.roundToInt()}cm"
        score += 45f + min(stillEyes.offCm, 100f) * 1.5f
    }
    if (movingEyeCm >= LOOSE_MIN_CM) {
        flags += "eyeOffM ${movingEyeCm.roundToInt()}cm"
        score += 30f + min(movingEyeCm, 100f)
    }
    if (stillEyes.buriedCount > 0) {
        flags += "eyeBuried ${stillEyes.buriedCount}"
        score += 40f * stillEyes.buriedCount
    }
    if (input.expectNoEyes && eyeCount > 0) {
        flags += "spuriousEyes=$eyeCount"
        score += 65f + eyeCount * 15f
    }
    if (input.expectLetters && balls > 0) {
        flags += "letterFilled($balls)"
        score += 90f + balls * 4f
    }
    if (input.expectSeparate && inClusters >= 2 && meshIslands < 2) {
        flags += "joined($inClusters->1)"
        score += 95f
    }

    val (blackF, covF) = measureTileColor(frontPic)
    val (black3, cov3) = measureTileColor(threeQPic)
    val blackPct = max(blackF, black3)
    if (blackPct >= 34) {
        flags += "black ${blackPct}%"
        score += 30f + (blackPct - 30) * 1.2f
    }
    if (covF < 2 || cov3 < 2) {
        flags += "emptyView"
        score += 80f
    }

    val holes = skinMesh?.let { countOpenEdges(it) } ?: 0
    val nanCount = skinMesh?.let { m -> m.positions.count { !it.isFinite() } + m.normals.count { !it.isFinite() } } ?: 0
    val tris = skinMesh?.triangleCount ?: 0
    if (holes > 0) {
        flags += "holes $holes"
        score += 35f + min(holes, 150) * 0.6f
    }
    if (nanCount > 0) {
        flags += "nan $nanCount"
        score += 500f
    }
    if (tris < 24) {
        flags += "tris $tris"
        score += 75f
    }

    return ScrawlMetrics(
        score = score,
        localMs = localMs,
        buildMs = buildMs,
        eyeCount = eyeCount,
        eyeOffCm = eyeOffCm,
        eyeBuried = stillEyes.buriedCount,
        blackPct = blackPct,
        holes = holes,
        balls = balls,
        limbs = limbs,
        inputClusters = inClusters,
        meshIslands = meshIslands,
        flags = flags,
    )
}

private fun measureTileColor(pic: Picture): Pair<Int, Int> {
    val pr = (PAPER_HEX shr 16) and 0xFF
    val pg = (PAPER_HEX shr 8) and 0xFF
    val pb = PAPER_HEX and 0xFF
    val rgb = pic.rgb
    val total = pic.w * pic.h
    var subject = 0
    var black = 0
    for (i in 0 until total) {
        val r = rgb[i * 3].toInt() and 0xFF
        val g = rgb[i * 3 + 1].toInt() and 0xFF
        val b = rgb[i * 3 + 2].toInt() and 0xFF
        if (abs(r - pr) + abs(g - pg) + abs(b - pb) > 24) {
            subject++
            val luma = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
            if (luma < 0.15) black++
        }
    }
    val covPct = if (total > 0) (subject * 100f / total).roundToInt() else 0
    val blackPct = if (subject > 0) (black * 100f / subject).roundToInt() else 0
    return blackPct to covPct
}

private fun countOpenEdges(m: FormMesh): Int {
    val ix = m.indices
    val edges = HashSet<Long>(ix.size * 2)
    fun next(i: Int) = ix[if (i % 3 == 2) i - 2 else i + 1].toLong()
    for (i in ix.indices) edges.add((ix[i].toLong() shl 32) or next(i))
    return ix.indices.count { !edges.contains((next(it) shl 32) or ix[it].toLong()) }
}

/** Counts 3D connected islands among solid parts of [design] and its [design.others]. */
private fun countSolidIslands(design: FormDesign): Int {
    val samples = ArrayList<List<FloatArray>>()
    for (d in listOf(design) + design.others) {
        for (p in d.parts) {
            if (p is Ball && p.cut) continue
            val pts = ArrayList<FloatArray>()
            when (p) {
                is Ball -> pts += floatArrayOf(p.center.x + d.atX, p.center.y, p.center.z + d.atZ, maxOf(p.radii.x, p.radii.y, p.radii.z))
                is dev.inkweaver.app.form.Box -> pts += floatArrayOf(p.center.x + d.atX, p.center.y, p.center.z + d.atZ, maxOf(p.half.x, p.half.y, p.half.z))
                is Limb -> {
                    val n = p.nodes
                    for (k in n.indices step 4) {
                        pts += floatArrayOf(n[k] + d.atX, n[k + 1], n[k + 2] + d.atZ, n[k + 3])
                        if (k + 4 < n.size) {
                            val dist = hypot(hypot(n[k + 4] - n[k], n[k + 5] - n[k + 1]), n[k + 6] - n[k + 2])
                            val steps = max(1, (dist / max(0.05f, (n[k + 3] + n[k + 7]) * 0.5f)).roundToInt())
                            for (s in 1 until steps) {
                                val u = s.toFloat() / steps
                                pts += floatArrayOf(
                                    n[k] + (n[k + 4] - n[k]) * u + d.atX,
                                    n[k + 1] + (n[k + 5] - n[k + 1]) * u,
                                    n[k + 2] + (n[k + 6] - n[k + 2]) * u + d.atZ,
                                    n[k + 3] + (n[k + 7] - n[k + 3]) * u,
                                )
                            }
                        }
                    }
                }
            }
            if (pts.isNotEmpty()) samples += pts
        }
    }
    if (samples.size <= 1) return samples.size
    val parent = IntArray(samples.size) { it }
    fun find(v: Int): Int {
        var x = v; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x
    }
    for (i in samples.indices) {
        val a = samples[i]
        for (j in i + 1 until samples.size) {
            if (find(i) == find(j)) continue
            val b = samples[j]
            var touch = false
            outer@ for (pa in a) for (pb in b) {
                val dx = pa[0] - pb[0]; val dy = pa[1] - pb[1]; val dz = pa[2] - pb[2]
                val reach = pa[3] + pb[3] + 0.08f
                if (dx * dx + dy * dy + dz * dz <= reach * reach) { touch = true; break@outer }
            }
            if (touch) parent[find(j)] = find(i)
        }
    }
    return samples.indices.map { find(it) }.distinct().size
}

// ---------- Sheet composition: 5-tile rows (Drawing | Front | 3/4 | Side | 20s Free Life) ----------

private fun composeScrawlSheet(
    entries: List<ScrawlOut>,
    page: Int,
    pages: Int,
    rankStart: Int,
    tileW: Int,
    tileH: Int,
    curated: Boolean,
): Picture {
    val rowW = tileW * SCRAWL_COLS + SCRAWL_GAP * (SCRAWL_COLS - 1)
    val noteW = if (curated) 280 else 0
    val sheetW = SCRAWL_MARGIN * 2 + rowW + (if (curated) 10 + noteW else 0)
    val rowH = SCRAWL_TOP_H + tileH + SCRAWL_BOT_H
    val sheetH = SCRAWL_MARGIN * 2 + SCRAWL_HEADER_H + entries.size * (rowH + SCRAWL_ROW_GAP)

    val img = BufferedImage(sheetW, sheetH, BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    g.color = Color(0xf4efe3)
    g.fillRect(0, 0, sheetW, sheetH)

    g.font = Font(Font.SANS_SERIF, Font.BOLD, 12)
    g.color = Color(0x3a342c)
    val header = if (curated) {
        "IW-177 Any Scrawl — Worst Sheet  [${SCRAWL_TILES.joinToString(" | ")}]"
    } else {
        "IW-177 Any Scrawl  page $page/$pages  (ranks #$rankStart..#${rankStart + entries.size - 1})  [${SCRAWL_TILES.joinToString(" | ")}]"
    }
    g.drawString(header, SCRAWL_MARGIN, SCRAWL_MARGIN + 15)
    g.color = Color(0xd2c9b6)
    g.drawLine(SCRAWL_MARGIN, SCRAWL_MARGIN + SCRAWL_HEADER_H - 3, sheetW - SCRAWL_MARGIN, SCRAWL_MARGIN + SCRAWL_HEADER_H - 3)

    val topFont = Font(Font.SANS_SERIF, Font.BOLD, 11)
    val botFont = Font(Font.SANS_SERIF, Font.PLAIN, 10)
    val botBold = Font(Font.SANS_SERIF, Font.BOLD, 10)

    for (i in entries.indices) {
        val e = entries[i]
        val rank = rankStart + i
        val y0 = SCRAWL_MARGIN + SCRAWL_HEADER_H + i * (rowH + SCRAWL_ROW_GAP)
        val m = e.metrics

        g.font = topFont
        g.color = if (e.crashed) Color(0xb51818) else Color(0x1f1b17)
        val title = "#$rank  s${e.seed}  [${e.kind}]  ${e.label}  (${m.buildMs}ms, local ${m.localMs}ms)"
        g.drawString(title, SCRAWL_MARGIN + 1, y0 + 12)

        val tileY = y0 + SCRAWL_TOP_H
        for (c in 0 until SCRAWL_COLS) {
            val tx = SCRAWL_MARGIN + c * (tileW + SCRAWL_GAP)
            val pic = e.tiles[c] ?: labelTile("—", tileW, tileH, false)
            blitPicture(img, pic, tx, tileY)
            g.color = if (e.crashed && c >= 1) Color(0xc81e1e) else if (m.flags.isNotEmpty() && c >= 1) Color(0xb87654) else Color(0xd0c7b4)
            g.drawRect(tx, tileY, tileW - 1, tileH - 1)
        }

        val botY = tileY + tileH + 12
        if (m.flags.isNotEmpty()) {
            g.font = botBold
            g.color = Color(0xc01a1a)
            g.drawString(m.flags.joinToString("  |  "), SCRAWL_MARGIN + 1, botY)
        } else {
            g.font = botFont
            g.color = Color(0x5e574d)
            g.drawString("ok  balls=${m.balls} limbs=${m.limbs} eyes=${m.eyeCount} clusters=${m.inputClusters}->${m.meshIslands}", SCRAWL_MARGIN + 1, botY)
        }

        if (curated && e.note.isNotBlank()) {
            g.font = botFont
            g.color = Color(0x2d2822)
            val nx = SCRAWL_MARGIN + rowW + 10
            var ny = tileY + 14
            for (line in wrapScrawlText(g, e.note, noteW).take(6)) {
                g.drawString(line, nx, ny)
                ny += 14
            }
        }
    }
    g.dispose()
    return bufferedToPicture(img)
}

private fun wrapScrawlText(g: java.awt.Graphics2D, text: String, maxW: Int): List<String> {
    val fm = g.fontMetrics
    val out = ArrayList<String>()
    val cur = StringBuilder()
    for (w in text.split(' ')) {
        val cand = if (cur.isEmpty()) w else "$cur $w"
        if (fm.stringWidth(cand) <= maxW) { cur.clear(); cur.append(cand) }
        else { if (cur.isNotEmpty()) out += cur.toString(); cur.clear(); cur.append(w) }
    }
    if (cur.isNotEmpty()) out += cur.toString()
    return out
}
