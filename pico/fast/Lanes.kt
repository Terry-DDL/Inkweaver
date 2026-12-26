// The fast lanes of tools/fast.sh (docs/fast-loop.md): made-up beings from a seed, and laws that are measured on the
// built skin, the walking body and the rendered picture. No Gradle, no Android, no emulator.
package dev.inkweaver.app.fast

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.FormMesh
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.gate.GateBuild
import dev.inkweaver.app.gate.GateMeasures
import dev.inkweaver.app.gate.Numbers
import dev.inkweaver.app.look.Picture
import dev.inkweaver.app.look.Renderer
import dev.inkweaver.app.look.sheetTexture
import dev.inkweaver.app.look.skinSampler
import dev.inkweaver.app.look.writePng
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.PaintedBatch
import dev.inkweaver.app.paint.PaintedWorld
import dev.inkweaver.app.paint.WorldLight
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.system.exitProcess

private const val BEINGS = 40

/** A head: its middle, its size and where it looks. */
private class Head(val c: FloatArray, val r: Float, val d: FloatArray)

/** A made-up being: the answer text and what the generator knows about it, for laws the answer itself cannot bend. */
private class Being(val name: String, val says: String, val design: FormDesign, val knees: List<FloatArray>, val heads: List<Head>)

private fun design(json: String): FormDesign = when (val r = DesignParser.parse(json)) {
    is DesignResult.Success -> r.design
    else -> error("a made-up being is not read: $r\n$json")
}

/**
 * Being [n] of a seed. The number of legs goes round 0 to 12, so that every run has all of them; everything else is
 * drawn by chance: lengths, thicknesses, none to two heads, wings, a tail, where the face looks, how crooked it is.
 * [kneeOff] draws the legs that far beside the knees it then reports, which is the fault of --break.
 */
