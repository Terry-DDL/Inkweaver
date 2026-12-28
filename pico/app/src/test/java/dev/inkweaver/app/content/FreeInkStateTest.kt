package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.FormEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FreeInkStateTest {
    @get:org.junit.Rule val seedSaid = TestSeed


    @Test
    fun coldStartIsBlankWithNoTemplateOrDebugState() {
        val state = FreeInkState()
        assertTrue(state.strokes.isEmpty())
        assertNull(state.activeStroke)
        assertFalse(state.isInteracting)

        // Safe no-ops on blank canvas
        assertNull(state.washLast())
        assertNull(state.endStroke())
        assertTrue(StrokeToFormAdapter.toFormStrokes(state.strokes).isEmpty())
    }

    @Test
    fun multiStrokeDrawingPreservesOrderSubdividesGapsAndHandlesDotsAndBounds() {
        val state = FreeInkState()

        // Non-finite start point is ignored safely.
        assertFalse(state.beginStroke(PaperPoint(Float.NaN, 0f)))
        assertFalse(state.isInteracting)

        // Stroke 1: long straight line spanning beyond paper bounds -> clamped & linearly subdivided.
        assertTrue(state.beginStroke(PaperPoint(-0.80f, -0.05f)))
        state.appendStrokePoint(PaperPoint(0.80f, -0.05f))
        val stroke1 = state.endStroke()
        assertNotNull(stroke1)
        assertTrue(stroke1!!.points.size > 10)
        assertEquals(FreeInkState.PAPER_MIN_X, stroke1.points.first().x, 1e-6f)
        assertEquals(FreeInkState.PAPER_MAX_X, stroke1.points.last().x, 1e-6f)
        assertTrue(stroke1.points.all { it.y == -0.05f })
        assertTrue(stroke1.points.all {
            it.x in FreeInkState.PAPER_MIN_X..FreeInkState.PAPER_MAX_X &&
                it.y in FreeInkState.PAPER_MIN_Y..FreeInkState.PAPER_MAX_Y
        })

        // Stroke 2: single-point dot commits cleanly.
        assertTrue(state.beginStroke(PaperPoint(0.10f, 0.14f)))
        val dot = state.endStroke(cancelled = false)
        assertNotNull(dot)
        assertEquals(1, dot!!.points.size)
        assertEquals(0.10f, dot.points[0].x, 1e-6f)
        assertEquals(0.14f, dot.points[0].y, 1e-6f)

        // Cancelled single-point tap is discarded cleanly without trapping input.
        assertTrue(state.beginStroke(PaperPoint(-0.20f, 0.12f)))
        assertNull(state.endStroke(cancelled = true))
        assertFalse(state.isInteracting)
        assertEquals(2, state.strokes.size)
        assertEquals(stroke1.id, state.strokes[0].id)
        assertEquals(dot.id, state.strokes[1].id)
    }

    @Test
    fun washingTakesTheLastStrokeOffAsOftenAsThereAreStrokes() {
        val state = FreeInkState()
        val random = kotlin.random.Random(TestSeed.value)
        val drawn = List(1 + random.nextInt(80)) {
            state.beginStroke(PaperPoint(random.nextFloat() - 0.5f, random.nextFloat() * 0.5f - 0.25f))
            state.appendStrokePoint(PaperPoint(random.nextFloat() - 0.5f, random.nextFloat() * 0.5f - 0.25f))
            state.endStroke()!!
        }
        val captured = state.captureEntrySnapshot()
        for (left in drawn.indices.reversed()) {
            val revision = state.revision
            assertEquals(drawn[left], state.washLast())
            assertEquals(drawn.take(left), state.strokes)
            assertTrue(state.revision > revision)
        }
        assertNull(state.washLast())
        // The entry snapshot captured earlier remains as it was.
        assertEquals(drawn, captured.strokes)
    }

    @Test
    fun spatialMappingPreservesFrontSilhouetteShowsObliqueParallaxAndNeverTurnsUpIntoDepth() {
        // Multi-stroke subjects: airplane, letter, abstract + dot.
        val airplane = listOf(
            InkStroke(1, listOf(PaperPoint(-0.30f, 0.00f), PaperPoint(0.30f, 0.02f))), // fuselage
            InkStroke(2, listOf(PaperPoint(-0.04f, 0.01f), PaperPoint(-0.14f, 0.16f), PaperPoint(0.08f, 0.02f))), // upper wing
            InkStroke(3, listOf(PaperPoint(-0.02f, 0.00f), PaperPoint(-0.12f, -0.14f), PaperPoint(0.10f, 0.00f))), // lower wing
            InkStroke(4, listOf(PaperPoint(-0.28f, 0.00f), PaperPoint(-0.33f, 0.11f))), // tail
        )
        val letterA = listOf(
            InkStroke(1, listOf(PaperPoint(-0.12f, -0.18f), PaperPoint(0.0f, 0.18f))),
            InkStroke(2, listOf(PaperPoint(0.0f, 0.18f), PaperPoint(0.12f, -0.18f))),
            InkStroke(3, listOf(PaperPoint(-0.07f, -0.02f), PaperPoint(0.07f, -0.02f))),
        )
        val abstractAndDot = listOf(
            InkStroke(1, listOf(PaperPoint(-0.25f, -0.10f), PaperPoint(-0.10f, 0.15f), PaperPoint(0.05f, -0.12f), PaperPoint(0.22f, 0.10f))),
            InkStroke(2, listOf(PaperPoint(0.30f, 0.12f))), // dot
        )
        val dotOnly = listOf(InkStroke(1, listOf(PaperPoint(0.0f, 0.0f))))

        for (subject in listOf(airplane, letterA, abstractAndDot, dotOnly)) {
            val inflated = FormEngine.inflate(StrokeToFormAdapter.toFormStrokes(subject))
            assertNotNull(inflated?.body)
            val body = inflated!!.body!!
            assertTrue(body.positions.isNotEmpty())
            assertTrue(body.positions.all { it.isFinite() })
            assertEquals(0, body.indices.size % 3)
            assertTrue(body.indices.all { it in 0 until body.vertexCount })
        }

        // Front projection invariance and oblique depth parallax on the airplane.
        val eyeFront = FreeInkSpatialMapping.REFERENCE_EYE_WORLD
        val eyeSide = Vec3(eyeFront.x + 0.80f, eyeFront.y, eyeFront.z)
        var maxSideShift = 0f
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (idx in airplane.indices) {
            val stroke = airplane[idx]
            val spine = FreeInkSpatialMapping.mapStrokeTo3DSpine(stroke, idx, airplane.size)
            assertEquals(stroke.points.size, spine.size)
            for (i in spine.indices) {
                val expected = FreeInkSpatialMapping.nominalPlanePoint(stroke.points[i])
                val frontProj = ContractToWorldTransform.projectFromEyeToZ(
                    eyeFront,
                    spine[i],
                    FreeInkSpatialMapping.ARTWORK_CENTER_Z,
                )
                assertEquals(expected.x, frontProj.x, 1e-4f)
                assertEquals(expected.y, frontProj.y, 1e-4f)

                val sideProj = ContractToWorldTransform.projectFromEyeToZ(
                    eyeSide,
                    spine[i],
                    FreeInkSpatialMapping.ARTWORK_CENTER_Z,
                )
                val shift = abs(sideProj.x - frontProj.x)
                if (shift > maxSideShift) maxSideShift = shift
                if (spine[i].z < minZ) minZ = spine[i].z
                if (spine[i].z > maxZ) maxZ = spine[i].z
            }
        }
        assertTrue("Expected real Z depth span > 0.15 m, got ${maxZ - minZ} m", (maxZ - minZ) > 0.15f)
        assertTrue("Expected noticeable oblique parallax, got $maxSideShift m", maxSideShift > 0.03f)

        // Raising a 2D stroke in Y strictly raises its nominal/front Y without altering Z depth.
        val baseStroke = InkStroke(10, listOf(PaperPoint(-0.20f, 0.0f), PaperPoint(0.20f, 0.0f)))
        val raisedStroke = InkStroke(10, listOf(PaperPoint(-0.20f, 0.15f), PaperPoint(0.20f, 0.15f)))
        val baseSpine = FreeInkSpatialMapping.mapStrokeTo3DSpine(baseStroke, 0, 1)
        val raisedSpine = FreeInkSpatialMapping.mapStrokeTo3DSpine(raisedStroke, 0, 1)
        for (i in baseSpine.indices) {
            assertEquals(baseSpine[i].z, raisedSpine[i].z, 1e-6f)
            assertTrue(raisedSpine[i].y > baseSpine[i].y + 0.25f)
        }
    }

    @Test
    fun longContinuousZigzagBeyondOldCapRetainsSuffixWashAndSpatialEntry() {
        val state = FreeInkState()
        val start = PaperPoint(-0.45f, -0.20f)
        assertTrue(state.beginStroke(start))

        // 10 full back-and-forth horizontal sweeps (raw subdivided sample count > 450 > 256).
        for (sweep in 0 until 10) {
            val y = -0.20f + sweep * 0.036f
            val targetX = if (sweep % 2 == 0) 0.45f else -0.45f
            state.appendStrokePoint(PaperPoint(targetX, y))
        }
        // Distinctive finishing segment well past the old 256-sample cap.
        val suffixCorner = PaperPoint(-0.45f, 0.22f)
        val suffixEnd = PaperPoint(0.42f, 0.24f)
        state.appendStrokePoint(suffixCorner)
        state.appendStrokePoint(suffixEnd)

        val committed = state.endStroke()
        assertNotNull(committed)
        assertEquals(1, state.strokes.size)
        assertTrue(
            "Expected bounded stroke <= ${FreeInkState.MAX_POINTS_PER_STROKE}, got ${committed!!.points.size}",
            committed.points.size in 2..FreeInkState.MAX_POINTS_PER_STROKE,
        )

        // Exact start, extrema on both sides, and exact finishing suffix must survive.
        assertEquals(start.x, committed.points.first().x, 1e-6f)
        assertEquals(start.y, committed.points.first().y, 1e-6f)
        assertEquals(suffixEnd.x, committed.points.last().x, 1e-6f)
        assertEquals(suffixEnd.y, committed.points.last().y, 1e-6f)
        assertTrue(committed.points.any { it.x <= -0.44f && it.y >= 0.20f })
        assertTrue(committed.points.any { it.x >= 0.44f && it.y < 0.0f })

        // Entered 3D spatial artwork preserves the finishing suffix endpoint under front projection.
        val entry = state.captureEntrySnapshot()
        val inflated = FormEngine.inflate(StrokeToFormAdapter.toFormStrokes(entry.strokes))
        assertNotNull(inflated?.body)
        assertTrue(inflated!!.body!!.positions.all { it.isFinite() })
        val spine = FreeInkSpatialMapping.mapStrokeTo3DSpine(entry.strokes[0], 0, 1)
        val expectedSuffix = FreeInkSpatialMapping.nominalPlanePoint(suffixEnd)
        val projSuffix = ContractToWorldTransform.projectFromEyeToZ(
            FreeInkSpatialMapping.REFERENCE_EYE_WORLD,
            spine.last(),
            FreeInkSpatialMapping.ARTWORK_CENTER_Z,
        )
        assertEquals(expectedSuffix.x, projSuffix.x, 1e-4f)
        assertEquals(expectedSuffix.y, projSuffix.y, 1e-4f)

        // One wash removes the entire long zigzag stroke back to blank paper.
        assertNotNull(state.washLast())
        assertTrue(state.strokes.isEmpty())
    }
}
