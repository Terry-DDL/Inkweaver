package dev.inkweaver.app.interaction

import dev.inkweaver.app.content.FreeInkSpatialMapping
import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.content.PaperPoint
import dev.inkweaver.app.content.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Expected values are worked by hand from the eye (0, 1.64, 0), the artwork plane z = -2.25,
 * 1.95 world metres per paper metre and the depth bounds [-2.80, -1.65].
 */
class InkDepthGrabTest {
    private val tol = 1e-5f

    /** 21 samples, 0.04 paper metres apart at eye height, on the artwork plane. Radius is 0.24. */
    private val straight = List(21) { i -> Vec3((i - 10) * 0.078f, 1.64f, -2.25f) }

    /** Where the ray from [eyeX] at eye height through [p] meets z = -2.25, in plain doubles. */
    private fun seenFrom(eyeX: Double, p: Vec3): Pair<Double, Double> {
        val t = -2.25 / p.z.toDouble()
        return (eyeX + (p.x - eyeX) * t) to (1.64 + (p.y - 1.64) * t)
    }

    private fun assertVec(x: Float, y: Float, z: Float, actual: Vec3) {
        assertEquals(x, actual.x, tol)
        assertEquals(y, actual.y, tol)
        assertEquals(z, actual.z, tol)
    }

    @Test
    fun dotSlidesAlongItsEyeRay() {
        // Lift 0.45 moves z from -2.25 to -1.80, a scale of 0.8 about the eye.
        val dot = InkDepthGrab(listOf(Vec3(0.9f, 1.19f, -2.25f)), 0)
        assertVec(0.72f, 1.28f, -1.80f, dot.positions(0.45f).single())
        // Lift -0.45 moves z to -2.70, a scale of 1.2.
        assertVec(1.08f, 1.10f, -2.70f, dot.positions(-0.45f).single())
    }

    @Test
    fun raisedCosineFalloffIsLocalAndSymmetric() {
        val out = InkDepthGrab(straight, 10).positions(0.4f)
        // Weights at 0, 0.08, 0.12, 0.16 paper metres are 1, 0.75, 0.5, 0.25.
        for (side in listOf(-1, 1)) {
            assertEquals(-1.85f, out[10].z, tol)
            assertEquals(-1.95f, out[10 + 2 * side].z, tol)
            assertEquals(-2.05f, out[10 + 3 * side].z, tol)
            assertEquals(-2.15f, out[10 + 4 * side].z, tol)
        }
        for (i in (0..4) + (16..20)) assertEquals(straight[i], out[i])
    }

    @Test
    fun endpointAnchorOnlyAffectsItsOwnEnd() {
        val out = InkDepthGrab(straight, 0).positions(0.4f)
        assertEquals(-1.85f, out[0].z, tol)
        assertEquals(-2.05f, out[3].z, tol)
        for (i in 6..20) assertEquals(straight[i], out[i])
    }

    @Test
    fun frontViewIsInvariantWhileObliqueViewShowsParallax() {
        val baseline = mappedCurve()
        val grab = InkDepthGrab(baseline, 12)
        for (lift in listOf(grab.minLift, -0.1f, 0.2f, grab.maxLift)) {
            grab.positions(lift).forEachIndexed { i, p ->
                val before = seenFrom(0.0, baseline[i])
                val after = seenFrom(0.0, p)
                assertEquals(before.first, after.first, 1e-5)
                assertEquals(before.second, after.second, 1e-5)
            }
        }
        // Observer 0.6 m right: the centre at z = -1.80 lands at 0.6 - 0.6 * 1.25 = -0.15.
        val lifted = InkDepthGrab(straight, 10).positions(0.45f)[10]
        assertEquals(0.0, seenFrom(0.6, straight[10]).first, 1e-5)
        assertEquals(-0.15, seenFrom(0.6, lifted).first, 1e-5)
    }

    @Test
    fun saturationClampsAndReversalRespondsImmediately() {
        val grab = InkDepthGrab(straight, 10)
        assertEquals(0.60f, grab.maxLift, tol)
        assertEquals(-0.55f, grab.minLift, tol)

        var lift = grab.advance(0f, 5f)
        lift = grab.advance(lift, 5f)
        assertEquals(-1.65f, grab.positions(lift)[10].z, tol)
        lift = grab.advance(lift, -0.1f)
        assertEquals(-1.75f, grab.positions(lift)[10].z, tol)

        lift = grab.advance(lift, -9f)
        assertEquals(-2.80f, grab.positions(lift)[10].z, tol)
        lift = grab.advance(lift, 0.1f)
        assertEquals(-2.70f, grab.positions(lift)[10].z, tol)
    }

    @Test
    fun firstNeighborAtTheBoundStopsTheWholeRegion() {
        // Front length is far below 0.08 paper metres, so the mark moves rigidly.
        val shortMark = listOf(Vec3(0f, 1.64f, -2.25f), Vec3(0.02f, 1.64f, -2.15f))
        val grab = InkDepthGrab(shortMark, 0)
        assertEquals(0.50f, grab.maxLift, tol)
        val out = grab.positions(9f)
        assertEquals(-1.75f, out[0].z, tol)
        assertEquals(-1.65f, out[1].z, tol)
    }

    @Test
    fun everySampleStaysInsideTheSceneBounds() {
        val baseline = mappedCurve()
        for (anchor in baseline.indices) {
            val grab = InkDepthGrab(baseline, anchor)
            assertTrue(grab.minLift <= 0f && grab.maxLift >= 0f)
            for (p in grab.positions(grab.minLift) + grab.positions(grab.maxLift)) {
                assertTrue(p.z in -2.80f..-1.65f)
            }
        }
        val atFrontBound = InkDepthGrab(listOf(Vec3(0f, 1.64f, -1.65f)), 0)
        assertEquals(0f, atFrontBound.maxLift, 0f)
        assertEquals(0f, atFrontBound.advance(0f, 0.1f), 0f)
    }