private fun being(seed: Long, n: Int, kneeOff: Float): Being {
    val rng = Random(seed * 1_000_003 + n)
    fun f(from: Float, to: Float) = from + rng.nextFloat() * (to - from)
    val legs = n % 13
    val crooked = if (rng.nextBoolean()) f(0.03f, 0.1f) else 0f
    fun j() = if (crooked == 0f) 0f else f(-crooked, crooked)
    val half = f(0.3f, 1.4f)
    val thick = f(0.15f, 0.45f)
    val legLength = f(0.2f, 1.2f)
    val legThick = f(0.05f, 0.13f)
    val y = if (legs == 0) thick + 0.02f else legLength + thick * 0.6f
    fun p(x: Float, y: Float, z: Float, r: Float) = "[$x,$y,$z,$r]"
    fun limb(move: String, vararg points: String) = """{"k":"limb",${if (move.isEmpty()) "" else "\"move\":\"$move\","}"p":[${points.joinToString(",")}]}"""
    val parts = arrayListOf(limb("", p(-half, y + j(), j(), thick * 0.7f), p(j(), y + f(-0.1f, 0.1f), j(), thick), p(half, y + j(), j(), thick * 0.8f)))
    val knees = ArrayList<FloatArray>()
    val pairs = (legs + 1) / 2
    for (leg in 0 until legs) {
        val pair = leg / 2
        val side = if (leg % 2 == 0) 1f else -1f
        val x = (if (pairs == 1) 0f else -half * 0.85f + half * 1.7f * pair / (pairs - 1f)) + j()
        val r = legThick * (1f + j() * 3f)
        val knee = floatArrayOf(x + 0.08f + j(), y * 0.5f + j(), side * (thick * 0.6f + 0.1f) + j())
        parts += limb("step", p(x, y, side * thick * 0.5f, r * 1.4f), p(knee[0] + kneeOff, knee[1], knee[2], r), p(x + j(), r, knee[2] + side * 0.03f, r))
        knees += knee
    }
    val headCount = if (n % 7 == 3) 0 else if (n % 7 == 5) 2 else 1
    val look = listOf(0f, PI.toFloat() / 4, PI.toFloat() / 2)[rng.nextInt(3)]
    val heads = ArrayList<Head>()
    val eyes = ArrayList<String>()
    for (h in 0 until headCount) {
        val r = f(0.2f, 0.42f)
        val end = if (h == 0) 1f else -1f
        val c = floatArrayOf(end * (half + r * 0.6f), y + f(0.1f, 0.6f), j())
        val d = floatArrayOf(end * cos(look), 0f, sin(look))
        parts += limb("", p(end * half, y, 0f, thick * 0.6f), p(c[0], c[1], c[2], r * 0.6f))
        parts += """{"k":"ball","c":[${c[0]},${c[1]},${c[2]}],"s":[$r,$r,$r]}"""
        // Two eyes, to the left and right of where the head looks, at one height.
        for (side in listOf(-1f, 1f)) {
            val a = 0.6f * side
            val ex = d[0] * cos(a) - d[2] * sin(a); val ez = d[0] * sin(a) + d[2] * cos(a)
            eyes += """{"k":"eye","c":[${c[0] + ex * r * 0.93f},${c[1] + r * 0.2f},${c[2] + ez * r * 0.93f}],"r":${r * 0.2f},"d":[$ex,0,$ez],"color":"#302010"}"""
        }
        heads += Head(c, r, d)
    }
    val wings = rng.nextInt(4) == 0
    if (wings) for (side in listOf(-1f, 1f)) parts += limb("flap", p(0f, y, side * thick * 0.7f, 0.1f), p(-0.1f, y + 0.25f, side * (thick + 0.55f), 0.07f), p(-0.3f + j(), y + 0.15f, side * (thick + f(0.8f, 1.4f)), 0.04f))
    val tail = rng.nextBoolean() && headCount < 2
    if (tail) parts += limb("wag", p(-half, y, 0f, thick * 0.4f), p(-half - 0.4f, y + 0.2f, j(), 0.08f), p(-half - f(0.5f, 1f), y + 0.45f, j(), 0.05f))
    fun colour() = String.format(Locale.ROOT, "#%06x", rng.nextInt(0x1000000))
    val pattern = SkinPattern.entries[rng.nextInt(SkinPattern.entries.size)].name.lowercase()
    val skin = """{"pattern":"$pattern","tint":"${colour()}","accent":"${colour()}"}"""
    val json = """{"name":"made $n","kind":"creature","skin":$skin,"parts":[${parts.joinToString(",")}],"details":[${eyes.joinToString(",")}],"world":{"mood":"dawn","ground":"grass"}}"""
    val says = "$legs legs, $headCount heads, body ${fmt(half * 2)} x ${fmt(thick)}, leg ${fmt(legLength)}, face ${(look * 180 / PI).toInt()}" +
        (if (wings) ", wings" else "") + (if (tail) ", tail" else "") + (if (crooked > 0f) ", crooked" else "")
    return Being("$seed-$n", says, design(json), knees, heads)
}

private fun fmt(v: Float) = String.format(Locale.ROOT, "%.2f", v)

private fun meshes(b: GateBuild) = listOfNotNull(b.built.sculpture?.mesh) + b.built.details.map { it.mesh }

/** A coarser skin for the lanes that move it: the same shape, a ninth of the triangles to carry along. */
private val COARSE = FormLimits(sculptureTriangles = 4_000, detailTriangles = 2_000, sculptureStep = 0.06f)

private fun body(d: FormDesign, limits: FormLimits = PaintLimits.FORM) = GateBuild(d, FormEngine.build(d, 7L, limits), lazy { error("no world in this lane") }, 0f, 0f)

