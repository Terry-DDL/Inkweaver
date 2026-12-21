package dev.inkweaver.app.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FreeInkStateTest {

    @Test
    fun coldStartIsBlankWithNoTemplateOrDebugState() {
        val state = FreeInkState()
        assertTrue(state.strokes.isEmpty())
        assertNull(state.activeStroke)
        assertEquals(InkToolMode.DRAW, state.mode)
        assertNull(state.selectedStrokeId)
        assertNull(state.selectedPointIndex)
        assertFalse(state.isInteracting)
        assertFalse(state.canUndo)

        // Safe no-ops on blank canvas
        assertFalse(state.undo())
        assertNull(state.endStroke())
        assertNull(FreeInkMeshBuilder.buildInkStrokesMesh(state.strokes))
        assertNull(FreeInkMeshBuilder.buildInkWashEchoMesh(state.strokes))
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
        assertTrue(state.canUndo)
    }

    @Test
    fun editMoves2DUpDownLeftRightWithImmediateEdgeReversalAndRigidShortMark() {
        val state = FreeInkState()

        // Horizontal stroke from x = -0.30 to +0.30 at y = 0.0
        state.beginStroke(PaperPoint(-0.30f, 0.0f))
        state.appendStrokePoint(PaperPoint(0.30f, 0.0f))
        val line = state.endStroke()!!
        val midIdx = line.points.size / 2
        val originalAnchor = line.points[midIdx]

        // Switch to EDIT and test hit + upward drag + overshoot + immediate reversal.
        state.setMode(InkToolMode.EDIT)
        val hit = state.findNearestStrokeHit(PaperPoint(originalAnchor.x, 0.02f), maxDistancePaper = 0.05f)
        assertNotNull(hit)
        assertEquals(line.id, hit!!.strokeId)

        assertTrue(state.beginEdit(hit.strokeId, hit.pointIndex))
        state.applyEditStep(0.0f, 0.10f)
        val afterUp = state.strokes[0].points[hit.pointIndex]
        assertEquals(originalAnchor.y + 0.10f, afterUp.y, 1e-5f)
        assertEquals(originalAnchor.x, afterUp.x, 1e-5f)

        // Overshoot past PAPER_MAX_Y (0.26f), then reverse downward -0.08f immediately.
        state.applyEditStep(0.0f, 0.50f)
        assertEquals(FreeInkState.PAPER_MAX_Y, state.strokes[0].points[hit.pointIndex].y, 1e-5f)
        state.applyEditStep(0.0f, -0.08f)
        assertEquals(FreeInkState.PAPER_MAX_Y - 0.08f, state.strokes[0].points[hit.pointIndex].y, 1e-5f)

        // Horizontal right edit and overshoot past PAPER_MAX_X, then reverse left.
        state.applyEditStep(0.90f, 0.0f)
        assertEquals(FreeInkState.PAPER_MAX_X, state.strokes[0].points[hit.pointIndex].x, 1e-5f)
        state.applyEditStep(-0.15f, 0.0f)
        assertEquals(FreeInkState.PAPER_MAX_X - 0.15f, state.strokes[0].points[hit.pointIndex].x, 1e-5f)

        state.endEdit()
        val retained = state.strokes[0].points[hit.pointIndex]
        assertEquals(FreeInkState.PAPER_MAX_X - 0.15f, retained.x, 1e-5f)
        assertEquals(FreeInkState.PAPER_MAX_Y - 0.08f, retained.y, 1e-5f)

        // Endpoints stay bounded & unaffected far outside cosine radius when original span is wide.
        assertEquals(0.0f, state.strokes[0].points.first().y, 1e-5f)
        assertEquals(0.0f, state.strokes[0].points.last().y, 1e-5f)

        // Missed hit clears selection and does not trap input.
        assertNull(state.findNearestStrokeHit(PaperPoint(-0.45f, -0.24f), maxDistancePaper = 0.03f))
        state.recordMissedHit()
        assertFalse(state.isInteracting)
        assertNull(state.selectedStrokeId)

        // Short dot moves rigidly when edited.
        state.setMode(InkToolMode.DRAW)
        state.beginStroke(PaperPoint(0.0f, -0.15f))
        val dot = state.endStroke()!!
        state.setMode(InkToolMode.EDIT)
        val dotHit = state.findNearestStrokeHit(PaperPoint(0.01f, -0.14f), maxDistancePaper = 0.04f)
        assertNotNull(dotHit)
        assertTrue(state.beginEdit(dot.id, 0))
        state.applyEditStep(0.08f, 0.05f)
        state.endEdit(cancelled = true)
        assertFalse(state.isInteracting)
        val movedDot = state.strokes.first { it.id == dot.id }.points[0]
        assertEquals(0.08f, movedDot.x, 1e-5f)
        assertEquals(-0.10f, movedDot.y, 1e-5f)
    }

    @Test
    fun undoAndResetWorkForDrawsEditsAndPreventStaleEntry() {
        val state = FreeInkState()

        // Draw stroke 1
        state.beginStroke(PaperPoint(-0.2f, 0.0f))
        state.appendStrokePoint(PaperPoint(0.2f, 0.0f))
        val s1 = state.endStroke()!!

        // Edit stroke 1 upward
        state.setMode(InkToolMode.EDIT)
        assertTrue(state.beginEdit(s1.id, s1.points.size / 2))
        state.applyEditStep(0.0f, 0.12f)
        state.endEdit()
        val editedY = state.strokes[0].points[s1.points.size / 2].y
        assertTrue(editedY > 0.11f)

        // Capture immutable entry snapshot BEFORE undo/reset
        val capturedEntry = state.captureEntrySnapshot()
        assertEquals(1, capturedEntry.strokes.size)
        assertEquals(editedY, capturedEntry.strokes[0].points[s1.points.size / 2].y, 1e-6f)

        // Undo reverts the edit back to flat y = 0.0f
        assertTrue(state.undo())
        assertEquals(0.0f, state.strokes[0].points[s1.points.size / 2].y, 1e-6f)

        // Second undo removes stroke 1
        assertTrue(state.undo())
        assertTrue(state.strokes.isEmpty())
        assertFalse(state.canUndo)

        // Entry snapshot captured earlier remains immutable
        assertEquals(1, capturedEntry.strokes.size)
        assertEquals(editedY, capturedEntry.strokes[0].points[s1.points.size / 2].y, 1e-6f)

        // Reset clears everything cleanly and entry snapshot after reset is empty
        state.setMode(InkToolMode.DRAW)
        state.beginStroke(PaperPoint(-0.1f, -0.1f))
        state.appendStrokePoint(PaperPoint(0.1f, 0.1f))
        state.endStroke()
        state.reset()
        val clearedEntry = state.captureEntrySnapshot()
        assertTrue(clearedEntry.strokes.isEmpty())
        assertNull(FreeInkMeshBuilder.buildInkStrokesMesh(clearedEntry.strokes))
        assertNull(FreeInkMeshBuilder.buildInkWashEchoMesh(clearedEntry.strokes))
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
            val mesh = FreeInkMeshBuilder.buildInkStrokesMesh(subject)
            assertNotNull(mesh)
            assertTrue(mesh!!.positions.isNotEmpty())
            assertTrue(mesh.positions.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
            assertEquals(0, mesh.indices.size % 3)
            assertTrue(mesh.indices.all { it in mesh.positions.indices })

            val echo = FreeInkMeshBuilder.buildInkWashEchoMesh(subject)
            if (subject.any { it.points.size >= 2 }) {
                assertNotNull(echo)
                assertTrue(echo!!.positions.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
                assertEquals(0, echo.indices.size % 3)
                assertTrue(echo.indices.all { it in echo.positions.indices })
            } else {
                assertNull(echo)
            }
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
    fun longContinuousZigzagBeyondOldCapRetainsSuffixUndoAndSpatialEntry() {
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
        val mesh = FreeInkMeshBuilder.buildInkStrokesMesh(entry.strokes)
        assertNotNull(mesh)
        assertTrue(mesh!!.positions.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
        val spine = FreeInkSpatialMapping.mapStrokeTo3DSpine(entry.strokes[0], 0, 1)
        val expectedSuffix = FreeInkSpatialMapping.nominalPlanePoint(suffixEnd)
        val projSuffix = ContractToWorldTransform.projectFromEyeToZ(
            FreeInkSpatialMapping.REFERENCE_EYE_WORLD,
            spine.last(),
            FreeInkSpatialMapping.ARTWORK_CENTER_Z,
        )
        assertEquals(expectedSuffix.x, projSuffix.x, 1e-4f)
        assertEquals(expectedSuffix.y, projSuffix.y, 1e-4f)

        // One logical Undo removes the entire long zigzag stroke back to blank paper.
        assertTrue(state.undo())
        assertTrue(state.strokes.isEmpty())
        assertFalse(state.canUndo)
    }

    @Test
    fun exactReverseEditDoesNotRecordNoopUndoWhileNonzeroEditDoes() {
        val state = FreeInkState()

        // Exact PM reproducer: dot at (0,0), +0.125 Y, -0.125 Y, release, Undo removes dot.
        assertTrue(state.beginStroke(PaperPoint(0.0f, 0.0f)))
        val dot = state.endStroke()!!
        state.setMode(InkToolMode.EDIT)
        assertTrue(state.beginEdit(dot.id, 0))
        state.applyEditStep(0.0f, 0.125f)
        state.applyEditStep(0.0f, -0.125f)
        state.endEdit()
        assertEquals(0.0f, state.strokes[0].points[0].x, 1e-6f)
        assertEquals(0.0f, state.strokes[0].points[0].y, 1e-6f)
        assertTrue(state.undo())
        assertTrue("First Undo must remove dot rather than consuming a no-op edit", state.strokes.isEmpty())
        assertFalse(state.canUndo)

        // Cancelled sub-pixel reversal (simulating ray/touch rounding drift of 0.3 mm).
        state.setMode(InkToolMode.DRAW)
        state.beginStroke(PaperPoint(0.0f, 0.0f))
        val dot2 = state.endStroke()!!
        state.setMode(InkToolMode.EDIT)
        assertTrue(state.beginEdit(dot2.id, 0))
        state.applyEditStep(0.0f, 0.1f)
        state.applyEditStep(0.0f, 0.1f)
        state.applyEditStep(0.0f, -0.2003f)
        state.endEdit(cancelled = true)
        assertEquals(0.0f, state.strokes[0].points[0].y, 1e-6f)
        assertTrue(state.undo())
        assertTrue("Cancelled sub-pixel no-op edit must not consume Undo", state.strokes.isEmpty())

        // Genuine nonzero edit (+0.125, -0.05 -> +0.075) MUST record one Undo step.
        state.setMode(InkToolMode.DRAW)
        state.beginStroke(PaperPoint(0.0f, 0.0f))
        val dot3 = state.endStroke()!!
        state.setMode(InkToolMode.EDIT)
        assertTrue(state.beginEdit(dot3.id, 0))
        state.applyEditStep(0.0f, 0.125f)
        state.applyEditStep(0.0f, -0.05f)
        state.endEdit()
        assertEquals(0.075f, state.strokes[0].points[0].y, 1e-5f)
        assertTrue(state.undo())
        assertEquals(1, state.strokes.size)
        assertEquals(0.0f, state.strokes[0].points[0].y, 1e-6f)
        assertTrue(state.undo())
        assertTrue(state.strokes.isEmpty())
    }
}
