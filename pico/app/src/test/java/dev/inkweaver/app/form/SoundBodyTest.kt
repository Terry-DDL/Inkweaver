package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import java.io.File
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundBodyTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private fun answers(): List<Pair<String, String>> {
        val root = File("src/test/resources")
        return root.walk().filter { it.isFile && it.extension == "json" }
            .map { it.relativeTo(root).path to it.readText() }
            .filter { DesignParser.parse(it.second, stand = false) is DesignResult.Success }
            .sortedBy { it.first }.toList()
    }

    private fun raw(text: String) = (DesignParser.parse(text, stand = false) as DesignResult.Success).design

    @Test fun goodAnswersAreLeftAsTheyAre() {
        // Parsing is a syntax check. The fixture pool also contains answers that need geometric repair.
        val random = Random(TestSeed.value)
        repeat(SEEDS) { n ->
            val x = 0.65f + random.nextFloat() * 0.65f
            val y = 0.3f + random.nextFloat() * 0.3f
            val z = 0.4f + random.nextFloat() * 0.25f
            val height = y + random.nextFloat()
            val profile = n % 3 == 0
            val count = if (n % 3 == 2) 3 else 1
            val radius = (0.16f + random.nextFloat() * 0.08f) * cbrt(x * y * z)
            val eyes = (0 until count).joinToString(",") { i ->
                val u = if (profile) {
                    val direction = if (n % 2 == 0) 1f else -1f
                    direction * (0.65f + random.nextFloat() * 0.15f)
                } else (i - (count - 1) / 2f) * 0.45f
                val v = 0.1f + random.nextFloat() * 0.15f
                val w = sqrt(1f - u * u - v * v)
                val look = if (profile) u else 0f
                """{"k":"eye","m":${if (profile) 1 else 0},"c":[${x * u},${height + v * y},${z * w}],
                    "r":$radius,"d":[$look,0,1]}"""
            }
            val design = raw("""{"kind":"creature","life":{"front":${!profile}},
                "parts":[{"k":"ball","c":[0,$height,0],"s":[$x,$y,$z]}],"details":[$eyes]}""")
            assertSame("settling sound answer $n", design, SoundBody.settle(design))
            val down = SoundBody.setDown(Anatomy.standAll(design)) // A move down is no change of shape.
            assertSame("joining sound answer $n", down, SoundBody.join(down))
        }
    }

    /** 200 answers disturbed as an AI disturbs them: after the pass all is one piece and there are two eyes or more. */
    @Test fun disturbedAnswersComeOutSound() {
        val bases = answers().map { it.first to raw(it.second) }.filter { (_, d) ->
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
            val settled = SoundBody.settle(d)
            val found = faults(SoundBody.join(SoundBody.shod(settled, Anatomy.standAll(settled))))
            if (found.isNotEmpty()) bad += "seed $seed $name $done: ${found.take(2)}"
        }
        assertTrue("${bad.size} of $SEEDS unsound:\n${bad.take(15).joinToString("\n")}", bad.isEmpty())
    }

    private fun whole(text: String) = (DesignParser.parse(text) as DesignResult.Success).design

    private fun eyes(d: FormDesign) = d.details.filterIsInstance<Eye>().sumOf { (if (it.mirror) 2 else 1).toInt() }

    /** The six drawings of IW-178 that were meant as they are: a cyclops, three eyes, feelers, friends, a claw. */
    @Test fun whatWasDrawnStays() {
        val cases = (1..6).map { File("src/test/resources/intent/0$it.json").readText() }
        val made = cases.map(::whole)
        assertEquals("one eye", 1, eyes(made[0]))
        assertEquals("three eyes", 3, eyes(made[1]))
        fun feelers(d: FormDesign) = d.parts.filterIsInstance<Limb>().filter { it.color != null && !Face.isOrnament(it) }.map { it.color to it.nodes.toList() }
        assertEquals("unequal feelers", feelers(raw(cases[2])).map { it.first }, feelers(made[2]).map { it.first })
        assertTrue("eyes of the faceless", made[3].details.filterIsInstance<Eye>().all { it.radius < 0.1f })
        assertEquals("friends' eyes", 4, eyes(made[4]))
        assertEquals("friends' bodies", 4, made[4].parts.count { !Face.isOrnament(it) })
        val apart = made[4].parts.map { Anatomy.centre(it).x }
        assertTrue("friends apart: $apart", apart.max() - apart.min() > 2.4f)
        // Standing may make the claw's end a part of its own: whatever is out there stays large.
        val claw = made[5].parts.maxOf { p ->
            when (p) {
                is Ball -> if (p.center.x < -0.9f) maxOf(p.radii.x, p.radii.y, p.radii.z) else 0f
                is Box -> if (p.center.x < -0.9f) maxOf(p.half.x, p.half.y, p.half.z) else 0f
                is Limb -> (0 until p.nodes.size step 4).maxOf { if (p.nodes[it] < -0.9f) p.nodes[it + 3] else 0f }
            }
        }
        assertTrue("claw $claw", claw > 0.25f)
    }

    /** Made-up heads: any number of eyes drawn at the front stays; a lone eye on one flank of a side view gets two. */
    @Test fun aLoneFlankEyeGetsItsPartnerAndNoOtherEyeDoes() {
        val seed = TestSeed.value and 0xffffff
        val random = Random(seed)
        val bad = ArrayList<String>()
        repeat(SEEDS) { n ->
            fun f(a: Float, b: Float) = a + random.nextFloat() * (b - a)
            val head = f(0.3f, 0.6f)
            val r = head * f(0.12f, 0.2f)
            val count = intArrayOf(1, 3, 4, 5)[random.nextInt(4)]
            val front = (0 until count).joinToString(",") { i ->
                val x = head * (-0.6f + 1.2f * (i + 0.5f) / count)
                """{"k":"eye","c":[$x,${1.5f + head * f(-0.2f, 0.4f)},${head * 0.8f}],"r":$r,"d":[0,0,1]}"""
            }
            val seen = eyes(SoundBody.join(raw("""{"kind":"creature","parts":[{"k":"ball","c":[0,0.6,0],"s":[0.5,0.5,0.4]},
                {"k":"ball","c":[0,1.5,0],"s":[$head,$head,$head]}],"details":[$front]}""")))
            if (seen != count) bad += "front $n: $count eyes became $seen"
            val flank = head * f(0.7f, 0.9f) * if (random.nextBoolean()) 1f else -1f
            val x = f(1.0f, 1.6f)
            val side = eyes(SoundBody.join(raw("""{"kind":"creature","parts":[{"k":"ball","c":[0,0.8,0],"s":[0.9,0.4,0.35]},
                {"k":"ball","c":[$x,1.3,0],"s":[$head,$head,$head]}],
                "details":[{"k":"eye","c":[${x + head * 0.4f},1.35,$flank],"r":$r,"d":[0.7,0,${if (flank > 0) 0.7f else -0.7f}]}]}""")))
            if (side != 2) bad += "side $n: flank eye left $side"

            val depth = head * f(0.58f, 0.64f) * if (random.nextBoolean()) 1f else -1f
            val along = sqrt(head * head - depth * depth)
            val oversized = raw("""{"kind":"creature","parts":[{"k":"ball","c":[0,1,0],"s":[$head,$head,$head]}],
                "details":[{"k":"eye","c":[$along,1,$depth],"r":${4f * head * f(0.25f, 0.3f)},
                "d":[0.7,0,${if (depth > 0) 0.7f else -0.7f}]}]}""")
            val settled = SoundBody.settle(oversized)
            val joined = SoundBody.join(Anatomy.standAll(settled))
            if (eyes(joined) != 2) bad += "side $n: oversized flank eye left ${eyes(joined)}"
        }
        assertTrue("seed $seed\n" + bad.take(10).joinToString("\n"), bad.isEmpty())
    }

    /** Made-up snails that lost a stalk (one eye on a stalk, one left in the air) get both; no wire neck stays. */
    @Test fun aLostEyeStalkReturnsAndNoNeckIsAWire() {
        val seed = TestSeed.value and 0xffffff
        val random = Random(seed)
        val bad = ArrayList<String>()
        repeat(SEEDS) { n ->
            fun f(a: Float, b: Float) = a + random.nextFloat() * (b - a)
            val long = f(0.8f, 1.4f)
            val thin = f(0.02f, 0.03f)
            val top = 0.3f + f(0.4f, 0.7f)
            val x = long * f(0.5f, 0.7f)
            val r = thin * f(1.3f, 1.9f)
            val snail = """{"kind":"creature","parts":[{"k":"ball","c":[0,0.3,0],"s":[$long,0.3,0.3]},
                {"k":"limb","p":[[$x,0.45,0.1,$thin],[$x,$top,0.15,$thin]]},{"k":"ball","c":[$x,$top,0.15],"s":[$r,$r,$r]}],
                "details":[{"k":"eye","c":[$x,$top,0.19],"r":$r,"d":[0,0,1]},{"k":"eye","c":[$x,${top + 0.4f},-0.4],"r":$r,"d":[0,0,1]}]}"""
            val made = SoundBody.settle(raw(snail))
            val stalks = made.parts.filterIsInstance<Limb>()
            if (stalks.size != 1 || !stalks[0].mirror || eyes(made) != 2) bad += "snail $n: ${stalks.size} stalks, ${eyes(made)} eyes"
            val wire = f(0.002f, 0.008f)
            val necked = SoundBody.settle(raw("""{"kind":"creature","parts":[{"k":"ball","c":[0,0.6,0],"s":[0.8,0.5,0.4]},
                {"k":"limb","p":[[0,0.6,0,$wire],[0,2,0,$wire]]},{"k":"ball","c":[0,2,0],"s":[0.4,0.4,0.4]}],"details":[]}"""))
            val neck = necked.parts.filterIsInstance<Limb>().single().nodes[3]
            if (neck < 0.03f) bad += "neck $n: $neck"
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
        return out
    }

    private companion object {
        const val SEEDS = 200
        const val LOOSE = 0.06f
        const val HOVER = 0.12f
    }
}
