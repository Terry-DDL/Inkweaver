package dev.inkweaver.app.form

import java.io.File
import java.util.Random
import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Drawings in the way a hurried person makes them: outlines in several strokes, with uneven gaps and overshoots. */
class OutlinesTest {
    /** [solid] and [empty] are places on the sheet that must be inside a filled shape, or bare. */
    private class Case(val name: String, val strokes: List<FloatArray>, val solid: List<FloatArray>, val empty: List<FloatArray>)

    private val cases = (JsonReader(resource("outlines.json")).read() as Map<*, *>).map { (name, value) ->
        val v = value as Map<*, *>
        fun points(list: Any?) = (list as List<*>).map { p -> (p as List<*>).map { (it as Double).toFloat() }.toFloatArray() }
        Case(
            name as String, (v["strokes"] as List<*>).map { s -> points(s).flatMap { it.toList() }.toFloatArray() },
            points(v["solid"]), points(v["empty"]),
        )
    }

    /** Depth of the body at a place on the sheet, or 0 where there is none. */
    private fun depth(d: InflatedDrawing, sheet: FloatArray): Float {
        val x = d.transform.x(sheet[0]); val y = d.transform.y(sheet[1])
        val p = d.body!!.positions; val n = d.body.indices
        var best = 0f
        for (t in n.indices step 3) {
            val a = n[t] * 3; val b = n[t + 1] * 3; val c = n[t + 2] * 3
            fun side(i: Int, j: Int) = (p[j] - p[i]) * (y - p[i + 1]) - (p[j + 1] - p[i + 1]) * (x - p[i])
            val ab = side(a, b); val bc = side(b, c); val ca = side(c, a)
            if (ab < 0 || bc < 0 || ca < 0 || ab + bc + ca <= 0) continue
            best = maxOf(best, (p[a + 2] * bc + p[b + 2] * ca + p[c + 2] * ab) / (ab + bc + ca))
        }
        return best
    }

    private fun check(label: String, case: Case, d: InflatedDrawing) {
        checkMesh(label, d.body!!, FormLimits().inflatedTriangles - (d.marks?.triangleCount ?: 0))
        checkClosed(label, d.body)
        for (p in case.solid) assertTrue("$label is hollow at ${p.toList()}", depth(d, p) > 0f)
        for (p in case.empty) assertEquals("$label is filled at ${p.toList()}", 0f, depth(d, p), 0f)
    }

    @Test
    fun previews() {
        // Set OUTLINE_PREVIEW to keep the result of another version beside this one.
        val dir = File("build/outline-preview/" + (System.getenv("OUTLINE_PREVIEW") ?: "after"))
        for (c in cases + FIXTURES.map { Case("existing $it", strokes(it), emptyList(), emptyList()) }) {
            val d = Inflater.build(c.strokes)!!
            writeObj(File(dir, c.name.replace(' ', '-') + ".obj"), listOfNotNull(d.body?.let { "body" to it }, d.marks?.let { "marks" to it }))
        }
    }

