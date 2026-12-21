package dev.inkweaver.app.geometry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class StrokeGeometryTest {
    private val tol = 1e-9
    private val paperZ = 2.0

    /** Independent check: intersect the ray from [eye] through [p] with the paper plane z = 2. */
    private fun project(eye: DoubleArray, p: InkPoint): DoubleArray {
        val t = (paperZ - eye[2]) / (p.z - eye[2])
        return doubleArrayOf(eye[0] + (p.x - eye[0]) * t, eye[1] + (p.y - eye[1]) * t)
    }

    private val front = doubleArrayOf(0.0, 0.3, 0.0)
    private val second = doubleArrayOf(0.0, -0.3, 0.0)

    private fun hump(u: Double, center: Double): Double {
        val distance = minOf(1.0, abs(u - center) / 0.2)
        return 0.5 * (1.0 + cos(PI * distance))
    }

    /** Asymmetric whale-style back, 129 samples, same curve as tools/verify_whale.py. */
    private fun whale(): List<PaperPoint> = (0..128).map { i ->
        val u = i / 128.0
        PaperPoint(u - 0.5, 0.04 + 0.11 * sin(PI * u) * (1.3 - u))
    }

    private fun depthsFor(center: Double, pull: Double) =
        (0..128).map { pull * hump(it / 128.0, center) }

    private fun assertRejected(source: List<PaperPoint>, depths: List<Double>) {
        try {
            StrokeGeometry.shape(source, depths)
            fail("Expected IllegalArgumentException for $source / $depths")
        } catch (expected: IllegalArgumentException) {
            // ok
        }
    }

    private val two = listOf(PaperPoint(-0.1, 0.1), PaperPoint(0.1, 0.2))

    // ---- G1 -----------------------------------------------------------------

    @Test
    fun referencePoint_matchesContract() {
        val f = StrokeGeometry.shape(listOf(PaperPoint(0.2, 0.12), PaperPoint(0.2, 0.12)), listOf(0.4, 0.0))
        assertEquals(0.16, f.ink[0].x, tol)
        assertEquals(0.156, f.ink[0].y, tol)
        assertEquals(1.6, f.ink[0].z, tol)
        assertEquals(0.2, f.ridge[0].x, tol)
        assertEquals(0.27, f.ridge[0].y, tol)
        // Zero depth leaves the paper point untouched.
        assertEquals(InkPoint(0.2, 0.12, 2.0), f.ink[1])
        assertEquals(PaperPoint(0.2, 0.12), f.ridge[1])
    }

    @Test
    fun oneInkAndRidgePointPerSample_orderPreserved() {
        val f = StrokeGeometry.shape(whale(), depthsFor(0.5, 0.25))
        assertEquals(129, f.ink.size)
        assertEquals(129, f.ridge.size)
        for (i in 1 until f.ridge.size) assertTrue(f.ridge[i].x > f.ridge[i - 1].x)
    }

    @Test
    fun repeatedAndAsymmetricPoints() {
        val src = listOf(PaperPoint(0.3, 0.05), PaperPoint(0.3, 0.05), PaperPoint(-0.45, 0.6), PaperPoint(0.3, 0.05))
        val f = StrokeGeometry.shape(src, listOf(0.1, 0.3, 0.2, 0.1))
        assertEquals(4, f.ink.size)
        assertEquals(f.ink[0], f.ink[3])
        assertEquals(f.ridge[0], f.ridge[3])
        assertTrue(f.ridge[1].y > f.ridge[0].y)
    }

    @Test
    fun inputAndEarlierResultsSurviveLaterEdits() {
        val src = mutableListOf(PaperPoint(0.0, 0.1), PaperPoint(0.1, 0.1))
        val depths = mutableListOf(0.1, 0.2)
        val first = StrokeGeometry.shape(src, depths)
        val snapshotInk = first.ink.toList()
        val snapshotRidge = first.ridge.toList()
        src[0] = PaperPoint(9.0, 9.0); depths[1] = 0.4
        src.add(PaperPoint(0.0, 0.0)); depths.add(0.0)
        val second = StrokeGeometry.shape(src, depths)
        assertEquals(snapshotInk, first.ink)
        assertEquals(snapshotRidge, first.ridge)
        assertNotSame(first, second)
        assertEquals(3, second.ink.size)
        assertEquals(2, first.ink.size)
        try {
            @Suppress("UNCHECKED_CAST")
            (first.ink as MutableList<InkPoint>).clear()
            fail("Result list must be unmodifiable")
        } catch (expected: UnsupportedOperationException) {
        }
    }

    @Test
    fun negativeZeroDepthIsTreatedAsZero() {
        val f = StrokeGeometry.shape(two, listOf(-0.0, 0.0))
        assertEquals(InkPoint(-0.1, 0.1, 2.0), f.ink[0])
        assertEquals(PaperPoint(-0.1, 0.1), f.ridge[0])
    }

    // ---- G2 -----------------------------------------------------------------

    @Test
    fun rejectsTooFewSamples() {
        assertRejected(emptyList(), emptyList())
        assertRejected(listOf(PaperPoint(0.0, 0.1)), listOf(0.1))
    }

    @Test
    fun rejectsMismatchedCounts() {
        assertRejected(two, listOf(0.1))
        assertRejected(two, listOf(0.1, 0.1, 0.1))
    }

    @Test
    fun rejectsNonfiniteValues() {
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            assertRejected(listOf(PaperPoint(bad, 0.1), PaperPoint(0.1, 0.2)), listOf(0.1, 0.1))
            assertRejected(listOf(PaperPoint(0.0, bad), PaperPoint(0.1, 0.2)), listOf(0.1, 0.1))
            assertRejected(two, listOf(0.1, bad))
        }
    }

    @Test
    fun rejectsDepthOutsideRange_acceptsEndpoints() {
        assertRejected(two, listOf(-1e-12, 0.1))
        assertRejected(two, listOf(0.1, 0.4 + 1e-12))
        assertRejected(two, listOf(2.0, 0.0))
        val f = StrokeGeometry.shape(two, listOf(0.0, 0.4))
        assertEquals(2.0, f.ink[0].z, tol)
        assertEquals(1.6, f.ink[1].z, tol)
    }

    @Test
    fun leftRightReverseZeroAndNonGridPeak() {
        val src = whale()
        for (center in listOf(0.25, 0.5, 0.75, 0.3173)) {   // left, middle, right, non-grid
            val d = depthsFor(center, 0.4)
            val fwd = StrokeGeometry.shape(src, d)
            val rev = StrokeGeometry.shape(src.reversed(), d.reversed())
            assertEquals(fwd.ink.reversed(), rev.ink)
            assertEquals(fwd.ridge.reversed(), rev.ridge)
            var peak = 0
            for (i in d.indices) if (d[i] > d[peak]) peak = i
            for (i in fwd.ridge.indices) assertTrue((fwd.ridge[i].y - src[i].y) <= (fwd.ridge[peak].y - src[peak].y) + tol)
        }
        val zero = StrokeGeometry.shape(src, List(129) { 0.0 })
        for (i in src.indices) {
            assertEquals(InkPoint(src[i].x, src[i].y, 2.0), zero.ink[i])
            assertEquals(src[i], zero.ridge[i])
        }
    }

    // ---- G3 -----------------------------------------------------------------

    @Test
    fun independentProjections_frontFixed_ridgeClosedForm() {
        val src = whale()
        for (center in listOf(0.25, 0.5, 0.75, 0.3173)) {
            for (pull in listOf(0.0, 0.1, 0.25, 0.4)) {
                val d = depthsFor(center, pull)
                val f = StrokeGeometry.shape(src, d)
                for (i in src.indices) {
                    val front = project(front, f.ink[i])
                    assertEquals(src[i].x, front[0], tol)           // fixed front outline
                    assertEquals(src[i].y, front[1], tol)
                    val ridge = project(second, f.ink[i])           // second projection centre
                    assertEquals(f.ridge[i].x, ridge[0], tol)
                    assertEquals(f.ridge[i].y, ridge[1], tol)
                    assertEquals(src[i].y + 0.6 * d[i] / (2.0 - d[i]), ridge[1], tol)
                }
            }
        }
    }

    @Test
    fun sideViewChanges_andRestoresAfterReleaseAndReset() {
        val src = whale()
        val side = doubleArrayOf(0.3, 0.3, 0.0)
        val pulled = StrokeGeometry.shape(src, depthsFor(0.5, 0.4))
        val released = StrokeGeometry.shape(src, depthsFor(0.5, 0.0))
        val reset = StrokeGeometry.shape(src, List(129) { 0.0 })
        // Reference example: observer 30 cm to the side sees x shift of 7.5 cm at full pull.
        val one = StrokeGeometry.shape(listOf(PaperPoint(0.2, 0.12), PaperPoint(0.0, 0.0)), listOf(0.4, 0.0))
        val p = project(side, one.ink[0])
        assertEquals(0.125, p[0], tol)
        assertEquals(0.12, p[1], tol)
        var changed = 0
        for (i in src.indices) {
            val a = project(side, pulled.ink[i])
            val b = project(side, released.ink[i])
            if (abs(a[0] - b[0]) > 1e-6) changed++
            // Restoration: released side view equals the flat paper view exactly.
            assertEquals(src[i].x, b[0], tol)
            assertEquals(src[i].y, b[1], tol)
        }
        assertTrue("side view must change where the stroke is pulled", changed > 10)
        assertEquals(released, reset)
        // Determinism: repeating the same inputs gives an identical result.
        assertEquals(pulled, StrokeGeometry.shape(src, depthsFor(0.5, 0.4)))
    }

    @Test
    fun screenCoordinatesNeverEnterTheModule() {
        // The only inputs are paper points in metres and depths in metres; no eye, head,
        // pixel or viewport parameter exists, so head motion cannot alter the result.
        val m = StrokeGeometry::class.java.declaredMethods.single { it.name == "shape" }
        assertEquals(listOf(List::class.java, List::class.java), m.parameterTypes.toList())
        val f = StrokeGeometry.shape(whale(), depthsFor(0.5, 0.4))
        val movedHeadProjection = project(doubleArrayOf(0.3, 0.3, 0.0), f.ink[64])
        val fixedProjection = project(front, f.ink[64])
        assertTrue(abs(movedHeadProjection[0] - fixedProjection[0]) > 1e-3) // observer changes
        assertEquals(f, StrokeGeometry.shape(whale(), depthsFor(0.5, 0.4)))   // module does not
    }
}