    @Test
    fun outAndBackIsExactAndSmallStepsMatchOneLargeStep() {
        val baseline = mappedCurve()
        val grab = InkDepthGrab(baseline, 12)
        val out = grab.advance(0f, 0.25f)
        assertEquals(baseline, grab.positions(grab.advance(out, -0.25f)))

        var lift = 0f
        repeat(100) { lift = grab.advance(lift, 0.002f) }
        val oneStep = grab.positions(0.2f)
        grab.positions(lift).forEachIndexed { i, p -> assertVec(oneStep[i].x, oneStep[i].y, oneStep[i].z, p) }
        repeat(100) { lift = grab.advance(lift, -0.002f) }
        grab.positions(lift).forEachIndexed { i, p ->
            assertVec(baseline[i].x, baseline[i].y, baseline[i].z, p)
        }
    }

    @Test
    fun offsetsMatchPositionsAndComposeAcrossGrabs() {
        val first = InkDepthGrab(straight, 10)
        val lifted = first.positions(0.2f)
        first.depthOffsets(0.2f).forEachIndexed { i, dz ->
            assertEquals(straight[i].z + dz, lifted[i].z, tol)
        }
        // The front footprint, and so the falloff, is unchanged by an earlier depth edit.
        val second = InkDepthGrab(lifted, 10).depthOffsets(0.2f)
        first.depthOffsets(0.2f).forEachIndexed { i, dz -> assertEquals(dz, second[i], tol) }
        // Offsets are clamped the same way as positions.
        assertEquals(0.60f, first.depthOffsets(5f)[10], tol)
    }

    @Test
    fun duplicateSamplesMoveTogetherWithoutNonfiniteOutput() {
        val doubled = straight.flatMap { listOf(it, it) }
        val out = InkDepthGrab(doubled, 20).positions(0.4f)
        for (i in out.indices step 2) assertEquals(out[i], out[i + 1])
        assertEquals(-1.85f, out[20].z, tol)

        val pile = List(3) { Vec3(0.9f, 1.64f, -2.25f) }
        for (p in InkDepthGrab(pile, 1).positions(0.45f)) assertVec(0.72f, 1.64f, -1.80f, p)
    }

    @Test
    fun selfCrossingStrokeOnlyMovesNearTheAnchorAlongTheStroke() {
        // Right 0.4, up 0.2, left 0.2, down 0.4 paper metres; the last leg crosses the first.
        val corners = listOf(-0.2f to 0f, 0.2f to 0f, 0.2f to 0.2f, 0f to 0.2f, 0f to -0.2f)
        val path = ArrayList<Vec3>()
        for ((a, b) in corners.zipWithNext()) {
            for (k in 0 until 10) {
                val x = a.first + (b.first - a.first) * k / 10f
                val y = a.second + (b.second - a.second) * k / 10f
                path.add(Vec3(x * 1.95f, 1.64f + y * 1.95f, -2.25f))
            }
        }
        // Samples 5 and 35 are both at the crossing, 0.8 paper metres apart along the stroke.
        assertEquals(path[5].x, path[35].x, tol)
        assertEquals(path[5].y, path[35].y, tol)
        val out = InkDepthGrab(path, 5).positions(0.3f)
        assertEquals(-1.95f, out[5].z, tol)
        assertEquals(path[35], out[35])
    }

    @Test
    fun baselineIsNeverMutatedOrAliased() {
        val source = straight.toMutableList()
        val grab = InkDepthGrab(source, 10)
        val expected = grab.positions(0.3f)
        assertEquals(straight, source)
        source.clear()
        assertEquals(expected, grab.positions(0.3f))
        assertSame(straight[10], grab.positions(0f)[10])
    }

    @Test
    fun invalidInputIsRejectedOrIgnored() {
        val ok = Vec3(0f, 1.64f, -2.25f)
        assertThrows(IllegalArgumentException::class.java) { InkDepthGrab(emptyList(), 0) }
        for (anchor in listOf(-1, 1)) {
            assertThrows(IllegalArgumentException::class.java) { InkDepthGrab(listOf(ok), anchor) }
        }
        val badPoints = listOf(
            ok.copy(x = Float.NaN),
            ok.copy(y = Float.POSITIVE_INFINITY),
            ok.copy(z = Float.NaN),
            ok.copy(z = -1.64f),
            ok.copy(z = -2.81f),
        )
        for (bad in badPoints) {
            assertThrows(IllegalArgumentException::class.java) { InkDepthGrab(listOf(ok, bad), 0) }
        }

        val grab = InkDepthGrab(straight, 10)
        for (step in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(0.2f, grab.advance(0.2f, step), 0f)
            assertThrows(IllegalArgumentException::class.java) { grab.positions(step) }
            assertThrows(IllegalArgumentException::class.java) { grab.depthOffsets(step) }
        }
    }

    /** A real renderer spine: 25 samples, curved, off centre, second of three layers. */
    private fun mappedCurve(): List<Vec3> = FreeInkSpatialMapping.mapStrokeTo3DSpine(
        stroke = InkStroke(
            id = 7L,
            points = List(25) { i -> PaperPoint(-0.45f + i * 0.0375f, 0.2f - 0.0007f * i * i) },
        ),
        strokeIndex = 1,
        totalStrokes = 3,
    )
}
