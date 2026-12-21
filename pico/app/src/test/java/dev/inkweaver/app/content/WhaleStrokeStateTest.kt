package dev.inkweaver.app.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class WhaleStrokeStateTest {

    @Test
    fun referenceCurveHas129SamplesMatchingVerifyWhale() {
        val state = WhaleStrokeState()
        assertEquals(129, state.sourcePoints.size)
        assertEquals(129, state.depthsMeters.size)

        for (i in 0 until 129) {
            val u = i.toDouble() / 128.0
            val expectedX = (u - 0.5).toFloat()
            val expectedY = (0.04 + 0.11 * sin(PI * u) * (1.3 - u)).toFloat()
            assertEquals(expectedX, state.sourcePoints[i].x, 1e-6f)
            assertEquals(expectedY, state.sourcePoints[i].y, 1e-6f)
            assertEquals(0.0f, state.depthsMeters[i], 1e-6f)
        }
    }

    @Test
    fun localFalloffMatchesRaisedCosineHump() {
        assertEquals(1.0f, WhaleStrokeState.localFalloff(0.5f, 0.5f), 1e-6f)
        assertEquals(0.5f, WhaleStrokeState.localFalloff(0.6f, 0.5f), 1e-6f)
        assertEquals(0.0f, WhaleStrokeState.localFalloff(0.7f, 0.5f), 1e-6f)
        assertEquals(0.0f, WhaleStrokeState.localFalloff(0.9f, 0.5f), 1e-6f)
    }

    @Test
    fun overshootAtUpperBoundReversesImmediatelyWithoutDeadZone() {
        // Minimal ISSUE-1 reproduction: hold sample at 0.40 m, drag up +0.20 m, then down -0.08 m.
        val state = WhaleStrokeState()
        state.beginDrag(0.5f)
        state.applyDragStep(0.40f)
        state.endDrag()
        assertEquals(0.40f, state.selectedDepthMeters, 1e-5f)

        state.beginDrag(0.5f)
        state.applyDragStep(0.20f) // Overshoot beyond upper clamp
        assertEquals(0.40f, state.selectedDepthMeters, 1e-5f)

        state.applyDragStep(-0.08f) // Immediate reverse must respond without dead zone
        assertEquals(0.32f, state.selectedDepthMeters, 1e-5f)
        state.endDrag()
        assertEquals(0.32f, state.selectedDepthMeters, 1e-5f)
    }

    @Test
    fun longFormOvershootFromZeroReversesImmediatelyToZero() {
        // Long-form ISSUE-1 reproduction at u = 0.79: up 0.80 m equivalent, then down 0.40 m equivalent.
        val state = WhaleStrokeState()
        state.beginDrag(0.79f)
        state.applyDragStep(0.80f) // Large overshoot past 0.40 m
        assertEquals(0.40f, state.selectedDepthMeters, 1e-5f)

        state.applyDragStep(-0.40f) // Reverse full travel must reach 0.00 m immediately
        assertEquals(0.00f, state.selectedDepthMeters, 1e-5f)
        state.endDrag()
    }

    @Test
    fun undershootAtLowerBoundReversesImmediatelyWithoutDeadZone() {
        val state = WhaleStrokeState()
        state.beginDrag(0.25f)
        state.applyDragStep(0.10f)
        state.endDrag()

        state.beginDrag(0.25f)
        state.applyDragStep(-0.30f) // Overshoot below 0.00 m floor
        assertEquals(0.00f, state.selectedDepthMeters, 1e-5f)

        state.applyDragStep(0.08f) // Immediate reverse upward
        assertEquals(0.08f, state.selectedDepthMeters, 1e-5f)
        state.endDrag()
    }

    @Test
    fun clampingBoundaryEndpointsResetAndMissedGrabWorkCleanly() {
        val state = WhaleStrokeState()

        // Left endpoint (u = 0.0)
        state.beginDrag(0.0f)
        assertEquals(0, state.selectedIndex)
        state.applyDragStep(0.25f)
        state.endDrag()
        assertEquals(0.25f, state.depthAt(0), 1e-5f)
        assertEquals(0.0f, state.depthAt(128), 1e-5f)

        // Missed grab does not alter depths or trap drag state
        state.recordMissedGrab()
        assertFalse(state.isDragging)
        assertEquals("Missed grab", state.statusNote)
        assertEquals(0.25f, state.depthAt(0), 1e-5f)

        // Right endpoint (u = 1.0)
        state.beginDrag(1.0f)
        assertEquals(128, state.selectedIndex)
        state.applyDragStep(0.50f)
        state.endDrag(cancelled = true)
        assertFalse(state.isDragging)
        assertEquals("Cancelled", state.statusNote)
        assertEquals(0.40f, state.depthAt(128), 1e-5f)

        // Every sample stays within [0.0, 0.4]
        val snapshot = state.snapshot()
        assertEquals(129, snapshot.sourcePoints.size)
        assertEquals(129, snapshot.depthsMeters.size)
        assertTrue(snapshot.depthsMeters.all { it in 0.0f..0.4f })

        // Reset restores all 129 samples to 0.0 m and re-centers grip
        state.reset()
        assertEquals(64, state.selectedIndex)
        assertEquals(0.5f, state.selectedU, 1e-6f)
        assertEquals("Reset", state.statusNote)
        assertTrue(state.depthsMeters.all { it == 0.0f })
    }
}