    @Test
    fun closedLookingShapesFillAndOpenOnesStayOpen() {
        val wrong = cases.mapNotNull { c -> try { check(c.name, c, Inflater.build(c.strokes)!!); null } catch (e: AssertionError) { e.message } }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** Which cells of a fixed 4 cm raster the body covers, seen from the front. */
    private fun coverage(d: InflatedDrawing): BooleanArray {
        val out = BooleanArray(130 * 110)
        val p = d.body!!.positions; val n = d.body.indices
        for (t in n.indices step 3) {
            val q = FloatArray(6) { p[n[t + it / 2] * 3 + it % 2] }
            fun side(i: Int, j: Int, x: Float, y: Float) = (q[j] - q[i]) * (y - q[i + 1]) - (q[j + 1] - q[i + 1]) * (x - q[i])
            if (side(0, 2, q[4], q[5]) <= 0) continue
            for (r in cells(minOf(q[1], q[3], q[5]) + 0.4f, maxOf(q[1], q[3], q[5]) + 0.4f, 110)) {
                for (c in cells(minOf(q[0], q[2], q[4]) + 2.6f, maxOf(q[0], q[2], q[4]) + 2.6f, 130)) {
                    val x = c * 0.04f - 2.6f; val y = r * 0.04f - 0.4f
                    if (side(0, 2, x, y) >= 0 && side(2, 4, x, y) >= 0 && side(4, 0, x, y) >= 0) out[c + 130 * r] = true
                }
            }
        }
        return out
    }

    private fun cells(a: Float, b: Float, n: Int) = maxOf(0, ceil(a / 0.04f).toInt())..minOf(n - 1, floor(b / 0.04f).toInt())

    private fun reversed(s: FloatArray) = FloatArray(s.size) { s[s.size - 2 - it / 2 * 2 + it % 2] }

    /** The same line with a point at least every [spacing], and all corners kept. */
    private fun denser(s: FloatArray, spacing: Float): FloatArray {
        val out = ArrayList<Float>()
        for (i in 0 until s.size / 2 - 1) {
            val dx = s[i * 2 + 2] - s[i * 2]; val dy = s[i * 2 + 3] - s[i * 2 + 1]
            val n = ceil(hypot(dx, dy) / spacing).toInt().coerceAtLeast(1)
            for (k in 0 until n) { out.add(s[i * 2] + dx * k / n); out.add(s[i * 2 + 1] + dy * k / n) }
        }
        out.add(s[s.size - 2]); out.add(s[s.size - 1])
        return out.toFloatArray()
    }

    @Test
    fun orderDirectionSizePlaceAndPointCountDoNotMatter() {
        val wrong = ArrayList<String>()
        for (c in cases) {
            val base = coverage(Inflater.build(c.strokes)!!)
            val variants = mapOf(
                "order" to c.strokes.reversed(),
                "direction" to c.strokes.map { reversed(it) },
                "both" to c.strokes.reversed().map { reversed(it) },
                "one turned" to c.strokes.mapIndexed { i, s -> if (i % 2 == 0) reversed(s) else s },
                "small" to c.strokes.map { s -> FloatArray(s.size) { s[it] * 0.4f } },
                "large and moved" to c.strokes.map { s -> FloatArray(s.size) { s[it] * 3.7f + 900 } },
                "dense" to c.strokes.map { denser(it, 2.5f) },
                "half dense" to c.strokes.mapIndexed { i, s -> if (i % 2 == 0) denser(s, 4f) else s },
            )
            for ((label, strokes) in variants) {
                val other = coverage(Inflater.build(strokes)!!)
                val changed = base.indices.count { base[it] != other[it] }
                val covered = base.count { it }
                // Wires are only a few cells wide, so their rims weigh more.
                if (changed > covered * 0.03f + 12) wrong.add("${c.name} $label: $changed of $covered cells")
            }
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** A circle of radius [r] in [n] strokes with the same gap, a share of the width, at every join. */
    private fun circle(n: Int, gap: Double, r: Double, points: Int): List<FloatArray> {
        val open = 2 * asin(gap)
        return List(n) { i ->
            FloatArray(points * 2) {
                val a = 2 * PI * i / n + open / 2 + (2 * PI / n - open) * (it / 2) / (points - 1)
                (r * if (it % 2 == 0) cos(a) else sin(a)).toFloat()
            }
        }
    }

    private fun find(lines: List<FloatArray>) = Outlines.find(lines, BooleanArray(lines.size), CancelCheck.NEVER)

    @Test
    fun theGapLimitFollowsTheSizeOfTheShape() {
        for (r in listOf(0.05, 0.4, 2.0)) for (points in listOf(8, 40)) for (n in 2..6) {
            val label = "$n strokes, radius $r, $points points"
            assertEquals("$label, small gaps", 1, find(circle(n, 0.04, r, points)).size)
            assertEquals("$label, open", 0, find(circle(n, 0.25, r, points)).size)
        }
        // One larger gap is fine when the others are small. An opening that a person would see is not.
        val ring = circle(2, 0.01, 1.0, 40)
        fun cut(points: Int) = listOf(ring[0].copyOf(ring[0].size - points * 2), ring[1])
        assertEquals(1, find(cut(3)).size)
        assertEquals(0, find(cut(8)).size)
        assertEquals("seven strokes are not one outline", 0, find(circle(7, 0.04, 1.0, 12)).size)
    }

    @Test
    fun strokesElsewhereHaveNoInfluence() {
        for (c in cases) {
            val lines = c.strokes.map { s -> FloatArray(s.size) { s[it] * 0.01f } }
            val before = find(lines)
            val after = find(lines + listOf(floatArrayOf(9f, 0f, 15f, 0.6f, 14f, 7f), floatArrayOf(7f, 3f)))
            assertEquals(c.name, before.size, after.size)
            for (i in before.indices) assertTrue(c.name, before[i].ring.contentEquals(after[i].ring))
        }
    }

    @Test
    fun aBudgetDoesNotChangeWhatIsFilled() {
        for (c in cases.filter { it.name in listOf("dog", "house", "cup", "near shapes", "open u") }) {
            for (limits in listOf(FormLimits(inflatedTriangles = 5000), FormLimits(inflateStep = 0.025f, inflatedTriangles = 60_000))) {
                val d = Inflater.build(c.strokes, limits)!!
                for (p in c.solid) assertTrue("${c.name} is hollow", depth(d, p) > 0f)
                for (p in c.empty) assertEquals("${c.name} is filled", 0f, depth(d, p), 0f)
            }
        }
    }

    @Test
    fun marksRestOnFilledOutlines() {
        val face = cases.single { it.name == "face" }
        val d = Inflater.build(face.strokes)!!
        val marks = d.marks!!.bounds
        assertTrue("eyes and mouth lie on the face", marks.maxZ > d.body!!.bounds.maxZ * 0.8f)
        assertTrue(marks.maxZ < d.body.bounds.maxZ + 0.06f)
    }

    @Test
    fun theLargestInputIsPromptAndCanBeCancelled() {
        val random = Random(5)
        fun scribble(size: Float) = List(200) {
            var x = random.nextFloat() * 460; var y = random.nextFloat() * 460
            FloatArray(40) { if (it % 2 == 0) { x += (random.nextFloat() - 0.5f) * size; x } else { y += (random.nextFloat() - 0.5f) * size; y } }
        }
        // Many near ends, many crossings, and shapes that all close.
        val chaos = List(200) { FloatArray(40) { random.nextFloat() * 460 } }
        val inputs = listOf(scribble(12f), scribble(60f), scribble(250f), chaos, List(33) { circle(6, 0.05, 20.0 + it, 20) }.flatten())
        for ((i, strokes) in inputs.withIndex()) {
            var checks = 0
            val times = List(3) {
                val t = System.nanoTime()
                val d = Inflater.build(strokes, cancel = { checks++; false })!!
                checkClosed("scribble $i", d.body!!)
                (System.nanoTime() - t) / 1e6
            }
            println("scribble $i: %.0f ms".format(times.min()))
            assertTrue("scribble $i took ${times.min()} ms", times.min() < 1500)
            for (stop in listOf(1, 100, 300)) {
                assertTrue(checks / 3 > stop)
                var seen = 0
                assertThrows(CancellationException::class.java) { Inflater.build(strokes, cancel = { ++seen >= stop }) }
                assertEquals(stop, seen)
            }
        }
    }
}
