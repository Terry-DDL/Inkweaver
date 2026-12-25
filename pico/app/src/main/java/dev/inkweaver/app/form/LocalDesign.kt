package dev.inkweaver.app.form

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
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

    private const val CELL = 0.07f
    private const val MAX_BALLS = 30
    private const val MAX_LIMBS = 48
    private const val MAX_INK = 90
    /** A closed round line is a ball: as deep as it is wide, up to this. */
    private const val DEEPEST = 1.8f
    private const val NODES = 14
    private val COARSE = FormLimits(inflatedTriangles = 1000, inflateStep = 0.2f)

    private class Disc(val x: Float, val y: Float, val r: Float, val rz: Float)
    private class Stroke(val line: FloatArray) {
        val x0 = (line.indices step 2).minOf { line[it] }
        val x1 = (line.indices step 2).maxOf { line[it] }
        val y0 = (1 until line.size step 2).minOf { line[it] }
        val y1 = (1 until line.size step 2).maxOf { line[it] }
        val size = max(x1 - x0, y1 - y0)
        val midX = (x0 + x1) / 2
        val midY = (y0 + y1) / 2
        val length = lengthOf(line)
        val closed = line.size >= 8 && gap(line) < max(0.12f, length * 0.14f) && length > 2.2f * size
    }

    /** @param strokes x, y pairs in sheet units with y down, as [FormEngine.inflate] takes them; [seed] from the drawing. */
    fun of(strokes: List<FloatArray>, seed: Long, cancel: CancelCheck = CancelCheck.NEVER): Made? {
        val sheet = FormEngine.inflate(strokes, COARSE, cancel)?.transform ?: return null
        var usable = strokes.map { s ->
            val good = (0 until s.size / 2).filter { s[it * 2].isFinite() && s[it * 2 + 1].isFinite() }
            FloatArray(good.size * 2) { val i = good[it / 2] * 2; if (it % 2 == 0) s[i] else s[i + 1] }
        }.filter { it.isNotEmpty() }
        if (usable.isEmpty()) return null
        var paperW = 0f; var paperH = 0f
        for (k in 0..1) {
            val all = usable.flatMap { s -> (k until s.size step 2).map { s[it] } }
            val span = all.max() - all.min()
            if (k == 0) paperW = span else paperH = span
        }
        // A very busy sheet keeps its longest lines.
        if (usable.size > 120) usable = usable.sortedByDescending { lengthOf(it) }.take(120)
        val lines = usable.map { s ->
            Stroke(thin(FloatArray(s.size) { if (it % 2 == 0) sheet.x(s[it]) else sheet.y(s[it]) }, 0.025f))
        }
        cancel.check()

        val outlines = Outlines.find(lines.map { it.line }, BooleanArray(lines.size) { lines[it].closed }, cancel)
        val inOutline = outlines.flatMap { it.members.asList() }.toSet()
        val rings = lines.indices.filter { lines[it].closed }.map { it to lines[it].line } + outlines.map { -1 to it.ring }
        val width = max(lines.maxOf { it.x1 } - lines.minOf { it.x0 }, 0.3f)
        val height = max(lines.maxOf { it.y1 } - lines.minOf { it.y0 }, 0.3f)
        val whole = hypot(width, height)

        // Small marks inside a shape are eyes when they are few; many of them are spots.
        fun within(x: Float, y: Float, but: Int) = rings.any { (i, ring) -> i != but && inside(ring, x, y) }
        val small = lines.indices.filter { i ->
            val s = lines[i]
            s.size <= max(0.3f, whole * 0.13f) && (s.closed || s.length < 0.25f) && i !in inOutline && within(s.midX, s.midY, i)
        }
        val eyes = if (small.size in 1..5) {
            val high = small.sortedByDescending { lines[it].midY }
            val pair = high.indices.asSequence().flatMap { a -> (a + 1 until high.size).asSequence().map { high[a] to high[it] } }
                .firstOrNull { (a, b) -> abs(lines[a].midY - lines[b].midY) < 0.3f && abs(lines[a].midX - lines[b].midX) > 0.12f }
            pair?.toList() ?: high.take(1).filter { i -> lines[i].midY > lines.minOf { it.y0 } + height * 0.4f }
        } else emptyList()

        val discs = fill(rings.filter { it.first !in eyes }.map { it.second }, cancel)
        fun depth(x: Float, y: Float): Float {
            var z = 0.11f
            for (d in discs) {
                val q = 1f - ((x - d.x) * (x - d.x) + (y - d.y) * (y - d.y)) / (d.r * d.r)
                if (q > 0f) z = max(z, d.rz * sqrt(q))
            }
            return z
        }
        /** True when the whole stroke lies well within the filled shape: a face, a stripe. */
        fun onSkin(i: Int) = discs.isNotEmpty() && lines[i].line.let { p ->
            (p.indices step 2).all { k -> discs.any { d -> hypot(p[k] - d.x, p[k + 1] - d.y) < d.r - 0.1f } }
        }

        val parts = ArrayList<String>()
        for (d in discs) parts += """{"k":"ball","b":0.22,"c":[${n(d.x)},${n(d.y)},0],"s":[${n(d.r)},${n(d.r)},${n(d.rz)}]}"""
        val details = ArrayList<String>()
        /** The solid parts as balls x, y, z, radius, to find what hangs in the air. */
        val solids = discs.mapTo(ArrayList()) { listOf(floatArrayOf(it.x, it.y, 0f, it.r)) }
        var limbs = 0
        /** The person's own line, drawn on the skin on both sides. [under] is how far the body under it reaches without a disc. */
        fun ink(points: FloatArray, under: Float, only: Float? = null) {
            val p = resample(simplify(points), 0.1f)
            val count = p.size / 2
            fun z(x: Float, y: Float) = n(only ?: (max(depth(x, y), under) + 0.025f))
            val both = if (only == null) "\"m\":1," else ""
            var start = 0
            while (details.size < MAX_INK) {
                val end = min(count, start + 19)
                val pts = (start until end).joinToString(",") { "[${n(p[it * 2])},${n(p[it * 2 + 1])},${z(p[it * 2], p[it * 2 + 1])}]" }
                val single = if (count == 1) ",[${n(p[0] + 0.04f)},${n(p[1])},${z(p[0], p[1])}]" else ""
                details += """{"k":"line",$both"r":0.028,"color":"ink","p":[$pts$single]}"""
                if (end >= count) break
                start = end - 1
            }
        }
        fun limb(points: FloatArray, from: Float, to: Float, move: String?, z: Float = 0f) {
            if (limbs >= MAX_LIMBS) return
            // Points close together keep the smooth curve of a chain from swinging out beside a sharp corner.
            var p = resample(simplify(points), 0.35f)
            val count = p.size / 2
            // Only a leg runs downward. Every other chain starts at its lower end, so that none is taken for one.
            var a = from; var b = to
            if (move != "step" && p[1] > p[p.size - 1]) {
                p = FloatArray(p.size) { p[(count - 1 - it / 2) * 2 + it % 2] }
                a = to; b = from
            }
            var start = 0
            do {
                val end = min(count, start + NODES)
                val nodes = (start until end).joinToString(",") { i ->
                    val r = a + (b - a) * (i / max(1f, count - 1f))
                    "[${n(p[i * 2])},${n(p[i * 2 + 1])},${n(z)},${n(r)}]"
                }
                val moves = if (move != null) ""","move":"$move"""" else ""
                parts += """{"k":"limb","b":0.12$moves,"p":[$nodes]}"""
                solids += (start until end - 1).flatMap { i ->
                    val r0 = a + (b - a) * (i / max(1f, count - 1f)); val r1 = a + (b - a) * ((i + 1) / max(1f, count - 1f))
                    val steps = max(1, (hypot(p[i * 2 + 2] - p[i * 2], p[i * 2 + 3] - p[i * 2 + 1]) / 0.08f).toInt())
                    (0..steps).map { k ->
                        val t = k / steps.toFloat()
                        floatArrayOf(p[i * 2] + (p[i * 2 + 2] - p[i * 2]) * t, p[i * 2 + 1] + (p[i * 2 + 3] - p[i * 2 + 1]) * t, z, r0 + (r1 - r0) * t)
                    }
                }
                limbs++
                start = end - 1
            } while (end < count && limbs < MAX_LIMBS)
        }
        for (o in outlines) { limb(fromLowest(o.ring), 0.1f, 0.1f, null); ink(fromLowest(o.ring), 0.11f) }
        for (o in outlines) for (tail in o.tails) if (lengthOf(tail) > 0.15f) { limb(tail, 0.1f, 0.05f, "sway"); ink(tail, 0.1f) }
        val legStrokes = ArrayList<FloatArray>()
        val bodyY = if (discs.isNotEmpty()) discs.first().y else lines.map { it.midY }.average().toFloat()
        val ground = lines.minOf { it.y0 }
        for (i in lines.indices.sortedByDescending { lines[it].length }) {
            val s = lines[i]
            if (i in eyes || i in inOutline) continue
            when {
                onSkin(i) || (i in small && small.size > 5) -> ink(s.line, 0.11f)
                s.line.size == 2 || s.length < 0.12f -> {
                    parts += """{"k":"ball","b":0.15,"c":[${n(s.midX)},${n(s.midY)},0],"s":[0.22,0.22,0.22]}"""
                    solids += listOf(floatArrayOf(s.midX, s.midY, 0f, 0.22f))
                }
                s.closed -> { limb(fromLowest(s.line), 0.1f, 0.1f, null); ink(fromLowest(s.line), 0.11f) }
                else -> {
                    val p = s.line
                    val last = p.size - 2
                    val top = if (p[1] >= p[last + 1]) 0 else last
                    val foot = last - top
                    val drop = p[top + 1] - p[foot + 1]
                    val leg = drop > 0.35f && p[top + 1] > 0.45f && p[foot + 1] < ground + 0.3f && p[foot + 1] < 0.45f &&
                        abs(p[top] - p[foot]) < drop && p[top + 1] <= bodyY + 0.4f && legStrokes.size < 8 &&
                        lines.indices.any { it != i && touches(lines[it].line, p[top], p[top + 1]) }
                    if (leg) {
                        legStrokes += if (top == 0) p else FloatArray(p.size) { p[(p.size / 2 - 1 - it / 2) * 2 + it % 2] }
                    } else {
                        val thick = if (lines.size < 4 && discs.isEmpty()) 0.24f else 0.15f
                        limb(p, thick, thick * 0.45f, if (discs.isEmpty()) "wave" else "sway")
                        ink(p, thick)
                    }
                }
            }
        }
        // Seen from the side, legs stand in pairs: by turns on the near and the far side of the body.
        val legs = legStrokes.size
        val front = facesFront(measure(lines, rings.map { it.second }, 0f, width, height, legs, eyes.size))
        for ((k, drawn) in legStrokes.sortedBy { it[0] }.withIndex()) {
            val x = drawn[0]; val y = drawn[1]
            val z = if (front || legs < 2) 0f else (if (k % 2 == 0) 1f else -1f) * (depth(x, y) * 0.8f).coerceIn(0.18f, 0.4f)
            // It starts inside the body, so that it is joined to it.
            val joint = discs.minByOrNull { hypot(it.x - x, it.y - y) - it.r }
            val leg = if (joint == null) drawn else {
                val far = hypot(joint.x - x, joint.y - y)
                val t = ((far - joint.r * 0.5f) / max(far, 1e-3f)).coerceIn(0f, 1f)
                floatArrayOf(x + (joint.x - x) * t, y + (joint.y - y) * t) + drawn
            }
            limb(leg, 0.17f, 0.11f, "step", z)
            // On a leg that stands to one side the line is on its outer side only.
            ink(drawn, 0.14f, if (z == 0f) null else z + sign(z) * 0.14f)
        }
        // Nothing hangs in the air: what touches nothing gets a neck to the nearest thing that holds.
        for ((from, to) in bridges(solids, cancel)) {
            val (lo, hi) = if (from[1] <= to[1]) from to to else to to from
            parts += """{"k":"limb","b":0.15,"p":[[${n(lo[0])},${n(lo[1])},${n(lo[2])},0.09],[${n(hi[0])},${n(hi[1])},${n(hi[2])},0.09]]}"""
        }
        for (i in eyes) {
            val s = lines[i]
            val r = (s.size / 2).coerceIn(0.09f, 0.22f)
            details += """{"k":"eye","c":[${n(s.midX)},${n(s.midY)},${n(depth(s.midX, s.midY))}],"r":${n(r)},"d":[0,0,1],"color":"#d99a2b"}"""
        }
        cancel.check()

        val measure = measure(lines, rings.map { it.second }, max(paperW, paperH) / 1000f, width, height, legs, eyes.size)
        val result = DesignParser.parse(write(measure, seed, parts, details)) as? DesignResult.Success ?: return null
        return Made(result.design, measure)
    }

    private fun measure(lines: List<Stroke>, rings: List<FloatArray>, paper: Float, w: Float, h: Float, legs: Int, eyes: Int): Measure {
        var corners = 0
        var length = 0f
        for (s in lines) {
            length += s.length
            // A face or a spot says nothing about the character of the outline.
            if (s.size < 0.45f) continue
            val p = thin(s.line, 0.11f)
            var k = 2
            while (k + 5 < p.size) {
                // The turn across one step, so that a corner cut in two still counts once and a gentle curve not at all.
                val ax = p[k] - p[k - 2]; val ay = p[k + 1] - p[k - 1]
                val bx = p[k + 4] - p[k + 2]; val by = p[k + 5] - p[k + 3]
                val d = hypot(ax, ay) * hypot(bx, by)
                if (d > 1e-6f && acos(((ax * bx + ay * by) / d).coerceIn(-1f, 1f)) > PI / 3) {
                    corners++
                    k += 6
                } else k += 2
            }
        }
        val round = rings.maxByOrNull { abs(area(it)) }?.let { ring ->
            val around = lengthOf(ring) + gap(ring)
            (4f * PI.toFloat() * abs(area(ring)) / max(around * around, 1e-3f)).coerceIn(0f, 1f)
        } ?: 0f
        return Measure(
            paper = paper.coerceIn(0f, 1f),
            long = ((max(w, h) / min(w, h) - 1.3f) / 2.2f).coerceIn(0f, 1f),
            sharp = (corners / max(length, 2f) * 1.6f).coerceIn(0f, 1f),
            round = ((round - 0.45f) / 0.4f).coerceIn(0f, 1f),
            legs = legs,
            eyes = eyes,
        )
    }

    /** Drawn from the front it looks at the person; a side view keeps its profile. */
    private fun facesFront(m: Measure) = m.long < 0.25f && (m.eyes == 2 || m.eyes == 0 && m.legs < 3)

    /** The shortest ways, from ball to ball, that join all [solids] to the first and largest. */
    private fun bridges(solids: List<List<FloatArray>>, cancel: CancelCheck): List<Pair<FloatArray, FloatArray>> {
        if (solids.size < 2) return emptyList()
        fun between(a: FloatArray, b: FloatArray) = sqrt((a[0] - b[0]).let { it * it } + (a[1] - b[1]).let { it * it } + (a[2] - b[2]).let { it * it }) - a[3] - b[3]
        val first = solids.indices.maxBy { i -> solids[i].sumOf { (it[3] * it[3]).toDouble() } }
        class Way(var gap: Float, var from: FloatArray, var to: FloatArray)
        val open = solids.indices.filter { it != first }.associateWithTo(LinkedHashMap()) { Way(Float.MAX_VALUE, solids[it][0], solids[first][0]) }
        fun reach(added: List<FloatArray>) {
            for ((i, way) in open) {
                cancel.check()
                for (a in solids[i]) for (b in added) {
                    val d = between(a, b)
                    if (d < way.gap) { way.gap = d; way.from = a; way.to = b }
                }
            }
        }
        val found = ArrayList<Pair<FloatArray, FloatArray>>()
        reach(solids[first])
        while (open.isNotEmpty()) {
            val next = open.minBy { it.value.gap }
            open.remove(next.key)
            if (next.value.gap > 0.02f) found += next.value.from to next.value.to
            reach(solids[next.key])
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

    private fun write(m: Measure, seed: Long, parts: List<String>, details: List<String>): String {
        val pick = ((seed ushr 7) % 1000).toInt()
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
            m.legs > 0 -> """"carry":"ground","wave":0.08,"order":"alternate","spring":0.1,"squash":0.22"""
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
        val (tint, accent) = SKINS[pick % SKINS.size]
        val pattern = when {
            m.sharp > 0.45f -> "leiwen"
            m.long > 0.4f -> "scales"
            m.round > 0.5f -> "clouds"
            m.legs > 0 -> "stripes"
            else -> "feathers"
        }
        val front = facesFront(m)
        val idle = if (m.round > 0.5f) "swell" else "sway"
        val touch = if (m.sharp > 0.45f) """{"do":"shrink"},{"do":"hop"}""" else """{"do":"swell"},{"do":"spin"}"""
        // Short enough to stand whole in the inscription.
        val first = if (small) "Small" else listOf("Quiet", "Warm", "Young", "Kind")[pick % 4]
        val name = first + " " + when {
            m.sharp > 0.45f -> "Thorn"
            m.long > 0.4f -> "Stream"
            m.round > 0.5f -> "Pebble"
            m.legs > 0 -> "Walker"
            else -> "Spirit"
        }
        return """{"name":"$name","story":"Your own lines, awake.","kind":"creature","dist":7,"legs":${m.legs},""" +
            """"rest":true,"skin":{"pattern":"$pattern","tint":"$tint","accent":"$accent","dark":0},""" +
            """"parts":[${parts.joinToString(",")}],"details":[${details.joinToString(",")}],""" +
            """"nature":{"temper":"${if (fear > 0.5f) "shy" else if (play > 0.55f) "friendly" else "calm"}"},""" +
            """"life":{"mood":"$mood","front":$front,"stature":${n(stature(m.paper))},"material":"soft",""" +
            """"motion":{$motion,"tempo":${n(tempo)}},""" +
            """"voice":{"family":"$family","pitch":${n(0.6f - 1.2f * m.paper)}},""" +
            """"temper":{"fear":${n(fear)},"curiosity":${n(curiosity)},"anger":${n(anger)},"play":${n(play)}},""" +
            """"idle":[{"do":"look"},{"do":"$idle","strength":0.5,"secs":1.4}],""" +
            """"touch":[[{"do":"call"},$touch]]},""" +
            """"world":${WORLDS[(pick / SKINS.size) % WORLDS.size]}}"""
    }

    /** Tint and accent: the mineral pigments, each with a light or warm partner that stays clear over it. */
    private val SKINS = listOf(
        "#d9482f" to "#f4c04e", "#2e9c7c" to "#f1ead2", "#2f74bd" to "#cfe8e4", "#eaa92e" to "#d0432c", "#d9607a" to "#f7dcc0",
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

    /** Round discs that together cover the inside of every ring, the widest first. */
    private fun fill(rings: List<FloatArray>, cancel: CancelCheck): List<Disc> {
        if (rings.isEmpty()) return emptyList()
        val x0 = rings.minOf { r -> (r.indices step 2).minOf { r[it] } } - CELL * 2
        val y0 = rings.minOf { r -> (1 until r.size step 2).minOf { r[it] } } - CELL * 2
        val nx = ((rings.maxOf { r -> (r.indices step 2).maxOf { r[it] } } - x0) / CELL).toInt() + 3
        val ny = ((rings.maxOf { r -> (1 until r.size step 2).maxOf { r[it] } } - y0) / CELL).toInt() + 3
        val d = FloatArray(nx * ny)
        for (ring in rings) {
            cancel.check()
            for (y in 0 until ny) for (x in 0 until nx) {
                if (d[x + nx * y] == 0f && inside(ring, x0 + x * CELL, y0 + y * CELL)) d[x + nx * y] = 1e6f
            }
        }
        // Distance to the outline, in two sweeps.
        for (pass in 0..1) for (k in 0 until nx * ny) {
            val i = if (pass == 0) k else nx * ny - 1 - k
            val x = i % nx; val y = i / nx
            if (d[i] == 0f || x == 0 || y == 0 || x == nx - 1 || y == ny - 1) continue
            val s = if (pass == 0) -1 else 1
            d[i] = minOf(d[i], d[i + s] + CELL, d[i + s * nx] + CELL, minOf(d[i + s * nx + 1], d[i + s * nx - 1]) + CELL * 1.41f)
        }
        val found = ArrayList<Disc>()
        val covered = BooleanArray(nx * ny)
        for (i in d.indices.filter { d[it] >= 0.14f }.sortedByDescending { d[it] }) {
            if (found.size >= MAX_BALLS) break
            if (covered[i]) continue
            val cx = x0 + (i % nx) * CELL; val cy = y0 + (i / nx) * CELL; val r = d[i]
            found += Disc(cx, cy, r, min(r, DEEPEST))
            val reach = r * 0.85f
            for (y in max(0, ((cy - reach - y0) / CELL).toInt())..min(ny - 1, ((cy + reach - y0) / CELL).toInt())) {
                for (x in max(0, ((cx - reach - x0) / CELL).toInt())..min(nx - 1, ((cx + reach - x0) / CELL).toInt())) {
                    if (hypot(x0 + x * CELL - cx, y0 + y * CELL - cy) <= reach) covered[x + nx * y] = true
                }
            }
        }
        return found
    }

    private fun inside(ring: FloatArray, x: Float, y: Float): Boolean {
        var odd = false
        var j = ring.size - 2
        for (i in 0 until ring.size - 1 step 2) {
            if ((ring[i + 1] > y) != (ring[j + 1] > y) &&
                x < (ring[j] - ring[i]) * (y - ring[i + 1]) / (ring[j + 1] - ring[i + 1]) + ring[i]
            ) odd = !odd
            j = i
        }
        return odd
    }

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

    /** A closed line begun and ended at its lowest point. */
    private fun fromLowest(ring: FloatArray): FloatArray {
        val count = ring.size / 2
        val low = (0 until count).minBy { ring[it * 2 + 1] }
        return FloatArray((count + 1) * 2) { ring[(low + it / 2) % count * 2 + it % 2] }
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
