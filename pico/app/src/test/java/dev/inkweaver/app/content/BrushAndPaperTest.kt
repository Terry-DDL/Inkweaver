package dev.inkweaver.app.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrushAndPaperTest {
    @Test
    fun inkStrokeTracksSpeedPressureAndWetSpreadWithoutMutatingPoints() {
        val state = FreeInkState()
        assertTrue(state.beginStroke(PaperPoint(-0.20f, 0.0f), pressure = 0.90f, timeNanos = 1_000_000_000L))
        // Slow heavy segment (100 ms per 2 cm)
        state.appendStrokePoint(PaperPoint(-0.18f, 0.0f), pressure = 0.85f, timeNanos = 1_100_000_000L)
        // Fast light segment (10 ms per 6 cm)
        state.appendStrokePoint(PaperPoint(-0.12f, 0.0f), pressure = 0.30f, timeNanos = 1_110_000_000L)
        val committed = state.endStroke(cancelled = false, timeNanos = 1_200_000_000L)!!
        assertEquals(committed.points.size, committed.speeds.size)
        assertEquals(committed.points.size, committed.pressures.size)
        assertTrue("Fast segment speed should exceed start speed", committed.speeds.last() > committed.speeds.first())
        assertEquals(1_200_000_000L, committed.releasedAtNanos)
        // Wet edge grows smoothly from 0 -> 1 over 500 ms and then stands still.
        assertEquals(0f, wetSpreadFraction(committed.releasedAtNanos, 1_200_000_000L), 0.001f)
        val mid = wetSpreadFraction(committed.releasedAtNanos, 1_450_000_000L)
        assertTrue("Mid wet spread should be between 0.5 and 0.95: $mid", mid in 0.5f..0.95f)
        assertEquals(1f, wetSpreadFraction(committed.releasedAtNanos, 1_800_000_000L), 0.001f)
        assertEquals(1f, wetSpreadFraction(committed.releasedAtNanos, 5_000_000_000L), 0.001f)
    }

    @Test
    fun strokeHalfWidthsAreFullAtStartThinAtFastDryEnd() {
        val fracs = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        val speeds = listOf(0.05f, 0.2f, 0.4f, 0.8f, 1.0f)
        val pressures = listOf(0.9f, 0.8f, 0.7f, 0.45f, 0.3f)
        val w = strokeHalfWidths(5, fracs, speeds, pressures)
        assertTrue("Start (${w.first()}) should be much thicker than dry tip (${w.last()})", w.first() > w.last() * 2.5f)
    }

    @Test
    fun deskPropPrimitivesHaveValidClosedGeometry() {
        val box = PaperDeskProp.buildBox(0.1f, 0.02f, 0.05f, 0x26292e, 0x3c4149)
        assertEquals(8, box.model.positions.size)
        assertEquals(36, box.model.triangleIndices.size)
        val cyl = PaperDeskProp.buildCylinderX(0.12f, 0.01f, 0x3b271c, 0x5c402f, segs = 12)
        assertEquals(26, cyl.model.positions.size)
        assertEquals(144, cyl.model.triangleIndices.size)
        val cone = PaperDeskProp.buildConeX(0.03f, 0.007f, 0x171412, 0x2f2822, segs = 10)
        assertEquals(12, cone.model.positions.size)
        assertEquals(60, cone.model.triangleIndices.size)
    }
}