/** How many rays from [q] cross the skin, odd or even, by majority of three slanted directions. */
private fun inside(m: FormMesh, q: FloatArray): Boolean {
    val p = m.positions
    var votes = 0
    for (dir in listOf(floatArrayOf(0.13f, 1f, 0.07f), floatArrayOf(1f, 0.11f, 0.17f), floatArrayOf(-0.19f, 0.05f, 1f))) {
        var crossings = 0
        for (t in m.indices.indices step 3) {
            val a = m.indices[t] * 3; val b = m.indices[t + 1] * 3; val c = m.indices[t + 2] * 3
            val e1x = p[b] - p[a]; val e1y = p[b + 1] - p[a + 1]; val e1z = p[b + 2] - p[a + 2]
            val e2x = p[c] - p[a]; val e2y = p[c + 1] - p[a + 1]; val e2z = p[c + 2] - p[a + 2]
            val hx = dir[1] * e2z - dir[2] * e2y; val hy = dir[2] * e2x - dir[0] * e2z; val hz = dir[0] * e2y - dir[1] * e2x
            val det = e1x * hx + e1y * hy + e1z * hz
            if (abs(det) < 1e-12f) continue
            val sx = q[0] - p[a]; val sy = q[1] - p[a + 1]; val sz = q[2] - p[a + 2]
            val u = (sx * hx + sy * hy + sz * hz) / det
            if (u < 0f || u > 1f) continue
            val kx = sy * e1z - sz * e1y; val ky = sz * e1x - sx * e1z; val kz = sx * e1y - sy * e1x
            val v = (dir[0] * kx + dir[1] * ky + dir[2] * kz) / det
            if (v < 0f || u + v > 1f) continue
            if ((e2x * kx + e2y * ky + e2z * kz) / det > 0f) crossings++
        }
        if (crossings % 2 == 1) votes++
    }
    return votes >= 2
}

/** How far the two eyes of a head are from level, as a share of the distance between them; 1 when one is missing. */
private fun tilt(b: GateBuild, head: Head): Float {
    val sum = Array(2) { FloatArray(3) }
    val count = IntArray(2)
    for (group in b.built.details) if (group.eyes) {
        val p = group.mesh.positions
        for (i in p.indices step 3) {
            val x = p[i] - head.c[0]; val y = p[i + 1] - head.c[1]; val z = p[i + 2] - head.c[2]
            if (x * x + y * y + z * z > head.r * head.r * 2.6f) continue
            val across = z * head.d[0] - x * head.d[2]
            val s = if (across < 0f) 0 else 1
            sum[s][0] += across; sum[s][1] += y; count[s]++
        }
    }
    if (count[0] == 0 || count[1] == 0) return 1f
    val wide = abs(sum[1][0] / count[1] - sum[0][0] / count[0])
    return abs(sum[1][1] / count[1] - sum[0][1] / count[0]) / max(wide, 0.01f)
}

/** Turns the eyes of one head about the line it looks along: the askew head of --break. */
private fun askew(b: GateBuild, head: Head, angle: Float) {
    val c = cos(angle); val s = sin(angle)
    for (group in b.built.details) if (group.eyes) {
        val p = group.mesh.positions
        for (i in p.indices step 3) {
            val x = p[i] - head.c[0]; val y = p[i + 1] - head.c[1]; val z = p[i + 2] - head.c[2]
            if (x * x + y * y + z * z > head.r * head.r * 2.6f) continue
            val across = z * head.d[0] - x * head.d[2]
            val turned = across * c - y * s
            p[i] += -head.d[2] * (turned - across)
            p[i + 2] += head.d[0] * (turned - across)
            p[i + 1] = head.c[1] + across * s + y * c
        }
    }
}

/** One being's result: the laws it broke and, for the sheet, one small picture. */
private class Result(val being: Being, val numbers: Numbers, val picture: Picture?, val walked: Float = 0f, val failed: String? = null)

private const val W = 200
private const val H = 150

