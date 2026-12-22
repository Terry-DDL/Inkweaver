package dev.inkweaver.app.form

import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InflaterTest {
    private fun check(label: String, d: InflatedDrawing, budget: Int = FormLimits().inflatedTriangles) {
        val body = d.body!!
        val marks = d.marks?.triangleCount ?: 0
        checkMesh("$label body", body, budget - marks)
        checkClosed("$label body", body)
        d.marks?.let { checkMesh("$label marks", it, budget - body.triangleCount) }
        assertEquals("$label front and back match", body.bounds.maxZ, -body.bounds.minZ, 1e-6f)
        // The front sheet never folds over.
        val p = body.positions
        for (t in body.indices.indices step 3) {
            val (a, b, c) = List(3) { body.indices[t + it] * 3 }
            val area = (p[b] - p[a]) * (p[c + 1] - p[a + 1]) - (p[b + 1] - p[a + 1]) * (p[c] - p[a])
            val z = p[a + 2] + p[b + 2] + p[c + 2]
            assertTrue("$label folds at $t", if (z > 0) area > 0 else area < 0)
        }
    }

    private fun circle(n: Int, r: Float) = FloatArray(n * 2) {
        val a = 2 * Math.PI * (it / 2) / (n - 1)
        400 + r * (if (it % 2 == 0) cos(a) else sin(a)).toFloat()
    }

    @Test
    fun everyDrawingBecomesARoundedSolid() {
        for (name in FIXTURES) {
            val d = Inflater.build(strokes(name))!!
            check(name, d)
            val b = d.body!!.bounds
            assertTrue("$name width ${b.maxX - b.minX}", b.maxX - b.minX in 2f..4.7f)
            assertTrue("$name height ${b.maxY}", b.maxY in 1f..3.9f)
            assertTrue("$name foot ${b.minY}", b.minY in -0.2f..0.1f)
            assertTrue("$name depth ${b.maxZ}", b.maxZ in 0.15f..1.6f)
        }
    }

    @Test
    fun aCircleBecomesAnEvenDome() {
        val d = Inflater.build(listOf(circle(60, 100f)))!!
        check("circle", d)
        val b = d.body!!.bounds
        assertEquals(3.7f, b.maxX - b.minX, 0.12f)
        // The film equation gives depth 1.25 r for a disc.
        assertEquals(1.25f * 1.85f, b.maxZ, 0.1f)
    }

    @Test
    fun innerMarksRestOnTheFront() {
        val dot = floatArrayOf(400f, 400f)
        val d = Inflater.build(listOf(circle(60, 100f), dot))!!
        val marks = d.marks!!
        val top = d.body!!.bounds.maxZ
        assertTrue(marks.bounds.maxZ > top)
        assertTrue(marks.bounds.maxZ < top + 0.06f)
    }

    @Test
    fun marksFollowSparseOutlines() {
        // A tower drawn with only its corners. Its outline must not bow out past the walls.
        val tower = floatArrayOf(300f, 400f, 300f, 100f, 380f, 100f, 380f, 400f, 300f, 401f)
        val small = floatArrayOf(330f, 200f, 350f, 200f, 350f, 220f, 330f, 220f, 330f, 201f)
        val d = Inflater.build(listOf(tower, small))!!
        check("tower", d)
        val body = d.body!!.bounds
        val marks = d.marks!!.bounds
        assertTrue(marks.maxX < body.maxX + 0.03f && marks.minX > body.minX - 0.03f)
    }

    @Test
    fun awkwardInputIsSafe() {
        assertNull(Inflater.build(emptyList()))
        assertNull(Inflater.build(listOf(FloatArray(0), floatArrayOf(5f))))
        assertNull(Inflater.build(listOf(floatArrayOf(Float.NaN, 1f, 2f, Float.POSITIVE_INFINITY))))
        check("dot", Inflater.build(listOf(floatArrayOf(10f, 10f)))!!)
        check("repeated dot", Inflater.build(listOf(FloatArray(40) { 7f }))!!)
        check("huge", Inflater.build(listOf(floatArrayOf(-1e38f, 0f, 1e38f, 3f)))!!)
        val star = FloatArray(12) { val a = it / 2 * Math.PI * 0.8; (300 + 200 * if (it % 2 == 0) cos(a) else sin(a)).toFloat() }
        check("star", Inflater.build(listOf(star))!!)
        check("figure eight", Inflater.build(listOf(floatArrayOf(0f, 0f, 200f, 200f, 200f, 0f, 0f, 200f, 2f, 2f)))!!)
        val random = java.util.Random(3)
        repeat(20) { n ->
            val mess = List(1 + n * 12) { FloatArray(2 + random.nextInt(60) * 2) { random.nextFloat() * 460 } }
            check("mess $n", Inflater.build(mess)!!)
        }
        check("long", Inflater.build(listOf(FloatArray(400_000) { random.nextFloat() * 460 }))!!)
    }

    @Test
    fun aSmallBudgetLowersTheResolution() {
        val d = Inflater.build(strokes("beast"), FormLimits(inflatedTriangles = 1500))!!
        assertNotNull(d.marks)
        check("small", d, 1500)
    }
}
