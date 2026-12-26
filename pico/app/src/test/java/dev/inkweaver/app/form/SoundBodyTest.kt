package dev.inkweaver.app.form

import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundBodyTest {
    private fun good(): List<Pair<String, String>> {
        val root = File("src/test/resources")
        return root.walk().filter { it.isFile && it.extension == "json" }
            .map { it.relativeTo(root).path to it.readText() }
            .filter { DesignParser.parse(it.second, stand = false) is DesignResult.Success }
            .sortedBy { it.first }.toList()
    }

    private fun raw(text: String) = (DesignParser.parse(text, stand = false) as DesignResult.Success).design

    @Test fun goodAnswersAreLeftAsTheyAre() {
        val changed = good().filter { (_, text) ->
            val r = raw(text)
            val stood = Anatomy.standAll(r)
            val down = SoundBody.setDown(stood) // IW-175: a move down is no change of shape
            SoundBody.settle(r) !== r || SoundBody.join(down) !== down
        }.map { it.first }
        assertTrue("changed: $changed", changed.isEmpty())
    }

    /** 200 answers disturbed as an AI disturbs them: after the pass all is one piece and the eyes are a sound pair. */
    @Test fun disturbedAnswersComeOutSound() {
        val bases = good().map { it.first to raw(it.second) }.filter { (_, d) ->
            d.kind == DesignKind.CREATURE && d.details.any { it is Eye } && d.parts.isNotEmpty() && faults(Anatomy.standAll(d)).isEmpty()
        }
        assertTrue("only ${bases.size} sound answers to disturb", bases.size >= 8)
        val bad = ArrayList<String>()
        for (seed in 0 until SEEDS) {
            val random = Random(seed)
            val (name, base) = bases[seed % bases.size]
            var d = base
            val done = List(1 + random.nextInt(2)) { random.nextInt(5) }.distinct()
            for (k in done) d = disturb(d, k, random)
            val found = faults(SoundBody.join(Anatomy.standAll(SoundBody.settle(d))))
            if (found.isNotEmpty()) bad += "seed $seed $name $done: ${found.take(2)}"
        }
        assertTrue("${bad.size} of $SEEDS unsound:\n${bad.take(15).joinToString("\n")}", bad.isEmpty())
    }

    /** One, three or five eyes strewn over a made-up head leave two; four alike in a row are a many-eyed being. */
    @Test fun aHeadHasTwoEyesOrIsManyEyed() {
        val seed = System.nanoTime() and 0xffffff
        val random = Random(seed)
        val bad = ArrayList<String>()
        repeat(SEEDS) { n ->
            fun f(a: Float, b: Float) = a + random.nextFloat() * (b - a)
            val head = f(0.3f, 0.6f)
            val count = intArrayOf(1, 3, 4, 5)[random.nextInt(4)]
            val eye = head * f(0.12f, 0.2f)
            val eyes = (0 until count).joinToString(",") { i ->
                val x = head * (-0.6f + 1.2f * (i + 0.5f) / count)
                val y = 1.5f + if (count == 4) 0f else head * f(-0.2f, 0.4f)
                """{"k":"eye","c":[$x,$y,${head * 0.8f}],"r":$eye,"d":[0,0,1]}"""
            }
            val text = """{"kind":"creature","parts":[{"k":"ball","c":[0,0.6,0],"s":[0.5,0.5,0.4]},
                {"k":"ball","c":[0,1.5,0],"s":[$head,$head,$head]}],"details":[$eyes]}"""
            val left = SoundBody.join(raw(text)).details.filterIsInstance<Eye>().sumOf { (if (it.mirror) 2 else 1).toInt() }
            if (left != if (count == 4) 4 else 2) bad += "head $n: $count eyes left $left"
        }
        assertTrue("seed $seed\n" + bad.take(10).joinToString("\n"), bad.isEmpty())
    }

    /** Made-up heads much thicker than their eyes were set for, on wire necks: the eyes show and the neck is clay. */
    @Test fun aSwallowedEyeComesOutAndNoNeckIsAWire() {
        val seed = System.nanoTime() and 0xffffff
        val random = Random(seed)
        val bad = ArrayList<String>()
        repeat(SEEDS) { n ->
            fun f(a: Float, b: Float) = a + random.nextFloat() * (b - a)
            val head = f(0.4f, 0.7f)
            val eye = head * f(0.1f, 0.15f)
            // Where the eyes sat on a head half as thick: deep inside this one.
            val x = head * f(0.2f, 0.3f); val y = 2f + head * f(-0.1f, 0.2f); val z = head * f(0.3f, 0.45f)
            val wire = f(0.002f, 0.01f)
            val text = """{"kind":"creature","parts":[{"k":"ball","c":[0,0.6,0],"s":[0.8,0.5,0.4]},
                {"k":"limb","p":[[0,0.6,0,$wire],[0,2,0,$wire]]},{"k":"ball","c":[0,2,0],"s":[$head,$head,$head]}],
                "details":[{"k":"eye","c":[-$x,$y,$z],"r":$eye,"d":[0,0,1]},{"k":"eye","c":[$x,$y,$z],"r":$eye,"d":[0,0,1]}]}"""
            val made = SoundBody.join(SoundBody.settle(raw(text)))
            val solids = made.parts.filter { !(it is Ball && it.cut) }
            val sunk = made.details.filterIsInstance<Eye>().count { e -> solids.minOf { Anatomy.distance(it, e.center) } < -e.radius }
            val neck = made.parts.filterIsInstance<Limb>().maxOf { l -> (3 until l.nodes.size step 4).maxOf { l.nodes[it] } }
            if (sunk > 0 || neck < 0.03f) bad += "head $n: $sunk eyes sunk, neck $neck"
        }
        assertTrue("seed $seed\n" + bad.take(10).joinToString("\n"), bad.isEmpty())
    }

    private fun FormDesign.with(parts: List<Part>, details: List<Detail>) =
        FormDesign(name, story, kind, viewDistance, skin, parts, details, world, nature, life, declaredLegs, others, atX, atZ)

    private fun disturb(d: FormDesign, kind: Int, random: Random): FormDesign {
        fun far() = (0.1f + 0.4f * random.nextFloat()) * if (random.nextBoolean()) 1f else -1f
        fun sideways() = d.details.filterIsInstance<Eye>().let { e -> abs(e.sumOf { it.look.x.toDouble() }) > 0.3 * abs(e.sumOf { it.look.z.toDouble() }) }
        return when (kind) {
            // The head beside the plane and a spine wound in depth: every number moves with the body it sits on.
            0 -> if (!sideways()) d else {
                val amp = far(); val phase = random.nextFloat() * 6f
                fun dz(x: Float) = amp * sin(0.9f * x + phase)
                d.with(
                    d.parts.map { p ->
                        when (p) {
                            is Limb -> Limb(FloatArray(p.nodes.size) { i -> if (i % 4 == 2) p.nodes[i] + dz(p.nodes[i - 2]) else p.nodes[i] }, p.blend, p.mirror, p.move, p.color, p.pattern)
                            is Ball -> p.moved(0f, 0f, dz(p.center.x))
                            is Box -> p.moved(0f, 0f, dz(p.center.x))
                        }
                    },
                    d.details.map { x -> Anatomy.moved(x) { q -> P3(q.x, q.y, q.z + dz(q.x)) } },
                )
            }
            // A pair without `m`.
            1 -> if (!sideways() || d.details.count { it is Eye } != 1) d else d.with(
                d.parts, d.details.map { if (it is Eye) Eye(it.center, it.radius, it.look, it.color, false) else it },
            )
            // A part or a mark 0.1 to 0.5 m off.
            2 -> {
                val angle = random.nextFloat() * 6.283f
                val long = abs(far())
                val dx = cos(angle) * long; val dy = sin(angle) * long
                if (random.nextBoolean()) {
                    val i = random.nextInt(d.parts.size)
                    d.with(d.parts.mapIndexed { k, p -> if (k == i && !(p is Ball && p.cut)) p.moved(dx, dy, 0f) else p }, d.details)
                } else {
                    val i = random.nextInt(d.details.size)
                    d.with(d.parts, d.details.mapIndexed { k, x -> if (k == i) Anatomy.moved(x) { P3(it.x + dx, it.y + dy, it.z) } else x })
                }
            }
            // The body drawn a second time through itself.
            3 -> {
                val c = d.parts.filterIsInstance<Limb>().filter { !it.mirror }.maxByOrNull { Anatomy.volume(it) } ?: return d
                val n = FloatArray(c.nodes.size) { i -> when (i % 4) { 1 -> c.nodes[i] - 0.4f * c.nodes[i + 2]; 3 -> 0.8f * c.nodes[i]; else -> c.nodes[i] } }
                d.with(d.parts + Limb(n, c.blend, false, null, 0xd9b468, null), d.details)
            }
            // An eye far too large or far too small.
            else -> {
                val k = if (random.nextBoolean()) 4f else 0.15f
                val first = d.details.indexOfFirst { it is Eye }
                d.with(d.parts, d.details.mapIndexed { i, x -> if (i == first && x is Eye) Eye(x.center, x.radius * k, x.look, x.color, x.mirror) else x })
            }
        }
    }

    private class Sphere(val x: Float, val y: Float, val z: Float, val r: Float)

    /** A solid filled with spheres, measured apart from the code under test. */
    private fun fill(p: Part, side: Float): List<Sphere> = when (p) {
        is Limb -> (4 until p.nodes.size step 4).flatMap { i ->
            (0..24).map { k ->
                fun at(j: Int) = p.nodes[i - 4 + j] + (p.nodes[i + j] - p.nodes[i - 4 + j]) * k / 24f
                Sphere(at(0), at(1), at(2) * side, at(3))
            }
        }
        is Ball -> box(p.center, p.radii, side, true)
        is Box -> box(p.center, p.half, side, false)
    }

    private fun box(c: P3, h: P3, side: Float, round: Boolean): List<Sphere> {
        val out = ArrayList<Sphere>()
        for (i in -4..4) for (j in -4..4) for (k in -4..4) {
            if (round && i * i + j * j + k * k > 17) continue
            out += Sphere(c.x + h.x * i / 4f, c.y + h.y * j / 4f, c.z * side + h.z * k / 4f, minOf(h.x, h.y, h.z) / 8f)
        }
        return out
    }

    private fun gap(a: List<Sphere>, b: List<Sphere>): Float {
        var best = Float.MAX_VALUE
        for (p in a) for (q in b) {
            val x = p.x - q.x; val y = p.y - q.y; val z = p.z - q.z
            best = min(best, sqrt(x * x + y * y + z * z) - p.r - q.r)
        }
        return best
    }

    private fun faults(d: FormDesign): List<String> {
        val out = ArrayList<String>()
        val solids = d.parts.filter { !(it is Ball && it.cut) }.flatMap { p ->
            (if (p.mirror) listOf(1f, -1f) else listOf(1f)).map { fill(p, it) }
        }
        val reached = HashSet<Int>()
        val next = ArrayList<Int>()
        val start = solids.indices.maxBy { solids[it].size }
        reached += start; next += start
        while (next.isNotEmpty()) {
            val a = next.removeAt(next.size - 1)
            for (b in solids.indices) if (b !in reached && gap(solids[a], solids[b]) < LOOSE) { reached += b; next += b }
        }
        if (reached.size < solids.size) out += "${solids.size - reached.size} loose solids"

        val clay = solids.flatten()
        fun marks(x: Detail): List<List<Sphere>> = (if (x.mirror) listOf(1f, -1f) else listOf(1f)).map { s ->
            val pts = Anatomy.points(x)
            val r = when (x) { is Eye -> x.radius; is Spike -> x.radius; is Line -> x.radius; is Orb -> x.radius; is Curl -> x.radius; is Fan -> x.width / 2 }
            val line = if (x is Fan) pts else pts + pts.zipWithNext { a, b -> P3((a.x + b.x) / 2, (a.y + b.y) / 2, (a.z + b.z) / 2) }
            line.map { Sphere(it.x, it.y, it.z * s, r) }
        }
        var floating = d.details.flatMap(::marks)
        val sitting = ArrayList<Sphere>(clay)
        while (true) {
            val found = floating.filter { gap(it, sitting) < HOVER }
            if (found.isEmpty()) break
            found.forEach { sitting.addAll(it) }
            floating = floating - found.toSet()
        }
        if (floating.isNotEmpty()) out += "${floating.size} loose marks"

        val eyes = d.details.filterIsInstance<Eye>()
        if (eyes.sumOf { (if (it.mirror) 2 else 1).toInt() } < 2) out += "one eye"
        if (eyes.isNotEmpty() && eyes.maxOf { it.radius } > 1.6f * eyes.minOf { it.radius }) out += "eyes unlike ${eyes.map { it.radius }}"
        return out
    }

    private companion object {
        const val SEEDS = 200
        const val LOOSE = 0.06f
        const val HOVER = 0.12f
    }
}