private fun solid(m: FormMesh, positions: FloatArray): PaintedBatch {
    val n = positions.size / 3
    val colors = FloatArray(n * 4) { if (it % 4 == 3) 1f else m.colors.getOrElse(it / 4 * 3 + it % 4) { 0.4f } }
    return PaintedBatch(PaintTexture.GRAIN, PaintLayer.SCULPTURE, positions, FloatArray(n * 2), colors, colors, m.indices)
}

/** The batches in one small picture, seen from [turn] radians about the height axis, framed by their own size. */
private fun picture(batches: List<PaintedBatch>, turn: Float, paper: FloatArray, skin: ((Float, Float, FloatArray) -> Unit)? = null): Picture {
    val lo = FloatArray(3) { 1e9f }; val hi = FloatArray(3) { -1e9f }
    for (b in batches) for (i in b.positions.indices) { lo[i % 3] = min(lo[i % 3], b.positions[i]); hi[i % 3] = max(hi[i % 3], b.positions[i]) }
    val mid = FloatArray(3) { (lo[it] + hi[it]) / 2 }
    val reach = sqrt((0..2).sumOf { ((hi[it] - lo[it]) * (hi[it] - lo[it])).toDouble() }).toFloat() / 2
    val away = reach * 2.6f + 0.2f
    val eye = floatArrayOf(mid[0] + cos(turn) * away, mid[1] + away * 0.2f, mid[2] + sin(turn) * away)
    val render = Renderer(W, H, eye, mid, 45f)
    render.sky(paper, paper, paper)
    for (b in batches.sortedBy { it.transparent }) render.draw(b, if (b.texture == PaintTexture.SKIN && skin != null) skin else sheetTexture(b.texture))
    return render.picture()
}

private val PAPER = floatArrayOf(0.84f, 0.81f, 0.73f)

/**
 * The laws of a lane and their limits: those of the gate where it has them (tools/gate-limits.tsv). The [open] ones
 * are over their limit on today's code already; they are counted, and turn a lane red only when a being gets worse
 * than it was with the same seed (--keep), by the gate's own rule.
 */
private class Laws(val held: Map<String, Float>, val open: Map<String, Float> = emptyMap())

private fun laws(lane: String, root: File): Laws {
    val gate = File(root, "tools/gate-limits.tsv").readLines().filter { it.startsWith("@limit\t") }.associate { it.split('\t').let { c -> c[1] to c[2].toFloat() } }
    fun of(vararg keys: String) = keys.associateWith { gate.getValue(it) }
    return when (lane) {
        "walk" -> Laws(of("motionNan"), of("footSlide", "floatPct", "sunkCm"))
        "life" -> Laws(of("motionNan", "brakePct", "trembleHz", "wanderM"), of("jerkCm", "inLensCm"))
        "form" -> Laws(of("nan", "holes", "loose", "skinTriangles") + mapOf("kneesOut" to 0f, "headTilt" to 0.15f))
        "look" -> Laws(mapOf("badValues" to 0f, "cutPixels" to 0f), mapOf("faintPct" to 50f))
        else -> error("lanes: walk life form look")
    }
}

private fun walk(seed: Long, n: Int, broken: Boolean): Result {
    val being = being(seed, n, 0f)
    val b = body(being.design, COARSE)
    val numbers = Numbers()
    val parts = meshes(b)
    var posed: List<FloatArray>? = null
    var slide = 0f
    val walked = GateMeasures.motion(b, numbers, 8f, 8f) { frame, now, foot, pose ->
        // The fault: the feet go forth and back under the walking body, 2.5 cm each frame.
        if (broken) {
            slide = 0.025f * abs((frame % 24) - 12)
            for (i in foot.indices) if (foot[i]) now[i * 3] += slide
        }
        if (frame == 11 * 30) posed = parts.indices.map { (pose(it) ?: parts[it].positions).copyOf() }
    }
    val at = posed
    val picture = picture(parts.mapIndexed { i, m -> solid(m, at?.get(i) ?: m.positions) }, (PI / 2).toFloat(), PAPER)
    return Result(being, numbers, picture, walked)
}

