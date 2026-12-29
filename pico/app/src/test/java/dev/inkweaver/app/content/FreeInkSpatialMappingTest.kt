package dev.inkweaver.app.content

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the sheet and the desk are, for a person seated or standing (IW-397). */
class FreeInkSpatialMappingTest {
    private val seed = System.nanoTime()
    private val random = Random(seed)
    private val sheetY = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y

    private fun DeskHeight.watch(y: Float?, sec: Float, busy: Boolean = false): Int {
        var moved = 0
        repeat((sec / FRAME).toInt()) { if (step(y, FRAME, busy)) moved++ }
        return moved
    }

    @Test
    fun theDeskIsSeenAsFromTheHeightItIsLaidOutFor() {
        repeat(200) {
            val eyes = 0.9f + random.nextFloat() * 1.1f
            val desk = DeskHeight()
            desk.watch(eyes, 1f)
            assertEquals("seed $seed", DeskHeight.LAID_OUT_M - sheetY, eyes - (sheetY + desk.rise), 1e-4f)
            // The legs end on the floor.
            val half = PaperDeskProp.legHalf(sheetY + desk.rise)
            val top = sheetY + desk.rise + DeskLayout.TABLE_TOP - DeskCraft.TABLE_THICK
            assertTrue("seed $seed", half > 0f)
            assertEquals("seed $seed", top, half * 2f, 1e-4f)
        }
    }

    @Test
    fun atTheLaidOutHeightNothingChangesAndFarHeightsAreHeldBack() {
        val desk = DeskHeight()
        assertEquals(0, desk.watch(DeskHeight.LAID_OUT_M, 2f))
        assertEquals(0f, desk.rise, 0f)
        assertEquals(DeskHeight.LOWEST_M - DeskHeight.LAID_OUT_M, DeskHeight.riseFor(0.4f), 1e-5f)
        assertEquals(DeskHeight.HIGHEST_M - DeskHeight.LAID_OUT_M, DeskHeight.riseFor(2.6f), 1e-5f)
    }

    @Test
    fun theHeightIsTakenAfterAQuietMomentAndThenKept() {
        val desk = DeskHeight()
        // No head yet, or one that is not found.
        assertEquals(0, desk.watch(null, 1f) + desk.watch(0f, 1f))
        // Sitting down: the first reading stands, and the quiet one settles it.
        desk.step(1.6f, FRAME, false)
        var y = 1.6f
        while (y > 1.15f) { y -= 0.01f; desk.step(y, FRAME, false) }
        desk.watch(1.15f, 1f)
        assertEquals(1.15f - DeskHeight.LAID_OUT_M, desk.rise, 0.011f)
        val kept = desk.rise
        assertEquals("seed $seed", 0, desk.watch(1.8f, 3f))
        assertEquals(kept, desk.rise, 0f)
    }

    @Test
    fun itNeverMovesWhileOneDrawsAndIsTakenAgainOnTheWayHome() {
        val desk = DeskHeight()
        desk.step(1.3f, FRAME, false)
        val drawing = desk.rise
        // The pen comes down before any quiet moment: the desk stays as it is for the whole sheet.
        assertEquals(0, desk.watch(1.7f, 1f, busy = true) + desk.watch(1.7f, 2f))
        assertEquals(drawing, desk.rise, 0f)
        // In the world one stands up; the desk waits for the way home.
        assertEquals(0, desk.watch(1.8f, 2f, busy = true))
        assertTrue(desk.take(1.8f))
        assertEquals(1.8f - DeskHeight.LAID_OUT_M, desk.rise, 1e-4f)
        assertFalse(desk.take(null).also { desk.comeToDesk() })
        desk.watch(1.0f, 1f)
        assertEquals(1.0f - DeskHeight.LAID_OUT_M, desk.rise, 1e-4f)
    }

    private companion object {
        const val FRAME = 1f / 60f
    }
}