private fun life(seed: Long, n: Int, broken: Boolean): Result {
    val being = being(seed, n, 0f)
    val numbers = Numbers()
    val walked = GateMeasures.motion(body(being.design, COARSE), numbers, 40f, 4f) { frame, now, _, _ ->
        // The fault: for one frame the whole body stands 40 cm aside.
        if (broken && frame == 300) for (i in now.indices step 3) now[i] += 0.4f
    }
    return Result(being, numbers, null, walked)
}

private fun form(seed: Long, n: Int, broken: Boolean): Result {
    val being = being(seed, n, if (broken && n % 13 != 0) 0.45f else 0f)
    val b = body(being.design)
    if (broken) being.heads.firstOrNull()?.let { askew(b, it, 0.5f) }
    val numbers = Numbers()
    GateMeasures.body(b, numbers, eyes = false)
    val skin = b.built.sculpture!!.mesh
    numbers["kneesOut"] = being.knees.count { !inside(skin, it) }.toFloat()
    numbers["headTilt"] = being.heads.maxOfOrNull { tilt(b, it) } ?: 0f
    return Result(being, numbers, picture(meshes(b).map { solid(it, it.positions) }, (PI / 3).toFloat(), PAPER))
}

/** As the app paints it: the painted body with its ink, seen from the front quarter. */
private fun look(seed: Long, n: Int, broken: Boolean): Result {
    val being = being(seed, n, 0f)
    val d = being.design
    val world = PaintedWorld.of(FormEngine.build(d, 7L, PaintLimits.FORM), d.skin, 7L)
    var mine = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
    // The fault: the body is painted in the colour of the paper.
    if (broken) mine = mine.map { b ->
        val paper = FloatArray(b.colors.size) { if (it % 4 == 3) b.colors[it] else WorldLight.srgbToLinear(PAPER[it % 4]) }
        PaintedBatch(PaintTexture.SOLID, b.layer, b.positions, b.uvs, paper, paper, b.indices, b.transparent, b.twoSided)
    }
    val shown = picture(mine, (PI / 3).toFloat(), PAPER, if (broken) null else skinSampler(world))
    // Where the being is, is known from the same meshes in black; faint is the share of it that is like the paper.
    val black = picture(mine.map { b ->
        val dark = FloatArray(b.colors.size) { if (it % 4 == 3) 1f else 0f }
        PaintedBatch(PaintTexture.SOLID, b.layer, b.positions, b.uvs, dark, dark, b.indices, false, b.twoSided)
    }, (PI / 3).toFloat(), PAPER)
    var there = 0; var faint = 0; var edge = 0; var bad = 0
    for (b in mine) bad += b.positions.count { !it.isFinite() } + b.colors.count { !(it >= 0f && it <= 1f) }
    for (y in 0 until H) for (x in 0 until W) {
        val k = (y * W + x) * 3
        fun far(of: Picture) = (0..2).sumOf { abs((of.rgb[k + it].toInt() and 0xFF) - (of.rgb[it].toInt() and 0xFF)) }
        if (far(black) <= 40) continue
        there++
        if (far(shown) <= 40) faint++
        if (x == 0 || y == 0 || x == W - 1 || y == H - 1) edge++
    }
    val numbers = Numbers()
    numbers["badValues"] = bad.toFloat()
    numbers["faintPct"] = if (there == 0) 100f else faint * 100f / there
    numbers["cutPixels"] = edge.toFloat()
    return Result(being, numbers, shown)
}

private fun run(lane: String, seed: Long, broken: Boolean): List<Result> = (0 until BEINGS).toList().parallelStream().map { n ->
    runCatching {
        when (lane) {
            "walk" -> walk(seed, n, broken)
            "life" -> life(seed, n, broken)
            "form" -> form(seed, n, broken)
            else -> look(seed, n, broken)
        }
    }.getOrElse { e -> Result(being(seed, n, 0f), Numbers(), null, failed = "$e") }
}.collect(java.util.stream.Collectors.toList())

private fun table(results: List<Result>) = results.map { r -> r.numbers.entries.joinToString("\t") { "${it.key}=${it.value}" } }

private fun read(lines: List<String>) = lines.map { line -> line.split('\t').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=').toFloat() } }

/** lane root out-folder [seed] [--break] [--keep] */
fun main(args: Array<String>) {
    val broken = "--break" in args
    val plain = args.filter { !it.startsWith("--") }
    val lane = plain[0]
    val root = File(plain[1])
    val out = File(plain[2])
    val seed = plain.getOrNull(3)?.toLong() ?: (System.nanoTime() % 1_000_000)
    val laws = laws(lane, root)
    println("$lane seed $seed" + if (broken) " with a fault put in" else "")
    val started = System.currentTimeMillis()
    val kept = File(out, "kept-$lane-$seed.tsv")
    // What a fault is compared with: the same beings without it, run now. Otherwise what was kept, if anything.
    val before = if (broken) read(table(run(lane, seed, false))) else kept.takeIf { it.isFile }?.let { read(it.readLines()) }
    val results = run(lane, seed, broken)
    if ("--keep" in args && !broken) { kept.writeText(table(results).joinToString("\n")); println("kept the numbers of seed $seed") }

    val keys = results.flatMap { it.numbers.keys }.distinct()
    println(keys.joinToString("  ") { k -> "$k max ${fmt(results.maxOf { it.numbers[k] ?: 0f })}" })
    if (lane == "walk") println("walked on the ground: ${results.count { it.walked > 0.5f }} of $BEINGS")

    val red = results.mapIndexed { n, r ->
        val why = ArrayList<String>()
        r.failed?.let { why += "did not run: $it" }
        for ((law, limit) in laws.held) if ((r.numbers[law] ?: 0f) > limit) why += law
        for ((law, limit) in laws.held + laws.open) {
            val old = before?.get(n)?.get(law) ?: continue
            val now = r.numbers[law] ?: continue
            // Under its limit a number may move; over it, it must not grow.
            if (now > limit && now > old * 1.1f + (GateMeasures.SLACK[law] ?: 0f)) why += "$law worse than without the change"
        }
        why.distinct()
    }
    for ((law, limit) in laws.open) {
        val count = results.count { (it.numbers[law] ?: 0f) > limit }
        if (count > 0) println("open on today's code: $law over ${fmt(limit)} in $count of $BEINGS" + if (before == null) " (--keep before a change to compare)" else "")
    }
    val pairs = red.flatMapIndexed { n, why -> why.map { it to results[n].being } }
    for ((law, who) in pairs.groupBy({ it.first }, { it.second })) println("broken: $law in ${who.size}, e.g. #${who.first().name.substringAfter('-')} (${who.first().says})")
    val bad = red.count { it.isNotEmpty() }
    if (lane != "life") {
        val cols = 8
        val sheet = Picture(cols * (W + 4), (BEINGS + cols - 1) / cols * (H + 4))
        results.forEachIndexed { n, r ->
            r.picture?.let {
                // A red bar marks a being that broke a law.
                if (red[n].isNotEmpty()) for (y in 0 until 5) for (x in 0 until W) { val k = (y * W + x) * 3; it.rgb[k] = -56; it.rgb[k + 1] = 30; it.rgb[k + 2] = 30 }
                sheet.put(it, n % cols * (W + 4), n / cols * (H + 4))
            }
        }
        val file = File(out, "$lane-$seed${if (broken) "-break" else ""}.png")
        writePng(file, sheet)
        println("sheet $file")
    }
    println("${if (bad == 0) "PASS" else "FAIL"} $lane: ${BEINGS - bad} of $BEINGS beings, ${fmt((System.currentTimeMillis() - started) / 1000f)} s")
    exitProcess(if (bad == 0) 0 else 1)
}
